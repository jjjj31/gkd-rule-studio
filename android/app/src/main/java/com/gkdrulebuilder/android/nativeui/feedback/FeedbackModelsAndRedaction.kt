package com.gkdrulebuilder.android.nativeui.feedback

import com.gkdrulebuilder.android.ai.redactSecrets
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URL
import java.util.Locale
import java.util.UUID

/** 生产反馈接口地址，与 `src/lib/userFeedback.ts` 保持完全一致。 */
const val FEEDBACK_ENDPOINT = "https://120.25.221.144/gkd-feedback/api/feedback"
const val FEEDBACK_REQUEST_TIMEOUT_MS = 20_000
const val FEEDBACK_MAX_ATTACHMENTS = 5
const val FEEDBACK_MAX_ATTACHMENT_BYTES = 8L * 1024L * 1024L
const val FEEDBACK_MAX_DESCRIPTION_LENGTH = 4000
const val FEEDBACK_MAX_CONTACT_LENGTH = 200

const val FEEDBACK_REDACTED_PLACEHOLDER = "[REDACTED]"
const val FEEDBACK_HIDDEN_PLACEHOLDER = "[已隐藏]"
const val FEEDBACK_DESCRIPTION_REQUIRED_MESSAGE =
    "请填写问题描述，说明遇到的问题或希望增加的功能。"

val FeedbackJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

class FeedbackException(
    message: String,
    val statusCode: Int? = null,
) : Exception(message)

@Serializable
enum class FeedbackCategory(val wireValue: String, val label: String) {
    @SerialName("rule")
    RULE("rule", "规则问题"),

    @SerialName("tool")
    TOOL("tool", "工具问题"),
    ;

    companion object {
        fun fromWireValue(value: String?): FeedbackCategory? {
            val normalized = value?.trim()?.lowercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

@Serializable
data class FeedbackAttachment(
    val name: String,
    val mimeType: String,
    val data: String,
)

@Serializable
data class FeedbackContext(
    val appVersion: String,
    val systemVersion: String,
    val gkdVersion: String,
    val gkdChannel: String,
    val page: String,
    val error: String,
    val env: JsonObject? = null,
)

@Serializable
data class FeedbackPayload(
    val version: Int,
    val clientId: String,
    val category: FeedbackCategory,
    val description: String,
    val contact: String,
    val context: FeedbackContext,
    val attachments: List<FeedbackAttachment>,
)

@Serializable
data class FeedbackDraft(
    val payload: FeedbackPayload,
    val savedAt: Long,
)

fun emptyFeedbackContext(): FeedbackContext = FeedbackContext(
    appVersion = "",
    systemVersion = "",
    gkdVersion = "",
    gkdChannel = "",
    page = "",
    error = "",
)

fun createFeedbackPayload(
    clientId: String = createFeedbackId(),
    category: FeedbackCategory = FeedbackCategory.TOOL,
    description: String = "",
    contact: String = "",
    context: FeedbackContext = emptyFeedbackContext(),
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

fun createFeedbackId(): String = UUID.randomUUID().toString()

enum class FeedbackField {
    DESCRIPTION,
    ATTACHMENTS,
}

data class FeedbackFieldError(
    val field: FeedbackField,
    val message: String,
    val attachmentIndex: Int? = null,
)

data class FeedbackValidationResult(
    val errors: List<FeedbackFieldError> = emptyList(),
) {
    val isValid: Boolean
        get() = errors.isEmpty()

    val descriptionError: String?
        get() = errors.firstOrNull { it.field == FeedbackField.DESCRIPTION }?.message

    val attachmentsError: String?
        get() = errors.firstOrNull { it.field == FeedbackField.ATTACHMENTS }?.message

    fun firstError(): FeedbackFieldError? = errors.firstOrNull()
}

private val SUPPORTED_ATTACHMENT_MIME_TYPES = setOf(
    "image/png",
    "text/plain",
    "application/json",
    "application/zip",
)

private val BASE64_PATTERN = Regex("^[A-Za-z0-9+/]*={0,2}$")
private val DATA_URL_PREFIX = Regex("^data:[^,]*,", RegexOption.IGNORE_CASE)
private val IGNORED_SAFE_VALUES = setOf(
    FEEDBACK_REDACTED_PLACEHOLDER,
    FEEDBACK_HIDDEN_PLACEHOLDER,
    "****",
    "null",
    "undefined",
)

/** 返回字段定位与清晰中文提示；描述与附件问题可同时存在。 */
fun validateFeedbackPayload(
    payload: FeedbackPayload,
    maxAttachments: Int = FEEDBACK_MAX_ATTACHMENTS,
    maxAttachmentBytes: Long = FEEDBACK_MAX_ATTACHMENT_BYTES,
): FeedbackValidationResult {
    val errors = mutableListOf<FeedbackFieldError>()
    if (payload.description.trim().isEmpty()) {
        errors += FeedbackFieldError(
            field = FeedbackField.DESCRIPTION,
            message = FEEDBACK_DESCRIPTION_REQUIRED_MESSAGE,
        )
    }
    if (payload.attachments.size > maxAttachments) {
        errors += FeedbackFieldError(
            field = FeedbackField.ATTACHMENTS,
            message = "反馈附件不能超过 $maxAttachments 个。",
        )
    } else {
        payload.attachments.forEachIndexed { index, attachment ->
            val label = "第 ${index + 1} 个反馈附件"
            if (attachment.name.trim().isEmpty()) {
                errors += FeedbackFieldError(
                    field = FeedbackField.ATTACHMENTS,
                    message = "${label}缺少文件名。",
                    attachmentIndex = index,
                )
                return@forEachIndexed
            }
            if (attachment.mimeType !in SUPPORTED_ATTACHMENT_MIME_TYPES) {
                errors += FeedbackFieldError(
                    field = FeedbackField.ATTACHMENTS,
                    message = "${label}类型不受支持，仅支持 PNG、TXT、JSON、ZIP。",
                    attachmentIndex = index,
                )
                return@forEachIndexed
            }
            val decodedLength = base64DecodedLength(attachment.data)
            if (decodedLength == null) {
                errors += FeedbackFieldError(
                    field = FeedbackField.ATTACHMENTS,
                    message = "${label}必须是有效的 base64 数据。",
                    attachmentIndex = index,
                )
                return@forEachIndexed
            }
            if (decodedLength > maxAttachmentBytes) {
                errors += FeedbackFieldError(
                    field = FeedbackField.ATTACHMENTS,
                    message = "反馈附件「${attachment.name.trim()}」过大，" +
                        "单个附件不能超过 ${formatByteLimit(maxAttachmentBytes)}，请减小后重试。",
                    attachmentIndex = index,
                )
            }
        }
    }
    return FeedbackValidationResult(errors)
}

fun base64DecodedLength(raw: String): Long? {
    val value = raw.replace(DATA_URL_PREFIX, "")
        .filterNot { it.isWhitespace() }
    if (value.isEmpty()) return 0L
    if (value.length % 4 != 0) return null
    if (!BASE64_PATTERN.matches(value)) return null
    val padding = when {
        value.endsWith("==") -> 2
        value.endsWith("=") -> 1
        else -> 0
    }
    return (value.length.toLong() * 3L) / 4L - padding
}

private fun formatByteLimit(bytes: Long): String =
    if (bytes > 0L && bytes % (1024L * 1024L) == 0L) {
        "${bytes / (1024L * 1024L)} MiB"
    } else {
        "$bytes 字节"
    }

/** 解析用户输入的敏感词：支持英文逗号、中文逗号与换行分隔。 */
fun parseSensitiveWords(raw: String): List<String> = raw
    .split(',', '，', '\n', '\r')
    .map { it.trim() }
    .filter { it.isNotEmpty() && it !in IGNORED_SAFE_VALUES }
    .distinct()
    .sortedByDescending { it.length }

/**
 * 先复用 [redactSecrets] 脱敏 API Key 等密钥，再把用户填写的敏感词替换为 `[REDACTED]`。
 */
fun sanitizeFeedbackText(
    text: String,
    sensitiveWords: String = "",
    secrets: List<String> = emptyList(),
): String {
    if (text.isEmpty()) return text
    var sanitized = redactSecrets(text, secrets)
    for (word in parseSensitiveWords(sensitiveWords)) {
        if (sanitized.contains(word)) {
            sanitized = sanitized.replace(word, FEEDBACK_REDACTED_PLACEHOLDER)
        }
    }
    return sanitized
}

/** 把诊断 JSON 的所有字符串值按同一套规则脱敏，防止崩溃堆栈里夹带密钥或敏感词。 */
fun sanitizeFeedbackDiagnostics(
    diagnosticsJson: String,
    sensitiveWords: String = "",
    secrets: List<String> = emptyList(),
): JsonObject? {
    if (diagnosticsJson.isBlank()) return null
    val element = runCatching { FeedbackJson.parseToJsonElement(diagnosticsJson) }.getOrNull()
        ?: return null
    val sanitize: (String) -> String = { value ->
        sanitizeFeedbackText(value, sensitiveWords, secrets)
    }
    return sanitizeJsonElement(element, sanitize) as? JsonObject
}

/**
 * 隐藏用户勾选的节点 ID（attr.id / attr.vid 及节点上的文本字段），同时对其余文本脱敏。
 * 输入既支持节点数组，也支持带 `nodes` 数组的快照对象；输出保持原有 JSON 结构。
 */
fun redactFeedbackNodes(
    nodesJson: String,
    hiddenIds: Collection<Int>,
    sensitiveWords: String = "",
    secrets: List<String> = emptyList(),
): String {
    if (nodesJson.isBlank()) return nodesJson
    val root = try {
        FeedbackJson.parseToJsonElement(nodesJson)
    } catch (cause: Exception) {
        throw IllegalArgumentException("节点 JSON 格式无效", cause)
    }
    val hidden = hiddenIds.toSet()
    val sanitize: (String) -> String = { value ->
        sanitizeFeedbackText(value, sensitiveWords, secrets)
    }
    val transformed: JsonElement = when (root) {
        is JsonArray -> JsonArray(root.map { redactNodeElement(it, hidden, sanitize) })
        is JsonObject -> {
            val nodes = root["nodes"]
            if (nodes is JsonArray) {
                val entries = LinkedHashMap<String, JsonElement>()
                for ((key, value) in root) {
                    entries[key] = if (key == "nodes") {
                        JsonArray(nodes.map { redactNodeElement(it, hidden, sanitize) })
                    } else {
                        sanitizeJsonElement(value, sanitize)
                    }
                }
                JsonObject(entries)
            } else {
                redactNodeElement(root, hidden, sanitize)
            }
        }
        else -> root
    }
    return transformed.toString()
}

private val NODE_TEXT_KEYS = setOf("text", "desc", "name", "title", "label", "vid")
private val ATTR_HIDE_KEYS = setOf("id", "vid", "text", "desc")

private fun redactNodeElement(
    element: JsonElement,
    hiddenIds: Set<Int>,
    sanitize: (String) -> String,
): JsonElement {
    val node = element as? JsonObject
        ?: return sanitizeJsonElement(element, sanitize)
    val nodeId = parseNodeId(node)
    val hidden = nodeId != null && nodeId in hiddenIds
    val output = LinkedHashMap<String, JsonElement>()
    for ((key, value) in node) {
        when {
            key == "attr" && value is JsonObject -> {
                output[key] = redactNodeAttr(value, hidden, sanitize)
            }
            value is JsonPrimitive && value.isString && key in NODE_TEXT_KEYS -> {
                output[key] = if (hidden && key != "name") {
                    JsonNull
                } else {
                    JsonPrimitive(sanitize(value.content))
                }
            }
            else -> output[key] = sanitizeJsonElement(value, sanitize)
        }
    }
    return JsonObject(output)
}

private fun redactNodeAttr(
    attr: JsonObject,
    hidden: Boolean,
    sanitize: (String) -> String,
): JsonObject {
    val output = LinkedHashMap<String, JsonElement>()
    for ((key, value) in attr) {
        if (value is JsonPrimitive && value.isString) {
            output[key] = if (hidden && key in ATTR_HIDE_KEYS) {
                JsonNull
            } else {
                JsonPrimitive(sanitize(value.content))
            }
        } else {
            output[key] = value
        }
    }
    return JsonObject(output)
}

private fun parseNodeId(node: JsonObject): Int? {
    val raw = node["id"] as? JsonPrimitive
        ?: node["nodeId"] as? JsonPrimitive
        ?: node["_id"] as? JsonPrimitive
        ?: return null
    return raw.contentOrNull?.trim()?.toIntOrNull()
}

private fun sanitizeJsonElement(
    element: JsonElement,
    sanitize: (String) -> String,
): JsonElement = when (element) {
    is JsonObject -> JsonObject(
        element.mapValues { (_, value) -> sanitizeJsonElement(value, sanitize) },
    )
    is JsonArray -> JsonArray(element.map { sanitizeJsonElement(it, sanitize) })
    is JsonPrimitive -> if (element.isString) {
        JsonPrimitive(sanitize(element.content))
    } else {
        element
    }
    else -> element
}

fun feedbackErrorMessageForStatus(status: Int): String = when (status) {
    409 -> "该反馈已经提交，请勿重复发送。"
    429 -> "反馈提交过于频繁，请稍后再试。"
    413 -> "反馈附件过大，请减小后重试。"
    else -> "反馈提交失败（HTTP $status），请稍后重试。"
}

fun normalizeFeedbackEndpoint(raw: String): URL {
    val target = raw.trim().ifEmpty { FEEDBACK_ENDPOINT }
    val url = try {
        URL(target)
    } catch (_: Exception) {
        throw FeedbackException("反馈提交地址无效。")
    }
    if (url.protocol != "https" && url.protocol != "http") {
        throw FeedbackException("反馈提交地址必须使用 HTTP 或 HTTPS。")
    }
    if (url.protocol == "http" && !isLocalHttpHost(url.host)) {
        throw FeedbackException("生产反馈地址必须使用 HTTPS；HTTP 仅允许本机测试。")
    }
    return url
}

private fun isLocalHttpHost(host: String?): Boolean {
    val normalized = host
        ?.trim()
        ?.trim('[', ']')
        ?.lowercase(Locale.ROOT)
        ?: return false
    return normalized == "localhost" ||
        normalized.endsWith(".localhost") ||
        normalized == "127.0.0.1" ||
        normalized == "::1"
}

/** 生成与网页端 `FeedbackPayload` 相同结构的上传 JSON，`env` 为空时不输出该键。 */
fun feedbackPayloadToJsonObject(payload: FeedbackPayload): JsonObject = buildJsonObject {
    put("version", payload.version)
    put("clientId", payload.clientId)
    put("category", payload.category.wireValue)
    put("description", payload.description)
    put("contact", payload.contact)
    put("context", buildJsonObject {
        put("appVersion", payload.context.appVersion)
        put("systemVersion", payload.context.systemVersion)
        put("gkdVersion", payload.context.gkdVersion)
        put("gkdChannel", payload.context.gkdChannel)
        put("page", payload.context.page)
        put("error", payload.context.error)
        payload.context.env?.let { env -> put("env", env) }
    })
    put("attachments", buildJsonArray {
        payload.attachments.forEach { attachment ->
            add(
                buildJsonObject {
                    put("name", attachment.name)
                    put("mimeType", attachment.mimeType)
                    put("data", attachment.data)
                },
            )
        }
    })
}
