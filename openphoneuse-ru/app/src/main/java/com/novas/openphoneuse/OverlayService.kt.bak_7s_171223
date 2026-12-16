package com.novas.openphoneuse

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class OverlayService : Service() {
    companion object {
        const val ACTION_UPDATE_STATUS = "com.novas.openphoneuse.ACTION_UPDATE_STATUS"
        const val EXTRA_STATUS = "extra_status"
        private const val AUTO_HIDE_MS = 5000L
        private const val SWIPE_RIGHT_PX = 40f

        @Volatile var isRunning: Boolean = false
        @Volatile var currentStatus: String = "NoVas · Ожидание"

        fun start(context: Context, statusText: String = "NoVas · Ожидание") {
            currentStatus = statusText
            val intent = Intent(context, OverlayService::class.java).putExtra(EXTRA_STATUS, statusText)
            context.startService(intent)
        }

        fun updateStatus(context: Context, statusText: String) {
            currentStatus = statusText
            if (!isRunning) return
            val intent = Intent(context, OverlayService::class.java)
                .setAction(ACTION_UPDATE_STATUS)
                .putExtra(EXTRA_STATUS, statusText)
            context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var statusView: TextView? = null
    private var openBtn: Button? = null
    private var closeBtn: Button? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isExpanded: Boolean = false

    private val hideTimerRunnable = Runnable {
        setExpanded(false)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createOverlayView()
        setExpanded(false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val status = intent?.getStringExtra(EXTRA_STATUS)
        if (!status.isNullOrBlank()) {
            currentStatus = status
            if (isExpanded) {
                statusView?.text = currentStatus
                resetHideTimer()
            }
        }
        return START_NOT_STICKY
    }

    private fun resetHideTimer() {
        mainHandler.removeCallbacks(hideTimerRunnable)
        mainHandler.postDelayed(hideTimerRunnable, AUTO_HIDE_MS)
    }

    private fun setExpanded(expanded: Boolean) {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        isExpanded = expanded

        if (expanded) {
            mainHandler.removeCallbacks(hideTimerRunnable)
            openBtn?.visibility = View.VISIBLE
            closeBtn?.visibility = View.VISIBLE
            statusView?.text = currentStatus
            statusView?.setPadding(0, 0, 18, 0)
            params.x = 16
            params.alpha = 0.96f
            resetHideTimer()
        } else {
            mainHandler.removeCallbacks(hideTimerRunnable)
            openBtn?.visibility = View.GONE
            closeBtn?.visibility = View.GONE
            statusView?.text = "›"
            statusView?.setPadding(6, 4, 6, 4)
            params.x = 0
            params.alpha = 0.65f
        }

        try {
            windowManager?.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun createOverlayView() {
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#E61E1B2E"))
            cornerRadius = 24f
            setStroke(2, Color.parseColor("#FF7C4DFF"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = bg
            setPadding(20, 12, 20, 12)
            gravity = Gravity.CENTER_VERTICAL
        }

        val tv = TextView(this).apply {
            text = currentStatus
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(0, 0, 18, 0)
        }
        statusView = tv

        val btnOpen = Button(this).apply {
            text = "Окно"
            textSize = 12f
            setOnClickListener {
                val intent = Intent(this@OverlayService, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                startActivity(intent)
            }
        }
        openBtn = btnOpen

        val btnClose = Button(this).apply {
            text = "×"
            textSize = 14f
            setOnClickListener { stopSelf() }
        }
        closeBtn = btnClose

        container.addView(tv)
        container.addView(btnOpen)
        container.addView(btnClose)

        val typeFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            typeFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 180
        }
        layoutParams = params

        var initialY = 0
        var downX = 0f
        var downY = 0f
        var expandedBySwipe = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = params.y
                    downX = event.rawX
                    downY = event.rawY
                    expandedBySwipe = false
                    if (isExpanded) {
                        resetHideTimer()
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!isExpanded && dx > SWIPE_RIGHT_PX && abs(dy) < 110f) {
                        setExpanded(true)
                        expandedBySwipe = true
                    } else if (isExpanded && abs(dy) > 12f) {
                        params.y = (initialY + dy.toInt()).coerceAtLeast(24)
                        try {
                            windowManager?.updateViewLayout(container, params)
                        } catch (_: Exception) {
                        }
                        resetHideTimer()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isExpanded) {
                        resetHideTimer()
                    }
                    true
                }
                else -> false
            }
        }

        overlayView = container
        windowManager?.addView(container, params)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(hideTimerRunnable)
        isRunning = false
        overlayView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        statusView = null
        openBtn = null
        closeBtn = null
        layoutParams = null
        super.onDestroy()
    }
}
