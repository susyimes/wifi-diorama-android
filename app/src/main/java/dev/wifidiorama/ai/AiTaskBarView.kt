package dev.wifidiorama.ai

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** Persistent bottom/floating task bar shown when an AI request is minimized or has an unread result. */
class AiTaskBarView(
    private val activity: Activity,
    private val coordinator: AiCoordinator
) : LinearLayout(activity) {
    private val dp = activity.resources.displayMetrics.density
    private val spinner: ProgressBar
    private val statusText: TextView
    private val actionText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            sync()
            if (coordinator.activeTask?.running == true && visibility == View.VISIBLE) {
                handler.postDelayed(this, 1000L)
            }
        }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(d(14), d(9), d(14), d(9))
        visibility = View.GONE

        spinner = ProgressBar(activity).apply {
            indeterminateDrawable?.setTint(Color.WHITE)
        }
        addView(spinner, LayoutParams(d(18), d(18)).apply { rightMargin = d(10) })

        statusText = TextView(activity).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setSingleLine(true)
        }
        addView(statusText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        actionText = TextView(activity).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(d(10), 0, 0, 0)
        }
        addView(actionText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        setOnClickListener { coordinator.restore(activity) }
    }

    private fun d(v: Int): Int = Math.round(v * dp)

    fun sync() {
        val run = coordinator.activeTask
        if (run == null || (run.running && !run.minimized)) {
            visibility = View.GONE
            handler.removeCallbacks(tick)
            return
        }
        visibility = View.VISIBLE
        val waiting = run.running
        val failed = run.failure != null
        val tint = when {
            waiting -> 0xFF087B65.toInt()
            failed -> 0xFFC2410C.toInt()
            else -> 0xFF15803D.toInt()
        }
        background = GradientDrawable().apply {
            setColor(tint)
            cornerRadius = d(15).toFloat()
        }
        spinner.visibility = if (waiting) View.VISIBLE else View.GONE
        statusText.text = when {
            waiting -> "${run.title} · 分析中 ${run.elapsedText()}"
            failed -> "${run.title} · 未完成"
            else -> "${run.title} · 已完成"
        }
        actionText.text = when {
            waiting -> "还原 ▸"
            failed -> "查看原因 ▸"
            else -> "查看结果 ▸"
        }
        handler.removeCallbacks(tick)
        if (waiting) handler.postDelayed(tick, 1000L)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
}
