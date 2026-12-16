package com.novas.openphoneuse

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.*
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

enum class NvpuState { READY, RUNNING, ERROR }

object NvpuRuntime {
    private const val CH_ID = "nvpu_status_channel"
    private val logFile: File get() = File("/sdcard/Download/NVPU.txt")
    private val settingsFile: File get() = File("/sdcard/Download/NVPU_settings.json")
    private val mainHandler = Handler(Looper.getMainLooper())
    private var reconnectRunnable: Runnable? = null

    @Volatile var currentState: NvpuState = NvpuState.READY
        private set

    private fun nowStr(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

    @Synchronized
    fun appendLog(category: String, message: String, appContext: Context? = null) {
        val line = "[${nowStr()}] [$category] $message\n"
        try {
            logFile.parentFile?.mkdirs()
            logFile.appendText(line, Charsets.UTF_8)
        } catch (_: Exception) {
            appContext?.let {
                try { File(it.filesDir, "NVPU.txt").appendText(line, Charsets.UTF_8) } catch (_: Exception) {}
            }
        }
    }

    fun setState(context: Context, state: NvpuState, statusText: String? = null) {
        currentState = state
        val msg = statusText ?: when (state) {
            NvpuState.READY -> "NVPU · Готов к работе"
            NvpuState.RUNNING -> "NVPU · Выполняется задача"
            NvpuState.ERROR -> "NVPU · Проблема или обрыв связи"
        }
        appendLog("STATE", "${state.name}: $msg", context)
        try { OverlayService.updateStatus(context, msg, state) } catch (_: Exception) {}
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CH_ID, "NVPU — статус и связь", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    fun notifyLaunch(context: Context) {
        ensureChannel(context)
        appendLog("LIFECYCLE", "Запуск NVPU", context)
        val pi = PendingIntent.getActivity(
            context, 10,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CH_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("NVPU запущен")
            .setContentText("Фон и лог Download/NVPU.txt активны")
            .setContentIntent(pi).build()
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(7001, notif)
        try { context.startService(Intent(context, NvpuNotifierService::class.java)) } catch (_: Exception) {}
    }
