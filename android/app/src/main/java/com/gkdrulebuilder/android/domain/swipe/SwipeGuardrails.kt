package com.gkdrulebuilder.android.domain.swipe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult
import li.gkd.selector.SelectorTypeResult
import li.gkd.selector.createDefaultSelectorTypeModel
import kotlin.math.min

private val POSITION_FIELDS = linkedSetOf("left", "top", "right", "bottom", "x", "y")
private val SWIPE_ARG_FIELDS = linkedSetOf("start", "end", "duration")
private val APP_FIELDS = linkedSetOf("id", "name", "groups")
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
private val SELECTOR_FIELDS = listOf("matches", "anyMatches", "excludeMatches", "excludeAllMatches")
private val DIGITS_PATTERN = Regex("^[0-9]+$")
private val PIXEL_PATTERN = Regex("^[0-9]+(?:\\.[0-9]+)?$")
private val VISIBLE_TO_USER_PATTERN = Regex("visibleToUser\\s*=\\s*true")
private val SELECTOR_TYPE_MODEL by lazy { createDefaultSelectorTypeModel(webField = true) }

fun buildCoordinateEnv(
    screenSize: SwipeScreenSize,
    triggerNode: SwipeTriggerBounds? = null,
): SwipeCoordinateEnv = SwipeCoordinateEnv(
    left = (triggerNode?.left ?: 0).toDouble(),
    top = (triggerNode?.top ?: 0).toDouble(),
    right = (triggerNode?.right ?: 0).toDouble(),
    bottom = (triggerNode?.bottom ?: 0).toDouble(),
    width = (triggerNode?.width ?: 0).toDouble(),
    height = (triggerNode?.height ?: 0).toDouble(),
    screenWidth = screenSize.screenWidth.toDouble(),
    screenHeight = screenSize.screenHeight.toDouble(),
)

private data class ParsedDuration(
    val value: Long? = null,
    val error: String? = null,
)

private fun parseDuration(raw: GkdCoordValue?): ParsedDuration {
    return when (raw) {
        null -> ParsedDuration(error = "缺少 duration")
        is GkdCoordValue.Number -> {
            val value = raw.value
            if (isSafeIntegerValue(value) && value > 0.0) {
                ParsedDuration(value = value.toLong())
            } else {
                ParsedDuration(error = "duration 必须是正整数（毫秒）")
            }
        }
        is GkdCoordValue.Text -> {
            val trimmed = raw.value.trim()
            if (!DIGITS_PATTERN.matches(trimmed)) {
                ParsedDuration(error = "duration 必须是纯正整数字符串（毫秒）")
            } else {
                val value = trimmed.toDoubleOrNull()
                if (value != null && isSafeIntegerValue(value) && value > 0.0) {
                    ParsedDuration(value = value.toLong())
                } else {
                    ParsedDuration(error = "duration 必须是正整数（毫秒）")
                }
            }
        }
    }
}

private fun cleanPosition(
    raw: GkdPosition,
    prefix: String,
    errors: MutableMap<String, String>,
): GkdPosition {
    val values = LinkedHashMap<String, GkdCoordValue>()
    var sawHorizontal = false
    var sawVertical = false
    for (key in POSITION_FIELDS) {
        val value = raw.value(key) ?: continue
        if (key == "left" || key == "right" || key == "x") {
            sawHorizontal = true
        } else {
            sawVertical = true
        }
        val compiled = validateGkdCoordinateExpression(value)
        if (!compiled.ok) {
            errors["$prefix.$key"] = compiled.error ?: ""
            continue
        }
        values[key] = value
    }

    val cleaned = GkdPosition(
        left = values["left"],
        top = values["top"],
        right = values["right"],
        bottom = values["bottom"],
        x = values["x"],
        y = values["y"],
    )
    val hasHorizontal = cleaned.left != null || cleaned.right != null || cleaned.x != null
    val hasVertical = cleaned.top != null || cleaned.bottom != null || cleaned.y != null
    if (!hasHorizontal && !sawHorizontal) {
        errors["$prefix.x"] = "缺少水平坐标（left/right/x 至少一项）"
    }
    if (!hasVertical && !sawVertical) {
        errors["$prefix.y"] = "缺少垂直坐标（top/bottom/y 至少一项）"
    }
    return cleaned
}

fun resolveSwipeDraftToArg(draft: SwipeDraftConfig?): SwipeDraftValidationResult {
    if (draft == null) {
        return SwipeDraftValidationResult(
            ok = false,
            errors = linkedMapOf("swipeArg" to "缺少滑动草稿"),
        )
    }
    val errors = LinkedHashMap<String, String>()
    val durationResult = parseDuration(draft.duration)
    durationResult.error?.let { errors["duration"] = it }
    val start = cleanPosition(draft.start, "start", errors)
    val end = cleanPosition(draft.end, "end", errors)
    if (errors.isNotEmpty()) {
        return SwipeDraftValidationResult(ok = false, errors = errors)
    }
    return SwipeDraftValidationResult(
        ok = true,
        swipeArg = GkdSwipeArg(
            start = start,
            end = end,
            duration = durationResult.value!!,
        ),
    )
}

private fun hasActivityScope(activityIds: List<String>?): Boolean =
    activityIds?.any { it.trim().isNotEmpty() } == true

private fun selectorsIncludeVisibleToUser(selectors: List<String>): Boolean =
    selectors.any { VISIBLE_TO_USER_PATTERN.containsMatchIn(it) }

private fun isHardcodedScreenPixels(swipeArg: GkdSwipeArg): Boolean {
    val positions = ArrayList<GkdPosition>(2)
    positions.add(swipeArg.start)
    swipeArg.end?.let(positions::add)
    for (position in positions) {
        for (key in listOf("x", "y")) {
            when (val value = position.value(key)) {
                is GkdCoordValue.Number -> {
                    if (value.value.isFinite() && value.value > 1.0) return true
                }
                is GkdCoordValue.Text -> {
                    val trimmed = value.value.trim()
                    if (PIXEL_PATTERN.matches(trimmed)) {
                        val parsed = trimmed.toDoubleOrNull()
                        if (parsed != null && parsed > 1.0) return true
                    }
                }
                null -> Unit
            }
        }
    }
    return false
}

fun evaluateSwipeGuardrails(
    swipeArg: GkdSwipeArg,
    screenSize: SwipeScreenSize,
    triggerBounds: SwipeTriggerBounds? = null,
    rule: SwipeRuleContext? = null,
    group: SwipeRuleContext? = null,
): SwipeGuardrailResult {
    val anchor = detectSwipeAnchor(swipeArg)
    val env = buildCoordinateEnv(screenSize, triggerBounds)
    val hardErrors = ArrayList<String>()
    val softWarnings = ArrayList<SwipeSoftWarning>()

    val rawEvaluation = evaluateGkdSwipeArg(swipeArg, env)
    var evaluation: SwipeEvaluationResult.Success? = null
    when (rawEvaluation) {
        is SwipeEvaluationResult.Failure -> {
            hardErrors.add("滑动轨迹求值失败：${rawEvaluation.error}")
        }
        is SwipeEvaluationResult.Success -> {
            evaluation = rawEvaluation
            if (!rawEvaluation.inBounds) {
                hardErrors.add(
                    "滑动轨迹越界：起点/终点超出屏幕 [0,${screenSize.screenWidth}] × [0,${screenSize.screenHeight}]",
                )
            }
        }
    }

    val effectiveActivityIds = rule?.activityIds ?: group?.activityIds
    val effectiveMatchTime = rule?.matchTime ?: group?.matchTime
    val effectiveActionMaximum = rule?.actionMaximum ?: group?.actionMaximum
    val effectiveActionCd = rule?.actionCd ?: group?.actionCd
    val selectors = ArrayList<String>()
    rule?.matches?.let(selectors::addAll)
    rule?.anyMatches?.let(selectors::addAll)

    if (!hasActivityScope(effectiveActivityIds) && effectiveMatchTime == null) {
        softWarnings.add(
            SwipeSoftWarning(
                code = "missing-scope",
                penalty = -14,
                label = "缺少防狂滑范围",
                reason = "规则既没有限制 activityIds 也没有 matchTime，离开目标页面后可能反复狂滑。",
            ),
        )
    }

    if (!selectorsIncludeVisibleToUser(selectors)) {
        softWarnings.add(
            SwipeSoftWarning(
                code = "missing-visible-to-user",
                penalty = -10,
                label = "选择器缺少可见节点限制",
                reason = "选择器未包含 visibleToUser=true，ViewPager 离屏缓存节点可能导致反复狂滑停不下来。",
            ),
        )
    }

    if (effectiveActionMaximum == null && effectiveActionCd != null && effectiveActionCd < 800L) {
        softWarnings.add(
            SwipeSoftWarning(
                code = "low-action-cd",
                penalty = -12,
                label = "冷却时间过短",
                reason = "未设置 actionMaximum 且 actionCd 小于 800ms，特权模式下可能连续狂滑。",
            ),
        )
    }

    if (evaluation != null) {
        if (
            isSwipePointInSystemEdgeZone(
                evaluation.startX,
                evaluation.startY,
                screenSize.screenWidth.toDouble(),
                screenSize.screenHeight.toDouble(),
            )
        ) {
            softWarnings.add(
                SwipeSoftWarning(
                    code = "edge-gesture-zone",
                    penalty = -8,
                    label = "起点位于系统手势区",
                    reason = "起点太靠近屏幕边缘（左右 10% / 顶底 8%），可能被系统返回手势拦截而滑不动。",
                ),
            )
        }

        if (!evaluation.isPressOnly) {
            val minDistance = 0.08 * min(screenSize.screenWidth, screenSize.screenHeight)
            if (evaluation.distancePx < minDistance) {
                softWarnings.add(
                    SwipeSoftWarning(
                        code = "short-distance",
                        penalty = -12,
                        label = "滑动距离过短",
                        reason = "起终点距离不足屏幕短边的 8%，可能达不到翻页/划走的触发阈值。",
                    ),
                )
            }
        }
    }

    if (swipeArg.duration < 100L) {
        softWarnings.add(
            SwipeSoftWarning(
                code = "extreme-duration",
                penalty = -8,
                label = "滑动时长过短",
                reason = "时长小于 100ms，采样点少且缺少惯性，可能无效。",
            ),
        )
    } else if (swipeArg.duration > 500L) {
        softWarnings.add(
            SwipeSoftWarning(
                code = "extreme-duration",
                penalty = -6,
                label = "滑动时长过长",
                reason = "时长大于 500ms，接近系统长按阈值，翻页容易回弹。",
            ),
        )
    }

    if (anchor == SwipeCoordinateAnchor.NODE && triggerBounds != null) {
        val width = triggerBounds.width
        val height = triggerBounds.height
        val bothSmallPx = width < 120 && height < 120
        val bothSmallRatio =
            width < 0.1 * screenSize.screenWidth && height < 0.1 * screenSize.screenWidth
        if (bothSmallPx || bothSmallRatio) {
            softWarnings.add(
                SwipeSoftWarning(
                    code = "small-node-anchor",
                    penalty = -10,
                    label = "触发节点过小",
                    reason = "按节点滑动但触发节点宽高都很小，容易滑不动，建议改用按屏幕滑动。",
                ),
            )
        }
    }

    if (isHardcodedScreenPixels(swipeArg)) {
        softWarnings.add(
            SwipeSoftWarning(
                code = "hardcoded-pixel-coords",
                penalty = -8,
                label = "写死绝对像素坐标",
                reason = "屏幕轴坐标使用了写死的像素值，跨分辨率设备上轨迹可能偏离。",
            ),
        )
    }

    return SwipeGuardrailResult(
        anchor = anchor,
        evaluation = evaluation,
        hardErrors = hardErrors,
        softWarnings = softWarnings,
    )
}

fun evaluateSwipeGuardrails(input: SwipeGuardrailInput): SwipeGuardrailResult =
    evaluateSwipeGuardrails(
        swipeArg = input.swipeArg,
        screenSize = input.screenSize,
        triggerBounds = input.triggerBounds,
        rule = input.rule,
        group = input.group,
    )

private fun syntheticEnvForAnchor(anchor: SwipeCoordinateAnchor): SwipeCoordinateEnv {
    return if (anchor == SwipeCoordinateAnchor.NODE) {
        SwipeCoordinateEnv(
            left = 0.0,
            top = 0.0,
            right = 1000.0,
            bottom = 1000.0,
            width = 1000.0,
            height = 1000.0,
            screenWidth = 1000.0,
            screenHeight = 1000.0,
        )
    } else {
        SwipeCoordinateEnv(
            left = 0.0,
            top = 0.0,
            right = 0.0,
            bottom = 0.0,
            width = 0.0,
            height = 0.0,
            screenWidth = 1000.0,
            screenHeight = 1000.0,
        )
    }
}

private fun directionLabel(direction: SwipeDirection): String = when (direction) {
    SwipeDirection.UP -> "上滑"
    SwipeDirection.DOWN -> "下滑"
    SwipeDirection.LEFT -> "左滑"
    SwipeDirection.RIGHT -> "右滑"
    SwipeDirection.CUSTOM -> "自定义"
}

fun formatSwipeSummary(
    swipeArg: GkdSwipeArg,
    screenSize: SwipeScreenSize? = null,
    triggerBounds: SwipeTriggerBounds? = null,
): String {
    val durationText = "${swipeArg.duration}ms"
    if (swipeArg.end == null) {
        return "原地按压，$durationText"
    }
    val anchor = detectSwipeAnchor(swipeArg)
    if (anchor == SwipeCoordinateAnchor.CUSTOM) {
        return "自定义轨迹，$durationText"
    }
    val primaryEnv = if (screenSize != null) {
        buildCoordinateEnv(screenSize, triggerBounds)
    } else {
        syntheticEnvForAnchor(anchor)
    }
    var evaluation = evaluateGkdSwipeArg(swipeArg, primaryEnv)
    if (
        screenSize != null &&
        (
            evaluation is SwipeEvaluationResult.Failure ||
                (
                    evaluation is SwipeEvaluationResult.Success &&
                        evaluation.distancePx == 0.0 &&
                        !evaluation.isPressOnly &&
                        triggerBounds == null
                    )
            )
    ) {
        evaluation = evaluateGkdSwipeArg(swipeArg, syntheticEnvForAnchor(anchor))
    }
    if (evaluation !is SwipeEvaluationResult.Success || evaluation.direction == SwipeDirection.CUSTOM) {
        return "自定义轨迹，$durationText"
    }
    val anchorLabel = if (anchor == SwipeCoordinateAnchor.SCREEN) "按屏幕" else "按节点"
    return "$anchorLabel·${directionLabel(evaluation.direction)}，$durationText"
}

private fun JsonElement?.isMissingOrNull(): Boolean = this == null || this is JsonNull

private fun JsonElement?.isStringPrimitive(): Boolean {
    val primitive = this as? JsonPrimitive ?: return false
    return primitive !is JsonNull && primitive.isString
}

private fun JsonElement?.jsonNumberOrNull(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    if (primitive.content == "true" || primitive.content == "false") return null
    return primitive.content.toDoubleOrNull()
}

private fun JsonElement?.jsonBooleanOrNull(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return when (primitive.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

private fun JsonElement?.stringListOrNull(): List<String>? = toStringListOrNull()

private fun issue(
    issues: MutableList<SwipeRuleValidationIssue>,
    path: String,
    message: String,
    code: String,
) {
    issues.add(SwipeRuleValidationIssue(path = path, message = message, code = code))
}

private fun validateSelectorSyntax(expression: String): String? {
    return try {
        when (val compiled = Selector.compile(expression)) {
            is SelectorCompileResult.Failure -> compiled.error.message
            is SelectorCompileResult.Success -> {
                when (val typed = compiled.value.validateType(SELECTOR_TYPE_MODEL)) {
                    is SelectorTypeResult.Success -> null
                    is SelectorTypeResult.Failure -> typed.error.message
                }
            }
        }
    } catch (cause: Exception) {
        cause.message ?: cause.toString()
    }
}

private data class GroupInheritedFields(
    val action: String?,
    val swipeArg: JsonElement?,
    val position: JsonElement?,
)

fun validateSwipeAppDraftStrict(
    app: JsonElement,
    validateSelectors: Boolean = true,
): SwipeRuleValidationResult {
    val issues = ArrayList<SwipeRuleValidationIssue>()
    if (app !is JsonObject) {
        issue(issues, "app", "必须是对象", "type")
        return SwipeRuleValidationResult(valid = false, issues = issues)
    }
    checkKnownFields(app, "app", APP_FIELDS, issues)
    requireNonEmptyString(app["id"], "app.id", issues)
    checkOptionalString(app["name"], "app.name", issues)

    val groups = app["groups"]
    if (groups !is JsonArray) {
        issue(issues, "app.groups", "必须是数组", "type")
        return SwipeRuleValidationResult(valid = false, issues = issues)
    }
    if (groups.isEmpty()) {
        issue(issues, "app.groups", "至少需要一个规则组", "value")
    }
    for ((index, group) in groups.withIndex()) {
        validateGroup(group, "app.groups[$index]", validateSelectors, issues)
    }
    return SwipeRuleValidationResult(valid = issues.isEmpty(), issues = issues)
}

fun formatGkdRuleValidationIssues(validation: SwipeRuleValidationResult): String =
    validation.issues.take(6).joinToString("；") { "${it.path}: ${it.message}" }

private fun validateGroup(
    value: JsonElement,
    path: String,
    validateSelectors: Boolean,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value !is JsonObject) {
        issue(issues, path, "必须是对象", "type")
        return
    }
    checkKnownFields(value, path, GROUP_FIELDS, issues)
    requireInteger(value["key"], "$path.key", issues)
    requireNonEmptyString(value["name"], "$path.name", issues)
    checkOptionalString(value["desc"], "$path.desc", issues)
    checkOptionalBoolean(value["enable"], "$path.enable", issues)
    checkActivityIds(value["activityIds"], "$path.activityIds", issues)
    checkActivityIds(value["excludeActivityIds"], "$path.excludeActivityIds", issues)
    checkOptionalNonNegativeInteger(value["matchTime"], "$path.matchTime", issues)
    checkOptionalPositiveInteger(value["actionMaximum"], "$path.actionMaximum", issues)
    checkOptionalNonNegativeInteger(value["actionCd"], "$path.actionCd", issues)
    checkOptionalNonNegativeInteger(value["cd"], "$path.cd", issues)
    checkOptionalNonNegativeInteger(value["actionDelay"], "$path.actionDelay", issues)
    checkOptionalNonNegativeInteger(value["delay"], "$path.delay", issues)
    checkOptionalNumber(value["matchDelay"], "$path.matchDelay", issues)
    checkOptionalNonNegativeInteger(value["forcedTime"], "$path.forcedTime", issues)
    checkOptionalBoolean(value["fastQuery"], "$path.fastQuery", issues)
    checkOptionalBoolean(value["matchRoot"], "$path.matchRoot", issues)
    checkOptionalBoolean(value["ignoreGlobalGroupMatch"], "$path.ignoreGlobalGroupMatch", issues)
    checkOptionalEnum(value["resetMatch"], "$path.resetMatch", RESET_MATCH_VALUES, issues)
    checkOptionalStringList(value["snapshotUrls"], "$path.snapshotUrls", issues)
    checkOptionalStringList(value["excludeSnapshotUrls"], "$path.excludeSnapshotUrls", issues)
    checkOptionalStringList(value["exampleUrls"], "$path.exampleUrls", issues)
    checkOptionalIntegerList(value["scopeKeys"], "$path.scopeKeys", issues)
    checkOptionalVersionCode(value["versionCode"], "$path.versionCode", issues)
    checkOptionalVersionCodes(value["versionCodes"], "$path.versionCodes", issues)
    checkOptionalVersionCodes(value["excludeVersionCodes"], "$path.excludeVersionCodes", issues)
    checkOptionalVersionName(value["versionName"], "$path.versionName", issues)
    checkOptionalVersionNames(value["versionNames"], "$path.versionNames", issues)
    checkOptionalVersionNames(value["excludeVersionNames"], "$path.excludeVersionNames", issues)
    checkOptionalEnum(value["action"], "$path.action", ACTION_NAMES, issues)
    checkOptionalPosition(value["position"], "$path.position", issues)
    checkOptionalSwipeArg(value["swipeArg"], "$path.swipeArg", issues)

    val rules = value["rules"]
    if (rules !is JsonArray) {
        issue(issues, "$path.rules", "必须是数组", "type")
        return
    }
    if (rules.isEmpty()) {
        issue(issues, "$path.rules", "至少需要一条规则", "value")
    }
    val groupInherited = GroupInheritedFields(
        action = value["action"].toStringOrNull(),
        swipeArg = value["swipeArg"],
        position = value["position"],
    )
    for ((index, rule) in rules.withIndex()) {
        validateRule(rule, "$path.rules[$index]", validateSelectors, groupInherited, issues)
    }
}

private fun validateRule(
    value: JsonElement,
    path: String,
    validateSelectors: Boolean,
    groupInherited: GroupInheritedFields,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value !is JsonObject) {
        issue(issues, path, "必须是对象", "type")
        return
    }
    checkKnownFields(value, path, RULE_FIELDS, issues)
    checkOptionalInteger(value["key"], "$path.key", issues)
    checkOptionalString(value["name"], "$path.name", issues)
    checkOptionalIntegerList(value["preKeys"], "$path.preKeys", issues)
    checkOptionalEnum(value["action"], "$path.action", ACTION_NAMES, issues)
    checkActivityIds(value["activityIds"], "$path.activityIds", issues)
    checkActivityIds(value["excludeActivityIds"], "$path.excludeActivityIds", issues)
    checkOptionalBoolean(value["enable"], "$path.enable", issues)
    checkOptionalBoolean(value["fastQuery"], "$path.fastQuery", issues)
    checkOptionalBoolean(value["matchRoot"], "$path.matchRoot", issues)
    checkOptionalNonNegativeInteger(value["actionDelay"], "$path.actionDelay", issues)
    checkOptionalNumber(value["matchDelay"], "$path.matchDelay", issues)
    checkOptionalNonNegativeInteger(value["matchTime"], "$path.matchTime", issues)
    checkOptionalPositiveInteger(value["actionMaximum"], "$path.actionMaximum", issues)
    checkOptionalNonNegativeInteger(value["actionCd"], "$path.actionCd", issues)
    checkOptionalNonNegativeInteger(value["cd"], "$path.cd", issues)
    checkOptionalNonNegativeInteger(value["delay"], "$path.delay", issues)
    checkOptionalNonNegativeInteger(value["forcedTime"], "$path.forcedTime", issues)
    checkOptionalEnum(value["resetMatch"], "$path.resetMatch", RESET_MATCH_VALUES, issues)
    checkOptionalVersionCode(value["versionCode"], "$path.versionCode", issues)
    checkOptionalVersionCodes(value["versionCodes"], "$path.versionCodes", issues)
    checkOptionalVersionCodes(value["excludeVersionCodes"], "$path.excludeVersionCodes", issues)
    checkOptionalVersionName(value["versionName"], "$path.versionName", issues)
    checkOptionalVersionNames(value["versionNames"], "$path.versionNames", issues)
    checkOptionalVersionNames(value["excludeVersionNames"], "$path.excludeVersionNames", issues)
    checkOptionalStringList(value["snapshotUrls"], "$path.snapshotUrls", issues)
    checkOptionalStringList(value["excludeSnapshotUrls"], "$path.excludeSnapshotUrls", issues)
    checkOptionalStringList(value["exampleUrls"], "$path.exampleUrls", issues)
    checkOptionalPosition(value["position"], "$path.position", issues)
    checkOptionalSwipeArg(value["swipeArg"], "$path.swipeArg", issues)

    var hasMatches = false
    for (field in SELECTOR_FIELDS) {
        val element = value[field]
        val selectors = element.stringListOrNull()
        if (selectors == null) {
            if (!element.isMissingOrNull()) {
                issue(issues, "$path.$field", "必须是选择器字符串或字符串数组", "type")
            }
            continue
        }
        if (field == "matches" || field == "anyMatches") {
            hasMatches = hasMatches || selectors.isNotEmpty()
        }
        for ((index, selector) in selectors.withIndex()) {
            if (selector.trim().isEmpty()) {
                issue(issues, "$path.$field[$index]", "选择器不能为空字符串", "value")
                continue
            }
            if (!validateSelectors) continue
            val syntaxError = validateSelectorSyntax(selector)
            if (syntaxError != null) {
                issue(
                    issues,
                    "$path.$field[$index]",
                    "选择器语法错误：$syntaxError",
                    "selector-syntax",
                )
            }
        }
    }
    if (!hasMatches) {
        issue(issues, path, "至少需要 matches 或 anyMatches 中的一条非空选择器", "value")
    }

    validateActionSwipeLinkage(value, path, groupInherited, issues)
}

private fun validateActionSwipeLinkage(
    value: JsonObject,
    path: String,
    groupInherited: GroupInheritedFields,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    val effectiveAction = if (value.containsKey("action")) {
        value["action"].toStringOrNull()
    } else {
        groupInherited.action
    }
    val effectiveSwipeArg = if (value.containsKey("swipeArg")) {
        value["swipeArg"]
    } else {
        groupInherited.swipeArg
    }
    val effectivePosition = if (value.containsKey("position")) {
        value["position"]
    } else {
        groupInherited.position
    }

    val actionIsSwipe = effectiveAction == "swipe"
    val hasSwipeArg = effectiveSwipeArg != null && effectiveSwipeArg !is JsonNull
    val hasPosition = effectivePosition != null && effectivePosition !is JsonNull

    if (actionIsSwipe) {
        if (!hasSwipeArg) {
            issue(
                issues,
                "$path.swipeArg",
                "滑动规则（action: swipe）必须提供 swipeArg",
                "missing",
            )
        }
        if (hasPosition) {
            issue(
                issues,
                "$path.position",
                "滑动规则不能同时携带 position 坐标",
                "value",
            )
        }
    } else if (hasSwipeArg) {
        issue(
            issues,
            "$path.action",
            "规则携带 swipeArg 时必须显式声明 action: \"swipe\"",
            "value",
        )
    }
}

private fun checkKnownFields(
    value: JsonObject,
    path: String,
    fields: Set<String>,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    for (key in value.keys) {
        if (key !in fields) {
            issue(issues, "$path.$key", "不是当前支持的应用规则字段", "unknown-field")
        }
    }
}

private fun requireNonEmptyString(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) {
        issue(issues, path, "必填字段缺失", "missing")
    } else if (!value.isStringPrimitive()) {
        issue(issues, path, "必须是字符串", "type")
    } else if (value.toStringOrNull()!!.trim().isEmpty()) {
        issue(issues, path, "不能是空字符串", "value")
    }
}

private fun requireInteger(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) {
        issue(issues, path, "必填字段缺失", "missing")
        return
    }
    val number = value.jsonNumberOrNull()
    if (number == null || !isSafeIntegerValue(number)) {
        issue(issues, path, "必须是整数", "type")
    }
}

private fun checkOptionalString(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (!value.isMissingOrNull() && !value.isStringPrimitive()) {
        issue(issues, path, "必须是字符串", "type")
    }
}

private fun checkOptionalBoolean(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (!value.isMissingOrNull() && value.jsonBooleanOrNull() == null) {
        issue(issues, path, "必须是布尔值 true/false，不能是选择器字符串", "type")
    }
}

private fun checkOptionalInteger(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    val number = value.jsonNumberOrNull()
    if (number == null || !isSafeIntegerValue(number)) {
        issue(issues, path, "必须是整数", "type")
    }
}

private fun checkOptionalNonNegativeInteger(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    val number = value.jsonNumberOrNull()
    if (number == null || !isSafeIntegerValue(number)) {
        issue(issues, path, "必须是非负整数", "type")
    } else if (number < 0.0) {
        issue(issues, path, "必须大于等于 0", "value")
    }
}

private fun checkOptionalPositiveInteger(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    val number = value.jsonNumberOrNull()
    if (number == null || !isSafeIntegerValue(number)) {
        issue(issues, path, "必须是大于等于 1 的整数", "type")
    } else if (number < 1.0) {
        issue(issues, path, "必须大于等于 1", "value")
    }
}

private fun checkOptionalNumber(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    val number = value.jsonNumberOrNull()
    if (number == null || !number.isFinite() || number < 0.0) {
        issue(issues, path, "必须是大于等于 0 的数字", "type")
    }
}

private fun checkActivityIds(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    if (value.isStringPrimitive()) {
        if (value.toStringOrNull()!!.trim().isEmpty()) {
            issue(issues, path, "activityIds 不能为空字符串", "value")
        }
        return
    }
    if (value !is JsonArray) {
        issue(issues, path, "必须是字符串或字符串数组", "type")
        return
    }
    val items = ArrayList<String>(value.size)
    for (item in value) {
        val text = item.toStringOrNull()
        if (text == null) {
            issue(issues, path, "必须是字符串或字符串数组", "type")
            return
        }
        items.add(text)
    }
    for ((index, item) in items.withIndex()) {
        if (item.trim().isEmpty()) {
            issue(issues, "$path[$index]", "activityIds 元素不能为空字符串", "value")
        }
    }
}

private fun checkOptionalStringList(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    if (value.stringListOrNull() == null) {
        issue(issues, path, "必须是字符串或字符串数组", "type")
    }
}

private fun checkOptionalIntegerList(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    val current = value ?: return
    val values: List<JsonElement> = if (current is JsonArray) current else listOf(current)
    val allIntegers = values.all { item ->
        val number = item.jsonNumberOrNull()
        number != null && isSafeIntegerValue(number)
    }
    if (!allIntegers) {
        issue(issues, path, "必须是整数或整数数组", "type")
    }
}

private fun checkOptionalEnum(
    value: JsonElement?,
    path: String,
    allowed: Set<String>,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    if (!value.isStringPrimitive()) {
        issue(issues, path, "必须是字符串", "type")
        return
    }
    val text = value.toStringOrNull()!!
    if (text !in allowed) {
        issue(issues, path, "必须是以下值之一：${allowed.joinToString(" / ")}", "value")
    }
}

private fun checkOptionalVersionCode(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    if (value !is JsonObject) {
        issue(issues, path, "必须是版本匹配对象", "type")
        return
    }
    checkOptionalInteger(value["minimum"], "$path.minimum", issues)
    checkOptionalInteger(value["maximum"], "$path.maximum", issues)
    checkOptionalIntegerList(value["include"], "$path.include", issues)
    checkOptionalIntegerList(value["exclude"], "$path.exclude", issues)
}

private fun checkOptionalVersionCodes(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    checkOptionalIntegerList(value, path, issues)
}

private fun checkOptionalVersionName(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    if (value !is JsonObject) {
        issue(issues, path, "必须是版本匹配对象", "type")
        return
    }
    checkOptionalString(value["pattern"], "$path.pattern", issues)
    checkOptionalStringList(value["include"], "$path.include", issues)
    checkOptionalStringList(value["exclude"], "$path.exclude", issues)
}

private fun checkOptionalVersionNames(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    checkOptionalStringList(value, path, issues)
}

private fun checkOptionalPosition(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    if (value !is JsonObject) {
        issue(issues, path, "必须是对象", "type")
        return
    }
    checkKnownFields(value, path, POSITION_FIELDS, issues)
    for (key in POSITION_FIELDS) {
        if (value.containsKey(key) && value[key] is JsonNull) {
            issue(
                issues,
                "$path.$key",
                "坐标键不能显式为 null，未使用的键必须省略",
                "value",
            )
        }
    }
    val hasHorizontal = listOf("left", "right", "x").any { key ->
        val item = value[key]
        item != null && item !is JsonNull
    }
    val hasVertical = listOf("top", "bottom", "y").any { key ->
        val item = value[key]
        item != null && item !is JsonNull
    }
    if (!hasHorizontal) {
        issue(issues, path, "缺少水平坐标（left/right/x 至少填一个）", "missing")
    }
    if (!hasVertical) {
        issue(issues, path, "缺少垂直坐标（top/bottom/y 至少填一个）", "missing")
    }
    for (key in POSITION_FIELDS) {
        val item = value[key]
        if (item == null || item is JsonNull) continue
        val coord: GkdCoordValue
        if (item.isStringPrimitive()) {
            val text = item.toStringOrNull()!!
            if (text.trim().isEmpty()) {
                issue(issues, "$path.$key", "坐标表达式不能为空字符串", "value")
                continue
            }
            coord = GkdCoordValue.Text(text)
        } else {
            val number = item.jsonNumberOrNull()
            if (number == null) {
                issue(issues, "$path.$key", "必须是字符串或数字", "type")
                continue
            }
            coord = GkdCoordValue.Number(number)
        }
        val compiled = validateGkdCoordinateExpression(coord)
        if (!compiled.ok) {
            issue(
                issues,
                "$path.$key",
                "坐标表达式不合法：${compiled.error}",
                "value",
            )
        }
    }
}

private fun checkOptionalSwipeArg(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) return
    if (value !is JsonObject) {
        issue(issues, path, "必须是对象", "type")
        return
    }
    checkKnownFields(value, path, SWIPE_ARG_FIELDS, issues)

    val start = value["start"]
    if (start.isMissingOrNull()) {
        issue(issues, "$path.start", "必填字段缺失", "missing")
    } else {
        checkOptionalPosition(start, "$path.start", issues)
    }

    if (value.containsKey("end")) {
        val end = value["end"]
        if (end is JsonNull) {
            issue(
                issues,
                "$path.end",
                "end 不能为 null（GKD 会抛 Expected an object）；省略该键表示原地按压",
                "value",
            )
        } else {
            checkOptionalPosition(end, "$path.end", issues)
        }
    } else {
        issue(issues, "$path.end", "必填字段缺失（本工具生成的滑动规则必须带终点）", "missing")
    }

    checkSwipeDuration(value["duration"], "$path.duration", issues)
}

private fun checkSwipeDuration(
    value: JsonElement?,
    path: String,
    issues: MutableList<SwipeRuleValidationIssue>,
) {
    if (value.isMissingOrNull()) {
        issue(issues, path, "必填字段缺失：duration 必须是正整数", "missing")
        return
    }
    val number = value.jsonNumberOrNull()
    if (number != null) {
        if (!isSafeIntegerValue(number) || number <= 0.0) {
            issue(issues, path, "必须是正整数（> 0）", "value")
        }
        return
    }
    issue(issues, path, "必须是正整数（> 0）", "value")
}

private fun parseRawPositionForGuardrails(value: JsonElement?): GkdPosition {
    val obj = value as? JsonObject ?: return GkdPosition()
    return GkdPosition(
        left = obj["left"].toCoordValueForEvaluationOrNull(),
        top = obj["top"].toCoordValueForEvaluationOrNull(),
        right = obj["right"].toCoordValueForEvaluationOrNull(),
        bottom = obj["bottom"].toCoordValueForEvaluationOrNull(),
        x = obj["x"].toCoordValueForEvaluationOrNull(),
        y = obj["y"].toCoordValueForEvaluationOrNull(),
    )
}

private fun JsonElement?.toCoordValueForEvaluationOrNull(): GkdCoordValue? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    if (primitive.isString) return GkdCoordValue.Text(primitive.content)
    if (primitive.content == "true" || primitive.content == "false") return null
    val number = primitive.content.toDoubleOrNull() ?: return null
    return GkdCoordValue.Number(number)
}

fun collectAppDraftSwipeHardErrors(
    app: JsonElement,
    screenSize: SwipeScreenSize? = null,
    triggerBounds: SwipeTriggerBounds? = null,
): List<String> {
    val appObject = app as? JsonObject ?: return emptyList()
    val groups = appObject["groups"] as? JsonArray ?: return emptyList()

    var hasSwipeRule = false
    for (groupElement in groups) {
        val group = groupElement as? JsonObject ?: continue
        if (group["action"].toStringOrNull() == "swipe" || group.containsKey("swipeArg")) {
            hasSwipeRule = true
            break
        }
        val rules = group["rules"] as? JsonArray ?: continue
        for (ruleElement in rules) {
            val rule = ruleElement as? JsonObject ?: continue
            if (rule["action"].toStringOrNull() == "swipe" || rule.containsKey("swipeArg")) {
                hasSwipeRule = true
                break
            }
        }
        if (hasSwipeRule) break
    }
    if (!hasSwipeRule) return emptyList()

    val errors = ArrayList<String>()
    fun pushUnique(message: String) {
        val trimmed = message.trim()
        if (trimmed.isNotEmpty() && trimmed !in errors) {
            errors.add(trimmed)
        }
    }

    val validation = validateSwipeAppDraftStrict(app)
    if (!validation.valid) {
        for (item in validation.issues) {
            pushUnique("${item.path}: ${item.message}")
        }
    }

    if (screenSize != null) {
        for (groupElement in groups) {
            val group = groupElement as? JsonObject ?: continue
            val rules = group["rules"] as? JsonArray ?: continue
            val groupAction = group["action"]
            val groupSwipeArg = group["swipeArg"]
            for (ruleElement in rules) {
                val rule = ruleElement as? JsonObject ?: continue
                val ruleAction = rule["action"]
                val effectiveActionElement =
                    if (ruleAction == null || ruleAction is JsonNull) groupAction else ruleAction
                val effectiveAction = effectiveActionElement.toStringOrNull()

                val ruleSwipeArg = rule["swipeArg"]
                val effectiveSwipeArg =
                    if (ruleSwipeArg != null && ruleSwipeArg !is JsonNull) {
                        ruleSwipeArg
                    } else if (groupSwipeArg != null && groupSwipeArg !is JsonNull) {
                        groupSwipeArg
                    } else {
                        null
                    }

                if (effectiveAction != "swipe" && effectiveSwipeArg == null) continue
                if (effectiveSwipeArg == null) {
                    pushUnique("滑动规则缺少 swipeArg")
                    continue
                }
                val swipeObject = effectiveSwipeArg as? JsonObject
                if (swipeObject == null) continue
                val durationNumber = swipeObject["duration"].jsonNumberOrNull()
                val duration = if (durationNumber != null && isSafeIntegerValue(durationNumber)) {
                    durationNumber.toLong()
                } else {
                    pushUnique("滑动轨迹求值失败：duration 必须是正整数（> 0）")
                    continue
                }
                val swipeArg = GkdSwipeArg(
                    start = parseRawPositionForGuardrails(swipeObject["start"]),
                    end = if (!swipeObject.containsKey("end") || swipeObject["end"] is JsonNull) {
                        null
                    } else {
                        parseRawPositionForGuardrails(swipeObject["end"])
                    },
                    duration = duration,
                )
                val report = evaluateSwipeGuardrails(
                    swipeArg = swipeArg,
                    screenSize = screenSize,
                    triggerBounds = triggerBounds,
                )
                for (error in report.hardErrors) {
                    pushUnique(error)
                }
            }
        }
    }
    return errors
}
