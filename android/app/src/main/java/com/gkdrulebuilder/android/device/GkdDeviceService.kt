package com.gkdrulebuilder.android.device

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 分场景超时配置；默认值与 device-service-contract.md 第四节完全一致。 */
data class DeviceTimeouts(
    val handshakeConnectMs: Int = 3_000,
    val handshakeReadMs: Int = 5_000,
    val standardConnectMs: Int = 5_000,
    val standardReadMs: Int = 8_000,
    val screenshotConnectMs: Int = 5_000,
    val screenshotReadMs: Int = 15_000,
    val watchdogGraceMs: Int = 1_500,
)

/** 可替换底层 HTTP 传输层的请求描述。 */
data class DeviceHttpRequest(
    val origin: String,
    val path: String,
    val bodyJson: String,
    val connectTimeoutMs: Int,
    val readTimeoutMs: Int,
    val watchdogTimeoutMs: Int,
)

/** 可替换底层 HTTP 传输层的响应描述。 */
data class DeviceHttpResponse(
    val statusCode: Int,
    val contentType: String?,
    val body: ByteArray,
)

/** 底层传输抽象：生产环境走 [HttpUrlConnectionTransport]，单元测试可注入脚本化实现。 */
interface DeviceHttpTransport : AutoCloseable {
    @Throws(IOException::class)
    fun execute(request: DeviceHttpRequest): DeviceHttpResponse

    fun cancelActive()

    override fun close() {}
}

/**
 * 标准 `HttpURLConnection` 传输实现。
 * 每个请求在守护线程池中执行，调用线程按 `watchdogTimeoutMs` 等待；
 * 看门狗超时后立即强制断开底层连接并取消任务，避免慢响应/慢速滴流无限拖住界面。
 */
class HttpUrlConnectionTransport(
    private val executor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "gkd-device-http").apply { isDaemon = true }
    },
) : DeviceHttpTransport {

    private class ActiveCall(
        val connection: HttpURLConnection,
        val cancelled: AtomicBoolean,
        val future: AtomicReference<Future<*>?> = AtomicReference(null),
    )

    private val active = AtomicReference<ActiveCall?>(null)

    override fun execute(request: DeviceHttpRequest): DeviceHttpResponse {
        val connection = URI(request.origin + request.path).toURL().openConnection() as HttpURLConnection
        val call = ActiveCall(connection, AtomicBoolean(false))
        active.set(call)
        var disconnectHandedOff = false
        try {
            val future = executor.submit(
                Callable { performBlocking(request, connection) },
            )
            call.future.set(future)
            if (call.cancelled.get()) {
                future.cancel(true)
            }
            return try {
                future.get(request.watchdogTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            } catch (timeout: TimeoutException) {
                call.cancelled.set(true)
                future.cancel(true)
                disconnectHandedOff = true
                disconnectAsync(connection)
                throw SocketTimeoutException("请求超时（看门狗已强制中断）")
            } catch (cancelled: CancellationException) {
                throw SocketTimeoutException("请求已取消")
            } catch (execution: ExecutionException) {
                val cause = execution.cause
                if (call.cancelled.get()) {
                    throw SocketTimeoutException("请求已取消或超时")
                }
                when (cause) {
                    is IOException -> throw cause
                    is RuntimeException -> throw cause
                    else -> throw IOException(cause?.message ?: "请求执行失败", cause)
                }
            } catch (interrupted: InterruptedException) {
                call.cancelled.set(true)
                future.cancel(true)
                disconnectHandedOff = true
                disconnectAsync(connection)
                Thread.currentThread().interrupt()
                throw SocketTimeoutException("请求已取消")
            }
        } finally {
            active.compareAndSet(call, null)
            if (!disconnectHandedOff) {
                runCatching { connection.disconnect() }
            }
        }
    }

    private fun performBlocking(
        request: DeviceHttpRequest,
        connection: HttpURLConnection,
    ): DeviceHttpResponse {
        connection.requestMethod = "POST"
        connection.connectTimeout = request.connectTimeoutMs
        connection.readTimeout = request.readTimeoutMs
        connection.useCaches = false
        connection.instanceFollowRedirects = false
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.setRequestProperty("Accept", "application/json, image/png, image/webp, */*")

        val bodyBytes = request.bodyJson.toByteArray(Charsets.UTF_8)
        connection.setFixedLengthStreamingMode(bodyBytes.size)
        connection.outputStream.use { it.write(bodyBytes) }

        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
        return DeviceHttpResponse(
            statusCode = status,
            contentType = connection.contentType,
            body = bytes,
        )
    }

    override fun cancelActive() {
        val call = active.get() ?: return
        call.cancelled.set(true)
        call.future.get()?.cancel(true)
        disconnectAsync(call.connection)
    }

    override fun close() {
        cancelActive()
        executor.shutdownNow()
    }

    private fun disconnectAsync(connection: HttpURLConnection) {
        val task = Runnable { runCatching { connection.disconnect() } }
        try {
            executor.execute(task)
        } catch (_: Exception) {
            Thread(task, "gkd-device-disconnect").apply { isDaemon = true }.start()
        }
    }
}

/**
 * 纯 Kotlin 原生 GKD 设备服务客户端。
 * 不依赖 Android `Context` / `WebView`，可直接在 JVM JUnit 4 中测试。
 */
class GkdDeviceService(
    private val transport: DeviceHttpTransport = HttpUrlConnectionTransport(),
    private val timeouts: DeviceTimeouts = DeviceTimeouts(),
    private val json: Json = DEFAULT_JSON,
) : AutoCloseable {

    @Volatile
    var origin: String? = null
        private set

    @Volatile
    var serverInfo: DeviceServerInfo? = null
        private set

    /**
     * 握手：`getServerInfo` → 官方 GKD 包名与版本校验。
     * 成功后保存规范化 origin 与服务器信息，供后续接口复用。
     */
    fun connect(rawAddress: String): DeviceServerInfo {
        val normalized = normalizeDeviceOrigin(rawAddress)
        return try {
            val response = postRaw(
                currentOrigin = normalized,
                methodName = "getServerInfo",
                bodyJson = "{}",
                profile = RequestProfile.HANDSHAKE,
                allowTransientRetry = true,
            )
            ensureSuccessStatus(response, "getServerInfo", normalized)
            val element = parseJsonOrThrow(
                response.body.toString(Charsets.UTF_8),
                "getServerInfo",
                normalized,
            )
            checkRpcError(element, "getServerInfo", normalized)
            val info = try {
                json.decodeFromJsonElement(DeviceServerInfo.serializer(), element)
            } catch (_: Exception) {
                throw DeviceServiceErrors.invalidResponse("设备服务返回的服务器信息格式不正确", normalized)
            }
            validateSupportedGkdApp(info.gkdAppInfo)
            origin = normalized
            serverInfo = info
            info
        } catch (e: DeviceServiceException) {
            throw e.withTargetOrigin(normalized)
        }
    }

    /** 获取快照摘要：过滤缺合法数字 `id` 的残缺项，按 `id` 降序返回（最新在前）。 */
    fun getSnapshots(): List<DeviceSnapshotSummary> {
        val currentOrigin = requireConnectedOrigin()
        val element = postJsonRequest("getSnapshots", "{}")
        if (element !is JsonArray) {
            throw DeviceServiceErrors.invalidResponse("设备返回的快照列表格式不正确", currentOrigin)
        }
        return element.mapNotNull { parseSnapshotSummary(it) }.sortedByDescending { it.id }
    }

    /** 读取单条完整节点树 JSON 原文（`activityId` 允许为 null）。 */
    fun getSnapshotJson(id: Long): String = postJsonText(
        methodName = "getSnapshot",
        bodyJson = idBody(id),
        profile = RequestProfile.STANDARD,
        allowTransientRetry = true,
        requireJsonObject = true,
    )

    /** 契约别名：与 `deviceApi.ts` 的 `getSnapshot` 对齐。 */
    fun getSnapshot(id: Long): String = getSnapshotJson(id)

    /** 抓拍并返回完整快照 JSON；属于非幂等接口，不做网络层自动重试。 */
    fun captureSnapshotJson(): String = postJsonText(
        methodName = "captureSnapshot",
        bodyJson = "{}",
        profile = RequestProfile.STANDARD,
        allowTransientRetry = false,
        requireJsonObject = true,
    )

    /**
     * 拉取原始截图字节并按魔数识别 MIME。
     * 若响应头为 JSON（或响应体意外为 RPC 错误 JSON），先按 RPC 错误解析，避免把报错当图片。
     */
    fun getScreenshot(id: Long): ScreenshotBytes {
        val currentOrigin = requireConnectedOrigin()
        val response = postRaw(
            currentOrigin = currentOrigin,
            methodName = "getScreenshot",
            bodyJson = idBody(id),
            profile = RequestProfile.SCREENSHOT,
            allowTransientRetry = true,
        )
        ensureSuccessStatus(response, "getScreenshot", currentOrigin)

        val contentType = response.contentType?.lowercase(Locale.ROOT).orEmpty()
        val isJsonContentType = contentType.contains("application/json") || contentType.contains("+json")
        if (isJsonContentType) {
            val element = parseJsonOrThrow(
                response.body.toString(Charsets.UTF_8),
                "getScreenshot",
                currentOrigin,
            )
            checkRpcError(element, "getScreenshot", currentOrigin)
            throw DeviceServiceErrors.invalidResponse(
                "设备接口 getScreenshot 返回了 JSON 而不是截图图片数据",
                currentOrigin,
            )
        }

        if (response.body.isEmpty()) {
            throw DeviceServiceErrors.invalidResponse("截图数据为空，设备未返回有效图片", currentOrigin)
        }

        return try {
            ScreenshotBytes(
                bytes = response.body,
                mimeType = detectScreenshotMimeType(response.body),
            )
        } catch (e: DeviceServiceException) {
            // 部分反向代理不保留 Content-Type，若响应体其实是 JSON 报错仍需识别为 RPC_ERROR。
            val text = runCatching { response.body.toString(Charsets.UTF_8).trim() }.getOrNull()
            if (text != null && text.startsWith("{")) {
                val element = runCatching { json.parseToJsonElement(text) }.getOrNull()
                if (element != null) {
                    checkRpcError(element, "getScreenshot", currentOrigin)
                }
            }
            throw e.withTargetOrigin(currentOrigin)
        }
    }

    /**
     * 删除快照。GKD 返回 `SNAPSHOT_NOT_FOUND` / `SnapshotMissingOrDeleted` 时视为幂等成功。
     */
    fun deleteSnapshot(id: Long) {
        val currentOrigin = requireConnectedOrigin()
        val response = postRaw(
            currentOrigin = currentOrigin,
            methodName = "deleteSnapshot",
            bodyJson = idBody(id),
            profile = RequestProfile.STANDARD,
            allowTransientRetry = true,
        )
        ensureSuccessStatus(response, "deleteSnapshot", currentOrigin)

        val text = response.body.toString(Charsets.UTF_8).trim()
        if (text.isEmpty()) return

        val contentType = response.contentType?.lowercase(Locale.ROOT).orEmpty()
        if (!text.startsWith("{") && !text.startsWith("[")) {
            if (contentType.contains("json")) {
                throw DeviceServiceErrors.invalidResponse("设备接口 deleteSnapshot 返回的不是合法 JSON", currentOrigin)
            }
            return
        }
        val element = try {
            json.parseToJsonElement(text)
        } catch (_: Exception) {
            if (contentType.contains("json")) {
                throw DeviceServiceErrors.invalidResponse("设备接口 deleteSnapshot 返回的不是合法 JSON", currentOrigin)
            }
            return
        }

        try {
            checkRpcError(element, "deleteSnapshot", currentOrigin)
        } catch (e: DeviceServiceException) {
            if (isSnapshotMissingOrDeleted(e.error)) return
            throw e
        }
    }

    /**
     * 同步真机内联测试订阅（全量覆盖，幂等）。
     * 发送前先做 JSON 结构与字段类型校验，拦截非法载荷。
     */
    fun updateSubscriptionJson(rawJson: String) {
        val currentOrigin = requireConnectedOrigin()
        val parsed = parseJsonOrThrow(rawJson, "updateSubscription", currentOrigin)
        validateSubscriptionDraft(parsed, currentOrigin)

        val response = postRaw(
            currentOrigin = currentOrigin,
            methodName = "updateSubscription",
            bodyJson = rawJson,
            profile = RequestProfile.STANDARD,
            allowTransientRetry = true,
        )
        ensureSuccessStatus(response, "updateSubscription", currentOrigin)
        val text = response.body.toString(Charsets.UTF_8).trim()
        if (text.isEmpty()) return
        val element = parseJsonOrThrow(text, "updateSubscription", currentOrigin)
        checkRpcError(element, "updateSubscription", currentOrigin)
    }

    /** 读取本地规则订阅（`subsId = -2`）中目标应用下已存在的规则组名列表。 */
    fun getLocalGroupNames(appId: String): List<String> {
        val trimmedId = appId.trim()
        if (trimmedId.isEmpty()) return emptyList()

        val element = postJsonRequest("getRules", buildJsonObject { put("subsId", -2) }.toString())
        val root = element as? JsonObject ?: return emptyList()
        val subscription = root["subscription"] as? JsonObject ?: return emptyList()
        val apps = subscription["apps"] as? JsonArray ?: return emptyList()
        val targetApp = apps.filterIsInstance<JsonObject>().firstOrNull { app ->
            val id = app["id"]
            id is JsonPrimitive && id.isString && id.content == trimmedId
        } ?: return emptyList()
        val groups = targetApp["groups"] as? JsonArray ?: return emptyList()
        return groups.mapNotNull { groupElement ->
            val name = (groupElement as? JsonObject)?.get("name")
            if (name is JsonPrimitive && name.isString) {
                name.content.trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }
        }
    }

    /**
     * 写入本地规则（`subsId = -2, groupType = 2`）。
     * 非幂等：网络层严禁自动重试；仅校验返回数组长度、每组整数 `key` 与每组规则数一致。
     */
    fun appendLocalRulesRaw(
        appId: String,
        groupCount: Int,
        expectedRuleCounts: List<Int>,
        sourceJson: String,
    ): LocalRulesAppendResponse {
        val trimmedAppId = appId.trim()
        require(trimmedAppId.isNotEmpty()) { "规则缺少有效的应用包名 id，请删除旧测试记录后重新生成" }
        require(groupCount > 0) { "没有可导入的规则组" }
        require(expectedRuleCounts.size == groupCount) { "expectedRuleCounts 数量必须与 groupCount 一致" }
        return appendLocalRulesInternal(
            appId = trimmedAppId,
            appName = null,
            groupCount = groupCount,
            expectedRuleCounts = expectedRuleCounts,
            sourceJson = sourceJson,
        )
    }

    /**
     * 导入本地规则前先查询已有组名做重名预检；仅针对明确的 `RULE_NAME_DUPLICATE`
     * 刷新组名并顺延 `名称 (2)`、`名称 (3)` 重试（最多 5 次），网络断链绝不重试。
     */
    fun appendLocalRulesWithUniqueNames(app: LocalRulesAppDraft): AppendLocalRulesUniqueResult {
        val appId = app.id.trim()
        require(appId.isNotEmpty()) { "规则缺少有效的应用包名 id，请删除旧测试记录后重新生成" }
        require(app.groups.isNotEmpty()) { "没有可导入的规则组" }

        val knownNames = LinkedHashSet<String>()
        refreshKnownGroupNames(appId, knownNames)
        var prepared = deduplicateAppGroups(app.groups, knownNames)

        val maxAttempts = MAX_DUPLICATE_NAME_ATTEMPTS
        for (attempt in 0 until maxAttempts) {
            val sourceJson = if (prepared.groups.size == 1) {
                prepared.groups[0].toString()
            } else {
                buildAppSourceJson(app, prepared.groups)
            }
            val expectedRuleCounts = prepared.groups.map { group ->
                (group["rules"] as? JsonArray)?.size ?: 0
            }
            try {
                val result = appendLocalRulesInternal(
                    appId = appId,
                    appName = app.name,
                    groupCount = prepared.groups.size,
                    expectedRuleCounts = expectedRuleCounts,
                    sourceJson = sourceJson,
                )
                return AppendLocalRulesUniqueResult(
                    result = result,
                    app = LocalRulesAppDraft(id = app.id, name = app.name, groups = prepared.groups),
                    renamedGroups = prepared.renamedGroups,
                )
            } catch (e: DeviceServiceException) {
                if (!isRuleNameDuplicateError(e.error) || attempt == maxAttempts - 1) {
                    throw e
                }
                val refreshed = refreshKnownGroupNames(appId, knownNames)
                val conflicts = extractDuplicateGroupNames(e.error.message)
                if (conflicts.isNotEmpty()) {
                    // 只把错误消息点名的冲突组加入 knownNames，避免同批未冲突组被顺延。
                    knownNames.addAll(conflicts)
                } else if (refreshed.isNullOrEmpty()) {
                    // 无法定位冲突组时保守回退，至少保证下一次尝试不会提交完全相同的一组名称。
                    for (group in prepared.groups) {
                        val trimmed = stringField(group, "name").orEmpty().trim()
                        if (trimmed.isNotEmpty()) knownNames.add(trimmed)
                    }
                }
                prepared = deduplicateAppGroups(app.groups, knownNames)
            }
        }

        throw DeviceServiceErrors.rpcError(
            message = "导入本地规则失败：规则组名称冲突",
            rpcCode = "RULE_NAME_DUPLICATE",
            targetOrigin = origin,
        )
    }

    /** 取消当前进行中的底层请求（用于连接/切换快照时丢弃旧响应）。 */
    fun cancelActiveRequest() {
        transport.cancelActive()
    }

    override fun close() {
        transport.close()
    }

    private fun appendLocalRulesInternal(
        appId: String,
        appName: String?,
        groupCount: Int,
        expectedRuleCounts: List<Int>,
        sourceJson: String,
    ): LocalRulesAppendResponse {
        val currentOrigin = requireConnectedOrigin()
        parseJsonOrThrow(sourceJson, "appendRules", currentOrigin)

        val payload = buildJsonObject {
            put("subsId", -2)
            put("groupType", 2)
            put("appId", appId)
            put("source", sourceJson)
        }.toString()

        val response = postRaw(
            currentOrigin = currentOrigin,
            methodName = "appendRules",
            bodyJson = payload,
            profile = RequestProfile.STANDARD,
            allowTransientRetry = false,
        )
        ensureSuccessStatus(response, "appendRules", currentOrigin)
        val element = parseJsonOrThrow(
            response.body.toString(Charsets.UTF_8),
            "appendRules",
            currentOrigin,
        )
        checkRpcError(element, "appendRules", currentOrigin)

        if (element !is JsonArray || element.size != groupCount) {
            throw DeviceServiceErrors.incompleteAppendResult(currentOrigin)
        }
        var addedRules = 0
        element.forEachIndexed { index, groupElement ->
            val group = groupElement as? JsonObject
                ?: throw DeviceServiceErrors.incompleteAppendResult(currentOrigin)
            val key = group["key"]
            val keyIsInteger = key is JsonPrimitive &&
                key !is JsonNull &&
                !key.isString &&
                key.content.toLongOrNull() != null
            if (!keyIsInteger) {
                throw DeviceServiceErrors.incompleteAppendResult(currentOrigin)
            }
            val rules = group["rules"] as? JsonArray
                ?: throw DeviceServiceErrors.incompleteAppendResult(currentOrigin)
            if (rules.size != expectedRuleCounts[index]) {
                throw DeviceServiceErrors.incompleteAppendResult(currentOrigin)
            }
            addedRules += rules.size
        }

        return LocalRulesAppendResponse(
            ok = true,
            action = "append",
            appId = appId,
            appName = appName,
            addedGroups = element.size,
            addedRules = addedRules,
            skippedDuplicates = 0,
        )
    }

    private fun refreshKnownGroupNames(
        appId: String,
        knownNames: MutableSet<String>,
    ): List<String>? = try {
        val names = getLocalGroupNames(appId)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        knownNames.addAll(names)
        names
    } catch (_: Exception) {
        null
    }

    private data class PreparedGroups(
        val groups: List<JsonObject>,
        val renamedGroups: List<RenamedRuleGroup>,
    )

    private fun deduplicateAppGroups(
        groups: List<JsonObject>,
        existingNames: Set<String>,
    ): PreparedGroups {
        val rawNames = groups.map { group -> stringField(group, "name").orEmpty().trim() }
        val deduplicated = deduplicateGroupNames(rawNames, existingNames)
        val renamedGroups = groups.mapIndexed { index, group ->
            renameGroup(group, deduplicated.names[index])
        }
        return PreparedGroups(groups = renamedGroups, renamedGroups = deduplicated.renamedGroups)
    }

    private fun renameGroup(group: JsonObject, name: String): JsonObject {
        val original = stringField(group, "name")
        if (original == name) return group
        return buildJsonObject {
            group.forEach { (key, value) ->
                put(key, if (key == "name") JsonPrimitive(name) else value)
            }
            if (!group.containsKey("name")) {
                put("name", name)
            }
        }
    }

    private fun buildAppSourceJson(app: LocalRulesAppDraft, groups: List<JsonObject>): String =
        buildJsonObject {
            put("id", app.id)
            if (app.name != null) put("name", app.name)
            putJsonArray("groups") { groups.forEach { add(it) } }
        }.toString()

    private fun postJsonRequest(
        methodName: String,
        bodyJson: String,
        profile: RequestProfile = RequestProfile.STANDARD,
        allowTransientRetry: Boolean = true,
    ): JsonElement {
        val currentOrigin = requireConnectedOrigin()
        val response = postRaw(currentOrigin, methodName, bodyJson, profile, allowTransientRetry)
        ensureSuccessStatus(response, methodName, currentOrigin)
        val element = parseJsonOrThrow(response.body.toString(Charsets.UTF_8), methodName, currentOrigin)
        checkRpcError(element, methodName, currentOrigin)
        return element
    }

    private fun postJsonText(
        methodName: String,
        bodyJson: String,
        profile: RequestProfile = RequestProfile.STANDARD,
        allowTransientRetry: Boolean = true,
        requireJsonObject: Boolean = false,
    ): String {
        val currentOrigin = requireConnectedOrigin()
        val response = postRaw(currentOrigin, methodName, bodyJson, profile, allowTransientRetry)
        ensureSuccessStatus(response, methodName, currentOrigin)
        val text = response.body.toString(Charsets.UTF_8)
        val element = parseJsonOrThrow(text, methodName, currentOrigin)
        checkRpcError(element, methodName, currentOrigin)
        if (requireJsonObject && element !is JsonObject) {
            throw DeviceServiceErrors.invalidResponse("设备接口 $methodName 返回的数据格式不正确", currentOrigin)
        }
        return text
    }

    private fun postRaw(
        currentOrigin: String,
        methodName: String,
        bodyJson: String,
        profile: RequestProfile,
        allowTransientRetry: Boolean,
    ): DeviceHttpResponse {
        val timing = timingFor(profile)
        val request = DeviceHttpRequest(
            origin = currentOrigin,
            path = "/api/$methodName",
            bodyJson = bodyJson,
            connectTimeoutMs = timing.connectTimeoutMs,
            readTimeoutMs = timing.readTimeoutMs,
            watchdogTimeoutMs = timing.watchdogTimeoutMs,
        )

        var attempt = 0
        while (true) {
            try {
                return transport.execute(request)
            } catch (e: IOException) {
                if (e is SocketTimeoutException) {
                    throw DeviceServiceErrors.timeout(currentOrigin, e.message)
                }
                if (isRetriableNetworkAbort(e) && allowTransientRetry && attempt == 0) {
                    attempt += 1
                    continue
                }
                throw mapNetworkFailure(currentOrigin, e)
            }
        }
    }

    private fun timingFor(profile: RequestProfile): RequestTiming = when (profile) {
        RequestProfile.HANDSHAKE -> RequestTiming(
            connectTimeoutMs = timeouts.handshakeConnectMs,
            readTimeoutMs = timeouts.handshakeReadMs,
            watchdogTimeoutMs = timeouts.handshakeReadMs + timeouts.watchdogGraceMs,
        )
        RequestProfile.STANDARD -> RequestTiming(
            connectTimeoutMs = timeouts.standardConnectMs,
            readTimeoutMs = timeouts.standardReadMs,
            watchdogTimeoutMs = timeouts.standardReadMs + timeouts.watchdogGraceMs,
        )
        RequestProfile.SCREENSHOT -> RequestTiming(
            connectTimeoutMs = timeouts.screenshotConnectMs,
            readTimeoutMs = timeouts.screenshotReadMs,
            watchdogTimeoutMs = timeouts.screenshotReadMs + timeouts.watchdogGraceMs,
        )
    }

    private fun ensureSuccessStatus(
        response: DeviceHttpResponse,
        methodName: String,
        currentOrigin: String,
    ) {
        if (response.statusCode !in 200..299) {
            throw DeviceServiceErrors.httpStatusError(methodName, response.statusCode, currentOrigin)
        }
    }

    private fun parseJsonOrThrow(
        text: String,
        methodName: String,
        currentOrigin: String,
    ): JsonElement {
        val element = try {
            json.parseToJsonElement(text)
        } catch (_: Exception) {
            throw DeviceServiceErrors.invalidResponse("设备接口 $methodName 返回的不是合法 JSON", currentOrigin)
        }
        // kotlinx.serialization 的树解析器会把裸字符串当标量接受；接口响应只可能是对象或数组。
        if (element !is JsonObject && element !is JsonArray) {
            throw DeviceServiceErrors.invalidResponse("设备接口 $methodName 返回的不是合法 JSON", currentOrigin)
        }
        return element
    }

    /**
     * GKD 常用 HTTP 200 + `{ "code", "message", "__error": true }` 表示业务失败。
     * 所有 JSON 响应统一在此识别并转为 `RPC_ERROR`。
     */
    private fun checkRpcError(
        element: JsonElement,
        methodName: String,
        currentOrigin: String,
    ) {
        val obj = element as? JsonObject ?: return
        val errorFlag = (obj["__error"] as? JsonPrimitive)?.booleanOrNull == true
        val hasCodeAndMessage = obj.containsKey("code") && obj.containsKey("message")
        if (!errorFlag && !hasCodeAndMessage) return

        val rpcCode = (obj["code"] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val message = (obj["message"] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "设备接口 $methodName 返回业务错误"
        throw DeviceServiceErrors.rpcError(
            message = message,
            rpcCode = rpcCode,
            targetOrigin = currentOrigin,
        )
    }

    private fun parseSnapshotSummary(element: JsonElement): DeviceSnapshotSummary? {
        val obj = element as? JsonObject ?: return null
        val id = numericLong(obj, "id") ?: return null
        val appInfo = (obj["appInfo"] as? JsonObject)?.let { infoElement ->
            try {
                json.decodeFromJsonElement(SnapshotAppInfo.serializer(), infoElement)
            } catch (_: Exception) {
                null
            }
        }
        return DeviceSnapshotSummary(
            id = id,
            appId = stringField(obj, "appId") ?: "",
            activityId = stringField(obj, "activityId"),
            screenWidth = numericInt(obj, "screenWidth") ?: 0,
            screenHeight = numericInt(obj, "screenHeight") ?: 0,
            isLandscape = booleanField(obj, "isLandscape") ?: false,
            appInfo = appInfo,
            appName = stringField(obj, "appName"),
            appVersionName = stringField(obj, "appVersionName"),
            appVersionCode = numericLong(obj, "appVersionCode"),
        )
    }

    private fun stringField(obj: JsonObject, key: String): String? {
        val primitive = obj[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull || !primitive.isString) return null
        return primitive.content
    }

    private fun numericLong(obj: JsonObject, key: String): Long? {
        val primitive = obj[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        return primitive.content.toLongOrNull()
    }

    private fun numericInt(obj: JsonObject, key: String): Int? {
        val primitive = obj[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        return primitive.content.toIntOrNull()
    }

    private fun booleanField(obj: JsonObject, key: String): Boolean? {
        val primitive = obj[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        return primitive.booleanOrNull
    }

    private fun requireConnectedOrigin(): String =
        origin ?: throw DeviceServiceErrors.invalidAddress("尚未连接设备，请先填写设备地址并连接")

    private fun validateSubscriptionDraft(root: JsonElement, currentOrigin: String) {
        if (root !is JsonObject) {
            throw DeviceServiceErrors.invalidResponse("测试订阅必须是 JSON 对象", currentOrigin)
        }
        val apps = root["apps"]
        if (apps !is JsonArray) {
            throw DeviceServiceErrors.invalidResponse("测试订阅缺少 apps 数组", currentOrigin)
        }
        apps.forEachIndexed { appIndex, appElement ->
            val app = appElement as? JsonObject
                ?: throw DeviceServiceErrors.invalidResponse("apps[$appIndex] 必须是对象", currentOrigin)
            val id = app["id"]
            if (id != null && id !is JsonNull && (id !is JsonPrimitive || !id.isString)) {
                throw DeviceServiceErrors.invalidResponse("apps[$appIndex].id 必须是字符串", currentOrigin)
            }
            val name = app["name"]
            if (name != null && name !is JsonNull && (name !is JsonPrimitive || !name.isString)) {
                throw DeviceServiceErrors.invalidResponse("apps[$appIndex].name 必须是字符串", currentOrigin)
            }
            val groups = app["groups"] as? JsonArray
                ?: throw DeviceServiceErrors.invalidResponse("apps[$appIndex].groups 必须是数组", currentOrigin)
            groups.forEachIndexed { groupIndex, groupElement ->
                val group = groupElement as? JsonObject
                    ?: throw DeviceServiceErrors.invalidResponse(
                        "apps[$appIndex].groups[$groupIndex] 必须是对象",
                        currentOrigin,
                    )
                val rules = group["rules"] as? JsonArray
                    ?: throw DeviceServiceErrors.invalidResponse(
                        "apps[$appIndex].groups[$groupIndex].rules 必须是数组",
                        currentOrigin,
                    )
                rules.forEachIndexed { ruleIndex, ruleElement ->
                    if (ruleElement !is JsonObject) {
                        throw DeviceServiceErrors.invalidResponse(
                            "apps[$appIndex].groups[$groupIndex].rules[$ruleIndex] 必须是对象",
                            currentOrigin,
                        )
                    }
                }
            }
        }
    }

    private enum class RequestProfile { HANDSHAKE, STANDARD, SCREENSHOT }

    private data class RequestTiming(
        val connectTimeoutMs: Int,
        val readTimeoutMs: Int,
        val watchdogTimeoutMs: Int,
    )

    companion object {
        const val MAX_DUPLICATE_NAME_ATTEMPTS = 5

        private val DEFAULT_JSON = Json {
            ignoreUnknownKeys = true
            isLenient = false
        }

        private fun idBody(id: Long): String = buildJsonObject { put("id", id) }.toString()
    }
}

private fun DeviceServiceException.withTargetOrigin(resolvedOrigin: String?): DeviceServiceException {
    if (resolvedOrigin == null || error.targetOrigin != null) return this
    return DeviceServiceException(error.copy(targetOrigin = resolvedOrigin))
}

/** 对齐 BridgeHttpHelper.isRetriableNetworkAbort：仅识别瞬断关键词。 */
internal fun isRetriableNetworkAbort(cause: Throwable?): Boolean {
    if (cause == null) return false
    val builder = StringBuilder()
    var current: Throwable? = cause
    var depth = 0
    while (current != null && depth < 4) {
        current.message?.let { builder.append(it.lowercase(Locale.ROOT)).append(' ') }
        current = current.cause
        depth += 1
    }
    val text = builder.toString()
    return text.contains("software caused connection abort") ||
        text.contains("connection reset") ||
        text.contains("broken pipe")
}

private fun mapNetworkFailure(currentOrigin: String, e: IOException): DeviceServiceException {
    val detailBuilder = StringBuilder()
    detailBuilder.append(e.message ?: e.javaClass.simpleName)
    var cause = e.cause
    var depth = 0
    while (cause != null && depth < 3) {
        if (!cause.message.isNullOrBlank()) {
            detailBuilder.append("；").append(cause.message)
        }
        cause = cause.cause
        depth += 1
    }
    val detail = detailBuilder.toString()
    val lower = detail.lowercase(Locale.ROOT)

    if (lower.contains("timed out") || lower.contains("timeout")) {
        return DeviceServiceErrors.timeout(currentOrigin, detail)
    }
    val refused = e is ConnectException ||
        lower.contains("connection refused") ||
        lower.contains("connectexception")
    if (refused) {
        return DeviceServiceErrors.connectionRefused(currentOrigin, detail)
    }
    return DeviceServiceErrors.unreachable(currentOrigin, detail)
}

internal fun isSnapshotMissingOrDeleted(error: DeviceServiceError): Boolean {
    if (error.code != DeviceServiceErrorCode.RPC_ERROR) return false
    val code = error.rpcCode?.trim()?.uppercase(Locale.ROOT).orEmpty()
    val message = error.message
    val text = "$code $message".uppercase(Locale.ROOT)
    return code == "SNAPSHOT_NOT_FOUND" ||
        text.contains("SNAPSHOT_NOT_FOUND") ||
        text.contains("SNAPSHOT_MISSING_OR_DELETED") ||
        text.contains("SNAPSHOTMISSINGORDELETED") ||
        (message.contains("快照") && (message.contains("不存在") || message.contains("已删除")))
}

internal fun isRuleNameDuplicateError(error: DeviceServiceError): Boolean {
    val code = if (error.code == DeviceServiceErrorCode.RPC_ERROR) {
        error.rpcCode?.trim()?.uppercase(Locale.ROOT).orEmpty()
    } else {
        ""
    }
    val message = error.message
    val text = "$code $message".uppercase(Locale.ROOT)
    return code == "RULE_NAME_DUPLICATE" ||
        text.contains("RULE_NAME_DUPLICATE") ||
        text.contains("RULENAMEDUPLICATE") ||
        message.contains("已存在同名") ||
        message.contains("already exists", ignoreCase = true)
}

internal fun extractDuplicateGroupNames(message: String): List<String> {
    val names = LinkedHashSet<String>()
    val patterns = listOf(
        Regex("「([^」]+)」"),
        Regex("[“\"]([^”\"]+)[”\"]"),
    )
    for (pattern in patterns) {
        for (match in pattern.findAll(message)) {
            val name = match.groupValues[1].trim()
            if (name.isNotEmpty()) names.add(name)
        }
    }
    return names.toList()
}
