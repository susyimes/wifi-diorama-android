package dev.wifidiorama.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class OpenAiApiTest {
    private val token = "sk-test-" + UUID.randomUUID().toString().replace("-", "")
    private val calls = mutableListOf<Request>()
    private val rawBodies = mutableListOf<String>()
    private var status = 200
    private var body = ""

    private val api = OpenAiHttp(Interceptor { chain ->
        val req = chain.request()
        calls.add(req)
        val payload = checkNotNull(req.body)
        assertTrue("RequestBody must be one-shot", payload.isOneShot())
        val raw = Buffer().also { payload.writeTo(it) }.readUtf8()
        rawBodies.add(raw)
        reply(req, status, body.toResponseBody())
    })

    private fun reply(request: Request, code: Int, content: ResponseBody) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("fixture")
        .body(content)
        .build()

    private fun lastJson(expectedEffort: String = "medium"): JSONObject {
        val request = calls.last()
        assertEquals("https://api.openai.com/v1/responses", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals("Bearer $token", request.header("Authorization"))
        val raw = rawBodies.last()
        assertFalse(raw.contains(token))
        return JSONObject(raw).also {
            assertFalse(it.getBoolean("store"))
            assertEquals(ASTRA_MODEL, it.getString("model"))
            assertEquals(expectedEffort, it.getJSONObject("reasoning").getString("effort"))
            assertEquals(16_384, it.getInt("max_output_tokens"))
        }
    }

    @Test
    fun sendsMultimodalPhotoWithTieredEffortAndStrictJsonSchema() = runBlocking {
        body = """{"status":"completed","output":[{"type":"reasoning"},
            {"type":"message","content":[{"type":"output_text","text":"{\"ok\":true}"}]}]}"""
        val schema = WifiAiSchemas.FLOOR_PLAN_SCHEMA
        val ans = api.respond(
            key = token,
            model = ASTRA_MODEL,
            instructions = "系统指令",
            prompt = "分析这张户型图",
            photos = listOf(byteArrayOf(1, 2, 3)),
            effort = AiEffort.MAX,
            jsonSchema = schema
        )
        assertEquals("""{"ok":true}""", ans)
        val data = lastJson("max")
        assertEquals("系统指令", data.getString("instructions"))
        val content = data.getJSONArray("input").getJSONObject(0).getJSONArray("content")
        assertEquals(2, content.length())
        assertEquals("input_text", content.getJSONObject(0).getString("type"))
        assertEquals("input_image", content.getJSONObject(1).getString("type"))
        assertEquals("data:image/jpeg;base64,AQID", content.getJSONObject(1).getString("image_url"))
        val fmt = data.getJSONObject("text").getJSONObject("format")
        assertEquals("json_schema", fmt.getString("type"))
        assertEquals(schema.name, fmt.getString("name"))
        assertTrue(fmt.getBoolean("strict"))
    }

    @Test
    fun supportsMultiTurnConversationWithoutServerStore() = runBlocking {
        body = """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"第二轮答复"}]}]}"""
        val turns = listOf(
            AiTurn("user", "卧室信号弱怎么办？"),
            AiTurn("assistant", "可考虑将主路由移到客厅中心。"),
            AiTurn("user", "那书房会变弱吗？")
        )
        val ans = api.respond(
            key = token,
            model = ASTRA_MODEL,
            instructions = "管家指令",
            turns = turns,
            effort = AiEffort.LOW
        )
        assertEquals("第二轮答复", ans)
        val data = lastJson("low")
        val input = data.getJSONArray("input")
        assertEquals(3, input.length())
        assertEquals("user", input.getJSONObject(0).getString("role"))
        assertEquals("input_text", input.getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("type"))
        assertEquals("assistant", input.getJSONObject(1).getString("role"))
        assertEquals("output_text", input.getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("type"))
        assertEquals("user", input.getJSONObject(2).getString("role"))
    }

    @Test
    fun rejectsNonAstraModelsAndApiKeyLeaksBeforeSending() = runBlocking {
        val badModel = runCatching {
            api.respond(token, "gpt-4o", "规则", "测试")
        }.exceptionOrNull()
        assertTrue(badModel is OpenAiException)
        assertEquals(0, calls.size)

        val leakedActiveKey = runCatching {
            api.respond(token, ASTRA_MODEL, "规则", "请帮我看下 $token")
        }.exceptionOrNull()
        assertTrue(leakedActiveKey is OpenAiException)
        assertEquals(0, calls.size)

        val leakedOtherKey = runCatching {
            api.respond(token, ASTRA_MODEL, "规则", "sk-proj-abcdefghijklmnopqrstuvwxyz123456")
        }.exceptionOrNull()
        assertTrue(leakedOtherKey is OpenAiException)
        assertEquals(0, calls.size)
    }

    @Test
    fun hidesKeyIfReturnedInResponse() = runBlocking {
        body = """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"回显 $token"}]}]}"""
        val failure = runCatching { api.respond(token, ASTRA_MODEL, "规则", "测试") }.exceptionOrNull()
        assertTrue(failure is OpenAiException)
        assertFalse(failure!!.message!!.contains(token))
        assertTrue(failure.message!!.contains("敏感"))
    }

    private suspend fun expectError(): String {
        val failure = runCatching {
            api.respond(token, ASTRA_MODEL, "规则", "线索")
        }.exceptionOrNull()
        assertTrue(failure is OpenAiException)
        val message = checkNotNull(failure?.message)
        assertFalse(message.contains(token))
        assertNull(failure?.cause)
        return message
    }

    @Test
    fun providerErrorsNeverLeakBodiesOrKeys() = runBlocking {
        body = """{"error":{"message":"$token","type":"invalid_request_error"}}"""
        for ((code, hint) in mapOf(401 to "密钥", 403 to "权限", 429 to "速率", 503 to "暂时", 302 to "重定向")) {
            status = code
            assertTrue("Expected '$hint' for HTTP $code", expectError().contains(hint))
        }
        body = """{"error":{"message":"$token","code":"insufficient_quota"}}"""
        status = 429
        assertTrue(expectError().contains("额度"))
        assertEquals(6, calls.size)
    }

    @Test
    fun refusalsIncompleteAndOversizedBodiesAreRejected() = runBlocking {
        body = """{"status":"incomplete","output":[]}"""
        assertTrue(expectError().contains("不完整"))
        body = """{"status":"completed","output":[{"type":"message","content":[{"type":"refusal","refusal":"$token"}]}]}"""
        assertTrue(expectError().contains("无法回答"))
        body = "not json $token"
        assertTrue(expectError().contains("读取"))
        // Oversized > 1 MiB response
        body = "{" + "a".repeat(1_050_000) + "}"
        assertTrue(expectError().contains("读取"))
    }

    @Test
    fun cancellationInterruptsOngoingBodyRead() = runBlocking {
        val reading = CountDownLatch(1)
        val done = CountDownLatch(1)
        val cancelled = AtomicBoolean()
        val delayed = OpenAiHttp(Interceptor { chain ->
            val source = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    reading.countDown()
                    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (!chain.call().isCanceled() && System.nanoTime() < end) Thread.sleep(5)
                    cancelled.set(chain.call().isCanceled())
                    done.countDown()
                    throw IOException()
                }
                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }
            reply(chain.request(), 200, source.buffer().asResponseBody())
        })
        val job = launch(Dispatchers.IO) {
            delayed.respond(token, ASTRA_MODEL, "规则", "线索")
        }
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(done.await(2, TimeUnit.SECONDS))
            assertTrue(cancelled.get())
        } finally {
            job.cancel()
        }
    }

    @Test
    fun keyFormatValidationMatchesBoxToneRules() {
        assertTrue(keyLooksValid("sk-proj-1234567890abcdef"))
        assertFalse(keyLooksValid("pk-1234567890abcdef"))
        assertFalse(keyLooksValid("sk-short"))
        assertFalse(keyLooksValid("sk-proj-with space 12345678"))
        assertFalse(keyLooksValid("sk-proj-with\nnewline123456"))
    }
}
