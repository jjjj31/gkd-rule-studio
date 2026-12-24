package com.gkdrulebuilder.android.nativeui.ai

import com.gkdrulebuilder.android.ai.AiConnectionDiagnosis
import com.gkdrulebuilder.android.ai.AiConnectionStatus
import com.gkdrulebuilder.android.ai.AiConnectionState
import com.gkdrulebuilder.android.ai.AiErrorCategory
import com.gkdrulebuilder.android.ai.AiModelProfileStore
import com.gkdrulebuilder.android.ai.categorizeAiError
import com.gkdrulebuilder.android.ai.getActiveAiProfile
import com.gkdrulebuilder.android.ai.maskApiKey
import com.gkdrulebuilder.android.ai.redactSecrets
import com.gkdrulebuilder.android.domain.ai.AiModelConfig
import com.gkdrulebuilder.android.domain.ai.AiThinkingLevel
import kotlin.math.roundToInt

enum class AiConfigField {
    BASE_URL,
    API_KEY,
    MODEL,
}

data class AiConfigFieldErrors(
    val baseURL: String? = null,
    val apiKey: String? = null,
    val model: String? = null,
) {
    val hasErrors: Boolean
        get() = baseURL != null || apiKey != null || model != null
}

const val AI_BASE_URL_REQUIRED_MESSAGE = "请填写 Base URL，例如 https://api.openai.com/v1"
const val AI_API_KEY_REQUIRED_MESSAGE = "请填写 API Key"
const val AI_MODEL_REQUIRED_MESSAGE = "请填写模型名称，或点击右侧按钮拉取模型列表"

fun validateAiConfigFields(
    config: AiModelConfig,
    fields: List<AiConfigField> = listOf(
        AiConfigField.BASE_URL,
        AiConfigField.API_KEY,
        AiConfigField.MODEL,
    ),
): AiConfigFieldErrors = AiConfigFieldErrors(
    baseURL = if (
        AiConfigField.BASE_URL in fields && config.baseURL.trim().isEmpty()
    ) {
        AI_BASE_URL_REQUIRED_MESSAGE
    } else {
        null
    },
    apiKey = if (
        AiConfigField.API_KEY in fields && config.apiKey.trim().isEmpty()
    ) {
        AI_API_KEY_REQUIRED_MESSAGE
    } else {
        null
    },
    model = if (
        AiConfigField.MODEL in fields && config.model.trim().isEmpty()
    ) {
        AI_MODEL_REQUIRED_MESSAGE
    } else {
        null
    },
)

fun firstInvalidAiConfigField(errors: AiConfigFieldErrors): AiConfigField? = when {
    errors.baseURL != null -> AiConfigField.BASE_URL
    errors.apiKey != null -> AiConfigField.API_KEY
    errors.model != null -> AiConfigField.MODEL
    else -> null
}

fun filterAiModels(models: List<String>, query: String): List<String> {
    val keyword = query.trim().lowercase()
    if (keyword.isEmpty()) return models
    return models.filter { model -> model.lowercase().contains(keyword) }
}

fun formatTemperature(value: Double): String =
    if (value.isFinite() && value == value.toLong().toDouble()) {
        value.toLong().toString()
    } else {
        value.toString()
    }

fun parseTemperature(text: String): Double? =
    text.trim().toDoubleOrNull()?.takeIf { it.isFinite() }

fun formatTimeoutSeconds(timeoutMs: Int): String {
    val seconds = timeoutMs / 1000.0
    return if (seconds == seconds.toLong().toDouble()) {
        seconds.toLong().toString()
    } else {
        seconds.toString()
    }
}

fun parseTimeoutSecondsToMs(text: String): Int? {
    val seconds = text.trim().toDoubleOrNull() ?: return null
    if (!seconds.isFinite() || seconds <= 0.0) return null
    return (seconds * 1000.0).roundToInt()
}

fun thinkingLevelLabel(level: AiThinkingLevel): String = when (level) {
    AiThinkingLevel.NONE -> "跟随默认"
    AiThinkingLevel.OFF -> "关闭"
    AiThinkingLevel.LOW -> "低"
    AiThinkingLevel.MEDIUM -> "中"
    AiThinkingLevel.HIGH -> "高"
}

fun thinkingLevelHint(level: AiThinkingLevel): String = when (level) {
    AiThinkingLevel.NONE -> "不主动发送思考字段，由服务端决定默认行为。"
    AiThinkingLevel.OFF -> "显式关闭思考；仅对已识别的模型家族发送对应参数。"
    AiThinkingLevel.LOW -> "低强度思考；未知模型家族不会附加额外字段，避免被服务端拒收。"
    AiThinkingLevel.MEDIUM -> "中等强度思考；若服务端拒收会自动去掉该参数并记住。"
    AiThinkingLevel.HIGH -> "高强度思考；可能消耗更多输出 token 与等待时间。"
}

enum class AiStatusTone {
    NEUTRAL,
    PROGRESS,
    SUCCESS,
    ERROR,
}

data class AiConnectionStatusPresentation(
    val label: String,
    val tone: AiStatusTone,
)

fun presentAiConnectionStatus(status: AiConnectionStatus): AiConnectionStatusPresentation =
    when (status.status) {
        AiConnectionState.UNKNOWN -> AiConnectionStatusPresentation("未测试", AiStatusTone.NEUTRAL)
        AiConnectionState.TESTING -> AiConnectionStatusPresentation("测试中", AiStatusTone.PROGRESS)
        AiConnectionState.CONNECTED -> AiConnectionStatusPresentation("已连通", AiStatusTone.SUCCESS)
        AiConnectionState.FAILED -> AiConnectionStatusPresentation("连接异常", AiStatusTone.ERROR)
    }

data class AiProfileSummary(
    val activeName: String,
    val profileCount: Int,
    val model: String,
)

fun summarizeAiProfileStore(store: AiModelProfileStore): AiProfileSummary {
    val active = getActiveAiProfile(store)
    return AiProfileSummary(
        activeName = active?.name?.trim().orEmpty().ifEmpty { "未配置" },
        profileCount = store.profiles.size,
        model = active?.config?.model?.trim().orEmpty(),
    )
}

fun collectAiSecrets(
    store: AiModelProfileStore,
    extraKeys: List<String> = emptyList(),
): List<String> = (store.profiles.map { it.config.apiKey } + extraKeys)
    .map { it.trim() }
    .filter { it.length >= 4 }
    .distinct()

fun formatAiError(cause: Throwable, apiKey: String): String {
    val message = cause.message?.takeIf { it.isNotBlank() } ?: "模型请求失败"
    val key = apiKey.trim()
    val withoutKey = if (key.isNotEmpty()) message.replace(key, maskApiKey(key)) else message
    val cleaned = redactSecrets(withoutKey)
    val diagnosis = categorizeAiError(cause)
    return if (diagnosis.category != AiErrorCategory.UNKNOWN) {
        "$cleaned\n${diagnosis.hint}"
    } else {
        cleaned
    }
}

fun buildRedactedDiagnosticText(
    message: String,
    diagnosis: AiConnectionDiagnosis?,
    secrets: List<String>,
): String {
    val base = message.trim()
    val hint = diagnosis?.hint?.trim().orEmpty()
    val combined = if (hint.isNotEmpty()) "$base\n$hint" else base
    return redactSecrets(combined, secrets)
}
