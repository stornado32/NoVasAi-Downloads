package com.novas.openphoneuse

import android.app.*
import android.content.*
import android.net.*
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
    const val CH_ID = "nvpu_status_channel"
    private val logFile: File get() = File("/sdcard/Download/NVPU.txt")
    private val settingsFile: File get() = File("/sdcard/Download/NVPU_settings.json")
    private val h = Handler(Looper.getMainLooper())
    private var rec: Runnable? = null

    @Volatile
    var currentState: NvpuState = NvpuState.READY
        private set

    val state: NvpuState
        get() = currentState

    private fun now(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

    @Synchronized
    fun log(tag: String, msg: String, ctx: Context? = null) {
        val line = "[${now()}] [$tag] $msg\n"
        try {
            logFile.parentFile?.mkdirs()
            logFile.appendText(line, Charsets.UTF_8)
        } catch (_: Exception) {
            ctx?.let {
                try {
                    File(it.filesDir, "NVPU.txt").appendText(line, Charsets.UTF_8)
                } catch (_: Exception) {}
            }
        }
    }

    fun appendLog(cat: String, msg: String, ctx: Context? = null) = log(cat, msg, ctx)
    fun logThought(ctx: Context, t: String) { if (t.isNotBlank()) log("THOUGHT", t.trim(), ctx) }
    fun logAction(ctx: Context, a: String) { if (a.isNotBlank()) log("ACTION", a.trim(), ctx) }
    fun logResult(ctx: Context, r: String) { if (r.isNotBlank()) log("RESULT", r.trim(), ctx) }

    fun setState(ctx: Context, s: NvpuState, txt: String? = null) {
        currentState = s
        val m = txt ?: when (s) {
            NvpuState.READY -> "NVPU · Готов к работе"
            NvpuState.RUNNING -> "NVPU · Выполняется задача"
            NvpuState.ERROR -> "NVPU · Проблема или обрыв связи"
        }
        log("STATE", "${s.name}: $m", ctx)
        try {
            OverlayService.updateStatus(ctx, m, s)
        } catch (_: Exception) {}
    }

    fun ensureCh(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CH_ID, "NVPU статус и связь", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    fun buildNotif(ctx: Context, t: String, txt: String, ongoing: Boolean = false): Notification {
        ensureCh(ctx)
        val pi = PendingIntent.getActivity(
            ctx, 10,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, CH_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(t)
            .setContentText(txt)
            .setOngoing(ongoing)
            .setContentIntent(pi)
            .build()
    }

    fun notifyLaunch(ctx: Context) {
        log("LIFECYCLE", "Запуск NVPU", ctx)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(7001, buildNotif(ctx, "NVPU запущен", "Фон и лог /sdcard/Download/NVPU.txt активны"))
        try {
            val i = Intent(ctx, NvpuNotifierService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
            else ctx.startService(i)
        } catch (_: Exception) {}
    }

    fun notifyConn(ctx: Context, t: String, txt: String, err: Boolean) {
        log(if (err) "DISCONNECT" else "RECONNECT", "$t — $txt", ctx)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val icon = if (err) android.R.drawable.stat_notify_error else android.R.drawable.stat_notify_sync
        val n = NotificationCompat.Builder(ctx, CH_ID)
            .setSmallIcon(icon)
            .setContentTitle(t)
            .setContentText(txt)
            .setAutoCancel(!err)
            .build()
        nm.notify(7002, n)
    }

    fun hasNet(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Exception) { false }

    fun bridgeOk(): Boolean = try {
        val c = (URL("http://127.0.0.1:8766/health").openConnection() as HttpURLConnection).apply {
            connectTimeout = 1500
            readTimeout = 1500
        }
        val ok = c.responseCode == 200
        c.disconnect()
        ok
    } catch (_: Exception) { false }

    fun startReconnectLoop(ctx: Context, onOk: (() -> Unit)? = null) {
        if (rec != null) return
        setState(ctx, NvpuState.ERROR, "NVPU · Обрыв связи, реконнект...")
        notifyConn(ctx, "NVPU: обрыв связи", "Потеряна связь. Реконнект...", true)
        var n = 0
        val r = object : Runnable {
            override fun run() {
                n++
                Thread {
                    val net = hasNet(ctx)
                    val br = bridgeOk()
                    h.post {
                        if (net || br) {
                            rec = null
                            setState(ctx, NvpuState.READY, "NVPU · Связь восстановлена")
                            notifyConn(ctx, "NVPU: связь восстановлена", "Попыток: $n", false)
                            onOk?.invoke()
                        } else {
                            log("RECONNECT", "Попытка #$n (сеть=$net, мост=$br)", ctx)
                            h.postDelayed(this, 4000L)
                        }
                    }
                }.start()
            }
        }
        rec = r
        h.postDelayed(r, 1500L)
    }

    @Synchronized
    fun saveSettings(ctx: Context, data: Map<String, Any?>) {
        try {
            val o = JSONObject()
            for ((k, v) in data) if (v != null) o.put(k, v)
            o.put("saved_at", now())
            settingsFile.parentFile?.mkdirs()
            settingsFile.writeText(o.toString(2), Charsets.UTF_8)
            ctx.getSharedPreferences("nvpu_prefs", Context.MODE_PRIVATE)
                .edit().putString("last_json", o.toString()).apply()
            log("SETTINGS", "Сохранено в ${settingsFile.absolutePath}", ctx)
        } catch (e: Exception) {
            log("ERROR", "Сохранение настроек: ${e.message}", ctx)
        }
    }

    fun saveExternalSettings(ctx: Context, data: Map<String, Any?>) = saveSettings(ctx, data)

    @Synchronized
    fun loadSettings(ctx: Context): JSONObject {
        try {
            if (settingsFile.exists() && settingsFile.length() > 0) {
                val raw = settingsFile.readText(Charsets.UTF_8)
                ctx.getSharedPreferences("nvpu_prefs", Context.MODE_PRIVATE)
                    .edit().putString("last_json", raw).apply()
                log("SETTINGS", "Загружено из ${settingsFile.absolutePath}", ctx)
                return JSONObject(raw)
            }
        } catch (_: Exception) {}
        val fb = ctx.getSharedPreferences("nvpu_prefs", Context.MODE_PRIVATE)
            .getString("last_json", "{}") ?: "{}"
        return try { JSONObject(fb) } catch (_: Exception) { JSONObject() }
    }

    fun loadExternalSettings(ctx: Context): JSONObject = loadSettings(ctx)
}

class NvpuNotifierService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(7003, NvpuRuntime.buildNotif(this, "NVPU в фоне", "Лог в /sdcard/Download/NVPU.txt", true))
        } catch (_: Exception) {}
        return START_STICKY
    }
}
