package dev.wifidiorama.ai

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.wifidiorama.MainActivity
import dev.wifidiorama.R

private const val CHANNEL = "ai_wifi_analysis"
private const val RUNNING_ID = 401
private const val FINISHED_ID = 402
private const val EXTRA_RUN = "run_id"
const val EXTRA_SHOW_AI_TASK = "show_ai_task"

private val Context.notices: NotificationManager
    get() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

private fun Context.buildAiNotice(outcome: String? = null): Notification {
    val intent = Intent(Intent.ACTION_MAIN)
        .setClass(this, MainActivity::class.java)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(EXTRA_SHOW_AI_TASK, true)
    val tap = PendingIntent.getActivity(
        this,
        RUNNING_ID,
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    return Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_home)
        .setContentTitle(
            when (outcome) {
                null -> "AI 正在分析空间信号"
                "已完成" -> "AI 空间分析已完成"
                else -> "AI 空间分析未完成"
            }
        )
        .setContentText(if (outcome == null) "点按返回分析进度" else "点按查看结果详情")
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setContentIntent(tap)
        .setOnlyAlertOnce(true)
        .apply {
            if (outcome == null && Build.VERSION.SDK_INT >= 31) {
                setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
        }
        .setOngoing(outcome == null)
        .setAutoCancel(outcome != null)
        .apply { if (outcome != null) setTimeoutAfter(10 * 60_000L) }
        .build()
}

/**
 * Single-flight generation-gated FGS coordinator mirroring BoxTone's AiRunNotice.
 * All lifecycle calls run on the main thread; the coordinator owns the HTTP call.
 */
object AiRunNotice {
    private var sequence = 0L
    private var active = 0L
    private var service: AiRunService? = null

    fun start(context: Context): Boolean {
        if (active != 0L) return false
        val app = context.applicationContext
        dismiss(app)
        active = ++sequence
        return try {
            val info = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(info)
            if (info.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
                return false
            }
            app.notices.createNotificationChannel(
                NotificationChannel(CHANNEL, "AI 空间分析进度与结果", NotificationManager.IMPORTANCE_LOW)
            )
            app.startForegroundService(Intent(app, AiRunService::class.java).putExtra(EXTRA_RUN, active)) != null
        } catch (_: RuntimeException) {
            false
        }
    }

    fun finish(context: Context, outcome: String?) {
        if (active == 0L) return
        active = 0L
        service?.end()
        service = null
        if (outcome == null) return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            val manager = context.notices
            if (manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL) != null) {
                manager.notify(FINISHED_ID, context.buildAiNotice(outcome))
            }
        } catch (_: RuntimeException) {
            // Do not discard in-app result on notification delivery failure.
        }
    }

    fun dismiss(context: Context) {
        runCatching { context.notices.cancel(FINISHED_ID) }
    }

    internal fun attach(owner: AiRunService, id: Long): Boolean {
        if (active == 0L || id != active) return false
        service = owner
        return true
    }

    internal fun detach(owner: AiRunService) {
        if (service === owner) service = null
    }
}

class AiRunService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val deadline = Runnable { end() }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always call startForeground first to satisfy Android's strict FGS deadline.
        try {
            val notice = buildAiNotice()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(RUNNING_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(RUNNING_ID, notice)
            }
        } catch (_: RuntimeException) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (AiRunNotice.attach(this, intent?.getLongExtra(EXTRA_RUN, 0L) ?: 0L)) {
            handler.removeCallbacks(deadline)
            handler.postDelayed(deadline, 330_000L)
        } else if (stopSelfResult(startId)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        return START_NOT_STICKY
    }

    internal fun end() {
        handler.removeCallbacks(deadline)
        AiRunNotice.detach(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) = end()

    override fun onDestroy() {
        handler.removeCallbacks(deadline)
        AiRunNotice.detach(this)
        super.onDestroy()
    }
}
