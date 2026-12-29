package com.gkdrulebuilder.android.domain.swipe

import com.gkdrulebuilder.android.domain.rules.validateAppRuleDraftJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.min

private val POSITION_FIELDS = linkedSetOf("left", "top", "right", "bottom", "x", "y")
private val DIGITS_PATTERN = Regex("^[0-9]+$")
private val PIXEL_PATTERN = Regex("^[0-9]+(?:\\.[0-9]+)?$")
private val VISIBLE_TO_USER_PATTERN = Regex("visibleToUser\\s*=\\s*true")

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

private fun JsonElement?.jsonNumberOrNull(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    if (primitive.content == "true" || primitive.content == "false") return null
    return primitive.content.toDoubleOrNull()
}

fun validateSwipeAppDraftStrict(
    app: JsonElement,
    validateSelectors: Boolean = true,
): SwipeRuleValidationResult {
    val result = validateAppRuleDraftJson(
        value = app,
        strict = true,
        validateSelectors = validateSelectors,
    )
    return SwipeRuleValidationResult(
        valid = result.valid,
        issues = result.issues.map { item ->
            SwipeRuleValidationIssue(
                path = item.path,
                message = item.message,
                code = item.code.wire,
            )
        },
    )
}

fun formatGkdRuleValidationIssues(validation: SwipeRuleValidationResult): String =
    validation.issues.take(6).joinToString("；") { "${it.path}: ${it.message}" }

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
            for (ruleElement in rules) {
                val rule = ruleElement as? JsonObject ?: continue
                val ruleAction = rule["action"].toStringOrNull()
                val ruleSwipeArg = rule["swipeArg"].takeIf { it != null && it !is JsonNull }

                if (ruleAction != "swipe" && ruleSwipeArg == null) continue
                if (ruleSwipeArg == null) {
                    pushUnique("滑动规则缺少 swipeArg")
                    continue
                }
                val swipeObject = ruleSwipeArg as? JsonObject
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
