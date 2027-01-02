package com.duiye.reader.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

class AiException(message: String) : Exception(message)

class AiConfig(val base: String, val key: String, val model: String)

/** DeepSeek 接口（兼容 OpenAI 格式的服务也能用）。 */
class DeepSeek(private val config: () -> AiConfig) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    private fun url(path: String) = config().base.trim().trimEnd('/').ifEmpty { "https://api.deepseek.com" } + path

    private fun request(path: String): Request.Builder {
        val key = config().key
        if (key.isEmpty()) throw AiException("还没有填写 DeepSeek API Key")
        return try {
            Request.Builder().url(url(path)).header("Authorization", "Bearer $key")
        } catch (e: IllegalArgumentException) {
            throw AiException("接口地址或 Key 含有无效字符，请检查设置")
        }
    }

    /** 账号当前可用的模型。 */
    suspend fun models(): List<String> = withContext(Dispatchers.IO) {
        call(request("/models").get().build()).use { r ->
            val text = try { r.body!!.string() } catch (e: IOException) { throw AiException("网络中断，请重试") }
            try {
                val o = json.parseToJsonElement(text).jsonObject
                requireNotNull(o["data"]).jsonArray.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
            } catch (e: IllegalArgumentException) {
                throw AiException("这个接口地址没有返回预期的内容，请检查地址是否填对")
            }
        }
    }

    private suspend fun call(req: Request): Response {
        val r = try {
            runInterruptible(Dispatchers.IO) { http.newCall(req).execute() }
        } catch (e: IOException) {
            throw AiException("连不上 ${req.url.host}，请检查网络")
        }
        if (r.isSuccessful) return r
        val detail = r.use { runCatching { json.parseToJsonElement(it.body!!.string()).jsonObject["error"]!!.jsonObject["message"]!!.jsonPrimitive.content }.getOrNull() }
        throw AiException(
            when (r.code) {
                401 -> "API Key 无效，请在设置里检查"
                402 -> "DeepSeek 账户余额不足"
                429 -> "请求太频繁，稍等几秒再试"
                500, 502, 503 -> "DeepSeek 服务繁忙，请稍后再试"
                else -> "请求失败（${r.code}）" + (detail?.let { "：$it" } ?: "")
            }
        )
    }

    /** 默认模型下线后，从账号可用列表里重新挑出的模型名。 */
    @Volatile
    private var autoModel: String? = null

    val currentModel: String get() = config().model.trim().ifEmpty { autoModel ?: DEFAULT_MODEL }

    /** 流式返回逐步累积的全文。 */
    fun stream(system: String, user: String): Flow<String> = flow {
        val body = buildJsonObject {
            put("model", currentModel)
            put("stream", true)
            put("temperature", 0.3)
            put("max_tokens", 700)
            putJsonObject("thinking") { put("type", "disabled") }
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            })
        }
        val resp = post(body)
        resp.use { r ->
            val src = r.body!!.source()
            val sb = StringBuilder()
            try {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = src.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.substring(5).trim()
                    if (data == "[DONE]") break
                    val delta = runCatching {
                        json.parseToJsonElement(data).jsonObject["choices"]!!.jsonArray.firstOrNull()?.jsonObject?.get("delta")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    if (!delta.isNullOrEmpty()) { sb.append(delta); emit(sb.toString()) }
                }
            } catch (e: IOException) {
                if (sb.isEmpty()) throw AiException("网络中断，请重试")
            }
            if (sb.isBlank()) throw AiException("没有收到内容，请重试")
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun post(body: JsonObject): Response {
        val media = "application/json; charset=utf-8".toMediaType()
        fun req(b: JsonObject) = request("/chat/completions").post(b.toString().toRequestBody(media)).build()
        return try {
            call(req(body))
        } catch (e: AiException) {
            val m = e.message.orEmpty()
            when {
                // 其他兼容服务可能不认识 thinking 字段
                "thinking" in m -> call(req(JsonObject(body - "thinking")))
                // 默认模型名已下线：从可用列表里重新挑
                "odel" in m && config().model.isBlank() -> {
                    val next = pickModel(models())
                    if (next == currentModel) throw e
                    autoModel = next
                    call(req(JsonObject(body + ("model" to JsonPrimitive(next)))))
                }
                else -> throw e
            }
        }
    }

    companion object {
        const val DEFAULT_MODEL = "deepseek-flash"

        fun pickModel(list: List<String>): String =
            list.firstOrNull { it.contains("flash", true) && !it.contains("vision", true) }
                ?: list.firstOrNull { it.contains("chat", true) }
                ?: list.firstOrNull { !it.contains("reason", true) && !it.contains("pro", true) }
                ?: list.firstOrNull() ?: DEFAULT_MODEL
    }
}
