package dev.wifidiorama.ai

import dev.wifidiorama.FloorPlan
import dev.wifidiorama.Motion
import dev.wifidiorama.PlanGeometry
import dev.wifidiorama.Readings
import dev.wifidiorama.Stage
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Deterministic doorway-respecting grid pathfinder that converts an LLM-generated
 * custom-home daily routine into smooth 60-second looping Motion.Pose trajectories.
 */
object DioramaPathfinder {
    data class ScheduleStop(
        val startSec: Float,
        val endSec: Float,
        val roomId: Int,
        val activity: String,
        val caption: String
    )

    data class ActorSchedule(
        val name: String,
        val role: String,
        val stops: List<ScheduleStop>
    )

    data class LivingScenario(
        val title: String,
        val summary: String,
        val actors: List<ActorSchedule>
    )

    class CompiledScenario(
        private val plan: FloorPlan,
        val title: String,
        val summary: String,
        private val actors: List<ActorSchedule>,
        private val routes: Array<Array<FloatArray>>,
        private val measuredByRoom: Map<Int, Int>,
        private val showHeatmapOverlay: Boolean
    ) : Stage.CustomScenario {
        override fun floorPlan(): FloorPlan = plan

        override fun actorName(index: Int): String =
            actors.getOrNull(index)?.name?.ifBlank { null } ?: Stage.NAMES[index.coerceIn(0, 2)]

        override fun poseAt(index: Int, seconds: Float): Motion.Pose {
            val id = index.coerceIn(0, 2)
            return Motion.sampleRoute(
                routes[id],
                seconds,
                if (id == 2) 22f else 9.4f,
                if (id == 0) 2.8f else -1.57f
            )
        }

        override fun captionAt(activeActor: Int, seconds: Float): String {
            val t = ((seconds % Motion.DURATION) + Motion.DURATION) % Motion.DURATION
            val idx = if (activeActor in 0..2) activeActor else 0
            val actor = actors.getOrNull(idx) ?: return summary
            val stop = actor.stops.firstOrNull { t >= it.startSec && t < it.endSec }
                ?: actor.stops.firstOrNull()
            val pose = poseAt(idx, t)
            val room = plan.roomAt(pose.x, pose.z)
            val rssi = measuredByRoom[room]
            val rssiNote = if (rssi != null) " · 实测 ${rssi} dBm" else ""
            if (stop != null && stop.caption.isNotBlank()) {
                return "${actor.name}：${stop.caption}$rssiNote"
            }
            return "${actor.name} 在${plan.roomName(room)}$rssiNote"
        }

        override fun showHeatmap(): Boolean = showHeatmapOverlay

        fun routeOf(index: Int): Array<FloatArray> = routes[index.coerceIn(0, 2)]
    }

    fun compile(
        plan: FloorPlan,
        scenario: LivingScenario,
        points: List<Readings.Point> = emptyList(),
        showHeatmap: Boolean = true
    ): CompiledScenario {
        val doors = PlanGeometry.doorways(plan)
        val validRooms = (0..3).filter { plan.hasRoom(it) }
        val fallbackRoom = validRooms.firstOrNull() ?: 0

        val measuredByRoom = mutableMapOf<Int, Int>()
        for (id in validRooms) {
            val inRoom = points.filter { plan.roomAt(it.x, it.z) == id }
            if (inRoom.isNotEmpty()) {
                measuredByRoom[id] = inRoom.map { it.rssi }.average().toInt()
            }
        }

        val normalizedActors = (0 until 3).map { idx ->
            val raw = scenario.actors.getOrNull(idx)
            val name = raw?.name?.trim()?.take(6)?.ifEmpty { Stage.NAMES[idx] } ?: Stage.NAMES[idx]
            val role = raw?.role?.trim()?.take(16).orEmpty()
            val stops = normalizeStops(raw?.stops.orEmpty(), plan, validRooms, fallbackRoom, idx)
            ActorSchedule(name, role, stops)
        }

        val routes = Array(3) { idx ->
            buildRouteForActor(plan, doors, normalizedActors[idx], idx)
        }
        return CompiledScenario(
            plan = plan,
            title = scenario.title.ifBlank { "AI 实景生活模拟" },
            summary = scenario.summary,
            actors = normalizedActors,
            routes = routes,
            measuredByRoom = measuredByRoom,
            showHeatmapOverlay = showHeatmap
        )
    }

    private const val MAX_STOPS = 6

    private fun normalizeStops(
        raw: List<ScheduleStop>,
        plan: FloorPlan,
        validRooms: List<Int>,
        fallbackRoom: Int,
        actorIndex: Int
    ): List<ScheduleStop> {
        val cleaned = raw
            .filter { it.endSec > it.startSec }
            .map { s ->
                val rid = if (plan.hasRoom(s.roomId)) s.roomId else fallbackRoom
                s.copy(
                    startSec = s.startSec.coerceIn(0f, Motion.DURATION.toFloat()),
                    endSec = s.endSec.coerceIn(0f, Motion.DURATION.toFloat()),
                    roomId = rid
                )
            }
            .sortedBy { it.startSec }
            .take(MAX_STOPS)
        if (cleaned.isNotEmpty()) return cleaned

        // Fallback routine across valid rooms so animation is always alive
        val r0 = validRooms.getOrElse(actorIndex % max(1, validRooms.size)) { fallbackRoom }
        val r1 = validRooms.getOrElse((actorIndex + 1) % max(1, validRooms.size)) { fallbackRoom }
        return listOf(
            ScheduleStop(0f, 30f, r0, "日常活动", "在${plan.roomName(r0)}活动"),
            ScheduleStop(30f, 60f, r1, "换房活动", "走到${plan.roomName(r1)}")
        )
    }

    private fun buildRouteForActor(
        plan: FloorPlan,
        doors: List<PlanGeometry.Doorway>,
        actor: ActorSchedule,
        actorIndex: Int
    ): Array<FloatArray> {
        val anchorPts = actor.stops.map { stop -> pickStandPoint(plan, stop.roomId, actorIndex) }
        val waypoints = mutableListOf<FloatArray>() // [time, x, z]
        val endLimit = Motion.DURATION - 1.5f
        var cursorTime = 0f
        var current = anchorPts.first()
        waypoints.add(floatArrayOf(0f, current[0], current[1]))

        val totalStops = actor.stops.size
        for (i in 0 until totalStops) {
            val stop = actor.stops[i]
            val target = anchorPts[i]
            val remainingBeforeLoop = (endLimit - cursorTime).coerceAtLeast(0f)
            if (remainingBeforeLoop <= 0.05f) break

            if (i > 0) {
                val path = findPath(plan, doors, current, target)
                val targetWindow = max(0f, min(stop.endSec, endLimit) - cursorTime)
                val maxTravelBudget = min(
                    remainingBeforeLoop,
                    max(targetWindow * 0.45f, remainingBeforeLoop / max(1, totalStops - i + 1))
                )
                val segDuration = computeTravelTime(path, maxTravelBudget)
                if (segDuration > 0.02f && cursorTime + segDuration <= endLimit + 0.001f) {
                    appendPath(waypoints, path, cursorTime, cursorTime + segDuration)
                    cursorTime += segDuration
                    current = target
                }
            } else {
                val nextStart = min(stop.startSec, endLimit).coerceAtLeast(cursorTime)
                if (nextStart > cursorTime + 0.05f) {
                    waypoints.add(floatArrayOf(nextStart, current[0], current[1]))
                    cursorTime = nextStart
                }
            }

            val holdUntil = min(endLimit, max(cursorTime, stop.endSec))
            if (holdUntil > cursorTime + 0.05f) {
                waypoints.add(floatArrayOf(holdUntil, current[0], current[1]))
                cursorTime = holdUntil
            }
        }

        // Loop smoothly back to the start position strictly within [cursorTime, 60f]
        val startPt = anchorPts.first()
        val backPath = findPath(plan, doors, current, startPt)
        val remaining = (Motion.DURATION.toFloat() - cursorTime).coerceAtLeast(0f)
        if (remaining > 0.05f) {
            val travelBack = computeTravelTime(backPath, remaining)
            if (travelBack > 0.02f) {
                val arrival = min(Motion.DURATION.toFloat(), cursorTime + travelBack)
                appendPath(waypoints, backPath, cursorTime, arrival)
                cursorTime = arrival
            }
        }
        if (cursorTime < Motion.DURATION.toFloat() - 0.001f) {
            waypoints.add(floatArrayOf(Motion.DURATION.toFloat(), startPt[0], startPt[1]))
        } else {
            waypoints[waypoints.lastIndex] = floatArrayOf(Motion.DURATION.toFloat(), startPt[0], startPt[1])
        }
        return waypoints.toTypedArray()
    }

    private fun computeTravelTime(path: List<FloatArray>, budget: Float): Float {
        if (budget <= 0.02f) return 0f
        var totalDist = 0f
        for (i in 1 until path.size) {
            totalDist += hypot(
                (path[i][0] - path[i - 1][0]).toDouble(),
                (path[i][1] - path[i - 1][1]).toDouble()
            ).toFloat()
        }
        if (totalDist < 0.05f) return 0f
        val ideal = totalDist / 1.15f // ~1.15 m/s comfortable walking speed
        return min(budget, max(min(0.6f, budget), ideal))
    }

    private fun appendPath(
        out: MutableList<FloatArray>,
        path: List<FloatArray>,
        tStart: Float,
        tEnd: Float
    ) {
        if (path.size <= 1 || tEnd <= tStart + 0.01f) return
        val dists = FloatArray(path.size)
        for (i in 1 until path.size) {
            dists[i] = dists[i - 1] + hypot(
                (path[i][0] - path[i - 1][0]).toDouble(),
                (path[i][1] - path[i - 1][1]).toDouble()
            ).toFloat()
        }
        val total = dists.last()
        if (total < 0.001f) return
        for (i in 1 until path.size) {
            val t = tStart + (tEnd - tStart) * (dists[i] / total)
            out.add(floatArrayOf(t, path[i][0], path[i][1]))
        }
    }

    /** Picks a standing coordinate inside [roomId], offsetting actors slightly to avoid overlap. */
    internal fun pickStandPoint(plan: FloorPlan, roomId: Int, actorIndex: Int): FloatArray {
        val offsets = arrayOf(
            floatArrayOf(-0.22f, -0.15f),
            floatArrayOf(0.24f, 0.14f),
            floatArrayOf(0.0f, 0.28f)
        )
        val off = offsets[actorIndex.coerceIn(0, 2)]
        val center = plan.center(roomId) ?: return floatArrayOf(5.5f, 4f)
        if (!plan.custom()) {
            val tx = (center[0] + off[0]).coerceIn(0.6f, FloorPlan.W - 0.6f)
            val tz = (center[1] + off[1]).coerceIn(0.6f, FloorPlan.D - 0.6f)
            return if (plan.roomAt(tx, tz) == roomId) floatArrayOf(tx, tz) else center
        }

        // Prefer walkable tiles without furniture anchor closest to room center
        var bestClear: FloatArray? = null
        var bestClearDist = Float.MAX_VALUE
        for (z in 0 until FloorPlan.D) {
            for (x in 0 until FloorPlan.W) {
                if (plan.tile(x, z) != roomId) continue
                val cell = x + z * FloorPlan.W
                if (plan.anchor(cell) != -1) continue
                val px = (x + 0.5f + off[0]).coerceIn(x + 0.22f, x + 0.78f)
                val pz = (z + 0.5f + off[1]).coerceIn(z + 0.22f, z + 0.78f)
                val d = hypot((px - center[0]).toDouble(), (pz - center[1]).toDouble()).toFloat()
                if (d < bestClearDist) {
                    bestClearDist = d
                    bestClear = floatArrayOf(px, pz)
                }
            }
        }
        return bestClear ?: center
    }

    /**
     * Finds a collision-free waypoint path between two coordinates using BFS over tiles
     * and stepping strictly through PlanGeometry doorways whenever crossing between rooms.
     */
    fun findPath(
        plan: FloorPlan,
        doors: List<PlanGeometry.Doorway>,
        from: FloatArray,
        to: FloatArray
    ): List<FloatArray> {
        val startRoom = plan.roomAt(from[0], from[1])
        val endRoom = plan.roomAt(to[0], to[1])
        if (startRoom < 0 || endRoom < 0) return listOf(from, to)
        if (!plan.custom()) {
            return findShowroomPath(doors, startRoom, endRoom, from, to)
        }

        val sx = min(FloorPlan.W - 1, max(0, from[0].toInt()))
        val sz = min(FloorPlan.D - 1, max(0, from[1].toInt()))
        val ex = min(FloorPlan.W - 1, max(0, to[0].toInt()))
        val ez = min(FloorPlan.D - 1, max(0, to[1].toInt()))
        val startCell = sx + sz * FloorPlan.W
        val endCell = ex + ez * FloorPlan.W
        if (startCell == endCell) return listOf(from, to)

        val prev = IntArray(FloorPlan.SIZE) { -1 }
        val viaDoor = arrayOfNulls<PlanGeometry.Doorway>(FloorPlan.SIZE)
        val visited = BooleanArray(FloorPlan.SIZE)
        val queue = ArrayDeque<Int>()
        visited[startCell] = true
        queue.add(startCell)

        val dirs = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur == endCell) break
            val cx = cur % FloorPlan.W
            val cz = cur / FloorPlan.W
            val curRoom = plan.tile(cx, cz)
            for (d in dirs) {
                val nx = cx + d[0]
                val nz = cz + d[1]
                if (nx !in 0 until FloorPlan.W || nz !in 0 until FloorPlan.D) continue
                val nextRoom = plan.tile(nx, nz)
                if (nextRoom < 0) continue
                val nextCell = nx + nz * FloorPlan.W
                if (visited[nextCell]) continue

                var doorUsed: PlanGeometry.Doorway? = null
                if (nextRoom != curRoom) {
                    doorUsed = matchingDoorway(doors, cx, cz, nx, nz, curRoom, nextRoom)
                    if (doorUsed == null) continue
                }
                visited[nextCell] = true
                prev[nextCell] = cur
                viaDoor[nextCell] = doorUsed
                queue.add(nextCell)
            }
        }

        if (!visited[endCell]) return listOf(from, to)

        val cells = mutableListOf<Int>()
        var walk = endCell
        while (walk != -1) {
            cells.add(walk)
            walk = prev[walk]
        }
        cells.reverse()

        val points = mutableListOf<FloatArray>()
        points.add(from)
        for (i in 1 until cells.size) {
            val cell = cells[i]
            val door = viaDoor[cell]
            if (door != null) {
                // Step directly through the exact doorway center so character never clips wall jambs
                points.add(floatArrayOf(door.midX, door.midZ))
            }
            if (i < cells.size - 1) {
                points.add(floatArrayOf(cell % FloorPlan.W + 0.5f, cell / FloorPlan.W + 0.5f))
            }
        }
        points.add(to)
        return simplifyCollinear(points)
    }

    private fun findShowroomPath(
        doors: List<PlanGeometry.Doorway>,
        startRoom: Int,
        endRoom: Int,
        from: FloatArray,
        to: FloatArray
    ): List<FloatArray> {
        if (startRoom == endRoom) return listOf(from, to)
        val prevRoom = IntArray(4) { -1 }
        val viaDoor = arrayOfNulls<PlanGeometry.Doorway>(4)
        val visited = BooleanArray(4)
        val q = ArrayDeque<Int>()
        visited[startRoom] = true
        q.add(startRoom)
        while (q.isNotEmpty()) {
            val r = q.removeFirst()
            if (r == endRoom) break
            for (d in doors) {
                val other = when {
                    d.roomA == r -> d.roomB
                    d.roomB == r -> d.roomA
                    else -> -1
                }
                if (other in 0..3 && !visited[other]) {
                    visited[other] = true
                    prevRoom[other] = r
                    viaDoor[other] = d
                    q.add(other)
                }
            }
        }
        if (!visited[endRoom]) return listOf(from, to)
        val chain = mutableListOf<PlanGeometry.Doorway>()
        var cur = endRoom
        while (cur != startRoom && viaDoor[cur] != null) {
            chain.add(viaDoor[cur]!!)
            cur = prevRoom[cur]
        }
        chain.reverse()
        val pts = mutableListOf<FloatArray>()
        pts.add(from)
        for (d in chain) {
            pts.add(floatArrayOf(d.midX, d.midZ))
        }
        pts.add(to)
        return pts
    }

    private fun matchingDoorway(
        doors: List<PlanGeometry.Doorway>,
        cx: Int,
        cz: Int,
        nx: Int,
        nz: Int,
        roomA: Int,
        roomB: Int
    ): PlanGeometry.Doorway? {
        val horizontalBorder = cx == nx
        val borderCoord = if (horizontalBorder) max(cz, nz).toFloat() else max(cx, nx).toFloat()
        val tileLo = if (horizontalBorder) cx.toFloat() else cz.toFloat()
        val tileHi = tileLo + 1f
        for (d in doors) {
            if (d.horizontal != horizontalBorder) continue
            if (abs(d.line - borderCoord) > 0.05f) continue
            val roomMatch = (d.roomA == roomA && d.roomB == roomB) || (d.roomA == roomB && d.roomB == roomA)
            if (!roomMatch) continue
            // Overlap between doorway opening [d.from, d.to] and the shared tile edge [tileLo, tileHi]
            if (min(d.to, tileHi) - max(d.from, tileLo) > 0.1f) return d
        }
        return null
    }

    private fun simplifyCollinear(pts: List<FloatArray>): List<FloatArray> {
        if (pts.size <= 2) return pts
        val out = mutableListOf(pts.first())
        for (i in 1 until pts.size - 1) {
            val a = out.last()
            val b = pts[i]
            val c = pts[i + 1]
            val cross = abs((b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]))
            if (cross > 0.02f) out.add(b)
        }
        out.add(pts.last())
        return out
    }
}
