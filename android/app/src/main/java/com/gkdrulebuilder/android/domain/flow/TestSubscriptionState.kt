package com.gkdrulebuilder.android.domain.flow

import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.StringOrList
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ImportedRuleRecord(
    val id: String,
    val importedAt: Long,
    val appId: String,
    val appName: String,
    val groupName: String,
    val ruleName: String,
    val activityIds: StringOrList? = null,
    val matches: List<String> = emptyList(),
)

data class TestSubscriptionSummary(
    val appCount: Int,
    val groupCount: Int,
    val ruleCount: Int,
)

data class TestSubscriptionDraft(
    val apps: List<AppRuleDraft> = emptyList(),
    val dirty: Boolean = false,
    val lastImportedAt: Long? = null,
    val lastImportedSummary: TestSubscriptionSummary? = null,
    val importedSelectors: List<String> = emptyList(),
    val importedRules: List<ImportedRuleRecord> = emptyList(),
)

data class RawSubscriptionDraft(
    val id: Int,
    val name: String,
    val version: Int,
    val author: String,
    val apps: List<AppRuleDraft>,
)

private val GROUP_RUNTIME_FIELDS = listOf(
    "desc",
    "activityIds",
    "excludeActivityIds",
    "fastQuery",
    "matchRoot",
    "forcedTime",
    "matchTime",
    "matchDelay",
    "actionMaximum",
    "actionCd",
    "actionDelay",
    "cd",
    "delay",
    "order",
    "priorityTime",
    "priorityActionMaximum",
    "scopeKeys",
    "ignoreGlobalGroupMatch",
    "resetMatch",
    "action",
    "swipeArg",
    "position",
    "enable",
    "versionCode",
    "versionCodes",
    "excludeVersionCodes",
    "versionName",
    "versionNames",
    "excludeVersionNames",
)

/** 初始空测试订阅。每次新建状态时调用。 */
fun createEmptyTestSubscription(): TestSubscriptionDraft = TestSubscriptionDraft()

/**
 * 把一条 AppRuleDraft 添加到测试订阅里。
 * 同一个 appId 会合并 group，同名 selector 不会重复追加。
 */
fun addAppDraftToTestSubscription(
    draft: TestSubscriptionDraft,
    appDraft: AppRuleDraft,
): TestSubscriptionDraft {
    var next = draft.copy(
        apps = draft.apps.map { cloneAppDraft(it) },
        dirty = true,
    )
    for (group in appDraft.groups) {
        next = addGroupToTestSubscription(next, appDraft, group)
    }
    return next
}

/**
 * 输出完整的 GKD 兼容 HTTP 订阅对象，用于 deviceApi.updateSubscription。
 * 所有 null/undefined 字段已在各模型序列化时省略，绝不输出 null 键。
 */
fun exportRawSubscription(draft: TestSubscriptionDraft): RawSubscriptionDraft = RawSubscriptionDraft(
    id = 0,
    name = "GKD Rule Studio 测试订阅",
    version = 1,
    author = "local",
    apps = draft.apps.map(::cloneAppDraft),
)

/** 供 GkdDeviceService.updateSubscriptionJson 直接发送的 JSON 字符串。 */
fun exportRawSubscriptionJson(draft: TestSubscriptionDraft): String =
    exportRawSubscription(draft).toJsonObject().toString()

fun RawSubscriptionDraft.toJsonObject(): JsonObject = buildJsonObject {
    put("id", id)
    put("name", name)
    put("version", version)
    put("author", author)
    put("apps", JsonArray(apps.map(::rawSubscriptionAppToJsonObject)))
}

private fun rawSubscriptionAppToJsonObject(app: AppRuleDraft): JsonObject {
    val base = app.toJsonObject()
    val groups = app.groups.map { group ->
        val groupJson = group.toJsonObject()
        val rules = group.rules.map { rule ->
            val ruleJson = rule.toJsonObject()
            if (rule.matches.isEmpty() && !rule.anyMatches.isNullOrEmpty()) {
                JsonObject(ruleJson.filterKeys { it != "matches" })
            } else {
                ruleJson
            }
        }
        JsonObject(groupJson + ("rules" to JsonArray(rules)))
    }
    return JsonObject(base + ("groups" to JsonArray(groups)))
}

fun summarizeTestSubscription(draft: TestSubscriptionDraft): TestSubscriptionSummary =
    TestSubscriptionSummary(
        appCount = draft.apps.size,
        groupCount = draft.apps.sumOf { it.groups.size },
        ruleCount = draft.apps.sumOf { app -> app.groups.sumOf { it.rules.size } },
    )

private fun addGroupToTestSubscription(
    draft: TestSubscriptionDraft,
    sourceApp: AppRuleDraft,
    sourceGroup: AppRuleGroupDraft,
): TestSubscriptionDraft {
    val apps = draft.apps.map(::cloneAppDraft).toMutableList()
    var appIndex = apps.indexOfFirst { it.id == sourceApp.id }
    var app = if (appIndex >= 0) {
        apps[appIndex]
    } else {
        AppRuleDraft(id = sourceApp.id, name = sourceApp.name, groups = emptyList())
    }

    val groups = app.groups.toMutableList()
    var groupIndex = groups.indexOfFirst { canMergeGroups(it, sourceGroup) }
    val isNewGroup = groupIndex < 0
    var group = if (isNewGroup) {
        val created = sourceGroup.copy(
            key = nextGroupKey(app),
            rules = emptyList(),
        )
        groups.add(created)
        groupIndex = groups.size - 1
        created
    } else {
        groups[groupIndex]
    }

    val rules = group.rules.toMutableList()
    for (rule in sourceGroup.rules) {
        if (rules.any { sameRuleSelector(it, rule) }) continue
        val usedKeys = rules.mapNotNull { it.key }.toSet()
        val incomingKey = rule.key ?: 0
        val ruleKey = if (isNewGroup && incomingKey !in usedKeys) {
            incomingKey
        } else {
            nextRuleKey(rules)
        }
        rules.add(normalizeRuleForStorage(rule, ruleKey))
    }
    group = group.copy(rules = rules.toList())
    groups[groupIndex] = group

    app = app.copy(groups = groups.toList())
    if (appIndex >= 0) {
        apps[appIndex] = app
    } else {
        appIndex = apps.size
        apps.add(app)
    }

    return draft.copy(apps = apps, dirty = true)
}

private fun canMergeGroups(
    existing: AppRuleGroupDraft,
    incoming: AppRuleGroupDraft,
): Boolean {
    if (existing.name != incoming.name) return false
    if (hasKeyReferenceConflict(existing, incoming)) return false
    for (field in GROUP_RUNTIME_FIELDS) {
        val existingValue = stableSerialize(normalizeGroupFieldValue(field, existing))
        val incomingValue = stableSerialize(normalizeGroupFieldValue(field, incoming))
        if (existingValue != incomingValue) return false
    }
    return true
}

private fun normalizeGroupFieldValue(field: String, group: AppRuleGroupDraft): JsonElement =
    when (field) {
        "desc" -> group.desc?.let(::JsonPrimitive) ?: JsonNull
        "activityIds" -> normalizeOptionalStringList(group.activityIds)
        "excludeActivityIds" -> normalizeOptionalStringList(group.excludeActivityIds)
        "versionNames" -> normalizeOptionalStringList(group.versionNames?.let { StringOrList.Multiple(it) })
        "excludeVersionNames" ->
            normalizeOptionalStringList(group.excludeVersionNames?.let { StringOrList.Multiple(it) })
        "versionCodes" -> normalizeOptionalNumberList(group.versionCodes)
        "excludeVersionCodes" -> normalizeOptionalNumberList(group.excludeVersionCodes)
        "scopeKeys" -> normalizeOptionalNumberList(group.scopeKeys)
        "fastQuery" -> group.fastQuery?.let(::JsonPrimitive) ?: JsonNull
        "matchRoot" -> group.matchRoot?.let(::JsonPrimitive) ?: JsonNull
        "forcedTime" -> group.forcedTime?.let(::JsonPrimitive) ?: JsonNull
        "matchTime" -> group.matchTime?.let(::JsonPrimitive) ?: JsonNull
        "matchDelay" -> group.matchDelay?.let(::JsonPrimitive) ?: JsonNull
        "actionMaximum" -> group.actionMaximum?.let(::JsonPrimitive) ?: JsonNull
        "actionCd" -> group.actionCd?.let(::JsonPrimitive) ?: JsonNull
        "actionDelay" -> group.actionDelay?.let(::JsonPrimitive) ?: JsonNull
        "cd" -> group.cd?.let(::JsonPrimitive) ?: JsonNull
        "delay" -> group.delay?.let(::JsonPrimitive) ?: JsonNull
        "order" -> group.order?.let(::JsonPrimitive) ?: JsonNull
        "priorityTime" -> group.priorityTime?.let(::JsonPrimitive) ?: JsonNull
        "priorityActionMaximum" -> group.priorityActionMaximum?.let(::JsonPrimitive) ?: JsonNull
        "ignoreGlobalGroupMatch" -> group.ignoreGlobalGroupMatch?.let(::JsonPrimitive) ?: JsonNull
        "resetMatch" -> group.resetMatch?.let(::JsonPrimitive) ?: JsonNull
        "action" -> group.action?.let(::JsonPrimitive) ?: JsonNull
        "swipeArg" -> group.swipeArg?.toJsonObject() ?: JsonNull
        "position" -> group.position?.toJsonObject() ?: JsonNull
        "enable" -> group.enable?.let(::JsonPrimitive) ?: JsonNull
        "versionCode" -> group.versionCode ?: JsonNull
        "versionName" -> group.versionName ?: JsonNull
        else -> JsonNull
    }

private fun hasKeyReferenceConflict(
    existing: AppRuleGroupDraft,
    incoming: AppRuleGroupDraft,
): Boolean = groupUsesKeyReferences(existing) || groupUsesKeyReferences(incoming)

private fun groupUsesKeyReferences(group: AppRuleGroupDraft): Boolean {
    if (hasNonEmptyKeyRef(group.actionCdKey) || hasNonEmptyKeyRef(group.actionMaximumKey)) {
        return true
    }
    return group.rules.any { rule ->
        hasNonEmptyKeyRef(rule.preKeys) ||
            hasNonEmptyKeyRef(rule.actionCdKey) ||
            hasNonEmptyKeyRef(rule.actionMaximumKey)
    }
}

private fun hasNonEmptyKeyRef(value: Any?): Boolean = when (value) {
    null -> false
    is Collection<*> -> value.isNotEmpty()
    else -> true
}

private fun sameRuleSelector(a: RuleDraft, b: RuleDraft): Boolean =
    ruleFingerprint(a) == ruleFingerprint(b)

private fun ruleFingerprint(rule: RuleDraft): String {
    val fields = LinkedHashMap<String, JsonElement>()
    fields["matches"] = normalizeOptionalStringList(rule.matches)
    fields["anyMatches"] = normalizeOptionalStringList(rule.anyMatches)
    fields["excludeMatches"] = normalizeOptionalStringList(rule.excludeMatches)
    fields["excludeAllMatches"] = normalizeOptionalStringList(rule.excludeAllMatches)
    fields["activityIds"] = normalizeOptionalStringList(rule.activityIds)
    fields["excludeActivityIds"] = normalizeOptionalStringList(rule.excludeActivityIds)
    fields["action"] = rule.action?.let(::JsonPrimitive) ?: JsonNull
    fields["actionDelay"] = rule.actionDelay?.let(::JsonPrimitive) ?: JsonNull
    fields["actionMaximum"] = rule.actionMaximum?.let(::JsonPrimitive) ?: JsonNull
    fields["actionCd"] = rule.actionCd?.let(::JsonPrimitive) ?: JsonNull
    fields["cd"] = rule.cd?.let(::JsonPrimitive) ?: JsonNull
    fields["delay"] = rule.delay?.let(::JsonPrimitive) ?: JsonNull
    fields["matchTime"] = rule.matchTime?.let(::JsonPrimitive) ?: JsonNull
    fields["matchDelay"] = rule.matchDelay?.let(::JsonPrimitive) ?: JsonNull
    fields["forcedTime"] = rule.forcedTime?.let(::JsonPrimitive) ?: JsonNull
    fields["resetMatch"] = rule.resetMatch?.let(::JsonPrimitive) ?: JsonNull
    fields["enable"] = rule.enable?.let(::JsonPrimitive) ?: JsonNull
    fields["swipeArg"] = rule.swipeArg?.toJsonObject() ?: JsonNull
    fields["order"] = rule.order?.let(::JsonPrimitive) ?: JsonNull
    fields["priorityTime"] = rule.priorityTime?.let(::JsonPrimitive) ?: JsonNull
    fields["priorityActionMaximum"] = rule.priorityActionMaximum?.let(::JsonPrimitive) ?: JsonNull
    fields["matchRoot"] = rule.matchRoot?.let(::JsonPrimitive) ?: JsonNull
    fields["fastQuery"] = rule.fastQuery?.let(::JsonPrimitive) ?: JsonNull
    fields["position"] = rule.position?.toJsonObject() ?: JsonNull
    fields["preKeys"] = normalizeOptionalNumberList(rule.preKeys)
    fields["versionCode"] = rule.versionCode ?: JsonNull
    fields["versionCodes"] = normalizeOptionalNumberList(rule.versionCodes)
    fields["excludeVersionCodes"] = normalizeOptionalNumberList(rule.excludeVersionCodes)
    fields["versionName"] = rule.versionName ?: JsonNull
    fields["versionNames"] = normalizeOptionalStringList(rule.versionNames?.let { StringOrList.Multiple(it) })
    fields["excludeVersionNames"] =
        normalizeOptionalStringList(rule.excludeVersionNames?.let { StringOrList.Multiple(it) })
    return stableSerialize(JsonObject(fields))
}

private fun normalizeRuleForStorage(rule: RuleDraft, key: Int): RuleDraft {
    val normalizedMatches = rule.matches
    val normalizedAnyMatches = rule.anyMatches?.takeIf { it.isNotEmpty() }
    if (normalizedMatches.isEmpty() && normalizedAnyMatches.isNullOrEmpty()) {
        throw IllegalArgumentException("规则缺少 matches")
    }
    return rule.copy(
        key = key,
        matches = normalizedMatches,
        anyMatches = normalizedAnyMatches,
    )
}

private fun nextGroupKey(app: AppRuleDraft): Int {
    val keys = app.groups.mapNotNull { it.key }
    return if (keys.isEmpty()) 0 else (keys.maxOrNull() ?: 0) + 1
}

private fun nextRuleKey(rules: List<RuleDraft>): Int {
    val keys = rules.mapNotNull { it.key }
    return if (keys.isEmpty()) 0 else (keys.maxOrNull() ?: 0) + 1
}

private fun cloneAppDraft(app: AppRuleDraft): AppRuleDraft = app.copy(
    groups = app.groups.map { group ->
        group.copy(
            rules = group.rules.map { rule ->
                rule.copy(
                    matches = rule.matches.toList(),
                    preKeys = rule.preKeys?.toList(),
                    anyMatches = rule.anyMatches?.toList(),
                    excludeMatches = rule.excludeMatches?.toList(),
                    excludeAllMatches = rule.excludeAllMatches?.toList(),
                    versionCodes = rule.versionCodes?.toList(),
                    excludeVersionCodes = rule.excludeVersionCodes?.toList(),
                    versionNames = rule.versionNames?.toList(),
                    excludeVersionNames = rule.excludeVersionNames?.toList(),
                    snapshotUrls = rule.snapshotUrls?.toList(),
                    excludeSnapshotUrls = rule.excludeSnapshotUrls?.toList(),
                    exampleUrls = rule.exampleUrls?.toList(),
                )
            },
        )
    },
)

private fun normalizeOptionalStringList(value: Any?): JsonArray {
    val items: List<String> = when (value) {
        is StringOrList -> value.asList().filterIsInstance<String>()
        is String -> listOf(value)
        is List<*> -> value.filterIsInstance<String>()
        else -> emptyList()
    }
    return JsonArray(items.map(::JsonPrimitive))
}

private fun normalizeOptionalNumberList(value: List<Int>?): JsonArray =
    JsonArray(value.orEmpty().map(::JsonPrimitive))

private fun stableSerialize(value: JsonElement?): String = when (value) {
    null, is JsonNull -> "null"
    is JsonPrimitive -> value.toString()
    is JsonArray -> value.joinToString(prefix = "[", postfix = "]", separator = ",") { stableSerialize(it) }
    is JsonObject -> value.entries
        .sortedBy { it.key }
        .joinToString(prefix = "{", postfix = "}", separator = ",") { (key, item) ->
            JsonPrimitive(key).toString() + ":" + stableSerialize(item)
        }
}
