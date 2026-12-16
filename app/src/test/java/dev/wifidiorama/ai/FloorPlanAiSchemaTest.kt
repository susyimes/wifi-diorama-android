package dev.wifidiorama.ai

import dev.wifidiorama.FloorPlan
import dev.wifidiorama.Readings
import dev.wifidiorama.Shapes
import org.junit.Assert.*
import org.junit.Test

class FloorPlanAiSchemaTest {

    @Test
    fun parsesGeneratedFloorPlanWithRouterWallsAndRoundTripsV2() {
        val json = """```json
        {
          "summary": "生成南向两室一厅，路由器在客厅电视墙",
          "roomNames": ["客厅", "餐厨", "书房", "主卧"],
          "gridRows": [
            "11111122222",
            "11111122222",
            "11111122222",
            "11111122222",
            "00000033333",
            "00000033333",
            "00000033333",
            "00000033333"
          ],
          "furniture": [
            {"kind": "sofa", "x": 1, "z": 6, "turned": false},
            {"kind": "table", "x": 3, "z": 2, "turned": false},
            {"kind": "bed", "x": 8, "z": 5, "turned": true},
            {"kind": "plant", "x": 10, "z": 0, "turned": false}
          ],
          "hasRouter": true,
          "routerX": 3.5,
          "routerZ": 4.5,
          "wallMaterials": [
            {"roomA": 0, "roomB": 3, "material": "concrete"},
            {"roomA": 0, "roomB": 1, "material": "glass"}
          ]
        }
        ```"""
        val res = WifiAiSchemas.parseFloorPlanResult(json)
        val p = res.plan
        assertTrue(p.custom())
        assertEquals(88, p.area())
        assertEquals("主卧", p.roomName(3))
        assertTrue(p.hasRouter())
        assertEquals(3.5f, p.routerX(), 0.01f)
        assertEquals(4.5f, p.routerZ(), 0.01f)
        assertEquals(FloorPlan.WALL_CONCRETE, p.wallMaterial(0, 3))
        assertEquals(FloorPlan.WALL_GLASS, p.wallMaterial(0, 1))

        val encoded = p.encode()
        assertTrue(encoded.startsWith("2|"))
        val decoded = FloorPlan.decode(encoded)
        assertEquals(encoded, decoded.encode())
        assertTrue(decoded.hasRouter())
        assertEquals(FloorPlan.WALL_CONCRETE, decoded.wallMaterial(3, 0))

        // Verify 3D mesh generation with custom router & walls stays finite
        val mesh = Shapes()
        decoded.build(mesh)
        assertTrue(mesh.size > 0)
        assertEquals(0, mesh.size % (3 * Shapes.STRIDE))
        for (i in 0 until mesh.size) assertTrue(mesh.data[i].isFinite())

        // Erasing the tile containing router automatically clears router
        assertTrue(decoded.erase(3 + 4 * FloorPlan.W, false))
        assertFalse(decoded.hasRouter())
    }

    @Test
    fun parsesOptimizerConciergeCoachAndScenarioSchemas() {
        val plan = FloorPlan.blank().apply { fillExample() }

        val coachJson = """{
          "coverageStatus": "卧室尚未采样",
          "nextRoomId": 3,
          "nextRoomName": "卧室",
          "nextX": 8.5,
          "nextZ": 6.0,
          "nextReason": "补齐承重墙另一侧数据",
          "signalTrendNote": "近 30 次读数稳定在 -55 dBm 左右",
          "anomalyWarning": "无明显异常",
          "tips": ["保持手机远离身体遮挡", "原地停留2秒再记录"]
        }"""
        val coach = WifiAiSchemas.parseSurveyCoachResult(coachJson, plan)
        assertEquals(3, coach.nextRoomId)
        assertEquals(8.5f, coach.nextX, 0.01f)
        assertEquals(2, coach.tips.size)

        val optJson = """{
          "summary": "客厅与卧室间隔承重墙，建议居中放置",
          "inferredRouterX": 2.5,
          "inferredRouterZ": 5.5,
          "txPowerDbm": -33,
          "pathLossExponent": 2.7,
          "wallLosses": [
            {"roomA": 0, "roomB": 3, "material": "concrete", "lossDb": 13.5, "reason": "承重墙"}
          ],
          "deadZones": [
            {"x": 9.8, "z": 6.8, "label": "卧室角落盲区", "detail": "穿墙叠加距离衰减"}
          ],
          "proposals": [
            {"title": "移至客厅靠走廊口", "kind": "move_router", "roomId": 0, "x": 5.2, "z": 4.8,
             "estimatedGainDb": 9.5, "rationale": "减少穿墙斜入射", "caveats": "需预留电源插座"},
            {"title": "书房增设 Mesh", "kind": "add_mesh", "roomId": 2, "x": 7.5, "z": 2.5,
             "estimatedGainDb": 14.0, "rationale": "全屋 5GHz 覆盖", "caveats": "建议有线回程"}
          ]
        }"""
        val opt = WifiAiSchemas.parseOptimizerResult(optJson, plan)
        assertEquals(1, opt.wallLosses.size)
        assertEquals(1, opt.deadZones.size)
        assertEquals(2, opt.proposals.size)
        assertEquals("add_mesh", opt.proposals[1].kind)

        val conciergeJson = """{
          "grade": "B",
          "summary": "客厅强，卧室偏弱",
          "reply": "建议将路由器向走廊中轴移动 1.5 米。",
          "roomVerdicts": [
            {"roomId": 0, "roomName": "客厅", "rating": "强", "suitableFor": "4K/电竞", "issue": "无"}
          ],
          "rootCauses": ["主路由靠外墙偏置"],
          "actions": [
            {"type": "focus_room", "roomId": 3, "x": 8.5, "z": 5.8, "label": "查看卧室"},
            {"type": "preview_router", "roomId": 0, "x": 5.2, "z": 4.8, "label": "预览新位"}
          ]
        }"""
        val conc = WifiAiSchemas.parseConciergeResult(conciergeJson)
        assertEquals("B", conc.grade)
        assertEquals(2, conc.actions.size)
        assertEquals("focus_room", conc.actions[0].type)

        val fpJson = """{
          "diagnosis": "客厅与餐厨开放打通，导致领先差值不足 3",
          "collidingRooms": "客厅 ↔ 餐厨",
          "recommendedSteps": [
            {"roomId": 0, "roomName": "客厅", "spotHint": "南侧沙发最远角", "reason": "拉大主路由 RSSI 差异"}
          ]
        }"""
        val fp = WifiAiSchemas.parseFingerprintCoachResult(fpJson)
        assertEquals(1, fp.recommendedSteps.size)

        val scenarioJson = """{
          "title": "晚间居家用网实景",
          "summary": "客厅追剧流畅，卧室打游戏偏卡",
          "actors": [
            {"name": "阿川", "role": "办公", "stops": [
              {"startSec": 0, "endSec": 30, "roomId": 2, "activity": "开会", "caption": "书房视频会议流畅"},
              {"startSec": 30, "endSec": 60, "roomId": 0, "activity": "休息", "caption": "客厅看 4K 影片"}
            ]},
            {"name": "阿葵", "role": "追剧", "stops": [
              {"startSec": 0, "endSec": 35, "roomId": 3, "activity": "刷剧", "caption": "卧室角落信号偏弱"},
              {"startSec": 35, "endSec": 60, "roomId": 1, "activity": "喝水", "caption": "餐厨信号良好"}
            ]},
            {"name": "奶橘", "role": "橘猫", "stops": [
              {"startSec": 0, "endSec": 60, "roomId": 0, "activity": "巡逻", "caption": "在客厅地毯打盹"}
            ]}
          ]
        }"""
        val compiled = WifiAiSchemas.parseLivingScenarioResult(
            scenarioJson,
            plan,
            listOf(Readings.Point(8.5f, 5.8f, -79))
        )
        assertEquals("阿川", compiled.actorName(0))
        assertTrue(compiled.captionAt(1, 10f).contains("-79 dBm"))
    }

    @Test
    fun allSixWorkflowSchemasSatisfyOpenAiStrictModeRecursively() {
        val allSchemas = listOf(
            WifiAiSchemas.FLOOR_PLAN_SCHEMA,
            WifiAiSchemas.SURVEY_COACH_SCHEMA,
            WifiAiSchemas.OPTIMIZER_SCHEMA,
            WifiAiSchemas.CONCIERGE_SCHEMA,
            WifiAiSchemas.FINGERPRINT_COACH_SCHEMA,
            WifiAiSchemas.LIVING_SCENARIO_SCHEMA
        )
        for (schema in allSchemas) {
            assertTrue("${schema.name} must set strict=true", schema.strict)
            assertTrue(schema.name.isNotBlank())
            assertStrictNode(schema.name, schema.schema)
        }
    }

    private fun assertStrictNode(path: String, node: org.json.JSONObject) {
        val type = node.optString("type")
        assertTrue("$path must declare type", type.isNotBlank())
        when (type) {
            "object" -> {
                assertFalse(
                    "$path must set additionalProperties=false for strict mode",
                    node.optBoolean("additionalProperties", true)
                )
                assertTrue("$path must explicitly include additionalProperties", node.has("additionalProperties"))
                val props = node.getJSONObject("properties")
                val propKeys = mutableSetOf<String>()
                val it = props.keys()
                while (it.hasNext()) propKeys.add(it.next())
                val reqArr = node.getJSONArray("required")
                val reqKeys = mutableSetOf<String>()
                for (i in 0 until reqArr.length()) reqKeys.add(reqArr.getString(i))
                assertEquals("$path required keys must match properties exactly", propKeys, reqKeys)
                for (k in propKeys) {
                    assertStrictNode("$path.$k", props.getJSONObject(k))
                }
            }
            "array" -> {
                val items = node.getJSONObject("items")
                assertStrictNode("$path[]", items)
            }
        }
    }
}
