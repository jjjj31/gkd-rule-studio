package com.gkdrulebuilder.android.domain.ai

import com.gkdrulebuilder.android.domain.flow.parseJson5Value
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdSwipeArg
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.StringOrList
import com.gkdrulebuilder.android.domain.rules.formatGkdRuleValidationIssues
import com.gkdrulebuilder.android.domain.rules.validateAppRuleDraftJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.floor

private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991.0

private val FENCED_SNIPPET_PATTERN = Regex(
    """```(?:json5?|javascript|js)?\s*([\s\S]*?)```""",
    RegexOption.IGNORE_CASE,
)
private val EXPORT_PREFIX_PATTERN = Regex(
    """^((?:\s|//[^\n]*\n|/\*[\s\S]*?\*/)*)(?:export\s+default|module\.exports\s*=)\s+""",
    RegexOption.IGNORE_CASE,
)
private val TRAILING_SEMICOLONS_PATTERN = Regex(";+\\s*$")
private val PASTED_RULE_TITLE_PATTERN = Regex("""^粘贴规则\s*\d*$""")
private val POSITION_KEYS = listOf("left", "top", "right", "bottom", "x", "y")

/**
 * 轻量级 JSON5 修复：与 TypeScript 端保持相同语义。
 * 1. 直接解析成功且结构为 candidates 包装或 GKD app 时原样返回；
 * 2. 顶层是裸数组时补成 `{ candidates: [...] }`；
 * 3. 其他情况原样返回，由上层解析器给出错误。
 */
fun tryRepairJson5(source: String): String {
    try {
        val parsed = parseJson5Value(source)
        if (
            parsed is JsonObject &&
            (parsed["candidates"] is JsonArray || isAppDraftLike(parsed))
        ) {
            return source
        }
    } catch (_: Exception) {
        // fall through to repair
    }

    val trimmed = source.trim()
    if (trimmed.startsWith("[")) {
        val wrapped = "{ candidates: $trimmed }"
        try {
            parseJson5Value(wrapped)
            return wrapped
        } catch (_: Exception) {
            // 包裹失败，继续原样返回
        }
    }

    return source
}

fun parseAiCandidates(source: String): List<AiRuleCandidate> {
    val fencedSnippets = extractFencedSnippets(source)
    var candidates = parseFencedSnippets(fencedSnippets)

    if (candidates.isEmpty()) {
        val objectSnippets = extractBalancedObjects(source)
        candidates = parseCandidateSnippets(objectSnippets)
    }

    if (candidates.isEmpty()) {
        val raw = extractJsonLikeText(source)
        val repaired = tryRepairJson5(raw)
        val parsed = parseJson5Value(repaired)
        candidates = normalizeAiCandidatePayload(parsed, throwOnInvalid = true)
    }

    val seenIds = LinkedHashSet<String>()
    return candidates.mapIndexed { index, candidate ->
        val rawId = candidate.id.trim()
        val id = if (rawId.isNotEmpty() && seenIds.add(rawId)) {
            rawId
        } else {
            "ai-${index + 1}".also(seenIds::add)
        }
        val title = if (shouldReplaceCandidateTitle(candidate.title, candidates)) {
            "测试版 ${candidateLabel(index)}"
        } else {
            candidate.title
        }
        candidate.copy(id = id, title = title)
    }
}

internal fun decodeAiRuleCandidateElement(
    value: JsonElement,
    index: Int = 0,
    validateApp: Boolean = true,
): AiRuleCandidate = normalizeCandidate(value, index, validateApp)

private fun normalizeCandidate(
    value: JsonElement,
    index: Int,
    validateApp: Boolean = true,
): AiRuleCandidate {
    val candidate = value as? JsonObject
        ?: throw IllegalArgumentException("AI 返回候选 ${index + 1} 必须是对象")
    val appElement = candidate["app"]
    if (appElement == null || appElement is JsonNull) {
        throw IllegalArgumentException("AI 返回候选缺少 app")
    }

    val rawId = candidate["id"].asStrictStringOrNull()?.trim()
    val rawTitle = candidate["title"].asStrictStringOrNull()?.trim()
    val normalized = AiRuleCandidate(
        id = if (!rawId.isNullOrEmpty()) rawId else "ai-${index + 1}",
        title = if (!rawTitle.isNullOrEmpty()) rawTitle else "测试版 ${index + 1}",
        summary = candidate["summary"].asStrictStringOrNull().orEmpty(),
        risk = candidate["risk"].asStrictStringOrNull().orEmpty(),
        app = normalizeAppDraft(appElement),
    )

    if (!validateApp) return normalized

    val rawAppForValidation = normalizeRawAppForStrictValidation(appElement)
    val validation = validateAppRuleDraftJson(
        rawAppForValidation,
        strict = true,
        validateSelectors = true,
    )
    if (!validation.valid) {
        throw IllegalArgumentException(
            "AI 返回候选 ${index + 1} 的 app 不合法：${formatGkdRuleValidationIssues(validation)}",
        )
    }
    return normalized
}

private fun parseFencedSnippets(snippets: List<String>): List<AiRuleCandidate> {
    val out = mutableListOf<AiRuleCandidate>()
    for (snippet in uniqueStrings(snippets)) {
        val cleaned = cleanCodeSnippet(snippet)
        val direct = parseCandidateSnippets(listOf(tryRepairJson5(cleaned)))
        if (direct.isNotEmpty()) {
            out.addAll(direct)
            continue
        }
        val balanced = extractBalancedObjects(cleaned)
        if (balanced.isNotEmpty()) {
            out.addAll(parseCandidateSnippets(balanced))
        }
    }
    return out
}

private fun parseCandidateSnippets(snippets: List<String>): List<AiRuleCandidate> {
    val out = mutableListOf<AiRuleCandidate>()
    for (text in uniqueStrings(snippets)) {
        try {
            val parsed = parseJson5Value(text)
            out.addAll(normalizeAiCandidatePayload(parsed, throwOnInvalid = false))
        } catch (_: Exception) {
            // 跳过无法解析的片段
        }
    }
    return out
}

private fun normalizeAiCandidatePayload(
    parsed: JsonElement,
    throwOnInvalid: Boolean,
): List<AiRuleCandidate> {
    if (parsed is JsonObject && parsed["candidates"] is JsonArray) {
        return (parsed["candidates"] as JsonArray).mapIndexed { index, candidate ->
            normalizeCandidate(candidate, index)
        }
    }

    if (isAppDraftLike(parsed)) {
        val rawAppForValidation = normalizeRawAppForStrictValidation(parsed)
        val validation = validateAppRuleDraftJson(
            rawAppForValidation,
            strict = true,
            validateSelectors = true,
        )
        if (!validation.valid) {
            throw IllegalArgumentException(
                "AI 返回的 app 不合法：${formatGkdRuleValidationIssues(validation)}",
            )
        }
        val app = normalizeAppDraft(parsed)
        return listOf(
            AiRuleCandidate(
                id = "pasted-rule-1",
                title = "粘贴规则 1",
                summary = "从 AI 粘贴内容提取",
                risk = "请先加入测试区验证",
                app = app,
            ),
        )
    }

    if (throwOnInvalid) {
        throw IllegalArgumentException("AI 返回内容必须包含 candidates 数组或 GKD app 规则对象")
    }
    return emptyList()
}

private fun isAppDraftLike(value: JsonElement): Boolean {
    if (value !is JsonObject) return false
    if (value["id"].asStrictStringOrNull() == null) return false
    val groups = value["groups"] as? JsonArray ?: return false
    return groups.any { groupElement ->
        val group = groupElement as? JsonObject ?: return@any false
        val rules = group["rules"] as? JsonArray ?: return@any false
        rules.any { ruleElement ->
            val rule = ruleElement as? JsonObject ?: return@any false
            val matches = rule["matches"]
            val anyMatches = rule["anyMatches"]
            matches.isStringOrStringArray() || anyMatches.isStringOrStringArray()
        }
    }
}

private fun JsonElement?.isStringOrStringArray(): Boolean {
    if (this is JsonPrimitive) return this !is JsonNull && isString
    if (this is JsonArray) {
        return all { it is JsonPrimitive && it !is JsonNull && it.isString }
    }
    return false
}

private fun shouldReplaceCandidateTitle(
    title: String,
    candidates: List<AiRuleCandidate>,
): Boolean {
    val normalized = title.trim()
    if (normalized.isEmpty()) return true
    if (PASTED_RULE_TITLE_PATTERN.matches(normalized) && candidates.size > 1) return true
    return candidates.count { it.title.trim() == normalized } > 1
}

private fun candidateLabel(index: Int): Char = ('A'.code + index).toChar()

private fun extractJsonLikeText(source: String): String {
    val fenced = FENCED_SNIPPET_PATTERN.find(source)?.groupValues?.getOrNull(1)
    if (!fenced.isNullOrEmpty()) return cleanCodeSnippet(fenced)

    val firstArray = source.indexOf('[')
    val lastArray = source.lastIndexOf(']')
    val firstObject = source.indexOf('{')
    val lastObject = source.lastIndexOf('}')
    if (
        firstArray >= 0 &&
        lastArray > firstArray &&
        (firstObject < 0 || firstArray < firstObject)
    ) {
        return cleanCodeSnippet(source.substring(firstArray, lastArray + 1))
    }
    if (firstObject >= 0 && lastObject > firstObject) {
        return cleanCodeSnippet(source.substring(firstObject, lastObject + 1))
    }
    return cleanCodeSnippet(source)
}

private fun extractFencedSnippets(source: String): List<String> {
    val snippets = mutableListOf<String>()
    for (match in FENCED_SNIPPET_PATTERN.findAll(source)) {
        val content = match.groupValues.getOrNull(1)?.trim()
        if (!content.isNullOrEmpty()) snippets.add(content)
    }
    return uniqueStrings(snippets)
}

private fun extractBalancedObjects(source: String): List<String> {
    val snippets = mutableListOf<String>()
    var start = -1
    var depth = 0
    var quote: Char? = null
    var escaped = false
    var index = 0

    while (index < source.length) {
        val char = source[index]
        if (quote != null) {
            if (escaped) {
                escaped = false
            } else if (char == '\\') {
                escaped = true
            } else if (char == quote) {
                quote = null
            }
            index += 1
            continue
        }

        if (depth > 0) {
            if (char == '/' && index + 1 < source.length && source[index + 1] == '/') {
                index += 2
                while (index < source.length && source[index] != '\n') index += 1
                continue
            }
            if (char == '/' && index + 1 < source.length && source[index + 1] == '*') {
                index += 2
                while (
                    index + 1 < source.length &&
                    !(source[index] == '*' && source[index + 1] == '/')
                ) {
                    index += 1
                }
                index += 2
                continue
            }
            if (char == '"' || char == '\'' || char == '`') {
                quote = char
                index += 1
                continue
            }
        }

        if (char == '{') {
            if (depth == 0) start = index
            depth += 1
            index += 1
            continue
        }
        if (char == '}' && depth > 0) {
            depth -= 1
            if (depth == 0 && start >= 0) {
                snippets.add(source.substring(start, index + 1).trim())
                start = -1
            }
            index += 1
            continue
        }
        index += 1
    }
    return snippets
}

private fun cleanCodeSnippet(snippet: String): String {
    val withoutExport = snippet.trim()
        .replace(EXPORT_PREFIX_PATTERN, "${'$'}1")
        .replace(TRAILING_SEMICOLONS_PATTERN, "")
    return withoutExport.trim()
}

private fun uniqueStrings(items: List<String>): List<String> =
    LinkedHashSet(items).toList()

private fun normalizeRawAppForStrictValidation(value: JsonElement): JsonObject {
    val obj = value as? JsonObject
        ?: throw IllegalArgumentException("AI 返回 app 缺少 id")
    val id = obj["id"].asStrictStringOrNull()
        ?: throw IllegalArgumentException("AI 返回 app 缺少 id")
    val groups = obj["groups"] as? JsonArray
        ?: throw IllegalArgumentException("AI 返回 app 缺少 groups")
    val name = obj["name"].asStrictStringOrNull() ?: id
    return JsonObject(
        linkedMapOf(
            "id" to JsonPrimitive(id),
            "name" to JsonPrimitive(name),
            "groups" to JsonArray(groups.map(::normalizeRawGroupForStrictValidation)),
        ),
    )
}

private fun normalizeRawGroupForStrictValidation(value: JsonElement): JsonObject {
    val obj = value as? JsonObject
        ?: throw IllegalArgumentException("AI 返回 group 缺少 rules")
    val rules = obj["rules"] as? JsonArray
        ?: throw IllegalArgumentException("AI 返回 group 缺少 rules")
    val out = LinkedHashMap<String, JsonElement>(obj)
    if (obj["key"].asFiniteDoubleOrNull() == null) {
        out["key"] = JsonPrimitive(0)
    }
    if (obj["name"].asStrictStringOrNull() == null) {
        out["name"] = JsonPrimitive("AI 规则候选")
    }
    out["rules"] = JsonArray(rules.map(::normalizeRawRuleForStrictValidation))
    return JsonObject(out)
}

private fun normalizeRawRuleForStrictValidation(value: JsonElement): JsonObject {
    val obj = value as? JsonObject
        ?: throw IllegalArgumentException("AI 返回 rule 必须是对象")
    val matches = normalizeRuleMatches(obj["matches"], "matches")
    val anyMatches = normalizeRuleMatches(obj["anyMatches"], "anyMatches")
    val excludeMatches = normalizeRuleMatches(obj["excludeMatches"], "excludeMatches")
    val excludeAllMatches = normalizeRuleMatches(
        obj["excludeAllMatches"],
        "excludeAllMatches",
    )
    if (matches.isEmpty() && anyMatches.isEmpty()) {
        throw IllegalArgumentException("AI 返回 rule 缺少 matches")
    }
    val out = LinkedHashMap<String, JsonElement>(obj)
    if (obj["key"].asFiniteDoubleOrNull() == null) {
        out["key"] = JsonPrimitive(0)
    }
    if (matches.isNotEmpty()) {
        out["matches"] = JsonArray(matches.map(::JsonPrimitive))
    } else {
        out.remove("matches")
    }
    if (anyMatches.isNotEmpty()) {
        out["anyMatches"] = JsonArray(anyMatches.map(::JsonPrimitive))
    }
    if (excludeMatches.isNotEmpty()) {
        out["excludeMatches"] = JsonArray(excludeMatches.map(::JsonPrimitive))
    }
    if (excludeAllMatches.isNotEmpty()) {
        out["excludeAllMatches"] = JsonArray(excludeAllMatches.map(::JsonPrimitive))
    }
    return JsonObject(out)
}

private fun normalizeAppDraft(value: JsonElement): AppRuleDraft {
    val obj = value as? JsonObject
        ?: throw IllegalArgumentException("AI 返回 app 缺少 id")
    val id = obj["id"].asStrictStringOrNull()
        ?: throw IllegalArgumentException("AI 返回 app 缺少 id")
    val groups = obj["groups"] as? JsonArray
        ?: throw IllegalArgumentException("AI 返回 app 缺少 groups")
    return AppRuleDraft(
        id = id,
        name = obj["name"].asStrictStringOrNull() ?: id,
        groups = groups.map(::normalizeGroupDraft),
    )
}

private fun normalizeGroupDraft(value: JsonElement): AppRuleGroupDraft {
    val obj = value as? JsonObject
        ?: throw IllegalArgumentException("AI 返回 group 缺少 rules")
    val rules = obj["rules"] as? JsonArray
        ?: throw IllegalArgumentException("AI 返回 group 缺少 rules")
    return AppRuleGroupDraft(
        key = obj["key"].asIntOrNull() ?: 0,
        name = obj["name"].asStrictStringOrNull() ?: "AI 规则候选",
        desc = obj["desc"].asStrictStringOrNull(),
        fastQuery = obj["fastQuery"].asBooleanOrNull(),
        enable = obj["enable"].asBooleanOrNull(),
        activityIds = parseActivityIds(obj["activityIds"]),
        excludeActivityIds = parseActivityIds(obj["excludeActivityIds"]),
        versionCodes = parseIntList(obj["versionCodes"]),
        excludeVersionCodes = parseIntList(obj["excludeVersionCodes"]),
        versionNames = parseStringList(obj["versionNames"]),
        excludeVersionNames = parseStringList(obj["excludeVersionNames"]),
        versionCode = obj["versionCode"].takeUnless { it == null || it is JsonNull },
        versionName = obj["versionName"].takeUnless { it == null || it is JsonNull },
        matchTime = obj["matchTime"].asIntOrNull(),
        actionMaximum = obj["actionMaximum"].asIntOrNull(),
        actionCd = obj["actionCd"].asIntOrNull(),
        cd = obj["cd"].asIntOrNull(),
        actionDelay = obj["actionDelay"].asIntOrNull(),
        delay = obj["delay"].asIntOrNull(),
        matchDelay = obj["matchDelay"].asFiniteDoubleOrNull(),
        forcedTime = obj["forcedTime"].asIntOrNull(),
        matchRoot = obj["matchRoot"].asBooleanOrNull(),
        resetMatch = obj["resetMatch"].asStrictStringOrNull(),
        actionCdKey = obj["actionCdKey"].asStrictStringOrNull(),
        actionMaximumKey = obj["actionMaximumKey"].asStrictStringOrNull(),
        order = obj["order"].asIntOrNull(),
        snapshotUrls = parseStringList(obj["snapshotUrls"]),
        excludeSnapshotUrls = parseStringList(obj["excludeSnapshotUrls"]),
        exampleUrls = parseStringList(obj["exampleUrls"]),
        priorityTime = obj["priorityTime"].asIntOrNull(),
        priorityActionMaximum = obj["priorityActionMaximum"].asIntOrNull(),
        scopeKeys = parseIntList(obj["scopeKeys"]),
        ignoreGlobalGroupMatch = obj["ignoreGlobalGroupMatch"].asBooleanOrNull(),
        action = obj["action"].asStrictStringOrNull(),
        swipeArg = parseSwipeArg(obj["swipeArg"]),
        position = parsePosition(obj["position"]),
        rules = rules.map(::normalizeRuleDraft),
    )
}

private fun normalizeRuleDraft(value: JsonElement): RuleDraft {
    val obj = value as? JsonObject
        ?: throw IllegalArgumentException("AI 返回 rule 必须是对象")
    val matches = normalizeRuleMatches(obj["matches"], "matches")
    val anyMatches = normalizeRuleMatches(obj["anyMatches"], "anyMatches")
    val excludeMatches = normalizeRuleMatches(obj["excludeMatches"], "excludeMatches")
    val excludeAllMatches = normalizeRuleMatches(
        obj["excludeAllMatches"],
        "excludeAllMatches",
    )
    if (matches.isEmpty() && anyMatches.isEmpty()) {
        throw IllegalArgumentException("AI 返回 rule 缺少 matches")
    }

    return RuleDraft(
        key = obj["key"].asIntOrNull() ?: 0,
        matches = if (matches.isNotEmpty()) matches else emptyList(),
        name = obj["name"].asStrictStringOrNull(),
        preKeys = parseIntList(obj["preKeys"]),
        activityIds = parseActivityIds(obj["activityIds"]),
        excludeActivityIds = parseActivityIds(obj["excludeActivityIds"]),
        anyMatches = anyMatches.takeIf { it.isNotEmpty() },
        excludeMatches = excludeMatches.takeIf { it.isNotEmpty() },
        excludeAllMatches = excludeAllMatches.takeIf { it.isNotEmpty() },
        enable = obj["enable"].asBooleanOrNull(),
        versionCodes = parseIntList(obj["versionCodes"]),
        excludeVersionCodes = parseIntList(obj["excludeVersionCodes"]),
        versionNames = parseStringList(obj["versionNames"]),
        excludeVersionNames = parseStringList(obj["excludeVersionNames"]),
        versionCode = obj["versionCode"].takeUnless { it == null || it is JsonNull },
        versionName = obj["versionName"].takeUnless { it == null || it is JsonNull },
        fastQuery = obj["fastQuery"].asBooleanOrNull(),
        action = obj["action"].asStrictStringOrNull(),
        actionDelay = obj["actionDelay"].asIntOrNull(),
        matchTime = obj["matchTime"].asIntOrNull(),
        actionMaximum = obj["actionMaximum"].asIntOrNull(),
        actionCd = obj["actionCd"].asIntOrNull(),
        cd = obj["cd"].asIntOrNull(),
        delay = obj["delay"].asIntOrNull(),
        matchDelay = obj["matchDelay"].asFiniteDoubleOrNull(),
        forcedTime = obj["forcedTime"].asIntOrNull(),
        matchRoot = obj["matchRoot"].asBooleanOrNull(),
        resetMatch = obj["resetMatch"].asStrictStringOrNull(),
        actionCdKey = obj["actionCdKey"].asStrictStringOrNull(),
        actionMaximumKey = obj["actionMaximumKey"].asStrictStringOrNull(),
        order = obj["order"].asIntOrNull(),
        priorityTime = obj["priorityTime"].asIntOrNull(),
        priorityActionMaximum = obj["priorityActionMaximum"].asIntOrNull(),
        snapshotUrls = parseStringList(obj["snapshotUrls"]),
        excludeSnapshotUrls = parseStringList(obj["excludeSnapshotUrls"]),
        exampleUrls = parseStringList(obj["exampleUrls"]),
        swipeArg = parseSwipeArg(obj["swipeArg"]),
        position = parsePosition(obj["position"]),
    )
}

private fun normalizeRuleMatches(value: JsonElement?, field: String): List<String> {
    if (value == null || value is JsonNull) return emptyList()
    if (value is JsonPrimitive && value.isString) return listOf(value.content)
    if (value is JsonArray) {
        val out = ArrayList<String>(value.size)
        for (item in value) {
            val primitive = item as? JsonPrimitive
            if (primitive == null || primitive is JsonNull || !primitive.isString) {
                throw IllegalArgumentException(
                    "AI 返回 rule.$field 必须是选择器文字或全字符串数组",
                )
            }
            out.add(primitive.content)
        }
        return out
    }
    throw IllegalArgumentException(
        "AI 返回 rule.$field 必须是选择器文字或全字符串数组",
    )
}

private fun parseActivityIds(value: JsonElement?): StringOrList? {
    if (value == null || value is JsonNull) return null
    if (value is JsonPrimitive && value.isString) {
        return StringOrList.Single(value.content)
    }
    if (value is JsonArray) {
        val out = ArrayList<String>(value.size)
        for (item in value) {
            val primitive = item as? JsonPrimitive ?: return null
            if (primitive is JsonNull || !primitive.isString) return null
            out.add(primitive.content)
        }
        return StringOrList.Multiple(out)
    }
    return null
}

private fun parseStringList(value: JsonElement?): List<String>? {
    if (value == null || value is JsonNull) return null
    if (value is JsonPrimitive && value.isString) return listOf(value.content)
    if (value !is JsonArray) return null
    val out = ArrayList<String>(value.size)
    for (item in value) {
        val primitive = item as? JsonPrimitive ?: return null
        if (primitive is JsonNull || !primitive.isString) return null
        out.add(primitive.content)
    }
    return out
}

private fun parseIntList(value: JsonElement?): List<Int>? {
    if (value == null || value is JsonNull) return null
    if (value is JsonPrimitive) {
        val single = value.asIntOrNull() ?: return null
        return listOf(single)
    }
    if (value !is JsonArray) return null
    val out = ArrayList<Int>(value.size)
    for (item in value) {
        val parsed = item.asIntOrNull() ?: return null
        out.add(parsed)
    }
    return out
}

private fun parsePosition(value: JsonElement?): GkdPosition? {
    if (value == null || value is JsonNull) return null
    val obj = value as? JsonObject ?: return null
    val coords = LinkedHashMap<String, GkdCoordValue>()
    for (key in POSITION_KEYS) {
        val coord = parseCoordValue(obj[key]) ?: continue
        coords[key] = coord
    }
    return GkdPosition(
        left = coords["left"],
        top = coords["top"],
        right = coords["right"],
        bottom = coords["bottom"],
        x = coords["x"],
        y = coords["y"],
    )
}

private fun parseSwipeArg(value: JsonElement?): GkdSwipeArg? {
    if (value == null || value is JsonNull) return null
    val obj = value as? JsonObject ?: return null
    val start = parsePosition(obj["start"]) ?: return null
    val end = parsePosition(obj["end"])
    val duration = obj["duration"].asSafeLongOrNull() ?: return null
    return GkdSwipeArg(start = start, end = end, duration = duration)
}

private fun parseCoordValue(value: JsonElement?): GkdCoordValue? {
    val primitive = value as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    if (primitive.isString) return GkdCoordValue.Text(primitive.content)
    if (primitive.content == "true" || primitive.content == "false") return null
    val number = primitive.content.toDoubleOrNull() ?: return null
    if (!number.isFinite()) return null
    return GkdCoordValue.Number(number)
}

private fun JsonElement?.asStrictStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content
}

private fun JsonElement?.asBooleanOrNull(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return when (primitive.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

private fun JsonElement?.asFiniteDoubleOrNull(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    if (primitive.content == "true" || primitive.content == "false") return null
    return primitive.content.toDoubleOrNull()?.takeIf { it.isFinite() }
}

private fun JsonElement?.asIntOrNull(): Int? {
    val number = asFiniteDoubleOrNull() ?: return null
    if (number != floor(number) || abs(number) > Int.MAX_VALUE.toDouble()) return null
    return number.toInt()
}

private fun JsonElement?.asSafeLongOrNull(): Long? {
    val number = asFiniteDoubleOrNull() ?: return null
    if (number != floor(number) || abs(number) > MAX_SAFE_INTEGER) return null
    return number.toLong()
}
