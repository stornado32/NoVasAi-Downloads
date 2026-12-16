package com.novas.openphoneuse

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class NvpuState { READY, RUNNING, ERROR }

object NvpuRuntime {
    const val CH_ID = "nvpu_status_channel"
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
            val ch = NotificationChannel(CH_ID, "NVPU — статус, фон и связь", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
    }

    fun buildStatusNotification(context: Context, title: String, text: String, ongoing: Boolean = false): Notification {
        ensureChannel(context)
        val pi = PendingIntent.getActivity(
            context, 10,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CH_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(ongoing)
            .setContentIntent(pi)
            .build()
    }

    fun notifyLaunch(context: Context) {
        ensureChannel(context)
        appendLog("LIFECYCLE", "Запуск NVPU", context)
        val notif = buildStatusNotification(
            context,
            "NVPU запущен",
            "Фоновый режим активен · лог: /sdcard/Download/NVPU.txt",
            ongoing = false
        )
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(7001, notif)
        try {
            val svc = Intent(context, NvpuNotifierService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(svc)
            else context.startService(svc)
        } catch (_: Exception) {}
    }

    fun notifyConnectionEvent(context: Context, title: String, text: String, isError: Boolean) {
        ensureChannel(context)
        appendLog(if (isError) "DISCONNECT" else "RECONNECT", "$title — $text", context)
        val notif = NotificationCompat.Builder(context, CH_ID)
            .setSmallIcon(if (isError) android.R.drawable.stat_notify_error else android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(!isError)
            .build()
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(7002, notif)
    }

    fun hasInternet(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val cap = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return false
        cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) { false }

    fun isBridgeReachable(): Boolean = try {
        val conn = (URL("http://127.0.0.1:8766/health").openConnection() as HttpURLConnection).apply {
            connectTimeout = 1500; readTimeout = 1500
        }
        val ok = conn.responseCode == 200
        conn.disconnect()
        ok
    } catch (_: Exception) { false }

    fun startReconnectLoop(context: Context, onRecovered: (() -> Unit)? = null) {
        if (reconnectRunnable != null) return
        setState(context, NvpuState.ERROR, "NVPU · Обрыв связи, реконнект...")
        notifyConnectionEvent(context, "NVPU: обрыв связи", "Потеряна связь. Выполняется реконнект...", true)
        var attempt = 0
        val r = object : Runnable {
            override fun run() {
                attempt++
                Thread {
                    val netOk = hasInternet(context)
                    val bridgeOk = isBridgeReachable()
                    mainHandler.post {
                        if (netOk || bridgeOk) {
                            reconnectRunnable = null
                            setState(context, NvpuState.READY, "NVPU · Связь восстановлена")
                            notifyConnectionEvent(context, "NVPU: связь восстановлена", "Попыток: $attempt", false)
                            onRecovered?.invoke()
                        } else {
                            appendLog("RECONNECT", "Попытка #$attempt (сеть=$netOk, мост=$bridgeOk)", context)
                            mainHandler.postDelayed(this, 4000L)
                        }
                    }
                }.start()
            }
        }
        reconnectRunnable = r
        mainHandler.postDelayed(r, 1500L)
    }

    @Synchronized
    fun saveExternalSettings(context: Context, data: Map<String, Any?>) {
        try {
            val obj = JSONObject()
            for ((k, v) in data) if (v != null) obj.put(k, v)
            obj.put("saved_at", nowStr())
            settingsFile.parentFile?.mkdirs()
            settingsFile.writeText(obj.toString(2), Charsets.UTF_8)
            context.getSharedPreferences("nvpu_prefs", Context.MODE_PRIVATE)
                .edit().putString("last_settings_json", obj.toString()).apply()
            appendLog("SETTINGS", "Сохранено в ${settingsFile.absolutePath}", context)
        } catch (e: Exception) {
            appendLog("ERROR", "Сохранение настроек: ${e.message}", context)
        }
    }

    @Synchronized
    fun loadExternalSettings(context: Context): JSONObject {
        try {
            if (settingsFile.exists() && settingsFile.length() > 0) {
                val raw = settingsFile.readText(Charsets.UTF_8)
                context.getSharedPreferences("nvpu_prefs", Context.MODE_PRIVATE)
                    .edit().putString("last_settings_json", raw).apply()
                appendLog("SETTINGS", "Загружено из ${settingsFile.absolutePath}", context)
                return JSONObject(raw)
            }
        } catch (_: Exception) {}
        val fb = context.getSharedPreferences("nvpu_prefs", Context.MODE_PRIVATE)
            .getString("last_settings_json", "{}") ?: "{}"
        return try { JSONObject(fb) } catch (_: Exception) { JSONObject() }
    }
}

class NvpuNotifierService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notif = NvpuRuntime.buildStatusNotification(
            this,
            "NVPU работает в фоне",
            "Мониторинг и запись лога в /sdcard/Download/NVPU.txt",
            ongoing = true
        )
        try { startForeground(7003, notif) } catch (_: Exception) {}
        return START_STICKY
    }
}
