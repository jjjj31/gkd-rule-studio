package com.gkdrulebuilder.android.domain.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private const val AI_MIN_MAX_TOKENS = 1024
private const val AI_MAX_MAX_TOKENS = 131072
private const val MIN_GENERATION_TIMEOUT_MS = 5000
private const val MAX_GENERATION_TIMEOUT_MS = 300000

private val OPENAI_REASONING_PATTERN = Regex(
    """(^|[/:_-])(o1|o3|o4)(?:${'$'}|[-.])|gpt-5|gpt-6""",
)
private val GEMINI_PATTERN = Regex("""gemini-(?:2\.5|3|4)|gemini-(?:pro|flash)""")
private val QWEN_PATTERN = Regex("""qwen(?:3|-3)|qwq|qvq""")
private val GLM_PATTERN = Regex("""glm-(?:4\.[5-9]|[5-9])|chatglm""")

fun detectAiThinkingFamily(model: String): AiThinkingFamily {
    val value = model.trim().lowercase()
    if (value.isEmpty()) return AiThinkingFamily.UNKNOWN
    if (OPENAI_REASONING_PATTERN.containsMatchIn(value)) {
        return AiThinkingFamily.OPENAI_REASONING
    }
    if (GEMINI_PATTERN.containsMatchIn(value)) return AiThinkingFamily.GEMINI
    if (QWEN_PATTERN.containsMatchIn(value)) return AiThinkingFamily.QWEN
    if (GLM_PATTERN.containsMatchIn(value)) return AiThinkingFamily.GLM
    return AiThinkingFamily.UNKNOWN
}

fun buildAiThinkingParams(
    model: String,
    level: AiThinkingLevel,
): JsonObject {
    if (level == AiThinkingLevel.NONE) return JsonObject(emptyMap())
    return when (detectAiThinkingFamily(model)) {
        AiThinkingFamily.OPENAI_REASONING -> buildJsonObject {
            put(
                "reasoning_effort",
                if (level == AiThinkingLevel.OFF) "minimal" else level.wire,
            )
        }

        AiThinkingFamily.GEMINI -> buildJsonObject {
            put(
                "reasoning_effort",
                if (level == AiThinkingLevel.OFF) "none" else level.wire,
            )
        }

        AiThinkingFamily.QWEN -> {
            if (level == AiThinkingLevel.OFF) {
                buildJsonObject { put("enable_thinking", false) }
            } else {
                buildJsonObject {
                    put("enable_thinking", true)
                    put(
                        "thinking_budget",
                        when (level) {
                            AiThinkingLevel.LOW -> 1024
                            AiThinkingLevel.MEDIUM -> 4096
                            else -> 8192
                        },
                    )
                }
            }
        }

        AiThinkingFamily.GLM -> buildJsonObject {
            put(
                "thinking",
                buildJsonObject {
                    put(
                        "type",
                        if (level == AiThinkingLevel.OFF) "disabled" else "enabled",
                    )
                },
            )
        }

        AiThinkingFamily.UNKNOWN -> JsonObject(emptyMap())
    }
}

fun resolveAiMaxTokensField(config: AiModelConfig): AiMaxTokensField {
    if (
        config.maxTokensField == AiMaxTokensField.MAX_TOKENS ||
        config.maxTokensField == AiMaxTokensField.MAX_COMPLETION_TOKENS
    ) {
        return config.maxTokensField
    }
    return if (
        detectAiThinkingFamily(config.model) == AiThinkingFamily.OPENAI_REASONING
    ) {
        AiMaxTokensField.MAX_COMPLETION_TOKENS
    } else {
        AiMaxTokensField.MAX_TOKENS
    }
}

fun normalizeAiConfig(input: AiModelConfig = AiModelConfig()): AiModelConfig {
    val baseURL = input.baseURL.trim().replace(Regex("/+$"), "")
    val apiKey = input.apiKey.trim()
    val model = input.model.trim()
    val temperature = if (input.temperature.isFinite()) {
        min(2.0, max(0.0, input.temperature))
    } else {
        DEFAULT_AI_TEMPERATURE
    }
    val timeoutMs = jsRound(input.timeoutMs.toDouble())
        .coerceIn(MIN_GENERATION_TIMEOUT_MS, MAX_GENERATION_TIMEOUT_MS)
    val maxTokens = clampMaxTokens(input.maxTokens)
    val maxTokensCeiling = if (input.maxTokensCeiling > 0) {
        clampMaxTokens(input.maxTokensCeiling)
    } else {
        0
    }

    return AiModelConfig(
        baseURL = baseURL,
        apiKey = apiKey,
        model = model,
        temperature = temperature,
        timeoutMs = timeoutMs,
        supportsMultimodal = input.supportsMultimodal,
        thinkingLevel = input.thinkingLevel,
        maxTokens = maxTokens,
        maxTokensCeiling = maxTokensCeiling,
        maxTokensField = input.maxTokensField,
        thinkingUnsupported = input.thinkingUnsupported,
    )
}

private fun clampMaxTokens(value: Int): Int =
    value.coerceIn(AI_MIN_MAX_TOKENS, AI_MAX_MAX_TOKENS)

private fun jsRound(value: Double): Int = floor(value + 0.5).toInt()
