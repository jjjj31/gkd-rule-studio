package com.gkdrulebuilder.android.ai

import com.gkdrulebuilder.android.domain.ai.AiMaxTokensField
import com.gkdrulebuilder.android.domain.ai.AiModelConfig
import com.gkdrulebuilder.android.domain.ai.buildAiThinkingParams
import com.gkdrulebuilder.android.domain.ai.normalizeAiConfig
import com.gkdrulebuilder.android.domain.ai.resolveAiMaxTokensField
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

enum class AiErrorCategory(val wire: String) {
    NETWORK("network"),
    HTTP("http"),
    AUTH("auth"),
    PARSE("parse"),
    SERVER("server"),
    UNKNOWN("unknown"),
}

data class AiConnectionDiagnosis(
    val category: AiErrorCategory,
    val message: String,
    val hint: String,
)

open class AiServiceException(message: String) : Exception(message)

class AiHttpStatusException(
    val status: Int,
    val responseBody: String,
    message: String,
) : AiServiceException(message)

sealed interface AiMessageContent {
    data class Text(val text: String) : AiMessageContent

    data class Parts(val parts: List<AiContentPart>) : AiMessageContent
}

sealed interface AiContentPart {
    data class Text(val text: String) : AiContentPart

    data class ImageUrl(val url: String) : AiContentPart
}

data class AiChatMessage(
    val role: String,
    val content: AiMessageContent,
) {
    companion object {
        fun text(role: String, text: String): AiChatMessage =
            AiChatMessage(role = role, content = AiMessageContent.Text(text))

        fun user(text: String, imageUrl: String? = null): AiChatMessage {
            val trimmedImageUrl = imageUrl?.trim().orEmpty()
            if (trimmedImageUrl.isEmpty()) {
                return AiChatMessage(role = "user", content = AiMessageContent.Text(text))
            }
            return AiChatMessage(
                role = "user",
                content = AiMessageContent.Parts(
                    listOf(
                        AiContentPart.Text(text),
                        AiContentPart.ImageUrl(trimmedImageUrl),
                    ),
                ),
            )
        }
    }
}

data class AiTokenUsage(
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val totalTokens: Int? = null,
)

data class AiConnectionTestResult(
    val ok: Boolean,
    val status: Int,
    val message: String,
    val diagnosis: AiConnectionDiagnosis? = null,
)

data class AiChatCompletionResult(
    val content: String,
    val finishReason: String,
    val usage: AiTokenUsage?,
    val httpStatus: Int,
    val elapsedMs: Long,
    val maxTokens: Int,
    val thinkingDowngraded: Boolean,
    val multimodalDowngraded: Boolean,
    val maxTokensRaised: Boolean,
    val adjustments: AiAutoTunePatch,
    val rawResponse: String,
)

data class AiHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String? = null,
    val timeoutMs: Int,
)

data class AiHttpRawResponse(
    val status: Int,
    val body: String,
)

fun interface AiHttpTransport {
    fun execute(request: AiHttpRequest): AiHttpRawResponse
}

class HttpUrlConnectionAiTransport : AiHttpTransport {
    override fun execute(request: AiHttpRequest): AiHttpRawResponse {
        var connection: HttpURLConnection? = null
        return try {
            val opened = URL(request.url).openConnection() as? HttpURLConnection
                ?: throw AiServiceException("仅支持 http(s) 网络请求：${request.url}")
            connection = opened
            opened.requestMethod = request.method
            opened.connectTimeout = request.timeoutMs.coerceAtLeast(1)
            opened.readTimeout = request.timeoutMs.coerceAtLeast(1)
            opened.useCaches = false
            opened.instanceFollowRedirects = true
            request.headers.forEach { (key, value) -> opened.setRequestProperty(key, value) }
            val body = request.body
            if (body != null) {
                opened.doOutput = true
                val bytes = body.toByteArray(Charsets.UTF_8)
                opened.outputStream.use { it.write(bytes) }
            }
            val status = opened.responseCode
            val stream = if (status in 200..299) opened.inputStream else opened.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            AiHttpRawResponse(status = status, body = text)
        } catch (cause: SocketTimeoutException) {
            val seconds = (request.timeoutMs / 1000.0).roundToInt().coerceAtLeast(1)
            throw AiServiceException("模型请求超时：已等待 $seconds 秒")
        } catch (cause: AiServiceException) {
            throw cause
        } catch (cause: IOException) {
            val detail = cause.message?.trim().orEmpty().ifEmpty { cause.javaClass.simpleName }
            throw AiServiceException("网络连接失败：$detail")
        } catch (cause: Exception) {
            val detail = cause.message?.trim().orEmpty().ifEmpty { cause.javaClass.simpleName }
            throw AiServiceException("网络连接失败：$detail")
        } finally {
            connection?.disconnect()
        }
    }
}

private const val AI_FALLBACK_MAX_TOKENS = 8192
private const val AI_MIN_MAX_TOKENS = 1024
private const val AI_MAX_MAX_TOKENS = 131072
private const val AI_MAX_SELF_HEAL_ATTEMPTS = 8

private val ZERO_WIDTH_PATTERN = Regex("[\\u200B-\\u200D\\u2060\\uFEFF]")
private val FULL_WIDTH_PATTERN = Regex("[\\uFF01-\\uFF5E]")
private val SCHEME_PREFIX_PATTERN = Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE)
private val HTTP_PREFIX_PATTERN = Regex("^https?://", RegexOption.IGNORE_CASE)
private val LOCAL_HOST_PATTERN = Regex("""^(?:localhost|127\.0\.0\.1|0\.0\.0\.0|::1)$""", RegexOption.IGNORE_CASE)
private val HOST_SPLIT_PATTERN = Regex("[/:?#]")
private val MULTI_SLASH_PATTERN = Regex("/{2,}")
private val TRAILING_SLASH_PATTERN = Regex("""/+$""")
private val DUPLICATE_VERSION_PATTERN = Regex("""/+(v\d+(?:beta)?)(?:/+\1)+(?=/|$)""", RegexOption.IGNORE_CASE)
private val ANTHROPIC_PATH_PATTERN = Regex("(^|/)anthropic(/|$)", RegexOption.IGNORE_CASE)
private val MESSAGES_END_PATTERN = Regex("""/messages$""", RegexOption.IGNORE_CASE)
private val RESPONSES_END_PATTERN = Regex("""/responses$""", RegexOption.IGNORE_CASE)
private val CHAT_COMPLETIONS_END_PATTERN = Regex("""/chat/completions$""", RegexOption.IGNORE_CASE)
private val VENDOR_SHORT_PATH_PATTERN = Regex("""^/(?:v\d+(?:beta)?|api|openai|compatible-mode)$""", RegexOption.IGNORE_CASE)

private val WHITESPACE_PATTERN = Regex("\\s+")
private val THINKING_PARAM_PATTERN = Regex("(reasoning_effort|enable_thinking|thinking_budget|thinking)", RegexOption.IGNORE_CASE)
private val THINKING_REJECTION_PATTERN = Regex(
    "(unknown|unsupported|not\\s+support|invalid|unrecognized|unexpected|extra|illegal|" +
        "too\\s+(?:small|large)|at\\s+least|minimum|greater|400|不允许|不支持|未知|无效|disabled|至少|最小|超出)",
    RegexOption.IGNORE_CASE,
)
private val MAX_TOKENS_KEY_PATTERN = Regex(
    "(max_tokens|max_completion_tokens|max\\s+output|output\\s+tokens|maximum\\s+context|context\\s+length)",
    RegexOption.IGNORE_CASE,
)
private val MAX_TOKENS_REJECTION_PATTERN = Regex(
    "(400|invalid|unsupported|not\\s+support|too\\s+large|too\\s+small|exceed|maximum|minimum|limit|" +
        "out\\s+of\\s+range|must\\s+be\\s+(?:less|greater)|at\\s+least|greater|不能超过|超出|无效|至少|最小)",
    RegexOption.IGNORE_CASE,
)
private val PREFERS_COMPLETION_FIELD_PATTERN = Regex(
    "(?:use|instead|请使用)[^.\\n]{0,40}max_completion_tokens",
    RegexOption.IGNORE_CASE,
)
private val PREFERS_LEGACY_FIELD_PATTERN = Regex(
    "(?:use|instead|请使用)[^.\\n]{0,40}max_tokens",
    RegexOption.IGNORE_CASE,
)
private val TEST_RETRY_FIELD_HINT_PATTERN = Regex("max_completion_tokens", RegexOption.IGNORE_CASE)
private val TEST_RETRY_SIZE_HINT_PATTERN = Regex(
    "(at\\s+least|minimum|too\\s+small|greater|>=|至少|最小)",
    RegexOption.IGNORE_CASE,
)
private val MULTIMODAL_RETRY_PATTERN = Regex(
    "(^|\\D)(400|404|415|422)(\\D|$)|image_url|image|vision|multimodal|unsupported|not\\s+support",
    RegexOption.IGNORE_CASE,
)
private val MAX_TOKENS_LIMIT_PATTERNS = listOf(
    Regex("maximum(?:\\s+(?:context\\s+length|output|tokens?))?\\s*(?:is|of|=|:)?\\s*(\\d{3,7})", RegexOption.IGNORE_CASE),
    Regex("max(?:imum)?\\s+(?:context\\s+length|output\\s+tokens?|tokens?)\\s*(?:is|of|=|:)?\\s*(\\d{3,7})", RegexOption.IGNORE_CASE),
    Regex("(?:limited|limit)\\s+(?:to|is|of)\\s*(\\d{3,7})", RegexOption.IGNORE_CASE),
    Regex("最大(?:值|长度|输出)?\\s*(?:为|是|:)?\\s*(\\d{3,7})"),
)

private data class VendorBasePath(
    val matches: (String) -> Boolean,
    val path: String,
)

private val VENDOR_BASE_PATHS = listOf(
    VendorBasePath({ host -> host == "open.bigmodel.cn" }, "/api/paas/v4"),
    VendorBasePath({ host -> host.endsWith(".volces.com") || host == "volces.com" }, "/api/v3"),
    VendorBasePath({ host -> host == "dashscope.aliyuncs.com" }, "/compatible-mode/v1"),
    VendorBasePath({ host -> host == "generativelanguage.googleapis.com" }, "/v1beta/openai"),
    VendorBasePath({ host -> host == "openrouter.ai" || host.endsWith(".openrouter.ai") }, "/api/v1"),
    VendorBasePath({ host -> host == "api.groq.com" }, "/openai/v1"),
    VendorBasePath({ host -> host == "api.fireworks.ai" }, "/inference/v1"),
    VendorBasePath({ host -> host == "api.perplexity.ai" }, ""),
    VendorBasePath(
        { host ->
            host == "api.openai.com" ||
                host == "api.deepseek.com" ||
                host == "api.moonshot.cn" ||
                host == "api.siliconflow.cn" ||
                host == "api.mistral.ai" ||
                host == "api.x.ai" ||
                host == "api.together.xyz"
        },
        "/v1",
    ),
)

private fun normalizeUrlCharacters(value: String): String {
    val withoutZeroWidth = ZERO_WIDTH_PATTERN.replace(value, "")
    val converted = FULL_WIDTH_PATTERN.replace(withoutZeroWidth) { match ->
        (match.value[0].code - 0xFEE0).toChar().toString()
    }
    return converted.replace('\u3000', ' ').trim()
}

private fun collapseDuplicateVersionSegments(path: String): String =
    DUPLICATE_VERSION_PATTERN.replace(path, "/$1")

/** 清洗用户粘贴的 Base URL：全角/零宽字符、重复版本段、常见厂商默认路径。 */
fun normalizeAiBaseUrl(baseURL: String): String {
    var value = normalizeUrlCharacters(baseURL)
    if (value.isEmpty()) return ""
    if (SCHEME_PREFIX_PATTERN.containsMatchIn(value) && !HTTP_PREFIX_PATTERN.containsMatchIn(value)) {
        throw AiServiceException("Base URL 仅支持 http(s) 协议")
    }
    if (!HTTP_PREFIX_PATTERN.containsMatchIn(value)) {
        val hostPart = if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end > 0) value.substring(1, end) else value
        } else {
            value.split(HOST_SPLIT_PATTERN).firstOrNull().orEmpty()
        }
        val scheme = if (LOCAL_HOST_PATTERN.matches(hostPart)) "http" else "https"
        value = "$scheme://$value"
    }

    val uri = try {
        URI(value)
    } catch (_: Exception) {
        throw AiServiceException("Base URL 格式不正确，请填写完整的 http(s) 地址")
    }
    val scheme = uri.scheme?.lowercase().orEmpty()
    val rawHost = uri.host?.lowercase()?.removeSurrounding("[", "]").orEmpty()
    if ((scheme != "http" && scheme != "https") || rawHost.isEmpty()) {
        throw AiServiceException("Base URL 格式不正确，请填写完整的 http(s) 地址")
    }

    var path = (uri.rawPath ?: "")
        .replace(MULTI_SLASH_PATTERN, "/")
        .replace(TRAILING_SLASH_PATTERN, "")
    path = collapseDuplicateVersionSegments(path)

    if (
        rawHost == "api.anthropic.com" ||
        ANTHROPIC_PATH_PATTERN.containsMatchIn(path) ||
        MESSAGES_END_PATTERN.containsMatchIn(path)
    ) {
        throw AiServiceException(
            "检测到 Anthropic 原生接口路径（/messages 或 /anthropic）。本工具仅支持 OpenAI 兼容的 " +
                "/chat/completions，请改填 .../v1 或服务商的 compatible-mode 地址。",
        )
    }
    if (RESPONSES_END_PATTERN.containsMatchIn(path)) {
        throw AiServiceException(
            "检测到 OpenAI Responses 端点（/responses）。请把 Base URL 改为 .../v1，本工具使用 /chat/completions。",
        )
    }

    if (path.isEmpty()) path = "/"

    if (!CHAT_COMPLETIONS_END_PATTERN.containsMatchIn(path)) {
        val vendor = VENDOR_BASE_PATHS.firstOrNull { item -> item.matches(rawHost) }
        if (vendor != null) {
            if (path == "/") {
                path = vendor.path.ifEmpty { "/" }
            } else if (vendor.path.isNotEmpty() && VENDOR_SHORT_PATH_PATTERN.matches(path)) {
                path = vendor.path
            }
        } else if (path == "/") {
            path = "/v1"
        }
    }

    path = collapseDuplicateVersionSegments(path)

    val port = uri.port
    val isDefaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
    val hostForUrl = if (rawHost.contains(':')) "[$rawHost]" else rawHost
    val userInfo = uri.rawUserInfo?.let { "$it@" } ?: ""
    val portPart = if (port != -1 && !isDefaultPort) ":$port" else ""
    val rebuiltPath = if (path.startsWith("/")) path else "/$path"
    return "$scheme://$userInfo$hostForUrl$portPart$rebuiltPath".replace(TRAILING_SLASH_PATTERN, "")
}

fun buildChatCompletionsUrl(baseURL: String): String {
    val normalized = normalizeAiBaseUrl(baseURL)
    if (normalized.isEmpty()) return ""
    if (CHAT_COMPLETIONS_END_PATTERN.containsMatchIn(normalized)) return normalized
    return "$normalized/chat/completions"
}

fun buildAiModelsUrl(baseURL: String): String {
    val chatUrl = buildChatCompletionsUrl(baseURL)
    if (chatUrl.isEmpty()) return ""
    return chatUrl.replace(Regex("""/chat/completions$""", RegexOption.IGNORE_CASE), "/models")
}

private fun summarizeTextForLog(text: String): String {
    val compact = WHITESPACE_PATTERN.replace(text, " ").trim()
    if (compact.isEmpty()) return "<empty>"
    if (compact.length <= 420) return compact
    return compact.take(240) + " ... " + compact.takeLast(160)
}

fun parseAiModelsResponse(text: String): List<String> {
    val parsed = parseJsonElement(text)
        ?: throw AiServiceException("模型列表响应不是有效 JSON：${summarizeTextForLog(text)}")
    val items: List<JsonElement> = when {
        parsed is JsonArray -> parsed
        parsed is JsonObject -> when {
            parsed["data"] is JsonArray -> parsed["data"] as JsonArray
            parsed["models"] is JsonArray -> parsed["models"] as JsonArray
            else -> emptyList()
        }
        else -> emptyList()
    }
    return items.mapNotNull { item ->
        val id = when (item) {
            is JsonPrimitive -> if (item.isString) item.content.trim() else ""
            is JsonObject -> firstNonEmptyString(
                jsonStringValue(item["id"]),
                jsonStringValue(item["name"]),
                jsonStringValue(item["model"]),
            )
            else -> ""
        }
        id.ifEmpty { null }
    }.distinct().sorted()
}

private fun jsonStringValue(element: JsonElement?): String? {
    val primitive = element as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.content
}

private fun firstNonEmptyString(vararg values: String?): String {
    for (value in values) {
        if (!value.isNullOrBlank()) return value
    }
    return ""
}

private fun errorMessageOf(cause: Throwable): String =
    cause.message?.takeIf { it.isNotBlank() } ?: cause.javaClass.simpleName

fun categorizeAiError(cause: Throwable): AiConnectionDiagnosis =
    categorizeAiErrorMessage(errorMessageOf(cause))

fun categorizeAiError(message: String): AiConnectionDiagnosis =
    categorizeAiErrorMessage(message)

fun categorizeAiErrorMessage(message: String): AiConnectionDiagnosis {
    val lower = message.lowercase()

    if (Regex("finish_reason=length|输出被截断|输出上限").containsMatchIn(message)) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.SERVER,
            message = message,
            hint = "模型输出被截断，已尝试自动提高输出上限。若仍失败，请换用输出上限更高的模型或缩短 Prompt。",
        )
    }

    if (
        Regex("(max_tokens|max_completion_tokens)", RegexOption.IGNORE_CASE).containsMatchIn(message) &&
        Regex("(too large|unsupported|not support|invalid|maximum|exceed|limit)", RegexOption.IGNORE_CASE)
            .containsMatchIn(message)
    ) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.HTTP,
            message = message,
            hint = "服务端拒绝了当前输出上限，已自动回退并记住该模型的上限。若仍失败，请检查模型名是否支持 Chat Completions。",
        )
    }

    if (
        THINKING_PARAM_PATTERN.containsMatchIn(message) &&
        Regex("(unknown|unsupported|not support|invalid|unrecognized|不允许|不支持)", RegexOption.IGNORE_CASE)
            .containsMatchIn(message)
    ) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.HTTP,
            message = message,
            hint = "服务端不接受该思考参数，已自动改为不发送思考字段并记住。可尝试把思考档位设为「跟随默认」。",
        )
    }

    if (
        lower.contains("api key") ||
        lower.contains("apikey") ||
        lower.contains("invalid key") ||
        lower.contains("unauthorized") ||
        lower.contains("403") ||
        lower.contains("401")
    ) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.AUTH,
            message = message,
            hint = "API Key 无效或被拒绝，请检查是否填写正确。某些服务商需要添加 sk- 前缀。",
        )
    }

    if (
        lower.contains("404") ||
        lower.contains("not found") ||
        lower.contains("500") ||
        lower.contains("502") ||
        lower.contains("503") ||
        lower.contains("service unavailable")
    ) {
        if (lower.contains("404") || lower.contains("not found")) {
            return AiConnectionDiagnosis(
                category = AiErrorCategory.HTTP,
                message = message,
                hint = "接口地址不存在（HTTP 404），检查 Base URL 路径。常见问题：缺少 /v1/ 路径段。",
            )
        }
        return AiConnectionDiagnosis(
            category = AiErrorCategory.SERVER,
            message = message,
            hint = "服务端返回了错误响应，请稍后重试或检查模型是否可用。",
        )
    }

    if (
        lower.contains("400") ||
        lower.contains("bad request") ||
        lower.contains("invalid_request_error")
    ) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.HTTP,
            message = message,
            hint = "服务端拒绝了请求（HTTP 400）。上方已附响应体原文；请检查 Base URL、模型名、思考档位与账号权限。",
        )
    }

    if (
        lower.contains("429") ||
        lower.contains("rate limit") ||
        lower.contains("too many requests")
    ) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.SERVER,
            message = message,
            hint = "请求过于频繁或额度不足（HTTP 429），请稍后重试或检查账号额度。",
        )
    }

    if (
        lower.contains("timeout") ||
        lower.contains("timed out") ||
        lower.contains("请求超时")
    ) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.NETWORK,
            message = message,
            hint = "请求超时，模型响应过慢或网络不稳定。可增大超时时间，或换用响应更快的模型。",
        )
    }

    if (
        lower.contains("network") ||
        lower.contains("econnrefused") ||
        lower.contains("econnreset") ||
        lower.contains("enotfound") ||
        lower.contains("fetch failed") ||
        lower.contains("abort") ||
        lower.contains("socket") ||
        lower.contains("网络连接失败")
    ) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.NETWORK,
            message = message,
            hint = "网络连接失败，请检查设备网络和 Base URL 是否正确。若在手机上使用，确认手机能访问该地址。",
        )
    }

    if (
        lower.contains("parse") ||
        lower.contains("json") ||
        lower.contains("json5")
    ) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.PARSE,
            message = message,
            hint = "AI 返回内容格式异常，不是有效的 JSON5 规则。可在调试日志中查看原始响应，或重试生成。",
        )
    }

    if (
        lower.contains("image_url") ||
        lower.contains("multimodal") ||
        lower.contains("vision") ||
        lower.contains("not support") ||
        lower.contains("unsupported")
    ) {
        return AiConnectionDiagnosis(
            category = AiErrorCategory.SERVER,
            message = message,
            hint = "当前模型不支持图片识别（多模态），已自动降级为纯文本重试。可换用支持多模态的模型。",
        )
    }

    return AiConnectionDiagnosis(
        category = AiErrorCategory.UNKNOWN,
        message = message,
        hint = "未知错误，请查看调试日志获取详细信息。",
    )
}

private fun firstNonEmptyErrorField(vararg values: JsonElement?): String {
    for (element in values) {
        val primitive = element as? JsonPrimitive ?: continue
        if (primitive is JsonNull) continue
        if (!primitive.isString && primitive.booleanOrNull != null) continue
        val text = primitive.content.trim()
        if (text.isNotEmpty()) return text
    }
    return ""
}

private fun extractJsonErrorDetail(parsed: JsonObject): String {
    val errorElement = parsed["error"]
    if (errorElement is JsonPrimitive && errorElement.isString) {
        return errorElement.content.trim()
    }
    if (errorElement is JsonObject) {
        val message = firstNonEmptyErrorField(
            errorElement["message"],
            errorElement["detail"],
            errorElement["error"],
            parsed["message"],
        )
        val code = firstNonEmptyErrorField(
            errorElement["code"],
            errorElement["type"],
            errorElement["param"],
        )
        if (message.isNotEmpty()) {
            return if (code.isNotEmpty()) "$message（$code）" else message
        }
        if (code.isNotEmpty()) return code
        if (errorElement.isNotEmpty()) return errorElement.toString()
    }
    return firstNonEmptyErrorField(parsed["message"])
}

private fun formatHttpError(status: Int, body: String, secret: String?): String {
    val secrets = if (secret.isNullOrEmpty()) emptyList() else listOf(secret)
    val sanitized = redactSecrets(body, secrets).trim()
    var detail = sanitized
    val parsed = parseJsonElement(sanitized)
    if (parsed is JsonObject) {
        val extracted = extractJsonErrorDetail(parsed)
        if (extracted.isNotEmpty()) detail = extracted
    }
    val snippet = when {
        detail.length > 800 -> detail.take(800) + "…"
        detail.isNotEmpty() -> detail
        else -> "未知错误"
    }
    return "模型请求失败 $status: $snippet"
}

fun extractAiErrorMessageFromBody(text: String, secret: String? = null): String {
    val parsed = parseJsonElement(text) as? JsonObject ?: return ""
    val detail = extractJsonErrorDetail(parsed)
    if (detail.isEmpty()) return ""
    val secrets = if (secret.isNullOrEmpty()) emptyList() else listOf(secret)
    return redactSecrets(detail, secrets)
}

private fun parseJsonElement(text: String): JsonElement? {
    val parsed = try {
        Json.parseToJsonElement(text)
    } catch (_: Exception) {
        return null
    }
    if (parsed is JsonPrimitive && !parsed.isString) {
        val content = parsed.content
        val isLiteral = content == "true" || content == "false" || content == "null"
        if (!isLiteral && parsed.doubleOrNull == null) return null
    }
    return parsed
}

private fun parseSseResponseBody(text: String): JsonElement? {
    val dataLines = text.split(Regex("\\r?\\n"))
        .map { it.trim() }
        .filter { it.startsWith("data:") }
        .map { it.removePrefix("data:").trim() }
        .filter { it.isNotEmpty() && it != "[DONE]" }
    if (dataLines.isEmpty()) return null
    val chunks = mutableListOf<String>()
    for (line in dataLines) {
        val parsed = parseJsonElement(line) ?: return null
        val piece = extractAiResponseContent(parsed)
        if (piece.isNotEmpty()) chunks.add(piece)
    }
    return buildJsonObject {
        put(
            "choices",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put(
                            "message",
                            buildJsonObject {
                                put("content", chunks.joinToString(""))
                            },
                        )
                    },
                )
            },
        )
    }
}

private fun parseAiResponseBody(text: String): JsonElement {
    parseJsonElement(text)?.let { return it }
    parseSseResponseBody(text)?.let { return it }
    throw AiServiceException("模型响应不是有效 JSON：${summarizeTextForLog(text)}")
}

fun extractAiFinishReason(response: JsonElement?): String {
    val obj = response as? JsonObject ?: return ""
    val choices = obj["choices"] as? JsonArray ?: return ""
    val choice = choices.firstOrNull() as? JsonObject ?: return ""
    return firstNonEmptyString(jsonStringValue(choice["finish_reason"])).lowercase()
}

fun extractAiResponseContent(response: JsonElement?): String {
    val obj = response as? JsonObject ?: return ""
    val direct = firstNonEmptyString(
        jsonStringValue(obj["output_text"]),
        jsonStringValue(obj["content"]),
    )
    if (direct.isNotEmpty()) return direct

    val choices = obj["choices"] as? JsonArray ?: return ""
    for (choiceElement in choices) {
        val choice = choiceElement as? JsonObject ?: continue
        val message = choice["message"] as? JsonObject
        val content = if (message != null) {
            firstNonEmptyString(
                jsonStringValue(message["content"]),
                jsonStringValue(message["reasoning_content"]),
            )
        } else {
            ""
        }
        val fallback = firstNonEmptyString(content, jsonStringValue(choice["text"]))
        if (fallback.isNotEmpty()) return fallback
    }
    return ""
}

private fun firstFiniteNumber(vararg elements: JsonElement?): Double? {
    for (element in elements) {
        val primitive = element as? JsonPrimitive ?: continue
        if (primitive.isString) continue
        val value = primitive.doubleOrNull ?: continue
        if (value.isFinite()) return value
    }
    return null
}

fun extractAiTokenUsage(response: JsonElement?): AiTokenUsage? {
    val obj = response as? JsonObject ?: return null
    val usage = obj["usage"] as? JsonObject ?: return null
    val promptTokens = firstFiniteNumber(usage["prompt_tokens"], usage["input_tokens"])?.toInt()
    val completionTokens = firstFiniteNumber(usage["completion_tokens"], usage["output_tokens"])?.toInt()
    val totalTokens = firstFiniteNumber(usage["total_tokens"])?.toInt()
    if (promptTokens == null && completionTokens == null && totalTokens == null) return null
    return AiTokenUsage(
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
    )
}

private fun encodeMessages(messages: List<AiChatMessage>): JsonArray = JsonArray(
    messages.map { message ->
        buildJsonObject {
            put("role", message.role)
            when (val content = message.content) {
                is AiMessageContent.Text -> put("content", content.text)
                is AiMessageContent.Parts -> put(
                    "content",
                    buildJsonArray {
                        content.parts.forEach { part ->
                            when (part) {
                                is AiContentPart.Text -> add(
                                    buildJsonObject {
                                        put("type", "text")
                                        put("text", part.text)
                                    },
                                )
                                is AiContentPart.ImageUrl -> add(
                                    buildJsonObject {
                                        put("type", "image_url")
                                        put(
                                            "image_url",
                                            buildJsonObject { put("url", part.url) },
                                        )
                                    },
                                )
                            }
                        }
                    },
                )
            }
        }
    },
)

fun aiMessageTextContent(message: AiChatMessage): String = when (val content = message.content) {
    is AiMessageContent.Text -> content.text
    is AiMessageContent.Parts -> content.parts
        .filterIsInstance<AiContentPart.Text>()
        .joinToString("\n") { it.text }
}

private fun messageHasImage(message: AiChatMessage): Boolean =
    (message.content as? AiMessageContent.Parts)
        ?.parts
        ?.any { part -> part is AiContentPart.ImageUrl && part.url.isNotBlank() } == true

fun aiMessagesHaveImage(messages: List<AiChatMessage>): Boolean =
    messages.any(::messageHasImage)

fun stripAiMessageImages(messages: List<AiChatMessage>): List<AiChatMessage> =
    messages.map { message ->
        AiChatMessage(role = message.role, content = AiMessageContent.Text(aiMessageTextContent(message)))
    }

fun shouldRetryTextOnlyAfterMultimodalError(cause: Throwable): Boolean =
    shouldRetryTextOnlyAfterMultimodalError(errorMessageOf(cause))

fun shouldRetryTextOnlyAfterMultimodalError(message: String): Boolean =
    MULTIMODAL_RETRY_PATTERN.containsMatchIn(message)

private fun isThinkingParamRejection(message: String): Boolean =
    THINKING_PARAM_PATTERN.containsMatchIn(message) && THINKING_REJECTION_PATTERN.containsMatchIn(message)

private fun isMaxTokensRejection(message: String): Boolean =
    MAX_TOKENS_KEY_PATTERN.containsMatchIn(message) && MAX_TOKENS_REJECTION_PATTERN.containsMatchIn(message)

private fun nextMaxTokensFieldForMessage(
    current: AiMaxTokensField,
    message: String,
): AiMaxTokensField? {
    val prefersCompletion = PREFERS_COMPLETION_FIELD_PATTERN.containsMatchIn(message)
    val prefersLegacy =
        PREFERS_LEGACY_FIELD_PATTERN.containsMatchIn(message) && !prefersCompletion
    if (current == AiMaxTokensField.MAX_TOKENS && prefersCompletion) {
        return AiMaxTokensField.MAX_COMPLETION_TOKENS
    }
    if (current == AiMaxTokensField.MAX_COMPLETION_TOKENS && prefersLegacy) {
        return AiMaxTokensField.MAX_TOKENS
    }
    return null
}

private fun parseMaxTokensLimit(message: String): Int? {
    for (pattern in MAX_TOKENS_LIMIT_PATTERNS) {
        val match = pattern.find(message) ?: continue
        val value = match.groupValues[1].toIntOrNull() ?: continue
        if (value > 0) return value
    }
    return null
}

private fun clampMaxTokens(value: Int): Int = value.coerceIn(AI_MIN_MAX_TOKENS, AI_MAX_MAX_TOKENS)

private class MutableAutoTunePatch {
    var maxTokens: Int? = null
    var maxTokensCeiling: Int? = null
    var maxTokensField: AiMaxTokensField? = null
    var thinkingUnsupported: Boolean? = null

    fun toPatch(): AiAutoTunePatch = AiAutoTunePatch(
        maxTokens = maxTokens,
        maxTokensCeiling = maxTokensCeiling,
        maxTokensField = maxTokensField,
        thinkingUnsupported = thinkingUnsupported,
    )
}

private data class AiTuningState(
    var maxTokens: Int,
    var maxTokensCeiling: Int,
    var maxTokensField: AiMaxTokensField,
    var thinkingParams: JsonObject,
    val adjustments: MutableAutoTunePatch,
)

private fun createInitialTuningState(config: AiModelConfig): AiTuningState {
    val effectiveMaxTokens = if (config.maxTokensCeiling > 0) {
        minOf(config.maxTokens, config.maxTokensCeiling)
    } else {
        config.maxTokens
    }
    return AiTuningState(
        maxTokens = effectiveMaxTokens,
        maxTokensCeiling = config.maxTokensCeiling,
        maxTokensField = resolveAiMaxTokensField(config),
        thinkingParams = if (config.thinkingUnsupported) {
            JsonObject(emptyMap())
        } else {
            buildAiThinkingParams(config.model, config.thinkingLevel)
        },
        adjustments = MutableAutoTunePatch(),
    )
}

private fun resolveRejectedMaxTokens(message: String, tuning: AiTuningState): Pair<Int, Int> {
    val parsed = parseMaxTokensLimit(message)
    if (parsed != null) {
        val limit = clampMaxTokens(parsed)
        return limit to limit
    }
    val fallbackCeiling = if (tuning.maxTokensCeiling > 0) {
        tuning.maxTokensCeiling
    } else {
        AI_FALLBACK_MAX_TOKENS
    }
    val maxTokens = minOf(AI_FALLBACK_MAX_TOKENS, fallbackCeiling, tuning.maxTokens)
    val ceiling = minOf(maxTokens, AI_FALLBACK_MAX_TOKENS)
    return maxTokens to ceiling
}

private fun nextMaxTokensAfterTruncation(tuning: AiTuningState): Int {
    val doubled = minOf(tuning.maxTokens * 2, AI_MAX_MAX_TOKENS)
    return if (tuning.maxTokensCeiling <= 0) doubled else minOf(doubled, tuning.maxTokensCeiling)
}

private fun clampThinkingBudget(body: JsonObject, maxTokens: Int): JsonObject {
    val budgetElement = body["thinking_budget"] as? JsonPrimitive ?: return body
    if (budgetElement.isString) return body
    val budget = budgetElement.intOrNull ?: budgetElement.doubleOrNull?.toInt() ?: return body
    val capped = minOf(budget, max(256, floor(maxTokens / 2.0).toInt()))
    if (capped == budget) return body
    return buildJsonObject {
        body.forEach { (key, value) ->
            if (key == "thinking_budget") {
                put(key, capped)
            } else {
                put(key, value)
            }
        }
    }
}

private fun buildChatBody(
    config: AiModelConfig,
    messages: List<AiChatMessage>,
    tuning: AiTuningState,
): String {
    val body = buildJsonObject {
        put("model", config.model)
        put("temperature", config.temperature)
        put(tuning.maxTokensField.wire, tuning.maxTokens)
        put("messages", encodeMessages(messages))
        tuning.thinkingParams.forEach { (key, value) -> put(key, value) }
    }
    return clampThinkingBudget(body, tuning.maxTokens).toString()
}

class AiHttpService(
    private val transport: AiHttpTransport = HttpUrlConnectionAiTransport(),
) {
    private fun sendRequest(request: AiHttpRequest, apiKey: String): AiHttpRawResponse {
        val raw = transport.execute(request)
        if (raw.status !in 200..299) {
            val safeBody = redactSecrets(
                raw.body,
                if (apiKey.isEmpty()) emptyList() else listOf(apiKey),
            )
            throw AiHttpStatusException(
                status = raw.status,
                responseBody = safeBody,
                message = formatHttpError(raw.status, raw.body, apiKey),
            )
        }
        return raw
    }

    private fun rethrowRedacted(cause: Exception, apiKey: String): Nothing {
        if (cause is AiHttpStatusException) {
            val safeMessage = redactSecrets(cause.message.orEmpty(), listOf(apiKey))
            if (safeMessage == cause.message) throw cause
            throw AiHttpStatusException(cause.status, cause.responseBody, safeMessage)
        }
        val rawMessage = errorMessageOf(cause)
        val safeMessage = redactSecrets(rawMessage, listOf(apiKey))
        if (safeMessage == rawMessage && cause is AiServiceException) throw cause
        throw AiServiceException(safeMessage)
    }

    fun fetchModels(baseUrl: String, apiKey: String, timeoutMs: Int = 30000): List<String> {
        val base = baseUrl.trim()
        if (base.isEmpty()) throw AiServiceException("请先填写大模型 Base URL")
        val key = apiKey.trim()
        if (key.isEmpty()) throw AiServiceException("请先填写大模型 API Key")
        val url = buildAiModelsUrl(base)
        val raw = sendRequest(
            AiHttpRequest(
                method = "GET",
                url = url,
                headers = mapOf(
                    "Authorization" to "Bearer $key",
                    "Accept" to "application/json",
                ),
                timeoutMs = timeoutMs.coerceAtLeast(1),
            ),
            apiKey = key,
        )
        return parseAiModelsResponse(raw.body)
    }

    fun testConnection(
        config: AiModelConfig,
        timeoutMsOverride: Int? = null,
    ): AiConnectionTestResult {
        val normalized = normalizeAiConfig(config)
        if (normalized.baseURL.isBlank()) {
            return failedConnectionResult("请先填写大模型 Base URL")
        }
        if (normalized.apiKey.isBlank()) {
            return failedConnectionResult("请先填写大模型 API Key")
        }
        if (normalized.model.isBlank()) {
            return failedConnectionResult("请先填写模型名称")
        }

        return try {
            val timeoutMs = (timeoutMsOverride ?: minOf(normalized.timeoutMs, 60000)).coerceAtLeast(1)
            val messages = listOf(AiChatMessage.text("user", "ping"))
            val url = buildChatCompletionsUrl(normalized.baseURL)
            val headers = mapOf(
                "Authorization" to "Bearer ${normalized.apiKey}",
                "Content-Type" to "application/json",
            )
            fun bodyFor(field: AiMaxTokensField, maxTokens: Int): String = buildJsonObject {
                put("model", normalized.model)
                put("messages", encodeMessages(messages))
                put(field.wire, maxTokens)
            }.toString()

            var maxTokensField = resolveAiMaxTokensField(normalized)
            val raw = try {
                sendRequest(
                    AiHttpRequest(
                        method = "POST",
                        url = url,
                        headers = headers,
                        body = bodyFor(maxTokensField, 1),
                        timeoutMs = timeoutMs,
                    ),
                    apiKey = normalized.apiKey,
                )
            } catch (cause: Exception) {
                val message = errorMessageOf(cause)
                if (
                    isMaxTokensRejection(message) &&
                    (
                        TEST_RETRY_FIELD_HINT_PATTERN.containsMatchIn(message) ||
                            TEST_RETRY_SIZE_HINT_PATTERN.containsMatchIn(message)
                        )
                ) {
                    nextMaxTokensFieldForMessage(maxTokensField, message)?.let { nextField ->
                        maxTokensField = nextField
                    }
                    sendRequest(
                        AiHttpRequest(
                            method = "POST",
                            url = url,
                            headers = headers,
                            body = bodyFor(maxTokensField, 16),
                            timeoutMs = timeoutMs,
                        ),
                        apiKey = normalized.apiKey,
                    )
                } else {
                    throw cause
                }
            }

            val bodyError = extractAiErrorMessageFromBody(raw.body, normalized.apiKey)
            if (bodyError.isNotEmpty()) {
                throw AiServiceException("模型返回错误：$bodyError")
            }
            AiConnectionTestResult(
                ok = true,
                status = raw.status,
                message = "连接成功（HTTP ${raw.status}，模型 ${normalized.model}）",
                diagnosis = null,
            )
        } catch (cause: Exception) {
            val message = redactSecrets(errorMessageOf(cause), listOf(normalized.apiKey))
            AiConnectionTestResult(
                ok = false,
                status = (cause as? AiHttpStatusException)?.status ?: 0,
                message = message,
                diagnosis = categorizeAiErrorMessage(message),
            )
        }
    }

    private fun failedConnectionResult(message: String): AiConnectionTestResult =
        AiConnectionTestResult(
            ok = false,
            status = 0,
            message = message,
            diagnosis = categorizeAiErrorMessage(message),
        )

    fun requestChatCompletion(
        config: AiModelConfig,
        messages: List<AiChatMessage>,
        timeoutMs: Int = 0,
        onConfigAdjusted: ((AiAutoTunePatch) -> Unit)? = null,
    ): AiChatCompletionResult {
        val normalized = normalizeAiConfig(config)
        if (normalized.baseURL.isBlank()) throw AiServiceException("请先填写大模型 Base URL")
        if (normalized.apiKey.isBlank()) throw AiServiceException("请先填写大模型 API Key")
        if (normalized.model.isBlank()) throw AiServiceException("请先填写模型名称")

        val effectiveTimeoutMs = (if (timeoutMs > 0) timeoutMs else normalized.timeoutMs).coerceAtLeast(1)
        val startedAt = System.currentTimeMillis()
        val tuning = createInitialTuningState(normalized)
        var activeMessages = messages
        var thinkingDowngraded = false
        var multimodalDowngraded = false
        var maxTokensRaised = false

        val url = buildChatCompletionsUrl(normalized.baseURL)
        val headers = mapOf(
            "Authorization" to "Bearer ${normalized.apiKey}",
            "Content-Type" to "application/json",
        )

        for (attempt in 0 until AI_MAX_SELF_HEAL_ATTEMPTS) {
            val payload = buildChatBody(normalized, activeMessages, tuning)
            val raw: AiHttpRawResponse
            val response: JsonElement
            try {
                raw = sendRequest(
                    AiHttpRequest(
                        method = "POST",
                        url = url,
                        headers = headers,
                        body = payload,
                        timeoutMs = effectiveTimeoutMs,
                    ),
                    apiKey = normalized.apiKey,
                )
                response = parseAiResponseBody(raw.body)
            } catch (cause: Exception) {
                val message = redactSecrets(errorMessageOf(cause), listOf(normalized.apiKey))
                if (tuning.thinkingParams.isNotEmpty() && isThinkingParamRejection(message)) {
                    tuning.thinkingParams = JsonObject(emptyMap())
                    tuning.adjustments.thinkingUnsupported = true
                    thinkingDowngraded = true
                    continue
                }
                if (isMaxTokensRejection(message)) {
                    val nextField = nextMaxTokensFieldForMessage(tuning.maxTokensField, message)
                    if (nextField != null) {
                        tuning.maxTokensField = nextField
                        tuning.adjustments.maxTokensField = nextField
                        continue
                    }
                    val (nextMaxTokens, ceiling) = resolveRejectedMaxTokens(message, tuning)
                    if (nextMaxTokens != tuning.maxTokens) {
                        tuning.maxTokens = nextMaxTokens
                        tuning.maxTokensCeiling = ceiling
                        tuning.adjustments.maxTokens = nextMaxTokens
                        tuning.adjustments.maxTokensCeiling = ceiling
                        continue
                    }
                }
                if (
                    aiMessagesHaveImage(activeMessages) &&
                    shouldRetryTextOnlyAfterMultimodalError(message)
                ) {
                    activeMessages = stripAiMessageImages(activeMessages)
                    multimodalDowngraded = true
                    continue
                }
                rethrowRedacted(cause, normalized.apiKey)
            }

            val finishReason = extractAiFinishReason(response)
            if (finishReason == "length") {
                val nextMaxTokens = nextMaxTokensAfterTruncation(tuning)
                if (nextMaxTokens > tuning.maxTokens) {
                    tuning.maxTokens = nextMaxTokens
                    tuning.adjustments.maxTokens = nextMaxTokens
                    maxTokensRaised = true
                    continue
                }
            }

            val content = extractAiResponseContent(response)
            if (content.isEmpty()) {
                val responseError = extractJsonErrorDetail(response as? JsonObject ?: JsonObject(emptyMap()))
                val detail = if (responseError.isNotEmpty()) {
                    redactSecrets(responseError, listOf(normalized.apiKey))
                } else {
                    ""
                }
                if (finishReason == "length") {
                    throw AiServiceException(
                        "模型输出在思考阶段被截断（finish_reason=length），当前输出上限 ${tuning.maxTokens} tokens " +
                            "已无法再提高。请换用输出上限更高的模型或缩短 Prompt。",
                    )
                }
                throw AiServiceException(detail.ifEmpty { "模型返回了空 content" })
            }

            val adjustments = tuning.adjustments.toPatch()
            if (!adjustments.isEmpty) {
                onConfigAdjusted?.invoke(adjustments)
            }
            return AiChatCompletionResult(
                content = content,
                finishReason = finishReason,
                usage = extractAiTokenUsage(response),
                httpStatus = raw.status,
                elapsedMs = System.currentTimeMillis() - startedAt,
                maxTokens = tuning.maxTokens,
                thinkingDowngraded = thinkingDowngraded,
                multimodalDowngraded = multimodalDowngraded,
                maxTokensRaised = maxTokensRaised,
                adjustments = adjustments,
                rawResponse = raw.body,
            )
        }
        throw AiServiceException(
            "模型参数自愈重试次数过多（$AI_MAX_SELF_HEAL_ATTEMPTS 次），请检查 Base URL、模型名与思考档位。",
        )
    }
}
