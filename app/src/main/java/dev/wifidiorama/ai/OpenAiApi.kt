package dev.wifidiorama.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

const val ASTRA_MODEL = "gpt-6.3-astra"
internal const val OPENAI_RESPONSES_URL = "https://api.openai.com/v1/responses"
internal const val MAX_RESPONSE_BYTES = 1_048_577L
internal const val MAX_TURNS = 8

enum class AiEffort(val wire: String, val label: String) {
    LOW("low", "Low"),
    MEDIUM("medium", "Medium"),
    HIGH("high", "High"),
    MAX("max", "Max")
}

data class AiJsonSchema(
    val name: String,
    val schema: JSONObject,
    val strict: Boolean = true
)

data class AiTurn(
    val role: String,
    val text: String,
    val photos: List<ByteArray> = emptyList()
)

interface OpenAiApi {
    suspend fun respond(
        key: String,
        model: String = ASTRA_MODEL,
        instructions: String,
        turns: List<AiTurn>,
        effort: AiEffort = AiEffort.MEDIUM,
        jsonSchema: AiJsonSchema? = null,
        maxOutputTokens: Int = 16_384
    ): String

    suspend fun respond(
        key: String,
        model: String = ASTRA_MODEL,
        instructions: String,
        prompt: String,
        photos: List<ByteArray> = emptyList(),
        effort: AiEffort = AiEffort.MEDIUM,
        jsonSchema: AiJsonSchema? = null,
        maxOutputTokens: Int = 16_384
    ): String = respond(
        key = key,
        model = model,
        instructions = instructions,
        turns = listOf(AiTurn("user", prompt, photos)),
        effort = effort,
        jsonSchema = jsonSchema,
        maxOutputTokens = maxOutputTokens
    )
}

/** Only fixed, local messages may reach the UI. Never attach a provider error or request. */
class OpenAiException(message: String) : IllegalStateException(message, null)

private val API_KEY_PATTERN = Regex("sk-[A-Za-z0-9_-]{20,}")

fun keyLooksValid(text: String): Boolean =
    text.startsWith("sk-") && text.length in 16..512 && text.all { it.code in 33..126 }

fun containsApiKey(text: String, activeKey: String? = null): Boolean {
    if (text.isEmpty()) return false
    val trimmed = activeKey?.trim()
    if (!trimmed.isNullOrEmpty() && text.contains(trimmed)) return true
    return API_KEY_PATTERN.containsMatchIn(text)
}

class OpenAiHttp(testInterceptor: Interceptor? = null) : OpenAiApi {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .callTimeout(300, TimeUnit.SECONDS)
        .apply { if (testInterceptor != null) addInterceptor(testInterceptor) }
        .build()

    private fun fields(vararg values: Pair<String, Any>) = JSONObject().apply {
        for ((name, value) in values) put(name, value)
    }

    private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    override suspend fun respond(
        key: String,
        model: String,
        instructions: String,
        turns: List<AiTurn>,
        effort: AiEffort,
        jsonSchema: AiJsonSchema?,
        maxOutputTokens: Int
    ): String = withContext(Dispatchers.IO) {
        if (model != ASTRA_MODEL) throw OpenAiException("仅支持 GPT-6.3 Astra。")
        if (turns.isEmpty()) throw OpenAiException("发送内容为空，请补充后重试。")

        val token = key.trim()
        if (token.isEmpty() || token.any { it.code !in 33..126 }) {
            throw OpenAiException("请检查 OpenAI API Key，避免空格或换行。")
        }

        val input = JSONArray()
        for (turn in turns.takeLast(MAX_TURNS)) {
            val role = if (turn.role == "assistant") "assistant" else "user"
            val content = JSONArray()
            if (turn.text.isNotEmpty() || turn.photos.isEmpty()) {
                val partType = if (role == "assistant") "output_text" else "input_text"
                content.put(fields("type" to partType, "text" to turn.text))
            }
            if (role == "user") {
                for (photo in turn.photos) {
                    ensureActive()
                    content.put(
                        fields(
                            "type" to "input_image",
                            "image_url" to "data:image/jpeg;base64," + encode(photo)
                        )
                    )
                }
            }
            input.put(fields("role" to role, "content" to content))
        }

        val data = fields(
            "model" to model,
            "store" to false,
            "instructions" to instructions,
            "input" to input,
            "reasoning" to fields("effort" to effort.wire),
            "max_output_tokens" to maxOutputTokens
        )
        if (jsonSchema != null) {
            data.put(
                "text",
                fields(
                    "format" to fields(
                        "type" to "json_schema",
                        "name" to jsonSchema.name,
                        "strict" to jsonSchema.strict,
                        "schema" to jsonSchema.schema
                    )
                )
            )
        }
        val serialized = data.toString()
        if (containsApiKey(serialized, token)) {
            throw OpenAiException("待发送内容疑似包含 API Key，已阻止发送。")
        }
        ensureActive()
        send(token, serialized)
    }

    private suspend fun send(token: String, serializedJson: String): String {
        val bytes = serializedJson.toByteArray(Charsets.UTF_8)
        val request = Request.Builder()
            .url(OPENAI_RESPONSES_URL)
            .header("Authorization", "Bearer $token")
            .post(object : RequestBody() {
                override fun contentType() = "application/json; charset=utf-8".toMediaType()
                override fun contentLength() = bytes.size.toLong()
                // Prevent follow-up requests for a potentially billable operation.
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) {
                    sink.write(bytes)
                }
            })
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            if (!continuation.isActive) return@suspendCancellableCoroutine
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(safeError(e)))
                }

                override fun onResponse(call: Call, response: Response) {
                    // Keep cancellation attached until the entire body has been read.
                    val result: Result<String> = try {
                        val text = response.use { read(it) }
                        if (containsApiKey(text, token)) {
                            throw OpenAiException("响应包含敏感内容，已隐藏。")
                        }
                        Result.success(text)
                    } catch (e: Exception) {
                        Result.failure(safeError(e))
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    private fun read(response: Response): String {
        val source = response.body?.source()
        val data = if (source == null || source.request(MAX_RESPONSE_BYTES)) null else try {
            JSONObject(source.readUtf8())
        } catch (_: JSONException) {
            null
        }
        val error = data?.optJSONObject("error")
        if (!response.isSuccessful || error != null) {
            throw providerError(response.code, error?.optString("code"), error?.optString("type"))
        }
        if (data == null) throw OpenAiException("无法读取 OpenAI 响应，请检查网络或稍后重试。")
        return responseText(data).trim()
            .ifEmpty { throw OpenAiException("模型未返回文字，请补充信息后重试。") }
    }

    private fun responseText(data: JSONObject): String {
        when (data.optString("status")) {
            "completed" -> Unit
            "incomplete" -> throw incomplete()
            else -> throw OpenAiException("模型未完成分析，请稍后重试。")
        }
        val output = data.optJSONArray("output") ?: throw OpenAiException("无法读取 OpenAI 响应，请稍后重试。")
        val fragments = mutableListOf<String>()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            if (item.optString("type") != "message") continue
            if (item.optString("status") == "incomplete") throw incomplete()
            val content = item.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                when (part.optString("type")) {
                    "refusal" -> throw refusal()
                    "output_text" -> (part.opt("text") as? String)?.let(fragments::add)
                }
            }
        }
        return fragments.joinToString("\n")
    }

    private fun incomplete() = OpenAiException("模型输出不完整，请缩短描述或减少附件后重试。")
    private fun refusal() = OpenAiException("模型无法回答这次请求，请调整描述或更换素材。")

    private fun safeError(e: Exception): Exception = when (e) {
        is OpenAiException, is CancellationException -> e
        is SSLException -> OpenAiException("无法建立安全连接，请检查网络和手机时间。")
        is InterruptedIOException -> OpenAiException("请求超时，请检查网络。已发送的请求仍可能计费。")
        is IOException -> OpenAiException("无法连接 OpenAI 或连接中断，请检查网络。")
        else -> OpenAiException("未能读取分析结果，请稍后重试。")
    }

    private fun providerError(status: Int, code: String?, type: String?) = OpenAiException(
        when {
            status == 401 -> "OpenAI 未接受 API Key，请检查或更换密钥。"
            status == 403 -> "当前项目、地区或密钥没有调用权限，请检查 OpenAI 访问权限。"
            code == "insufficient_quota" ||
                type == "insufficient_quota" ||
                code == "billing_hard_limit_reached" ->
                "OpenAI API 额度不足，请检查项目余额与费用上限。"
            status == 429 -> "请求达到速率上限，请稍后重试。"
            status == 404 || code == "model_not_found" ->
                "GPT-6.3 Astra 不可用，请检查项目的模型访问权限。"
            status == 413 || code == "context_length_exceeded" ->
                "内容过大，请减少图片或缩短描述。"
            status in 500..599 -> "OpenAI 服务暂时不可用，请稍后重试。"
            status in 300..399 -> "连接发生重定向，已停止发送，请检查网络。"
            else -> "OpenAI 未接受请求，请检查输入内容与附件格式。"
        }
    )
}
