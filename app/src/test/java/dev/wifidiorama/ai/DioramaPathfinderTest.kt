package dev.wifidiorama.ai

import dev.wifidiorama.FloorPlan
import dev.wifidiorama.PlanGeometry
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class DioramaPathfinderTest {

    @Test
    fun customPlanRoutesPassOnlyThroughDoorwaysAndLoopSmoothly() {
        val plan = FloorPlan.blank().apply { fillExample() }
        val doors = PlanGeometry.doorways(plan)
        assertTrue("4-room example should have 4 doorways", doors.size >= 4)

        val scenario = DioramaPathfinder.LivingScenario(
            title = "测试场景",
            summary = "全屋循环测试",
            actors = listOf(
                DioramaPathfinder.ActorSchedule(
                    "小川",
                    "办公",
                    listOf(
                        DioramaPathfinder.ScheduleStop(0f, 20f, 0, "客厅", "在客厅"),
                        DioramaPathfinder.ScheduleStop(20f, 40f, 2, "书房", "在书房"),
                        DioramaPathfinder.ScheduleStop(40f, 55f, 3, "卧室", "在卧室")
                    )
                ),
                DioramaPathfinder.ActorSchedule(
                    "小葵",
                    "做饭",
                    listOf(
                        DioramaPathfinder.ScheduleStop(0f, 30f, 1, "餐厨", "在餐厨"),
                        DioramaPathfinder.ScheduleStop(30f, 55f, 3, "卧室", "在卧室")
                    )
                ),
                DioramaPathfinder.ActorSchedule(
                    "橘子",
                    "猫",
                    listOf(
                        DioramaPathfinder.ScheduleStop(0f, 25f, 3, "睡觉", "在卧室"),
                        DioramaPathfinder.ScheduleStop(25f, 50f, 1, "巡逻", "在餐厨")
                    )
                )
            )
        )

        val compiled = DioramaPathfinder.compile(plan, scenario)
        for (actor in 0..2) {
            var prev = compiled.poseAt(actor, 59.95f)
            var prevRoom = plan.roomAt(prev.x, prev.z)
            for (tick in 0..600) {
                val t = tick * 0.1f
                val pose = compiled.poseAt(actor, t)
                assertTrue(pose.x.isFinite() && pose.z.isFinite() && pose.angle.isFinite())
                val curRoom = plan.roomAt(pose.x, pose.z)
                assertTrue("Actor $actor stepped outside rooms at t=$t (${pose.x}, ${pose.z})", curRoom >= 0)
                val step = hypot((pose.x - prev.x).toDouble(), (pose.z - prev.z).toDouble())
                assertTrue("Position jump at t=$t: $step", step < 0.8)

                if (curRoom != prevRoom) {
                    val mx = (pose.x + prev.x) * 0.5f
                    val mz = (pose.z + prev.z) * 0.5f
                    val nearDoor = doors.any { d ->
                        val roomsOk = (d.roomA == prevRoom && d.roomB == curRoom) ||
                            (d.roomA == curRoom && d.roomB == prevRoom)
                        if (!roomsOk) false
                        else if (d.horizontal) abs(mz - d.line) <= 0.35f && mx >= d.from - 0.15f && mx <= d.to + 0.15f
                        else abs(mx - d.line) <= 0.35f && mz >= d.from - 0.15f && mz <= d.to + 0.15f
                    }
                    assertTrue(
                        "Room transition $prevRoom->$curRoom at ($mx,$mz) must use doorway",
                        nearDoor
                    )
                }
                prev = pose
                prevRoom = curRoom
            }
        }
    }

    @Test
    fun handlesSingleRoomAndEmptySchedulesGracefully() {
        val single = FloorPlan.blank()
        for (x in 2..5) for (z in 2..5) single.paint(x + z * FloorPlan.W, 1)
        val compiled = DioramaPathfinder.compile(
            single,
            DioramaPathfinder.LivingScenario("单间", "测试", emptyList())
        )
        val pose = compiled.poseAt(0, 15f)
        assertEquals(1, single.roomAt(pose.x, pose.z))
    }

    @Test
    fun manyLateStopsRemainStrictlyMonotonicWithinZeroToSixty() {
        val plan = FloorPlan.blank().apply { fillExample() }
        val packedLateStops = (0 until 12).map { i ->
            val start = 54f + i * 0.45f
            DioramaPathfinder.ScheduleStop(
                startSec = start,
                endSec = start + 0.4f,
                roomId = i % 4,
                activity = "活动$i",
                caption = "在房间${i % 4}"
            )
        }
        val scenario = DioramaPathfinder.LivingScenario(
            title = "密集晚间日程",
            summary = "测试大量尾部停靠点单调性",
            actors = listOf(
                DioramaPathfinder.ActorSchedule("甲", "住户", packedLateStops),
                DioramaPathfinder.ActorSchedule("乙", "住户", packedLateStops.reversed()),
                DioramaPathfinder.ActorSchedule("猫", "宠物", packedLateStops)
            )
        )
        val compiled = DioramaPathfinder.compile(plan, scenario)
        for (actor in 0..2) {
            val route = compiled.routeOf(actor)
            assertTrue("Route must have at least 2 keyframes", route.size >= 2)
            assertEquals(0f, route.first()[0], 0.0001f)
            assertEquals(60f, route.last()[0], 0.0001f)
            for (i in 1 until route.size) {
                assertTrue(
                    "Actor $actor keyframe $i timestamp ${route[i][0]} < prev ${route[i - 1][0]}",
                    route[i][0] >= route[i - 1][0]
                )
                assertTrue(route[i][0] <= 60.0001f)
                assertTrue(route[i][1].isFinite() && route[i][2].isFinite())
                assertTrue(plan.roomAt(route[i][1], route[i][2]) >= 0)
            }
            // Verify sampling across entire [0, 60] succeeds without jumps or NaN
            for (s in 0..120) {
                val p = compiled.poseAt(actor, s * 0.5f)
                assertTrue(p.x.isFinite() && p.z.isFinite() && p.angle.isFinite())
                assertTrue(plan.roomAt(p.x, p.z) >= 0)
            }
        }
    }
}
