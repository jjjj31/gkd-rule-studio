package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.floor

private data class GroupFields(
    val matchTime: Int? = null,
    val actionMaximum: Int? = null,
    val actionCd: Int? = null,
    val forcedTime: Int? = null,
    val matchRoot: Boolean? = null,
    val resetMatch: String? = null,
)

fun createAppRuleDraft(
    snapshot: NormalizedSnapshot,
    candidate: SelectorCandidate,
    fallbackCandidates: List<SelectorCandidate> = emptyList(),
): AppRuleDraft {
    val draftCandidates = selectDraftCandidates(candidate, fallbackCandidates)
    val primaryCandidate = draftCandidates.firstOrNull() ?: candidate
    val (groupFields, rule) = splitGroupFields(primaryCandidate.rule)
    val fallbackRules = draftCandidates.drop(1).map { fallbackCandidate ->
        splitGroupFields(fallbackCandidate.rule).second
    }

    val rules = mutableListOf<RuleDraft>()
    rules.add(rule.copy(key = 0))
    fallbackRules.forEachIndexed { index, fallbackRule ->
        rules.add(fallbackRule.copy(key = index + 1))
    }

    val group = AppRuleGroupDraft(
        key = 0,
        name = groupNameForDraft(primaryCandidate),
        matchTime = groupFields.matchTime,
        actionMaximum = groupFields.actionMaximum,
        actionCd = groupFields.actionCd,
        forcedTime = groupFields.forcedTime,
        matchRoot = groupFields.matchRoot,
        resetMatch = groupFields.resetMatch,
        rules = rules,
    )

    return AppRuleDraft(
        id = snapshot.appId,
        name = snapshot.appInfo?.name ?: snapshot.appId,
        groups = listOf(group),
    )
}

fun createAppRuleDraft(
    snapshot: NormalizedSnapshot,
    ruleSettings: RuleSettings,
    candidate: SelectorCandidate,
    fallbackCandidates: List<SelectorCandidate> = emptyList(),
): AppRuleDraft {
    val effectiveCandidate = if (
        candidate.groupName.isBlank() &&
        ruleSettings.groupName.isNotBlank()
    ) {
        candidate.copy(groupName = ruleSettings.groupName)
    } else {
        candidate
    }
    return createAppRuleDraft(snapshot, effectiveCandidate, fallbackCandidates)
}

fun selectFallbackCandidates(
    primary: SelectorCandidate,
    candidates: List<SelectorCandidate>,
): List<SelectorCandidate> {
    val seen = linkedSetOf(primary.rule.matches.joinToString("\n"))
    val fallbackStrategies = if (
        primary.strategyName == MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK
    ) {
        emptyList()
    } else {
        listOf(MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK)
    }

    return candidates.filter { candidate ->
        if (candidate.strategyName !in fallbackStrategies) return@filter false
        val key = candidate.rule.matches.joinToString("\n")
        if (!seen.add(key)) return@filter false
        candidate.validation.hitCount > 0 &&
            (candidate.validation.status ?: SelectorValidationStatus.SATISFIED) ==
            SelectorValidationStatus.SATISFIED &&
            candidate.risk.finalScore >= 70
    }
}

private fun selectDraftCandidates(
    primary: SelectorCandidate,
    candidates: List<SelectorCandidate>,
): List<SelectorCandidate> {
    val fallbackCandidates = selectFallbackCandidates(primary, candidates)
    val promoted = findWebViewActionCandidate(primary, fallbackCandidates)
    if (promoted != null) return listOf(promoted)
    return listOf(primary) + fallbackCandidates
}

private fun findWebViewActionCandidate(
    primary: SelectorCandidate,
    candidates: List<SelectorCandidate>,
): SelectorCandidate? {
    if (primary.rule.action == "swipe") return primary
    if (primary.strategyName == MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK) return null
    if (primary.strategyName != MvpStrategyName.STABLE_RESOURCE_SEMANTIC) return null
    return candidates.firstOrNull { candidate ->
        candidate.strategyName == MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK &&
            candidate.actionPlan.action == "clickCenter" &&
            candidate.actionPlan.actionDelay != null &&
            candidate.actionPlan.matchRoot == true
    }
}

fun createRuleGenerationPlan(candidates: List<SelectorCandidate>): RuleGenerationPlan {
    val preferredSelector = candidates.firstOrNull()
    val fallbackPlan = if (preferredSelector != null) {
        selectFallbackCandidates(preferredSelector, candidates)
    } else {
        emptyList()
    }
    return RuleGenerationPlan(
        selectorCandidates = candidates,
        preferredSelector = preferredSelector,
        actionPlan = preferredSelector?.actionPlan,
        fallbackPlan = fallbackPlan,
        riskNotes = preferredSelector?.riskNotes.orEmpty(),
        debugAdvice = preferredSelector?.debugAdvice.orEmpty(),
    )
}

private fun splitGroupFields(rule: RuleDraft): Pair<GroupFields, RuleDraft> {
    val groupFields = GroupFields(
        matchTime = rule.matchTime,
        actionMaximum = rule.actionMaximum,
        actionCd = rule.actionCd,
        forcedTime = rule.forcedTime,
        matchRoot = rule.matchRoot,
        resetMatch = rule.resetMatch,
    )
    val remainingRule = rule.copy(
        matchTime = null,
        actionMaximum = null,
        actionCd = null,
        forcedTime = null,
        matchRoot = null,
        resetMatch = null,
    )
    return groupFields to remainingRule
}

private fun groupNameForDraft(candidate: SelectorCandidate): String {
    if (
        candidate.strategyName == MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK &&
        candidate.groupName == "开屏广告"
    ) {
        return "全屏广告"
    }
    return candidate.groupName
}

fun stringifyRuleDraft(draft: AppRuleDraft): String {
    val compacted = compactSingletonMatches(draft.toJsonObject())
    return PRETTY_JSON.encodeToString(JsonElement.serializer(), compacted)
}

private val PRETTY_JSON = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

fun compactSingletonMatches(value: JsonElement): JsonElement = when (value) {
    is JsonObject -> JsonObject(
        value.mapValues { (key, item) ->
            if (
                key == "matches" &&
                item is JsonArray &&
                item.size == 1 &&
                item[0] is JsonPrimitive &&
                (item[0] as JsonPrimitive).isString
            ) {
                item[0]
            } else {
                compactSingletonMatches(item)
            }
        },
    )

    is JsonArray -> JsonArray(value.map(::compactSingletonMatches))
    else -> value
}

fun AppRuleDraft.toJsonObject(): JsonObject = buildJsonObject {
    put("id", id)
    name?.let { put("name", it) }
    put(
        "groups",
        buildJsonArray {
            groups.forEach { add(it.toJsonObject()) }
        },
    )
}

fun AppRuleGroupDraft.toJsonObject(): JsonObject = buildJsonObject {
    put("key", key)
    put("name", name)
    desc?.let { put("desc", it) }
    fastQuery?.let { put("fastQuery", it) }
    enable?.let { put("enable", it) }
    activityIds?.let { put("activityIds", it.toJsonElement()) }
    excludeActivityIds?.let { put("excludeActivityIds", it.toJsonElement()) }
    versionCodes?.let { put("versionCodes", it.toJsonIntArray()) }
    excludeVersionCodes?.let { put("excludeVersionCodes", it.toJsonIntArray()) }
    versionNames?.let { put("versionNames", it.toJsonStringArray()) }
    excludeVersionNames?.let { put("excludeVersionNames", it.toJsonStringArray()) }
    versionCode?.let { put("versionCode", it) }
    versionName?.let { put("versionName", it) }
    matchTime?.let { put("matchTime", it) }
    actionMaximum?.let { put("actionMaximum", it) }
    actionCd?.let { put("actionCd", it) }
    cd?.let { put("cd", it) }
    actionDelay?.let { put("actionDelay", it) }
    delay?.let { put("delay", it) }
    matchDelay?.let { put("matchDelay", it) }
    forcedTime?.let { put("forcedTime", it) }
    matchRoot?.let { put("matchRoot", it) }
    resetMatch?.let { put("resetMatch", it) }
    actionCdKey?.let { put("actionCdKey", it) }
    actionMaximumKey?.let { put("actionMaximumKey", it) }
    order?.let { put("order", it) }
    snapshotUrls?.let { put("snapshotUrls", it.toJsonStringArray()) }
    excludeSnapshotUrls?.let { put("excludeSnapshotUrls", it.toJsonStringArray()) }
    exampleUrls?.let { put("exampleUrls", it.toJsonStringArray()) }
    priorityTime?.let { put("priorityTime", it) }
    priorityActionMaximum?.let { put("priorityActionMaximum", it) }
    scopeKeys?.let { put("scopeKeys", it.toJsonIntArray()) }
    ignoreGlobalGroupMatch?.let { put("ignoreGlobalGroupMatch", it) }
    action?.let { put("action", it) }
    swipeArg?.let { put("swipeArg", it.toJsonObject()) }
    position?.let { put("position", it.toJsonObject()) }
    put(
        "rules",
        buildJsonArray {
            rules.forEach { add(it.toJsonObject()) }
        },
    )
}

fun RuleDraft.toJsonObject(): JsonObject = buildJsonObject {
    key?.let { put("key", it) }
    put("matches", matches.toJsonStringArray())
    name?.let { put("name", it) }
    preKeys?.let { put("preKeys", it.toJsonIntArray()) }
    activityIds?.let { put("activityIds", it.toJsonElement()) }
    excludeActivityIds?.let { put("excludeActivityIds", it.toJsonElement()) }
    anyMatches?.let { put("anyMatches", it.toJsonStringArray()) }
    excludeMatches?.let { put("excludeMatches", it.toJsonStringArray()) }
    excludeAllMatches?.let { put("excludeAllMatches", it.toJsonStringArray()) }
    enable?.let { put("enable", it) }
    versionCodes?.let { put("versionCodes", it.toJsonIntArray()) }
    excludeVersionCodes?.let { put("excludeVersionCodes", it.toJsonIntArray()) }
    versionNames?.let { put("versionNames", it.toJsonStringArray()) }
    excludeVersionNames?.let { put("excludeVersionNames", it.toJsonStringArray()) }
    versionCode?.let { put("versionCode", it) }
    versionName?.let { put("versionName", it) }
    fastQuery?.let { put("fastQuery", it) }
    action?.let { put("action", it) }
    actionDelay?.let { put("actionDelay", it) }
    matchTime?.let { put("matchTime", it) }
    actionMaximum?.let { put("actionMaximum", it) }
    actionCd?.let { put("actionCd", it) }
    cd?.let { put("cd", it) }
    delay?.let { put("delay", it) }
    matchDelay?.let { put("matchDelay", it) }
    forcedTime?.let { put("forcedTime", it) }
    matchRoot?.let { put("matchRoot", it) }
    resetMatch?.let { put("resetMatch", it) }
    actionCdKey?.let { put("actionCdKey", it) }
    actionMaximumKey?.let { put("actionMaximumKey", it) }
    order?.let { put("order", it) }
    priorityTime?.let { put("priorityTime", it) }
    priorityActionMaximum?.let { put("priorityActionMaximum", it) }
    snapshotUrls?.let { put("snapshotUrls", it.toJsonStringArray()) }
    excludeSnapshotUrls?.let { put("excludeSnapshotUrls", it.toJsonStringArray()) }
    exampleUrls?.let { put("exampleUrls", it.toJsonStringArray()) }
    swipeArg?.let { put("swipeArg", it.toJsonObject()) }
    position?.let { put("position", it.toJsonObject()) }
}

fun StringOrList.toJsonElement(): JsonElement = when (this) {
    is StringOrList.Single -> JsonPrimitive(value)
    is StringOrList.Multiple -> values.toJsonStringArray()
}

fun GkdSwipeArg.toJsonObject(): JsonObject = buildJsonObject {
    put("start", start.toJsonObject())
    end?.let { put("end", it.toJsonObject()) }
    put("duration", duration)
}

fun GkdPosition.toJsonObject(): JsonObject = buildJsonObject {
    entries().forEach { (key, value) ->
        when (value) {
            is GkdCoordValue.Text -> put(key, value.value)
            is GkdCoordValue.Number -> put(key, jsonCoordinateNumber(value.value))
        }
    }
}

private fun jsonCoordinateNumber(value: Double): JsonElement {
    if (
        value.isFinite() &&
        value == floor(value) &&
        abs(value) <= 9_007_199_254_740_991.0
    ) {
        return JsonPrimitive(value.toLong())
    }
    return JsonPrimitive(value)
}

private fun List<String>.toJsonStringArray(): JsonArray =
    buildJsonArray { forEach { add(JsonPrimitive(it)) } }

private fun List<Int>.toJsonIntArray(): JsonArray =
    buildJsonArray { forEach { add(JsonPrimitive(it)) } }
