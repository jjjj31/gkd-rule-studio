package com.gkdrulebuilder.android.device

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.UnknownHostException
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private val TEST_JSON = Json { ignoreUnknownKeys = true }

private val FAST_TIMEOUTS = DeviceTimeouts(
    handshakeConnectMs = 800,
    handshakeReadMs = 800,
    standardConnectMs = 800,
    standardReadMs = 800,
    screenshotConnectMs = 800,
    screenshotReadMs = 800,
    watchdogGraceMs = 1_000,
)

private fun parseJson(text: String): JsonElement = TEST_JSON.parseToJsonElement(text)

private fun serverInfoJson(
    packageId: String = "li.songe.gkd",
    versionName: String = "1.13.0",
): String = buildJsonObject {
    put("device", buildJsonObject {
        put("manufacturer", "OnePlus")
        put("model", "PKG110")
        put("release", "14")
        put("sdkInt", 34)
    })
    put("gkdAppInfo", buildJsonObject {
        put("id", packageId)
        put("name", "GKD")
        put("versionCode", 11300)
        put("versionName", versionName)
    })
}.toString()

private fun pngBytes(): ByteArray =
    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)

private fun webpBytes(): ByteArray =
    "RIFF".toByteArray(Charsets.US_ASCII) +
        byteArrayOf(0x24, 0x00, 0x00, 0x00) +
        "WEBP".toByteArray(Charsets.US_ASCII) +
        "VP8 ".toByteArray(Charsets.US_ASCII) +
        byteArrayOf(1, 2, 3, 4)

private fun groupJson(name: String, ruleCount: Int, key: Int = 0): JsonObject = buildJsonObject {
    put("key", key)
    put("name", name)
    putJsonArray("rules") {
        repeat(ruleCount) { index ->
            add(buildJsonObject {
                put("key", index)
                put("matches", "text=按钮$index")
            })
        }
    }
}

/**
 * Android 单测编译类路径不含 JDK 的 `com.sun.net.httpserver` 模块，
 * 因此用标准 `ServerSocket` 实现一个最小 HTTP/1.1 Mock 服务。
 */
private class MockHttpExchange(private val output: BufferedOutputStream) {

    fun respondText(
        status: Int,
        body: String,
        contentType: String = "application/json; charset=utf-8",
    ) {
        respondBytes(status, body.toByteArray(Charsets.UTF_8), contentType)
    }

    fun respondBytes(status: Int, bytes: ByteArray, contentType: String) {
        writeHead(status, "Content-Type: $contentType\r\nContent-Length: ${bytes.size}\r\n")
        output.write(bytes)
        output.flush()
    }

    fun respondEmpty(status: Int) {
        writeHead(status, "Content-Length: 0\r\n")
        output.flush()
    }

    fun startChunkedResponse(
        status: Int,
        contentType: String = "application/json; charset=utf-8",
    ) {
        writeHead(status, "Content-Type: $contentType\r\nTransfer-Encoding: chunked\r\n")
        output.flush()
    }

    fun writeChunk(bytes: ByteArray) {
        output.write("${Integer.toHexString(bytes.size)}\r\n".toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.write("\r\n".toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    fun finishChunkedResponse() {
        output.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun writeHead(status: Int, extraHeaders: String) {
        val reason = when (status) {
            200 -> "OK"
            404 -> "Not Found"
            500 -> "Internal Server Error"
            else -> "Status"
        }
        val head = "HTTP/1.1 $status $reason\r\nConnection: close\r\n$extraHeaders\r\n"
        output.write(head.toByteArray(Charsets.US_ASCII))
    }
}

private class MockGkdServer : AutoCloseable {
    data class RecordedRequest(
        val method: String,
        val path: String,
        val body: String,
        val contentType: String?,
    )

    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "mock-gkd-server").apply { isDaemon = true }
    }
    private val recorded = Collections.synchronizedList(mutableListOf<RecordedRequest>())
    private val running = AtomicBoolean(true)

    @Volatile
    var handler: (RecordedRequest, MockHttpExchange) -> Unit = { _, exchange ->
        exchange.respondText(404, "{}")
    }

    init {
        executor.execute { acceptLoop() }
    }

    private fun acceptLoop() {
        while (running.get()) {
            val socket = try {
                serverSocket.accept()
            } catch (_: Exception) {
                break
            }
            executor.execute { handleConnection(socket) }
        }
    }

    private fun handleConnection(socket: Socket) {
        socket.use { client ->
            runCatching {
                client.soTimeout = 10_000
                val input = BufferedInputStream(client.getInputStream())
                val output = BufferedOutputStream(client.getOutputStream())
                val request = readRequest(input) ?: return
                recorded.add(request)
                val exchange = MockHttpExchange(output)
                try {
                    handler(request, exchange)
                    output.flush()
                } catch (_: Throwable) {
                    // 客户端超时/取消后连接中断属于预期场景。
                }
            }
        }
    }

    private fun readRequest(input: BufferedInputStream): RecordedRequest? {
        val requestLine = readLine(input) ?: return null
        val parts = requestLine.split(" ")
        if (parts.size < 2) return null
        val method = parts[0]
        val path = parts[1].substringBefore('?')
        var contentLength = 0
        var contentType: String? = null
        while (true) {
            val header = readLine(input) ?: break
            if (header.isEmpty()) break
            val separator = header.indexOf(':')
            if (separator > 0) {
                val name = header.substring(0, separator).trim().lowercase(Locale.ROOT)
                val value = header.substring(separator + 1).trim()
                when (name) {
                    "content-length" -> contentLength = value.toIntOrNull() ?: 0
                    "content-type" -> contentType = value
                }
            }
        }
        val bodyBytes = ByteArray(contentLength)
        var readTotal = 0
        while (readTotal < contentLength) {
            val count = input.read(bodyBytes, readTotal, contentLength - readTotal)
            if (count < 0) break
            readTotal += count
        }
        return RecordedRequest(
            method = method,
            path = path,
            body = String(bodyBytes, 0, readTotal, Charsets.UTF_8),
            contentType = contentType,
        )
    }

    private fun readLine(input: BufferedInputStream): String? {
        val buffer = ByteArrayOutputStream()
        var sawAny = false
        while (true) {
            val value = input.read()
            if (value < 0) {
                return if (sawAny) buffer.toString(Charsets.UTF_8.name()) else null
            }
            sawAny = true
            if (value == '\n'.code) {
                val raw = buffer.toByteArray()
                val length = if (raw.isNotEmpty() && raw[raw.size - 1] == '\r'.code.toByte()) {
                    raw.size - 1
                } else {
                    raw.size
                }
                return String(raw, 0, length, Charsets.UTF_8)
            }
            buffer.write(value)
        }
    }

    val address: String get() = "127.0.0.1:${serverSocket.localPort}"
    val origin: String get() = "http://$address"

    fun requestsFor(path: String): List<RecordedRequest> =
        synchronized(recorded) { recorded.filter { it.path == path } }

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }
}

private class ScriptedTransport(
    private val fallback: (DeviceHttpRequest) -> DeviceHttpResponse = { request ->
        error("unexpected request ${request.path}")
    },
) : DeviceHttpTransport {
    private val scripted = mutableMapOf<String, ArrayDeque<() -> DeviceHttpResponse>>()
    private val recorded = mutableListOf<DeviceHttpRequest>()

    val requests: List<DeviceHttpRequest> get() = recorded
    var cancelCount: Int = 0
        private set
    var closed: Boolean = false
        private set

    fun enqueue(path: String, handler: () -> DeviceHttpResponse) {
        scripted.getOrPut(path) { ArrayDeque() }.addLast(handler)
    }

    fun enqueueJson(
        path: String,
        body: String,
        status: Int = 200,
        contentType: String? = "application/json; charset=utf-8",
    ) {
        enqueue(path) { DeviceHttpResponse(status, contentType, body.toByteArray(Charsets.UTF_8)) }
    }

    fun enqueueBytes(path: String, bytes: ByteArray, contentType: String) {
        enqueue(path) { DeviceHttpResponse(200, contentType, bytes) }
    }

    fun enqueueError(path: String, message: String) {
        enqueue(path) { throw IOException(message) }
    }

    fun enqueueException(path: String, exception: IOException) {
        enqueue(path) { throw exception }
    }

    fun clearRequests() {
        recorded.clear()
    }

    fun count(path: String): Int = recorded.count { it.path == path }

    override fun execute(request: DeviceHttpRequest): DeviceHttpResponse {
        recorded.add(request)
        val queue = scripted[request.path]
        val handler = if (queue != null && queue.isNotEmpty()) queue.removeFirst() else null
        return handler?.invoke() ?: fallback(request)
    }

    override fun cancelActive() {
        cancelCount += 1
    }

    override fun close() {
        closed = true
    }
}

private fun connectWithScripted(
    transport: ScriptedTransport,
    address: String = "127.0.0.1:8888",
): GkdDeviceService {
    transport.enqueueJson("/api/getServerInfo", serverInfoJson())
    val service = GkdDeviceService(transport = transport, timeouts = FAST_TIMEOUTS)
    service.connect(address)
    return service
}

private fun connectedTo(
    server: MockGkdServer,
    timeouts: DeviceTimeouts = FAST_TIMEOUTS,
): GkdDeviceService {
    server.handler = { request, exchange ->
        if (request.path == "/api/getServerInfo") {
            exchange.respondText(200, serverInfoJson())
        } else {
            exchange.respondText(404, "{}")
        }
    }
    val service = GkdDeviceService(timeouts = timeouts)
    service.connect(server.address)
    return service
}

private fun requestField(request: MockGkdServer.RecordedRequest, key: String): String =
    parseJson(request.body).jsonObject[key]!!.jsonPrimitive.content

class DeviceAddressAndTargetTest {

    @Test
    fun defaultDeviceAddressIsLoopbackPort8888() {
        assertEquals("127.0.0.1:8888", DEFAULT_DEVICE_ADDRESS)
        assertEquals("http://127.0.0.1:8888", normalizeDeviceOrigin(DEFAULT_DEVICE_ADDRESS))
        assertTrue(isLoopbackOrigin(normalizeDeviceOrigin(DEFAULT_DEVICE_ADDRESS)))
    }

    @Test
    fun normalizeDeviceOriginHandlesMissingSchemeDefaultPortsAndPaths() {
        assertEquals("http://127.0.0.1:8888", normalizeDeviceOrigin("127.0.0.1:8888"))
        assertEquals("http://127.0.0.1:8888", normalizeDeviceOrigin("  127.0.0.1:8888  "))
        assertEquals("http://127.0.0.1:8888", normalizeDeviceOrigin("127.0.0.1:8888/api/getSnapshots"))
        assertEquals("http://192.168.1.23:8888", normalizeDeviceOrigin("192.168.1.23:8888/"))
        assertEquals("http://192.168.1.23:8888", normalizeDeviceOrigin("http://192.168.1.23:8888"))
        assertEquals("https://example.com", normalizeDeviceOrigin("https://example.com:443"))
        assertEquals("http://127.0.0.1", normalizeDeviceOrigin("http://127.0.0.1:80"))
        assertEquals("http://localhost:8888", normalizeDeviceOrigin("HTTP://LOCALHOST:8888/api/getSnapshots"))
        assertEquals("http://[::1]:8888", normalizeDeviceOrigin("http://[::1]:8888"))
    }

    @Test
    fun normalizeDeviceOriginRejectsInvalidAddressWithActionableHint() {
        val invalidInputs = listOf(
            "",
            "   ",
            null,
            "ftp://192.168.1.23:8888",
            "ws://127.0.0.1:8888",
            "http://",
            "127.0.0.1:notaport",
            "127.0.0.1:70000",
            "999.168.1.23:8888",
        )
        for (input in invalidInputs) {
            val error = assertThrows(DeviceServiceException::class.java) {
                normalizeDeviceOrigin(input)
            }
            assertEquals("input=$input", DeviceServiceErrorCode.INVALID_ADDRESS, error.error.code)
            assertFalse(error.error.retryable)
            assertTrue(error.error.hint.contains("127.0.0.1:8888"))
            assertTrue(error.error.hint.contains("192.168.1.23:8888"))
        }
    }

    @Test
    fun extractDeviceOriginsParsesMultilineCommaSemicolonTextAndDeduplicates() {
        val pastedText = """
            GKD 服务信息
            GKD 1.13.0 (li.songe.gkd)
            Android 14
            本机地址：http://127.0.0.1:8888
            局域网地址 192.168.1.23:8888；备用 127.0.0.1:8888, https://gkd.example.com:9443
            局域网地址；192.168.1.23:8888
        """.trimIndent()

        assertEquals(
            listOf(
                "http://127.0.0.1:8888",
                "http://192.168.1.23:8888",
                "https://gkd.example.com:9443",
            ),
            extractDeviceOrigins(pastedText),
        )
        assertEquals(
            listOf("http://127.0.0.1:8888"),
            extractDeviceOrigins("'(127.0.0.1:8888)'"),
        )
        assertTrue(extractDeviceOrigins("没有地址的说明文本").isEmpty())
    }

    @Test
    fun isLoopbackOriginDistinguishesLocalAndLanAddresses() {
        assertTrue(isLoopbackOrigin("http://127.0.0.1:8888"))
        assertTrue(isLoopbackOrigin("http://localhost:8888"))
        assertTrue(isLoopbackOrigin("http://[::1]:8888"))
        assertFalse(isLoopbackOrigin("http://192.168.1.23:8888"))
        assertFalse(isLoopbackOrigin("http://10.66.0.10:8888"))
        assertFalse(isLoopbackOrigin(""))
    }

    @Test
    fun validateSupportedGkdAppAcceptsOfficialGkd1130AndPrereleases() {
        val versions = listOf(
            "1.13.0",
            "1.13.1-beta.1",
            "1.13.0-alpha2",
            "1.13.0-rc.1",
            "1.13.0-preview.1",
            "v1.13.0",
            "1.14.0",
            "2.0.0",
        )
        for (version in versions) {
            val app = SnapshotAppInfo(id = "li.songe.gkd", versionName = version)
            assertTrue("version=$version", isSupportedGkdApp(app))
            validateSupportedGkdApp(app)
        }
    }

    @Test
    fun validateSupportedGkdAppRejectsOldOrUnparsableVersionWithUpgradeHint() {
        for (version in listOf("1.12.9", "1.13", "not-a-version", null, "")) {
            val app = SnapshotAppInfo(id = "li.songe.gkd", versionName = version)
            assertFalse("version=$version", isSupportedGkdApp(app))
            val error = assertThrows(DeviceServiceException::class.java) {
                validateSupportedGkdApp(app)
            }
            assertEquals(
                "version=$version",
                DeviceServiceErrorCode.GKD_VERSION_UNSUPPORTED,
                error.error.code,
            )
            assertFalse(error.error.retryable)
            assertTrue(error.error.hint.contains("1.13.0"))
        }

        val oldError = assertThrows(DeviceServiceException::class.java) {
            validateSupportedGkdApp(SnapshotAppInfo(id = "li.songe.gkd", versionName = "1.12.9"))
        }
        assertTrue(oldError.error.message.contains("1.12.9"))
    }

    @Test
    fun validateSupportedGkdAppRejectsNonOfficialPackageWithPackageHint() {
        val error = assertThrows(DeviceServiceException::class.java) {
            validateSupportedGkdApp(
                SnapshotAppInfo(id = "li.songe.gkd.debug", versionName = "1.13.0"),
            )
        }
        assertEquals(DeviceServiceErrorCode.GKD_PACKAGE_UNSUPPORTED, error.error.code)
        assertFalse(error.error.retryable)
        assertTrue(error.error.hint.contains("li.songe.gkd"))
        assertTrue(error.error.message.contains("li.songe.gkd.debug"))
        assertTrue(error.error.message.contains("1.13.0"))

        val missing = assertThrows(DeviceServiceException::class.java) {
            validateSupportedGkdApp(null)
        }
        assertEquals(DeviceServiceErrorCode.GKD_PACKAGE_UNSUPPORTED, missing.error.code)
    }

    @Test
    fun detectScreenshotMimeTypeRecognizesPngAndWebpAndRejectsInvalidBytes() {
        assertEquals("image/png", detectScreenshotMimeType(pngBytes()))
        assertEquals("image/webp", detectScreenshotMimeType(webpBytes()))

        val invalid = listOf(
            ByteArray(0),
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()),
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
            "RIFF".toByteArray(Charsets.US_ASCII),
            "RIFF1234WEB".toByteArray(Charsets.US_ASCII),
        )
        for (bytes in invalid) {
            val error = assertThrows(DeviceServiceException::class.java) {
                detectScreenshotMimeType(bytes)
            }
            assertEquals(DeviceServiceErrorCode.INVALID_RESPONSE, error.error.code)
            assertTrue(error.error.retryable)
            assertTrue(error.error.hint.contains("GKD"))
        }
    }

    @Test
    fun deduplicateGroupNamesAdvancesSequencesAndFallsBackForBlankNames() {
        val deduplicated = deduplicateGroupNames(
            groupNames = listOf("我的规则", "我的规则", "我的规则"),
            existingNames = listOf("我的规则", "我的规则 (2)"),
        )
        assertEquals(
            listOf("我的规则 (3)", "我的规则 (4)", "我的规则 (5)"),
            deduplicated.names,
        )
        assertEquals(
            listOf(
                RenamedRuleGroup("我的规则", "我的规则 (3)"),
                RenamedRuleGroup("我的规则", "我的规则 (4)"),
                RenamedRuleGroup("我的规则", "我的规则 (5)"),
            ),
            deduplicated.renamedGroups,
        )

        val blanks = deduplicateGroupNames(
            groupNames = listOf("", "  "),
            existingNames = emptyList(),
        )
        assertEquals(listOf("自动生成规则", "自动生成规则 (2)"), blanks.names)
        assertEquals(
            listOf(RenamedRuleGroup("自动生成规则", "自动生成规则 (2)")),
            blanks.renamedGroups,
        )
    }

    @Test
    fun deduplicateGroupNamesTrimsExistingNamesAndSkipsUsedSuffixes() {
        val deduplicated = deduplicateGroupNames(
            groupNames = listOf("名称", "名称"),
            existingNames = listOf(" 名称 (2) "),
        )
        assertEquals(listOf("名称", "名称 (3)"), deduplicated.names)
        assertEquals(
            listOf(RenamedRuleGroup("名称", "名称 (3)")),
            deduplicated.renamedGroups,
        )

        val stripped = deduplicateGroupNames(
            groupNames = listOf("名称 (2)"),
            existingNames = listOf("名称 (2)"),
        )
        assertEquals(listOf("名称 (3)"), stripped.names)
        assertEquals(
            listOf(RenamedRuleGroup("名称 (2)", "名称 (3)")),
            stripped.renamedGroups,
        )
    }

    @Test
    fun deviceServiceErrorCodeCoversContractTenCategories() {
        assertEquals(
            listOf(
                "INVALID_ADDRESS",
                "CONNECTION_REFUSED",
                "UNREACHABLE_OR_NO_ROUTE",
                "TIMEOUT",
                "GKD_PACKAGE_UNSUPPORTED",
                "GKD_VERSION_UNSUPPORTED",
                "HTTP_STATUS_ERROR",
                "RPC_ERROR",
                "INCOMPLETE_APPEND_RESULT",
                "INVALID_RESPONSE",
            ),
            DeviceServiceErrorCode.values().map { it.name },
        )
    }
}

class GkdDeviceServiceTest {

    @Test
    fun defaultTimeoutsMatchContractTable() {
        val timeouts = DeviceTimeouts()
        assertEquals(3_000, timeouts.handshakeConnectMs)
        assertEquals(5_000, timeouts.handshakeReadMs)
        assertEquals(5_000, timeouts.standardConnectMs)
        assertEquals(8_000, timeouts.standardReadMs)
        assertEquals(5_000, timeouts.screenshotConnectMs)
        assertEquals(15_000, timeouts.screenshotReadMs)
        assertEquals(1_500, timeouts.watchdogGraceMs)
    }

    @Test
    fun layeredTimeoutsArePassedToTransport() {
        val transport = ScriptedTransport()
        transport.enqueueJson("/api/getServerInfo", serverInfoJson())
        val service = GkdDeviceService(transport = transport)
        service.connect("127.0.0.1:8888")

        transport.enqueueJson("/api/getSnapshots", "[]")
        service.getSnapshots()

        transport.enqueueBytes("/api/getScreenshot", pngBytes(), "image/png")
        service.getScreenshot(1)

        val handshake = transport.requests.first { it.path == "/api/getServerInfo" }
        assertEquals(3_000, handshake.connectTimeoutMs)
        assertEquals(5_000, handshake.readTimeoutMs)
        assertEquals(6_500, handshake.watchdogTimeoutMs)

        val standard = transport.requests.first { it.path == "/api/getSnapshots" }
        assertEquals(5_000, standard.connectTimeoutMs)
        assertEquals(8_000, standard.readTimeoutMs)
        assertEquals(9_500, standard.watchdogTimeoutMs)

        val screenshot = transport.requests.first { it.path == "/api/getScreenshot" }
        assertEquals(5_000, screenshot.connectTimeoutMs)
        assertEquals(15_000, screenshot.readTimeoutMs)
        assertEquals(16_500, screenshot.watchdogTimeoutMs)
    }

    @Test
    fun connectSendsHandshakePostsJsonAndValidatesOfficialGkd() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            val info = service.serverInfo
            assertNotNull(info)
            assertEquals("li.songe.gkd", info!!.gkdAppInfo.id)
            assertEquals("1.13.0", info.gkdAppInfo.versionName)
            assertEquals("OnePlus", info.device.manufacturer)
            assertEquals("PKG110", info.device.model)
            assertEquals("14", info.device.release)
            assertEquals(server.origin, service.origin)

            val request = server.requestsFor("/api/getServerInfo").single()
            assertEquals("POST", request.method)
            assertTrue(request.contentType.orEmpty().startsWith("application/json"))
            assertEquals(JsonObject(emptyMap()), parseJson(request.body))
        }
    }

    @Test
    fun connectRetriesOnceAfterTransientAbort() {
        val transport = ScriptedTransport()
        transport.enqueueError("/api/getServerInfo", "Software caused connection abort")
        transport.enqueueJson("/api/getServerInfo", serverInfoJson())
        val service = GkdDeviceService(transport = transport, timeouts = FAST_TIMEOUTS)

        val info = service.connect("127.0.0.1:8888")

        assertEquals("li.songe.gkd", info.gkdAppInfo.id)
        assertEquals(2, transport.count("/api/getServerInfo"))
    }

    @Test
    fun connectRejectsUnsupportedPackageAndOldVersionWithTargetOrigin() {
        val cases = listOf(
            Triple("com.example.clone", "1.13.0", DeviceServiceErrorCode.GKD_PACKAGE_UNSUPPORTED),
            Triple("li.songe.gkd", "1.12.9", DeviceServiceErrorCode.GKD_VERSION_UNSUPPORTED),
        )
        for ((packageId, versionName, expectedCode) in cases) {
            MockGkdServer().use { server ->
                server.handler = { _, exchange ->
                    exchange.respondText(200, serverInfoJson(packageId, versionName))
                }
                val service = GkdDeviceService(timeouts = FAST_TIMEOUTS)
                val error = assertThrows(DeviceServiceException::class.java) {
                    service.connect(server.address)
                }
                assertEquals(expectedCode, error.error.code)
                assertEquals(server.origin, error.error.targetOrigin)
                assertFalse(error.error.retryable)
                assertTrue(error.error.hint.isNotBlank())
                assertNull(service.origin)
                assertNull(service.serverInfo)
            }
        }
    }

    @Test
    fun connectReportsRpcErrorReturnedWithHttp200() {
        MockGkdServer().use { server ->
            server.handler = { _, exchange ->
                exchange.respondText(
                    200,
                    """{"code":"BOOTING","message":"GKD 服务正在启动","__error":true}""",
                )
            }
            val service = GkdDeviceService(timeouts = FAST_TIMEOUTS)
            val error = assertThrows(DeviceServiceException::class.java) {
                service.connect(server.address)
            }
            assertEquals(DeviceServiceErrorCode.RPC_ERROR, error.error.code)
            assertEquals("BOOTING", error.error.rpcCode)
            assertTrue(error.error.message.contains("GKD 服务正在启动"))
            assertEquals(server.origin, error.error.targetOrigin)
            assertNull(error.error.httpStatus)
        }
    }

    @Test
    fun connectReportsMalformedResponseAsInvalidResponse() {
        MockGkdServer().use { server ->
            server.handler = { _, exchange ->
                exchange.respondText(200, "not-json", "application/json; charset=utf-8")
            }
            val service = GkdDeviceService(timeouts = FAST_TIMEOUTS)
            val error = assertThrows(DeviceServiceException::class.java) {
                service.connect(server.address)
            }
            assertEquals(DeviceServiceErrorCode.INVALID_RESPONSE, error.error.code)
            assertTrue(error.error.retryable)
            assertTrue(error.error.hint.contains("GKD"))
            assertEquals(server.origin, error.error.targetOrigin)
        }
    }

    @Test
    fun connectionRefusedLoopbackUsesLocalHint() {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val service = GkdDeviceService(timeouts = FAST_TIMEOUTS)

        val error = assertThrows(DeviceServiceException::class.java) {
            service.connect("127.0.0.1:$port")
        }

        assertEquals(DeviceServiceErrorCode.CONNECTION_REFUSED, error.error.code)
        assertTrue(error.error.retryable)
        assertEquals(DeviceServiceHints.CONNECTION_REFUSED_LOOPBACK, error.error.hint)
        assertTrue(error.error.hint.contains("请先打开 GKD"))
        assertEquals("http://127.0.0.1:$port", error.error.targetOrigin)
    }

    @Test
    fun connectionRefusedLanUsesLanHint() {
        val transport = ScriptedTransport()
        transport.enqueueException("/api/getServerInfo", ConnectException("Connection refused"))
        val service = GkdDeviceService(transport = transport, timeouts = FAST_TIMEOUTS)

        val error = assertThrows(DeviceServiceException::class.java) {
            service.connect("192.168.1.23:8888")
        }

        assertEquals(DeviceServiceErrorCode.CONNECTION_REFUSED, error.error.code)
        assertTrue(error.error.retryable)
        assertEquals(DeviceServiceHints.CONNECTION_REFUSED_LAN, error.error.hint)
        assertTrue(error.error.hint.contains("目标手机"))
        assertEquals("http://192.168.1.23:8888", error.error.targetOrigin)
        assertEquals(1, transport.count("/api/getServerInfo"))
    }

    @Test
    fun unreachableHostUsesSameWifiHint() {
        val transport = ScriptedTransport()
        transport.enqueueException("/api/getServerInfo", UnknownHostException("gkd-phone.local"))
        val service = GkdDeviceService(transport = transport, timeouts = FAST_TIMEOUTS)

        val error = assertThrows(DeviceServiceException::class.java) {
            service.connect("gkd-phone.local:8888")
        }

        assertEquals(DeviceServiceErrorCode.UNREACHABLE_OR_NO_ROUTE, error.error.code)
        assertTrue(error.error.retryable)
        assertTrue(error.error.hint.contains("同一 Wi-Fi"))
        assertEquals("http://gkd-phone.local:8888", error.error.targetOrigin)
    }

    @Test
    fun getSnapshotsFiltersInvalidIdsAndSortsDescending() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { _, exchange ->
                exchange.respondText(
                    200,
                    """
                    [
                      {"id":100,"appId":"com.a","appName":"A","activityId":"com.a.Main","screenWidth":1080,"screenHeight":2400,"isLandscape":false,"appInfo":{"id":"com.a","name":"A","versionCode":7}},
                      {"id":300,"appId":"com.b","appName":"B","activityId":null,"screenWidth":1080,"screenHeight":2400,"isLandscape":false},
                      {"id":200,"appId":"com.c","appName":"C","activityId":"com.c.Main","screenWidth":720,"screenHeight":1280,"isLandscape":true},
                      {"appId":"com.missing-id","appName":"NoId"},
                      {"id":"400","appId":"com.string-id"},
                      {"id":null,"appId":"com.null-id"},
                      {"id":200.5,"appId":"com.float-id"},
                      "not-an-object",
                      null
                    ]
                    """.trimIndent(),
                )
            }

            val snapshots = service.getSnapshots()

            assertEquals(listOf(300L, 200L, 100L), snapshots.map { it.id })
            val newest = snapshots[0]
            assertEquals("com.b", newest.appId)
            assertEquals("B", newest.appName)
            assertNull(newest.activityId)
            assertEquals(1080, newest.screenWidth)
            assertEquals(2400, newest.screenHeight)
            assertFalse(newest.isLandscape)

            val middle = snapshots[1]
            assertEquals("com.c", middle.appId)
            assertEquals("com.c.Main", middle.activityId)
            assertTrue(middle.isLandscape)
            assertNull(middle.appInfo)

            val oldest = snapshots[2]
            assertEquals("com.a", oldest.appId)
            assertEquals("com.a", oldest.appInfo?.id)
            assertEquals("A", oldest.appInfo?.name)
            assertEquals(7L, oldest.appInfo?.versionCode)

            val request = server.requestsFor("/api/getSnapshots").single()
            assertEquals("POST", request.method)
            assertEquals(JsonObject(emptyMap()), parseJson(request.body))
        }
    }

    @Test
    fun getSnapshotsRejectsNonArrayResponse() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { _, exchange ->
                exchange.respondText(200, """{"ok":true}""")
            }
            val error = assertThrows(DeviceServiceException::class.java) {
                service.getSnapshots()
            }
            assertEquals(DeviceServiceErrorCode.INVALID_RESPONSE, error.error.code)
            assertEquals(server.origin, error.error.targetOrigin)
        }
    }

    @Test
    fun getSnapshotJsonReturnsRawSnapshotWithNullActivity() {
        val snapshotJson =
            """{"id":123,"appId":"com.demo","activityId":null,"screenWidth":1080,"screenHeight":2400,"isLandscape":false,"nodes":[]}"""
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { _, exchange -> exchange.respondText(200, snapshotJson) }

            val text = service.getSnapshotJson(123)

            assertEquals(snapshotJson, text)
            val parsed = parseJson(text).jsonObject
            assertEquals("123", parsed["id"]!!.jsonPrimitive.content)
            assertEquals("com.demo", parsed["appId"]!!.jsonPrimitive.content)
            assertEquals(JsonNull, parsed["activityId"])

            val requests = server.requestsFor("/api/getSnapshot")
            assertEquals(1, requests.size)
            assertEquals("123", requestField(requests[0], "id"))
        }
    }

    @Test
    fun getScreenshotReadsPngAndWebpBinary() {
        val png = pngBytes()
        val webp = webpBytes()
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { request, exchange ->
                when (requestField(request, "id")) {
                    "1" -> exchange.respondBytes(200, png, "image/png")
                    "2" -> exchange.respondBytes(200, webp, "image/webp")
                    else -> exchange.respondText(404, "{}")
                }
            }

            val pngShot = service.getScreenshot(1)
            assertEquals("image/png", pngShot.mimeType)
            assertArrayEquals(png, pngShot.bytes)

            val webpShot = service.getScreenshot(2)
            assertEquals("image/webp", webpShot.mimeType)
            assertArrayEquals(webp, webpShot.bytes)

            val requests = server.requestsFor("/api/getScreenshot")
            assertEquals(2, requests.size)
            assertEquals("1", requestField(requests[0], "id"))
            assertEquals("2", requestField(requests[1], "id"))
        }
    }

    @Test
    fun getScreenshotWithUnexpectedJsonThrowsRpcError() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { request, exchange ->
                when (requestField(request, "id")) {
                    "3" -> exchange.respondText(
                        200,
                        """{"code":"SNAPSHOT_NOT_FOUND","message":"快照不存在","__error":true}""",
                    )
                    "4" -> exchange.respondText(200, """{"ok":true}""")
                    "5" -> exchange.respondText(200, """{"code":"X","message":"业务失败"}""")
                    "6" -> exchange.respondText(
                        200,
                        """{"code":"E","message":"快照已删除","__error":true}""",
                        "text/plain; charset=utf-8",
                    )
                    else -> exchange.respondText(404, "{}")
                }
            }

            val rpcError = assertThrows(DeviceServiceException::class.java) {
                service.getScreenshot(3)
            }
            assertEquals(DeviceServiceErrorCode.RPC_ERROR, rpcError.error.code)
            assertEquals("SNAPSHOT_NOT_FOUND", rpcError.error.rpcCode)
            assertTrue(rpcError.error.message.contains("快照不存在"))
            assertEquals(server.origin, rpcError.error.targetOrigin)

            val notImage = assertThrows(DeviceServiceException::class.java) {
                service.getScreenshot(4)
            }
            assertEquals(DeviceServiceErrorCode.INVALID_RESPONSE, notImage.error.code)
            assertEquals(server.origin, notImage.error.targetOrigin)

            val codeMessageOnly = assertThrows(DeviceServiceException::class.java) {
                service.getScreenshot(5)
            }
            assertEquals(DeviceServiceErrorCode.RPC_ERROR, codeMessageOnly.error.code)
            assertEquals("X", codeMessageOnly.error.rpcCode)

            val missingContentType = assertThrows(DeviceServiceException::class.java) {
                service.getScreenshot(6)
            }
            assertEquals(DeviceServiceErrorCode.RPC_ERROR, missingContentType.error.code)
            assertEquals("E", missingContentType.error.rpcCode)
            assertTrue(missingContentType.error.message.contains("快照已删除"))
        }
    }

    @Test
    fun getScreenshotRejectsEmptyOrUnknownBytes() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { request, exchange ->
                when (requestField(request, "id")) {
                    "5" -> exchange.respondEmpty(200)
                    "6" -> exchange.respondBytes(
                        200,
                        byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12),
                        "image/png",
                    )
                    "7" -> exchange.respondBytes(
                        200,
                        "RIFF".toByteArray(Charsets.US_ASCII),
                        "image/webp",
                    )
                    else -> exchange.respondText(404, "{}")
                }
            }

            val empty = assertThrows(DeviceServiceException::class.java) {
                service.getScreenshot(5)
            }
            assertEquals(DeviceServiceErrorCode.INVALID_RESPONSE, empty.error.code)
            assertTrue(empty.error.message.contains("空"))
            assertEquals(server.origin, empty.error.targetOrigin)

            val garbage = assertThrows(DeviceServiceException::class.java) {
                service.getScreenshot(6)
            }
            assertEquals(DeviceServiceErrorCode.INVALID_RESPONSE, garbage.error.code)
            assertTrue(garbage.error.message.contains("PNG 或 WebP"))

            val truncated = assertThrows(DeviceServiceException::class.java) {
                service.getScreenshot(7)
            }
            assertEquals(DeviceServiceErrorCode.INVALID_RESPONSE, truncated.error.code)
        }
    }

    @Test
    fun http200JsonRpcErrorIsParsedForReadAndWriteEndpoints() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { _, exchange ->
                exchange.respondText(
                    200,
                    """{"code":500,"message":"服务器忙","__error":true}""",
                )
            }

            val readError = assertThrows(DeviceServiceException::class.java) {
                service.getSnapshots()
            }
            assertEquals(DeviceServiceErrorCode.RPC_ERROR, readError.error.code)
            assertEquals("500", readError.error.rpcCode)
            assertTrue(readError.error.message.contains("服务器忙"))
            assertEquals(server.origin, readError.error.targetOrigin)
            assertNull(readError.error.httpStatus)

            assertEquals(
                DeviceServiceErrorCode.RPC_ERROR,
                assertThrows(DeviceServiceException::class.java) { service.getSnapshotJson(1) }.error.code,
            )
            assertEquals(
                DeviceServiceErrorCode.RPC_ERROR,
                assertThrows(DeviceServiceException::class.java) { service.deleteSnapshot(1) }.error.code,
            )
            assertEquals(
                DeviceServiceErrorCode.RPC_ERROR,
                assertThrows(DeviceServiceException::class.java) { service.captureSnapshotJson() }.error.code,
            )
            assertEquals(
                DeviceServiceErrorCode.RPC_ERROR,
                assertThrows(DeviceServiceException::class.java) { service.getLocalGroupNames("com.demo") }.error.code,
            )
            assertEquals(
                DeviceServiceErrorCode.RPC_ERROR,
                assertThrows(DeviceServiceException::class.java) {
                    service.appendLocalRulesRaw("com.demo", 1, listOf(1), groupJson("规则组", 1).toString())
                }.error.code,
            )
            assertEquals(1, server.requestsFor("/api/appendRules").size)

            // 只有 code + message、没有 __error 标记同样按 RPC 错误处理。
            server.handler = { _, exchange ->
                exchange.respondText(200, """{"code":"BAD_REQUEST","message":"参数错误"}""")
            }
            val secondError = assertThrows(DeviceServiceException::class.java) {
                service.getSnapshots()
            }
            assertEquals(DeviceServiceErrorCode.RPC_ERROR, secondError.error.code)
            assertEquals("BAD_REQUEST", secondError.error.rpcCode)
            assertEquals("参数错误", secondError.error.message)
        }
    }

    @Test
    fun httpNon2xxThrowsHttpStatusErrorWithStatusAndHint() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { _, exchange ->
                exchange.respondText(500, """{"message":"boom"}""")
            }

            val error = assertThrows(DeviceServiceException::class.java) {
                service.getSnapshots()
            }

            assertEquals(DeviceServiceErrorCode.HTTP_STATUS_ERROR, error.error.code)
            assertEquals(500, error.error.httpStatus)
            assertTrue(error.error.retryable)
            assertTrue(error.error.message.contains("getSnapshots"))
            assertTrue(error.error.message.contains("500"))
            assertEquals(DeviceServiceHints.HTTP_STATUS_ERROR, error.error.hint)
            assertEquals(server.origin, error.error.targetOrigin)
        }
    }

    @Test
    fun malformedJsonResponseThrowsInvalidResponse() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { _, exchange ->
                exchange.respondText(200, "not-json")
            }
            val error = assertThrows(DeviceServiceException::class.java) {
                service.getSnapshots()
            }
            assertEquals(DeviceServiceErrorCode.INVALID_RESPONSE, error.error.code)
            assertTrue(error.error.retryable)
            assertTrue(error.error.message.contains("getSnapshots"))
            assertTrue(error.error.hint.contains("GKD"))
            assertEquals(server.origin, error.error.targetOrigin)
        }
    }

    @Test
    fun deleteSnapshotTreatsSnapshotNotFoundAsIdempotentSuccess() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { request, exchange ->
                when (requestField(request, "id")) {
                    "42" -> exchange.respondText(
                        200,
                        """{"code":"SNAPSHOT_NOT_FOUND","message":"快照不存在或已删除","__error":true}""",
                    )
                    "43" -> exchange.respondText(
                        200,
                        """{"code":"ERROR","message":"SnapshotMissingOrDeleted"}""",
                    )
                    "44" -> exchange.respondEmpty(200)
                    "45" -> exchange.respondText(
                        200,
                        """{"code":"INTERNAL","message":"数据库写入失败","__error":true}""",
                    )
                    "46" -> exchange.respondText(200, """{"ok":true}""")
                    else -> exchange.respondText(404, "{}")
                }
            }

            service.deleteSnapshot(42)
            service.deleteSnapshot(43)
            service.deleteSnapshot(44)
            service.deleteSnapshot(46)

            val error = assertThrows(DeviceServiceException::class.java) {
                service.deleteSnapshot(45)
            }
            assertEquals(DeviceServiceErrorCode.RPC_ERROR, error.error.code)
            assertEquals("INTERNAL", error.error.rpcCode)
            assertTrue(error.error.message.contains("数据库写入失败"))

            val requests = server.requestsFor("/api/deleteSnapshot")
            assertEquals(5, requests.size)
            assertEquals("42", requestField(requests[0], "id"))
            assertEquals("POST", requests[0].method)
        }
    }

    @Test
    fun updateSubscriptionJsonSendsRawBodyAndValidatesDraftStructure() {
        val draft = """
            {"id":0,"name":"GKD Rule Studio 测试订阅","version":1,"author":"local","apps":[
              {"id":"com.demo","name":"Demo","groups":[
                {"key":0,"name":"规则组","rules":[{"key":0,"matches":["text=确定"]}]}
              ]}
            ]}
        """.trimIndent()

        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { _, exchange ->
                exchange.respondText(200, """{"ok":true}""")
            }

            service.updateSubscriptionJson(draft)

            val request = server.requestsFor("/api/updateSubscription").single()
            assertEquals("POST", request.method)
            assertEquals(parseJson(draft), parseJson(request.body))
            assertTrue(request.contentType.orEmpty().startsWith("application/json"))

            val invalidPayloads = listOf(
                "{not-json",
                "[]",
                """{"id":0,"apps":"bad"}""",
                """{"apps":[{"id":"com.demo","groups":[{"rules":"oops"}]}]}""",
                """{"apps":[{"id":123,"groups":[]}]}""",
            )
            for (payload in invalidPayloads) {
                val error = assertThrows(DeviceServiceException::class.java) {
                    service.updateSubscriptionJson(payload)
                }
                assertEquals("payload=$payload", DeviceServiceErrorCode.INVALID_RESPONSE, error.error.code)
            }
            assertEquals(1, server.requestsFor("/api/updateSubscription").size)

            server.handler = { _, exchange ->
                exchange.respondText(500, "server error")
            }
            val httpError = assertThrows(DeviceServiceException::class.java) {
                service.updateSubscriptionJson(draft)
            }
            assertEquals(DeviceServiceErrorCode.HTTP_STATUS_ERROR, httpError.error.code)
            assertEquals(500, httpError.error.httpStatus)
        }
    }

    @Test
    fun getLocalGroupNamesExtractsTrimmedNamesForTargetApp() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { _, exchange ->
                exchange.respondText(
                    200,
                    """
                    {"subscription":{"apps":[
                      {"id":"com.other","groups":[{"name":"其他规则"}]},
                      {"id":"com.demo","groups":[
                        {"name":" 规则 A "},
                        {"name":"规则 B"},
                        {"name":""},
                        {"name":123},
                        null
                      ]}
                    ]}}
                    """.trimIndent(),
                )
            }

            assertEquals(listOf("规则 A", "规则 B"), service.getLocalGroupNames("com.demo"))
            assertEquals(emptyList<String>(), service.getLocalGroupNames("com.unknown"))
            assertTrue(service.getLocalGroupNames("   ").isEmpty())

            val requests = server.requestsFor("/api/getRules")
            assertEquals(2, requests.size)
            val body = parseJson(requests[0].body).jsonObject
            assertEquals("-2", body["subsId"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun appendLocalRulesRawSendsContractPayloadAndValidatesGroupShape() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            val sourceForSingle = groupJson("规则组", 2)
            server.handler = { request, exchange ->
                val body = parseJson(request.body).jsonObject
                val sourceText = body["source"]!!.jsonPrimitive.content
                val sourceElement = parseJson(sourceText)
                val groups: List<JsonObject> = if (sourceElement is JsonObject) {
                    val nested = sourceElement["groups"] as? JsonArray
                    if (nested != null) nested.map { it.jsonObject } else listOf(sourceElement)
                } else {
                    emptyList()
                }
                assertEquals("-2", body["subsId"]!!.jsonPrimitive.content)
                assertEquals("2", body["groupType"]!!.jsonPrimitive.content)
                assertEquals("com.demo", body["appId"]!!.jsonPrimitive.content)
                val result = buildJsonArray {
                    groups.forEachIndexed { index, group ->
                        val ruleCount = (group["rules"] as JsonArray).size
                        add(buildJsonObject {
                            put("key", index + 10)
                            put("name", group["name"]!!.jsonPrimitive.content)
                            putJsonArray("rules") {
                                repeat(ruleCount) { add(buildJsonObject { put("key", it) }) }
                            }
                        })
                    }
                }
                exchange.respondText(200, result.toString())
            }

            val singleResult = service.appendLocalRulesRaw(
                appId = "com.demo",
                groupCount = 1,
                expectedRuleCounts = listOf(2),
                sourceJson = sourceForSingle.toString(),
            )
            assertTrue(singleResult.ok)
            assertEquals("append", singleResult.action)
            assertEquals("com.demo", singleResult.appId)
            assertEquals(1, singleResult.addedGroups)
            assertEquals(2, singleResult.addedRules)
            assertEquals(0, singleResult.skippedDuplicates)

            val multiSource = buildJsonObject {
                put("id", "com.demo")
                put("name", "Demo")
                putJsonArray("groups") {
                    add(groupJson("组一", 1, key = 0))
                    add(groupJson("组二", 3, key = 1))
                }
            }.toString()
            val multiResult = service.appendLocalRulesRaw(
                appId = "com.demo",
                groupCount = 2,
                expectedRuleCounts = listOf(1, 3),
                sourceJson = multiSource,
            )
            assertEquals(2, multiResult.addedGroups)
            assertEquals(4, multiResult.addedRules)

            val firstRequest = server.requestsFor("/api/appendRules")[0]
            assertEquals(
                sourceForSingle,
                parseJson(parseJson(firstRequest.body).jsonObject["source"]!!.jsonPrimitive.content),
            )
        }
    }

    @Test
    fun appendLocalRulesRawRejectsIncompleteResultShape() {
        data class Case(
            val groupCount: Int,
            val expectedRuleCounts: List<Int>,
            val responseBody: String,
        )

        val cases = listOf(
            Case(2, listOf(1, 1), """[{"key":1,"rules":[{}]}]"""),
            Case(1, listOf(1), """[{"key":1.5,"rules":[{}]}]"""),
            Case(1, listOf(1), """[{"key":"1","rules":[{}]}]"""),
            Case(1, listOf(1), """[{"rules":[{}]}]"""),
            Case(1, listOf(2), """[{"key":1,"rules":[{}]}]"""),
            Case(1, listOf(1), """{"ok":true}"""),
            Case(1, listOf(1), """[{"key":1}]"""),
        )

        for (case in cases) {
            MockGkdServer().use { server ->
                val service = connectedTo(server)
                server.handler = { _, exchange ->
                    exchange.respondText(200, case.responseBody)
                }

                val error = assertThrows(DeviceServiceException::class.java) {
                    service.appendLocalRulesRaw(
                        appId = "com.demo",
                        groupCount = case.groupCount,
                        expectedRuleCounts = case.expectedRuleCounts,
                        sourceJson = groupJson("规则组", case.expectedRuleCounts.first()).toString(),
                    )
                }

                assertEquals(case.responseBody, DeviceServiceErrorCode.INCOMPLETE_APPEND_RESULT, error.error.code)
                assertFalse(error.error.retryable)
                assertTrue(error.error.hint.contains("避免重复导入"))
                assertTrue(error.error.message.contains("导入结果不完整"))
                assertEquals(server.origin, error.error.targetOrigin)
                assertEquals(1, server.requestsFor("/api/appendRules").size)
            }
        }

        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { _, exchange ->
                exchange.respondText(200, "not-json")
            }
            val malformed = assertThrows(DeviceServiceException::class.java) {
                service.appendLocalRulesRaw("com.demo", 1, listOf(1), groupJson("规则组", 1).toString())
            }
            assertEquals(DeviceServiceErrorCode.INVALID_RESPONSE, malformed.error.code)
            assertEquals(1, server.requestsFor("/api/appendRules").size)
        }
    }

    @Test
    fun appendRulesNeverRetriesOnTransientNetworkDrop() {
        for (message in listOf("Connection reset", "Software caused connection abort", "Broken pipe")) {
            val transport = ScriptedTransport()
            val service = connectWithScripted(transport, "192.168.1.23:8888")
            transport.clearRequests()
            transport.enqueueError("/api/appendRules", message)

            val error = assertThrows(DeviceServiceException::class.java) {
                service.appendLocalRulesRaw(
                    appId = "com.demo",
                    groupCount = 1,
                    expectedRuleCounts = listOf(1),
                    sourceJson = groupJson("规则组", 1).toString(),
                )
            }

            assertEquals("message=$message", DeviceServiceErrorCode.UNREACHABLE_OR_NO_ROUTE, error.error.code)
            assertEquals("message=$message", 1, transport.count("/api/appendRules"))
        }
    }

    @Test
    fun captureSnapshotNeverRetriesAndReturnsSnapshotJson() {
        val snapshotJson =
            """{"id":99,"appId":"com.demo","activityId":null,"screenWidth":1,"screenHeight":2,"isLandscape":false,"nodes":[]}"""
        val transport = ScriptedTransport()
        val service = connectWithScripted(transport, "192.168.1.23:8888")
        transport.enqueueJson("/api/captureSnapshot", snapshotJson)

        val text = service.captureSnapshotJson()
        assertEquals("99", parseJson(text).jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(1, transport.count("/api/captureSnapshot"))

        transport.clearRequests()
        transport.enqueueError("/api/captureSnapshot", "Connection reset")
        val error = assertThrows(DeviceServiceException::class.java) {
            service.captureSnapshotJson()
        }
        assertEquals(DeviceServiceErrorCode.UNREACHABLE_OR_NO_ROUTE, error.error.code)
        assertEquals(1, transport.count("/api/captureSnapshot"))
    }

    @Test
    fun readOnlyRequestRetriesOnceAfterTransientAbort() {
        val transport = ScriptedTransport()
        val service = connectWithScripted(transport)
        transport.enqueueError("/api/getSnapshots", "Software caused connection abort")
        transport.enqueueJson("/api/getSnapshots", """[{"id":7,"appId":"com.demo","appName":"Demo"}]""")

        val snapshots = service.getSnapshots()

        assertEquals(1, snapshots.size)
        assertEquals(7L, snapshots.single().id)
        assertEquals(2, transport.count("/api/getSnapshots"))

        transport.enqueueError("/api/getScreenshot", "Connection reset")
        transport.enqueueBytes("/api/getScreenshot", pngBytes(), "image/png")
        val screenshot = service.getScreenshot(7)
        assertEquals("image/png", screenshot.mimeType)
        assertEquals(2, transport.count("/api/getScreenshot"))
    }

    @Test
    fun readOnlyRequestStopsAfterOneRetryWhenAbortPersists() {
        val transport = ScriptedTransport()
        val service = connectWithScripted(transport)
        transport.enqueueError("/api/getSnapshots", "Connection reset")
        transport.enqueueError("/api/getSnapshots", "Connection reset")

        val error = assertThrows(DeviceServiceException::class.java) {
            service.getSnapshots()
        }

        assertEquals(DeviceServiceErrorCode.UNREACHABLE_OR_NO_ROUTE, error.error.code)
        assertEquals(2, transport.count("/api/getSnapshots"))
    }

    @Test
    fun deleteAndUpdateSubscriptionRetryOnceAfterTransientAbort() {
        val transport = ScriptedTransport()
        val service = connectWithScripted(transport)

        transport.enqueueError("/api/deleteSnapshot", "Connection reset")
        transport.enqueueJson("/api/deleteSnapshot", "{}")
        service.deleteSnapshot(1)
        assertEquals(2, transport.count("/api/deleteSnapshot"))

        val draft = """{"id":0,"name":"测试订阅","version":1,"author":"local","apps":[]}"""
        transport.enqueueError("/api/updateSubscription", "Broken pipe")
        transport.enqueueJson("/api/updateSubscription", """{"ok":true}""")
        service.updateSubscriptionJson(draft)
        assertEquals(2, transport.count("/api/updateSubscription"))
    }

    @Test
    fun appendWithUniqueNamesPreflightRenamesConflictingGroup() {
        val existing = linkedSetOf("自动点击", "自动点击 (2)")
        val appendedNames = mutableListOf<String>()

        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { request, exchange ->
                when (request.path) {
                    "/api/getRules" -> exchange.respondText(200, rulesResponse(existing))
                    "/api/appendRules" -> {
                        val body = parseJson(request.body).jsonObject
                        val source = parseJson(body["source"]!!.jsonPrimitive.content)
                        val groups = sourceGroups(source)
                        val names = groups.map { it["name"]!!.jsonPrimitive.content }
                        val conflict = names.firstOrNull { it in existing }
                        if (conflict != null) {
                            exchange.respondText(
                                200,
                                """{"code":"RULE_NAME_DUPLICATE","message":"同应用下规则组「$conflict」已存在","__error":true}""",
                            )
                        } else {
                            existing.addAll(names)
                            appendedNames.addAll(names)
                            exchange.respondText(200, appendResultJson(groups).toString())
                        }
                    }
                    else -> exchange.respondText(404, "{}")
                }
            }

            val draft = LocalRulesAppDraft(
                id = "com.demo",
                name = "Demo",
                groups = listOf(groupJson("自动点击", 2)),
            )
            val result = service.appendLocalRulesWithUniqueNames(draft)

            assertEquals(1, server.requestsFor("/api/getRules").size)
            assertEquals(1, server.requestsFor("/api/appendRules").size)
            assertEquals(listOf("自动点击 (3)"), appendedNames)
            assertEquals(
                listOf(RenamedRuleGroup("自动点击", "自动点击 (3)")),
                result.renamedGroups,
            )
            assertEquals("自动点击 (3)", result.app.groups.single()["name"]!!.jsonPrimitive.content)
            assertEquals(1, result.result.addedGroups)
            assertEquals(2, result.result.addedRules)
            assertEquals("com.demo", result.result.appId)
            assertEquals("Demo", result.result.appName)
            assertTrue(result.result.ok)
        }
    }

    @Test
    fun appendWithUniqueNamesRetriesOnRaceDuplicateAfterRefresh() {
        val known = linkedSetOf<String>()
        var appendCalls = 0
        val submittedNames = mutableListOf<String>()

        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { request, exchange ->
                when (request.path) {
                    "/api/getRules" -> exchange.respondText(200, rulesResponse(known))
                    "/api/appendRules" -> {
                        appendCalls += 1
                        val body = parseJson(request.body).jsonObject
                        val groups = sourceGroups(parseJson(body["source"]!!.jsonPrimitive.content))
                        val names = groups.map { it["name"]!!.jsonPrimitive.content }
                        submittedNames.addAll(names)
                        val name = names.single()
                        if (appendCalls == 1 || name in known) {
                            known.add("赛跑规则")
                            exchange.respondText(
                                200,
                                """{"code":"RULE_NAME_DUPLICATE","message":"同应用下规则组「$name」已存在","__error":true}""",
                            )
                        } else {
                            known.add(name)
                            exchange.respondText(200, appendResultJson(groups).toString())
                        }
                    }
                    else -> exchange.respondText(404, "{}")
                }
            }

            val result = service.appendLocalRulesWithUniqueNames(
                LocalRulesAppDraft(
                    id = "com.demo",
                    name = "Demo",
                    groups = listOf(groupJson("赛跑规则", 1)),
                ),
            )

            assertEquals(2, server.requestsFor("/api/getRules").size)
            assertEquals(2, server.requestsFor("/api/appendRules").size)
            assertEquals(listOf("赛跑规则", "赛跑规则 (2)"), submittedNames)
            assertEquals("赛跑规则 (2)", result.app.groups.single()["name"]!!.jsonPrimitive.content)
            assertEquals(
                listOf(RenamedRuleGroup("赛跑规则", "赛跑规则 (2)")),
                result.renamedGroups,
            )
            assertEquals(1, result.result.addedGroups)
            assertEquals(1, result.result.addedRules)
        }
    }

    @Test
    fun appendWithUniqueNamesUsesDuplicateMessageNamesWhenRefreshEmpty() {
        var appendCalls = 0
        val submittedNames = mutableListOf<String>()

        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { request, exchange ->
                when (request.path) {
                    "/api/getRules" -> exchange.respondText(200, rulesResponse(emptySet()))
                    "/api/appendRules" -> {
                        appendCalls += 1
                        val body = parseJson(request.body).jsonObject
                        val groups = sourceGroups(parseJson(body["source"]!!.jsonPrimitive.content))
                        submittedNames.add(groups.single()["name"]!!.jsonPrimitive.content)
                        if (appendCalls == 1) {
                            exchange.respondText(
                                200,
                                """{"code":"RULE_NAME_DUPLICATE","message":"规则组「固定规则」已存在","__error":true}""",
                            )
                        } else {
                            exchange.respondText(200, appendResultJson(groups).toString())
                        }
                    }
                    else -> exchange.respondText(404, "{}")
                }
            }

            val result = service.appendLocalRulesWithUniqueNames(
                LocalRulesAppDraft(
                    id = "com.demo",
                    name = "Demo",
                    groups = listOf(groupJson("固定规则", 1)),
                ),
            )

            assertEquals(2, appendCalls)
            assertEquals(listOf("固定规则", "固定规则 (2)"), submittedNames)
            assertEquals("固定规则 (2)", result.app.groups.single()["name"]!!.jsonPrimitive.content)
            assertEquals(
                listOf(RenamedRuleGroup("固定规则", "固定规则 (2)")),
                result.renamedGroups,
            )
        }
    }

    @Test
    fun appendWithUniqueNamesStopsAfterFiveDuplicateAttempts() {
        MockGkdServer().use { server ->
            val service = connectedTo(server)
            server.handler = { request, exchange ->
                when (request.path) {
                    "/api/getRules" -> exchange.respondText(200, rulesResponse(emptySet()))
                    "/api/appendRules" -> exchange.respondText(
                        200,
                        """{"code":"RULE_NAME_DUPLICATE","message":"规则组「顽固规则」已存在","__error":true}""",
                    )
                    else -> exchange.respondText(404, "{}")
                }
            }

            val error = assertThrows(DeviceServiceException::class.java) {
                service.appendLocalRulesWithUniqueNames(
                    LocalRulesAppDraft(
                        id = "com.demo",
                        name = "Demo",
                        groups = listOf(groupJson("顽固规则", 1)),
                    ),
                )
            }

            assertEquals(DeviceServiceErrorCode.RPC_ERROR, error.error.code)
            assertEquals("RULE_NAME_DUPLICATE", error.error.rpcCode)
            assertFalse(error.error.retryable)
            assertEquals(5, server.requestsFor("/api/appendRules").size)
            assertEquals(5, server.requestsFor("/api/getRules").size)
        }
    }

    @Test
    fun requestReadTimeoutThrowsTimeoutErrorWithRetryableHint() {
        MockGkdServer().use { server ->
            server.handler = { request, exchange ->
                when (request.path) {
                    "/api/getServerInfo" -> exchange.respondText(200, serverInfoJson())
                    "/api/getSnapshots" -> {
                        runCatching { Thread.sleep(1_200) }
                        runCatching { exchange.respondText(200, "[]") }
                    }
                    else -> exchange.respondText(404, "{}")
                }
            }
            val timeouts = DeviceTimeouts(
                handshakeConnectMs = 1_000,
                handshakeReadMs = 1_000,
                standardConnectMs = 1_000,
                standardReadMs = 150,
                screenshotConnectMs = 1_000,
                screenshotReadMs = 150,
                watchdogGraceMs = 2_000,
            )
            val service = GkdDeviceService(timeouts = timeouts)
            service.connect(server.address)
            val startedAt = System.nanoTime()

            val error = assertThrows(DeviceServiceException::class.java) {
                service.getSnapshots()
            }

            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            assertEquals(DeviceServiceErrorCode.TIMEOUT, error.error.code)
            assertTrue(error.error.retryable)
            assertEquals(DeviceServiceHints.TIMEOUT, error.error.hint)
            assertTrue(error.error.hint.contains("锁屏休眠"))
            assertEquals(server.origin, error.error.targetOrigin)
            assertTrue("elapsed=$elapsedMs", elapsedMs < 1_000)
            assertEquals(1, server.requestsFor("/api/getSnapshots").size)
        }
    }

    @Test
    fun connectHandshakeTimeoutThrowsTimeoutWithTargetOrigin() {
        MockGkdServer().use { server ->
            server.handler = { _, exchange ->
                runCatching { Thread.sleep(1_000) }
                runCatching { exchange.respondText(200, serverInfoJson()) }
            }
            val timeouts = DeviceTimeouts(
                handshakeConnectMs = 1_000,
                handshakeReadMs = 100,
                standardConnectMs = 1_000,
                standardReadMs = 1_000,
                screenshotConnectMs = 1_000,
                screenshotReadMs = 1_000,
                watchdogGraceMs = 2_000,
            )
            val service = GkdDeviceService(timeouts = timeouts)

            val error = assertThrows(DeviceServiceException::class.java) {
                service.connect(server.address)
            }

            assertEquals(DeviceServiceErrorCode.TIMEOUT, error.error.code)
            assertTrue(error.error.retryable)
            assertEquals(DeviceServiceHints.TIMEOUT, error.error.hint)
            assertEquals(server.origin, error.error.targetOrigin)
            assertNull(service.origin)
        }
    }

    @Test
    fun watchdogInterruptsSlowResponse() {
        MockGkdServer().use { server ->
            server.handler = { request, exchange ->
                when (request.path) {
                    "/api/getServerInfo" -> exchange.respondText(200, serverInfoJson())
                    "/api/getSnapshots" -> {
                        // 慢速滴流：每 40ms 写一个字节，单次读取超时不会触发，只能由总看门狗中断。
                        runCatching {
                            exchange.startChunkedResponse(200)
                            exchange.writeChunk(byteArrayOf('['.code.toByte()))
                            repeat(80) {
                                Thread.sleep(40)
                                exchange.writeChunk(byteArrayOf(' '.code.toByte()))
                            }
                            exchange.writeChunk(byteArrayOf(']'.code.toByte()))
                            exchange.finishChunkedResponse()
                        }
                    }
                    else -> exchange.respondText(404, "{}")
                }
            }
            val timeouts = DeviceTimeouts(
                handshakeConnectMs = 1_000,
                handshakeReadMs = 1_000,
                standardConnectMs = 1_000,
                standardReadMs = 250,
                screenshotConnectMs = 1_000,
                screenshotReadMs = 250,
                watchdogGraceMs = 150,
            )
            val service = GkdDeviceService(timeouts = timeouts)
            service.connect(server.address)
            val startedAt = System.nanoTime()

            val error = assertThrows(DeviceServiceException::class.java) {
                service.getSnapshots()
            }

            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            assertEquals(DeviceServiceErrorCode.TIMEOUT, error.error.code)
            assertTrue(error.error.message.contains("看门狗") || error.error.message.contains("超时"))
            assertTrue("elapsed=$elapsedMs", elapsedMs < 1_500)
            assertEquals(1, server.requestsFor("/api/getSnapshots").size)
        }
    }

    @Test
    fun methodsFailWithInvalidAddressBeforeConnect() {
        val transport = ScriptedTransport()
        val service = GkdDeviceService(transport = transport, timeouts = FAST_TIMEOUTS)

        val error = assertThrows(DeviceServiceException::class.java) {
            service.getSnapshots()
        }

        assertEquals(DeviceServiceErrorCode.INVALID_ADDRESS, error.error.code)
        assertTrue(error.error.hint.contains("127.0.0.1:8888"))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun cancelActiveRequestDelegatesToTransportAndCloseClosesTransport() {
        val transport = ScriptedTransport()
        val service = GkdDeviceService(transport = transport, timeouts = FAST_TIMEOUTS)

        service.cancelActiveRequest()
        service.close()

        assertEquals(1, transport.cancelCount)
        assertTrue(transport.closed)
    }

    @Test
    fun cancelActiveRequestInterruptsInFlightRequest() {
        MockGkdServer().use { server ->
            server.handler = { request, exchange ->
                when (request.path) {
                    "/api/getServerInfo" -> exchange.respondText(200, serverInfoJson())
                    "/api/getSnapshots" -> {
                        runCatching { Thread.sleep(5_000) }
                        runCatching { exchange.respondText(200, "[]") }
                    }
                    else -> exchange.respondText(404, "{}")
                }
            }
            val timeouts = DeviceTimeouts(
                handshakeConnectMs = 800,
                handshakeReadMs = 800,
                standardConnectMs = 800,
                standardReadMs = 5_000,
                screenshotConnectMs = 800,
                screenshotReadMs = 5_000,
                watchdogGraceMs = 5_000,
            )
            val service = GkdDeviceService(timeouts = timeouts)
            service.connect(server.address)

            val failure = AtomicReference<Throwable?>(null)
            val worker = Thread {
                try {
                    service.getSnapshots()
                } catch (t: Throwable) {
                    failure.set(t)
                }
            }
            worker.start()
            val deadline = System.currentTimeMillis() + 2_000
            while (server.requestsFor("/api/getSnapshots").isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            assertEquals(1, server.requestsFor("/api/getSnapshots").size)

            val startedAt = System.nanoTime()
            service.cancelActiveRequest()
            worker.join(1_500)
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000

            assertFalse("worker should finish after cancel", worker.isAlive)
            val error = failure.get()
            assertTrue("expected DeviceServiceException but got $error", error is DeviceServiceException)
            assertEquals(
                DeviceServiceErrorCode.TIMEOUT,
                (error as DeviceServiceException).error.code,
            )
            assertTrue("elapsed=$elapsedMs", elapsedMs < 1_000)
        }
    }
}

private fun rulesResponse(groupNames: Set<String>): String = buildJsonObject {
    put("subscription", buildJsonObject {
        putJsonArray("apps") {
            add(buildJsonObject {
                put("id", "com.demo")
                putJsonArray("groups") {
                    groupNames.forEach { name -> add(buildJsonObject { put("name", name) }) }
                }
            })
        }
    })
}.toString()

private fun sourceGroups(source: JsonElement): List<JsonObject> {
    val obj = source.jsonObject
    val nested = obj["groups"] as? JsonArray
    return if (nested != null) nested.map { it.jsonObject } else listOf(obj)
}

private fun appendResultJson(groups: List<JsonObject>): JsonArray = buildJsonArray {
    groups.forEachIndexed { index, group ->
        val ruleCount = (group["rules"] as JsonArray).size
        add(buildJsonObject {
            put("key", index)
            put("name", group["name"]!!.jsonPrimitive.content)
            putJsonArray("rules") {
                repeat(ruleCount) { ruleIndex -> add(buildJsonObject { put("key", ruleIndex) }) }
            }
        })
    }
}
