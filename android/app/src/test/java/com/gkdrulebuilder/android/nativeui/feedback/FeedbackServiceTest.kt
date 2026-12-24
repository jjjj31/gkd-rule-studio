package com.gkdrulebuilder.android.nativeui.feedback

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class FeedbackServiceTest {
    @Test
    fun validateFeedbackPayloadReportsDescriptionAndAttachmentLimits() {
        val emptyDescription = validateFeedbackPayload(samplePayload(description = "   "))
        assertFalse(emptyDescription.isValid)
        assertEquals(FeedbackField.DESCRIPTION, emptyDescription.firstError()?.field)
        assertEquals(FEEDBACK_DESCRIPTION_REQUIRED_MESSAGE, emptyDescription.descriptionError)
        assertEquals(FEEDBACK_MAX_ATTACHMENTS, 5)
        assertEquals(8L * 1024L * 1024L, FEEDBACK_MAX_ATTACHMENT_BYTES)

        val tooMany = (0..FEEDBACK_MAX_ATTACHMENTS).map { index ->
            FeedbackAttachment("file-$index.txt", "text/plain", base64("ok"))
        }
        val tooManyResult = validateFeedbackPayload(samplePayload(attachments = tooMany))
        assertFalse(tooManyResult.isValid)
        assertEquals(FeedbackField.ATTACHMENTS, tooManyResult.firstError()?.field)
        assertTrue(tooManyResult.attachmentsError!!.contains("不能超过 5 个"))

        val oversized = listOf(
            FeedbackAttachment("big.txt", "text/plain", base64(ByteArray(11) { 1 })),
        )
        val oversizedResult = validateFeedbackPayload(
            payload = samplePayload(attachments = oversized),
            maxAttachmentBytes = 10L,
        )
        assertFalse(oversizedResult.isValid)
        assertTrue(oversizedResult.attachmentsError!!.contains("过大"))
        assertTrue(oversizedResult.attachmentsError!!.contains("10 字节"))

        val invalidBase64 = listOf(
            FeedbackAttachment("bad.txt", "text/plain", "not base64!"),
        )
        val invalidBase64Result = validateFeedbackPayload(samplePayload(attachments = invalidBase64))
        assertFalse(invalidBase64Result.isValid)
        assertTrue(invalidBase64Result.attachmentsError!!.contains("base64"))

        val valid = samplePayload(
            attachments = listOf(
                FeedbackAttachment("rules.txt", "text/plain", base64("hello")),
            ),
        )
        val validResult = validateFeedbackPayload(valid)
        assertTrue(validResult.isValid)
        assertNull(validResult.firstError())
    }

    @Test
    fun sanitizeFeedbackTextRedactsApiKeysAndSensitiveWords() {
        val apiKey = "sk-" + "demo1234567890"
        val customSecret = "custom-" + "secret-value-42"
        val raw = "Key=$apiKey, auth=Bearer $customSecret, 姓名张三，手机 13800138000"

        val sanitized = sanitizeFeedbackText(
            text = raw,
            sensitiveWords = "张三\n13800138000,张三",
            secrets = listOf(customSecret),
        )

        assertFalse(sanitized.contains(apiKey))
        assertFalse(sanitized.contains(customSecret))
        assertFalse(sanitized.contains("张三"))
        assertFalse(sanitized.contains("13800138000"))
        assertTrue(sanitized.contains("[REDACTED]"))
        assertEquals("[REDACTED]", sanitizeFeedbackText("张三", "张三,未知", emptyList()))
        assertEquals(emptyList<String>(), parseSensitiveWords(" , \n[REDACTED], "))
    }

    @Test
    fun redactFeedbackNodesHidesSelectedIdsAndRedactsText() {
        val apiKey = "sk-" + "nodesdemo123456"
        val nodesJson = """
            [
              {
                "id": 1,
                "pid": 0,
                "attr": {
                  "id": "btn_ok",
                  "vid": "v1",
                  "name": "android.widget.TextView",
                  "text": "张三 $apiKey",
                  "desc": "基础",
                  "clickable": true,
                  "left": 1,
                  "top": 2
                }
              },
              {
                "id": 2,
                "pid": 0,
                "attr": {
                  "id": "secret_id",
                  "vid": "secret_vid",
                  "name": "android.widget.TextView",
                  "text": "13800138000",
                  "desc": "私密",
                  "clickable": false,
                  "left": 3,
                  "top": 4
                }
              }
            ]
        """.trimIndent()

        val result = redactFeedbackNodes(
            nodesJson = nodesJson,
            hiddenIds = listOf(2),
            sensitiveWords = "张三,13800138000",
            secrets = emptyList(),
        )
        assertFalse(result.contains(apiKey))
        assertFalse(result.contains("张三"))
        assertFalse(result.contains("13800138000"))
        assertFalse(result.contains("secret_id"))
        assertFalse(result.contains("secret_vid"))

        val array = FeedbackJson.parseToJsonElement(result) as JsonArray
        val firstAttr = (array[0] as JsonObject)["attr"] as JsonObject
        assertEquals("btn_ok", firstAttr.getValue("id").primitiveContent())
        assertEquals("[REDACTED] [REDACTED]", firstAttr.getValue("text").primitiveContent())
        assertEquals(JsonPrimitive(true), firstAttr["clickable"])

        val hidden = array[1] as JsonObject
        val hiddenAttr = hidden["attr"] as JsonObject
        assertEquals(JsonNull, hiddenAttr["id"])
        assertEquals(JsonNull, hiddenAttr["vid"])
        assertEquals(JsonNull, hiddenAttr["text"])
        assertEquals(JsonNull, hiddenAttr["desc"])
        assertEquals(JsonPrimitive(2), hidden["id"])

        val wrapped = """
            {"appId":"com.张三.test","nodes":[{"id":7,"attr":{"id":"x","text":"hello $apiKey"}}]}
        """.trimIndent()
        val wrappedResult = redactFeedbackNodes(
            nodesJson = wrapped,
            hiddenIds = emptyList(),
            sensitiveWords = "张三",
        )
        assertFalse(wrappedResult.contains("张三"))
        assertFalse(wrappedResult.contains(apiKey))
        assertTrue(wrappedResult.contains("\"appId\""))
    }

    @Test
    fun feedbackDraftStoreRoundTripsAndClears() {
        val storage = InMemoryFeedbackKeyValueStore()
        val store = FeedbackDraftStore(storage)
        val payload = samplePayload(
            description = "规则未生效",
            attachments = listOf(
                FeedbackAttachment("rules.txt", "text/plain", base64("rule")),
            ),
        )
        val draft = FeedbackDraft(payload = payload, savedAt = 1_700_000_000_000L)

        assertNull(store.load())
        store.save(draft)
        assertTrue(storage.values.containsKey(FEEDBACK_DRAFT_PREFS_KEY))

        val restored = FeedbackDraftStore(storage).load()
        assertEquals(draft, restored)
        assertEquals(FeedbackCategory.TOOL, restored?.payload?.category)

        store.clear()
        assertNull(store.load())
        assertFalse(storage.values.containsKey(FEEDBACK_DRAFT_PREFS_KEY))

        storage.values[FEEDBACK_DRAFT_PREFS_KEY] = "{not valid json"
        assertNull(store.load())
    }

    @Test
    fun submitFeedbackPostsJsonWithIdempotencyKeyAndParsesReceipt() {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, _ ->
            requests += exchange.record()
            exchange.respond(200, """{"id":" fb-9001 "}""")
        }.use { server ->
            val payload = samplePayload(
                clientId = "client-abc-123",
                description = "点击按钮无反应",
                context = FeedbackContext(
                    appVersion = "1.2.3 (10203)",
                    systemVersion = "Android 15",
                    gkdVersion = "1.13.0",
                    gkdChannel = "测试版",
                    page = "原生意见反馈",
                    error = "stack trace",
                ),
                attachments = listOf(
                    FeedbackAttachment("rules.txt", "text/plain", base64("rule text")),
                ),
            )
            val service = FeedbackHttpService(
                endpoint = "http://127.0.0.1:${server.port}/gkd-feedback/api/feedback",
                timeoutMs = 5000,
            )

            val receipt = service.submitFeedback(payload)
            assertEquals("fb-9001", receipt)
            assertEquals(1, requests.size)
            val request = requests.single()
            assertEquals("POST", request.method)
            assertEquals("/gkd-feedback/api/feedback", request.path)
            assertEquals("client-abc-123", request.headers["idempotency-key"])
            assertTrue(request.headers["content-type"]?.startsWith("application/json") == true)

            val body = FeedbackJson.parseToJsonElement(
                String(request.body, Charsets.UTF_8),
            ) as JsonObject
            assertEquals(JsonPrimitive(1), body["version"])
            assertEquals(JsonPrimitive("client-abc-123"), body["clientId"])
            assertEquals(JsonPrimitive("tool"), body["category"])
            assertEquals(JsonPrimitive("点击按钮无反应"), body["description"])
            val context = body["context"] as JsonObject
            assertEquals(JsonPrimitive("Android 15"), context["systemVersion"])
            assertEquals(JsonPrimitive("测试版"), context["gkdChannel"])
            assertFalse(context.containsKey("env"))
            val attachments = body["attachments"] as JsonArray
            assertEquals(1, attachments.size)
            assertEquals(
                JsonPrimitive("rules.txt"),
                (attachments[0] as JsonObject)["name"],
            )
        }
    }

    @Test
    fun submitFeedbackMaps409429413AndGenericHttpErrors() {
        MockHttpServer { exchange, _ ->
            val code = exchange.path.substringAfterLast('/').toIntOrNull() ?: 500
            exchange.respond(code, """{"error":"mock"}""")
        }.use { server ->
            val expected = mapOf(
                409 to "该反馈已经提交，请勿重复发送。",
                429 to "反馈提交过于频繁，请稍后再试。",
                413 to "反馈附件过大，请减小后重试。",
                500 to "反馈提交失败（HTTP 500），请稍后重试。",
            )
            for ((status, message) in expected) {
                val service = FeedbackHttpService(
                    endpoint = "http://127.0.0.1:${server.port}/api/feedback/$status",
                    timeoutMs = 5000,
                )
                try {
                    service.submitFeedback(samplePayload())
                    fail("expected HTTP $status to fail")
                } catch (error: FeedbackException) {
                    assertEquals(message, error.message)
                    assertEquals(status, error.statusCode)
                }
            }

            val validationService = FeedbackHttpService(
                endpoint = "http://127.0.0.1:${server.port}/api/feedback/200",
                timeoutMs = 5000,
            )
            try {
                validationService.submitFeedback(samplePayload(description = " "))
                fail("expected blank description to be rejected")
            } catch (error: FeedbackException) {
                assertEquals(FEEDBACK_DESCRIPTION_REQUIRED_MESSAGE, error.message)
            }

            assertEquals(
                "https://120.25.221.144/gkd-feedback/api/feedback",
                FEEDBACK_ENDPOINT,
            )
            try {
                FeedbackHttpService(endpoint = "http://example.com/api/feedback")
                    .submitFeedback(samplePayload())
                fail("expected remote plain HTTP endpoint to be rejected")
            } catch (error: FeedbackException) {
                assertTrue(error.message!!.contains("HTTPS"))
            }
        }
    }
}

private fun samplePayload(
    clientId: String = "feedback-test-client",
    category: FeedbackCategory = FeedbackCategory.TOOL,
    description: String = "默认测试反馈描述",
    contact: String = "",
    context: FeedbackContext = FeedbackContext(
        appVersion = "1.0.0 (10000)",
        systemVersion = "Android 15",
        gkdVersion = "",
        gkdChannel = "",
        page = "原生意见反馈",
        error = "",
    ),
    attachments: List<FeedbackAttachment> = emptyList(),
): FeedbackPayload = FeedbackPayload(
    version = 1,
    clientId = clientId,
    category = category,
    description = description,
    contact = contact,
    context = context,
    attachments = attachments,
)

private fun base64(value: String): String =
    Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))

private fun base64(value: ByteArray): String = Base64.getEncoder().encodeToString(value)

private fun JsonElement.primitiveContent(): String = (this as JsonPrimitive).content

private class InMemoryFeedbackKeyValueStore : FeedbackKeyValueStore {
    val values = linkedMapOf<String, String>()

    override fun getString(key: String): String? = values[key]

    override fun putString(key: String, value: String) {
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }
}

private data class RecordedRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: ByteArray,
)

private class MockHttpExchange(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    private var status = 200
    private var responseBody = ByteArray(0)
    private var contentType = "application/json"

    fun record(): RecordedRequest = RecordedRequest(method, path, headers, body)

    fun respond(code: Int, body: String, mimeType: String = "application/json") {
        respond(code, body.toByteArray(Charsets.UTF_8), mimeType)
    }

    fun respond(code: Int, body: ByteArray, mimeType: String = "application/json") {
        status = code
        responseBody = body
        contentType = mimeType
    }

    fun toHttpResponse(): ByteArray {
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reasonPhrase(status)).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(responseBody.size).append("\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }.toByteArray(Charsets.UTF_8)
        val output = ByteArray(head.size + responseBody.size)
        System.arraycopy(head, 0, output, 0, head.size)
        System.arraycopy(responseBody, 0, output, head.size, responseBody.size)
        return output
    }

    private fun reasonPhrase(code: Int): String = when (code) {
        200 -> "OK"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        else -> "Status"
    }
}

private class MockHttpServer(
    private val handler: (MockHttpExchange, Int) -> Unit,
) : Closeable {
    private val counter = java.util.concurrent.atomic.AtomicInteger(0)
    private val running = AtomicBoolean(true)
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "mock-feedback-http-server").apply { isDaemon = true }
    }
    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    init {
        executor.execute {
            while (running.get()) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                executor.execute { serve(socket) }
            }
        }
    }

    private fun serve(socket: Socket) {
        try {
            socket.use { client ->
                client.soTimeout = 5000
                val input = BufferedInputStream(client.getInputStream())
                val requestLine = readHttpLine(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val path = parts[1].substringBefore('?')
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readHttpLine(input) ?: break
                    if (line.isEmpty()) break
                    val divider = line.indexOf(':')
                    if (divider > 0) {
                        headers[line.substring(0, divider).trim().lowercase()] =
                            line.substring(divider + 1).trim()
                    }
                }
                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                val bodyBytes = readExactly(input, contentLength)
                val exchange = MockHttpExchange(method, path, headers, bodyBytes)
                val index = counter.getAndIncrement()
                try {
                    handler(exchange, index)
                } catch (_: Throwable) {
                    exchange.respond(500, "")
                }
                val output = client.getOutputStream()
                output.write(exchange.toHttpResponse())
                output.flush()
            }
        } catch (_: Exception) {
            // 客户端超时或提前断开时忽略连接级异常。
        }
    }

    private fun readHttpLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val current = input.read()
            if (current == -1) {
                if (buffer.size() == 0) return null
                return String(buffer.toByteArray(), Charsets.UTF_8)
            }
            if (current == '\n'.code) {
                val bytes = buffer.toByteArray()
                val length = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, length, Charsets.UTF_8)
            }
            buffer.write(current)
        }
    }

    private fun readExactly(input: InputStream, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val data = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(data, offset, length - offset)
            if (read < 0) break
            offset += read
        }
        return if (offset == length) data else data.copyOf(offset)
    }

    val port: Int get() = serverSocket.localPort

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }
}
