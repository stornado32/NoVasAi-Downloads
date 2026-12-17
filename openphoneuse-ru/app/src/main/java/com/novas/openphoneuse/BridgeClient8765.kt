package com.novas.openphoneuse

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** HTTP-клиент локального моста. Все координаты передаются в пикселях экрана. */
class BridgeClient8765(baseUrl: String = "http://127.0.0.1:8765") {
    private val baseUrl = baseUrl.trim().trimEnd('/')
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun health(): String = get("/health")

    /** Возвращает описание/данные снимка как исходный JSON или текст моста. */
    fun screen(): String {
        var lastError: Exception? = null
        val bases = listOf(baseUrl, "http://127.0.0.1:45287").distinct()
        for (b in bases) {
            for (path in listOf("/screen", "/snapshot")) {
                try {
                    val req = Request.Builder().url(b.trimEnd('/') + path).get().build()
                    return execute(req)
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }
        throw IllegalStateException("Не удалось получить экран через /screen или /snapshot", lastError)
    }

    fun tap(x: Int, y: Int): String = action("tap", JSONObject().put("x", x).put("y", y))

    fun type(text: String): String = action("type", JSONObject().put("text", text))

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): String = action(
        "swipe",
        JSONObject().put("x1", x1).put("y1", y1).put("x2", x2).put("y2", y2)
    )

    fun back(): String = action("back")

    fun home(): String = action("home")

    fun openApp(packageName: String): String = action(
        "open_app",
        JSONObject().put("package_name", packageName)
    )

    /** Универсальная точка выполнения действия для совместимости с мостом. */
    fun action(name: String, arguments: JSONObject = JSONObject()): String {
        val payload = JSONObject(arguments.toString()).put("action", name)
        return post("/action", payload)
    }

    private fun get(path: String): String {
        val request = Request.Builder().url(baseUrl + path).get().build()
        return execute(request)
    }

    private fun post(path: String, payload: JSONObject): String {
        val body = payload.toString().toRequestBody(jsonType)
        val request = Request.Builder().url(baseUrl + path).post(body).build()
        return execute(request)
    }

    private fun execute(request: Request): String {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Мост вернул HTTP ${response.code}: ${body.take(500)}")
            }
            return body.ifBlank { "OK" }
        }
    }
}
