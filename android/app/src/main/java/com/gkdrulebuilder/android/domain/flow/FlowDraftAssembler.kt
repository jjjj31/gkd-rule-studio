package com.gkdrulebuilder.android.domain.flow

import com.gkdrulebuilder.android.domain.core.NodePickResult
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.SelectorCandidate
import com.gkdrulebuilder.android.domain.rules.StringOrList
import com.gkdrulebuilder.android.domain.rules.toJsonElement
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class FlowStepInput(
    val id: String,
    val title: String,
    val note: String = "",
    val delayNote: String = "",
    val preKeys: List<Int>? = null,
    val ruleSettings: RuleSettings,
    val scenarioId: String = "custom",
    val snapshot: NormalizedSnapshot? = null,
    val pickResult: NodePickResult? = null,
    val candidates: List<SelectorCandidate> = emptyList(),
    val selectedCandidate: SelectorCandidate? = null,
)

data class FlowDraftInput(
    val flowName: String,
    val flowDesc: String? = null,
    val groupKey: Int? = null,
    val steps: List<FlowStepInput>,
)

private data class BuildableFlowStep(
    val step: FlowStepInput,
    val snapshot: NormalizedSnapshot,
    val selectedCandidate: SelectorCandidate,
)

/**
 * 多步流程 → 组装成单个 AppRuleDraft。
 * 没有可用步骤（缺快照或未选候选）时返回 null。
 */
fun createFlowAppRuleDraft(input: FlowDraftInput): AppRuleDraft? {
    val buildableSteps = input.steps.mapNotNull { step ->
        val snapshot = step.snapshot ?: return@mapNotNull null
        val selectedCandidate = step.selectedCandidate ?: return@mapNotNull null
        BuildableFlowStep(step, snapshot, selectedCandidate)
    }
    val firstStep = buildableSteps.firstOrNull() ?: return null
    val rules = buildableSteps.mapIndexed { index, step ->
        createFlowRule(step, index, buildableSteps)
    }
    val groupFastQuery = rules.isNotEmpty() && rules.all { it.fastQuery == true }
    val groupRules = if (groupFastQuery) {
        rules.map { it.copy(fastQuery = null) }
    } else {
        rules
    }
    val flowDesc = input.flowDesc?.trim()?.takeIf { it.isNotEmpty() }

    return AppRuleDraft(
        id = firstStep.snapshot.appId,
        name = firstStep.snapshot.appInfo?.name ?: firstStep.snapshot.appId,
        groups = listOf(
            AppRuleGroupDraft(
                key = input.groupKey ?: 0,
                name = flowGroupName(input.flowName),
                desc = flowDesc,
                fastQuery = if (groupFastQuery) true else null,
                rules = groupRules,
            ),
        ),
    )
}

/** JSON5 序列化（与网页端 JSON5.stringify(draft, null, 2) 逐字一致）。 */
fun stringifyFlowRuleDraft(draft: AppRuleDraft): String {
    val base = draft.toJsonObject()
    val ordered = LinkedHashMap<String, JsonElement>(base)
    ordered["groups"] = JsonArray(
        draft.groups.map { group ->
            val baseGroup = LinkedHashMap(group.toJsonObject())
            baseGroup["rules"] = JsonArray(group.rules.map(::flowRuleToJsonObject))
            JsonObject(baseGroup)
        },
    )
    return Json5Stringifier.stringify(JsonObject(ordered))
}

private fun createFlowRule(
    step: BuildableFlowStep,
    index: Int,
    steps: List<BuildableFlowStep>,
): RuleDraft {
    val key = index + 1
    val explicitPreKeys = step.step.preKeys
    val preKeys = when {
        !explicitPreKeys.isNullOrEmpty() -> explicitPreKeys.toList()
        index == 0 -> null
        else -> steps.take(index).mapIndexed { previousIndex, _ -> previousIndex + 1 }
    }
    return step.selectedCandidate.rule.copy(
        key = key,
        name = stepRuleName(step.step, index),
        preKeys = preKeys,
    )
}

private fun flowGroupName(flowName: String): String =
    flowName.trim().ifEmpty { "未命名流程" }

private fun stepRuleName(step: FlowStepInput, index: Int): String =
    step.title.trim().ifEmpty { "步骤 ${index + 1}" }

/**
 * 网页端 createRuleDraft → applyActionPlanToRule → createFlowRule 的 JS 对象键顺序：
 * 原有字段保持位置，后补字段按覆盖顺序追加，preKeys 由流程装配追加在最后。
 */
private fun flowRuleToJsonObject(rule: RuleDraft): JsonObject {
    val result = LinkedHashMap<String, JsonElement>()
    rule.key?.let { result["key"] = JsonPrimitive(it) }
    result["matches"] = buildJsonArray { rule.matches.forEach { add(JsonPrimitive(it)) } }
    rule.name?.let { result["name"] = JsonPrimitive(it) }
    rule.activityIds?.let { result["activityIds"] = it.toJsonElement() }
    rule.fastQuery?.let { result["fastQuery"] = JsonPrimitive(it) }
    rule.matchTime?.let { result["matchTime"] = JsonPrimitive(it) }
    rule.actionMaximum?.let { result["actionMaximum"] = JsonPrimitive(it) }
    rule.actionCd?.let { result["actionCd"] = JsonPrimitive(it) }
    rule.resetMatch?.let { result["resetMatch"] = JsonPrimitive(it) }
    rule.action?.let { result["action"] = JsonPrimitive(it) }
    rule.actionDelay?.let { result["actionDelay"] = JsonPrimitive(it) }
    rule.forcedTime?.let { result["forcedTime"] = JsonPrimitive(it) }
    rule.matchRoot?.let { result["matchRoot"] = JsonPrimitive(it) }
    rule.swipeArg?.let { result["swipeArg"] = it.toJsonObject() }
    rule.position?.let { result["position"] = it.toJsonObject() }

    rule.anyMatches?.let { values ->
        result["anyMatches"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.excludeMatches?.let { values ->
        result["excludeMatches"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.excludeAllMatches?.let { values ->
        result["excludeAllMatches"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.excludeActivityIds?.let { result["excludeActivityIds"] = it.toJsonElement() }
    rule.enable?.let { result["enable"] = JsonPrimitive(it) }
    rule.versionCodes?.let { values ->
        result["versionCodes"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.excludeVersionCodes?.let { values ->
        result["excludeVersionCodes"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.versionNames?.let { values ->
        result["versionNames"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.excludeVersionNames?.let { values ->
        result["excludeVersionNames"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.versionCode?.let { result["versionCode"] = it }
    rule.versionName?.let { result["versionName"] = it }
    rule.cd?.let { result["cd"] = JsonPrimitive(it) }
    rule.delay?.let { result["delay"] = JsonPrimitive(it) }
    rule.matchDelay?.let { result["matchDelay"] = JsonPrimitive(it) }
    rule.actionCdKey?.let { result["actionCdKey"] = JsonPrimitive(it) }
    rule.actionMaximumKey?.let { result["actionMaximumKey"] = JsonPrimitive(it) }
    rule.order?.let { result["order"] = JsonPrimitive(it) }
    rule.priorityTime?.let { result["priorityTime"] = JsonPrimitive(it) }
    rule.priorityActionMaximum?.let { result["priorityActionMaximum"] = JsonPrimitive(it) }
    rule.snapshotUrls?.let { values ->
        result["snapshotUrls"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.excludeSnapshotUrls?.let { values ->
        result["excludeSnapshotUrls"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.exampleUrls?.let { values ->
        result["exampleUrls"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    rule.preKeys?.let { values ->
        result["preKeys"] = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
    }
    return JsonObject(result)
}

private object Json5Stringifier {
    private const val GAP = "  "

    fun stringify(value: JsonElement): String = serializeValue(value, "", GAP)

    private fun serializeValue(value: JsonElement, indent: String, gap: String): String = when (value) {
        is JsonNull -> "null"
        is JsonPrimitive -> serializePrimitive(value)
        is JsonArray -> serializeArray(value, indent, gap)
        is JsonObject -> serializeObject(value, indent, gap)
    }

    private fun serializePrimitive(value: JsonPrimitive): String {
        if (value.isString) return quoteString(value.content)
        val content = value.content
        return when (content) {
            "true", "false", "null" -> content
            else -> content
        }
    }

    private fun serializeArray(value: JsonArray, indent: String, gap: String): String {
        if (value.isEmpty()) return "[]"
        val childIndent = indent + gap
        val items = value.map { serializeValue(it, childIndent, gap) }
        val properties = items.joinToString(",\n$childIndent")
        return "[\n$childIndent$properties,\n$indent]"
    }

    private fun serializeObject(value: JsonObject, indent: String, gap: String): String {
        if (value.isEmpty()) return "{}"
        val childIndent = indent + gap
        val members = value.entries.map { (key, item) ->
            serializeKey(key) + ": " + serializeValue(item, childIndent, gap)
        }
        val properties = members.joinToString(",\n$childIndent")
        return "{\n$childIndent$properties,\n$indent}"
    }

    private fun serializeKey(key: String): String {
        if (key.isEmpty()) return quoteString(key)
        val first = key[0]
        if (!isIdStartChar(first)) return quoteString(key)
        for (index in 1 until key.length) {
            if (!isIdContinueChar(key[index])) return quoteString(key)
        }
        return key
    }

    private fun isIdStartChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c == '$' || c == '_' || Character.isLetter(c)

    private fun isIdContinueChar(c: Char): Boolean =
        isIdStartChar(c) || c in '0'..'9' || c == '\u200C' || c == '\u200D'

    private fun quoteString(value: String): String {
        var singleCount = 0
        var doubleCount = 0
        for (c in value) {
            when (c) {
                '\'' -> singleCount += 1
                '"' -> doubleCount += 1
            }
        }
        val quoteChar = if (0.1 + singleCount < 0.2 + doubleCount) '\'' else '"'
        val product = StringBuilder()
        for (index in value.indices) {
            val c = value[index]
            when (c) {
                '\'', '"' -> product.append(c)
                '\u0000' -> {
                    val next = value.getOrNull(index + 1)
                    if (next != null && next in '0'..'9') {
                        product.append("\\x00")
                    } else {
                        product.append("\\0")
                    }
                }
                '\b' -> product.append("\\b")
                '\u000C' -> product.append("\\f")
                '\n' -> product.append("\\n")
                '\r' -> product.append("\\r")
                '\t' -> product.append("\\t")
                '\u000B' -> product.append("\\v")
                '\\' -> product.append("\\\\")
                '\u2028' -> product.append("\\u2028")
                '\u2029' -> product.append("\\u2029")
                else -> {
                    if (c < ' ') {
                        product.append("\\x")
                        product.append(c.code.toString(16).padStart(2, '0'))
                    } else {
                        product.append(c)
                    }
                }
            }
        }
        val escaped = product.toString().replace(quoteChar.toString(), "\\$quoteChar")
        return "$quoteChar$escaped$quoteChar"
    }
}
