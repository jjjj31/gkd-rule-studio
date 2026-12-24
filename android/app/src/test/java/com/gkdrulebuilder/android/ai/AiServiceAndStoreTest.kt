package com.gkdrulebuilder.android.ai

import android.content.SharedPreferences
import com.gkdrulebuilder.android.domain.ai.AiMaxTokensField
import com.gkdrulebuilder.android.domain.ai.AiModelConfig
import com.gkdrulebuilder.android.domain.ai.AiThinkingLevel
import com.gkdrulebuilder.android.domain.ai.DEFAULT_AI_BASE_URL
import com.gkdrulebuilder.android.domain.ai.DEFAULT_AI_MAX_TOKENS
import com.gkdrulebuilder.android.domain.ai.DEFAULT_AI_MODEL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private data class RecordedRequest(
    val method: String,
    val path: String,
    val authorization: String?,
    val body: String,
)

private class MockHttpExchange(
    val method: String,
    val path: String,
    private val headers: Map<String, String>,
    private val bodyBytes: ByteArray,
) {
    private var responseStatus: Int = 200
    private var responseBody: ByteArray = ByteArray(0)
    private var responseContentType: String = "text/plain; charset=utf-8"

    val authorization: String? get() = headers["authorization"]
    val requestBodyText: String get() = bodyBytes.toString(Charsets.UTF_8)

    fun respond(status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val trimmed = body.trimStart()
        responseStatus = status
        responseBody = bytes
        responseContentType = if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            "application/json; charset=utf-8"
        } else {
            "text/plain; charset=utf-8"
        }
    }

    fun toHttpResponse(): ByteArray {
        val headerText = buildString {
            append("HTTP/1.1 ").append(responseStatus).append(' ')
            append(statusText(responseStatus)).append("\r\n")
            append("Content-Type: ").append(responseContentType).append("\r\n")
            append("Content-Length: ").append(responseBody.size).append("\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        return headerText.toByteArray(Charsets.UTF_8) + responseBody
    }

    private fun statusText(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        else -> "Status"
    }
}

private class MockHttpServer(
    private val handler: (MockHttpExchange, Int) -> Unit,
) : java.io.Closeable {
    private val counter = AtomicInteger(0)
    private val running = AtomicBoolean(true)
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "mock-ai-http-server").apply { isDaemon = true }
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
    val baseUrl: String get() = "http://127.0.0.1:$port/v1"

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }
}

private fun MockHttpExchange.record(): RecordedRequest = RecordedRequest(
    method = method,
    path = path,
    authorization = authorization,
    body = requestBodyText,
)

private fun parseObject(body: String): JsonObject =
    Json.parseToJsonElement(body).jsonObject

private fun testConfig(
    baseUrl: String,
    apiKey: String = "sk-demo-secret",
    model: String = "gpt-4.1-mini",
    temperature: Double = 0.2,
    timeoutMs: Int = 10000,
    supportsMultimodal: Boolean = false,
    thinkingLevel: AiThinkingLevel = AiThinkingLevel.NONE,
    maxTokens: Int = DEFAULT_AI_MAX_TOKENS,
    maxTokensCeiling: Int = 0,
    maxTokensField: AiMaxTokensField = AiMaxTokensField.AUTO,
    thinkingUnsupported: Boolean = false,
): AiModelConfig = AiModelConfig(
    baseURL = baseUrl,
    apiKey = apiKey,
    model = model,
    temperature = temperature,
    timeoutMs = timeoutMs,
    supportsMultimodal = supportsMultimodal,
    thinkingLevel = thinkingLevel,
    maxTokens = maxTokens,
    maxTokensCeiling = maxTokensCeiling,
    maxTokensField = maxTokensField,
    thinkingUnsupported = thinkingUnsupported,
)

private class InMemorySharedPreferences : SharedPreferences {
    private val values = linkedMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

    override fun getString(key: String, defValue: String?): String? =
        values[key] as? String ?: defValue

    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (values[key] as? Set<*>)?.filterIsInstance<String>()?.toMutableSet() ?: defValues

    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        values[key] as? Boolean ?: defValue

    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = InMemoryEditor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
    }

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
    }

    fun rawString(key: String): String? = values[key] as? String

    fun putRaw(key: String, value: String?) {
        values[key] = value
    }

    private inner class InMemoryEditor : SharedPreferences.Editor {
        private val updates = linkedMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearRequested = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putStringSet(
            key: String,
            values: MutableSet<String>?,
        ): SharedPreferences.Editor = apply {
            updates[key] = values?.toSet()
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            removals.add(key)
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearRequested = true
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearRequested) values.clear()
            removals.forEach { values.remove(it) }
            updates.forEach { (key, value) ->
                if (value == null) values.remove(key) else values[key] = value
            }
        }
    }
}

class AiServiceAndStoreTest {

    @Test
    fun normalizeAiBaseUrlAddsSchemeVersionAndCleansCharacters() {
        assertEquals(
            "https://api.openai.com/v1",
            normalizeAiBaseUrl(" https://api.openai.com/v1/ "),
        )
        assertEquals(
            "https://api.openai.com/v1",
            normalizeAiBaseUrl("api.openai.com"),
        )
        assertEquals(
            "https://api.openai.com/v1",
            normalizeAiBaseUrl("api.openai.com/v1/v1/"),
        )
        assertEquals(
            "http://localhost:8080/v1",
            normalizeAiBaseUrl("localhost:8080"),
        )
        assertEquals(
            "http://127.0.0.1:8000/v1",
            normalizeAiBaseUrl("127.0.0.1:8000"),
        )
        assertEquals(
            "https://api.openai.com/v1",
            normalizeAiBaseUrl("\uFF48\uFF54\uFF54\uFF50\uFF53\uFF1A\uFF0F\uFF0Fapi.openai.com/v1\u200B"),
        )
        assertEquals("", normalizeAiBaseUrl("   "))
    }

    @Test
    fun normalizeAiBaseUrlAppliesVendorDefaultPaths() {
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4",
            normalizeAiBaseUrl("https://open.bigmodel.cn"),
        )
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4",
            normalizeAiBaseUrl("https://open.bigmodel.cn/v1"),
        )
        assertEquals(
            "https://ark.cn-beijing.volces.com/api/v3",
            normalizeAiBaseUrl("https://ark.cn-beijing.volces.com"),
        )
        assertEquals(
            "https://dashscope.aliyuncs.com/compatible-mode/v1",
            normalizeAiBaseUrl("https://dashscope.aliyuncs.com"),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai",
            normalizeAiBaseUrl("https://generativelanguage.googleapis.com"),
        )
        assertEquals(
            "https://openrouter.ai/api/v1",
            normalizeAiBaseUrl("https://openrouter.ai"),
        )
        assertEquals(
            "https://api.groq.com/openai/v1",
            normalizeAiBaseUrl("https://api.groq.com"),
        )
        assertEquals(
            "https://api.deepseek.com/v1",
            normalizeAiBaseUrl("https://api.deepseek.com"),
        )
        assertEquals(
            "https://api.perplexity.ai",
            normalizeAiBaseUrl("https://api.perplexity.ai"),
        )
    }

    @Test
    fun buildChatAndModelsUrlsHandleExistingEndpoints() {
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            buildChatCompletionsUrl("api.example.com/v1"),
        )
        assertEquals(
            "https://api.example.com/v1/models",
            buildAiModelsUrl("api.example.com/v1"),
        )
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            buildChatCompletionsUrl("https://api.example.com/v1/chat/completions"),
        )
        assertEquals(
            "https://api.example.com/v1/models",
            buildAiModelsUrl("https://api.example.com/v1/chat/completions"),
        )
        assertEquals("", buildChatCompletionsUrl(""))
        assertEquals("", buildAiModelsUrl(""))
    }

    @Test
    fun normalizeAiBaseUrlRejectsUnsupportedProtocolsAndEndpoints() {
        val protocol = assertThrows(AiServiceException::class.java) {
            normalizeAiBaseUrl("ftp://api.example.com/v1")
        }
        assertTrue(protocol.message.orEmpty().contains("仅支持 http(s) 协议"))

        val anthropic = assertThrows(AiServiceException::class.java) {
            normalizeAiBaseUrl("https://api.anthropic.com/v1/messages")
        }
        assertTrue(anthropic.message.orEmpty().contains("Anthropic"))

        val anthropicPath = assertThrows(AiServiceException::class.java) {
            normalizeAiBaseUrl("https://api.example.com/anthropic/v1")
        }
        assertTrue(anthropicPath.message.orEmpty().contains("Anthropic"))

        val messagesPath = assertThrows(AiServiceException::class.java) {
            normalizeAiBaseUrl("https://api.example.com/v1/messages")
        }
        assertTrue(messagesPath.message.orEmpty().contains("Anthropic"))

        val responses = assertThrows(AiServiceException::class.java) {
            normalizeAiBaseUrl("https://api.example.com/v1/responses")
        }
        assertTrue(responses.message.orEmpty().contains("Responses"))

        val malformed = assertThrows(AiServiceException::class.java) {
            normalizeAiBaseUrl("http://")
        }
        assertTrue(malformed.message.orEmpty().contains("格式不正确"))
    }

    @Test
    fun legacySingleConfigMigratesIntoCompatibleProfileStore() {
        val legacy = """
            {
              "baseURL": "https://api.example.com/v1/",
              "apiKey": " sk-legacy-secret ",
              "model": " deepseek-chat ",
              "temperature": 0.7,
              "timeoutMs": 45000,
              "supportsMultimodal": true,
              "thinkingLevel": "high",
              "maxTokens": 32768,
              "maxTokensCeiling": 16384,
              "maxTokensField": "max_completion_tokens",
              "thinkingUnsupported": true
            }
        """.trimIndent()

        val store = decodeAiProfileStore(profilesRaw = null, legacyConfigRaw = legacy)
        assertEquals(1, store.profiles.size)
        val profile = store.profiles.single()
        assertEquals(profile.id, store.activeId)
        assertEquals("deepseek-chat / api.example.com", profile.name)
        assertEquals("https://api.example.com/v1", profile.config.baseURL)
        assertEquals("sk-legacy-secret", profile.config.apiKey)
        assertEquals("deepseek-chat", profile.config.model)
        assertEquals(0.7, profile.config.temperature, 0.0001)
        assertEquals(45000, profile.config.timeoutMs)
        assertTrue(profile.config.supportsMultimodal)
        assertEquals(AiThinkingLevel.HIGH, profile.config.thinkingLevel)
        assertEquals(32768, profile.config.maxTokens)
        assertEquals(16384, profile.config.maxTokensCeiling)
        assertEquals(AiMaxTokensField.MAX_COMPLETION_TOKENS, profile.config.maxTokensField)
        assertTrue(profile.config.thinkingUnsupported)

        val encoded = encodeAiProfileStore(store)
        val rawObject = parseObject(encoded)
        assertEquals(store.activeId, rawObject.getValue("activeId").jsonPrimitive.content)
        val rawProfile = rawObject.getValue("profiles").jsonArray.single().jsonObject
        assertEquals(profile.id, rawProfile.getValue("id").jsonPrimitive.content)
        val rawConfig = rawProfile.getValue("config").jsonObject
        assertEquals(
            setOf(
                "baseURL",
                "apiKey",
                "model",
                "temperature",
                "timeoutMs",
                "supportsMultimodal",
                "thinkingLevel",
                "maxTokens",
                "maxTokensCeiling",
                "maxTokensField",
                "thinkingUnsupported",
            ),
            rawConfig.keys,
        )
        assertEquals("high", rawConfig.getValue("thinkingLevel").jsonPrimitive.content)
        assertEquals(
            "max_completion_tokens",
            rawConfig.getValue("maxTokensField").jsonPrimitive.content,
        )
        assertTrue(rawConfig.getValue("supportsMultimodal").jsonPrimitive.booleanOrNull == true)

        val decoded = decodeAiProfileStore(encoded, legacy)
        assertEquals(store, decoded)

        val brokenLegacy = decodeAiProfileStore(null, "{not-json")
        assertEquals(1, brokenLegacy.profiles.size)
        assertEquals(DEFAULT_AI_BASE_URL, brokenLegacy.profiles.single().config.baseURL)
        assertEquals(DEFAULT_AI_MODEL, brokenLegacy.profiles.single().config.model)
        assertEquals(brokenLegacy.profiles.single().id, brokenLegacy.activeId)

        val empty = decodeAiProfileStore(null, null)
        assertEquals(1, empty.profiles.size)
        assertEquals(DEFAULT_AI_MODEL, empty.profiles.single().config.model)
        assertTrue(empty.profiles.single().name.contains("api.openai.com"))
    }

    @Test
    fun profilesJsonTakesPriorityAndToleratesInvalidFields() {
        val profiles = """
            {
              "activeId": "missing-id",
              "profiles": [
                {
                  "id": "p1",
                  "name": "   ",
                  "config": {
                    "baseURL": "https://api.one.example/v1",
                    "apiKey": "sk-one",
                    "model": "model-one",
                    "temperature": "0.9",
                    "timeoutMs": true,
                    "supportsMultimodal": "true",
                    "thinkingLevel": "bogus",
                    "maxTokens": "999",
                    "maxTokensCeiling": -5,
                    "maxTokensField": "bogus",
                    "thinkingUnsupported": "yes",
                    "unknownField": 123
                  }
                },
                {
                  "id": "p2",
                  "name": "备用模型",
                  "config": {
                    "baseURL": "https://api.two.example/v1",
                    "apiKey": "sk-two",
                    "model": "model-two",
                    "thinkingLevel": "medium"
                  }
                }
              ]
            }
        """.trimIndent()
        val store = decodeAiProfileStore(profiles, legacyConfigRaw = """{"model":"ignored"}""")
        assertEquals("p1", store.activeId)
        assertEquals(2, store.profiles.size)
        val first = store.profiles[0]
        assertEquals("model-one / api.one.example", first.name)
        assertEquals(0.2, first.config.temperature, 0.0001)
        assertEquals(120000, first.config.timeoutMs)
        assertFalse(first.config.supportsMultimodal)
        assertEquals(AiThinkingLevel.NONE, first.config.thinkingLevel)
        assertEquals(DEFAULT_AI_MAX_TOKENS, first.config.maxTokens)
        assertEquals(0, first.config.maxTokensCeiling)
        assertEquals(AiMaxTokensField.AUTO, first.config.maxTokensField)
        assertFalse(first.config.thinkingUnsupported)

        val second = store.profiles[1]
        assertEquals("备用模型", second.name)
        assertEquals(AiThinkingLevel.MEDIUM, second.config.thinkingLevel)

        val emptyProfiles = decodeAiProfileStore(
            profilesRaw = """{"activeId":"x","profiles":[]}""",
            legacyConfigRaw = """{"model":"legacy-model"}""",
        )
        assertEquals(1, emptyProfiles.profiles.size)
        assertEquals(DEFAULT_AI_MODEL, emptyProfiles.profiles.single().config.model)

        val corruptedProfiles = decodeAiProfileStore(
            profilesRaw = "{broken",
            legacyConfigRaw = """{"baseURL":"https://legacy.example/v1","model":"legacy-model"}""",
        )
        assertEquals("legacy-model", corruptedProfiles.profiles.single().config.model)
        assertEquals("legacy-model / legacy.example", corruptedProfiles.profiles.single().name)
    }

    @Test
    fun profileCrudSupportsCreateSwitchDeleteAndClear() {
        var store = AiModelProfileStore(activeId = "", profiles = emptyList())
        val first = createAiProfile(
            config = testConfig(
                baseUrl = "https://api.one.example/v1",
                apiKey = "sk-one-secret",
                model = "model-one",
                temperature = 0.6,
                timeoutMs = 45000,
                supportsMultimodal = true,
                thinkingLevel = AiThinkingLevel.LOW,
                maxTokens = 32768,
                maxTokensCeiling = 16384,
                maxTokensField = AiMaxTokensField.MAX_COMPLETION_TOKENS,
                thinkingUnsupported = true,
            ),
            name = "主模型",
            id = "one",
        )
        val second = createAiProfile(
            config = testConfig(
                baseUrl = "https://api.two.example/v1",
                apiKey = "sk-two-secret",
                model = "model-two",
            ),
            name = "备用模型",
            id = "two",
        )

        store = upsertAiProfile(store, first)
        store = upsertAiProfile(store, second)
        assertEquals("two", store.activeId)
        assertEquals(2, store.profiles.size)

        store = setActiveAiProfile(store, "one")
        assertEquals("one", getActiveAiProfile(store)?.id)

        val updatedFirst = first.copy(
            name = "主模型（改）",
            config = first.config.copy(model = "model-one-v2"),
        )
        store = upsertAiProfile(store, updatedFirst, activate = false)
        assertEquals("one", store.activeId)
        assertEquals(2, store.profiles.size)
        assertEquals("主模型（改）", store.profiles.first { it.id == "one" }.name)
        assertEquals("model-one-v2", store.profiles.first { it.id == "one" }.config.model)

        val cleared = clearCurrentProfile(store, "one")
        assertEquals("one", cleared.activeId)
        val clearedConfig = cleared.profiles.first { it.id == "one" }.config
        assertEquals("主模型（改）", cleared.profiles.first { it.id == "one" }.name)
        assertEquals("", clearedConfig.baseURL)
        assertEquals("", clearedConfig.apiKey)
        assertEquals("", clearedConfig.model)
        assertEquals(0.6, clearedConfig.temperature, 0.0001)
        assertEquals(45000, clearedConfig.timeoutMs)
        assertTrue(clearedConfig.supportsMultimodal)
        assertEquals(AiThinkingLevel.LOW, clearedConfig.thinkingLevel)
        assertEquals(DEFAULT_AI_MAX_TOKENS, clearedConfig.maxTokens)
        assertEquals(0, clearedConfig.maxTokensCeiling)
        assertEquals(AiMaxTokensField.AUTO, clearedConfig.maxTokensField)
        assertFalse(clearedConfig.thinkingUnsupported)

        val afterDelete = deleteAiProfile(store, "one")
        assertEquals("two", afterDelete.activeId)
        assertEquals(listOf("two"), afterDelete.profiles.map { it.id })

        val reset = deleteAiProfile(afterDelete, "two")
        assertEquals(1, reset.profiles.size)
        val fallback = reset.profiles.single()
        assertNotEquals("two", fallback.id)
        assertEquals(fallback.id, reset.activeId)
        assertEquals(DEFAULT_AI_BASE_URL, fallback.config.baseURL)
        assertEquals(DEFAULT_AI_MODEL, fallback.config.model)

        val emptyConfig = createEmptyAiModelConfig(first.config)
        assertEquals("", emptyConfig.baseURL)
        assertEquals("", emptyConfig.apiKey)
        assertEquals("", emptyConfig.model)
        assertEquals(first.config.temperature, emptyConfig.temperature, 0.0001)
        assertEquals(first.config.timeoutMs, emptyConfig.timeoutMs)
        assertTrue(emptyConfig.supportsMultimodal)
        assertEquals(AiThinkingLevel.LOW, emptyConfig.thinkingLevel)
        assertEquals(DEFAULT_AI_MAX_TOKENS, emptyConfig.maxTokens)
        assertEquals(0, emptyConfig.maxTokensCeiling)
        assertEquals(AiMaxTokensField.AUTO, emptyConfig.maxTokensField)
        assertFalse(emptyConfig.thinkingUnsupported)
    }

    @Test
    fun autoTunePatchOnlyUpdatesSameTargetAndKeepsActiveProfile() {
        val profileA = createAiProfile(
            testConfig(
                baseUrl = "https://api.a.example/v1",
                apiKey = "sk-a",
                model = "model-a",
            ),
            name = "A",
            id = "profile-a",
        )
        val profileB = createAiProfile(
            testConfig(
                baseUrl = "https://api.b.example/v1",
                apiKey = "sk-b",
                model = "model-b",
            ),
            name = "B",
            id = "profile-b",
        )
        val store = AiModelProfileStore(
            activeId = "profile-b",
            profiles = listOf(profileA, profileB),
        )

        val result = applyAutoTunePatch(
            store = store,
            targetProfileId = "profile-a",
            originConfig = profileA.config,
            patch = AiAutoTunePatch(
                maxTokens = 32768,
                maxTokensCeiling = 16384,
                maxTokensField = AiMaxTokensField.MAX_TOKENS,
                thinkingUnsupported = true,
            ),
        )
        assertNull(result.skippedReason)
        assertNotNull(result.updatedProfile)
        assertEquals("profile-b", result.store.activeId)
        val updatedA = result.store.profiles.first { it.id == "profile-a" }.config
        assertEquals(32768, updatedA.maxTokens)
        assertEquals(16384, updatedA.maxTokensCeiling)
        assertEquals(AiMaxTokensField.MAX_TOKENS, updatedA.maxTokensField)
        assertTrue(updatedA.thinkingUnsupported)

        val movedTarget = applyAutoTunePatch(
            store = store,
            targetProfileId = "profile-a",
            originConfig = profileA.config.copy(model = "other-model"),
            patch = AiAutoTunePatch(maxTokensCeiling = 8192),
        )
        assertNull(movedTarget.updatedProfile)
        assertEquals("target-changed", movedTarget.skippedReason)
        assertEquals(store, movedTarget.store)

        val emptyPatch = applyAutoTunePatch(
            store = store,
            targetProfileId = "profile-a",
            originConfig = profileA.config,
            patch = AiAutoTunePatch(),
        )
        assertNull(emptyPatch.updatedProfile)
        assertEquals("empty-patch", emptyPatch.skippedReason)

        val missing = applyAutoTunePatch(
            store = store,
            targetProfileId = "nope",
            originConfig = profileA.config,
            patch = AiAutoTunePatch(maxTokens = 8192),
        )
        assertNull(missing.updatedProfile)
        assertEquals("profile-missing", missing.skippedReason)
    }

    @Test
    fun sharedPreferencesStorePersistsProfilesAcrossCrudAndMirrorsLegacyKey() {
        val prefs = InMemorySharedPreferences()
        val store = AiProfileStore(prefs)
        prefs.putRaw(
            AI_CONFIG_STORAGE_KEY,
            encodeAiConfig(
                testConfig(
                    baseUrl = "https://legacy.example/v1",
                    apiKey = "sk-legacy-prefs",
                    model = "legacy-model",
                ),
            ),
        )

        val migrated = store.loadStore()
        assertEquals(1, migrated.profiles.size)
        assertEquals("legacy-model", migrated.profiles.single().config.model)
        assertEquals(migrated.activeId, migrated.profiles.single().id)

        val first = createAiProfile(
            testConfig(
                baseUrl = "https://api.first.example/v1",
                apiKey = "sk-first",
                model = "model-first",
            ),
            name = "主配置",
            id = "first",
        )
        val second = createAiProfile(
            testConfig(
                baseUrl = "https://api.second.example/v1",
                apiKey = "sk-second",
                model = "model-second",
            ),
            name = "备用配置",
            id = "second",
        )
        val afterFirst = store.upsertProfile(first)
        assertEquals("first", afterFirst.activeId)
        assertEquals(2, afterFirst.profiles.size)
        val migratedProfile = afterFirst.profiles.first { it.id != "first" }
        assertEquals("legacy-model", migratedProfile.config.model)
        val migratedId = migratedProfile.id
        val afterSecond = store.upsertProfile(second)
        assertEquals("second", afterSecond.activeId)
        assertEquals(listOf(migratedId, "first", "second"), afterSecond.profiles.map { it.id })
        assertTrue(prefs.rawString(AI_PROFILES_STORAGE_KEY).orEmpty().contains("model-second"))
        assertTrue(prefs.rawString(AI_CONFIG_STORAGE_KEY).orEmpty().contains("sk-second"))

        store.setActiveProfile("first")
        assertEquals("first", store.loadStore().activeId)
        assertTrue(prefs.rawString(AI_CONFIG_STORAGE_KEY).orEmpty().contains("sk-first"))

        val updated = store.upsertProfile(first.copy(name = "主配置（改）"), activate = false)
        assertEquals("first", updated.activeId)
        assertEquals("主配置（改）", store.loadStore().profiles.first { it.id == "first" }.name)

        val cleared = store.clearCurrentProfile("first")
        assertEquals("first", cleared.activeId)
        assertEquals("", store.loadStore().profiles.first { it.id == "first" }.config.model)

        val deleted = store.deleteProfile("first")
        assertEquals(migratedId, deleted.activeId)
        assertEquals(listOf(migratedId, "second"), store.loadStore().profiles.map { it.id })

        store.saveConnectionStatus(
            AiConnectionStatus(
                status = AiConnectionState.CONNECTED,
                message = "已连通",
                testedAt = 1234L,
            ),
        )
        val status = store.loadConnectionStatus()
        assertEquals(AiConnectionState.CONNECTED, status.status)
        assertEquals("已连通", status.message)
        assertEquals(1234L, status.testedAt)

        store.clearAll()
        assertNull(prefs.rawString(AI_PROFILES_STORAGE_KEY))
        assertNull(prefs.rawString(AI_CONFIG_STORAGE_KEY))
        assertNull(prefs.rawString(AI_CONNECTION_STATUS_STORAGE_KEY))
    }

    @Test
    fun sharedPreferencesStoreApplyAutoTunePatchPersistsSameTargetOnly() {
        val prefs = InMemorySharedPreferences()
        val store = AiProfileStore(prefs)
        val profileA = createAiProfile(
            testConfig(
                baseUrl = "https://api.a.example/v1",
                apiKey = "sk-a",
                model = "model-a",
            ),
            name = "A",
            id = "profile-a",
        )
        val profileB = createAiProfile(
            testConfig(
                baseUrl = "https://api.b.example/v1",
                apiKey = "sk-b",
                model = "model-b",
            ),
            name = "B",
            id = "profile-b",
        )
        store.upsertProfile(profileA)
        store.upsertProfile(profileB)
        assertEquals("profile-b", store.loadStore().activeId)

        val applied = store.applyAutoTunePatch(
            targetProfileId = "profile-a",
            originConfig = profileA.config,
            patch = AiAutoTunePatch(
                maxTokens = 32768,
                maxTokensCeiling = 16384,
                maxTokensField = AiMaxTokensField.MAX_COMPLETION_TOKENS,
                thinkingUnsupported = true,
            ),
        )
        assertNotNull(applied.updatedProfile)
        assertEquals("profile-b", applied.store.activeId)
        val persisted = store.loadStore()
        assertEquals("profile-b", persisted.activeId)
        val persistedA = persisted.profiles.first { it.id == "profile-a" }.config
        assertEquals(32768, persistedA.maxTokens)
        assertEquals(16384, persistedA.maxTokensCeiling)
        assertEquals(AiMaxTokensField.MAX_COMPLETION_TOKENS, persistedA.maxTokensField)
        assertTrue(persistedA.thinkingUnsupported)

        val rejected = store.applyAutoTunePatch(
            targetProfileId = "profile-a",
            originConfig = profileA.config.copy(model = "other-model"),
            patch = AiAutoTunePatch(maxTokensCeiling = 8192),
        )
        assertNull(rejected.updatedProfile)
        assertEquals("target-changed", rejected.skippedReason)
        val unchanged = store.loadStore().profiles.first { it.id == "profile-a" }.config
        assertEquals(16384, unchanged.maxTokensCeiling)
    }

    @Test
    fun mergeSavedConfigPreservesDiskLearnedTuningOnlyForSameTarget() {
        val diskConfig = testConfig(
            baseUrl = "https://api.example.com/v1",
            apiKey = "sk-disk",
            model = "gpt-4.1-mini",
            thinkingLevel = AiThinkingLevel.LOW,
            maxTokens = 32768,
            maxTokensCeiling = 16384,
            maxTokensField = AiMaxTokensField.MAX_COMPLETION_TOKENS,
            thinkingUnsupported = true,
        )
        val staleDraft = testConfig(
            baseUrl = "https://api.example.com/v1",
            apiKey = "sk-disk",
            model = "gpt-4.1-mini",
            temperature = 0.4,
            thinkingLevel = AiThinkingLevel.LOW,
            maxTokens = DEFAULT_AI_MAX_TOKENS,
            maxTokensCeiling = 0,
            maxTokensField = AiMaxTokensField.AUTO,
            thinkingUnsupported = false,
        )

        val merged = mergeSavedAiProfileConfig(diskConfig, staleDraft)
        assertEquals(0.4, merged.temperature, 0.0001)
        assertEquals(32768, merged.maxTokens)
        assertEquals(16384, merged.maxTokensCeiling)
        assertEquals(AiMaxTokensField.MAX_COMPLETION_TOKENS, merged.maxTokensField)
        assertTrue(merged.thinkingUnsupported)

        val thinkingChanged = mergeSavedAiProfileConfig(
            diskConfig,
            staleDraft.copy(thinkingLevel = AiThinkingLevel.HIGH),
        )
        assertEquals(AiThinkingLevel.HIGH, thinkingChanged.thinkingLevel)
        assertFalse(thinkingChanged.thinkingUnsupported)
        assertEquals(16384, thinkingChanged.maxTokensCeiling)

        val targetChanged = mergeSavedAiProfileConfig(
            diskConfig,
            staleDraft.copy(model = "gpt-5-mini"),
        )
        assertEquals("gpt-5-mini", targetChanged.model)
        assertEquals(DEFAULT_AI_MAX_TOKENS, targetChanged.maxTokens)
        assertEquals(0, targetChanged.maxTokensCeiling)
        assertEquals(AiMaxTokensField.AUTO, targetChanged.maxTokensField)
        assertFalse(targetChanged.thinkingUnsupported)

        val fresh = mergeSavedAiProfileConfig(null, staleDraft)
        assertEquals(staleDraft, fresh)
    }

    @Test
    fun connectionStatusCodecRoundTripsAndFallsBackSafely() {
        val connected = AiConnectionStatus(
            status = AiConnectionState.CONNECTED,
            message = "连接成功（HTTP 200，模型 gpt-4.1-mini）",
            testedAt = 1700000000123L,
        )
        assertEquals(connected, decodeAiConnectionStatus(encodeAiConnectionStatus(connected)))

        val failed = AiConnectionStatus(
            status = AiConnectionState.FAILED,
            message = "模型请求失败 401: [REDACTED]",
            testedAt = 1700000000999L,
        )
        assertEquals(failed, decodeAiConnectionStatus(encodeAiConnectionStatus(failed)))
        assertEquals(AiConnectionStatus(), decodeAiConnectionStatus(null))
        assertEquals(AiConnectionStatus(), decodeAiConnectionStatus("{bad"))
        assertEquals(
            AiConnectionState.UNKNOWN,
            decodeAiConnectionStatus("""{"status":"weird"}""").status,
        )
    }

    @Test
    fun maskApiKeyAndRedactSecretsProtectCredentials() {
        assertEquals("", maskApiKey(""))
        assertEquals("****", maskApiKey("12345678"))
        assertEquals("sk-d...cret", maskApiKey("sk-demo-secret"))
        assertEquals("sk-1...7890", maskApiKey("  sk-1234567890  "))

        val bearer = redactSecrets("Bearer abcdef123456")
        assertEquals("Bearer [REDACTED]", bearer)

        val json = redactSecrets("""{"api_key":"supersecret123","model":"gpt"}""")
        assertFalse(json.contains("supersecret123"))
        assertTrue(json.contains("[REDACTED]"))
        assertTrue(json.contains("gpt"))

        val url = redactSecrets(
            "https://user:pass@example.com/v1?api_key=abc123&x=1&x=1",
        )
        assertFalse(url.contains("pass"))
        assertFalse(url.contains("abc123"))
        assertTrue(url.contains("https://[REDACTED]@example.com/v1"))
        assertTrue(url.contains("api_key=[REDACTED]"))
        assertTrue(url.contains("&x=1"))

        val header = redactSecrets("Authorization: Bearer sk-proj-abcdefghijklmnop")
        assertFalse(header.contains("sk-proj-abcdefghijklmnop"))
        assertTrue(header.contains("[REDACTED]"))

        val skText = redactSecrets("key sk-abcdefghijklmnop")
        assertTrue(skText.contains("[REDACTED]"))
        assertFalse(skText.contains("abcdefghijklmnop"))

        val googleKey = redactSecrets("AIzaSyA12345678901234567890")
        assertTrue(googleKey.contains("[REDACTED]"))
        assertFalse(googleKey.contains("AIzaSyA123456789"))

        val jwt = redactSecrets("eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcdefghijk")
        assertTrue(jwt.contains("[REDACTED]"))
        assertFalse(jwt.contains("abcdefghijk"))

        val pem = redactSecrets(
            "-----BEGIN RSA PRIVATE KEY-----\nMIIEsecretline\n-----END RSA PRIVATE KEY-----",
        )
        assertEquals("[REDACTED]", pem)

        val literal = redactSecrets(
            text = "socket failed with customrelaytokenxyz123",
            secrets = listOf("customrelaytokenxyz123"),
        )
        assertEquals("socket failed with [REDACTED]", literal)

        val alreadySafe = redactSecrets("Authorization: Bearer [REDACTED]")
        assertEquals("Authorization: Bearer [REDACTED]", alreadySafe)

        val customPlaceholder = redactSecrets(
            text = "Bearer abcdef123456",
            placeholder = "***",
        )
        assertEquals("Bearer ***", customPlaceholder)

        val numeric = """{"max_tokens":8192,"key":123}"""
        assertEquals(numeric, redactSecrets(numeric))
    }

    @Test
    fun fetchModelsCallsModelsEndpointAndParsesSortedUniqueIds() {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, _ ->
            recorded.add(exchange.record())
            exchange.respond(
                200,
                """{"data":[{"id":"gpt-5"},{"id":"gpt-4.1-mini"},{"id":"gpt-5"}]}""",
            )
        }.use { server ->
            val service = AiHttpService()
            val models = service.fetchModels(server.baseUrl, "sk-test-key", 5000)
            assertEquals(listOf("gpt-4.1-mini", "gpt-5"), models)
            assertEquals(1, recorded.size)
            val request = recorded.single()
            assertEquals("GET", request.method)
            assertEquals("/v1/models", request.path)
            assertEquals("Bearer sk-test-key", request.authorization)
        }

        assertEquals(
            listOf("glm-4.5", "glm-4.6"),
            parseAiModelsResponse("""{"models":[{"name":"glm-4.6"},"glm-4.5"]}"""),
        )
        assertEquals(
            listOf("a", "b"),
            parseAiModelsResponse("""["b","a","a"]"""),
        )
        val invalid = assertThrows(AiServiceException::class.java) {
            parseAiModelsResponse("not-json")
        }
        assertTrue(invalid.message.orEmpty().contains("不是有效 JSON"))

        val service = AiHttpService()
        val missingBaseUrl = assertThrows(AiServiceException::class.java) {
            service.fetchModels("", "sk-key", 1000)
        }
        assertTrue(missingBaseUrl.message.orEmpty().contains("Base URL"))
        val missingKey = assertThrows(AiServiceException::class.java) {
            service.fetchModels("https://api.example.com/v1", "", 1000)
        }
        assertTrue(missingKey.message.orEmpty().contains("API Key"))
    }

    @Test
    fun testConnectionSendsLightweightPingAndDetects2xxErrorBody() {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, _ ->
            recorded.add(exchange.record())
            exchange.respond(200, "OK")
        }.use { server ->
            val service = AiHttpService()
            val result = service.testConnection(
                testConfig(baseUrl = server.baseUrl, apiKey = "sk-test-key"),
            )
            assertTrue(result.ok)
            assertEquals(200, result.status)
            assertNull(result.diagnosis)
            assertTrue(result.message.contains("连接成功（HTTP 200"))
            assertTrue(result.message.contains("gpt-4.1-mini"))

            val body = parseObject(recorded.single().body)
            assertEquals("gpt-4.1-mini", body.getValue("model").jsonPrimitive.content)
            assertEquals(1, body.getValue("max_tokens").jsonPrimitive.int)
            assertFalse(body.containsKey("temperature"))
            val messages = body.getValue("messages").jsonArray
            assertEquals(1, messages.size)
            val message = messages.single().jsonObject
            assertEquals("user", message.getValue("role").jsonPrimitive.content)
            assertEquals("ping", message.getValue("content").jsonPrimitive.content)
        }

        MockHttpServer { exchange, index ->
            exchange.respond(
                200,
                if (index == 0) {
                    """{"error":"rate limit for sk-demo-secret"}"""
                } else {
                    """{"error":{"code":"quota_exceeded"}}"""
                },
            )
        }.use { server ->
            val service = AiHttpService()
            val rateLimited = service.testConnection(
                testConfig(baseUrl = server.baseUrl, apiKey = "sk-demo-secret"),
            )
            assertFalse(rateLimited.ok)
            assertTrue(rateLimited.message.contains("模型返回错误"))
            assertFalse(rateLimited.message.contains("sk-demo-secret"))
            assertEquals(AiErrorCategory.SERVER, rateLimited.diagnosis?.category)

            val quota = service.testConnection(
                testConfig(baseUrl = server.baseUrl, apiKey = "sk-demo-secret"),
            )
            assertFalse(quota.ok)
            assertTrue(quota.message.contains("quota_exceeded"))
        }
    }

    @Test
    fun testConnectionRetriesWithSixteenTokensWhenMinimumRejected() {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, index ->
            recorded.add(exchange.record())
            if (index == 0) {
                exchange.respond(
                    400,
                    """{"error":{"message":"max_tokens must be greater than or equal to 16"}}""",
                )
            } else {
                exchange.respond(200, "OK")
            }
        }.use { server ->
            val service = AiHttpService()
            val result = service.testConnection(testConfig(baseUrl = server.baseUrl))
            assertTrue(result.ok)
            assertEquals(2, recorded.size)
            assertEquals(1, parseObject(recorded[0].body).getValue("max_tokens").jsonPrimitive.int)
            assertEquals(16, parseObject(recorded[1].body).getValue("max_tokens").jsonPrimitive.int)
        }

        val fieldSwitchRecorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, index ->
            fieldSwitchRecorded.add(exchange.record())
            if (index == 0) {
                exchange.respond(
                    400,
                    """{"error":{"message":"Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."}}""",
                )
            } else {
                exchange.respond(200, "OK")
            }
        }.use { server ->
            val service = AiHttpService()
            val result = service.testConnection(
                testConfig(baseUrl = server.baseUrl, model = "o3-mini"),
            )
            assertTrue(result.ok)
            assertEquals(2, fieldSwitchRecorded.size)
            val firstBody = parseObject(fieldSwitchRecorded[0].body)
            assertEquals(1, firstBody.getValue("max_completion_tokens").jsonPrimitive.int)
            val retryBody = parseObject(fieldSwitchRecorded[1].body)
            assertEquals(16, retryBody.getValue("max_completion_tokens").jsonPrimitive.int)
            assertFalse(retryBody.containsKey("max_tokens"))
        }
    }

    @Test
    fun requestChatCompletionSelfHealsRejectedThinkingParams() {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        val adjustments = mutableListOf<AiAutoTunePatch>()
        MockHttpServer { exchange, index ->
            recorded.add(exchange.record())
            if (index == 0) {
                exchange.respond(
                    400,
                    """{"error":{"message":"Unknown parameter: reasoning_effort"}}""",
                )
            } else {
                exchange.respond(
                    200,
                    """{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}""",
                )
            }
        }.use { server ->
            val service = AiHttpService()
            val result = service.requestChatCompletion(
                config = testConfig(
                    baseUrl = server.baseUrl,
                    model = "gemini-2.5-flash",
                    thinkingLevel = AiThinkingLevel.HIGH,
                ),
                messages = listOf(AiChatMessage.user("生成规则")),
                timeoutMs = 5000,
                onConfigAdjusted = { adjustments.add(it) },
            )
            assertEquals("ok", result.content)
            assertEquals("stop", result.finishReason)
            assertEquals(200, result.httpStatus)
            assertTrue(result.thinkingDowngraded)
            assertFalse(result.multimodalDowngraded)
            assertFalse(result.maxTokensRaised)
            assertEquals(true, result.adjustments.thinkingUnsupported)
            assertEquals(AiTokenUsage(10, 5, 15), result.usage)
            assertTrue(result.rawResponse.contains("\"ok\""))
            assertEquals(1, adjustments.size)
            assertEquals(true, adjustments.single().thinkingUnsupported)

            assertEquals(2, recorded.size)
            val firstBody = parseObject(recorded[0].body)
            assertEquals("high", firstBody.getValue("reasoning_effort").jsonPrimitive.content)
            assertEquals(DEFAULT_AI_MAX_TOKENS, firstBody.getValue("max_tokens").jsonPrimitive.int)
            val retryBody = parseObject(recorded[1].body)
            assertFalse(retryBody.containsKey("reasoning_effort"))
            assertFalse(retryBody.containsKey("thinking"))
        }
    }

    @Test
    fun requestChatCompletionSkipsThinkingWhenAlreadyUnsupported() {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, _ ->
            recorded.add(exchange.record())
            exchange.respond(200, """{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}""")
        }.use { server ->
            val service = AiHttpService()
            val result = service.requestChatCompletion(
                config = testConfig(
                    baseUrl = server.baseUrl,
                    model = "gpt-5-mini",
                    thinkingLevel = AiThinkingLevel.MEDIUM,
                    thinkingUnsupported = true,
                ),
                messages = listOf(AiChatMessage.user("hi")),
                timeoutMs = 5000,
            )
            assertEquals("ok", result.content)
            assertFalse(result.thinkingDowngraded)
            assertTrue(result.adjustments.isEmpty)
            assertEquals(1, recorded.size)
            val body = parseObject(recorded.single().body)
            assertFalse(body.containsKey("reasoning_effort"))
            assertEquals(DEFAULT_AI_MAX_TOKENS, body.getValue("max_completion_tokens").jsonPrimitive.int)
        }
    }

    @Test
    fun requestChatCompletionSelfHealsMaxTokensRejections() {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, index ->
            recorded.add(exchange.record())
            if (index == 0) {
                exchange.respond(
                    400,
                    """{"error":{"message":"max_tokens is too large: maximum is 8192"}}""",
                )
            } else {
                exchange.respond(200, """{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}""")
            }
        }.use { server ->
            val service = AiHttpService()
            val result = service.requestChatCompletion(
                config = testConfig(
                    baseUrl = server.baseUrl,
                    model = "deepseek-chat",
                    maxTokens = 16384,
                ),
                messages = listOf(AiChatMessage.user("hi")),
                timeoutMs = 5000,
            )
            assertEquals("ok", result.content)
            assertEquals(2, recorded.size)
            assertEquals(16384, parseObject(recorded[0].body).getValue("max_tokens").jsonPrimitive.int)
            assertEquals(8192, parseObject(recorded[1].body).getValue("max_tokens").jsonPrimitive.int)
            assertEquals(8192, result.adjustments.maxTokens)
            assertEquals(8192, result.adjustments.maxTokensCeiling)
            assertEquals(8192, result.maxTokens)
        }

        val fieldSwitchRecorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, index ->
            fieldSwitchRecorded.add(exchange.record())
            if (index == 0) {
                exchange.respond(
                    400,
                    """{"error":{"message":"Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."}}""",
                )
            } else {
                exchange.respond(200, """{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}""")
            }
        }.use { server ->
            val service = AiHttpService()
            val result = service.requestChatCompletion(
                config = testConfig(
                    baseUrl = server.baseUrl,
                    model = "o3-mini",
                    maxTokensField = AiMaxTokensField.MAX_TOKENS,
                ),
                messages = listOf(AiChatMessage.user("hi")),
                timeoutMs = 5000,
            )
            assertEquals("ok", result.content)
            assertEquals(2, fieldSwitchRecorded.size)
            val retryBody = parseObject(fieldSwitchRecorded[1].body)
            assertEquals(
                DEFAULT_AI_MAX_TOKENS,
                retryBody.getValue("max_completion_tokens").jsonPrimitive.int,
            )
            assertFalse(retryBody.containsKey("max_tokens"))
            assertEquals(AiMaxTokensField.MAX_COMPLETION_TOKENS, result.adjustments.maxTokensField)
        }
    }

    @Test
    fun requestChatCompletionStripsImagesAndRetriesTextOnly() {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, index ->
            recorded.add(exchange.record())
            if (index == 0) {
                exchange.respond(
                    400,
                    """{"error":{"message":"image_url is not supported by this model"}}""",
                )
            } else {
                exchange.respond(200, """{"choices":[{"finish_reason":"stop","message":{"content":"纯文本成功"}}]}""")
            }
        }.use { server ->
            val service = AiHttpService()
            val result = service.requestChatCompletion(
                config = testConfig(
                    baseUrl = server.baseUrl,
                    supportsMultimodal = true,
                ),
                messages = listOf(
                    AiChatMessage.user("看这张截图", "data:image/png;base64,AAAA"),
                ),
                timeoutMs = 5000,
            )
            assertEquals("纯文本成功", result.content)
            assertTrue(result.multimodalDowngraded)
            assertFalse(result.thinkingDowngraded)
            assertEquals(2, recorded.size)

            val firstBody = parseObject(recorded[0].body)
            val firstContent = firstBody.getValue("messages").jsonArray.single()
                .jsonObject.getValue("content")
            assertTrue(firstContent is JsonArray)
            assertTrue(recorded[0].body.contains("image_url"))

            val retryBody = parseObject(recorded[1].body)
            val retryContent = retryBody.getValue("messages").jsonArray.single()
                .jsonObject.getValue("content")
            assertTrue(retryContent is JsonPrimitive)
            assertEquals("看这张截图", (retryContent as JsonPrimitive).content)
            assertFalse(recorded[1].body.contains("image_url"))
        }
    }

    @Test
    fun requestChatCompletionRaisesMaxTokensAfterLengthTruncation() {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, index ->
            recorded.add(exchange.record())
            if (index == 0) {
                exchange.respond(
                    200,
                    """{"choices":[{"finish_reason":"length","message":{"content":"{ candidates: ["}}]}""",
                )
            } else {
                exchange.respond(
                    200,
                    """{"choices":[{"finish_reason":"stop","message":{"content":"完整输出"}}]}""",
                )
            }
        }.use { server ->
            val service = AiHttpService()
            val result = service.requestChatCompletion(
                config = testConfig(
                    baseUrl = server.baseUrl,
                    model = "deepseek-chat",
                    maxTokens = 16384,
                ),
                messages = listOf(AiChatMessage.user("hi")),
                timeoutMs = 5000,
            )
            assertEquals("完整输出", result.content)
            assertTrue(result.maxTokensRaised)
            assertEquals(32768, result.maxTokens)
            assertEquals(32768, result.adjustments.maxTokens)
            assertEquals(2, recorded.size)
            assertEquals(16384, parseObject(recorded[0].body).getValue("max_tokens").jsonPrimitive.int)
            assertEquals(32768, parseObject(recorded[1].body).getValue("max_tokens").jsonPrimitive.int)
        }

        val cappedRecorded = CopyOnWriteArrayList<RecordedRequest>()
        MockHttpServer { exchange, _ ->
            cappedRecorded.add(exchange.record())
            exchange.respond(
                200,
                """{"choices":[{"finish_reason":"length","message":{"content":"partial"}}]}""",
            )
        }.use { server ->
            val service = AiHttpService()
            val result = service.requestChatCompletion(
                config = testConfig(
                    baseUrl = server.baseUrl,
                    model = "deepseek-chat",
                    maxTokens = 16384,
                    maxTokensCeiling = 16384,
                ),
                messages = listOf(AiChatMessage.user("hi")),
                timeoutMs = 5000,
            )
            assertEquals("length", result.finishReason)
            assertEquals("partial", result.content)
            assertFalse(result.maxTokensRaised)
            assertEquals(1, cappedRecorded.size)
        }
    }

    @Test
    fun errorClassificationHandles401_429_404_500AndRedaction() {
        val cases = listOf(
            Triple(
                401,
                """{"error":{"message":"Invalid API key sk-demo-secret"}}""",
                AiErrorCategory.AUTH,
            ),
            Triple(429, """{"error":{"message":"Rate limit exceeded"}}""", AiErrorCategory.SERVER),
            Triple(404, """{"error":{"message":"Not Found"}}""", AiErrorCategory.HTTP),
            Triple(500, "upstream exploded", AiErrorCategory.SERVER),
        )
        for ((status, body, expectedCategory) in cases) {
            MockHttpServer { exchange, _ ->
                exchange.respond(status, body)
            }.use { server ->
                val service = AiHttpService()
                val result = service.testConnection(
                    testConfig(baseUrl = server.baseUrl, apiKey = "sk-demo-secret"),
                )
                assertFalse("status=$status", result.ok)
                assertEquals("status=$status", status, result.status)
                assertEquals("status=$status", expectedCategory, result.diagnosis?.category)
                assertTrue(result.diagnosis?.hint.orEmpty().isNotBlank())
            }
        }

        MockHttpServer { exchange, _ ->
            exchange.respond(
                401,
                """{"error":{"message":"Invalid API key sk-demo-secret"}}""",
            )
        }.use { server ->
            val service = AiHttpService()
            val error = assertThrows(AiHttpStatusException::class.java) {
                service.requestChatCompletion(
                    config = testConfig(baseUrl = server.baseUrl, apiKey = "sk-demo-secret"),
                    messages = listOf(AiChatMessage.user("hi")),
                    timeoutMs = 5000,
                )
            }
            assertEquals(401, error.status)
            assertTrue(error.message.orEmpty().contains("[REDACTED]"))
            assertFalse(error.message.orEmpty().contains("sk-demo-secret"))
            assertEquals(AiErrorCategory.AUTH, categorizeAiError(error).category)
            assertEquals(
                "rate limit for [REDACTED]",
                extractAiErrorMessageFromBody(
                    """{"error":"rate limit for sk-demo-secret"}""",
                    "sk-demo-secret",
                ),
            )
        }
    }

    @Test
    fun timeoutAndConnectionRefusedClassifyAsNetworkErrors() {
        MockHttpServer { exchange, _ ->
            Thread.sleep(1500)
            runCatching { exchange.respond(200, "late") }
        }.use { server ->
            val service = AiHttpService()
            val result = service.testConnection(
                config = testConfig(baseUrl = server.baseUrl),
                timeoutMsOverride = 250,
            )
            assertFalse(result.ok)
            assertTrue(result.message.contains("模型请求超时"))
            assertEquals(AiErrorCategory.NETWORK, result.diagnosis?.category)
            assertTrue(result.diagnosis?.hint.orEmpty().contains("超时"))

            val requestError = assertThrows(AiServiceException::class.java) {
                service.requestChatCompletion(
                    config = testConfig(baseUrl = server.baseUrl),
                    messages = listOf(AiChatMessage.user("hi")),
                    timeoutMs = 250,
                )
            }
            assertTrue(requestError.message.orEmpty().contains("请求超时"))
            assertEquals(AiErrorCategory.NETWORK, categorizeAiError(requestError).category)
        }

        val freePort = ServerSocket(0).use { it.localPort }
        val service = AiHttpService()
        val refused = service.testConnection(
            testConfig(baseUrl = "http://127.0.0.1:$freePort/v1"),
            timeoutMsOverride = 1000,
        )
        assertFalse(refused.ok)
        assertEquals(AiErrorCategory.NETWORK, refused.diagnosis?.category)
        assertTrue(refused.message.contains("网络连接失败"))
    }

    @Test
    fun replaceableTransportReceivesRequestsThroughService() {
        val captured = mutableListOf<AiHttpRequest>()
        val service = AiHttpService { request ->
            captured.add(request)
            when (request.method) {
                "GET" -> AiHttpRawResponse(200, """{"data":[{"id":"fake-model"}]}""")
                else -> AiHttpRawResponse(
                    200,
                    """{"choices":[{"finish_reason":"stop","message":{"content":"fake-ok"}}]}""",
                )
            }
        }

        val models = service.fetchModels("https://api.example.com/v1", "sk-fake-key", 1000)
        assertEquals(listOf("fake-model"), models)
        val result = service.requestChatCompletion(
            config = testConfig(baseUrl = "https://api.example.com/v1", apiKey = "sk-fake-key", model = "fake-model"),
            messages = listOf(AiChatMessage.user("hi")),
            timeoutMs = 1000,
        )
        assertEquals("fake-ok", result.content)
        assertEquals(2, captured.size)
        assertEquals("https://api.example.com/v1/models", captured[0].url)
        assertEquals("Bearer sk-fake-key", captured[0].headers["Authorization"])
        assertEquals("https://api.example.com/v1/chat/completions", captured[1].url)
        assertEquals("Bearer sk-fake-key", captured[1].headers["Authorization"])
    }
}
