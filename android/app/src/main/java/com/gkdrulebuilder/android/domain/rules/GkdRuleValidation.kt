package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.validateGkdSelectorSyntax
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.floor

enum class GkdRuleValidationCode(val wire: String) {
    MISSING("missing"),
    TYPE("type"),
    VALUE("value"),
    SELECTOR_SYNTAX("selector-syntax"),
    UNKNOWN_FIELD("unknown-field"),
}

data class GkdRuleValidationIssue(
    val path: String,
    val message: String,
    val code: GkdRuleValidationCode,
)

data class GkdRuleValidationResult(
    val valid: Boolean,
    val issues: List<GkdRuleValidationIssue>,
)

private val APP_FIELDS = setOf("id", "name", "groups")

private val GROUP_FIELDS = linkedSetOf(
    "key",
    "name",
    "desc",
    "enable",
    "rules",
    "activityIds",
    "excludeActivityIds",
    "versionCode",
    "excludeVersionCodes",
    "versionCodes",
    "versionName",
    "excludeVersionNames",
    "versionNames",
    "actionCd",
    "cd",
    "actionDelay",
    "delay",
    "fastQuery",
    "matchRoot",
    "matchDelay",
    "matchTime",
    "actionMaximum",
    "resetMatch",
    "actionCdKey",
    "actionMaximumKey",
    "order",
    "forcedTime",
    "snapshotUrls",
    "excludeSnapshotUrls",
    "exampleUrls",
    "priorityTime",
    "priorityActionMaximum",
    "scopeKeys",
    "ignoreGlobalGroupMatch",
    "action",
    "position",
    "swipeArg",
)

private val RULE_FIELDS = linkedSetOf(
    "key",
    "name",
    "preKeys",
    "action",
    "matches",
    "anyMatches",
    "excludeMatches",
    "excludeAllMatches",
    "activityIds",
    "excludeActivityIds",
    "enable",
    "fastQuery",
    "matchRoot",
    "actionDelay",
    "matchDelay",
    "matchTime",
    "actionMaximum",
    "actionCd",
    "cd",
    "delay",
    "forcedTime",
    "resetMatch",
    "versionCode",
    "versionCodes",
    "excludeVersionCodes",
    "versionName",
    "versionNames",
    "excludeVersionNames",
    "snapshotUrls",
    "excludeSnapshotUrls",
    "exampleUrls",
    "actionCdKey",
    "actionMaximumKey",
    "order",
    "priorityTime",
    "priorityActionMaximum",
    "position",
    "swipeArg",
)

private val ACTION_NAMES = linkedSetOf(
    "click",
    "clickNode",
    "clickCenter",
    "longClick",
    "longClickNode",
    "longClickCenter",
    "back",
    "swipe",
    "none",
)

private val RESET_MATCH_VALUES = linkedSetOf("app", "activity", "match")
private val POSITION_FIELDS = linkedSetOf("left", "top", "right", "bottom", "x", "y")
private val SWIPE_ARG_FIELDS = linkedSetOf("start", "end", "duration")
private val SELECTOR_FIELDS = listOf("matches", "anyMatches", "excludeMatches", "excludeAllMatches")

private const val MAX_SAFE_INTEGER_DOUBLE = 9_007_199_254_740_991.0

private data class ValidationContext(
    val strict: Boolean,
    val validateSelectors: Boolean,
    val issues: MutableList<GkdRuleValidationIssue>,
)

private data class GroupInheritedFields(
    val action: String?,
    val swipeArg: JsonElement?,
    val position: JsonElement?,
)

fun validateAppRuleDraft(
    draft: AppRuleDraft,
    strict: Boolean = false,
    validateSelectors: Boolean = true,
): GkdRuleValidationResult = validateAppRuleDraftJson(
    draft.toJsonObject(),
    strict = strict,
    validateSelectors = validateSelectors,
)

fun validateAppRuleDraftJson(
    value: JsonElement,
    strict: Boolean = false,
    validateSelectors: Boolean = true,
): GkdRuleValidationResult {
    val issues = mutableListOf<GkdRuleValidationIssue>()
    val context = ValidationContext(strict, validateSelectors, issues)

    val app = value as? JsonObject
        ?: return invalid("app", "必须是对象", GkdRuleValidationCode.TYPE, issues)

    checkKnownFields(app, "app", APP_FIELDS, context)
    requireNonEmptyString(app["id"], "app.id", issues)
    checkOptionalString(app["name"], "app.name", issues)

    val groups = app["groups"] as? JsonArray
        ?: run {
            issue("app.groups", "必须是数组", GkdRuleValidationCode.TYPE, issues)
            return result(issues)
        }
    if (groups.isEmpty()) {
        issue("app.groups", "至少需要一个规则组", GkdRuleValidationCode.VALUE, issues)
    }
    groups.forEachIndexed { index, group ->
        validateGroup(group, "app.groups[$index]", context)
    }

    return result(issues)
}

fun formatGkdRuleValidationIssues(validation: GkdRuleValidationResult): String =
    validation.issues.take(6).joinToString("；") { "${it.path}: ${it.message}" }

fun assertValidAppRuleDraft(
    value: JsonElement,
    label: String = "规则",
    strict: Boolean = false,
    validateSelectors: Boolean = true,
) {
    val validation = validateAppRuleDraftJson(value, strict, validateSelectors)
    if (!validation.valid) {
        throw IllegalArgumentException(
            "${label}不合法：${formatGkdRuleValidationIssues(validation)}",
        )
    }
}

private fun validateGroup(
    value: JsonElement,
    path: String,
    context: ValidationContext,
) {
    val group = value as? JsonObject
        ?: run {
            issue(path, "必须是对象", GkdRuleValidationCode.TYPE, context.issues)
            return
        }

    checkKnownFields(group, path, GROUP_FIELDS, context)
    requireInteger(group["key"], "$path.key", context.issues)
    requireNonEmptyString(group["name"], "$path.name", context.issues)
    checkOptionalString(group["desc"], "$path.desc", context.issues)
    checkOptionalBoolean(group["enable"], "$path.enable", context.issues)
    checkActivityIds(group["activityIds"], "$path.activityIds", context.issues)
    checkActivityIds(group["excludeActivityIds"], "$path.excludeActivityIds", context.issues)
    checkOptionalNonNegativeInteger(group["matchTime"], "$path.matchTime", context.issues)
    checkOptionalPositiveInteger(group["actionMaximum"], "$path.actionMaximum", context.issues)
    checkOptionalNonNegativeInteger(group["actionCd"], "$path.actionCd", context.issues)
    checkOptionalNonNegativeInteger(group["cd"], "$path.cd", context.issues)
    checkOptionalNonNegativeInteger(group["actionDelay"], "$path.actionDelay", context.issues)
    checkOptionalNonNegativeInteger(group["delay"], "$path.delay", context.issues)
    checkOptionalNumber(group["matchDelay"], "$path.matchDelay", context.issues)
    checkOptionalNonNegativeInteger(group["forcedTime"], "$path.forcedTime", context.issues)
    checkOptionalBoolean(group["fastQuery"], "$path.fastQuery", context.issues)
    checkOptionalBoolean(group["matchRoot"], "$path.matchRoot", context.issues)
    checkOptionalBoolean(
        group["ignoreGlobalGroupMatch"],
        "$path.ignoreGlobalGroupMatch",
        context.issues,
    )
    checkOptionalEnum(
        group["resetMatch"],
        "$path.resetMatch",
        RESET_MATCH_VALUES,
        context.issues,
    )
    checkOptionalStringList(group["snapshotUrls"], "$path.snapshotUrls", context.issues)
    checkOptionalStringList(
        group["excludeSnapshotUrls"],
        "$path.excludeSnapshotUrls",
        context.issues,
    )
    checkOptionalStringList(group["exampleUrls"], "$path.exampleUrls", context.issues)
    checkOptionalIntegerList(group["scopeKeys"], "$path.scopeKeys", context.issues)
    checkOptionalVersionCode(group["versionCode"], "$path.versionCode", context.issues)
    checkOptionalVersionCodes(group["versionCodes"], "$path.versionCodes", context.issues)
    checkOptionalVersionCodes(
        group["excludeVersionCodes"],
        "$path.excludeVersionCodes",
        context.issues,
    )
    checkOptionalVersionName(group["versionName"], "$path.versionName", context.issues)
    checkOptionalVersionNames(group["versionNames"], "$path.versionNames", context.issues)
    checkOptionalVersionNames(
        group["excludeVersionNames"],
        "$path.excludeVersionNames",
        context.issues,
    )
    checkOptionalEnum(group["action"], "$path.action", ACTION_NAMES, context.issues)
    checkOptionalPosition(group["position"], "$path.position", context.issues, context.strict)
    checkOptionalSwipeArg(group["swipeArg"], "$path.swipeArg", context.issues, context.strict)

    val rules = group["rules"] as? JsonArray
        ?: run {
            issue("$path.rules", "必须是数组", GkdRuleValidationCode.TYPE, context.issues)
            return
        }
    if (rules.isEmpty()) {
        issue("$path.rules", "至少需要一条规则", GkdRuleValidationCode.VALUE, context.issues)
    }
    val inherited = GroupInheritedFields(
        action = if (group.containsKey("action")) group["action"].asStrictStringOrNull() else null,
        swipeArg = if (group.containsKey("swipeArg")) group["swipeArg"] else null,
        position = if (group.containsKey("position")) group["position"] else null,
    )
    rules.forEachIndexed { index, rule ->
        validateRule(rule, "$path.rules[$index]", context, inherited)
    }
}

private fun validateRule(
    value: JsonElement,
    path: String,
    context: ValidationContext,
    groupInherited: GroupInheritedFields,
) {
    val rule = value as? JsonObject
        ?: run {
            issue(path, "必须是对象", GkdRuleValidationCode.TYPE, context.issues)
            return
        }

    checkKnownFields(rule, path, RULE_FIELDS, context)
    checkOptionalInteger(rule["key"], "$path.key", context.issues)
    checkOptionalString(rule["name"], "$path.name", context.issues)
    checkOptionalIntegerList(rule["preKeys"], "$path.preKeys", context.issues)
    checkOptionalEnum(rule["action"], "$path.action", ACTION_NAMES, context.issues)
    checkActivityIds(rule["activityIds"], "$path.activityIds", context.issues)
    checkActivityIds(rule["excludeActivityIds"], "$path.excludeActivityIds", context.issues)
    checkOptionalBoolean(rule["enable"], "$path.enable", context.issues)
    checkOptionalBoolean(rule["fastQuery"], "$path.fastQuery", context.issues)
    checkOptionalBoolean(rule["matchRoot"], "$path.matchRoot", context.issues)
    checkOptionalNonNegativeInteger(rule["actionDelay"], "$path.actionDelay", context.issues)
    checkOptionalNumber(rule["matchDelay"], "$path.matchDelay", context.issues)
    checkOptionalNonNegativeInteger(rule["matchTime"], "$path.matchTime", context.issues)
    checkOptionalPositiveInteger(rule["actionMaximum"], "$path.actionMaximum", context.issues)
    checkOptionalNonNegativeInteger(rule["actionCd"], "$path.actionCd", context.issues)
    checkOptionalNonNegativeInteger(rule["cd"], "$path.cd", context.issues)
    checkOptionalNonNegativeInteger(rule["delay"], "$path.delay", context.issues)
    checkOptionalNonNegativeInteger(rule["forcedTime"], "$path.forcedTime", context.issues)
    checkOptionalEnum(rule["resetMatch"], "$path.resetMatch", RESET_MATCH_VALUES, context.issues)
    checkOptionalVersionCode(rule["versionCode"], "$path.versionCode", context.issues)
    checkOptionalVersionCodes(rule["versionCodes"], "$path.versionCodes", context.issues)
    checkOptionalVersionCodes(
        rule["excludeVersionCodes"],
        "$path.excludeVersionCodes",
        context.issues,
    )
    checkOptionalVersionName(rule["versionName"], "$path.versionName", context.issues)
    checkOptionalVersionNames(rule["versionNames"], "$path.versionNames", context.issues)
    checkOptionalVersionNames(
        rule["excludeVersionNames"],
        "$path.excludeVersionNames",
        context.issues,
    )
    checkOptionalStringList(rule["snapshotUrls"], "$path.snapshotUrls", context.issues)
    checkOptionalStringList(
        rule["excludeSnapshotUrls"],
        "$path.excludeSnapshotUrls",
        context.issues,
    )
    checkOptionalStringList(rule["exampleUrls"], "$path.exampleUrls", context.issues)
    checkOptionalPosition(rule["position"], "$path.position", context.issues, context.strict)
    checkOptionalSwipeArg(rule["swipeArg"], "$path.swipeArg", context.issues, context.strict)

    var hasMatches = false
    for (field in SELECTOR_FIELDS) {
        if (!rule.containsKey(field) || rule[field] is JsonNull) continue
        val selectors = readStringList(rule[field])
        if (selectors == null) {
            issue(
                "$path.$field",
                "必须是选择器字符串或字符串数组",
                GkdRuleValidationCode.TYPE,
                context.issues,
            )
            continue
        }
        if (field == "matches" || field == "anyMatches") {
            hasMatches = hasMatches || selectors.isNotEmpty()
        }
        selectors.forEachIndexed { index, selector ->
            if (selector.trim().isEmpty()) {
                issue(
                    "$path.$field[$index]",
                    "选择器不能为空字符串",
                    GkdRuleValidationCode.VALUE,
                    context.issues,
                )
                return@forEachIndexed
            }
            if (!context.validateSelectors) return@forEachIndexed
            val syntaxError = validateGkdSelectorSyntax(selector)
            if (syntaxError != null) {
                issue(
                    "$path.$field[$index]",
                    "选择器语法错误：$syntaxError",
                    GkdRuleValidationCode.SELECTOR_SYNTAX,
                    context.issues,
                )
            }
        }
    }
    if (!hasMatches) {
        issue(
            path,
            "至少需要 matches 或 anyMatches 中的一条非空选择器",
            GkdRuleValidationCode.VALUE,
            context.issues,
        )
    }

    if (context.strict) {
        validateActionSwipeLinkage(rule, path, groupInherited, context.issues)
    }
}

private fun validateActionSwipeLinkage(
    rule: JsonObject,
    path: String,
    groupInherited: GroupInheritedFields,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    val effectiveAction = if (rule.containsKey("action")) {
        rule["action"].asStrictStringOrNull()
    } else {
        groupInherited.action
    }
    val effectiveSwipeArg = if (rule.containsKey("swipeArg")) {
        rule["swipeArg"]
    } else {
        groupInherited.swipeArg
    }
    val effectivePosition = if (rule.containsKey("position")) {
        rule["position"]
    } else {
        groupInherited.position
    }

    val actionIsSwipe = effectiveAction == "swipe"
    val hasSwipeArg = effectiveSwipeArg != null && effectiveSwipeArg !is JsonNull
    val hasPosition = effectivePosition != null && effectivePosition !is JsonNull

    if (actionIsSwipe) {
        if (!hasSwipeArg) {
            issue(
                "$path.swipeArg",
                "滑动规则（action: swipe）必须提供 swipeArg",
                GkdRuleValidationCode.MISSING,
                issues,
            )
        }
        if (hasPosition) {
            issue(
                "$path.position",
                "滑动规则不能同时携带 position 坐标",
                GkdRuleValidationCode.VALUE,
                issues,
            )
        }
    } else if (hasSwipeArg) {
        issue(
            "$path.action",
            "规则携带 swipeArg 时必须显式声明 action: \"swipe\"",
            GkdRuleValidationCode.VALUE,
            issues,
        )
    }
}

private fun checkKnownFields(
    value: JsonObject,
    path: String,
    fields: Set<String>,
    context: ValidationContext,
) {
    if (!context.strict) return
    for (key in value.keys) {
        if (key !in fields) {
            issue(
                "$path.$key",
                "不是当前支持的应用规则字段",
                GkdRuleValidationCode.UNKNOWN_FIELD,
                context.issues,
            )
        }
    }
}

private fun requireNonEmptyString(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) {
        issue(path, "必填字段缺失", GkdRuleValidationCode.MISSING, issues)
        return
    }
    val stringValue = value.asStrictStringOrNull()
    if (stringValue == null) {
        issue(path, "必须是字符串", GkdRuleValidationCode.TYPE, issues)
    } else if (stringValue.trim().isEmpty()) {
        issue(path, "不能是空字符串", GkdRuleValidationCode.VALUE, issues)
    }
}

private fun requireInteger(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) {
        issue(path, "必填字段缺失", GkdRuleValidationCode.MISSING, issues)
    } else if (!isSafeInteger(value)) {
        issue(path, "必须是整数", GkdRuleValidationCode.TYPE, issues)
    }
}

private fun checkOptionalString(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    if (value.asStrictStringOrNull() == null) {
        issue(path, "必须是字符串", GkdRuleValidationCode.TYPE, issues)
    }
}

private fun checkOptionalBoolean(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    if (value.asStrictBooleanOrNull() == null) {
        issue(
            path,
            "必须是布尔值 true/false，不能是选择器字符串",
            GkdRuleValidationCode.TYPE,
            issues,
        )
    }
}

private fun checkOptionalInteger(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    if (!isSafeInteger(value)) {
        issue(path, "必须是整数", GkdRuleValidationCode.TYPE, issues)
    }
}

private fun checkOptionalNonNegativeInteger(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    if (!isSafeInteger(value)) {
        issue(path, "必须是非负整数", GkdRuleValidationCode.TYPE, issues)
    } else if (numberValue(value) < 0.0) {
        issue(path, "必须大于等于 0", GkdRuleValidationCode.VALUE, issues)
    }
}

private fun checkOptionalPositiveInteger(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    if (!isSafeInteger(value)) {
        issue(path, "必须是大于等于 1 的整数", GkdRuleValidationCode.TYPE, issues)
    } else if (numberValue(value) < 1.0) {
        issue(path, "必须大于等于 1", GkdRuleValidationCode.VALUE, issues)
    }
}

private fun checkOptionalNumber(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    val number = value.asFiniteNumberOrNull()
    if (number == null || number < 0.0) {
        issue(path, "必须是大于等于 0 的数字", GkdRuleValidationCode.TYPE, issues)
    }
}

private fun checkActivityIds(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    val stringValue = value.asStrictStringOrNull()
    if (stringValue != null) {
        if (stringValue.trim().isEmpty()) {
            issue(path, "activityIds 不能为空字符串", GkdRuleValidationCode.VALUE, issues)
        }
        return
    }
    val list = readStringList(value)
    if (list == null) {
        issue(path, "必须是字符串或字符串数组", GkdRuleValidationCode.TYPE, issues)
        return
    }
    list.forEachIndexed { index, item ->
        if (item.trim().isEmpty()) {
            issue(
                "$path[$index]",
                "activityIds 元素不能为空字符串",
                GkdRuleValidationCode.VALUE,
                issues,
            )
        }
    }
}

private fun checkOptionalStringList(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    if (readStringList(value) == null) {
        issue(path, "必须是字符串或字符串数组", GkdRuleValidationCode.TYPE, issues)
    }
}

private fun checkOptionalIntegerList(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    val values = if (value is JsonArray) value.toList() else listOf(value)
    if (!values.all { isSafeInteger(it) }) {
        issue(path, "必须是整数或整数数组", GkdRuleValidationCode.TYPE, issues)
    }
}

private fun checkOptionalEnum(
    value: JsonElement?,
    path: String,
    allowed: Set<String>,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    val stringValue = value.asStrictStringOrNull()
    if (stringValue == null) {
        issue(path, "必须是字符串", GkdRuleValidationCode.TYPE, issues)
        return
    }
    if (stringValue !in allowed) {
        issue(
            path,
            "必须是以下值之一：${allowed.joinToString(" / ")}",
            GkdRuleValidationCode.VALUE,
            issues,
        )
    }
}

private fun checkOptionalVersionCode(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    val obj = value as? JsonObject
        ?: run {
            issue(path, "必须是版本匹配对象", GkdRuleValidationCode.TYPE, issues)
            return
        }
    checkOptionalInteger(obj["minimum"], "$path.minimum", issues)
    checkOptionalInteger(obj["maximum"], "$path.maximum", issues)
    checkOptionalIntegerList(obj["include"], "$path.include", issues)
    checkOptionalIntegerList(obj["exclude"], "$path.exclude", issues)
}

private fun checkOptionalVersionCodes(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    checkOptionalIntegerList(value, path, issues)
}

private fun checkOptionalVersionName(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    val obj = value as? JsonObject
        ?: run {
            issue(path, "必须是版本匹配对象", GkdRuleValidationCode.TYPE, issues)
            return
        }
    checkOptionalString(obj["pattern"], "$path.pattern", issues)
    checkOptionalStringList(obj["include"], "$path.include", issues)
    checkOptionalStringList(obj["exclude"], "$path.exclude", issues)
}

private fun checkOptionalVersionNames(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    if (value == null || value is JsonNull) return
    checkOptionalStringList(value, path, issues)
}

private fun checkOptionalPosition(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
    strict: Boolean,
) {
    if (value == null || value is JsonNull) return
    val obj = value as? JsonObject
        ?: run {
            issue(path, "必须是对象", GkdRuleValidationCode.TYPE, issues)
            return
        }

    val context = ValidationContext(strict, true, issues)
    checkKnownFields(obj, path, POSITION_FIELDS, context)

    POSITION_FIELDS.forEach { key ->
        if (obj.containsKey(key) && obj[key] is JsonNull) {
            issue(
                "$path.$key",
                "坐标键不能显式为 null，未使用的键必须省略",
                GkdRuleValidationCode.VALUE,
                issues,
            )
        }
    }

    fun isFilled(key: String): Boolean = obj.containsKey(key) && obj[key] !is JsonNull
    val hasHorizontal = listOf("left", "right", "x").any(::isFilled)
    val hasVertical = listOf("top", "bottom", "y").any(::isFilled)
    if (!hasHorizontal) {
        issue(
            path,
            "缺少水平坐标（left/right/x 至少填一个）",
            GkdRuleValidationCode.MISSING,
            issues,
        )
    }
    if (!hasVertical) {
        issue(
            path,
            "缺少垂直坐标（top/bottom/y 至少填一个）",
            GkdRuleValidationCode.MISSING,
            issues,
        )
    }

    POSITION_FIELDS.forEach { key ->
        val item = obj[key]
        if (item == null || item is JsonNull) return@forEach
        val stringValue = item.asStrictStringOrNull()
        if (stringValue != null) {
            if (stringValue.trim().isEmpty()) {
                issue(
                    "$path.$key",
                    "坐标表达式不能为空字符串",
                    GkdRuleValidationCode.VALUE,
                    issues,
                )
                return@forEach
            }
            val error = validateCoordinateExpressionText(stringValue)
            if (error != null) {
                issue(
                    "$path.$key",
                    "坐标表达式不合法：$error",
                    GkdRuleValidationCode.VALUE,
                    issues,
                )
            }
            return@forEach
        }
        val number = item.asFiniteNumberOrNull()
        if (number == null) {
            issue(
                "$path.$key",
                "必须是字符串或数字",
                GkdRuleValidationCode.TYPE,
                issues,
            )
            return@forEach
        }
    }
}

private fun checkOptionalSwipeArg(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
    strict: Boolean,
) {
    if (value == null || value is JsonNull) return
    val obj = value as? JsonObject
        ?: run {
            issue(path, "必须是对象", GkdRuleValidationCode.TYPE, issues)
            return
        }

    val context = ValidationContext(strict, true, issues)
    checkKnownFields(obj, path, SWIPE_ARG_FIELDS, context)

    val start = obj["start"]
    if (start == null || start is JsonNull) {
        issue("$path.start", "必填字段缺失", GkdRuleValidationCode.MISSING, issues)
    } else {
        checkOptionalPosition(start, "$path.start", issues, strict)
    }

    if (obj.containsKey("end") && obj["end"] is JsonNull) {
        issue(
            "$path.end",
            "end 不能为 null（GKD 会抛 Expected an object）；省略该键表示原地按压",
            GkdRuleValidationCode.VALUE,
            issues,
        )
    } else if (!obj.containsKey("end")) {
        if (strict) {
            issue(
                "$path.end",
                "必填字段缺失（本工具生成的滑动规则必须带终点）",
                GkdRuleValidationCode.MISSING,
                issues,
            )
        }
    } else {
        checkOptionalPosition(obj["end"], "$path.end", issues, strict)
    }

    checkSwipeDuration(obj["duration"], "$path.duration", issues, strict)
}

private fun checkSwipeDuration(
    value: JsonElement?,
    path: String,
    issues: MutableList<GkdRuleValidationIssue>,
    strict: Boolean,
) {
    if (value == null || value is JsonNull) {
        issue(
            path,
            "必填字段缺失：duration 必须是正整数",
            GkdRuleValidationCode.MISSING,
            issues,
        )
        return
    }
    val number = value.asFiniteNumberOrNull()
    if (number != null) {
        if (!isSafeIntegerNumber(number) || number <= 0.0) {
            issue(path, "必须是正整数（> 0）", GkdRuleValidationCode.VALUE, issues)
        }
        return
    }
    val stringValue = value.asStrictStringOrNull()
    if (stringValue != null && !strict) {
        val validPattern = Regex("""^[0-9]+$""").matches(stringValue)
        val numericValue = stringValue.toDoubleOrNull()
        if (!validPattern || numericValue == null || numericValue <= 0.0) {
            issue(
                path,
                "必须是正整数或纯正整数字符串",
                GkdRuleValidationCode.VALUE,
                issues,
            )
        }
        return
    }
    issue(path, "必须是正整数（> 0）", GkdRuleValidationCode.VALUE, issues)
}

private fun readStringList(value: JsonElement?): List<String>? {
    if (value == null) return null
    val single = value.asStrictStringOrNull()
    if (single != null) return listOf(single)
    val array = value as? JsonArray ?: return null
    val result = mutableListOf<String>()
    for (item in array) {
        val stringValue = item.asStrictStringOrNull() ?: return null
        result.add(stringValue)
    }
    return result
}

private fun JsonElement?.asStrictStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content
}

private fun JsonElement?.asStrictBooleanOrNull(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return when (primitive.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

private fun JsonElement?.asFiniteNumberOrNull(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    val value = primitive.content.toDoubleOrNull() ?: return null
    return if (value.isFinite()) value else null
}

private fun isSafeIntegerNumber(value: Double): Boolean =
    value.isFinite() &&
        value == floor(value) &&
        abs(value) <= MAX_SAFE_INTEGER_DOUBLE

private fun isSafeInteger(value: JsonElement?): Boolean {
    val number = value.asFiniteNumberOrNull() ?: return false
    return isSafeIntegerNumber(number)
}

private fun numberValue(value: JsonElement): Double =
    value.asFiniteNumberOrNull() ?: Double.NaN

private fun issue(
    path: String,
    message: String,
    code: GkdRuleValidationCode,
    issues: MutableList<GkdRuleValidationIssue>,
) {
    issues.add(GkdRuleValidationIssue(path, message, code))
}

private fun invalid(
    path: String,
    message: String,
    code: GkdRuleValidationCode,
    issues: MutableList<GkdRuleValidationIssue>,
): GkdRuleValidationResult {
    issue(path, message, code, issues)
    return result(issues)
}

private fun result(issues: List<GkdRuleValidationIssue>): GkdRuleValidationResult =
    GkdRuleValidationResult(valid = issues.isEmpty(), issues = issues.toList())

private val ALLOWED_COORD_EXPRESSION_VARS = setOf(
    "left",
    "top",
    "right",
    "bottom",
    "width",
    "height",
    "screenWidth",
    "screenHeight",
    "random",
)
private val COORD_NUMBER_PATTERN = Regex("""^[0-9]+(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?$""")

private fun validateCoordinateExpressionText(source: String): String? {
    if (source.length > 16384) return "表达式长度超过上限 16384"
    return try {
        CoordinateExpressionParser(source).parse()
        null
    } catch (error: IllegalArgumentException) {
        error.message
    }
}

private class CoordinateExpressionParser(private val source: String) {
    private val length = source.length
    private var index = 0
    private var depth = 0

    fun parse() {
        parseExpression()
        skipWhitespace()
        if (index < length) {
            throw IllegalArgumentException("存在无法解析的字符 \"${source[index]}\"")
        }
    }

    private fun enter() {
        depth += 1
        if (depth > 128) throw IllegalArgumentException("嵌套深度超过上限 128")
    }

    private fun parseExpression() {
        enter()
        try {
            parseTerm()
            while (true) {
                val ch = peekChar()
                if (ch == '+' || ch == '-') {
                    index += 1
                    parseTerm()
                } else {
                    break
                }
            }
        } finally {
            depth -= 1
        }
    }

    private fun parseTerm() {
        parseUnary()
        while (true) {
            val ch = peekChar()
            if (ch == '*' || ch == '/' || ch == '%') {
                index += 1
                parseUnary()
            } else {
                break
            }
        }
    }

    private fun parseUnary() {
        val ch = peekChar()
        if (ch == '+' || ch == '-') {
            index += 1
            enter()
            try {
                parsePrimary()
            } finally {
                depth -= 1
            }
            return
        }
        parsePrimary()
    }

    private fun parsePrimary() {
        val ch = peekChar() ?: throw IllegalArgumentException("表达式意外结束")
        if (ch == '(') {
            index += 1
            parseExpression()
            val close = peekChar()
            if (close != ')') {
                throw IllegalArgumentException("括号不匹配，缺少 )")
            }
            index += 1
            return
        }
        val code = source[index].code
        if (code in 48..57) {
            parseNumber()
            return
        }
        if (isIdentifierStart(code)) {
            parseVariable()
            return
        }
        throw IllegalArgumentException("出现不支持的字符 \"$ch\"")
    }

    private fun parseNumber() {
        val start = index
        while (index < length && source[index].code in 48..57) index += 1
        if (index < length && source[index] == '.') {
            index += 1
            if (!(index < length && source[index].code in 48..57)) {
                throw IllegalArgumentException("小数格式不完整（小数点后必须有数字）")
            }
            while (index < length && source[index].code in 48..57) index += 1
        }
        if (index < length && (source[index] == 'e' || source[index] == 'E')) {
            index += 1
            if (index < length && (source[index] == '+' || source[index] == '-')) {
                index += 1
            }
            if (!(index < length && source[index].code in 48..57)) {
                throw IllegalArgumentException("科学计数法指数部分不完整")
            }
            while (index < length && source[index].code in 48..57) index += 1
        }
        val text = source.substring(start, index)
        if (!COORD_NUMBER_PATTERN.matches(text)) {
            throw IllegalArgumentException("非法数字 \"$text\"")
        }
        val value = text.toDoubleOrNull()
        if (value == null || !value.isFinite()) {
            throw IllegalArgumentException("数字不是有限值 \"$text\"")
        }
    }

    private fun parseVariable() {
        val start = index
        index += 1
        while (index < length && isIdentifierPart(source[index].code)) index += 1
        val name = source.substring(start, index)
        if (name !in ALLOWED_COORD_EXPRESSION_VARS) {
            throw IllegalArgumentException("不支持的变量或标识符 \"$name\"")
        }
    }

    private fun skipWhitespace() {
        while (index < length && isAsciiWhitespace(source[index].code)) index += 1
    }

    private fun peekChar(): Char? {
        skipWhitespace()
        return if (index < length) source[index] else null
    }

    private fun isAsciiWhitespace(code: Int): Boolean =
        code == 32 || code == 9 || code == 10 || code == 13 || code == 12 || code == 11

    private fun isIdentifierStart(code: Int): Boolean =
        code in 65..90 || code in 97..122 || code == 95

    private fun isIdentifierPart(code: Int): Boolean =
        isIdentifierStart(code) || code in 48..57
}
