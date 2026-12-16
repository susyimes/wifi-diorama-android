package dev.wifidiorama.ai

import android.graphics.Bitmap
import dev.wifidiorama.FloorPlan
import dev.wifidiorama.PlanGeometry
import dev.wifidiorama.Readings
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Deterministic wall-aware RF propagation engine parameterized by LLM-inferred
 * router coordinates, path-loss exponent, and per-wall attenuation values.
 */
object PropagationModel {
    const val GRID_W = 110
    const val GRID_H = 80

    data class RfParams(
        val routerX: Float,
        val routerZ: Float,
        val txPowerDbm: Float = -34f,
        val pathLossExponent: Float = 2.6f,
        val wallLossByPair: Map<Int, Float> = emptyMap(),
        val extraNodeX: Float? = null,
        val extraNodeZ: Float? = null,
        val extraNodeTxPowerDbm: Float = -36f
    )

    fun defaultWallLossDb(material: Int): Float = when (material) {
        FloorPlan.WALL_GLASS -> 3.0f
        FloorPlan.WALL_DRYWALL -> 4.5f
        FloorPlan.WALL_CONCRETE -> 12.0f
        else -> 6.5f
    }

    /**
     * Computes a 110x80 RSSI grid (dBm, Float.NaN outside painted rooms).
     * When [anchorMeasured] is true (e.g. current router view), applies smooth local residual
     * anchoring to measured [points] so recorded measurements remain faithful.
     */
    fun computeGrid(
        plan: FloorPlan,
        params: RfParams,
        points: List<Readings.Point> = emptyList(),
        anchorMeasured: Boolean = false
    ): FloatArray {
        val grid = FloatArray(GRID_W * GRID_H) { Float.NaN }
        val doors = PlanGeometry.doorways(plan)
        val n = params.pathLossExponent.coerceIn(1.6f, 4.5f)
        val tx = params.txPowerDbm.coerceIn(-55f, -20f)
        val hasExtra = params.extraNodeX != null && params.extraNodeZ != null

        // Optional per-point residual offsets relative to raw physical model
        val residuals = if (anchorMeasured && points.isNotEmpty()) {
            FloatArray(points.size) { idx ->
                val pt = points[idx]
                val pred = predictAt(plan, doors, params, n, tx, hasExtra, pt.x, pt.z)
                (pt.rssi - pred).coerceIn(-18f, 18f)
            }
        } else null

        val pointRooms = if (residuals != null) {
            IntArray(points.size) { plan.roomAt(points[it].x, points[it].z) }
        } else null

        for (i in 0 until GRID_W * GRID_H) {
            val x = (i % GRID_W + 0.5f) / 10f
            val z = (i / GRID_W + 0.5f) / 10f
            val room = plan.roomAt(x, z)
            if (room < 0) continue

            var rssi = predictAt(plan, doors, params, n, tx, hasExtra, x, z)

            if (residuals != null && pointRooms != null) {
                var weightSum = 0f
                var corrSum = 0f
                for (k in points.indices) {
                    if (pointRooms[k] != room) continue
                    val dx = points[k].x - x
                    val dz = points[k].z - z
                    val q = dx * dx + dz * dz
                    if (q >= 6.25f) continue
                    val w = (6.25f - q) / (0.08f + q)
                    weightSum += w
                    corrSum += residuals[k] * w
                }
                if (weightSum > 0f) {
                    val blend = min(1f, weightSum / (weightSum + 1.5f))
                    rssi += (corrSum / weightSum) * blend
                }
            }
            grid[i] = rssi.coerceIn(-96f, -25f)
        }
        return grid
    }

    private fun predictAt(
        plan: FloorPlan,
        doors: List<PlanGeometry.Doorway>,
        params: RfParams,
        n: Float,
        tx: Float,
        hasExtra: Boolean,
        x: Float,
        z: Float
    ): Float {
        val primary = singleSourceRssi(plan, doors, params, n, tx, params.routerX, params.routerZ, x, z)
        if (!hasExtra) return primary
        val secondary = singleSourceRssi(
            plan,
            doors,
            params,
            n,
            params.extraNodeTxPowerDbm.coerceIn(-55f, -20f),
            params.extraNodeX!!,
            params.extraNodeZ!!,
            x,
            z
        )
        return max(primary, secondary)
    }

    private fun singleSourceRssi(
        plan: FloorPlan,
        doors: List<PlanGeometry.Doorway>,
        params: RfParams,
        n: Float,
        tx: Float,
        sx: Float,
        sz: Float,
        x: Float,
        z: Float
    ): Float {
        val dist = hypot((x - sx).toDouble(), (z - sz).toDouble()).toFloat()
        val dEff = max(0.55f, dist)
        val pathLoss = 10f * n * log10(dEff.toDouble()).toFloat()
        val wallLoss = traceWallLoss(plan, doors, params, sx, sz, x, z, dist)
        return tx - pathLoss - wallLoss
    }

    /**
     * Marches along the segment from source to target and sums wall attenuations across
     * room transitions, skipping crossings that pass through rendered PlanGeometry doorways.
     */
    internal fun traceWallLoss(
        plan: FloorPlan,
        doors: List<PlanGeometry.Doorway>,
        params: RfParams,
        sx: Float,
        sz: Float,
        tx: Float,
        tz: Float,
        dist: Float
    ): Float {
        if (dist < 0.05f) return 0f
        val steps = max(4, (dist * 10f).roundToInt())
        var loss = 0f
        var prevRoom = plan.roomAt(sx, sz)
        var prevX = sx
        var prevZ = sz
        for (s in 1..steps) {
            val u = s.toFloat() / steps
            val cx = sx + (tx - sx) * u
            val cz = sz + (tz - sz) * u
            val curRoom = plan.roomAt(cx, cz)
            if (curRoom != prevRoom) {
                val mx = (prevX + cx) * 0.5f
                val mz = (prevZ + cz) * 0.5f
                val inDoorway = prevRoom >= 0 && curRoom >= 0 && isNearDoorway(doors, prevRoom, curRoom, mx, mz)
                if (!inDoorway) {
                    val pairIdx = FloorPlan.wallPairIndex(prevRoom, curRoom)
                    val pairLoss = params.wallLossByPair[pairIdx]
                        ?: defaultWallLossDb(plan.wallMaterial(prevRoom, curRoom))
                    // Avoid double-charging thin corner clips; cap exterior hole transitions gently.
                    loss += if (prevRoom < 0 || curRoom < 0) pairLoss * 0.6f else pairLoss
                }
                prevRoom = curRoom
            }
            prevX = cx
            prevZ = cz
        }
        return loss
    }

    private fun isNearDoorway(
        doors: List<PlanGeometry.Doorway>,
        roomA: Int,
        roomB: Int,
        mx: Float,
        mz: Float
    ): Boolean {
        for (d in doors) {
            val matchRooms = (d.roomA == roomA && d.roomB == roomB) || (d.roomA == roomB && d.roomB == roomA)
            if (!matchRooms) continue
            if (d.horizontal) {
                if (abs(mz - d.line) <= 0.25f && mx >= d.from && mx <= d.to) return true
            } else {
                if (abs(mx - d.line) <= 0.25f && mz >= d.from && mz <= d.to) return true
            }
        }
        return false
    }

    fun roomAverages(grid: FloatArray, plan: FloorPlan): Map<Int, Float> {
        val sums = DoubleArray(4)
        val counts = IntArray(4)
        for (i in 0 until GRID_W * GRID_H) {
            val v = grid[i]
            if (!v.isFinite()) continue
            val x = (i % GRID_W + 0.5f) / 10f
            val z = (i / GRID_W + 0.5f) / 10f
            val r = plan.roomAt(x, z)
            if (r in 0..3) {
                sums[r] += v
                counts[r]++
            }
        }
        val out = LinkedHashMap<Int, Float>()
        for (r in 0..3) {
            if (counts[r] > 0) out[r] = (sums[r] / counts[r]).toFloat()
        }
        return out
    }

    fun renderBitmap(grid: FloatArray, alpha: Int = 148): Bitmap {
        val pixels = IntArray(GRID_W * GRID_H)
        val aMask = (alpha.coerceIn(40, 220)) shl 24
        for (i in pixels.indices) {
            val v = grid[i]
            if (!v.isFinite()) continue
            pixels[i] = (Readings.hue(v) and 0xFFFFFF) or aMask
        }
        return Bitmap.createBitmap(pixels, GRID_W, GRID_H, Bitmap.Config.ARGB_8888)
    }
}
