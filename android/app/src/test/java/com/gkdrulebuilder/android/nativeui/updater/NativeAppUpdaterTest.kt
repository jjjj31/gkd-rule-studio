package com.gkdrulebuilder.android.nativeui.updater

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NativeAppUpdaterTest {
    @Test
    fun parseUpdateManifestSupportsForcedBooleanNumberAndString() {
        fun manifestJson(forcedLiteral: String?): String = buildString {
            append("{")
            append("\"versionCode\":10001,")
            append("\"versionName\":\"1.0.1\",")
            append("\"apkUrl\":\"https://example.com/app.apk\",")
            append("\"mirrors\":[\"https://mirror.example/app.apk\",5,\"\"],")
            append("\"sha256\":\"ABC123\",")
            append("\"notes\":\"修复问题\"")
            if (forcedLiteral != null) {
                append(",\"forced\":").append(forcedLiteral)
            }
            append("}")
        }

        for (truthy in listOf("true", "1", "\"1\"", "\"true\"")) {
            val manifest = parseUpdateManifest(manifestJson(truthy))
            assertTrue("forced=$truthy 应解析为 true", manifest.forced)
        }
        for (falsy in listOf("false", "0", "\"0\"", "\"false\"")) {
            val manifest = parseUpdateManifest(manifestJson(falsy))
            assertFalse("forced=$falsy 应解析为 false", manifest.forced)
        }
        assertFalse(parseUpdateManifest(manifestJson(null)).forced)

        val manifest = parseUpdateManifest(manifestJson("1"))
        assertEquals(10001, manifest.versionCode)
        assertEquals("1.0.1", manifest.versionName)
        assertEquals("https://example.com/app.apk", manifest.apkUrl)
        assertEquals(listOf("https://mirror.example/app.apk"), manifest.mirrors)
        assertEquals("ABC123", manifest.sha256)
        assertEquals("修复问题", manifest.notes)

        try {
            parseUpdateManifest("not json")
            fail("expected invalid JSON to fail")
        } catch (error: UpdateException) {
            assertEquals("版本清单格式错误", error.message)
        }
        try {
            parseUpdateManifest("""{"versionCode":0,"versionName":"1","apkUrl":"https://a"}""")
            fail("expected invalid versionCode to fail")
        } catch (error: UpdateException) {
            assertTrue(error.message!!.contains("缺少必要字段"))
        }
        try {
            parseUpdateManifest("""{"versionCode":2,"versionName":"","apkUrl":"https://a"}""")
            fail("expected blank versionName to fail")
        } catch (error: UpdateException) {
            assertTrue(error.message!!.contains("缺少必要字段"))
        }
    }

    @Test
    fun isUpdateAvailableComparesVersionCodes() {
        val remote = sampleManifest(versionCode = 10002)
        assertTrue(isUpdateAvailable(remote, AppVersionInfo("1.0.1", 10001)))
        assertFalse(isUpdateAvailable(remote.copy(versionCode = 10001), AppVersionInfo("1.0.1", 10001)))
        assertFalse(isUpdateAvailable(remote.copy(versionCode = 10000), AppVersionInfo("1.0.1", 10001)))
    }

    @Test
    fun constantsAndCandidateMirrorFallbackUrlsAlignWithWebContract() {
        assertEquals(
            "https://github.com/jjjj31/gkd-rule-studio/releases/latest/download/update.json",
            UPDATE_MANIFEST_URL,
        )
        assertEquals(
            listOf(
                "https://ghproxy.net/",
                "https://gh-proxy.com/",
                "https://ghfast.top/",
            ),
            UPDATE_MIRROR_PREFIXES,
        )
        assertEquals("gkd-rule-studio-update.apk", UPDATE_APK_FILE_NAME)
        assertEquals(
            listOf(
                UPDATE_MANIFEST_URL,
                "https://ghproxy.net/$UPDATE_MANIFEST_URL",
                "https://gh-proxy.com/$UPDATE_MANIFEST_URL",
                "https://ghfast.top/$UPDATE_MANIFEST_URL",
            ),
            buildManifestUrls(),
        )

        val direct = "https://github.com/jjjj31/gkd-rule-studio/releases/download/v2/app.apk"
        val mirror = "https://ghproxy.net/$direct"
        val manifest = sampleManifest(
            apkUrl = direct,
            mirrors = listOf(mirror, direct, mirror, "   "),
        )
        assertEquals(
            listOf(mirror, direct),
            buildCandidateDownloadUrls(manifest),
        )
        assertEquals(
            listOf(direct),
            buildCandidateDownloadUrls(manifest.copy(mirrors = emptyList())),
        )
    }

    @Test
    fun sha256HexMatchesKnownVectorForBytesAndFile() {
        val bytes = "abc".toByteArray(Charsets.UTF_8)
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(expected, sha256Hex(bytes))

        val tempDir = Files.createTempDirectory("gkd-updater-sha").toFile()
        try {
            val file = File(tempDir, "abc.bin")
            file.writeBytes(bytes)
            assertEquals(expected, sha256Hex(file))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchLatestManifestFallsBackFrom500ToNextEndpoint() {
        val requests = CopyOnWriteArrayList<String>()
        val manifestJson = """
            {
              "versionCode": 20002,
              "versionName": "2.0.2",
              "forced": 1,
              "apkUrl": "https://example.com/app.apk",
              "mirrors": ["https://mirror.example/app.apk"],
              "sha256": "abc123",
              "notes": "修复若干问题"
            }
        """.trimIndent()
        MockHttpServer { exchange, _ ->
            requests += exchange.path
            when (exchange.path) {
                "/first/update.json" -> exchange.respond(500, "boom", "text/plain")
                "/second/update.json" -> exchange.respond(200, manifestJson)
                else -> exchange.respond(404, "")
            }
        }.use { server ->
            val base = "http://127.0.0.1:${server.port}"
            val manifest = NativeAppUpdater.fetchLatestManifest(
                endpoints = listOf(
                    "$base/first/update.json",
                    "$base/second/update.json",
                ),
                timeoutMs = 3000,
            )
            assertEquals(20002, manifest.versionCode)
            assertEquals("2.0.2", manifest.versionName)
            assertTrue(manifest.forced)
            assertEquals("修复若干问题", manifest.notes)
            assertEquals(
                listOf("/first/update.json", "/second/update.json"),
                requests,
            )
        }

        MockHttpServer { exchange, _ ->
            exchange.respond(503, "busy", "text/plain")
        }.use { server ->
            val base = "http://127.0.0.1:${server.port}"
            try {
                NativeAppUpdater.fetchLatestManifest(
                    endpoints = listOf("$base/only/update.json"),
                    timeoutMs = 3000,
                )
                fail("expected HTTP 503 to fail")
            } catch (error: UpdateException) {
                assertEquals(503, error.statusCode)
                assertTrue(error.message!!.contains("HTTP 503"))
            }
        }
    }

    @Test
    fun downloadApkFallsBackFrom500MirrorToDirectAndVerifiesSha256() {
        val bytes = ByteArray(4096) { index -> (index % 251).toByte() }
        val expectedSha = sha256Hex(bytes)
        val requests = CopyOnWriteArrayList<String>()
        MockHttpServer { exchange, _ ->
            requests += exchange.path
            when (exchange.path) {
                "/mirror.apk" -> exchange.respond(500, "mirror down", "text/plain")
                "/direct.apk" -> exchange.respond(
                    200,
                    bytes,
                    "application/vnd.android.package-archive",
                )
                else -> exchange.respond(404, "")
            }
        }.use { server ->
            val base = "http://127.0.0.1:${server.port}"
            val tempDir = Files.createTempDirectory("gkd-updater-download").toFile()
            try {
                val manifest = sampleManifest(
                    apkUrl = "$base/direct.apk",
                    mirrors = listOf("$base/mirror.apk"),
                    sha256 = expectedSha,
                )
                val urls = buildCandidateDownloadUrls(manifest)
                assertEquals(
                    listOf("$base/mirror.apk", "$base/direct.apk"),
                    urls,
                )

                val target = File(tempDir, UPDATE_APK_FILE_NAME)
                val progressUpdates = mutableListOf<DownloadProgress>()
                val result = NativeAppUpdater.downloadApkWithProgress(
                    urls = urls,
                    expectedSha256 = expectedSha,
                    targetFile = target,
                    onProgress = { progress -> progressUpdates += progress },
                )

                assertEquals(target, result)
                assertTrue(target.exists())
                assertArrayEquals(bytes, target.readBytes())
                assertEquals(listOf("/mirror.apk", "/direct.apk"), requests)
                assertTrue(progressUpdates.isNotEmpty())
                val lastProgress = progressUpdates.last()
                assertEquals(100, lastProgress.percent)
                assertEquals(bytes.size.toLong(), lastProgress.received)
                assertEquals(bytes.size.toLong(), lastProgress.total)
                assertTrue(progressUpdates.all { it.total == bytes.size.toLong() })
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    @Test
    fun downloadApkRejectsTamperedFileDeletesItAndDoesNotFallback() {
        val expectedBytes = "expected-apk-payload".toByteArray(Charsets.UTF_8)
        val expectedSha = sha256Hex(expectedBytes)
        val tamperedBytes = "tampered-apk-payload".toByteArray(Charsets.UTF_8)
        val requests = CopyOnWriteArrayList<String>()
        MockHttpServer { exchange, _ ->
            requests += exchange.path
            exchange.respond(200, tamperedBytes, "application/vnd.android.package-archive")
        }.use { server ->
            val base = "http://127.0.0.1:${server.port}"
            val tempDir = Files.createTempDirectory("gkd-updater-tamper").toFile()
            try {
                val target = File(tempDir, UPDATE_APK_FILE_NAME)
                try {
                    NativeAppUpdater.downloadApkWithProgress(
                        urls = listOf("$base/mirror.apk", "$base/direct.apk"),
                        expectedSha256 = expectedSha,
                        targetFile = target,
                    )
                    fail("expected sha256 mismatch to be rejected")
                } catch (error: UpdateException) {
                    assertTrue(error.checksumMismatch)
                    assertTrue(error.message!!.contains("sha256"))
                }
                assertFalse("脏文件应被删除", target.exists())
                assertEquals(
                    "校验失败后不应回退其他地址",
                    listOf("/mirror.apk"),
                    requests,
                )
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    @Test
    fun downloadApkRequiresUrlsAndExpectedSha256() {
        val tempFile = File.createTempFile("gkd-updater-missing-sha", ".apk")
        try {
            try {
                NativeAppUpdater.downloadApkWithProgress(
                    urls = emptyList(),
                    expectedSha256 = "abc",
                    targetFile = tempFile,
                )
                fail("expected empty urls to fail")
            } catch (error: UpdateException) {
                assertTrue(error.message!!.contains("没有可用的下载地址"))
            }
            try {
                NativeAppUpdater.downloadApkWithProgress(
                    urls = listOf("http://127.0.0.1:1/app.apk"),
                    expectedSha256 = "   ",
                    targetFile = tempFile,
                )
                fail("expected blank sha256 to fail")
            } catch (error: UpdateException) {
                assertTrue(error.message!!.contains("sha256"))
            }
        } finally {
            tempFile.delete()
        }
    }
}

private fun sampleManifest(
    versionCode: Int = 20000,
    apkUrl: String = "https://github.com/jjjj31/gkd-rule-studio/releases/download/v2/app.apk",
    mirrors: List<String> = emptyList(),
    sha256: String? = "abc123",
): UpdateManifest = UpdateManifest(
    versionCode = versionCode,
    versionName = "2.0.0",
    forced = false,
    apkUrl = apkUrl,
    mirrors = mirrors,
    sha256 = sha256,
    notes = "更新说明",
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
        404 -> "Not Found"
        500 -> "Internal Server Error"
        503 -> "Service Unavailable"
        else -> "Status"
    }
}

private class MockHttpServer(
    private val handler: (MockHttpExchange, Int) -> Unit,
) : Closeable {
    private val counter = AtomicInteger(0)
    private val running = AtomicBoolean(true)
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "mock-updater-http-server").apply { isDaemon = true }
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
