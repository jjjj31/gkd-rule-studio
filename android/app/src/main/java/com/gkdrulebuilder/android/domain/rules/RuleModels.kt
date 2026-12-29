package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class SelectorAttr(val wire: String) {
    ID("id"),
    VID("vid"),
    TEXT("text"),
    DESC("desc"),
    CLICKABLE("clickable"),
    VISIBLE_TO_USER("visibleToUser"),
    WIDTH("width"),
    HEIGHT("height"),
    TEXT_LENGTH("text.length"),
    DEPTH("depth"),
    INDEX("index"),
    CHILD_COUNT("childCount"),
}

enum class SelectorOperator(val wire: String) {
    EQ("eq"),
    NOT_EQ("notEq"),
    CONTAINS("contains"),
    STARTS_WITH("startsWith"),
    ENDS_WITH("endsWith"),
    NOT_STARTS_WITH("notStartsWith"),
    NOT_ENDS_WITH("notEndsWith"),
    MATCHES("matches"),
    NOT_MATCHES("notMatches"),
    LT("lt"),
    LTE("lte"),
    GT("gt"),
    GTE("gte"),
    OR_EQ("orEq"),
}

data class SelectorCondition(
    val attr: SelectorAttr,
    val op: SelectorOperator,
    val value: Any,
)

data class SimpleSelector(
    val typeName: String? = null,
    val at: Boolean = false,
    val conditions: List<SelectorCondition> = emptyList(),
)

sealed class SelectorDistance {
    data class Fixed(val distance: Int) : SelectorDistance()

    data class Tuple(val distances: List<Int>) : SelectorDistance()

    data object AnyPositive : SelectorDistance()
}

sealed class SelectorPlan {
    data class Simple(val selector: SimpleSelector) : SelectorPlan()

    data class ParentChild(
        val parent: SimpleSelector,
        val child: SimpleSelector,
        val clickTarget: String,
    ) : SelectorPlan()

    data class Sibling(
        val target: SimpleSelector,
        val neighbor: SimpleSelector,
        val relation: String,
        val distance: SelectorDistance,
    ) : SelectorPlan()

    data class ContextSibling(
        val context: SimpleSelector,
        val target: SimpleSelector,
        val relation: String,
        val distance: SelectorDistance,
    ) : SelectorPlan()

    data class MatchesChain(
        val context: SimpleSelector,
        val target: SimpleSelector,
    ) : SelectorPlan()

    data class AncestorDescendant(
        val ancestor: SimpleSelector,
        val descendant: SimpleSelector,
    ) : SelectorPlan()
}

sealed class StringOrList {
    data class Single(val value: String) : StringOrList()

    data class Multiple(val values: List<String>) : StringOrList()

    fun asList(): List<String> = when (this) {
        is Single -> listOf(value)
        is Multiple -> values
    }

    companion object {
        fun from(values: List<String>): StringOrList? = when (values.size) {
            0 -> null
            1 -> Single(values[0])
            else -> Multiple(values.toList())
        }
    }
}

typealias GkdCoordValue = com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
typealias GkdPosition = com.gkdrulebuilder.android.domain.swipe.GkdPosition
typealias GkdSwipeArg = com.gkdrulebuilder.android.domain.swipe.GkdSwipeArg

enum class ClickPositionAnchor(val wire: String) {
    NODE("node"),
    SCREEN("screen"),
    CUSTOM("custom"),
    ;

    companion object {
        fun fromWire(value: String): ClickPositionAnchor? =
            entries.firstOrNull { it.wire == value }
    }
}

data class ClickPositionDraftConfig(
    val enabled: Boolean = false,
    val anchor: ClickPositionAnchor = ClickPositionAnchor.NODE,
    val position: GkdPosition = GkdPosition(),
) {
    fun toJsonObject(): JsonObject = buildJsonObject {
        put("enabled", enabled)
        put("anchor", anchor.wire)
        put("position", position.toJsonObject())
    }

    companion object {
        fun fromJsonObject(json: JsonObject): ClickPositionDraftConfig? {
            val enabledPrimitive = json["enabled"] as? JsonPrimitive ?: return null
            if (enabledPrimitive is JsonNull || enabledPrimitive.isString) return null
            val enabled = when (enabledPrimitive.content) {
                "true" -> true
                "false" -> false
                else -> return null
            }
            val anchorPrimitive = json["anchor"] as? JsonPrimitive ?: return null
            if (anchorPrimitive is JsonNull || !anchorPrimitive.isString) return null
            val anchor = ClickPositionAnchor.fromWire(anchorPrimitive.content) ?: return null
            val position = (json["position"] as? JsonObject)?.let(GkdPosition::fromJsonObject)
                ?: GkdPosition()
            return ClickPositionDraftConfig(
                enabled = enabled,
                anchor = anchor,
                position = position,
            )
        }
    }
}

data class SwipeDraftConfig(
    val anchor: String,
    val direction: String,
    val start: GkdPosition,
    val end: GkdPosition,
    val duration: Long,
)

data class RuleSettings(
    val groupName: String = "开屏广告",
    val activityIds: String = "",
    val matchTime: Int? = 30000,
    val actionMaximum: Int? = 1,
    val actionCd: Int? = null,
    val resetMatch: String = "app",
    val action: String? = null,
    val actionDelay: Int? = null,
    val forcedTime: Int? = null,
    val matchRoot: Boolean? = null,
    val swipeDraft: SwipeDraftConfig? = null,
    val positionDraft: ClickPositionDraftConfig? = null,
)

data class RuleDraft(
    val key: Int? = 0,
    val matches: List<String> = emptyList(),
    val name: String? = null,
    val preKeys: List<Int>? = null,
    val activityIds: StringOrList? = null,
    val excludeActivityIds: StringOrList? = null,
    val anyMatches: List<String>? = null,
    val excludeMatches: List<String>? = null,
    val excludeAllMatches: List<String>? = null,
    val enable: Boolean? = null,
    val versionCodes: List<Int>? = null,
    val excludeVersionCodes: List<Int>? = null,
    val versionNames: List<String>? = null,
    val excludeVersionNames: List<String>? = null,
    val versionCode: JsonElement? = null,
    val versionName: JsonElement? = null,
    val fastQuery: Boolean? = null,
    val action: String? = null,
    val actionDelay: Int? = null,
    val matchTime: Int? = null,
    val actionMaximum: Int? = null,
    val actionCd: Int? = null,
    val cd: Int? = null,
    val delay: Int? = null,
    val matchDelay: Double? = null,
    val forcedTime: Int? = null,
    val matchRoot: Boolean? = null,
    val resetMatch: String? = null,
    val actionCdKey: String? = null,
    val actionMaximumKey: String? = null,
    val order: Int? = null,
    val priorityTime: Int? = null,
    val priorityActionMaximum: Int? = null,
    val snapshotUrls: List<String>? = null,
    val excludeSnapshotUrls: List<String>? = null,
    val exampleUrls: List<String>? = null,
    val swipeArg: GkdSwipeArg? = null,
    val position: GkdPosition? = null,
)

data class RuleActionPlan(
    val activityIds: StringOrList? = null,
    val action: String? = null,
    val actionDelay: Int? = null,
    val matchTime: Int? = null,
    val actionMaximum: Int? = null,
    val actionCd: Int? = null,
    val forcedTime: Int? = null,
    val matchRoot: Boolean? = null,
    val resetMatch: String? = null,
    val swipeArg: GkdSwipeArg? = null,
    val position: GkdPosition? = null,
    val fastQuery: Boolean? = null,
    val rankAdjustment: Int = 0,
    val riskNotes: List<String> = emptyList(),
    val debugAdvice: List<String> = emptyList(),
)

data class AppRuleGroupDraft(
    val key: Int,
    val name: String,
    val desc: String? = null,
    val fastQuery: Boolean? = null,
    val enable: Boolean? = null,
    val activityIds: StringOrList? = null,
    val excludeActivityIds: StringOrList? = null,
    val versionCodes: List<Int>? = null,
    val excludeVersionCodes: List<Int>? = null,
    val versionNames: List<String>? = null,
    val excludeVersionNames: List<String>? = null,
    val versionCode: JsonElement? = null,
    val versionName: JsonElement? = null,
    val matchTime: Int? = null,
    val actionMaximum: Int? = null,
    val actionCd: Int? = null,
    val cd: Int? = null,
    val actionDelay: Int? = null,
    val delay: Int? = null,
    val matchDelay: Double? = null,
    val forcedTime: Int? = null,
    val matchRoot: Boolean? = null,
    val resetMatch: String? = null,
    val actionCdKey: String? = null,
    val actionMaximumKey: String? = null,
    val order: Int? = null,
    val snapshotUrls: List<String>? = null,
    val excludeSnapshotUrls: List<String>? = null,
    val exampleUrls: List<String>? = null,
    val priorityTime: Int? = null,
    val priorityActionMaximum: Int? = null,
    val scopeKeys: List<Int>? = null,
    val ignoreGlobalGroupMatch: Boolean? = null,
    val action: String? = null,
    val swipeArg: GkdSwipeArg? = null,
    val position: GkdPosition? = null,
    val rules: List<RuleDraft> = emptyList(),
)

data class AppRuleDraft(
    val id: String,
    val name: String? = null,
    val groups: List<AppRuleGroupDraft> = emptyList(),
)

enum class SelectorValidationStatus(val wire: String) {
    SATISFIED("satisfied"),
    UNSATISFIED("unsatisfied"),
    INVALID("invalid"),
    PARTIAL("partial"),
}

data class SelectorValidation(
    val hitCount: Int = 0,
    val clickNodes: List<NormalizedSnapshotNode> = emptyList(),
    val supportNodes: List<NormalizedSnapshotNode> = emptyList(),
    val status: SelectorValidationStatus? = null,
    val diagnostics: List<String>? = null,
    val excludedMatches: List<String>? = null,
    val unparsedMatches: List<String>? = null,
    val failureReason: String? = null,
)

data class RiskItem(
    val label: String,
    val value: Int,
    val reason: String,
)

enum class RiskLevel(val wire: String) {
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
}

data class RiskBreakdown(
    val finalScore: Int,
    val level: RiskLevel,
    val items: List<RiskItem>,
    val positiveScore: Int,
    val cappedPositiveScore: Int,
    val penaltyScore: Int,
)

enum class MvpStrategyName(val wire: String) {
    STABLE_RESOURCE_SEMANTIC("stableResourceSemantic"),
    EXACT_VID("exactVid"),
    EXACT_ID("exactId"),
    EXACT_DESC("exactDesc"),
    TYPE_PLUS_EXACT_ATTR("typePlusExactAttr"),
    EXACT_TEXT_WITH_CONTEXT("exactTextWithContext"),
    TEXT_SKIP_GUARDED("textSkipGuarded"),
    CLICK_PARENT_DIRECT_CHILD_TEXT("clickParentDirectChildText"),
    CLICK_PARENT_BY_CHILD_ID_VID("clickParentByChildIdVid"),
    SIMPLE_SIBLING_CANCEL_VS_CTA("simpleSiblingCancelVsCTA"),
    SIMPLE_CONTEXT_RELATION("simpleContextRelation"),
    AMBIGUOUS_TARGET_NARROWING("ambiguousTargetNarrowing"),
    STRUCTURAL_TARGET_FALLBACK("structuralTargetFallback"),
    AD_CONTAINER_SKIP_FALLBACK("adContainerSkipFallback"),
    CLICKABLE_ANCESTOR_FALLBACK("clickableAncestorFallback"),
    VISIBLE_NODE_FALLBACK("visibleNodeFallback"),
    NEGATIVE_ACTION_VARIANT_UNION("negativeActionVariantUnion"),
    ;

    companion object {
        fun fromWire(value: String): MvpStrategyName? =
            entries.firstOrNull { it.wire == value }
    }
}

data class SelectorCandidate(
    val id: String,
    val strategyName: MvpStrategyName,
    val title: String,
    val plan: SelectorPlan,
    val rule: RuleDraft,
    val actionPlan: RuleActionPlan,
    val groupName: String,
    val baseScore: Int,
    val rankPenalty: Int = 0,
    val validation: SelectorValidation,
    val risk: RiskBreakdown,
    val riskNotes: List<String> = emptyList(),
    val debugAdvice: List<String> = emptyList(),
    val debugReasons: List<String> = emptyList(),
)

data class RuleGenerationPlan(
    val selectorCandidates: List<SelectorCandidate>,
    val preferredSelector: SelectorCandidate? = null,
    val actionPlan: RuleActionPlan? = null,
    val fallbackPlan: List<SelectorCandidate> = emptyList(),
    val riskNotes: List<String> = emptyList(),
    val debugAdvice: List<String> = emptyList(),
)

data class GenerationContext(
    val snapshot: NormalizedSnapshot,
    val ruleSettings: RuleSettings,
    val pickedNode: NormalizedSnapshotNode,
    val ancestors: List<NormalizedSnapshotNode>,
    val siblings: List<NormalizedSnapshotNode>,
    val clickableAncestor: NormalizedSnapshotNode? = null,
    val nearbyTextNodes: List<NormalizedSnapshotNode> = emptyList(),
)
