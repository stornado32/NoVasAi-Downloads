package com.novas.openphoneuse

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class OverlayService : Service() {
    companion object {
        const val ACTION_UPDATE_STATUS = "com.novas.openphoneuse.ACTION_UPDATE_STATUS"
        const val EXTRA_STATUS = "extra_status"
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

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var statusView: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createOverlayView()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val status = intent?.getStringExtra(EXTRA_STATUS)
        if (!status.isNullOrBlank()) {
            statusView?.text = status
        }
        return START_NOT_STICKY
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

        val openBtn = Button(this).apply {
            text = "Окно"
            textSize = 12f
            setOnClickListener {
                val intent = Intent(this@OverlayService, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                startActivity(intent)
            }
        }

        val closeBtn = Button(this).apply {
            text = "×"
            textSize = 14f
            setOnClickListener { stopSelf() }
        }

        container.addView(tv)
        container.addView(openBtn)
        container.addView(closeBtn)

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
            x = 32
            y = 180
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager?.updateViewLayout(container, params)
                    true
                }
                else -> false
            }
        }

        overlayView = container
        windowManager?.addView(container, params)
    }

    override fun onDestroy() {
        isRunning = false
        overlayView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        statusView = null
        super.onDestroy()
    }
}
