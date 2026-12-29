package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.nodeArea
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateEnv
import com.gkdrulebuilder.android.domain.swipe.SwipeScreenSize
import com.gkdrulebuilder.android.domain.swipe.SwipeTriggerBounds
import com.gkdrulebuilder.android.domain.swipe.buildCoordinateEnv
import com.gkdrulebuilder.android.domain.swipe.evaluateGkdCoordinateExpression
import com.gkdrulebuilder.android.domain.swipe.evaluateGkdPosition
import com.gkdrulebuilder.android.domain.swipe.validateGkdCoordinateExpression
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.min

data class PositionPixelPoint(
    val x: Double,
    val y: Double,
)

data class GkdPositionEvaluation(
    val x: Double,
    val y: Double,
    val inBounds: Boolean,
)

data class PositionSoftWarning(
    val code: String,
    val penalty: Int,
    val label: String,
    val reason: String,
)

data class PositionGuardrailReport(
    val anchor: ClickPositionAnchor,
    val evaluation: GkdPositionEvaluation?,
    val evaluatedTargetNodeId: Int?,
    val hardErrors: List<String>,
    val softWarnings: List<PositionSoftWarning>,
)

data class AdaptivePositionResult(
    val ok: Boolean,
    val anchor: ClickPositionAnchor? = null,
    val position: GkdPosition? = null,
    val errors: Map<String, String> = emptyMap(),
) {
    val errorFields: List<String> get() = errors.keys.sorted()
}

data class PositionDraftTransitionResult(
    val ok: Boolean,
    val draft: ClickPositionDraftConfig,
    val pixel: PositionPixelPoint? = null,
    val errors: Map<String, String> = emptyMap(),
) {
    val errorFields: List<String> get() = errors.keys.sorted()
}

data class PositionDraftResolveResult(
    val ok: Boolean,
    val position: GkdPosition? = null,
    val errors: Map<String, String> = emptyMap(),
) {
    val errorFields: List<String> get() = errors.keys.sorted()
}

data class PositionRuleContext(
    val action: String? = null,
    val hasSwipeArg: Boolean = false,
    val activityIds: List<String>? = null,
    val matchTime: Long? = null,
    val actionMaximum: Long? = null,
    val actionCd: Long? = null,
    val matches: List<String> = emptyList(),
    val anyMatches: List<String> = emptyList(),
) {
    companion object {
        fun fromRuleDraft(rule: RuleDraft): PositionRuleContext = PositionRuleContext(
            action = rule.action,
            hasSwipeArg = rule.swipeArg != null,
            activityIds = rule.activityIds?.asList(),
            matchTime = rule.matchTime?.toLong(),
            actionMaximum = rule.actionMaximum?.toLong(),
            actionCd = rule.actionCd?.toLong(),
            matches = rule.matches,
            anyMatches = rule.anyMatches ?: emptyList(),
        )

        fun fromGroupDraft(group: AppRuleGroupDraft): PositionRuleContext = PositionRuleContext(
            action = group.action,
            hasSwipeArg = group.swipeArg != null,
            activityIds = group.activityIds?.asList(),
            matchTime = group.matchTime?.toLong(),
            actionMaximum = group.actionMaximum?.toLong(),
            actionCd = group.actionCd?.toLong(),
        )

        fun fromJsonObject(json: JsonObject): PositionRuleContext = PositionRuleContext(
            action = json["action"].asPositionStringOrNull(),
            hasSwipeArg = json["swipeArg"] != null && json["swipeArg"] !is JsonNull,
            activityIds = json["activityIds"].asPositionStringListOrNull(),
            matchTime = json["matchTime"].asPositionLongOrNull(),
            actionMaximum = json["actionMaximum"].asPositionLongOrNull(),
            actionCd = json["actionCd"].asPositionLongOrNull(),
            matches = (json["matches"] as? JsonArray)
                ?.mapNotNull { it.asPositionStringOrNull() }
                ?: json["matches"].asPositionStringOrNull()?.let(::listOf)
                ?: emptyList(),
            anyMatches = (json["anyMatches"] as? JsonArray)
                ?.mapNotNull { it.asPositionStringOrNull() }
                ?: json["anyMatches"].asPositionStringOrNull()?.let(::listOf)
                ?: emptyList(),
        )
    }
}

private val CLICK_POSITION_KEYS = listOf("left", "top", "right", "bottom", "x", "y")
private const val SIMPLE_NUM_PART = "[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?"
private const val SIMPLE_SIGNED_NUM = "[+-]?\\s*$SIMPLE_NUM_PART"
private val PLAIN_NUMBER_RE = Regex("^$SIMPLE_SIGNED_NUM$")
private val POSITIVE_PIXEL_RE = Regex("^[0-9]+(?:\\.[0-9]+)?$")
private val SEMANTIC_SELECTOR_ATTR_RE = Regex("\\b(?:text|desc|id|vid)\\s*(?:=|!=|\\*=|\\^=|\\$=|~=)")
private val VISIBLE_TO_USER_RE = Regex("visibleToUser\\s*=\\s*true")
private val WIDTH_WORD_RE = Regex("\\bwidth\\b")
private val HEIGHT_WORD_RE = Regex("\\bheight\\b")
private val OVERLAY_HOTAREA_TOKENS = listOf(
    "hot_area",
    "click_area",
    "clickarea",
    "click_group",
    "ad_click",
    "splash_click",
    "shade",
    "mask",
)

private fun buildSimpleExprPattern(varsGroup: String): Regex = Regex(
    "^(?:$SIMPLE_SIGNED_NUM|[+-]?\\s*(?:$varsGroup)(?:\\s*[*/]\\s*$SIMPLE_SIGNED_NUM)?|$SIMPLE_SIGNED_NUM\\s*\\*\\s*[+-]?\\s*(?:$varsGroup))$",
)

private val SIMPLE_NODE_EXPR_RE = buildSimpleExprPattern("width|height")
private val SIMPLE_SCREEN_EXPR_RE = buildSimpleExprPattern("screenWidth|screenHeight")

/**
 * 判断当前规则设置是否处于点击偏移模式（与滑动互斥，仅在 positionDraft.enabled 为 true 时激活）。
 */
fun isClickPositionEnabled(ruleSettings: RuleSettings?): Boolean =
    ruleSettings != null &&
        ruleSettings.action != "swipe" &&
        ruleSettings.positionDraft?.enabled == true

/**
 * 保留最多 4 位小数并去除末尾无意义 0，-0 归一为 "0"，不做隐式中心吸附。
 */
fun formatPositionRatio(ratio: Double): String {
    if (!ratio.isFinite()) return ratio.toString()
    if (ratio == 0.0) return "0"
    val scaled = BigDecimal(ratio).setScale(4, RoundingMode.HALF_UP)
    val normalized = scaled.stripTrailingZeros()
    if (normalized.compareTo(BigDecimal.ZERO) == 0) return "0"
    return normalized.toPlainString()
}

internal fun formatScaledExpression(base: String, ratio: Double): String {
    val formatted = formatPositionRatio(ratio)
    return if (formatted.startsWith("-")) {
        "-$base * ${formatted.substring(1)}"
    } else {
        "$base * $formatted"
    }
}

/**
 * ADR-0007 智能跨分辨率坐标换算（与 TS pixelToAdaptivePosition 100% 对齐）。
 */
fun pixelToAdaptivePosition(
    point: PositionPixelPoint,
    anchor: ClickPositionAnchor = ClickPositionAnchor.NODE,
    env: SwipeCoordinateEnv,
): AdaptivePositionResult {
    val resolvedAnchor = if (anchor == ClickPositionAnchor.SCREEN) {
        ClickPositionAnchor.SCREEN
    } else {
        ClickPositionAnchor.NODE
    }
    val errors = LinkedHashMap<String, String>()

    if (!point.x.isFinite()) {
        errors[if (resolvedAnchor == ClickPositionAnchor.SCREEN) "x" else "left"] =
            "水平目标像素不是有限数字"
    }
    if (!point.y.isFinite()) {
        errors[if (resolvedAnchor == ClickPositionAnchor.SCREEN) "y" else "top"] =
            "垂直目标像素不是有限数字"
    }
    if (errors.isNotEmpty()) {
        return AdaptivePositionResult(ok = false, errors = errors)
    }

    if (resolvedAnchor == ClickPositionAnchor.SCREEN) {
        if (!env.screenWidth.isFinite() || env.screenWidth <= 0.0) {
            errors["x"] = "屏幕宽度无效（<= 0），无法按屏幕生成水平比例（禁止除零）"
        }
        if (!env.screenHeight.isFinite() || env.screenHeight <= 0.0) {
            errors["y"] = "屏幕高度无效（<= 0），无法按屏幕生成垂直比例（禁止除零）"
        }
        if (errors.isNotEmpty()) {
            return AdaptivePositionResult(ok = false, errors = errors)
        }
        return AdaptivePositionResult(
            ok = true,
            anchor = ClickPositionAnchor.SCREEN,
            position = GkdPosition(
                x = GkdCoordValue.Text(
                    formatScaledExpression("screenWidth", point.x / env.screenWidth),
                ),
                y = GkdCoordValue.Text(
                    formatScaledExpression("screenHeight", point.y / env.screenHeight),
                ),
            ),
        )
    }

    val w = env.width
    val h = env.height
    if (!w.isFinite() || w <= 0.0) {
        errors["left"] = "锚点节点宽度为 0 或无效，无法按节点生成水平偏移（禁止除零）"
    }
    if (!h.isFinite() || h <= 0.0) {
        errors["top"] = "锚点节点高度为 0 或无效，无法按节点生成垂直偏移（禁止除零）"
    }
    if (errors.isNotEmpty()) {
        return AdaptivePositionResult(ok = false, errors = errors)
    }

    val cx = env.left + w / 2.0
    val cy = env.top + h / 2.0

    val useLeft = point.x <= cx
    val hDist = if (useLeft) point.x - env.left else env.right - point.x
    val hRatio = hDist / w

    val useTop = point.y <= cy
    val vDist = if (useTop) point.y - env.top else env.bottom - point.y

    val isTallStretchContainer =
        (env.screenHeight.isFinite() && env.screenHeight > 0.0 && h >= env.screenHeight * 0.65) ||
            (h / w >= 1.4)
    val isNearVerticalEdge = vDist <= 0.35 * h
    val vBase = if (isTallStretchContainer && isNearVerticalEdge) "width" else "height"
    val vRatio = if (vBase == "width") vDist / w else vDist / h

    val hExpr = GkdCoordValue.Text(formatScaledExpression("width", hRatio))
    val vExpr = GkdCoordValue.Text(formatScaledExpression(vBase, vRatio))
    val position = GkdPosition(
        left = if (useLeft) hExpr else null,
        right = if (!useLeft) hExpr else null,
        top = if (useTop) vExpr else null,
        bottom = if (!useTop) vExpr else null,
    )
    return AdaptivePositionResult(
        ok = true,
        anchor = ClickPositionAnchor.NODE,
        position = position,
    )
}

private fun isSimpleExpression(raw: GkdCoordValue, pattern: Regex): Boolean {
    if (!validateGkdCoordinateExpression(raw).ok) return false
    return when (raw) {
        is GkdCoordValue.Number -> raw.value.isFinite()
        is GkdCoordValue.Text -> pattern.matches(raw.value.trim())
    }
}

fun detectPositionAnchor(position: GkdPosition): ClickPositionAnchor {
    var hNodeCount = 0
    var vNodeCount = 0
    var hScreenCount = 0
    var vScreenCount = 0
    val filledValues = ArrayList<GkdCoordValue>()

    for (key in CLICK_POSITION_KEYS) {
        val value = position.value(key) ?: continue
        filledValues.add(value)
        when (key) {
            "left", "right" -> hNodeCount += 1
            "top", "bottom" -> vNodeCount += 1
            "x" -> hScreenCount += 1
            "y" -> vScreenCount += 1
        }
    }

    val isPureNodeAxes =
        hNodeCount == 1 && vNodeCount == 1 && hScreenCount == 0 && vScreenCount == 0
    val isPureScreenAxes =
        hScreenCount == 1 && vScreenCount == 1 && hNodeCount == 0 && vNodeCount == 0

    if (isPureNodeAxes) {
        return if (filledValues.all { isSimpleExpression(it, SIMPLE_NODE_EXPR_RE) }) {
            ClickPositionAnchor.NODE
        } else {
            ClickPositionAnchor.CUSTOM
        }
    }
    if (isPureScreenAxes) {
        return if (filledValues.all { isSimpleExpression(it, SIMPLE_SCREEN_EXPR_RE) }) {
            ClickPositionAnchor.SCREEN
        } else {
            ClickPositionAnchor.CUSTOM
        }
    }
    return ClickPositionAnchor.CUSTOM
}

private fun resolveLockedPixel(
    position: GkdPosition,
    env: SwipeCoordinateEnv,
    fallbackPixel: PositionPixelPoint?,
): PositionPixelPoint? {
    val evaluated = evaluateGkdPosition(position, env)
    if (evaluated.ok && evaluated.x != null && evaluated.y != null) {
        return PositionPixelPoint(x = evaluated.x, y = evaluated.y)
    }
    if (fallbackPixel != null && fallbackPixel.x.isFinite() && fallbackPixel.y.isFinite()) {
        return fallbackPixel
    }
    return null
}

fun switchPositionDraftAnchor(
    draft: ClickPositionDraftConfig,
    nextAnchor: ClickPositionAnchor,
    env: SwipeCoordinateEnv,
    fallbackPixel: PositionPixelPoint? = null,
): PositionDraftTransitionResult {
    val lockedPixel = resolveLockedPixel(draft.position, env, fallbackPixel)
    if (nextAnchor == ClickPositionAnchor.CUSTOM) {
        if (lockedPixel == null) {
            return PositionDraftTransitionResult(
                ok = false,
                draft = draft,
                errors = linkedMapOf("position" to "当前偏移表达式无法求值，且缺少兜底落点坐标"),
            )
        }
        return PositionDraftTransitionResult(
            ok = true,
            draft = draft.copy(anchor = ClickPositionAnchor.CUSTOM),
            pixel = lockedPixel,
        )
    }

    if (lockedPixel == null) {
        return PositionDraftTransitionResult(
            ok = false,
            draft = draft,
            errors = linkedMapOf("position" to "当前偏移表达式无法求值，且缺少兜底落点坐标"),
        )
    }

    val adapted = pixelToAdaptivePosition(lockedPixel, nextAnchor, env)
    if (!adapted.ok || adapted.anchor == null || adapted.position == null) {
        return PositionDraftTransitionResult(
            ok = false,
            draft = draft,
            errors = adapted.errors,
        )
    }

    return PositionDraftTransitionResult(
        ok = true,
        draft = ClickPositionDraftConfig(
            enabled = draft.enabled,
            anchor = adapted.anchor,
            position = adapted.position,
        ),
        pixel = lockedPixel,
    )
}

fun reanchorPositionDraft(
    draft: ClickPositionDraftConfig,
    oldEnv: SwipeCoordinateEnv,
    newEnv: SwipeCoordinateEnv,
    fallbackPixel: PositionPixelPoint? = null,
): PositionDraftTransitionResult {
    val lockedPixel = resolveLockedPixel(draft.position, oldEnv, fallbackPixel)
        ?: return PositionDraftTransitionResult(
            ok = false,
            draft = draft,
            errors = linkedMapOf("position" to "原锚点下的偏移表达式无法求值，且缺少兜底落点坐标"),
        )

    val targetAnchor = if (draft.anchor == ClickPositionAnchor.SCREEN) {
        ClickPositionAnchor.SCREEN
    } else {
        ClickPositionAnchor.NODE
    }
    val adapted = pixelToAdaptivePosition(lockedPixel, targetAnchor, newEnv)
    if (!adapted.ok || adapted.anchor == null || adapted.position == null) {
        return PositionDraftTransitionResult(
            ok = false,
            draft = draft,
            errors = adapted.errors,
        )
    }

    return PositionDraftTransitionResult(
        ok = true,
        draft = ClickPositionDraftConfig(
            enabled = draft.enabled,
            anchor = adapted.anchor,
            position = adapted.position,
        ),
        pixel = lockedPixel,
    )
}

fun resolvePositionDraft(draft: ClickPositionDraftConfig?): PositionDraftResolveResult {
    if (draft == null) {
        return PositionDraftResolveResult(
            ok = false,
            errors = linkedMapOf("position" to "缺少点击偏移草稿"),
        )
    }
    val raw = draft.position
    val cleaned = LinkedHashMap<String, GkdCoordValue>()
    val errors = LinkedHashMap<String, String>()
    var sawHorizontal = false
    var sawVertical = false

    for (key in CLICK_POSITION_KEYS) {
        val value = raw.value(key) ?: continue
        if (key == "left" || key == "right" || key == "x") {
            sawHorizontal = true
        } else {
            sawVertical = true
        }
        if (value is GkdCoordValue.Text && value.value.trim().isEmpty()) {
            errors[key] = "坐标表达式不能为空字符串"
            continue
        }
        val compiled = validateGkdCoordinateExpression(value)
        if (!compiled.ok) {
            errors[key] = compiled.error ?: ""
            continue
        }
        cleaned[key] = value
    }

    val out = GkdPosition(
        left = cleaned["left"],
        top = cleaned["top"],
        right = cleaned["right"],
        bottom = cleaned["bottom"],
        x = cleaned["x"],
        y = cleaned["y"],
    )
    val hasHorizontal = out.left != null || out.right != null || out.x != null
    val hasVertical = out.top != null || out.bottom != null || out.y != null
    if (!hasHorizontal && !sawHorizontal) {
        errors["x"] = "缺少水平坐标（left/right/x 至少一项）"
    }
    if (!hasVertical && !sawVertical) {
        errors["y"] = "缺少垂直坐标（top/bottom/y 至少一项）"
    }

    if (errors.isNotEmpty()) {
        return PositionDraftResolveResult(ok = false, errors = errors)
    }
    return PositionDraftResolveResult(ok = true, position = out)
}

fun isClickPointInSystemEdgeZone(
    x: Double,
    y: Double,
    screenWidth: Double,
    screenHeight: Double,
): Boolean {
    val edgeX = screenWidth * 0.06
    val edgeY = screenHeight * 0.05
    return x < edgeX ||
        x > screenWidth - edgeX ||
        y < edgeY ||
        y > screenHeight - edgeY
}

private fun buildSnapshotCoordinateEnv(
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode?,
): SwipeCoordinateEnv = buildCoordinateEnv(
    screenSize = SwipeScreenSize(snapshot.screenWidth, snapshot.screenHeight),
    triggerNode = anchorNode?.let {
        SwipeTriggerBounds(
            left = it.attr.left,
            top = it.attr.top,
            right = it.attr.right,
            bottom = it.attr.bottom,
            width = it.attr.width,
            height = it.attr.height,
        )
    },
)

private fun hasActivityScope(activityIds: List<String>?): Boolean =
    activityIds?.any { it.trim().isNotEmpty() } == true

private fun selectorsIncludeVisibleToUser(selectors: List<String>): Boolean =
    selectors.any { VISIBLE_TO_USER_RE.containsMatchIn(it) }

private fun selectorsHaveSemanticFeature(selectors: List<String>): Boolean =
    selectors.any { SEMANTIC_SELECTOR_ATTR_RE.containsMatchIn(it) }

private fun isHardcodedScreenPixelsForPosition(position: GkdPosition): Boolean {
    for (key in listOf("x", "y")) {
        when (val value = position.value(key)) {
            is GkdCoordValue.Number -> {
                if (value.value.isFinite() && value.value > 1.0) return true
            }
            is GkdCoordValue.Text -> {
                val trimmed = value.value.trim()
                if (POSITIVE_PIXEL_RE.matches(trimmed)) {
                    val parsed = trimmed.toDoubleOrNull()
                    if (parsed != null && parsed > 1.0) return true
                }
            }
            null -> Unit
        }
    }
    return false
}

private fun isPlainNumberCoord(value: GkdCoordValue): Boolean = when (value) {
    is GkdCoordValue.Number -> value.value.isFinite()
    is GkdCoordValue.Text -> PLAIN_NUMBER_RE.matches(value.value.trim())
}

private fun exprReferencesWidthOnly(value: GkdCoordValue?): Boolean {
    val text = (value as? GkdCoordValue.Text)?.value ?: return false
    return WIDTH_WORD_RE.containsMatchIn(text) && !HEIGHT_WORD_RE.containsMatchIn(text)
}

private fun exprReferencesHeight(value: GkdCoordValue?): Boolean {
    val text = (value as? GkdCoordValue.Text)?.value ?: return false
    return HEIGHT_WORD_RE.containsMatchIn(text)
}

private fun describeNodeShort(node: NormalizedSnapshotNode): String {
    val attr = node.attr
    if (!attr.text.isNullOrEmpty()) return attr.text
    if (!attr.desc.isNullOrEmpty()) return attr.desc
    if (!attr.vid.isNullOrEmpty()) return attr.vid
    if (!attr.id.isNullOrEmpty()) {
        val tail = attr.id.substringAfterLast("/")
        if (tail.isNotEmpty()) return tail
        return attr.id
    }
    val typeTail = attr.name.substringAfterLast(".")
    return if (typeTail.isNotEmpty()) typeTail else attr.name
}

private fun isDangerousPointTarget(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
    anchorNode: NormalizedSnapshotNode?,
): Boolean {
    val textDesc = listOfNotNull(
        node.attr.text?.takeIf { it.isNotEmpty() },
        node.attr.desc?.takeIf { it.isNotEmpty() },
    ).joinToString(" ").lowercase()

    for (word in RiskWords.DANGEROUS_CLICK_WORDS) {
        if (textDesc.contains(word.lowercase())) return true
    }

    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    val ratio = if (screenArea > 0.0) nodeArea(node.attr) / screenArea else 1.0
    if (anchorNode != null && node.id == anchorNode.id && ratio > 0.35) {
        return false
    }

    val idVid = listOfNotNull(
        node.attr.id?.takeIf { it.isNotEmpty() },
        node.attr.vid?.takeIf { it.isNotEmpty() },
    ).joinToString(" ").lowercase()
    val combined = "$textDesc $idVid"
    for (word in RiskWords.DANGEROUS_CLICK_WORDS) {
        if (combined.contains(word.lowercase())) return true
    }
    for (token in OVERLAY_HOTAREA_TOKENS) {
        if (combined.contains(token)) return true
    }
    return false
}

fun evaluatePositionGuardrails(
    position: GkdPosition,
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode? = null,
    rule: PositionRuleContext? = null,
    group: PositionRuleContext? = null,
): PositionGuardrailReport {
    val anchor = detectPositionAnchor(position)
    val env = buildSnapshotCoordinateEnv(snapshot, anchorNode)
    val hardErrors = ArrayList<String>()
    val softWarnings = ArrayList<PositionSoftWarning>()

    val rawEval = evaluateGkdPosition(position, env)
    var evaluation: GkdPositionEvaluation? = null
    if (!rawEval.ok || rawEval.x == null || rawEval.y == null || rawEval.inBounds == null) {
        hardErrors.add("点击偏移坐标求值失败：${rawEval.error}")
    } else {
        evaluation = GkdPositionEvaluation(
            x = rawEval.x,
            y = rawEval.y,
            inBounds = rawEval.inBounds,
        )
        if (!rawEval.inBounds) {
            hardErrors.add(
                "点击偏移落点越界：(${Math.round(rawEval.x)}, ${Math.round(rawEval.y)}) 超出屏幕 [0,${snapshot.screenWidth}] × [0,${snapshot.screenHeight}]",
            )
        }
    }

    val ruleAction = rule?.action
    if (ruleAction != null && ruleAction != "clickCenter" && ruleAction != "longClickCenter") {
        hardErrors.add(
            "action \"$ruleAction\" 与点击偏移 position 冲突：请改用 \"clickCenter\"（或 \"longClickCenter\"）或移除 position",
        )
    }
    if (rule?.hasSwipeArg == true) {
        hardErrors.add("点击偏移规则不能同时携带 swipeArg 滑动轨迹")
    }

    val selectors = ArrayList<String>()
    rule?.matches?.let(selectors::addAll)
    rule?.anyMatches?.let(selectors::addAll)
    val effectiveActivityIds = rule?.activityIds ?: group?.activityIds
    val effectiveMatchTime = rule?.matchTime ?: group?.matchTime
    val effectiveActionMaximum = rule?.actionMaximum ?: group?.actionMaximum
    val effectiveActionCd = rule?.actionCd ?: group?.actionCd
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()

    // 1. 裸全屏/无特征大容器锚点
    if (anchorNode != null && screenArea > 0.0) {
        val areaRatio = nodeArea(anchorNode.attr) / screenArea
        val hasNodeSemantic =
            !anchorNode.attr.text.isNullOrEmpty() ||
                !anchorNode.attr.desc.isNullOrEmpty() ||
                !anchorNode.attr.id.isNullOrEmpty() ||
                !anchorNode.attr.vid.isNullOrEmpty()
        val hasSelectorSemantic =
            selectors.isNotEmpty() && selectorsHaveSemanticFeature(selectors)
        if (areaRatio >= 0.35 && !hasNodeSemantic && !hasSelectorSemantic) {
            softWarnings.add(
                PositionSoftWarning(
                    code = "bare-fullscreen-anchor",
                    penalty = -24,
                    label = "裸大容器锚点",
                    reason = "锚点覆盖较大区域且缺少文字或资源 ID 特征约束，容易在正常页面误触，建议点「+ 加特征」或改选弹窗卡片/内部稳定节点。",
                ),
            )
        }
    }

    // 2. 节点外推倍率 |k| > 1.5
    if (
        anchor != ClickPositionAnchor.SCREEN &&
        anchorNode != null &&
        anchorNode.attr.width > 0 &&
        anchorNode.attr.height > 0 &&
        evaluation != null
    ) {
        val w = anchorNode.attr.width.toDouble()
        val h = anchorNode.attr.height.toDouble()
        val hOutside = when {
            evaluation.x < anchorNode.attr.left -> anchorNode.attr.left - evaluation.x
            evaluation.x > anchorNode.attr.right -> evaluation.x - anchorNode.attr.right
            else -> 0.0
        }
        val vOutside = when {
            evaluation.y < anchorNode.attr.top -> anchorNode.attr.top - evaluation.y
            evaluation.y > anchorNode.attr.bottom -> evaluation.y - anchorNode.attr.bottom
            else -> 0.0
        }
        val vExpr = position.top ?: position.bottom
        val hScale = hOutside / w
        val vScale = vOutside / h
        val vWidthScale = if (exprReferencesWidthOnly(vExpr)) vOutside / w else 0.0
        if (hScale > 1.5 || vScale > 1.5 || vWidthScale > 1.5) {
            softWarnings.add(
                PositionSoftWarning(
                    code = "extreme-node-extrapolation",
                    penalty = -14,
                    label = "节点外推倍率过高",
                    reason = "落点距离锚点节点边界超过自身尺寸 1.5 倍，大字体或不同 DPI 机型易漂移，建议改选更近或更大的弹窗卡片容器。",
                ),
            )
        }
    }

    // 3. 全屏拉伸容器居中弹窗漂移或 x/y 屏幕比例漂移
    if (anchor == ClickPositionAnchor.SCREEN) {
        softWarnings.add(
            PositionSoftWarning(
                code = "fullscreen-or-screen-ratio-drift",
                penalty = -10,
                label = "屏幕比例跨机型易漂移",
                reason = "按屏幕比例（x/y）定位在小窗、分屏、折叠屏或不同宽高比机型上容易偏离，若页面存在稳定容器节点建议改用按节点偏移。",
            ),
        )
    } else if (
        anchorNode != null &&
        snapshot.screenWidth > 0 &&
        snapshot.screenHeight > 0 &&
        anchorNode.attr.width >= snapshot.screenWidth * 0.85 &&
        anchorNode.attr.height >= snapshot.screenHeight * 0.65 &&
        evaluation != null
    ) {
        val h = anchorNode.attr.height.toDouble()
        val distTop = evaluation.y - anchorNode.attr.top
        val distBottom = anchorNode.attr.bottom - evaluation.y
        val minEdgeDist = min(distTop, distBottom)
        val inMiddleBand = minEdgeDist > 0.18 * h
        val vExpr = position.top ?: position.bottom
        val nearEdgeWithHeight = minEdgeDist <= 0.35 * h && exprReferencesHeight(vExpr)
        if (inMiddleBand || nearEdgeWithHeight) {
            softWarnings.add(
                PositionSoftWarning(
                    code = "fullscreen-or-screen-ratio-drift",
                    penalty = -10,
                    label = "全屏容器偏移跨屏易漂移",
                    reason = "锚点为全屏拉伸容器，在 16:9 / 21:9 全面屏或平板上居中弹窗或按 height 定位容易点偏，建议优先改选弹窗卡片容器作为锚点。",
                ),
            )
        }
    }

    // 4. 屏幕轴写死绝对像素
    if (isHardcodedScreenPixelsForPosition(position)) {
        softWarnings.add(
            PositionSoftWarning(
                code = "hardcoded-pixel-coords",
                penalty = -8,
                label = "写死绝对像素坐标",
                reason = "屏幕轴坐标使用了写死的像素值，跨分辨率设备上落点可能偏离，建议改用 screenWidth / screenHeight 比例表达式。",
            ),
        )
    }

    // 5. 缺少 activityIds+matchTime / 缺 visibleToUser / 低冷却无次数上限
    if (!hasActivityScope(effectiveActivityIds) && effectiveMatchTime == null) {
        softWarnings.add(
            PositionSoftWarning(
                code = "missing-scope",
                penalty = -14,
                label = "缺少防误触范围",
                reason = "规则既没有限制 activityIds 也没有 matchTime，离开目标页面后可能在其他页面误点固定坐标。",
            ),
        )
    }

    if (!selectorsIncludeVisibleToUser(selectors)) {
        softWarnings.add(
            PositionSoftWarning(
                code = "missing-visible-to-user",
                penalty = -10,
                label = "选择器缺少可见节点限制",
                reason = "选择器未包含 visibleToUser=true，离屏缓存或底层残留节点可能导致盲点误触。",
            ),
        )
    }

    if (effectiveActionMaximum == null && effectiveActionCd != null && effectiveActionCd < 800L) {
        softWarnings.add(
            PositionSoftWarning(
                code = "low-action-cd",
                penalty = -12,
                label = "冷却时间过短",
                reason = "未设置 actionMaximum 且 actionCd 小于 800ms，关闭动画未结束时可能连点穿透到底层页面。",
            ),
        )
    }

    // 6. 落点极贴屏幕边缘手势区（左右 6% / 顶底 5%）
    if (
        evaluation != null &&
        evaluation.inBounds &&
        isClickPointInSystemEdgeZone(
            evaluation.x,
            evaluation.y,
            snapshot.screenWidth.toDouble(),
            snapshot.screenHeight.toDouble(),
        )
    ) {
        softWarnings.add(
            PositionSoftWarning(
                code = "edge-gesture-zone",
                penalty = -8,
                label = "落点极贴屏幕边缘手势区",
                reason = "落点位于屏幕边缘手势区（左右 6% / 顶底 5%），可能被系统返回手势或状态栏拦截。",
            ),
        )
    }

    // 7. 落点 (evalX, evalY) 命中危险 CTA / 广告热区控件
    var evaluatedTargetNodeId: Int? = null
    if (evaluation != null && evaluation.inBounds) {
        val targetPoint = NodePoint(
            x = Math.round(evaluation.x).toInt(),
            y = Math.round(evaluation.y).toInt(),
        )
        val pick = pickNodeAtPoint(snapshot, targetPoint)
        if (pick != null) {
            evaluatedTargetNodeId = pick.pickedNode.id
            val dangerousNode = when {
                isDangerousPointTarget(snapshot, pick.pickedNode, anchorNode) -> pick.pickedNode
                pick.clickableAncestor != null &&
                    (anchorNode == null || pick.clickableAncestor.id != anchorNode.id) &&
                    screenArea > 0.0 &&
                    nodeArea(pick.clickableAncestor.attr) / screenArea <= 0.25 &&
                    isDangerousPointTarget(snapshot, pick.clickableAncestor, anchorNode) ->
                    pick.clickableAncestor
                else -> null
            }
            if (dangerousNode != null) {
                softWarnings.add(
                    PositionSoftWarning(
                        code = "dangerous-cta-at-point",
                        penalty = -40,
                        label = "落点命中危险 CTA 或广告热区",
                        reason = "偏移落点 (${targetPoint.x}, ${targetPoint.y}) 命中疑似下载/领取/跳转或广告热区控件（${describeNodeShort(dangerousNode)}），请微调落点避开广告内容区。",
                    ),
                )
            }
        }
    }

    return PositionGuardrailReport(
        anchor = anchor,
        evaluation = evaluation,
        evaluatedTargetNodeId = evaluatedTargetNodeId,
        hardErrors = hardErrors,
        softWarnings = softWarnings,
    )
}

fun evaluatePositionGuardrails(
    position: GkdPosition,
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode? = null,
    rule: RuleDraft? = null,
    group: AppRuleGroupDraft? = null,
): PositionGuardrailReport = evaluatePositionGuardrails(
    position = position,
    snapshot = snapshot,
    anchorNode = anchorNode,
    rule = rule?.let(PositionRuleContext::fromRuleDraft),
    group = group?.let(PositionRuleContext::fromGroupDraft),
)

private fun formatPercent1(absRatio: Double): String {
    val pct = absRatio * 100.0
    if (!pct.isFinite() || pct == 0.0) return "0%"
    val scaled = BigDecimal(pct).setScale(1, RoundingMode.HALF_UP)
    val normalized = scaled.stripTrailingZeros()
    if (normalized.compareTo(BigDecimal.ZERO) == 0) return "0%"
    return "${normalized.toPlainString()}%"
}

private fun syntheticPositionEnv(anchor: ClickPositionAnchor): SwipeCoordinateEnv {
    return if (anchor == ClickPositionAnchor.NODE) {
        SwipeCoordinateEnv(
            left = 0.0,
            top = 0.0,
            right = 1000.0,
            bottom = 1000.0,
            width = 1000.0,
            height = 1000.0,
            screenWidth = 1000.0,
            screenHeight = 1000.0,
            random = 0.5,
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
            random = 0.5,
        )
    }
}

fun formatPositionSummary(
    position: GkdPosition,
    snapshot: NormalizedSnapshot? = null,
    anchorNode: NormalizedSnapshotNode? = null,
): String {
    val anchor = detectPositionAnchor(position)
    if (anchor == ClickPositionAnchor.CUSTOM) {
        return "自定义表达式"
    }

    if (anchor == ClickPositionAnchor.SCREEN) {
        val xRaw = position.x ?: return "自定义表达式"
        val yRaw = position.y ?: return "自定义表达式"
        val hasRealScreen = snapshot != null && snapshot.screenWidth > 0 && snapshot.screenHeight > 0
        val env = if (hasRealScreen) {
            buildSnapshotCoordinateEnv(snapshot!!, anchorNode)
        } else {
            syntheticPositionEnv(ClickPositionAnchor.SCREEN)
        }
        val evalX = evaluateGkdCoordinateExpression(xRaw, env)
        val evalY = evaluateGkdCoordinateExpression(yRaw, env)
        if (!evalX.ok || !evalY.ok || evalX.value == null || evalY.value == null) {
            return "自定义表达式"
        }

        fun formatScreenAxis(raw: GkdCoordValue, value: Double, dim: Double): String {
            if (!hasRealScreen && isPlainNumberCoord(raw)) {
                return "${Math.round(value)}px"
            }
            val ratio = value / dim
            val prefix = if (ratio < 0.0) "-" else ""
            return "$prefix${formatPercent1(abs(ratio))}"
        }

        val xText = formatScreenAxis(xRaw, evalX.value, env.screenWidth)
        val yText = formatScreenAxis(yRaw, evalY.value, env.screenHeight)
        return "按屏幕 · $xText, $yText"
    }

    val hKey = if (position.left != null) "left" else "right"
    val vKey = if (position.top != null) "top" else "bottom"
    val hRaw = position.value(hKey) ?: return "自定义表达式"
    val vRaw = position.value(vKey) ?: return "自定义表达式"

    val hasRealAnchor = anchorNode != null && anchorNode.attr.width > 0 && anchorNode.attr.height > 0
    val env = when {
        snapshot != null && hasRealAnchor -> buildSnapshotCoordinateEnv(snapshot, anchorNode)
        hasRealAnchor -> SwipeCoordinateEnv(
            left = anchorNode!!.attr.left.toDouble(),
            top = anchorNode.attr.top.toDouble(),
            right = anchorNode.attr.right.toDouble(),
            bottom = anchorNode.attr.bottom.toDouble(),
            width = anchorNode.attr.width.toDouble(),
            height = anchorNode.attr.height.toDouble(),
            screenWidth = 1000.0,
            screenHeight = 1000.0,
            random = 0.5,
        )
        else -> syntheticPositionEnv(ClickPositionAnchor.NODE)
    }

    val evalH = evaluateGkdCoordinateExpression(hRaw, env)
    val evalV = evaluateGkdCoordinateExpression(vRaw, env)
    if (!evalH.ok || !evalV.ok || evalH.value == null || evalV.value == null) {
        return "自定义表达式"
    }

    fun formatNodeAxis(
        key: String,
        raw: GkdCoordValue,
        value: Double,
        axisSpan: Double,
        denom: Double,
    ): String {
        val insideLabel = when (key) {
            "left" -> "左"
            "right" -> "右"
            "top" -> "上"
            else -> "下"
        }
        val nearOutLabel = when (key) {
            "left" -> "左外"
            "right" -> "右外"
            "top" -> "上外"
            else -> "下外"
        }
        val farOutLabel = when (key) {
            "left" -> "右外"
            "right" -> "左外"
            "top" -> "下外"
            else -> "上外"
        }

        if (!hasRealAnchor && isPlainNumberCoord(raw)) {
            return if (value < 0.0) {
                "$nearOutLabel ${Math.round(abs(value))}px"
            } else {
                "$insideLabel ${Math.round(value)}px"
            }
        }
        if (value < 0.0) {
            return "$nearOutLabel ${formatPercent1(abs(value) / denom)}"
        }
        if (value > axisSpan) {
            return "$farOutLabel ${formatPercent1((value - axisSpan) / denom)}"
        }
        return "$insideLabel ${formatPercent1(value / denom)}"
    }

    val hDenom = env.width
    val vDenom = if (exprReferencesWidthOnly(vRaw)) env.width else env.height
    val hText = formatNodeAxis(hKey, hRaw, evalH.value, env.width, hDenom)
    val vText = formatNodeAxis(vKey, vRaw, evalV.value, env.height, vDenom)
    return "按节点 · $hText, $vText"
}

fun collectAppDraftPositionHardErrors(
    app: AppRuleDraft,
    snapshot: NormalizedSnapshot? = null,
    anchorNode: NormalizedSnapshotNode? = null,
): List<String> = collectAppDraftPositionHardErrors(
    app = app.toJsonObject(),
    snapshot = snapshot,
    anchorNode = anchorNode,
)

fun collectAppDraftPositionHardErrors(
    app: JsonElement,
    snapshot: NormalizedSnapshot? = null,
    anchorNode: NormalizedSnapshotNode? = null,
): List<String> {
    val appObject = app as? JsonObject ?: return emptyList()
    val groups = appObject["groups"] as? JsonArray ?: return emptyList()

    var hasPosition = false
    for (groupElement in groups) {
        val group = groupElement as? JsonObject ?: continue
        if (group.containsKey("position")) {
            hasPosition = true
            break
        }
        val rules = group["rules"] as? JsonArray ?: continue
        for (ruleElement in rules) {
            val rule = ruleElement as? JsonObject ?: continue
            if (rule.containsKey("position")) {
                hasPosition = true
                break
            }
        }
        if (hasPosition) break
    }
    if (!hasPosition) return emptyList()

    val errors = ArrayList<String>()
    fun pushUnique(msg: String) {
        val trimmed = msg.trim()
        if (trimmed.isNotEmpty() && trimmed !in errors) {
            errors.add(trimmed)
        }
    }

    val validation = validateAppRuleDraftJson(app, strict = true)
    if (!validation.valid) {
        for (item in validation.issues) {
            pushUnique("${item.path}: ${item.message}")
        }
    }

    if (snapshot != null) {
        for (groupElement in groups) {
            val group = groupElement as? JsonObject ?: continue
            val rules = group["rules"] as? JsonArray ?: continue
            val groupContext = PositionRuleContext.fromJsonObject(group)
            for (ruleElement in rules) {
                val rule = ruleElement as? JsonObject ?: continue
                val posElement = rule["position"] as? JsonObject ?: continue
                val position = GkdPosition.fromJsonObject(posElement)
                val report = evaluatePositionGuardrails(
                    position = position,
                    snapshot = snapshot,
                    anchorNode = anchorNode,
                    rule = PositionRuleContext.fromJsonObject(rule),
                    group = groupContext,
                )
                for (err in report.hardErrors) {
                    pushUnique(err)
                }
            }
        }
    }

    return errors
}

private fun JsonElement?.asPositionStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content
}

private fun JsonElement?.asPositionStringListOrNull(): List<String>? {
    val value = this ?: return null
    val single = value.asPositionStringOrNull()
    if (single != null) return listOf(single)
    if (value is JsonArray) {
        val out = ArrayList<String>(value.size)
        for (item in value) {
            val text = item.asPositionStringOrNull() ?: return null
            out.add(text)
        }
        return out
    }
    return null
}

private fun JsonElement?.asPositionLongOrNull(): Long? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    val number = primitive.content.toDoubleOrNull() ?: return null
    if (!number.isFinite()) return null
    return number.toLong()
}
