package dev.wifidiorama.ai

import dev.wifidiorama.FloorPlan
import dev.wifidiorama.PlanGeometry
import dev.wifidiorama.Readings
import dev.wifidiorama.SignalTrend
import dev.wifidiorama.radio.RadioMap
import dev.wifidiorama.radio.WifiSurvey
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Strictly allowlisted Home RF Snapshot builder and privacy firewall.
 *
 * ABSOLUTE PRIVACY INVARIANT:
 * Never transmits raw BSSIDs, SSIDs, MAC addresses, 32-hex hashed AP tokens,
 * GPS coordinates, or API keys. Only relative 11x8 grid coordinates, room names,
 * aggregate channel counts, and numeric RSSI/frequency/link-speed metrics are allowed.
 */
object WifiEvidence {
    private val MAC_COLON = Regex("\\b[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){5}\\b")
    private val MAC_HYPHEN = Regex("\\b[0-9a-fA-F]{2}(-[0-9a-fA-F]{2}){5}\\b")
    private val HEX_TOKEN_32 = Regex("\\b[0-9a-f]{32}\\b")
    private val GPS_PAIR = Regex("(?i)(?:lat|lng|lon|latitude|longitude|gps)\\s*[:=]\\s*-?\\d+\\.\\d+")
    private val GPS_DECIMAL = Regex("\\b-?(?:[1-8]?\\d\\.\\d{5,}|90\\.0{5,})\\s*,\\s*-?(?:1[0-7]\\d\\.\\d{5,}|[1-9]?\\d\\.\\d{5,})\\b")
    private val SSID_BSSID_KEY = Regex("(?i)\\b(?:bssid|ssid|mac_address)\\s*[:=]")

    fun sanitizeText(raw: String, maxLen: Int = 200): String {
        val cleaned = raw
            .replace(MAC_COLON, "[已脱敏]")
            .replace(MAC_HYPHEN, "[已脱敏]")
            .replace(HEX_TOKEN_32, "[已脱敏]")
            .replace(GPS_PAIR, "[已脱敏]")
            .replace(GPS_DECIMAL, "[已脱敏]")
            .replace(SSID_BSSID_KEY, "[已脱敏]")
            .replace(Regex("[\\p{C}]+"), " ")
            .trim()
        return cleaned.take(maxLen)
    }

    fun containsSensitiveData(payload: String, activeKey: String? = null): Boolean {
        if (containsApiKey(payload, activeKey)) return true
        if (MAC_COLON.containsMatchIn(payload)) return true
        if (MAC_HYPHEN.containsMatchIn(payload)) return true
        if (HEX_TOKEN_32.containsMatchIn(payload)) return true
        if (GPS_PAIR.containsMatchIn(payload)) return true
        if (GPS_DECIMAL.containsMatchIn(payload)) return true
        if (SSID_BSSID_KEY.containsMatchIn(payload)) return true
        return false
    }

    fun assertPrivacySafe(payload: String, activeKey: String? = null) {
        if (containsApiKey(payload, activeKey)) {
            throw OpenAiException("待发送内容疑似包含 API Key，已阻止发送。")
        }
        if (MAC_COLON.containsMatchIn(payload) ||
            MAC_HYPHEN.containsMatchIn(payload) ||
            HEX_TOKEN_32.containsMatchIn(payload) ||
            SSID_BSSID_KEY.containsMatchIn(payload)
        ) {
            throw OpenAiException("检测到疑似热点标识（MAC/BSSID/SSID），已阻止发送以保护隐私。")
        }
        if (GPS_PAIR.containsMatchIn(payload) || GPS_DECIMAL.containsMatchIn(payload)) {
            throw OpenAiException("检测到疑似地理坐标，已阻止发送以保护隐私。")
        }
    }

    private fun fmt(v: Float, places: Int = 1): String = String.format(Locale.US, "%.${places}f", v)
    private fun fmtD(v: Double, places: Int = 1): String = String.format(Locale.US, "%.${places}f", v)

    fun floorPlanSummary(plan: FloorPlan): String = buildString {
        appendLine("户型坐标系：11×8 相对网格（X=0..11 从左到右，Z=0..8 从上到下），${if (plan.custom()) "自绘户型" else "样板户型"}。")
        append("房间列表：")
        val rooms = mutableListOf<String>()
        for (id in 0..3) {
            if (!plan.hasRoom(id)) continue
            val area = roomTileCount(plan, id)
            val c = plan.center(id)
            val centerStr = if (c != null) "(${fmt(c[0])},${fmt(c[1])})" else "未知"
            rooms.add("[$id]${sanitizeText(plan.roomName(id), 8)}(${area}格,中心$centerStr)")
        }
        appendLine(rooms.joinToString("，").ifEmpty { "空户型" })

        if (plan.hasRouter()) {
            val rRoom = plan.roomAt(plan.routerX(), plan.routerZ())
            appendLine(
                "路由器位置：(${fmt(plan.routerX())}, ${fmt(plan.routerZ())})，位于[${rRoom}]${sanitizeText(plan.roomName(rRoom), 8)}。"
            )
        } else {
            appendLine("路由器位置：未标注（可结合信号强弱分布反推）。")
        }

        val doors = PlanGeometry.doorways(plan)
        if (doors.isNotEmpty()) {
            val adj = doors.map { d ->
                val mat = FloorPlan.wallMaterialName(plan.wallMaterial(d.roomA, d.roomB))
                "[${d.roomA}]${sanitizeText(plan.roomName(d.roomA), 8)}↔[${d.roomB}]${sanitizeText(plan.roomName(d.roomB), 8)}(门中心${fmt(d.midX)},${fmt(d.midZ)},$mat)"
            }.distinct()
            appendLine("相邻与墙体：" + adj.joinToString("；"))
        }

        if (plan.custom()) {
            val furn = mutableListOf<String>()
            for (i in 0 until FloorPlan.SIZE) {
                val code = plan.item(i)
                if (code == 0) continue
                val kind = if (code > FloorPlan.TURNED) code - FloorPlan.TURNED else code
                val name = when (kind) {
                    FloorPlan.SOFA -> "沙发"
                    FloorPlan.TABLE -> "圆桌"
                    FloorPlan.BED -> "床"
                    FloorPlan.PLANT -> "绿植"
                    else -> "家具"
                }
                val x = i % FloorPlan.W
                val z = i / FloorPlan.W
                val rot = if (code > FloorPlan.TURNED) "竖向" else "横向"
                furn.add("$name($x,$z,$rot)")
            }
            if (furn.isNotEmpty()) {
                appendLine("家具：" + furn.take(24).joinToString("、"))
            }
            appendLine("11×8 网格（.=空，0-3=房间ID）：")
            for (z in 0 until FloorPlan.D) {
                val row = CharArray(FloorPlan.W) { x ->
                    val r = plan.tile(x, z)
                    if (r < 0) '.' else ('0' + r)
                }
                appendLine(String(row))
            }
        }
    }.trimEnd()

    fun readingsSummary(plan: FloorPlan, points: List<Readings.Point>): String = buildString {
        if (points.isEmpty()) {
            append("实测信号点：暂无采样点。")
            return@buildString
        }
        appendLine("实测信号点：共 ${points.size} 个（单位 dBm，越接近 0 越强；-55 以上强，-67 以上良好，-77 以上偏弱，低于 -77 弱）。")
        for (id in 0..3) {
            if (!plan.hasRoom(id)) continue
            val inRoom = points.filter { plan.roomAt(it.x, it.z) == id }
            if (inRoom.isEmpty()) {
                appendLine("· [$id]${sanitizeText(plan.roomName(id), 8)}：0 个采样点（未覆盖）")
                continue
            }
            val min = inRoom.minOf { it.rssi }
            val max = inRoom.maxOf { it.rssi }
            val avg = inRoom.map { it.rssi }.average()
            val b24 = inRoom.count { it.frequencyMHz in 1..2999 }
            val b5 = inRoom.count { it.frequencyMHz in 3000..5924 }
            val b6 = inRoom.count { it.frequencyMHz >= 5925 }
            val speeds = inRoom.mapNotNull { it.speedMbps.takeIf { s -> s > 0 } }
            val speedStr = if (speeds.isNotEmpty()) "，均值速率 ${speeds.average().toInt()} Mbps" else ""
            val bandStr = buildList {
                if (b24 > 0) add("2.4G×$b24")
                if (b5 > 0) add("5G×$b5")
                if (b6 > 0) add("6G×$b6")
            }.joinToString("/").let { if (it.isNotEmpty()) "，频段[$it]" else "" }
            appendLine(
                "· [$id]${sanitizeText(plan.roomName(id), 8)}：${inRoom.size} 点，均值 ${fmtD(avg)} dBm（$min ~ $max dBm）$bandStr$speedStr"
            )
        }
        // Highlight steepest local RSSI gradients (possible thick wall or obstruction)
        var maxGrad = 0f
        var gradDesc = ""
        val sample = points.takeLast(48)
        for (i in sample.indices) {
            for (j in i + 1 until sample.size) {
                val a = sample[i]
                val b = sample[j]
                val dist = hypot((a.x - b.x).toDouble(), (a.z - b.z).toDouble()).toFloat()
                if (dist in 0.5f..3.5f) {
                    val drop = abs(a.rssi - b.rssi) / dist
                    if (drop > maxGrad && abs(a.rssi - b.rssi) >= 8) {
                        maxGrad = drop
                        val ra = sanitizeText(plan.roomName(plan.roomAt(a.x, a.z)), 8)
                        val rb = sanitizeText(plan.roomName(plan.roomAt(b.x, b.z)), 8)
                        gradDesc = "$ra(${fmt(a.x)},${fmt(a.z)},${a.rssi}dBm) → $rb(${fmt(b.x)},${fmt(b.z)},${b.rssi}dBm)，落差 ${abs(a.rssi - b.rssi)} dB"
                    }
                }
            }
        }
        if (gradDesc.isNotEmpty()) {
            appendLine("最大信号落差：$gradDesc")
        }
        appendLine("采样点明细（最多最近 36 点）：")
        for (p in points.takeLast(36)) {
            val rid = plan.roomAt(p.x, p.z)
            val freq = if (p.frequencyMHz > 0) " ${fmt(p.frequencyMHz / 1000f)}G" else ""
            val spd = if (p.speedMbps > 0) " ${p.speedMbps}Mbps" else ""
            appendLine("  (${fmt(p.x)},${fmt(p.z)}) [$rid]${sanitizeText(plan.roomName(rid), 8)} ${p.rssi}dBm$freq$spd")
        }
    }.trimEnd()

    fun liveTrendSummary(link: WifiSurvey.Link?, stats: SignalTrend.TrendStats?): String = buildString {
        if (link == null) {
            appendLine("当前连接：未连接 Wi-Fi。")
        } else {
            val freqStr = if (link.frequency > 0) "${fmt(link.frequency / 1000f)} GHz" else "频段未知"
            val spdStr = if (link.speed > 0) "${link.speed} Mbps" else "速率未知"
            appendLine("当前连接：${link.rssi} dBm · $freqStr · 链路 $spdStr。")
        }
        if (stats != null && stats.count > 0) {
            appendLine(
                "近期信号趋势（最近 ${stats.count} 次）：均值 ${fmt(stats.avgRssi)} dBm，" +
                    "范围 ${stats.minRssi}~${stats.maxRssi} dBm，波动标准差 ${fmt(stats.stdDevRssi)} dB，" +
                    "单步最大骤降 ${stats.maxDropDb} dB，频段切换 ${stats.bandSwitches} 次。"
            )
            append("序列(dBm)：" + stats.recentRssi.takeLast(20).joinToString(","))
        }
    }.trimEnd()

    fun channelSummary(summary: WifiSurvey.ChannelSummary?): String {
        if (summary == null || summary.totalFreshAps == 0) {
            return "周边信道汇总：尚未执行主动扫描（仅统计频段/信道数量，不采集热点名或 MAC）。"
        }
        return buildString {
            append("周边信道汇总（已完全匿名，不含热点名或 MAC）：")
            append("共观测 ${summary.totalFreshAps} 个活跃信号，")
            append("2.4 GHz ${summary.band24Count} 个，5 GHz ${summary.band5Count} 个")
            if (summary.band6Count > 0) append("，6 GHz ${summary.band6Count} 个")
            append("，最强周边信号 ${summary.strongestNeighborDbm} dBm。")
            if (summary.busiest24Channel > 0) {
                append(" 2.4G 最拥挤信道 CH${summary.busiest24Channel}(${summary.busiest24Count}个)。")
            }
            if (summary.busiest5Channel > 0) {
                append(" 5G 最拥挤信道 CH${summary.busiest5Channel}(${summary.busiest5Count}个)。")
            }
        }
    }

    fun radioDiagnosticsSummary(plan: FloorPlan, diag: RadioMap.Diagnostics?): String {
        if (diag == null) return "房间指纹诊断：暂无标定数据。"
        return buildString {
            appendLine("房间指纹状态（不含任何 BSSID/MAC/散列令牌）：")
            val counts = (0..3).filter { plan.hasRoom(it) }.map { id ->
                "[$id]${sanitizeText(plan.roomName(id), 8)}:${diag.roomSampleCounts[id] ?: 0}份"
            }
            appendLine("各房间样本数（每间上限 ${RadioMap.PER_ROOM}）：" + counts.joinToString("，"))
            if (diag.pairwiseRoomDistance.isNotEmpty()) {
                val pairs = diag.pairwiseRoomDistance.entries.map { (k, v) ->
                    val parts = k.split("-")
                    val a = parts.getOrNull(0)?.toIntOrNull() ?: -1
                    val b = parts.getOrNull(1)?.toIntOrNull() ?: -1
                    val dStr = if (v.isFinite()) fmtD(v) else "无重叠"
                    "${sanitizeText(plan.roomName(a), 8)}↔${sanitizeText(plan.roomName(b), 8)}=$dStr"
                }
                appendLine("房间间最小指纹距离（越小越容易混淆，判定要求领先 ≥3.0）：" + pairs.joinToString("；"))
            }
            appendLine("最近一次识别状态：${diag.rejectReason}，观测有效热点数量 ${diag.observedApCount} 个。")
            if (diag.bestRoom >= 0) {
                val bestName = sanitizeText(plan.roomName(diag.bestRoom), 8)
                val secondStr = if (diag.secondRoom >= 0 && diag.secondCost.isFinite()) {
                    "，次佳 [${diag.secondRoom}]${sanitizeText(plan.roomName(diag.secondRoom), 8)} 代价 ${fmtD(diag.secondCost)}" +
                        "（差值 ${fmtD(diag.margin)}）"
                } else ""
                appendLine(
                    "最佳候选：[${diag.bestRoom}]$bestName 代价 ${fmtD(diag.bestCost)}" +
                        "（匹配阈 ≤11.0，共同热点 ${diag.bestSharedAps}，重叠率 ${fmtD(diag.bestOverlap * 100, 0)}%）$secondStr"
                )
            }
        }.trimEnd()
    }

    fun buildHomeSnapshot(
        plan: FloorPlan,
        points: List<Readings.Point>,
        link: WifiSurvey.Link?,
        trendStats: SignalTrend.TrendStats?,
        channel: WifiSurvey.ChannelSummary?,
        radioDiag: RadioMap.Diagnostics?
    ): String {
        val text = listOf(
            floorPlanSummary(plan),
            readingsSummary(plan, points),
            liveTrendSummary(link, trendStats),
            channelSummary(channel),
            radioDiagnosticsSummary(plan, radioDiag)
        ).filter { it.isNotBlank() }.joinToString("\n\n")
        assertPrivacySafe(text)
        return text
    }

    private fun roomTileCount(plan: FloorPlan, id: Int): Int {
        if (!plan.custom()) {
            return when (id) {
                0, 1 -> 24
                else -> 20
            }
        }
        var n = 0
        for (z in 0 until FloorPlan.D) {
            for (x in 0 until FloorPlan.W) {
                if (plan.tile(x, z) == id) n++
            }
        }
        return n
    }
}
