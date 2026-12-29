package com.gkdrulebuilder.android.domain.ai

import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdSwipeArg
import com.gkdrulebuilder.android.domain.rules.PositionPixelPoint

const val DEFAULT_AI_BASE_URL = "https://api.openai.com/v1"
const val DEFAULT_AI_MODEL = "gpt-4.1-mini"
const val DEFAULT_AI_TEMPERATURE = 0.2
const val DEFAULT_AI_TIMEOUT_MS = 120000
const val DEFAULT_AI_MAX_TOKENS = 16384

enum class AiThinkingLevel(val wire: String) {
    NONE("none"),
    OFF("off"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
    ;

    companion object {
        fun fromWire(value: String): AiThinkingLevel? =
            entries.firstOrNull { it.wire == value }

        fun fromFixtureLabel(label: String): AiThinkingLevel = when (label) {
            "default", "none" -> NONE
            "off" -> OFF
            "low" -> LOW
            "medium" -> MEDIUM
            "high" -> HIGH
            else -> throw IllegalArgumentException("unknown thinking level: $label")
        }
    }
}

enum class AiThinkingFamily(val wire: String) {
    OPENAI_REASONING("openai-reasoning"),
    GEMINI("gemini"),
    QWEN("qwen"),
    GLM("glm"),
    UNKNOWN("unknown"),
}

enum class AiMaxTokensField(val wire: String) {
    AUTO("auto"),
    MAX_TOKENS("max_tokens"),
    MAX_COMPLETION_TOKENS("max_completion_tokens"),
    ;

    companion object {
        fun fromWire(value: String): AiMaxTokensField? =
            entries.firstOrNull { it.wire == value }
    }
}

data class AiModelConfig(
    val baseURL: String = DEFAULT_AI_BASE_URL,
    val apiKey: String = "",
    val model: String = DEFAULT_AI_MODEL,
    val temperature: Double = DEFAULT_AI_TEMPERATURE,
    val timeoutMs: Int = DEFAULT_AI_TIMEOUT_MS,
    val supportsMultimodal: Boolean = false,
    val thinkingLevel: AiThinkingLevel = AiThinkingLevel.NONE,
    val maxTokens: Int = DEFAULT_AI_MAX_TOKENS,
    val maxTokensCeiling: Int = 0,
    val maxTokensField: AiMaxTokensField = AiMaxTokensField.AUTO,
    val thinkingUnsupported: Boolean = false,
)

data class AiRuleCandidate(
    val id: String,
    val title: String,
    val summary: String,
    val risk: String,
    val app: AppRuleDraft,
    val originalSwipeArg: GkdSwipeArg? = null,
    val originalPosition: GkdPosition? = null,
)

data class CandidatePositionSummary(
    val action: String,
    val position: GkdPosition,
    val actionDelay: Int? = null,
    val actionCd: Int? = null,
    val matchRoot: Boolean? = null,
)

enum class AiVerificationStatus(val wire: String) {
    PASS("pass"),
    FAIL("fail"),
    UNKNOWN("unknown"),
}

enum class AiVerificationFailureCode(val wire: String) {
    APP_MISMATCH("app_mismatch"),
    PICKED_NODE_MISSING("picked_node_missing"),
    MISSING_MATCHES("missing_matches"),
    INVALID_SELECTOR("invalid_selector"),
    PARTIAL_SCOPE("partial_scope"),
    ACTIVITY_MISMATCH("activity_mismatch"),
    ZERO_HIT("zero_hit"),
    UNSATISFIED_CONDITION("unsatisfied_condition"),
    MULTI_HIT("multi_hit"),
    WRONG_TARGET("wrong_target"),
    SWIPE_INVALID("swipe_invalid"),
    INVALID_POSITION("invalid_position"),
    POSITION_OUT_OF_BOUNDS("position_out_of_bounds"),
    WRONG_POSITION("wrong_position"),
}

data class AiVerifiedNode(
    val id: Int,
    val className: String,
    val text: String?,
    val desc: String?,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

data class AiRuleVerification(
    val groupIndex: Int,
    val ruleIndex: Int,
    val matches: List<String>,
    val anyMatches: List<String>? = null,
    val status: AiVerificationStatus,
    val hitCount: Int,
    val hitNodes: List<AiVerifiedNode>,
    val hitNodeIds: List<Int>,
    val extraNodeIds: List<Int>,
    val hitPickedNode: Boolean,
    val failureCodes: List<AiVerificationFailureCode>,
    val diagnostics: List<String>,
)

data class AiCandidateVerification(
    val candidateId: String,
    val title: String,
    val status: AiVerificationStatus,
    val allRulesPass: Boolean,
    val rules: List<AiRuleVerification>,
    val matchedNodeIds: List<Int>,
    val extraNodeIds: List<Int>,
    val hitPickedNode: Boolean,
    val failureCodes: List<AiVerificationFailureCode>,
    val diagnostics: List<String>,
)

data class AiSelectorRepairResult(
    val selector: String,
    val repaired: Boolean,
    val note: String? = null,
)

data class AiRepairResult(
    val candidate: AiRuleCandidate,
    val repaired: Boolean,
    val changes: List<String>,
)

data class AiCandidateVerificationOptions(
    val allowActionDelay: Boolean = false,
    val desiredOffsetPoint: PositionPixelPoint? = null,
    val isClickPositionMode: Boolean = false,
)

data class RerankedAiCandidatesResult(
    val rankedCandidates: List<AiRuleCandidate>,
    val verifications: List<AiCandidateVerification>,
    val bestPassed: Boolean,
    val repairedCount: Int,
)

data class AiAutoRepairAssessment(
    val needsRepair: Boolean,
    val reasons: List<String>,
)

data class FewShotTarget(
    val id: Int,
    val name: String,
    val vid: String?,
    val text: String?,
    val desc: String?,
    val clickable: Boolean,
    val childCount: Int?,
    val depth: Int?,
    val bounds: List<Int>,
)

data class FewShotNodeBrief(
    val id: Int,
    val name: String,
    val vid: String?,
    val text: String?,
    val desc: String?,
    val clickable: Boolean,
    val visible: Boolean,
    val anchorWords: List<String>? = null,
)

data class FewShotContext(
    val ancestors: List<FewShotNodeBrief>,
    val siblings: List<FewShotNodeBrief>,
    val anchors: List<FewShotNodeBrief>,
    val targetPath: String,
)

data class FewShotSelectorShape(
    val kind: String,
    val hasAt: Boolean,
    val hasUnion: Boolean,
    val hasHierarchy: Boolean,
    val hasSibling: Boolean,
    val attrs: List<String> = emptyList(),
)

data class FewShotRecord(
    val id: String,
    val appId: String,
    val appName: String,
    val groupName: String?,
    val selector: String,
    val selectorShape: FewShotSelectorShape,
    val target: FewShotTarget,
    val context: FewShotContext,
    val features: List<String>,
    val action: String? = null,
    val position: GkdPosition? = null,
)

data class FewShotQuery(
    val target: FewShotTarget,
    val context: FewShotContext,
    val features: List<String>,
)

data class FewShotHit(
    val record: FewShotRecord,
    val score: Double,
)

data class FewShotFeatureInput(
    val target: FewShotTarget,
    val context: FewShotContext,
    val selectorShape: FewShotSelectorShape? = null,
)
