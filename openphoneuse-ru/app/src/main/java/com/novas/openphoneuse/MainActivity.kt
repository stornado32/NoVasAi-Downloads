package com.novas.openphoneuse

import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val DEFAULT_SEED_KEY = "sk-e0d6dc8581ff6600ef14c4c34984d091eab8574c77eef93181053fe4b82010ad"
private const val PREFS_NAME = "novas_phoneuse_prefs"
private const val KEY_BRIDGE_URL = "bridge_url"
private const val KEY_ENDPOINT = "endpoint"
private const val KEY_MODEL = "model"
private const val KEY_API_KEY = "api_key"
private const val KEY_LAST_TASK = "last_task"
private const val KEY_HISTORY_JSON = "history_json"
private const val KEY_REQ_COUNT = "req_count"
private const val KEY_TOKENS_USED = "tokens_used"
private const val KEY_REM_REQ = "rem_req"
private const val KEY_LIM_REQ = "lim_req"
private const val KEY_REM_TOK = "rem_tok"
private const val KEY_LIM_TOK = "lim_tok"

private data class HistoryEntry(
    val time: String,
    val task: String,
    val step: Int,
    val summary: String
)

private class StorageManager(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadString(key: String, defaultValue: String): String =
        prefs.getString(key, defaultValue) ?: defaultValue

    fun saveString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    fun loadHistory(): List<HistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY_JSON, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        HistoryEntry(
                            time = obj.optString("time", ""),
                            task = obj.optString("task", ""),
                            step = obj.optInt("step", 0),
                            summary = obj.optString("summary", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun appendHistory(entry: HistoryEntry, maxItems: Int = 80): List<HistoryEntry> {
        val updated = (loadHistory() + entry).takeLast(maxItems)
        val arr = JSONArray()
        for (item in updated) {
            arr.put(
                JSONObject()
                    .put("time", item.time)
                    .put("task", item.task)
                    .put("step", item.step)
                    .put("summary", item.summary)
            )
        }
        prefs.edit().putString(KEY_HISTORY_JSON, arr.toString()).apply()
        return updated
    }

    fun clearHistory() {
        prefs.edit().putString(KEY_HISTORY_JSON, "[]").apply()
    }
}

private fun nowTime(): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

private fun canDrawOverlayNow(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

private fun copyTextBlock(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(ctx, "Скопировано: $label", Toast.LENGTH_SHORT).show()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NvpuRuntime.notifyLaunch(this)
        NvpuRuntime.loadExternalSettings(this)
        setContent { MaterialTheme { Surface { AgentScreen() } } }
    }
}

@Composable
private fun AgentScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val storage = remember(context) { StorageManager(context) }
    val scope = rememberCoroutineScope()

    var bridgeUrl by remember {
        mutableStateOf(storage.loadString(KEY_BRIDGE_URL, "http://127.0.0.1:8765"))
    }
    var endpoint by remember {
        mutableStateOf(storage.loadString(KEY_ENDPOINT, "https://openminds.one/v1"))
    }
    var model by remember {
        mutableStateOf(storage.loadString(KEY_MODEL, "gpt-6-astra"))
    }
    var apiKey by remember {
        mutableStateOf(storage.loadString(KEY_API_KEY, ""))
    }
    var task by remember {
        mutableStateOf(storage.loadString(KEY_LAST_TASK, ""))
    }
    var history by remember { mutableStateOf(storage.loadHistory()) }

    var bridgeStatus by remember { mutableStateOf("Проверка не выполнялась") }
    var bridgeCheckState by remember { mutableStateOf("idle") } // idle | checking | ok | error
    var bridgeCheckDetail by remember { mutableStateOf("Нажмите «Проверить мост» для диагностики") }
    var providerStatus by remember { mutableStateOf("OpenAI-совместимый · $model") }
    var currentStep by remember { mutableStateOf("Ожидание запуска") }
    var reasoning by remember { mutableStateOf("—") }
    var selectedAction by remember { mutableStateOf("—") }
    var log by remember {
        mutableStateOf(
            if (history.isEmpty()) "Готово к работе."
            else "Загружена история (${history.size} записей). Готово к работе."
        )
    }
    var overlayGranted by remember { mutableStateOf(canDrawOverlayNow(context)) }
    var overlayActive by remember { mutableStateOf(OverlayService.isRunning) }
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayGranted = canDrawOverlayNow(context)
                overlayActive = OverlayService.isRunning
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun persistSettings() {
        storage.saveString(KEY_BRIDGE_URL, bridgeUrl.trim())
        storage.saveString(KEY_ENDPOINT, endpoint.trim())
        storage.saveString(KEY_MODEL, model.trim())
        storage.saveString(KEY_API_KEY, apiKey.trim())
        storage.saveString(KEY_LAST_TASK, task)
    }

    fun appendLog(line: String) {
        val lines = (log + "\n" + line).lines().takeLast(150)
        log = lines.joinToString("\n")
    }

    fun syncOverlay(status: String, isError: Boolean = false) {
        if (OverlayService.isRunning) {
            if (isError) {
                OverlayService.updateStatus(context, status, NvpuState.ERROR)
            } else {
                OverlayService.updateStatus(context, status, NvpuState.RUNNING)
            }
        }
    }

    fun recordMemory(stepNum: Int, summary: String) {
        history = storage.appendHistory(
            HistoryEntry(
                time = nowTime(),
                task = task.trim(),
                step = stepNum,
                summary = summary.take(240)
            )
        )
    }

    fun formatRecentMemory(): String =
        history.takeLast(8).joinToString("\n") {
            "- [${it.time}] шаг ${it.step} (${it.task}):${it.summary}"
        }

    fun startAgent() {
        if (running || task.isBlank()) return
        persistSettings()
        running = true
        log = "Цикл агента запущен."
        syncOverlay("NoVas · Старт")
        job = scope.launch {
            val bridge = BridgeClient8765(bridgeUrl)
            val llm = OpenAiCompatibleClient(endpoint, apiKey)
            var step = 0
            try {
                while (isActive && running && step < 50) {
                    step++
                    currentStep = "$step из 50"
                    syncOverlay("NoVas · Шаг $step/50")
                    try {
                        withContext(Dispatchers.IO) { bridge.health() }
                        bridgeStatus = "Подключён · :8765"
                        val screen = withContext(Dispatchers.IO) { bridge.screen() }
                        val recentMemory = formatRecentMemory()
                        val result = withContext(Dispatchers.IO) {
                            llm.nextAction(model, task, screen, step, recentMemory)
                        }
                        reasoning = result.reasoning.ifBlank { "Агент не предоставил объяснение." }
                        selectedAction = if (result.done) "Завершить задачу" else result.action.toString()
                        providerStatus = "Доступен · OpenAI-совместимый · $model"
                        appendLog("Шаг $step: получено решение агента.")
                        if (result.done) {
                            recordMemory(step, "Завершено: $reasoning")
                            appendLog("Агент сообщил о завершении задачи.")
                            syncOverlay("NoVas · Готово")
                            break
                        }
                        val response = withContext(Dispatchers.IO) {
                            val actType = result.action.optString("type")
                            if (actType == "wait") {
                                val sec = result.action.optDouble("seconds", 0.0)
                                val ms = if (sec > 0.0) (sec * 1000.0).toLong() else result.action.optLong("ms", 1500L)
                                kotlinx.coroutines.delay(ms.coerceIn(200L, 15000L))
                                "{\"status\":\"waited_ms\",\"ms\":${ms.coerceIn(200L, 15000L)}}"
                            } else {
                                bridge.action(actType, result.action)
                            }
                        }
                        recordMemory(step, "$selectedAction ->${response.take(120)}")
                        appendLog("Мост: ${response.take(400)}")
                        delay(700)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val errText = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                        val timeNow = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
                        bridgeCheckState = "error"
                        bridgeStatus = "Ошибка подключения/запроса"
                        bridgeCheckDetail = "[$timeNow] Ошибка: ${errText.take(120)}"
                        providerStatus = "Ошибка · OpenAI-совместимый · $model"
                        recordMemory(step, "Ошибка: $errText")
                        appendLog("Ошибка на шаге $step: $errText")
                        syncOverlay("NoVas · Ошибка", isError = true)
                        break
                    }
                }
                if (step >= 50) appendLog("Достигнут предел в 50 шагов.")
            } finally {
                running = false
                currentStep = if (step == 0) "Остановлено" else "$step (завершено/остановлено)"
            }
        }
    }

    val overlayLabel = when {
        !overlayGranted -> "Не выдано"
        overlayActive -> "Разрешено · Активен"
        else -> "Разрешено · Выключен"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("NoVasPhoneUse", style = MaterialTheme.typography.headlineMedium)
        Text("E2E Build: Termux + GitHub + OpenMind", style = MaterialTheme.typography.labelSmall)

        data class BridgeVisual(
            val bg: Color,
            val border: Color,
            val dot: Color,
            val title: String
        )
        val visual = when (bridgeCheckState) {
            "checking" -> BridgeVisual(Color(0xFF1E293B), Color(0xFF38BDF8), Color(0xFF38BDF8), "Проверка")
            "ok" -> BridgeVisual(Color(0xFF064E3B), Color(0xFF34D399), Color(0xFF34D399), "Активен")
            "error" -> BridgeVisual(Color(0xFF7F1D1D), Color(0xFFF87171), Color(0xFFF87171), "Ошибка")
            else -> BridgeVisual(Color(0xFF1E293B), Color(0xFF64748B), Color(0xFF94A3B8), "Ожидание")
        }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(visual.bg)
            .border(BorderStroke(1.dp, visual.border), RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(visual.dot)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${visual.title} · $bridgeStatus",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = bridgeCheckDetail,
                    color = Color(0xFFE2E8F0),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
        Text("LLM-провайдер: $providerStatus")
        Text("Поверх других окон (Overlay): $overlayLabel")

        OutlinedTextField(
            value = bridgeUrl,
            onValueChange = {
                bridgeUrl = it
                storage.saveString(KEY_BRIDGE_URL, it.trim())
            },
            label = { Text("Адрес моста") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        OutlinedTextField(
            value = endpoint,
            onValueChange = {
                endpoint = it
                storage.saveString(KEY_ENDPOINT, it.trim())
            },
            label = { Text("URL OpenAI-совместимого API") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        OutlinedTextField(
            value = model,
            onValueChange = {
                model = it
                providerStatus = "OpenAI-совместимый · $model"
                storage.saveString(KEY_MODEL, it.trim())
            },
            label = { Text("Модель") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        OutlinedTextField(
            value = apiKey,
            onValueChange = {
                apiKey = it
                storage.saveString(KEY_API_KEY, it.trim())
            },
            label = { Text("API-ключ") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation()
        )
        OutlinedTextField(
            value = task,
            onValueChange = {
                task = it
                storage.saveString(KEY_LAST_TASK, it)
            },
            label = { Text("Задача для агента") },
            placeholder = { Text("Например: открой настройки и найди раздел Wi-Fi") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { startAgent() },
                enabled = !running && task.isNotBlank(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Text("Старт", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            Button(
                onClick = {
                    running = false
                    job?.cancel()
                    appendLog("Запрошена остановка цикла.")
                    syncOverlay("NoVas · Стоп")
                },
                enabled = running,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Text("Стоп", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            Button(
                onClick = {
                    persistSettings()
                    scope.launch {
                        val portLabel = bridgePortLabel(bridgeUrl)
                        val timeNow = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
                        bridgeCheckState = "checking"
                        bridgeStatus = "Проверка $portLabel..."
                        bridgeCheckDetail = "Опрашиваем ${bridgeUrl.trim().trimEnd('/')}/health"
                        try {
                            val healthResp = withContext(Dispatchers.IO) {
                                BridgeClient8765(bridgeUrl).health()
                            }.trim()
                            val shortResp = healthResp.replace("\n", " ").take(90)
                            bridgeCheckState = "ok"
                            bridgeStatus = "Подключён · $portLabel"
                            bridgeCheckDetail = "[$timeNow] OK · ${if (shortResp.isNotBlank()) shortResp else "health отвечает"}"
                            appendLog("Мост ($portLabel) доступен [$timeNow]: $shortResp")
                            Toast.makeText(context, "Мост подключён ($portLabel)", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            val errMsg = e.message ?: e.javaClass.simpleName
                            bridgeCheckState = "error"
                            bridgeStatus = "Не подключён · $portLabel"
                            bridgeCheckDetail = "[$timeNow] Ошибка: ${errMsg.take(110)}"
                            appendLog("Ошибка моста ($portLabel) [$timeNow]: $errMsg")
                            Toast.makeText(context, "Мост недоступен ($portLabel)", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Text("Проверить мост", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    storage.clearHistory()
                    history = emptyList()
                    appendLog("Память и история очищены.")
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text("Очистить память", maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = {
                    if (!canDrawOverlayNow(context)) {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    } else {
                        overlayGranted = true
                        if (OverlayService.isRunning) {
                            OverlayService.stop(context)
                            overlayActive = false
                            appendLog("Плавающее окно скрыто.")
                        } else {
                            OverlayService.start(context, "NoVas · Активен")
                            overlayActive = true
                            appendLog("Плавающее окно запущено поверх экранов.")
                        }
                    }
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    if (!overlayGranted) "Разрешить оверлей"
                    else if (overlayActive) "Скрыть оверлей"
                    else "Показать оверлей",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        InfoCard("Текущий шаг", currentStep)
        InfoCard("Рассуждение агента", reasoning)
        InfoCard("Выбранное действие", selectedAction)

        val historyText = if (history.isEmpty()) {
            "История пока пуста."
        } else {
            history.takeLast(15).joinToString("\n") {
                "[${it.time}] шаг ${it.step} · ${it.task.take(40)}:${it.summary}"
            }
        }
        InfoCard("Память и история (${history.size})", historyText)
        InfoCard("Журнал выполнения", log)
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun InfoCard(title: String, value: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(value)
        }
    }
}

private data class AgentDecision(
    val reasoning: String,
    val action: JSONObject,
    val done: Boolean
)

/** Клиент chat/completions для API, совместимых с форматом OpenAI. */
private fun bridgePortLabel(rawUrl: String): String {
    val trimmed = rawUrl.trim().trimEnd('/')
    val match = Regex(""":(\d+)(?:/|$)""").find(trimmed)
    return if (match != null) ":${match.groupValues[1]}" else trimmed
}

private class OpenAiCompatibleClient(endpoint: String, private val apiKey: String) {
    private val baseUrl = endpoint.trim().trimEnd('/')
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun extractResponsesText(root: JSONObject): String {
        val direct = root.optString("output_text", "")
        if (direct.isNotBlank()) return direct
        val sb = StringBuilder()
        val outputArr = root.optJSONArray("output")
        if (outputArr != null) {
            for (i in 0 until outputArr.length()) {
                val item = outputArr.optJSONObject(i) ?: continue
                val contentArr = item.optJSONArray("content")
                if (contentArr != null) {
                    for (j in 0 until contentArr.length()) {
                        val cObj = contentArr.optJSONObject(j) ?: continue
                        val txt = cObj.optString("text", "")
                        if (txt.isNotBlank()) {
                            if (sb.isNotEmpty()) sb.append("\n")
                            sb.append(txt)
                        }
                    }
                }
            }
        }
        return sb.toString()
    }

    fun nextAction(
        model: String,
        task: String,
        screen: String,
        step: Int,
        recentMemory: String = ""
    ): AgentDecision {
        require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://")) {
            "Укажите корректный URL API, начинающийся с http:// или https://"
        }
        require(model.isNotBlank()) { "Укажите имя модели" }
        require(apiKey.isNotBlank()) { "Укажите API-ключ LLM-провайдера" }

        val systemPrompt = """
            Ты — агент управления Android-устройством. Отвечай только одним JSON-объектом без Markdown.
            Формат: {"reasoning":"краткое объяснение на русском","done":false,"action":{"type":"tap","x":10,"y":20}}
            Разрешённые type: tap (x,y), double_tap (x,y), long_press (x,y,duration_ms?), type (text), swipe (x1,y1,x2,y2), scroll (direction: up|down|left|right, distance?), wait (seconds?), back, home, recents, notifications, quick_settings, enter, press_key (key), open_app (package_name).
            Если задача завершена, верни {"reasoning":"...","done":true,"action":{"type":"back"}}.
            Не утверждай, что действие выполнено, пока не увидел результат на экране. Используй только сведения из описания экрана.
        """.trimIndent()

        val memoryBlock = if (recentMemory.isBlank()) "" else "\nНедавняя память прошлых шагов:\n$recentMemory"
        val userPrompt = "Задача пользователя: $task\nНомер шага: $step$memoryBlock\nОписание/данные текущего экрана:\n${screen.take(14000)}"

        val useResponses = baseUrl.contains("openminds.one", ignoreCase = true) || baseUrl.endsWith("/responses")

        val url = if (useResponses) {
            if (baseUrl.endsWith("/responses")) baseUrl else "$baseUrl/responses"
        } else {
            if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"
        }

        val payload = if (useResponses) {
            JSONObject()
                .put("model", model)
                
                .put("stream", true).put("instructions", systemPrompt)
                .put("input", userPrompt)
        } else {
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPrompt))
                .put(JSONObject().put("role", "user").put("content", userPrompt))
            JSONObject()
                .put("model", model)
                
                .put("stream", true).put("messages", messages)
                .put("temperature", 0.2)
        }

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("LLM вернул HTTP ${response.code}: ${rawBody.take(600)}")
            }
            if (rawBody.isBlank()) {
                throw IllegalStateException("LLM вернул пустой ответ")
            }
            val isSse = rawBody.lineSequence().any { line ->
                val t = line.trim()
                t.startsWith("data:") || t == "data:[DONE]" || t == "[DONE]"
            }
            if (isSse) {
                val streamedText = extractTextFromLlmStreamOrJson(rawBody)
                if (streamedText.isBlank()) {
                    throw IllegalStateException("Потоковый ответ LLM не содержит текста: ${rawBody.take(500)}")
                }
                return parseDecision(streamedText)
            }
            val root = JSONObject(rawBody)
            val content = if (useResponses) {
                extractResponsesText(root).ifBlank { rawBody }
            } else {
                val choice0 = root.optJSONArray("choices")?.optJSONObject(0)
                val msg = choice0?.optJSONObject("message")
                val cVal = msg?.opt("content")
                when {
                    cVal is String && cVal.isNotBlank() -> cVal
                    cVal != null && cVal.toString().isNotBlank() && cVal.toString() != "null" -> cVal.toString()
                    else -> choice0?.optJSONObject("delta")?.optString("content", "").orEmpty()
                }
            }
            return parseDecision(content)
        }
    }

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Скопировано: $label", Toast.LENGTH_SHORT).show()
}

private fun parseDecision(content: String): AgentDecision {
        val cleaned = content.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) throw JSONException("Ответ модели не содержит JSON-объект")
        val json = JSONObject(cleaned.substring(start, end + 1))
        val action = json.optJSONObject("action") ?: throw JSONException("В ответе отсутствует action")
        val done = json.optBoolean("done", false)
        if (!done) validateAction(action)
        return AgentDecision(json.optString("reasoning", ""), action, done)
    }

    private fun validateAction(action: JSONObject) {
        when (action.optString("type")) {
            "tap", "double_tap", "long_press" -> {
                require(action.has("x") && action.has("y")) { "Для касания нужны координаты x и y" }
            }
            "type" -> require(action.has("text")) { "Для type нужно поле text" }
            "swipe" -> require(listOf("x1", "y1", "x2", "y2").all(action::has)) {
                "Для swipe нужны x1, y1, x2 и y2"
            }
            "scroll" -> {
                val dir = action.optString("direction").lowercase()
                require(dir in listOf("up", "down", "left", "right")) {
                    "Для scroll нужен direction: up, down, left или right"
                }
            }
            "press_key" -> require(action.has("key") && action.optString("key").isNotBlank()) {
                "Для press_key нужно поле key"
            }
            "wait", "back", "home", "recents", "notifications", "quick_settings", "enter" -> Unit
            "open_app" -> require(action.has("package_name")) { "Для open_app нужно поле package_name" }
            else -> throw JSONException("Неизвестный тип действия: ${action.optString("type")}")
        }
    }

private fun extractTextFromLlmStreamOrJson(rawBody: String): String {
    val sb = StringBuilder()
    var sawStreamEvents = false

    fun appendVal(v: Any?) {
        if (v == null) return
        val s = v.toString()
        if (s.isNotEmpty() && s != "null") sb.append(s)
    }

    fun collectFromJson(node: Any?) {
        when (node) {
            is org.json.JSONObject -> {
                val nType = node.optString("type", "")
                if (nType == "reasoning" || nType.startsWith("response.reasoning")) return
                if (node.has("delta") && node.opt("delta") is String) {
                    appendVal(node.optString("delta", ""))
                }
                if (node.has("text") && node.opt("text") is String && nType != "keepalive") {
                    appendVal(node.optString("text", ""))
                }
                if (node.has("output_text") && node.opt("output_text") is String) {
                    appendVal(node.optString("output_text", ""))
                }
                if (node.has("content") && node.opt("content") is String) {
                    appendVal(node.optString("content", ""))
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k in setOf("delta", "text", "output_text", "content", "reasoning_content")) continue
                    val child = node.opt(k)
                    if (child is org.json.JSONObject || child is org.json.JSONArray) {
                        collectFromJson(child)
                    }
                }
            }
            is org.json.JSONArray -> {
                for (i in 0 until node.length()) {
                    collectFromJson(node.opt(i))
                }
            }
        }
    }

    for (line in rawBody.lines()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) continue
        if (!trimmed.startsWith("data:")) continue
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isEmpty() || payload == "[DONE]") continue
        sawStreamEvents = true
        try {
            val obj = org.json.JSONObject(payload)
            val evType = obj.optString("type", "")
            if (evType == "keepalive" || evType == "ping" || evType == "response.created" || evType == "response.in_progress") {
                continue
            }
            val choices = obj.optJSONArray("choices")
            if (choices != null && choices.length() > 0) {
                val c0 = choices.optJSONObject(0)
                val deltaContent = c0?.optJSONObject("delta")?.optString("content", "") ?: ""
                val msgContent = c0?.optJSONObject("message")?.optString("content", "") ?: ""
                when {
                    deltaContent.isNotEmpty() && deltaContent != "null" -> sb.append(deltaContent)
                    msgContent.isNotEmpty() && msgContent != "null" -> sb.append(msgContent)
                }
            } else {
                collectFromJson(obj)
            }
        } catch (_: Exception) {
        }
    }

    if (sawStreamEvents) return sb.toString()

    return try {
        val obj = org.json.JSONObject(rawBody)
        val outText = obj.optString("output_text", "")
        if (outText.isNotEmpty() && outText != "null") return outText
        val choices = obj.optJSONArray("choices")
        if (choices != null && choices.length() > 0) {
            choices.optJSONObject(0)?.optJSONObject("message")?.optString("content", rawBody) ?: rawBody
        } else {
            rawBody
        }
    } catch (_: Exception) {
        rawBody
    }
}

}
