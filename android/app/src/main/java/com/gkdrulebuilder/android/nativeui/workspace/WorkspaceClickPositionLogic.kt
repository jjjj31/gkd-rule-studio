package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.ai.AiRuleCandidate
import com.gkdrulebuilder.android.domain.ai.analyzeRuleClickPosition
import com.gkdrulebuilder.android.domain.ai.candidateHasPositionRule
import com.gkdrulebuilder.android.domain.ai.overrideAiCandidatePosition
import com.gkdrulebuilder.android.domain.ai.restoreAiCandidatePosition
import com.gkdrulebuilder.android.domain.core.NodePickResult
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.nodeArea
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.ClickPositionAnchor
import com.gkdrulebuilder.android.domain.rules.ClickPositionDraftConfig
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdPositionEvaluation
import com.gkdrulebuilder.android.domain.rules.PositionDraftTransitionResult
import com.gkdrulebuilder.android.domain.rules.PositionPixelPoint
import com.gkdrulebuilder.android.domain.rules.PositionRuleContext
import com.gkdrulebuilder.android.domain.rules.PositionSoftWarning
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.SelectorCandidate
import com.gkdrulebuilder.android.domain.rules.collectAppDraftPositionHardErrors
import com.gkdrulebuilder.android.domain.rules.detectPositionAnchor
import com.gkdrulebuilder.android.domain.rules.evaluatePositionGuardrails
import com.gkdrulebuilder.android.domain.rules.formatPositionSummary
import com.gkdrulebuilder.android.domain.rules.formatScaledExpression
import com.gkdrulebuilder.android.domain.rules.isClickPositionEnabled
import com.gkdrulebuilder.android.domain.rules.parseActivityIdsSetting
import com.gkdrulebuilder.android.domain.rules.pixelToAdaptivePosition
import com.gkdrulebuilder.android.domain.rules.reanchorPositionDraft
import com.gkdrulebuilder.android.domain.rules.resolvePositionDraft
import com.gkdrulebuilder.android.domain.rules.switchPositionDraftAnchor
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateEnv
import com.gkdrulebuilder.android.domain.swipe.SwipeScreenSize
import com.gkdrulebuilder.android.domain.swipe.SwipeTriggerBounds
import com.gkdrulebuilder.android.domain.swipe.buildCoordinateEnv
import com.gkdrulebuilder.android.domain.swipe.collectAppDraftSwipeHardErrors
import com.gkdrulebuilder.android.domain.swipe.evaluateGkdPosition
import com.gkdrulebuilder.android.domain.swipe.validateGkdCoordinateExpression
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

const val LARGE_CONTAINER_AREA_RATIO_THRESHOLD = 0.35
private val RANDOM_VAR_PATTERN = Regex("""\brandom\b""")
private val POSITION_HORIZONTAL_KEYS = listOf("left", "right", "x")
private val POSITION_VERTICAL_KEYS = listOf("top", "bottom", "y")

data class ClickPositionAxisKeys(
    val horizontalKey: String,
    val verticalKey: String,
)

data class ClickPositionDraftValidation(
    val fieldErrors: Map<String, String> = emptyMap(),
    val hardErrors: List<String> = emptyList(),
    val softWarnings: List<PositionSoftWarning> = emptyList(),
    val evaluation: GkdPositionEvaluation? = null,
    val position: GkdPosition? = null,
    val anchor: ClickPositionAnchor = ClickPositionAnchor.NODE,
    val isLegacyCustomOrRandom: Boolean = false,
)

data class ClickPositionExportDecision(
    val canExport: Boolean,
    val reason: String? = null,
    val fieldErrors: Map<String, String> = emptyMap(),
    val hardErrors: List<String> = emptyList(),
)

data class AiCandidatePositionPreview(
    val candidateId: String,
    val anchorNode: NormalizedSnapshotNode?,
    val position: GkdPosition,
    val evaluation: GkdPositionEvaluation?,
    val summary: String,
    val deviationTier: String?,
    val deviationText: String?,
    val isOverridden: Boolean,
    val preservesLongClickAction: Boolean = false,
)

data class AiPositionDragPreview(
    val candidateId: String,
    val position: GkdPosition,
    val evaluation: GkdPositionEvaluation,
)

data class CandidateActionHardErrors(
    val swipeErrors: List<String> = emptyList(),
    val positionErrors: List<String> = emptyList(),
) {
    val allErrors: List<String> get() = (swipeErrors + positionErrors).distinct()
}

fun isLargeOrFullscreenContainer(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean {
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    if (screenArea <= 0.0) return false
    val areaRatio = nodeArea(node) / screenArea
    if (areaRatio >= LARGE_CONTAINER_AREA_RATIO_THRESHOLD) return true
    val width = (maxOf(node.attr.left, node.attr.right) - minOf(node.attr.left, node.attr.right))
        .coerceAtLeast(0)
    val height = (maxOf(node.attr.top, node.attr.bottom) - minOf(node.attr.top, node.attr.bottom))
        .coerceAtLeast(0)
    val coversScreen = snapshot.screenWidth > 0 &&
        snapshot.screenHeight > 0 &&
        width >= snapshot.screenWidth * 0.92 &&
        height >= snapshot.screenHeight * 0.85
    return coversScreen
}

fun shouldShowLargeContainerOffsetBanner(
    snapshot: NormalizedSnapshot?,
    pickResult: NodePickResult?,
    actionMode: String,
    isOffsetEnabled: Boolean,
    dismissedNodeId: Int?,
): Boolean {
    if (actionMode != ACTION_MODE_CLICK || isOffsetEnabled) return false
    if (snapshot == null || pickResult == null) return false
    if (dismissedNodeId != null && dismissedNodeId == pickResult.pickedNode.id) return false
    return isLargeOrFullscreenContainer(snapshot, pickResult.pickedNode)
}

fun isClickPositionModeActive(
    actionMode: String,
    ruleSettings: RuleSettings,
): Boolean = actionMode != ACTION_MODE_SWIPE && isClickPositionEnabled(ruleSettings)

fun buildPositionCoordinateEnv(
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode?,
): SwipeCoordinateEnv = buildCoordinateEnv(
    screenSize = SwipeScreenSize(snapshot.screenWidth, snapshot.screenHeight),
    triggerNode = anchorNode?.let {
        val left = minOf(it.attr.left, it.attr.right)
        val right = maxOf(it.attr.left, it.attr.right)
        val top = minOf(it.attr.top, it.attr.bottom)
        val bottom = maxOf(it.attr.top, it.attr.bottom)
        SwipeTriggerBounds(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            width = right - left,
            height = bottom - top,
        )
    },
).copy(random = 0.5)

fun resolvePositionPixelPoint(
    draft: ClickPositionDraftConfig?,
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode?,
): PositionPixelPoint? {
    if (draft == null || draft.position.isEmpty()) return null
    val evaluated = evaluateGkdPosition(
        position = draft.position,
        env = buildPositionCoordinateEnv(snapshot, anchorNode),
    )
    if (!evaluated.ok || evaluated.x == null || evaluated.y == null) return null
    return PositionPixelPoint(x = evaluated.x, y = evaluated.y)
}

fun positionExpressionUsesRandom(position: GkdPosition): Boolean =
    position.entries().any { (_, value) ->
        value is GkdCoordValue.Text && RANDOM_VAR_PATTERN.containsMatchIn(value.value)
    }

fun isLegacyCustomOrRandomPosition(position: GkdPosition): Boolean =
    !position.isEmpty() && (
        detectPositionAnchor(position) == ClickPositionAnchor.CUSTOM ||
            positionExpressionUsesRandom(position)
        )

fun resolveClickPositionAxisKeys(draft: ClickPositionDraftConfig): ClickPositionAxisKeys {
    val position = draft.position
    val horizontalKey = when {
        position.left != null -> "left"
        position.right != null -> "right"
        position.x != null -> "x"
        draft.anchor == ClickPositionAnchor.SCREEN -> "x"
        else -> "left"
    }
    val verticalKey = when {
        position.top != null -> "top"
        position.bottom != null -> "bottom"
        position.y != null -> "y"
        draft.anchor == ClickPositionAnchor.SCREEN -> "y"
        else -> "top"
    }
    return ClickPositionAxisKeys(horizontalKey = horizontalKey, verticalKey = verticalKey)
}

fun clickPositionCoordText(value: GkdCoordValue?): String = when (value) {
    null -> ""
    is GkdCoordValue.Text -> value.value
    is GkdCoordValue.Number -> {
        val number = value.value
        if (number.isFinite() && number == floor(number)) {
            number.toLong().toString()
        } else {
            number.toString()
        }
    }
}

fun enableClickPositionDraft(
    existingDraft: ClickPositionDraftConfig?,
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode?,
    aimPoint: PositionPixelPoint,
): ClickPositionDraftConfig {
    if (existingDraft != null && !existingDraft.position.isEmpty()) {
        return existingDraft.copy(enabled = true)
    }
    val env = buildPositionCoordinateEnv(snapshot, anchorNode)
    val clamped = clampPixelToSnapshotBounds(
        x = aimPoint.x,
        y = aimPoint.y,
        snapshotWidth = snapshot.screenWidth,
        snapshotHeight = snapshot.screenHeight,
    )
    val preferred = pixelToAdaptivePosition(
        point = clamped,
        anchor = ClickPositionAnchor.NODE,
        env = env,
    )
    if (preferred.ok && preferred.position != null && preferred.anchor != null) {
        return ClickPositionDraftConfig(
            enabled = true,
            anchor = preferred.anchor,
            position = preferred.position,
        )
    }
    val screenFallback = pixelToAdaptivePosition(
        point = clamped,
        anchor = ClickPositionAnchor.SCREEN,
        env = env,
    )
    if (screenFallback.ok && screenFallback.position != null && screenFallback.anchor != null) {
        return ClickPositionDraftConfig(
            enabled = true,
            anchor = screenFallback.anchor,
            position = screenFallback.position,
        )
    }
    return ClickPositionDraftConfig(
        enabled = true,
        anchor = ClickPositionAnchor.SCREEN,
        position = GkdPosition(
            x = GkdCoordValue.Text("screenWidth * 0.5"),
            y = GkdCoordValue.Text("screenHeight * 0.5"),
        ),
    )
}

fun disableClickPositionDraft(
    existingDraft: ClickPositionDraftConfig?,
): ClickPositionDraftConfig = (existingDraft ?: ClickPositionDraftConfig()).copy(enabled = false)

fun updateClickPositionFromPixel(
    draft: ClickPositionDraftConfig,
    pixel: PositionPixelPoint,
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode?,
): ClickPositionDraftConfig {
    val env = buildPositionCoordinateEnv(snapshot, anchorNode)
    val clamped = clampPixelToSnapshotBounds(
        x = pixel.x,
        y = pixel.y,
        snapshotWidth = snapshot.screenWidth,
        snapshotHeight = snapshot.screenHeight,
    )
    // Dragging/nudging converts legacy CUSTOM/random into standard NODE (or keeps SCREEN).
    val targetAnchor = if (draft.anchor == ClickPositionAnchor.SCREEN) {
        ClickPositionAnchor.SCREEN
    } else {
        ClickPositionAnchor.NODE
    }
    val adapted = pixelToAdaptivePosition(clamped, targetAnchor, env)
    if (adapted.ok && adapted.position != null && adapted.anchor != null) {
        return draft.copy(
            enabled = true,
            anchor = adapted.anchor,
            position = adapted.position,
        )
    }
    val fallback = pixelToAdaptivePosition(clamped, ClickPositionAnchor.SCREEN, env)
    if (fallback.ok && fallback.position != null && fallback.anchor != null) {
        return draft.copy(
            enabled = true,
            anchor = fallback.anchor,
            position = fallback.position,
        )
    }
    return draft
}

fun nudgeClickPositionDraft(
    draft: ClickPositionDraftConfig,
    dx: Int,
    dy: Int,
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode?,
    fallbackPixel: PositionPixelPoint? = null,
): ClickPositionDraftConfig {
    val current = resolvePositionPixelPoint(draft, snapshot, anchorNode)
        ?: fallbackPixel
        ?: PositionPixelPoint(
            x = snapshot.screenWidth / 2.0,
            y = snapshot.screenHeight / 2.0,
        )
    val nextPixel = clampPixelToSnapshotBounds(
        x = current.x + dx.toDouble(),
        y = current.y + dy.toDouble(),
        snapshotWidth = snapshot.screenWidth,
        snapshotHeight = snapshot.screenHeight,
    )
    return updateClickPositionFromPixel(
        draft = draft,
        pixel = nextPixel,
        snapshot = snapshot,
        anchorNode = anchorNode,
    )
}

fun reanchorClickPositionDraft(
    draft: ClickPositionDraftConfig,
    snapshot: NormalizedSnapshot,
    oldAnchorNode: NormalizedSnapshotNode?,
    newAnchorNode: NormalizedSnapshotNode,
    fallbackPixel: PositionPixelPoint? = null,
): PositionDraftTransitionResult {
    val oldEnv = buildPositionCoordinateEnv(snapshot, oldAnchorNode)
    val newEnv = buildPositionCoordinateEnv(snapshot, newAnchorNode)
    return reanchorPositionDraft(
        draft = draft,
        oldEnv = oldEnv,
        newEnv = newEnv,
        fallbackPixel = fallbackPixel,
    )
}

fun switchClickPositionAnchorDraft(
    draft: ClickPositionDraftConfig,
    nextAnchor: ClickPositionAnchor,
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode?,
    fallbackPixel: PositionPixelPoint? = null,
): PositionDraftTransitionResult {
    val env = buildPositionCoordinateEnv(snapshot, anchorNode)
    return switchPositionDraftAnchor(
        draft = draft,
        nextAnchor = nextAnchor,
        env = env,
        fallbackPixel = fallbackPixel,
    )
}

fun updateClickPositionAxisExpression(
    draft: ClickPositionDraftConfig,
    axis: String,
    key: String,
    value: String,
): ClickPositionDraftConfig {
    val prev = draft.position
    val coord = GkdCoordValue.Text(value)
    val nextPosition = if (axis == "horizontal") {
        GkdPosition(
            left = if (key == "left") coord else null,
            right = if (key == "right") coord else null,
            x = if (key == "x") coord else null,
            top = prev.top,
            bottom = prev.bottom,
            y = prev.y,
        )
    } else {
        GkdPosition(
            left = prev.left,
            right = prev.right,
            x = prev.x,
            top = if (key == "top") coord else null,
            bottom = if (key == "bottom") coord else null,
            y = if (key == "y") coord else null,
        )
    }
    val nextAnchor = detectPositionAnchor(nextPosition)
    return draft.copy(
        anchor = nextAnchor,
        position = nextPosition,
    )
}

fun switchClickPositionAxisKey(
    draft: ClickPositionDraftConfig,
    axis: String,
    newKey: String,
    snapshot: NormalizedSnapshot?,
    anchorNode: NormalizedSnapshotNode?,
): ClickPositionDraftConfig {
    val axisKeys = resolveClickPositionAxisKeys(draft)
    val currentKey = if (axis == "horizontal") axisKeys.horizontalKey else axisKeys.verticalKey
    if (currentKey == newKey) return draft

    val currentText = clickPositionCoordText(draft.position.value(currentKey))
    val nextExprText = if (snapshot != null) {
        val evaluated = resolvePositionPixelPoint(draft, snapshot, anchorNode)
        if (evaluated != null) {
            val env = buildPositionCoordinateEnv(snapshot, anchorNode)
            computeSingleAxisExpression(
                key = newKey,
                pixel = evaluated,
                env = env,
            ) ?: currentText
        } else {
            currentText
        }
    } else {
        currentText
    }
    return updateClickPositionAxisExpression(
        draft = draft,
        axis = axis,
        key = newKey,
        value = nextExprText,
    )
}

private fun computeSingleAxisExpression(
    key: String,
    pixel: PositionPixelPoint,
    env: SwipeCoordinateEnv,
): String? = when (key) {
    "x" -> if (env.screenWidth > 0.0) {
        formatScaledExpression("screenWidth", pixel.x / env.screenWidth)
    } else {
        null
    }

    "y" -> if (env.screenHeight > 0.0) {
        formatScaledExpression("screenHeight", pixel.y / env.screenHeight)
    } else {
        null
    }

    "left" -> if (env.width > 0.0) {
        formatScaledExpression("width", (pixel.x - env.left) / env.width)
    } else {
        null
    }

    "right" -> if (env.width > 0.0) {
        formatScaledExpression("width", (env.right - pixel.x) / env.width)
    } else {
        null
    }

    "top" -> if (env.height > 0.0) {
        formatScaledExpression("height", (pixel.y - env.top) / env.height)
    } else {
        null
    }

    "bottom" -> if (env.height > 0.0) {
        formatScaledExpression("height", (env.bottom - pixel.y) / env.height)
    } else {
        null
    }

    else -> null
}

fun buildPositionRuleContext(
    ruleSettings: RuleSettings,
    candidate: SelectorCandidate?,
): PositionRuleContext {
    val configuredActivityIds = parseActivityIdsSetting(ruleSettings.activityIds)
    val activityIds = configuredActivityIds.ifEmpty {
        candidate?.actionPlan?.activityIds?.asList()
            ?: candidate?.rule?.activityIds?.asList()
            ?: emptyList()
    }
    val effectiveAction = when {
        ruleSettings.action == "longClickCenter" ||
            candidate?.rule?.action == "longClickCenter" -> "longClickCenter"

        isClickPositionEnabled(ruleSettings) -> "clickCenter"
        else -> ruleSettings.action ?: candidate?.rule?.action
    }
    return PositionRuleContext(
        action = effectiveAction,
        hasSwipeArg = false,
        activityIds = activityIds.takeIf { it.isNotEmpty() },
        matchTime = ruleSettings.matchTime?.toLong()
            ?: candidate?.actionPlan?.matchTime?.toLong()
            ?: candidate?.rule?.matchTime?.toLong(),
        actionMaximum = ruleSettings.actionMaximum?.toLong()
            ?: candidate?.actionPlan?.actionMaximum?.toLong()
            ?: candidate?.rule?.actionMaximum?.toLong(),
        actionCd = ruleSettings.actionCd?.toLong()
            ?: candidate?.actionPlan?.actionCd?.toLong()
            ?: candidate?.rule?.actionCd?.toLong(),
        matches = candidate?.rule?.matches.orEmpty(),
        anyMatches = candidate?.rule?.anyMatches.orEmpty(),
    )
}

fun validateClickPositionDraft(
    draft: ClickPositionDraftConfig?,
    snapshot: NormalizedSnapshot?,
    anchorNode: NormalizedSnapshotNode?,
    ruleContext: PositionRuleContext? = null,
): ClickPositionDraftValidation {
    if (draft == null) {
        return ClickPositionDraftValidation(
            hardErrors = listOf("缺少点击偏移草稿，请先在画布上选定偏移落点"),
        )
    }
    val axisKeys = resolveClickPositionAxisKeys(draft)
    val fieldErrors = LinkedHashMap<String, String>()
    val hardErrors = ArrayList<String>()

    fun validateAxis(axis: String, key: String, label: String) {
        val raw = draft.position.value(key)
        if (raw == null || (raw is GkdCoordValue.Text && raw.value.trim().isEmpty())) {
            val msg = "请填写${label}表达式（例如 ${if (key == "x") "screenWidth * 0.5" else if (key == "y") "screenHeight * 0.5" else if (axis == "horizontal") "width * 0.5" else "height * 0.5"}）"
            fieldErrors[axis] = msg
            hardErrors.add("${label}（$key）：$msg")
            return
        }
        val compiled = validateGkdCoordinateExpression(raw)
        if (!compiled.ok) {
            val reason = compiled.error?.takeIf { it.isNotBlank() } ?: "语法不合法"
            val msg = "$reason；请仅使用 left/top/right/bottom/width/height/screenWidth/screenHeight/random 与 + - * / % 四则运算"
            fieldErrors[axis] = msg
            hardErrors.add("${label}（$key）：$reason")
        }
    }

    validateAxis("horizontal", axisKeys.horizontalKey, "水平坐标")
    validateAxis("vertical", axisKeys.verticalKey, "垂直坐标")

    val resolved = resolvePositionDraft(draft)
    if (!resolved.ok || resolved.position == null) {
        for ((key, message) in resolved.errors) {
            val axis = when (key) {
                in POSITION_HORIZONTAL_KEYS -> "horizontal"
                in POSITION_VERTICAL_KEYS -> "vertical"
                else -> null
            }
            if (axis != null && axis !in fieldErrors) {
                fieldErrors[axis] = message
            }
            val text = "$key：$message"
            if (text !in hardErrors) hardErrors.add(text)
        }
        return ClickPositionDraftValidation(
            fieldErrors = fieldErrors,
            hardErrors = hardErrors.distinct(),
            anchor = draft.anchor,
            isLegacyCustomOrRandom = isLegacyCustomOrRandomPosition(draft.position),
        )
    }

    val position = resolved.position
    val detectedAnchor = detectPositionAnchor(position)
    if (snapshot == null) {
        return ClickPositionDraftValidation(
            fieldErrors = fieldErrors,
            hardErrors = hardErrors.distinct(),
            position = position,
            anchor = detectedAnchor,
            isLegacyCustomOrRandom = isLegacyCustomOrRandomPosition(position),
        )
    }

    val report = evaluatePositionGuardrails(
        position = position,
        snapshot = snapshot,
        anchorNode = anchorNode,
        rule = ruleContext,
    )
    val eval = report.evaluation
    if (eval == null) {
        val reason = report.hardErrors.firstOrNull() ?: "坐标无法求值（可能除数为 0），请检查锚点尺寸或改用按屏幕定位"
        val rawEval = evaluateGkdPosition(position, buildPositionCoordinateEnv(snapshot, anchorNode))
        val failingAxis = when (rawEval.field) {
            in POSITION_VERTICAL_KEYS -> "vertical"
            in POSITION_HORIZONTAL_KEYS -> "horizontal"
            else -> "horizontal"
        }
        if (failingAxis !in fieldErrors) {
            fieldErrors[failingAxis] = reason
        }
        hardErrors.addAll(report.hardErrors)
    } else if (!eval.inBounds) {
        if (eval.x < 0.0 || eval.x > snapshot.screenWidth.toDouble()) {
            fieldErrors["horizontal"] =
                "计算结果 X=${eval.x.roundToInt()} 超出屏幕 [0, ${snapshot.screenWidth}]，请调小偏移量或改选锚点"
        }
        if (eval.y < 0.0 || eval.y > snapshot.screenHeight.toDouble()) {
            fieldErrors["vertical"] =
                "计算结果 Y=${eval.y.roundToInt()} 超出屏幕 [0, ${snapshot.screenHeight}]，请调小偏移量或改选锚点"
        }
        hardErrors.addAll(report.hardErrors)
    } else {
        hardErrors.addAll(report.hardErrors)
    }

    return ClickPositionDraftValidation(
        fieldErrors = fieldErrors,
        hardErrors = hardErrors.distinct(),
        softWarnings = report.softWarnings,
        evaluation = eval,
        position = position,
        anchor = detectedAnchor,
        isLegacyCustomOrRandom = isLegacyCustomOrRandomPosition(position),
    )
}

fun evaluateClickPositionExportGate(
    draft: ClickPositionDraftConfig?,
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode?,
    appDraft: AppRuleDraft?,
    ruleContext: PositionRuleContext? = null,
    isPositionEnabled: Boolean = true,
): ClickPositionExportDecision {
    if (!isPositionEnabled) return ClickPositionExportDecision(canExport = true)
    val validation = validateClickPositionDraft(
        draft = draft,
        snapshot = snapshot,
        anchorNode = anchorNode,
        ruleContext = ruleContext,
    )
    if (validation.hardErrors.isNotEmpty()) {
        return ClickPositionExportDecision(
            canExport = false,
            reason = validation.hardErrors.first(),
            fieldErrors = validation.fieldErrors,
            hardErrors = validation.hardErrors,
        )
    }
    if (appDraft != null) {
        val appErrors = collectAppDraftPositionHardErrors(
            app = appDraft.toJsonObject(),
            snapshot = snapshot,
            anchorNode = anchorNode,
        )
        if (appErrors.isNotEmpty()) {
            return ClickPositionExportDecision(
                canExport = false,
                reason = appErrors.first(),
                fieldErrors = validation.fieldErrors,
                hardErrors = (validation.hardErrors + appErrors).distinct(),
            )
        }
    }
    return ClickPositionExportDecision(
        canExport = true,
        fieldErrors = validation.fieldErrors,
        hardErrors = validation.hardErrors,
    )
}

fun positionHardErrorsFor(
    appDraft: AppRuleDraft,
    snapshot: NormalizedSnapshot?,
    anchorNode: NormalizedSnapshotNode?,
): List<String> = collectAppDraftPositionHardErrors(
    app = appDraft.toJsonObject(),
    snapshot = snapshot,
    anchorNode = anchorNode,
)

fun collectCandidateActionHardErrors(
    result: WorkspaceAiCandidateResult,
    snapshot: NormalizedSnapshot?,
    fallbackNode: NormalizedSnapshotNode?,
): CandidateActionHardErrors {
    val appDraft = result.candidate.app
    val appJson = appDraft.toJsonObject()
    val candidateFallbackAnchor = snapshot?.let { snap ->
        result.hitNodeIds.firstOrNull()?.let(snap.nodeById::get)
    } ?: fallbackNode

    val swipeErrors = collectAppDraftSwipeHardErrors(
        app = appJson,
        screenSize = snapshot?.let(::swipeScreenSize),
        triggerBounds = swipeTriggerBounds(candidateFallbackAnchor),
    )

    val positionErrors = ArrayList<String>()
    fun pushPositionError(message: String) {
        val trimmed = message.trim()
        if (trimmed.isNotEmpty() && trimmed !in positionErrors) {
            positionErrors.add(trimmed)
        }
    }

    for (err in collectAppDraftPositionHardErrors(app = appJson, snapshot = null, anchorNode = null)) {
        pushPositionError(err)
    }

    if (snapshot != null) {
        val perRuleAnchor = LinkedHashMap<Pair<Int, Int>, NormalizedSnapshotNode>()
        result.verification?.rules?.forEach { ruleVer ->
            val hit = ruleVer.hitNodeIds.firstOrNull()?.let(snapshot.nodeById::get)
            if (hit != null) {
                perRuleAnchor[ruleVer.groupIndex to ruleVer.ruleIndex] = hit
            }
        }
        appDraft.groups.forEachIndexed { gIdx, group ->
            group.rules.forEachIndexed { rIdx, rule ->
                val position = rule.position ?: return@forEachIndexed
                val ruleAnchor = perRuleAnchor[gIdx to rIdx] ?: candidateFallbackAnchor
                val report = evaluatePositionGuardrails(
                    position = position,
                    snapshot = snapshot,
                    anchorNode = ruleAnchor,
                    rule = rule,
                    group = group,
                )
                for (err in report.hardErrors) {
                    pushPositionError(err)
                }
            }
        }
    }

    return CandidateActionHardErrors(
        swipeErrors = swipeErrors.distinct(),
        positionErrors = positionErrors,
    )
}

fun resolveAiCandidatePositionPreview(
    snapshot: NormalizedSnapshot?,
    result: WorkspaceAiCandidateResult?,
    fallbackAnchorNode: NormalizedSnapshotNode?,
    desiredOffsetPoint: PositionPixelPoint?,
): AiCandidatePositionPreview? {
    if (snapshot == null || result == null) return null
    val candidate = result.candidate
    if (!candidateHasPositionRule(candidate)) return null

    var targetGroupIndex = -1
    var targetRuleIndex = -1
    var targetGroup: com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft? = null
    var targetRule: com.gkdrulebuilder.android.domain.rules.RuleDraft? = null
    var targetPosition: GkdPosition? = null
    outer@ for ((gIdx, group) in candidate.app.groups.withIndex()) {
        for ((rIdx, rule) in group.rules.withIndex()) {
            val pos = rule.position ?: group.position
            if (pos != null && !pos.isEmpty()) {
                targetGroupIndex = gIdx
                targetRuleIndex = rIdx
                targetGroup = group
                targetRule = rule
                targetPosition = pos
                break@outer
            }
        }
    }
    val group = targetGroup ?: return null
    val rule = targetRule ?: return null
    val position = targetPosition ?: return null

    val matchedRuleHitIds = result.verification?.rules
        ?.firstOrNull { it.groupIndex == targetGroupIndex && it.ruleIndex == targetRuleIndex }
        ?.hitNodeIds
        ?.takeIf { it.isNotEmpty() }
        ?: result.hitNodeIds
    val matchedAnchorNodes = matchedRuleHitIds.mapNotNull { snapshot.nodeById[it] }
    val anchorNode = matchedAnchorNodes.firstOrNull() ?: fallbackAnchorNode
    val analysis = analyzeRuleClickPosition(
        snapshot = snapshot,
        group = group,
        rule = rule,
        hitNodes = if (matchedAnchorNodes.isNotEmpty()) matchedAnchorNodes else listOfNotNull(anchorNode),
        options = com.gkdrulebuilder.android.domain.ai.AiCandidateVerificationOptions(
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = true,
        ),
    )
    val eval = analysis.report?.evaluation ?: run {
        val raw = evaluateGkdPosition(position, buildPositionCoordinateEnv(snapshot, anchorNode))
        if (raw.ok && raw.x != null && raw.y != null && raw.inBounds != null) {
            GkdPositionEvaluation(x = raw.x, y = raw.y, inBounds = raw.inBounds)
        } else {
            null
        }
    }
    val deviation = analysis.targetDeviation
    val deviationText = when (deviation?.tier) {
        "exact" -> "落点精准（偏差 ${deviation.distPx.roundToInt()}px ≤ 4%）"
        "soft_drift" -> "轻微偏移 ${deviation.distPx.roundToInt()}px（4%–8%，可在画布微调）"
        "wrong_position" -> "偏差过大 ${deviation.distPx.roundToInt()}px（> 8%，建议在画布微调）"
        else -> null
    }
    val isOverridden = candidate.originalPosition != null &&
        candidate.originalPosition != position
    val preservesLongClickAction = rule.action == "longClickCenter" ||
        (rule.action == null && group.action == "longClickCenter")

    return AiCandidatePositionPreview(
        candidateId = candidate.id,
        anchorNode = anchorNode,
        position = position,
        evaluation = eval,
        summary = formatPositionSummary(position, snapshot, anchorNode),
        deviationTier = deviation?.tier,
        deviationText = deviationText,
        isOverridden = isOverridden,
        preservesLongClickAction = preservesLongClickAction,
    )
}

fun applyAiCandidatePositionOverride(
    results: List<WorkspaceAiCandidateResult>,
    candidateId: String,
    nextPosition: GkdPosition,
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode?,
    allowActionDelay: Boolean = false,
    desiredOffsetPoint: PositionPixelPoint? = null,
    isClickPositionMode: Boolean = true,
): List<WorkspaceAiCandidateResult> {
    if (results.none { it.candidate.id == candidateId }) return results
    val updatedCandidates = results.map { item ->
        if (item.candidate.id == candidateId) {
            overrideAiCandidatePosition(item.candidate, nextPosition)
        } else {
            item.candidate
        }
    }
    return reverifyWorkspaceAiResultsPreservingOrder(
        previousResults = results,
        updatedCandidates = updatedCandidates,
        snapshot = snapshot,
        pickedNode = pickedNode,
        allowActionDelay = allowActionDelay,
        desiredOffsetPoint = desiredOffsetPoint,
        isClickPositionMode = isClickPositionMode,
    )
}

fun restoreAiCandidatePositionOverride(
    results: List<WorkspaceAiCandidateResult>,
    candidateId: String,
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode?,
    allowActionDelay: Boolean = false,
    desiredOffsetPoint: PositionPixelPoint? = null,
    isClickPositionMode: Boolean = true,
): List<WorkspaceAiCandidateResult> {
    if (results.none { it.candidate.id == candidateId }) return results
    val updatedCandidates = results.map { item ->
        if (item.candidate.id == candidateId) {
            restoreAiCandidatePosition(item.candidate)
        } else {
            item.candidate
        }
    }
    return reverifyWorkspaceAiResultsPreservingOrder(
        previousResults = results,
        updatedCandidates = updatedCandidates,
        snapshot = snapshot,
        pickedNode = pickedNode,
        allowActionDelay = allowActionDelay,
        desiredOffsetPoint = desiredOffsetPoint,
        isClickPositionMode = isClickPositionMode,
    )
}

private fun reverifyWorkspaceAiResultsPreservingOrder(
    previousResults: List<WorkspaceAiCandidateResult>,
    updatedCandidates: List<AiRuleCandidate>,
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode?,
    allowActionDelay: Boolean,
    desiredOffsetPoint: PositionPixelPoint?,
    isClickPositionMode: Boolean,
): List<WorkspaceAiCandidateResult> {
    val repairMeta = previousResults.associate { item ->
        item.candidate.id to (item.repaired to item.repairChanges)
    }
    val analyzed = WorkspaceAiCandidateAnalyzer.analyzePreparedCandidates(
        snapshot = snapshot,
        pickedNode = pickedNode,
        candidates = updatedCandidates,
        allowActionDelay = allowActionDelay,
        desiredOffsetPoint = desiredOffsetPoint,
        isClickPositionMode = isClickPositionMode,
        repairMetadata = repairMeta,
    )
    val byId = analyzed.results.associateBy { it.candidate.id }
    // Preserve card order while user tweaks in place so selected card never jumps under their finger.
    return previousResults.map { prev -> byId[prev.candidate.id] ?: prev }
}
