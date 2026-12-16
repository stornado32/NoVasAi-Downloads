package com.novas.openphoneuse

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface { AgentScreen() } } }
    }
}

@Composable
private fun AgentScreen() {
    val scope = rememberCoroutineScope()
    var bridgeUrl by remember { mutableStateOf("http://127.0.0.1:8765") }
    var task by remember { mutableStateOf("") }
    var endpoint by remember { mutableStateOf("https://api.openai.com/v1") }
    var model by remember { mutableStateOf("gpt-4o-mini") }
    var apiKey by remember { mutableStateOf("") }
    var bridgeStatus by remember { mutableStateOf("Проверка не выполнялась") }
    var providerStatus by remember { mutableStateOf("OpenAI-совместимый · $model") }
    var currentStep by remember { mutableStateOf("Ожидание запуска") }
    var reasoning by remember { mutableStateOf("—") }
    var selectedAction by remember { mutableStateOf("—") }
    var log by remember { mutableStateOf("Готово к работе.") }
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun appendLog(line: String) {
        val lines = (log + "\n" + line).lines().takeLast(150)
        log = lines.joinToString("\n")
    }

    fun startAgent() {
        if (running || task.isBlank()) return
        running = true
        log = "Цикл агента запущен."
        job = scope.launch {
            val bridge = BridgeClient8765(bridgeUrl)
            val llm = OpenAiCompatibleClient(endpoint, apiKey)
            var step = 0
            try {
                while (isActive && running && step < 50) {
                    step++
                    currentStep = "$step из 50"
                    try {
                        val health = withContext(Dispatchers.IO) { bridge.health() }
                        bridgeStatus = "Подключён · :8765"
                        val screen = withContext(Dispatchers.IO) { bridge.screen() }
                        val result = withContext(Dispatchers.IO) {
                            llm.nextAction(model, task, screen, step)
                        }
                        reasoning = result.reasoning.ifBlank { "Агент не предоставил объяснение." }
                        selectedAction = if (result.done) "Завершить задачу" else result.action.toString()
                        providerStatus = "Доступен · OpenAI-совместимый · $model"
                        appendLog("Шаг $step: получено решение агента.")
                        if (result.done) {
                            appendLog("Агент сообщил о завершении задачи.")
                            break
                        }
                        val response = withContext(Dispatchers.IO) {
                            bridge.action(result.action.getString("type"), result.action)
                        }
                        appendLog("Мост: ${response.take(400)}")
                        delay(700)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        bridgeStatus = "Ошибка подключения/запроса"
                        providerStatus = "Ошибка · OpenAI-совместимый · $model"
                        appendLog("Ошибка на шаге $step: ${e.message ?: e.javaClass.simpleName}")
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

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("ОткрытыйПульт", style = MaterialTheme.typography.headlineMedium)
        Text("Локальный мост: $bridgeStatus")
        Text("LLM-провайдер: $providerStatus")

        OutlinedTextField(
            value = bridgeUrl,
            onValueChange = { bridgeUrl = it },
            label = { Text("Адрес моста") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        OutlinedTextField(
            value = endpoint,
            onValueChange = { endpoint = it },
            label = { Text("URL OpenAI-совместимого API") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("Модель") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text("API-ключ") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation()
        )
        OutlinedTextField(
            value = task,
            onValueChange = { task = it },
            label = { Text("Задача для агента") },
            placeholder = { Text("Например: открой настройки и найди раздел Wi-Fi") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { startAgent() }, enabled = !running && task.isNotBlank()) {
                Text("Запустить")
            }
            Button(onClick = {
                running = false
                job?.cancel()
                appendLog("Запрошена остановка цикла.")
            }, enabled = running) {
                Text("Остановить")
            }
            Button(onClick = {
                scope.launch {
                    bridgeStatus = try {
                        withContext(Dispatchers.IO) { BridgeClient8765(bridgeUrl).health() }
                        "Подключён · :8765"
                    } catch (e: Exception) {
                        "Не подключён: ${e.message ?: "ошибка запроса"}"
                    }
                }
            }) { Text("Проверить мост") }
        }

        InfoCard("Текущий шаг", currentStep)
        InfoCard("Рассуждение агента", reasoning)
        InfoCard("Выбранное действие", selectedAction)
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
private class OpenAiCompatibleClient(endpoint: String, private val apiKey: String) {
    private val baseUrl = endpoint.trim().trimEnd('/')
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun nextAction(model: String, task: String, screen: String, step: Int): AgentDecision {
        require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://")) {
            "Укажите корректный URL API, начинающийся с http:// или https://"
        }
        require(model.isNotBlank()) { "Укажите имя модели" }
        require(apiKey.isNotBlank()) { "Укажите API-ключ LLM-провайдера" }

        val systemPrompt = """
            Ты — агент управления Android-устройством. Отвечай только одним JSON-объектом без Markdown.
            Формат: {"reasoning":"краткое объяснение на русском","done":false,"action":{"type":"tap","x":10,"y":20}}
            Разрешённые type: tap (x,y), type (text), swipe (x1,y1,x2,y2), back, home, open_app (package_name).
            Если задача завершена, верни {"reasoning":"...","done":true,"action":{"type":"back"}}.
            Не утверждай, что действие выполнено, пока не увидел результат на экране. Используй только сведения из описания экрана.
        """.trimIndent()
        val userPrompt = "Задача пользователя: $task\nНомер шага: $step\nОписание/данные текущего экрана:\n${screen.take(14000)}"
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userPrompt))
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.2)
        val request = Request.Builder()
            .url(if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("LLM вернул HTTP ${response.code}: ${body.take(600)}")
            }
            val content = JSONObject(body)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .get("content")
                .let { if (it is String) it else it.toString() }
            return parseDecision(content)
        }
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
            "tap" -> require(action.has("x") && action.has("y")) { "Для tap нужны координаты x и y" }
            "type" -> require(action.has("text")) { "Для type нужно поле text" }
            "swipe" -> require(listOf("x1", "y1", "x2", "y2").all(action::has)) {
                "Для swipe нужны x1, y1, x2 и y2"
            }
            "back", "home" -> Unit
            "open_app" -> require(action.has("package_name")) { "Для open_app нужно поле package_name" }
            else -> throw JSONException("Неизвестный тип действия: ${action.optString("type")}")
        }
    }
}
