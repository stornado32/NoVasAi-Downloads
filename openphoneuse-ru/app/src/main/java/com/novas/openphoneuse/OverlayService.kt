package com.novas.openphoneuse

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.text.TextUtils
import android.view.*
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class OverlayService : Service() {
    companion object {
        const val EXTRA_STATUS = "extra_status"
        const val EXTRA_STATE = "extra_state"
        private const val AUTO_HIDE_MS = 7000L
        private const val SWIPE_RIGHT_PX = 40f

        @Volatile var isRunning: Boolean = false
        @Volatile var currentStatus: String = "NVPU · Готов к работе"
        @Volatile var currentState: NvpuState = NvpuState.READY

        fun start(context: Context, statusText: String = "NVPU · Готов к работе", state: NvpuState = NvpuState.READY) {
            currentStatus = statusText
            currentState = state
            val intent = Intent(context, OverlayService::class.java)
                .putExtra(EXTRA_STATUS, statusText)
                .putExtra(EXTRA_STATE, state.name)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun updateStatus(context: Context, statusText: String, state: NvpuState = currentState) {
            currentStatus = statusText
            currentState = state
            if (!isRunning) return
            context.startService(
                Intent(context, OverlayService::class.java)
                    .putExtra(EXTRA_STATUS, statusText)
                    .putExtra(EXTRA_STATE, state.name)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var rootView: View? = null
    private var statusTv: TextView? = null
    private var rightRow: LinearLayout? = null
    private var autoBtn: Button? = null
    private var modeBtn: Button? = null
    private var closeBtn: Button? = null
    private var params: WindowManager.LayoutParams? = null
    private var expanded = false
    private var autoHide = true

    private val hideRunnable = Runnable { if (autoHide) setExpanded(false) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        try {
            val notif = NvpuRuntime.buildStatusNotification(
                this,
                "NVPU оверлей активен",
                currentStatus,
                ongoing = true
            )
            startForeground(7004, notif)
        } catch (_: Exception) {}
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildView()
        setExpanded(false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_STATE)?.let {
            try { currentState = NvpuState.valueOf(it) } catch (_: Exception) {}
        }
        intent?.getStringExtra(EXTRA_STATUS)?.takeIf { it.isNotBlank() }?.let {
            currentStatus = it
            if (expanded) {
                statusTv?.text = currentStatus
                resetTimer()
            }
        }
        applyGlow()
        return START_STICKY
    }

    private fun glowColor(): Int = when (currentState) {
        NvpuState.READY -> Color.parseColor("#FF2ECC71")
        NvpuState.RUNNING -> Color.parseColor("#FF2196F3")
        NvpuState.ERROR -> Color.parseColor("#FFE82127")
    }

    private fun applyGlow() {
        val c = glowColor()
        rootView?.background = GradientDrawable().apply {
            setColor(Color.parseColor("#F20B0C10"))
            cornerRadius = 24f
            setStroke(if (expanded) 7 else 6, c)
        }
        statusTv?.setTextColor(if (!expanded) c else Color.WHITE)
    }

    private fun resetTimer() {
        mainHandler.removeCallbacks(hideRunnable)
        if (autoHide && expanded) mainHandler.postDelayed(hideRunnable, AUTO_HIDE_MS)
    }

    private fun refreshButtons() {
        autoBtn?.text = if (autoHide) "Авто" else "Фикс"
        modeBtn?.text = if (currentState == NvpuState.RUNNING) "Стоп" else "Старт"
    }

    private fun setExpanded(exp: Boolean) {
        val lp = params ?: return
        val v = rootView ?: return
        expanded = exp
        mainHandler.removeCallbacks(hideRunnable)
        if (exp) {
            lp.width = (resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtLeast(360)
            statusTv?.text = currentStatus
            statusTv?.maxLines = 2
            statusTv?.ellipsize = TextUtils.TruncateAt.END
            rightRow?.visibility = View.VISIBLE
            lp.x = 12
            lp.alpha = 0.98f
            resetTimer()
        } else {
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT
            rightRow?.visibility = View.GONE
            statusTv?.text = "NVPU ›"
            statusTv?.setPadding(12, 8, 12, 8)
            lp.x = 0
            lp.alpha = 0.90f
        }
        refreshButtons()
        applyGlow()
        try { wm?.updateViewLayout(v, lp) } catch (_: Exception) {}
    }

    private fun buildView() {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 8, 12, 8)
            gravity = Gravity.CENTER_VERTICAL
        }

        // Левая треть (weight = 1f) — статус / свайп / свернуть
        val tv = TextView(this).apply {
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 8 }
            setOnClickListener { if (expanded) setExpanded(false) else setExpanded(true) }
        }
        statusTv = tv

        // Правые 2/3 (weight = 2f) — 3 кнопки одинакового размера (каждая weight = 1f)
        val rr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f)
        }

        val bAuto = Button(this).apply {
            textSize = 10f; minimumWidth = 0; minWidth = 0; setPadding(4, 6, 4, 6)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 4 }
            setOnClickListener {
                autoHide = !autoHide
                refreshButtons()
                if (autoHide) resetTimer() else mainHandler.removeCallbacks(hideRunnable)
            }
        }
        autoBtn = bAuto

        val bMode = Button(this).apply {
            textSize = 10f; minimumWidth = 0; minWidth = 0; setPadding(4, 6, 4, 6)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 4 }
            setOnClickListener {
                if (currentState == NvpuState.RUNNING) {
                    NvpuRuntime.setState(this@OverlayService, NvpuState.READY, "NVPU · Остановлено пользователем")
                } else {
                    NvpuRuntime.setState(this@OverlayService, NvpuState.RUNNING, "NVPU · Активный режим")
                }
                refreshButtons()
                resetTimer()
            }
        }
        modeBtn = bMode

        val bClose = Button(this).apply {
            text = "Закрыть"; textSize = 10f; minimumWidth = 0; minWidth = 0; setPadding(4, 6, 4, 6)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { stopSelf() }
        }
        closeBtn = bClose

        rr.addView(bAuto)
        rr.addView(bMode)
        rr.addView(bClose)
        row.addView(tv)
        row.addView(rr)
        rightRow = rr
        refreshButtons()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 180 }
        params = lp

        var startY = 0; var downX = 0f; var downY = 0f
        row.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { startY = lp.y; downX = ev.rawX; downY = ev.rawY; if (expanded) resetTimer(); false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX; val dy = ev.rawY - downY
                    if (!expanded && dx > SWIPE_RIGHT_PX && abs(dy) < 110f) { setExpanded(true); true }
                    else if (expanded && abs(dy) > 12f) {
                        lp.y = (startY + dy.toInt()).coerceAtLeast(24)
                        try { wm?.updateViewLayout(row, lp) } catch (_: Exception) {}
                        resetTimer()
                        true
                    } else false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (expanded) resetTimer(); false }
                else -> false
            }
        }
        rootView = row
        wm?.addView(row, lp)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(hideRunnable)
        isRunning = false
        rootView?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        rootView = null; statusTv = null; rightRow = null; autoBtn = null; modeBtn = null; closeBtn = null; params = null
        super.onDestroy()
    }
}
