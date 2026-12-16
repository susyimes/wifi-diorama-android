package dev.wifidiorama.ai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Immutable snapshot reviewed by the user in the consent dialog and sent verbatim to OpenAI. */
class FrozenAiRequest(
    val title: String,
    val instructions: String,
    val turns: List<AiTurn>,
    val effort: AiEffort,
    val jsonSchema: AiJsonSchema?,
    val summaryChips: List<String>,
    val previewDetails: String,
    val previewThumbnails: List<Bitmap> = emptyList(),
    val onSuccess: (Activity, String) -> Unit
)

class AiTask(
    val request: FrozenAiRequest
) {
    val startedElapsedMs: Long = SystemClock.elapsedRealtime()
    @Volatile var minimized: Boolean = false
    @Volatile var running: Boolean = true
    @Volatile var stage: String = "正在提交分析"
    @Volatile var failure: String? = null
    @Volatile var resultText: String? = null
    @Volatile var backgroundStarted: Boolean = false

    val title: String get() = request.title

    fun elapsedText(): String {
        val sec = ((SystemClock.elapsedRealtime() - startedElapsedMs) / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60)
    }
}

/** Process-scoped holder so in-flight AI requests survive Activity recreation cleanly. */
object AiRuntime {
    @Volatile private var instance: AiCoordinator? = null
    @Volatile private var controllerInstance: WifiAiController? = null

    @JvmStatic
    fun get(context: Context): AiCoordinator =
        instance ?: synchronized(this) {
            instance ?: AiCoordinator(context.applicationContext).also { instance = it }
        }

    @JvmStatic
    fun controller(context: Context): WifiAiController =
        controllerInstance ?: synchronized(this) {
            controllerInstance ?: WifiAiController(get(context)).also { controllerInstance = it }
        }
}

class AiCoordinator(
    private val app: Context,
    private val api: OpenAiApi = OpenAiHttp(),
    private val vault: AiVault = AiVault(app)
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val runPrefs = app.getSharedPreferences("ai_run_state", Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArrayList<Runnable>()

    @Volatile private var credential: String? = null
    @Volatile var stored: Boolean = false
        private set
    @Volatile var loadingKey: Boolean = true
        private set
    val configured: Boolean get() = !credential.isNullOrBlank()

    @Volatile var foreground: Boolean = true
    @Volatile var activeTask: AiTask? = null
        private set
    @Volatile var interruptedNotice: String? = null
        private set

    private var frozenReview: FrozenAiRequest? = null
    private var transmission: Job? = null
    private var activeActivityRef = WeakReference<Activity>(null)
    private var progressDialog: AlertDialog? = null
    private var progressTimerView: TextView? = null
    private var progressStageView: TextView? = null
    private var progressTick: Runnable? = null

    init {
        val interrupted = runPrefs.getBoolean("pending", false)
        if (interrupted || runPrefs.getBoolean("unread", false)) {
            interruptedNotice = if (interrupted) {
                "上次 AI 分析意外中断，未自动重发。已提交的请求仍可能产生 API 费用。"
            } else {
                "应用已重新启动，上次 AI 分析的临时结果已失效，未自动重发。"
            }
            runPrefs.edit().remove("pending").remove("unread").apply()
            AiRunNotice.dismiss(app)
        }
        scope.launch {
            val saved = withContext(Dispatchers.IO) { vault.read() }
            credential = saved
            stored = saved != null
            loadingKey = false
            notifyListeners()
        }
    }

    fun attachActivity(activity: Activity) {
        activeActivityRef = WeakReference(activity)
    }

    fun addListener(listener: Runnable) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Runnable) {
        listeners.remove(listener)
    }

    fun consumeInterruptedNotice(): String? {
        val msg = interruptedNotice
        interruptedNotice = null
        if (msg != null) notifyListeners()
        return msg
    }

    private fun notifyListeners() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listeners.forEach { it.run() }
        } else {
            mainHandler.post { listeners.forEach { it.run() } }
        }
    }

    fun openKeyDialog(activity: Activity, onConfigured: (() -> Unit)? = null) {
        attachActivity(activity)
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = Math.round(v * dp)

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(22), d(12), d(22), d(8))
        }

        body.addView(TextView(activity).apply {
            text = "GPT-6.3 Astra  ·  官方 Responses API"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(0xFF087B65.toInt())
            setTypeface(Typeface.DEFAULT_BOLD)
        })

        body.addView(TextView(activity).apply {
            text = if (configured) {
                "已配置密钥。留空可沿用当前密钥，输入新密钥可替换。"
            } else {
                "需要具备 GPT-6.3 Astra 访问权限的 OpenAI API Key。分析按用量计费，保存密钥不发起请求。"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(0xFF587173.toInt())
            setPadding(0, d(8), 0, d(10))
        })

        val input = EditText(activity).apply {
            hint = if (configured) "密钥已隐藏（留空沿用）" else "sk-..."
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(0xFF152F31.toInt())
        }
        body.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val persistRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(10), 0, d(6))
        }
        val persistDescCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val persistTitle = TextView(activity).apply {
            text = "在此设备加密保存"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(0xFF152F31.toInt())
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        val persistSub = TextView(activity).apply {
            text = if (stored) "使用 Android Keystore AES-256-GCM，可随时清除。" else "默认仅保存在本次进程内存，关闭应用即失效。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(0xFF587173.toInt())
        }
        persistDescCol.addView(persistTitle)
        persistDescCol.addView(persistSub)
        val persistSwitch = Switch(activity).apply {
            isChecked = stored
            setOnCheckedChangeListener { _, checked ->
                persistSub.text = if (checked) {
                    "使用 Android Keystore AES-256-GCM，可随时清除。"
                } else {
                    "默认仅保存在本次进程内存，关闭应用即失效。"
                }
            }
        }
        persistRow.addView(persistDescCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        persistRow.addView(persistSwitch, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        body.addView(persistRow)

        val errView = TextView(activity).apply {
            setTextColor(0xFFD93829.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            visibility = View.GONE
            setPadding(0, d(4), 0, d(4))
        }
        body.addView(errView)

        body.addView(TextView(activity).apply {
            text = "安全提示：手机直连 api.openai.com（store=false）。请使用单独的受限密钥，切勿将密钥写入提问内容。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(0xFF587173.toInt())
            setPadding(0, d(6), 0, d(6))
        })

        val linkRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(4), 0, 0)
        }
        val getKey = TextView(activity).apply {
            text = "获取 API Key ↗"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(0xFF087B65.toInt())
            setTypeface(Typeface.DEFAULT_BOLD)
            setOnClickListener {
                runCatching {
                    activity.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.openai.com/api-keys"))
                    )
                }.onFailure {
                    Toast.makeText(activity, "请在浏览器打开 platform.openai.com/api-keys", Toast.LENGTH_SHORT).show()
                }
            }
        }
        linkRow.addView(getKey, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        body.addView(linkRow)

        val scroll = ScrollView(activity).apply { addView(body) }
        val builder = AlertDialog.Builder(activity)
            .setTitle("OpenAI API Key")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存设置", null)
        if (configured) {
            builder.setNeutralButton("清除密钥", null)
        }

        val dialog = builder.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnShowListener {
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (loadingKey || activeTask?.running == true) {
                    errView.text = "当前有进行中的请求或密钥读写，请稍候。"
                    errView.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val raw = input.text.toString().trim()
                val value = raw.ifBlank { credential }
                if (value == null || !keyLooksValid(value)) {
                    errView.text = "请粘贴完整的 OpenAI API Key，应以 sk- 开头。"
                    errView.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val persist = persistSwitch.isChecked
                loadingKey = true
                errView.visibility = View.GONE
                scope.launch {
                    var saved = false
                    try {
                        withContext(Dispatchers.IO) {
                            if (persist) vault.write(value) else vault.clear()
                        }
                        credential = value
                        stored = persist
                        saved = true
                        dialog.dismiss()
                        Toast.makeText(
                            activity,
                            if (persist) "已加密保存 API Key" else "已设置本次会话 API Key",
                            Toast.LENGTH_SHORT
                        ).show()
                    } catch (_: Exception) {
                        errView.text = "无法更新本机密钥，请解锁设备或检查存储后重试。"
                        errView.visibility = View.VISIBLE
                    } finally {
                        loadingKey = false
                        notifyListeners()
                    }
                    if (saved) {
                        onConfigured?.invoke()
                    }
                }
            }
            if (configured) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    if (loadingKey || activeTask?.running == true) return@setOnClickListener
                    loadingKey = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { vault.clear() }
                            credential = null
                            stored = false
                            dialog.dismiss()
                            notifyListeners()
                            Toast.makeText(activity, "已清除 API Key", Toast.LENGTH_SHORT).show()
                        } catch (_: Exception) {
                            errView.text = "未能完全移除本机密钥，请重试。"
                            errView.visibility = View.VISIBLE
                        } finally {
                            loadingKey = false
                            notifyListeners()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    /**
     * Validates privacy & key invariants, freezes the request snapshot,
     * and opens the mandatory pre-send REVIEW consent dialog.
     */
    fun requestReview(activity: Activity, request: FrozenAiRequest) {
        attachActivity(activity)
        if (activeTask != null) {
            Toast.makeText(activity, "已有进行中或待查看的 AI 任务，请先点任务栏查看。", Toast.LENGTH_SHORT).show()
            restore(activity)
            return
        }
        if (loadingKey) {
            Toast.makeText(activity, "正在读取密钥配置，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        if (!configured) {
            openKeyDialog(activity) { requestReview(activity, request) }
            return
        }

        // Enforce strict privacy & API-key leak barrier before even showing consent sheet
        try {
            WifiEvidence.assertPrivacySafe(request.instructions, credential)
            for (t in request.turns) {
                WifiEvidence.assertPrivacySafe(t.text, credential)
            }
            WifiEvidence.assertPrivacySafe(request.previewDetails, credential)
        } catch (e: OpenAiException) {
            Toast.makeText(activity, e.message ?: "内容包含敏感信息，已阻止发送。", Toast.LENGTH_LONG).show()
            return
        }

        frozenReview = request
        showReviewDialog(activity, request)
    }

    private fun showReviewDialog(activity: Activity, request: FrozenAiRequest) {
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = Math.round(v * dp)

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(22), d(12), d(22), d(8))
        }

        body.addView(TextView(activity).apply {
            text = "GPT-6.3 Astra  ·  ${request.effort.label}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(0xFF087B65.toInt())
            setTypeface(Typeface.DEFAULT_BOLD)
        })

        if (request.summaryChips.isNotEmpty()) {
            body.addView(TextView(activity).apply {
                text = request.summaryChips.joinToString("  ·  ")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(0xFF152F31.toInt())
                setTypeface(Typeface.DEFAULT_BOLD)
                setPadding(0, d(8), 0, d(6))
            })
        }

        if (request.previewThumbnails.isNotEmpty()) {
            val strip = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, d(4), 0, d(8))
            }
            for (thumb in request.previewThumbnails) {
                val img = ImageView(activity).apply {
                    setImageBitmap(thumb)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                val lp = LinearLayout.LayoutParams(d(84), d(84)).apply { rightMargin = d(8) }
                strip.addView(img, lp)
            }
            body.addView(HorizontalScrollView(activity).apply { addView(strip) })
        }

        if (request.previewDetails.isNotBlank()) {
            val box = TextView(activity).apply {
                text = request.previewDetails
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(0xFF334E50.toInt())
                setPadding(d(12), d(10), d(12), d(10))
                background = GradientDrawable().apply {
                    setColor(0xFFF1F6F5.toInt())
                    cornerRadius = d(12).toFloat()
                }
            }
            body.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        body.addView(TextView(activity).apply {
            text = "隐私与费用说明：以上确认内容将通过单次请求直连 api.openai.com（store=false），按 API 用量计费。已严格过滤 BSSID、SSID、MAC 与地理坐标。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(0xFF587173.toInt())
            setPadding(0, d(10), 0, d(4))
        })

        val scroll = ScrollView(activity).apply { addView(body) }
        AlertDialog.Builder(activity)
            .setTitle("确认发送 · ${request.title}")
            .setView(scroll)
            .setNegativeButton("取消") { _, _ -> frozenReview = null }
            .setPositiveButton("确认发送") { _, _ -> confirmSend(activity) }
            .setOnCancelListener { frozenReview = null }
            .show()
    }

    private fun confirmSend(activity: Activity) {
        val snapshot = frozenReview ?: return
        val key = credential ?: return
        if (activeTask != null) return
        frozenReview = null
        attachActivity(activity)

        val run = AiTask(snapshot)
        activeTask = run
        runPrefs.edit().putBoolean("pending", true).remove("unread").apply()
        notifyListeners()
        showProgressDialog(activity, run)

        transmission = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var cancelled = false
            try {
                run.backgroundStarted = AiRunNotice.start(app)
                run.stage = when {
                    snapshot.turns.any { it.photos.isNotEmpty() } -> "正在上传户型图并分析空间结构"
                    snapshot.effort == AiEffort.MAX -> "正在深度推演墙体衰减与优化方案"
                    else -> "正在由 GPT-6.3 Astra 分析空间数据"
                }
                updateProgressViews(run)
                val response = api.respond(
                    key = key,
                    model = ASTRA_MODEL,
                    instructions = snapshot.instructions,
                    turns = snapshot.turns,
                    effort = snapshot.effort,
                    jsonSchema = snapshot.jsonSchema
                )
                run.resultText = response.trim().take(16_000)
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            } catch (e: OpenAiException) {
                run.failure = e.message ?: "分析失败，请检查 API Key 和网络。"
            } catch (_: Exception) {
                run.failure = "未完成分析，请检查网络或 API 权限。"
            } finally {
                run.running = false
                dismissProgressDialog()
                val deferred = run.minimized || !foreground
                val outcome = if (!deferred || cancelled) null
                else if (run.failure == null) "已完成" else "未完成"
                runPrefs.edit().remove("pending").putBoolean("unread", outcome != null).apply()
                AiRunNotice.finish(app, outcome)

                when {
                    cancelled -> {
                        activeTask = null
                        activeActivityRef.get()?.let { act ->
                            if (!act.isFinishing) {
                                Toast.makeText(
                                    act,
                                    "已停止等待。已发出的请求仍可能产生 API 费用。",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                    deferred -> {
                        run.minimized = true
                    }
                    else -> {
                        val host = activeActivityRef.get()
                        if (host != null && !host.isFinishing && !host.isDestroyed) {
                            deliverResult(host, run)
                        } else {
                            run.minimized = true
                        }
                    }
                }
                notifyListeners()
            }
        }
    }

    private fun showProgressDialog(activity: Activity, run: AiTask) {
        dismissProgressDialog()
        val dp = activity.resources.displayMetrics.density
        fun d(v: Int) = Math.round(v * dp)

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(d(22), d(18), d(22), d(10))
        }
        val spinner = ProgressBar(activity)
        body.addView(spinner, LinearLayout.LayoutParams(d(42), d(42)))

        val stageView = TextView(activity).apply {
            text = run.stage
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(0xFF152F31.toInt())
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setPadding(0, d(12), 0, d(4))
        }
        progressStageView = stageView
        body.addView(stageView)

        val timerView = TextView(activity).apply {
            text = "已耗时 ${run.elapsedText()}  ·  GPT-6.3 Astra (${run.request.effort.label})"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(0xFF587173.toInt())
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
        }
        progressTimerView = timerView
        body.addView(timerView)

        val manager = activity.getSystemService(NotificationManager::class.java)
        if (manager != null && !manager.areNotificationsEnabled()) {
            val notifBtn = TextView(activity).apply {
                text = "开启完成提醒通知"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(0xFF087B65.toInt())
                setTypeface(Typeface.DEFAULT_BOLD)
                setPadding(d(12), d(10), d(12), d(4))
                setOnClickListener {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 44)
                    } else {
                        runCatching {
                            activity.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
                            )
                        }
                    }
                }
            }
            body.addView(notifBtn)
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle(run.title)
            .setView(body)
            .setPositiveButton("最小化到任务栏") { _, _ -> minimize() }
            .setNegativeButton("停止请求") { _, _ -> confirmCancel(activity) }
            .setCancelable(true)
            .setOnCancelListener { minimize() }
            .create()
        dialog.setCanceledOnTouchOutside(false)
        progressDialog = dialog
        dialog.show()

        val ticker = object : Runnable {
            override fun run() {
                if (!run.running || progressDialog == null) return
                updateProgressViews(run)
                mainHandler.postDelayed(this, 1000L)
            }
        }
        progressTick = ticker
        mainHandler.postDelayed(ticker, 1000L)
    }

    private fun updateProgressViews(run: AiTask) {
        progressStageView?.text = run.stage
        progressTimerView?.text = "已耗时 ${run.elapsedText()}  ·  GPT-6.3 Astra (${run.request.effort.label})"
    }

    private fun dismissProgressDialog() {
        progressTick?.let { mainHandler.removeCallbacks(it) }
        progressTick = null
        progressTimerView = null
        progressStageView = null
        runCatching { progressDialog?.dismiss() }
        progressDialog = null
    }

    private fun confirmCancel(activity: Activity) {
        val resumeProgress = {
            activeTask?.let { if (it.running && !it.minimized) showProgressDialog(activity, it) }
        }
        AlertDialog.Builder(activity)
            .setTitle("停止这次 AI 分析？")
            .setMessage("会断开本次连接。已发送的请求仍可能产生 API 费用。")
            .setNegativeButton("继续等待") { _, _ -> resumeProgress() }
            .setPositiveButton("确认停止") { _, _ -> cancelActiveTask() }
            .setOnCancelListener { resumeProgress() }
            .show()
    }

    fun minimize() {
        val run = activeTask ?: return
        if (run.running) {
            run.minimized = true
            dismissProgressDialog()
            notifyListeners()
        }
    }

    fun restore(activity: Activity) {
        attachActivity(activity)
        val run = activeTask ?: return
        if (run.running) {
            run.minimized = false
            notifyListeners()
            showProgressDialog(activity, run)
        } else {
            deliverResult(activity, run)
        }
    }

    private fun deliverResult(activity: Activity, run: AiTask) {
        activeTask = null
        runPrefs.edit().remove("unread").apply()
        AiRunNotice.dismiss(app)
        notifyListeners()
        val err = run.failure
        if (err != null) {
            AlertDialog.Builder(activity)
                .setTitle("${run.title} · 未完成")
                .setMessage(err)
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val text = run.resultText ?: return
        try {
            run.request.onSuccess(activity, text)
        } catch (_: Exception) {
            AlertDialog.Builder(activity)
                .setTitle("${run.title} · 结果解析失败")
                .setMessage("模型返回格式异常，未能解析为结构化结果，请稍后重试。")
                .setPositiveButton("知道了", null)
                .show()
        }
    }

    fun cancelActiveTask() {
        dismissProgressDialog()
        transmission?.cancel()
    }

    fun onActivityPaused() {
        foreground = false
        dismissProgressDialog()
    }

    fun onActivityResumed(activity: Activity, showTaskFromNotice: Boolean) {
        foreground = true
        attachActivity(activity)
        val run = activeTask
        if (showTaskFromNotice && run != null) {
            restore(activity)
        } else if (run != null && run.running && !run.minimized) {
            showProgressDialog(activity, run)
        }
        notifyListeners()
    }
}
