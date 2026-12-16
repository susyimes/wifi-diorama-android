package dev.wifidiorama.ai

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.wifidiorama.FloorPlan
import dev.wifidiorama.Readings
import dev.wifidiorama.SignalTrend
import dev.wifidiorama.Stage
import dev.wifidiorama.radio.WifiSurvey
import java.util.Locale

/**
 * Orchestrates all 6 LLM-driven workflows for Wi-Fi Diorama:
 * A. Photo / Text FloorPlan Generator & Conversational Editor
 * B. Adaptive Guided Site Survey Coach & Live SignalTrend Narrator
 * C. Semantic Wall-Attenuation Inference & Router/Mesh Placement Optimizer (with 3D preview)
 * D. Whole-Home Wi-Fi Audit & Interactive Multi-Turn Spatial Concierge
 * E. Room Fingerprinting Localization Coach
 * F. Living 3D Diorama Storytelling (Custom-Home Simulation)
 */
class WifiAiController(
    private val coordinator: AiCoordinator
) {
    interface Host {
        fun floorPlan(): FloorPlan
        fun readings(): Readings
        fun wifiSurvey(): WifiSurvey
        fun signalTrend(): SignalTrend
        fun stage(): Stage
        fun switchToDemoMode()
        fun switchToRealMode()
        fun updateFloorPlanMeta(updated: FloorPlan)
        fun syncUi()
    }

    interface HostProvider {
        fun aiHost(): Host
        fun reopenPlanEditorWithDraft(newDraft: FloorPlan, undoBaseline: FloorPlan)
    }

    interface PlanApplyCallback {
        fun onApply(liveActivity: Activity, newPlan: FloorPlan, summary: String)
    }

    private fun resolveHost(liveActivity: Activity, fallback: Host): Host =
        (liveActivity as? HostProvider)?.aiHost() ?: fallback

    private data class ChatEntry(val role: String, val display: String, val result: WifiAiSchemas.ConciergeResult? = null)

    private val conciergeHistory = mutableListOf<AiTurn>()
    private val conciergeLog = mutableListOf<ChatEntry>()
    private var lastOptimizer: WifiAiSchemas.OptimizerResult? = null

    private fun buildSnapshot(host: Host): String = WifiEvidence.buildHomeSnapshot(
        plan = host.floorPlan(),
        points = host.readings().points,
        link = host.wifiSurvey().link(),
        trendStats = host.signalTrend().stats(),
        channel = host.wifiSurvey().channelSummary(),
        radioDiag = host.wifiSurvey().diagnostics()
    )

    // =========================================================================
    // Workflow A: FloorPlan Photo / Text Generator & Conversational Editor
    // =========================================================================

    fun launchFloorPlanGeneration(
        activity: Activity,
        currentDraft: FloorPlan,
        instruction: String,
        photo: PreparedPhoto?,
        callback: PlanApplyCallback
    ) {
        val cleanText = WifiEvidence.sanitizeText(instruction, 400)
        if (cleanText.isBlank() && photo == null) {
            Toast.makeText(activity, "请输入户型描述/修改指令，或选择一张户型图照片", Toast.LENGTH_SHORT).show()
            return
        }
        val currentSummary = if (currentDraft.area() > 0) {
            "当前已有网格草稿（请在此基础上按用户要求修改，未提及部分尽量保留）：\n" +
                WifiEvidence.floorPlanSummary(currentDraft)
        } else {
            "当前画布为空，请全新生成 11×8 户型网格。"
        }
        val userPrompt = buildString {
            appendLine(currentSummary)
            if (cleanText.isNotBlank()) {
                appendLine("\n用户要求：$cleanText")
            } else {
                appendLine("\n用户上传了一张户型图照片，请准确识别各房间相对布局、主要家具、门洞墙体材质与建议路由器位置，映射到 11×8 网格。")
            }
        }.trim()

        val chips = buildList {
            if (photo != null) add("1 张户型图照片")
            if (cleanText.isNotBlank()) add("文字户型指令")
            if (currentDraft.area() > 0) add("当前 11×8 草稿")
        }
        val photos = if (photo != null) listOf(photo.jpegBytes) else emptyList()
        val thumbs = if (photo != null) listOf(photo.thumbnail) else emptyList()

        val req = FrozenAiRequest(
            title = if (photo != null) "AI 识图建户型" else "AI 生成/修改户型",
            instructions = WifiAiSchemas.FLOOR_PLAN_INSTRUCTIONS,
            turns = listOf(AiTurn("user", userPrompt, photos)),
            effort = AiEffort.MEDIUM,
            jsonSchema = WifiAiSchemas.FLOOR_PLAN_SCHEMA,
            summaryChips = chips,
            previewDetails = userPrompt,
            previewThumbnails = thumbs
        ) { act, raw ->
            val parsed = WifiAiSchemas.parseFloorPlanResult(raw, currentDraft)
            callback.onApply(act, parsed.plan, parsed.summary)
            Toast.makeText(act, parsed.summary, Toast.LENGTH_LONG).show()
        }
        coordinator.requestReview(activity, req)
    }

    // =========================================================================
    // Workflow B: Adaptive Guided Site Survey Coach & Live SignalTrend Narrator
    // =========================================================================

    fun launchSurveyCoach(activity: Activity, host: Host) {
        val snapshot = buildSnapshot(host)
        val prompt = "$snapshot\n\n请给出下一步最值得测量的坐标点，并结合近期 SignalTrend 解释当前信号波动情况。"
        val req = FrozenAiRequest(
            title = "AI 采样向导",
            instructions = WifiAiSchemas.SURVEY_COACH_INSTRUCTIONS,
            turns = listOf(AiTurn("user", prompt)),
            effort = AiEffort.MEDIUM,
            jsonSchema = WifiAiSchemas.SURVEY_COACH_SCHEMA,
            summaryChips = listOf("户型拓扑", "${host.readings().points.size} 个采样点", "近期趋势"),
            previewDetails = prompt
        ) { act, raw ->
            val liveHost = resolveHost(act, host)
            val plan = liveHost.floorPlan()
            val res = WifiAiSchemas.parseSurveyCoachResult(raw, plan)
            liveHost.switchToRealMode()
            liveHost.stage().setCoachTarget(res.nextX, res.nextZ, "建议采样 · ${res.nextRoomName}")
            liveHost.syncUi()
            showSurveyCoachResult(act, res)
        }
        coordinator.requestReview(activity, req)
    }

    private fun showSurveyCoachResult(activity: Activity, res: WifiAiSchemas.SurveyCoachResult) {
        val msg = buildString {
            appendLine("【覆盖进度】\n${res.coverageStatus}")
            appendLine("\n【下一步推荐测点】")
            appendLine("${res.nextRoomName} (${fmt(res.nextX)}, ${fmt(res.nextZ)}) — 已在 3D 户型上用橙色靶标高亮。")
            appendLine("原因：${res.nextReason}")
            appendLine("\n【实时趋势解读】\n${res.signalTrendNote}")
            if (res.anomalyWarning.isNotBlank()) {
                appendLine("\n【异常提醒】\n${res.anomalyWarning}")
            }
            if (res.tips.isNotEmpty()) {
                appendLine("\n【现场技巧】")
                res.tips.forEach { appendLine("· $it") }
            }
        }.trim()
        AlertDialog.Builder(activity)
            .setTitle("AI 采样向导")
            .setMessage(msg)
            .setPositiveButton("去测这个点", null)
            .show()
    }

    // =========================================================================
    // Workflow C: Wall-Attenuation Inference & Router/Mesh Optimizer + 3D Preview
    // =========================================================================

    fun launchOptimizer(activity: Activity, host: Host) {
        val snapshot = buildSnapshot(host)
        val prompt = "$snapshot\n\n请推断各墙体材质与衰减 dB、标出信号盲区，并给出 1~3 个路由器挪位或 Mesh 增设方案。"
        val req = FrozenAiRequest(
            title = "AI 路由与墙体优化",
            instructions = WifiAiSchemas.OPTIMIZER_INSTRUCTIONS,
            turns = listOf(AiTurn("user", prompt)),
            effort = AiEffort.MAX,
            jsonSchema = WifiAiSchemas.OPTIMIZER_SCHEMA,
            summaryChips = listOf("全屋户型", "${host.readings().points.size} 个实测点", "匿名信道汇总"),
            previewDetails = prompt
        ) { act, raw ->
            val liveHost = resolveHost(act, host)
            val plan = liveHost.floorPlan()
            val res = WifiAiSchemas.parseOptimizerResult(raw, plan)
            lastOptimizer = res

            // Render baseline wall-aware heatmap + 3D dead-zone callouts immediately
            val baseGrid = PropagationModel.computeGrid(
                plan = plan,
                params = res.baseParams,
                points = liveHost.readings().points,
                anchorMeasured = true
            )
            val baseBitmap = PropagationModel.renderBitmap(baseGrid)
            val callouts = res.deadZones.map {
                Stage.SpatialCallout(it.x, it.z, it.label, 0xFFD93829.toInt())
            }
            liveHost.switchToRealMode()
            liveHost.stage().aiHeatmap = baseBitmap
            liveHost.stage().showAiHeatmap = true
            liveHost.stage().setCallouts(callouts)
            liveHost.syncUi()
            showOptimizerDialog(act, liveHost, res, baseGrid)
        }
        coordinator.requestReview(activity, req)
    }

    fun reopenLastOptimizer(activity: Activity, host: Host): Boolean {
        val res = lastOptimizer ?: return false
        val plan = host.floorPlan()
        val baseGrid = PropagationModel.computeGrid(plan, res.baseParams, host.readings().points, anchorMeasured = true)
        showOptimizerDialog(activity, host, res, baseGrid)
        return true
    }

    private fun showOptimizerDialog(
        activity: Activity,
        host: Host,
        res: WifiAiSchemas.OptimizerResult,
        baseGrid: FloatArray
    ) {
        val plan = host.floorPlan()
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = Math.round(v * dp)

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(20), d(10), d(20), d(10))
        }

        body.addView(sectionText(activity, res.summary, 14f, 0xFF152F31.toInt(), true))

        if (res.wallLosses.isNotEmpty()) {
            val wallText = res.wallLosses.joinToString("\n") { w ->
                "· ${plan.roomName(w.roomA)}↔${plan.roomName(w.roomB)}：${FloorPlan.wallMaterialName(w.material)}（约 -${fmt(w.lossDb)} dB）${if (w.reason.isNotBlank()) " · ${w.reason}" else ""}"
            }
            body.addView(sectionText(activity, "\n推断墙体衰减", 13f, 0xFF087B65.toInt(), true))
            body.addView(sectionText(activity, wallText, 12.5f, 0xFF587173.toInt(), false))
        }

        if (res.deadZones.isNotEmpty()) {
            val dzText = res.deadZones.joinToString("\n") { dz ->
                "· ${dz.label} (${fmt(dz.x)},${fmt(dz.z)})：${dz.detail}"
            }
            body.addView(sectionText(activity, "\n识别薄弱区（已在 3D 标出）", 13f, 0xFFD93829.toInt(), true))
            body.addView(sectionText(activity, dzText, 12.5f, 0xFF587173.toInt(), false))
        }

        val baseRoomAvg = PropagationModel.roomAverages(baseGrid, plan)
        var dialogRef: AlertDialog? = null

        body.addView(sectionText(activity, "\n候选方案（点击在 3D 预览效果）", 13.5f, 0xFF087B65.toInt(), true))
        for (proposal in res.proposals) {
            val candParams = if (proposal.kind == "add_mesh") {
                res.baseParams.copy(extraNodeX = proposal.x, extraNodeZ = proposal.z)
            } else {
                res.baseParams.copy(routerX = proposal.x, routerZ = proposal.z)
            }
            val candGrid = PropagationModel.computeGrid(plan, candParams, emptyList(), anchorMeasured = false)
            val candAvg = PropagationModel.roomAverages(candGrid, plan)
            val deltaSummary = (0..3).filter { plan.hasRoom(it) }.mapNotNull { id ->
                val b = baseRoomAvg[id] ?: return@mapNotNull null
                val a = candAvg[id] ?: return@mapNotNull null
                val diff = a - b
                val sign = if (diff >= 0) "+" else ""
                "${plan.roomName(id)} ${sign}${fmt(diff)}dB"
            }.joinToString(" · ")

            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(d(13), d(11), d(13), d(11))
                background = GradientDrawable().apply {
                    setColor(0xFFF1F6F5.toInt())
                    cornerRadius = d(14).toFloat()
                    setStroke(d(1), 0xFFD0E3DF.toInt())
                }
            }
            val kindTag = if (proposal.kind == "add_mesh") "增设 Mesh 节点" else "调整主路由位置"
            card.addView(sectionText(activity, "${proposal.title}  [$kindTag]", 14f, 0xFF152F31.toInt(), true))
            card.addView(
                sectionText(
                    activity,
                    "目标：${plan.roomName(proposal.roomId)} (${fmt(proposal.x)}, ${fmt(proposal.z)})  ·  模型预计改善 +${fmt(proposal.estimatedGainDb)} dB",
                    12.5f,
                    0xFF087B65.toInt(),
                    true
                )
            )
            if (deltaSummary.isNotBlank()) {
                card.addView(sectionText(activity, "物理仿真变化：$deltaSummary", 12f, 0xFF3456BC.toInt(), false))
            }
            if (proposal.rationale.isNotBlank()) {
                card.addView(sectionText(activity, proposal.rationale, 12.5f, 0xFF334E50.toInt(), false))
            }
            if (proposal.caveats.isNotBlank()) {
                card.addView(sectionText(activity, "注意：${proposal.caveats}", 11.5f, 0xFF587173.toInt(), false))
            }
            card.setOnClickListener {
                val bmp = PropagationModel.renderBitmap(candGrid)
                val pinLabel = if (proposal.kind == "add_mesh") "Mesh · ${plan.roomName(proposal.roomId)}" else "建议路由 · ${plan.roomName(proposal.roomId)}"
                host.switchToRealMode()
                host.stage().setRouterPreview(proposal.x, proposal.z, pinLabel, bmp)
                host.syncUi()
                dialogRef?.dismiss()
                Toast.makeText(activity, "已在 3D 预览「${proposal.title}」，可点击预测芯片切换对比", Toast.LENGTH_LONG).show()
            }
            val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = d(8) }
            body.addView(card, lp)
        }

        val scroll = ScrollView(activity).apply { addView(body) }
        val builder = AlertDialog.Builder(activity)
            .setTitle("AI 墙体衰减与布点优化")
            .setView(scroll)
            .setPositiveButton("完成", null)
        if (plan.custom()) {
            builder.setNeutralButton("写入墙体与路由") { _, _ ->
                val updated = plan.copy()
                if (!updated.hasRouter()) {
                    updated.setRouter(res.baseParams.routerX, res.baseParams.routerZ)
                }
                for (w in res.wallLosses) {
                    updated.setWallMaterial(w.roomA, w.roomB, w.material)
                }
                host.updateFloorPlanMeta(updated)
                Toast.makeText(activity, "已将推断墙体材质与路由器坐标保存到当前户型", Toast.LENGTH_SHORT).show()
            }
        }
        dialogRef = builder.create()
        dialogRef.show()
    }

    // =========================================================================
    // Workflow D: Whole-Home Audit & Interactive Multi-Turn Spatial Concierge
    // =========================================================================

    fun openSpatialConcierge(activity: Activity, host: Host) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = Math.round(v * dp)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(18), d(10), d(18), d(10))
        }

        // Top AI status & quick workflows strip
        val statusBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val keyStatus = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        fun refreshKeyStatus() {
            keyStatus.text = if (coordinator.configured) "GPT-6.3 Astra · 已配置密钥" else "GPT-6.3 Astra · 未配置密钥"
            keyStatus.setTextColor(if (coordinator.configured) 0xFF087B65.toInt() else 0xFFC2410C.toInt())
        }
        refreshKeyStatus()
        val keyBtn = pillButton(activity, "设置密钥", 0xFFE0F2EA.toInt(), 0xFF087B65.toInt()) {
            coordinator.openKeyDialog(activity) { refreshKeyStatus() }
        }
        val keyStatusListener = Runnable { refreshKeyStatus() }
        coordinator.addListener(keyStatusListener)
        statusBar.addView(keyStatus, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        statusBar.addView(keyBtn, LinearLayout.LayoutParams(WRAP_CONTENT, d(32)))
        root.addView(statusBar)

        // Quick 1-tap specialized workflow launchers
        var dialogRef: AlertDialog? = null
        val toolRow1 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, d(10), 0, d(4))
        }
        toolRow1.addView(
            pillButton(activity, "全屋深度体检", 0xFF087B65.toInt(), Color.WHITE) {
                dialogRef?.dismiss()
                sendConciergeQuestion(activity, host, "请做一次完整的全屋 Wi-Fi 体检，逐房间给出适用场景评级、卡顿根因与优先改善动作。", AiEffort.MAX)
            },
            LinearLayout.LayoutParams(0, d(38), 1f).apply { rightMargin = d(6) }
        )
        toolRow1.addView(
            pillButton(activity, "路由/Mesh 优化", 0xFFE0F2EA.toInt(), 0xFF087B65.toInt()) {
                dialogRef?.dismiss()
                launchOptimizer(activity, host)
            },
            LinearLayout.LayoutParams(0, d(38), 1f)
        )
        root.addView(toolRow1)

        val toolRow2 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, d(2), 0, d(8))
        }
        toolRow2.addView(
            pillButton(activity, "AI 采样向导", 0xFFE0F2EA.toInt(), 0xFF087B65.toInt()) {
                dialogRef?.dismiss()
                launchSurveyCoach(activity, host)
            },
            LinearLayout.LayoutParams(0, d(38), 1f).apply { rightMargin = d(6) }
        )
        toolRow2.addView(
            pillButton(activity, "AI 实景生活模拟", 0xFFE0F2EA.toInt(), 0xFF087B65.toInt()) {
                dialogRef?.dismiss()
                launchLivingScenario(activity, host)
            },
            LinearLayout.LayoutParams(0, d(38), 1f)
        )
        root.addView(toolRow2)

        // Multi-turn chat transcript + structured cards
        val transcript = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        if (conciergeLog.isEmpty()) {
            transcript.addView(
                sectionText(
                    activity,
                    "直接提问任何空间 Wi-Fi 问题（支持多轮追问，store=false）。例如：\n· 卧室打游戏老掉线怎么办？\n· 路由器放客厅电视柜还是走廊更好？\n· 我需要买 Mesh 还是换双频/Wi-Fi 6 路由器？",
                    12.5f,
                    0xFF587173.toInt(),
                    false
                )
            )
        } else {
            for (entry in conciergeLog.takeLast(6)) {
                val bubble = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(d(12), d(9), d(12), d(9))
                    background = GradientDrawable().apply {
                        setColor(if (entry.role == "user") 0xFFE0F2EA.toInt() else 0xFFF4F7F6.toInt())
                        cornerRadius = d(12).toFloat()
                    }
                }
                bubble.addView(
                    sectionText(
                        activity,
                        if (entry.role == "user") "我：${entry.display}" else entry.display,
                        13f,
                        0xFF152F31.toInt(),
                        entry.role == "user"
                    )
                )
                val parsed = entry.result
                if (parsed != null) {
                    if (parsed.roomVerdicts.isNotEmpty()) {
                        val vText = parsed.roomVerdicts.joinToString("\n") { v ->
                            "· ${v.roomName} [${v.rating}]：${v.suitableFor}" +
                                if (v.issue.isNotBlank()) "（${v.issue}）" else ""
                        }
                        bubble.addView(sectionText(activity, vText, 12f, 0xFF334E50.toInt(), false))
                    }
                    if (parsed.actions.isNotEmpty()) {
                        val actionBar = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, d(6), 0, 0)
                        }
                        for (act in parsed.actions.take(3)) {
                            val btn = pillButton(activity, act.label, 0xFF087B65.toInt(), Color.WHITE) {
                                dialogRef?.dismiss()
                                executeConciergeAction(activity, host, act)
                            }
                            actionBar.addView(
                                btn,
                                LinearLayout.LayoutParams(WRAP_CONTENT, d(30)).apply { rightMargin = d(6) }
                            )
                        }
                        bubble.addView(actionBar)
                    }
                }
                transcript.addView(
                    bubble,
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = d(8) }
                )
            }
        }
        val scroll = ScrollView(activity).apply {
            addView(transcript)
        }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, d(240)))

        // Free-text input row
        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(8), 0, 0)
        }
        val input = EditText(activity).apply {
            hint = "问问 Wi-Fi 空间管家…"
            setSingleLine(true)
            setTextColor(0xFF152F31.toInt())
        }
        val sendBtn = pillButton(activity, "发送", 0xFF087B65.toInt(), Color.WHITE) {
            val q = input.text.toString().trim()
            if (q.isEmpty()) {
                Toast.makeText(activity, "请输入问题", Toast.LENGTH_SHORT).show()
                return@pillButton
            }
            dialogRef?.dismiss()
            sendConciergeQuestion(activity, host, q, AiEffort.MEDIUM)
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = d(8) })
        inputRow.addView(sendBtn, LinearLayout.LayoutParams(d(72), d(40)))
        root.addView(inputRow)

        val builder = AlertDialog.Builder(activity)
            .setTitle("Wi-Fi 空间管家")
            .setView(root)
            .setPositiveButton("关闭", null)
        if (conciergeLog.isNotEmpty()) {
            builder.setNeutralButton("清空对话") { _, _ ->
                conciergeHistory.clear()
                conciergeLog.clear()
                Toast.makeText(activity, "已清空多轮对话上下文", Toast.LENGTH_SHORT).show()
            }
        }
        dialogRef = builder.create()
        dialogRef.setOnDismissListener { coordinator.removeListener(keyStatusListener) }
        dialogRef.show()
    }

    private fun sendConciergeQuestion(
        activity: Activity,
        host: Host,
        question: String,
        effort: AiEffort
    ) {
        val cleanQ = WifiEvidence.sanitizeText(question, 300)
        val snapshot = buildSnapshot(host)
        val currentTurnText = "$snapshot\n\n用户提问：$cleanQ"

        // Pass bounded client-side turn history while keeping store = false
        val turns = buildList {
            addAll(conciergeHistory.takeLast(MAX_TURNS - 1))
            add(AiTurn("user", currentTurnText))
        }
        val req = FrozenAiRequest(
            title = if (effort == AiEffort.MAX) "全屋 Wi-Fi 深度体检" else "Wi-Fi 空间管家",
            instructions = WifiAiSchemas.CONCIERGE_INSTRUCTIONS,
            turns = turns,
            effort = effort,
            jsonSchema = WifiAiSchemas.CONCIERGE_SCHEMA,
            summaryChips = listOf(
                "当前户型与实测快照",
                if (conciergeHistory.isNotEmpty()) "延续 ${conciergeHistory.size / 2} 轮对话" else "首轮对话"
            ),
            previewDetails = "提问：$cleanQ\n\n$snapshot"
        ) { act, raw ->
            val liveHost = resolveHost(act, host)
            val parsed = WifiAiSchemas.parseConciergeResult(raw)
            // Store concise user question + assistant summary in client-side multi-turn history
            conciergeHistory.add(AiTurn("user", cleanQ))
            conciergeHistory.add(AiTurn("assistant", "${parsed.summary}\n${parsed.reply}".take(1200)))
            while (conciergeHistory.size > MAX_TURNS) conciergeHistory.removeAt(0)

            val formatted = buildString {
                if (parsed.grade.isNotBlank() && parsed.grade != "-") append("【评级 ${parsed.grade}】")
                appendLine(parsed.summary)
                if (parsed.reply.isNotBlank()) appendLine("\n${parsed.reply}")
                if (parsed.rootCauses.isNotEmpty()) {
                    appendLine("\n根因：" + parsed.rootCauses.joinToString("；"))
                }
            }.trim()
            conciergeLog.add(ChatEntry("user", cleanQ))
            conciergeLog.add(ChatEntry("assistant", formatted, parsed))
            openSpatialConcierge(act, liveHost)
        }
        coordinator.requestReview(activity, req)
    }

    private fun executeConciergeAction(activity: Activity, host: Host, action: WifiAiSchemas.UiAction) {
        val plan = host.floorPlan()
        host.switchToRealMode()
        when (action.type) {
            "focus_room" -> {
                if (plan.hasRoom(action.roomId)) {
                    host.stage().focusRoom(action.roomId)
                    Toast.makeText(activity, "已聚焦「${plan.roomName(action.roomId)}」", Toast.LENGTH_SHORT).show()
                }
            }
            "highlight_point" -> {
                if (action.x.isFinite() && action.z.isFinite() && plan.roomAt(action.x, action.z) >= 0) {
                    host.stage().highlightPoint(action.x, action.z)
                    Toast.makeText(activity, "已高亮位置 (${fmt(action.x)}, ${fmt(action.z)})", Toast.LENGTH_SHORT).show()
                }
            }
            "preview_router" -> {
                if (action.x.isFinite() && action.z.isFinite() && plan.roomAt(action.x, action.z) >= 0) {
                    val params = (lastOptimizer?.baseParams ?: PropagationModel.RfParams(action.x, action.z))
                        .copy(routerX = action.x, routerZ = action.z)
                    val grid = PropagationModel.computeGrid(plan, params)
                    val bmp = PropagationModel.renderBitmap(grid)
                    host.stage().setRouterPreview(action.x, action.z, action.label, bmp)
                    Toast.makeText(activity, "已在 3D 预览建议路由位", Toast.LENGTH_SHORT).show()
                }
            }
        }
        host.syncUi()
    }

    // =========================================================================
    // Workflow E: Room Fingerprinting Localization Coach
    // =========================================================================

    fun launchFingerprintCoach(activity: Activity, host: Host) {
        val plan = host.floorPlan()
        val diag = host.wifiSurvey().diagnostics()
        val floorText = WifiEvidence.floorPlanSummary(plan)
        val diagText = WifiEvidence.radioDiagnosticsSummary(plan, diag)
        val channelText = WifiEvidence.channelSummary(host.wifiSurvey().channelSummary())
        val prompt = "$floorText\n\n$diagText\n\n$channelText\n\n请诊断当前房间指纹的区分度与拒判原因，给出最有效的补采站位建议。"
        WifiEvidence.assertPrivacySafe(prompt)

        val req = FrozenAiRequest(
            title = "AI 指纹标定诊断",
            instructions = WifiAiSchemas.FINGERPRINT_COACH_INSTRUCTIONS,
            turns = listOf(AiTurn("user", prompt)),
            effort = AiEffort.MEDIUM,
            jsonSchema = WifiAiSchemas.FINGERPRINT_COACH_SCHEMA,
            summaryChips = listOf("户型拓扑", "匿名指纹距离矩阵", "无 BSSID/SSID"),
            previewDetails = prompt
        ) { act, raw ->
            val liveHost = resolveHost(act, host)
            val res = WifiAiSchemas.parseFingerprintCoachResult(raw)
            showFingerprintCoachDialog(act, liveHost, res)
        }
        coordinator.requestReview(activity, req)
    }

    private fun showFingerprintCoachDialog(
        activity: Activity,
        host: Host,
        res: WifiAiSchemas.FingerprintCoachResult
    ) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = Math.round(v * dp)

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(20), d(12), d(20), d(8))
        }
        body.addView(sectionText(activity, "【定位诊断】\n${res.diagnosis}", 13.5f, 0xFF152F31.toInt(), false))
        if (res.collidingRooms.isNotBlank()) {
            body.addView(sectionText(activity, "\n【混淆房间分析】\n${res.collidingRooms}", 13f, 0xFFC2410C.toInt(), false))
        }
        var dialogRef: AlertDialog? = null
        if (res.recommendedSteps.isNotEmpty()) {
            body.addView(sectionText(activity, "\n【建议补采步骤（点击聚焦房间）】", 13f, 0xFF087B65.toInt(), true))
            for (step in res.recommendedSteps) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(d(12), d(9), d(12), d(9))
                    background = GradientDrawable().apply {
                        setColor(0xFFF1F6F5.toInt())
                        cornerRadius = d(12).toFloat()
                    }
                    setOnClickListener {
                        if (host.floorPlan().hasRoom(step.roomId)) {
                            host.switchToRealMode()
                            host.stage().focusRoom(step.roomId)
                            host.syncUi()
                            dialogRef?.dismiss()
                        }
                    }
                }
                card.addView(sectionText(activity, "${step.roomName} · ${step.spotHint}", 13.5f, 0xFF152F31.toInt(), true))
                card.addView(sectionText(activity, step.reason, 12f, 0xFF587173.toInt(), false))
                body.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = d(7) })
            }
        }
        dialogRef = AlertDialog.Builder(activity)
            .setTitle("AI 房间指纹诊断")
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton("知道了", null)
            .create()
        dialogRef.show()
    }

    // =========================================================================
    // Workflow F: Living 3D Diorama Storytelling (Custom-Home Simulation)
    // =========================================================================

    fun launchLivingScenario(activity: Activity, host: Host) {
        val snapshot = buildSnapshot(host)
        val prompt = "$snapshot\n\n请围绕这个家的户型和真实信号分布，编排 3 位角色（2 位住户 + 1 只橘猫）的 60 秒循环生活路线与信号体验解说。"
        val req = FrozenAiRequest(
            title = "AI 实景生活模拟",
            instructions = WifiAiSchemas.LIVING_SCENARIO_INSTRUCTIONS,
            turns = listOf(AiTurn("user", prompt)),
            effort = AiEffort.MEDIUM,
            jsonSchema = WifiAiSchemas.LIVING_SCENARIO_SCHEMA,
            summaryChips = listOf("当前户型", "${host.readings().points.size} 个实测点", "3D 门洞寻路演绎"),
            previewDetails = prompt
        ) { act, raw ->
            val liveHost = resolveHost(act, host)
            val plan = liveHost.floorPlan()
            val compiled = WifiAiSchemas.parseLivingScenarioResult(raw, plan, liveHost.readings().points)
            liveHost.stage().setCustomScenario(compiled)
            liveHost.switchToDemoMode()
            liveHost.syncUi()
            Toast.makeText(act, "已启动「${compiled.title}」：${compiled.summary}", Toast.LENGTH_LONG).show()
        }
        coordinator.requestReview(activity, req)
    }

    // --- UI helper builders ---

    private fun sectionText(
        activity: Activity,
        content: String,
        sp: Float,
        color: Int,
        bold: Boolean
    ): TextView = TextView(activity).apply {
        text = content
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT_BOLD)
        setLineSpacing(2f * activity.resources.displayMetrics.density, 1f)
    }

    private fun pillButton(
        activity: Activity,
        label: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView {
        val dp = activity.resources.displayMetrics.density
        return TextView(activity).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(textColor)
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setPadding(Math.round(12 * dp), 0, Math.round(12 * dp), 0)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 14 * dp
            }
            setOnClickListener { onClick() }
        }
    }

    private fun fmt(v: Float): String = String.format(Locale.US, "%.1f", v)
}
