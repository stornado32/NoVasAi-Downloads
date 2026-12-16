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
        private const val AUTO_COLLAPSE_MS = 3000L
        private const val SWIPE_RIGHT_THRESHOLD_PX = 45f

        @Volatile var isRunning: Boolean = false

        fun start(context: Context, statusText: String = "NoVas · Ожидание") {
            val intent = Intent(context, OverlayService::class.java).putExtra(EXTRA_STATUS, statusText)
            context.startService(intent)
        }

        fun updateStatus(context: Context, statusText: String) {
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

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var statusView: TextView? = null
    private var openBtn: Button? = null
    private var closeBtn: Button? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isCollapsed: Boolean = false

    private val collapseRunnable = Runnable {
        setCollapsedState(true)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createOverlayView()
        scheduleAutoCollapse()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val status = intent?.getStringExtra(EXTRA_STATUS)
        if (!status.isNullOrBlank()) {
            statusView?.text = status
            setCollapsedState(false)
            scheduleAutoCollapse()
        }
        return START_NOT_STICKY
    }

    private fun scheduleAutoCollapse() {
        handler.removeCallbacks(collapseRunnable)
        handler.postDelayed(collapseRunnable, AUTO_COLLAPSE_MS)
    }

    private fun setCollapsedState(collapsed: Boolean) {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        isCollapsed = collapsed

        if (collapsed) {
            openBtn?.visibility = View.GONE
            closeBtn?.visibility = View.GONE
            statusView?.text = "›"
            statusView?.setPadding(6, 4, 6, 4)
            params.x = 0
        } else {
            openBtn?.visibility = View.VISIBLE
            closeBtn?.visibility = View.VISIBLE
            statusView?.setPadding(0, 0, 18, 0)
            params.x = 24
        }

        try {
            windowManager?.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun createOverlayView() {
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#E61E1B2E"))
            cornerRadius = 28f
            setStroke(2, Color.parseColor("#FF7C4DFF"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = bg
            setPadding(24, 14, 24, 14)
            gravity = Gravity.CENTER_VERTICAL
        }

        val tv = TextView(this).apply {
            text = "NoVas · Готов"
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
            x = 24
            y = 180
        }
        layoutParams = params

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var expandedBySwipe = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(collapseRunnable)
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    expandedBySwipe = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY

                    if (isCollapsed && dx > SWIPE_RIGHT_THRESHOLD_PX && abs(dy) < 90f) {
                        setCollapsedState(false)
                        expandedBySwipe = true
                        true
                    } else if (!isCollapsed) {
                        params.x = (initialX + dx.toInt()).coerceAtLeast(0)
                        params.y = (initialY + dy.toInt()).coerceAtLeast(0)
                        windowManager?.updateViewLayout(container, params)
                        true
                    } else {
                        true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY
                    if (isCollapsed && !expandedBySwipe && abs(dx) < 20f && abs(dy) < 20f) {
                        setCollapsedState(false)
                    }
                    scheduleAutoCollapse()
                    true
                }
                else -> false
            }
        }

        overlayView = container
        windowManager?.addView(container, params)
    }

    override fun onDestroy() {
        handler.removeCallbacks(collapseRunnable)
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
