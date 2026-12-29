package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.core.NodePickResult
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.nodeLabel
import com.gkdrulebuilder.android.domain.flow.FlowDraftInput
import com.gkdrulebuilder.android.domain.flow.FlowStepActionKind
import com.gkdrulebuilder.android.domain.flow.FlowStepInput
import com.gkdrulebuilder.android.domain.flow.collectFlowDraftHardErrors
import com.gkdrulebuilder.android.domain.flow.createFlowAppRuleDraft
import com.gkdrulebuilder.android.domain.flow.stringifyFlowRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.DEFAULT_RULE_SETTINGS
import com.gkdrulebuilder.android.domain.rules.DEFAULT_SWIPE_PRESET_ID
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.RuleSettingsPreset
import com.gkdrulebuilder.android.domain.rules.SelectorCandidate
import com.gkdrulebuilder.android.domain.rules.SwipeDraftConfig as RuleSwipeDraftConfig
import com.gkdrulebuilder.android.domain.rules.generateRegionSelectorCandidates
import com.gkdrulebuilder.android.domain.rules.getRuleSettingsPresetsForMode
import com.gkdrulebuilder.android.domain.rules.isClickPositionEnabled
import com.gkdrulebuilder.android.domain.rules.parseActivityIdsSetting
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue as SwipeCoordValue
import com.gkdrulebuilder.android.domain.swipe.GkdPosition as SwipePosition
import com.gkdrulebuilder.android.domain.swipe.GkdSwipeArg as SwipeArg
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateAnchor
import com.gkdrulebuilder.android.domain.swipe.SwipeDirectionPreset
import com.gkdrulebuilder.android.domain.swipe.SwipeDraftConfig
import com.gkdrulebuilder.android.domain.swipe.SwipeEvaluationResult
import com.gkdrulebuilder.android.domain.swipe.SwipePixelPoints
import com.gkdrulebuilder.android.domain.swipe.SwipeRuleContext
import com.gkdrulebuilder.android.domain.swipe.SwipeScreenSize
import com.gkdrulebuilder.android.domain.swipe.SwipeSoftWarning
import com.gkdrulebuilder.android.domain.swipe.SwipeTriggerBounds
import com.gkdrulebuilder.android.domain.swipe.buildCoordinateEnv
import com.gkdrulebuilder.android.domain.swipe.buildPresetSwipeDraft
import com.gkdrulebuilder.android.domain.swipe.collectAppDraftSwipeHardErrors
import com.gkdrulebuilder.android.domain.swipe.detectSwipeAnchor
import com.gkdrulebuilder.android.domain.swipe.evaluateGkdSwipeArg
import com.gkdrulebuilder.android.domain.swipe.evaluateSwipeGuardrails
import com.gkdrulebuilder.android.domain.swipe.pixelsToSwipeArg
import com.gkdrulebuilder.android.domain.swipe.resolveSwipeDraftToArg
import com.gkdrulebuilder.android.domain.swipe.validateGkdCoordinateExpression

const val MAX_EXTRA_FEATURE_NODES = 4
const val ACTION_MODE_CLICK = "click"
const val ACTION_MODE_SWIPE = "swipe"
const val FLOW_DEFAULT_NAME = "多步骤规则"
const val FLOW_DEFAULT_SCENARIO_ID = "function"
const val FLOW_STEP_DELAY_NOTE = "步骤间延迟只作为 prompt 上下文，不保证强流程顺序。"

private const val SWIPE_MAX_SAFE_INTEGER = 9_007_199_254_740_991L
private val HORIZONTAL_KEYS = listOf("left", "right", "x")
private val VERTICAL_KEYS = listOf("top", "bottom", "y")

fun defaultSwipeDraft(): SwipeDraftConfig = buildPresetSwipeDraft(
    direction = SwipeDirectionPreset.UP,
    anchor = SwipeCoordinateAnchor.SCREEN,
    duration = 280L,
)

enum class ExtraFeatureRejectReason {
    SAME_AS_PRIMARY,
    DUPLICATE,
    LIMIT_REACHED,
}

data class ExtraFeatureMutation(
    val ids: List<Int>,
    val accepted: Boolean,
    val reason: ExtraFeatureRejectReason? = null,
    val message: String? = null,
)

data class ExtraFeatureChipItem(
    val id: Int,
    val label: String,
)

fun normalizeExtraFeatureNodeIds(
    ids: List<Int>,
    primaryNodeId: Int?,
): List<Int> {
    val result = LinkedHashSet<Int>()
    for (nodeId in ids) {
        if (nodeId == primaryNodeId) continue
        result.add(nodeId)
        if (result.size >= MAX_EXTRA_FEATURE_NODES) break
    }
    return result.toList()
}

fun addExtraFeatureNodeId(
    current: List<Int>,
    primaryNodeId: Int?,
    nodeId: Int,
): ExtraFeatureMutation {
    val normalized = normalizeExtraFeatureNodeIds(current, primaryNodeId)
    if (primaryNodeId != null && nodeId == primaryNodeId) {
        return ExtraFeatureMutation(
            ids = normalized,
            accepted = false,
            reason = ExtraFeatureRejectReason.SAME_AS_PRIMARY,
            message = "这个节点已经是主目标了，请选择页面上另一个特征节点",
        )
    }
    if (nodeId in normalized) {
        return ExtraFeatureMutation(
            ids = normalized,
            accepted = false,
            reason = ExtraFeatureRejectReason.DUPLICATE,
            message = "该节点已经在补充特征列表中",
        )
    }
    if (normalized.size >= MAX_EXTRA_FEATURE_NODES) {
        return ExtraFeatureMutation(
            ids = normalized,
            accepted = false,
            reason = ExtraFeatureRejectReason.LIMIT_REACHED,
            message = "最多添加 $MAX_EXTRA_FEATURE_NODES 个补充特征节点",
        )
    }
    return ExtraFeatureMutation(
        ids = normalized + nodeId,
        accepted = true,
    )
}

fun removeExtraFeatureNodeId(
    current: List<Int>,
    nodeId: Int,
): List<Int> = current.filter { it != nodeId }

fun resolveExtraFeatureNodes(
    snapshot: NormalizedSnapshot,
    ids: List<Int>,
    primaryNodeId: Int?,
): List<NormalizedSnapshotNode> {
    val result = ArrayList<NormalizedSnapshotNode>()
    for (nodeId in normalizeExtraFeatureNodeIds(ids, primaryNodeId)) {
        val node = snapshot.nodeById[nodeId] ?: continue
        result.add(node)
    }
    return result
}

fun buildExtraFeatureChipItems(
    snapshot: NormalizedSnapshot?,
    ids: List<Int>,
    primaryNodeId: Int?,
): List<ExtraFeatureChipItem> {
    if (snapshot == null) return emptyList()
    return resolveExtraFeatureNodes(snapshot, ids, primaryNodeId).map { node ->
        ExtraFeatureChipItem(
            id = node.id,
            label = nodeLabel(node).ifBlank { "节点 #${node.id}" },
        )
    }
}

fun presetMode(preset: RuleSettingsPreset): String =
    if (preset.mode == ACTION_MODE_SWIPE) ACTION_MODE_SWIPE else ACTION_MODE_CLICK

fun normalizeActionMode(mode: String): String =
    if (mode == ACTION_MODE_SWIPE) ACTION_MODE_SWIPE else ACTION_MODE_CLICK

fun presetsForActionMode(mode: String): List<RuleSettingsPreset> =
    getRuleSettingsPresetsForMode(normalizeActionMode(mode))

fun defaultScenePresetForMode(mode: String): RuleSettingsPreset {
    val presets = presetsForActionMode(mode)
    return if (normalizeActionMode(mode) == ACTION_MODE_SWIPE) {
        presets.firstOrNull { it.id == DEFAULT_SWIPE_PRESET_ID } ?: presets.first()
    } else {
        presets.firstOrNull { it.id == "splash" } ?: presets.first()
    }
}

data class ScenarioApplyOutcome(
    val scenarioId: String,
    val ruleSettings: RuleSettings,
    val swipeDraft: SwipeDraftConfig?,
)

fun applyScenarioSettingsForMode(
    preset: RuleSettingsPreset,
    snapshot: NormalizedSnapshot?,
    previousSettings: RuleSettings,
    previousSwipeDraft: SwipeDraftConfig? = null,
    preserveSwipeDraftForSwipePreset: Boolean = false,
): ScenarioApplyOutcome {
    val built = preset.build(snapshot)
    val carriedPositionDraft = previousSettings.positionDraft
    if (presetMode(preset) == ACTION_MODE_SWIPE) {
        val presetDraft = built.swipeDraft?.let(::ruleSwipeDraftToDomain)
            ?: buildPresetSwipeDraft(
                direction = SwipeDirectionPreset.UP,
                anchor = SwipeCoordinateAnchor.SCREEN,
                duration = 280L,
            )
        val selectedDraft = if (preserveSwipeDraftForSwipePreset && previousSwipeDraft != null) {
            previousSwipeDraft
        } else {
            presetDraft
        }
        return ScenarioApplyOutcome(
            scenarioId = preset.id,
            ruleSettings = built.copy(
                swipeDraft = toRuleSwipeDraft(selectedDraft),
                positionDraft = carriedPositionDraft,
            ),
            swipeDraft = selectedDraft,
        )
    }

    val carriedDraft = previousSwipeDraft
        ?: previousSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)
    val carriedRuleDraft = previousSettings.swipeDraft
        ?: carriedDraft?.let(::toRuleSwipeDraft)
    val nextSettings = built.copy(
        swipeDraft = carriedRuleDraft,
        positionDraft = carriedPositionDraft,
    )
    return ScenarioApplyOutcome(
        scenarioId = preset.id,
        ruleSettings = nextSettings,
        swipeDraft = carriedDraft,
    )
}

data class ActionModeSwitchOutcome(
    val actionMode: String,
    val scenarioId: String,
    val ruleSettings: RuleSettings,
    val swipeDraft: SwipeDraftConfig?,
    val lastClickScenarioId: String,
    val lastSwipeScenarioId: String,
)

fun switchActionModeSettings(
    currentMode: String,
    targetMode: String,
    snapshot: NormalizedSnapshot?,
    currentSettings: RuleSettings,
    currentSwipeDraft: SwipeDraftConfig?,
    currentScenarioId: String,
    lastClickScenarioId: String,
    lastSwipeScenarioId: String,
): ActionModeSwitchOutcome {
    val normalizedCurrent = normalizeActionMode(currentMode)
    val normalizedTarget = normalizeActionMode(targetMode)
    if (normalizedCurrent == normalizedTarget) {
        return ActionModeSwitchOutcome(
            actionMode = normalizedCurrent,
            scenarioId = currentScenarioId,
            ruleSettings = currentSettings,
            swipeDraft = currentSwipeDraft,
            lastClickScenarioId = lastClickScenarioId,
            lastSwipeScenarioId = lastSwipeScenarioId,
        )
    }

    val savedClickId = if (normalizedCurrent == ACTION_MODE_CLICK) {
        currentScenarioId.ifBlank { "splash" }
    } else {
        lastClickScenarioId.ifBlank { "splash" }
    }
    val savedSwipeId = if (normalizedCurrent == ACTION_MODE_SWIPE) {
        currentScenarioId.ifBlank { DEFAULT_SWIPE_PRESET_ID }
    } else {
        lastSwipeScenarioId.ifBlank { DEFAULT_SWIPE_PRESET_ID }
    }
    val effectiveDraft = currentSwipeDraft
        ?: currentSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)

    if (normalizedTarget == ACTION_MODE_SWIPE) {
        val presets = presetsForActionMode(ACTION_MODE_SWIPE)
        val preset = presets.firstOrNull { it.id == savedSwipeId }
            ?: presets.firstOrNull { it.id == DEFAULT_SWIPE_PRESET_ID }
            ?: presets.first()
        val built = preset.build(snapshot)
        val selectedDraft = effectiveDraft
            ?: built.swipeDraft?.let(::ruleSwipeDraftToDomain)
            ?: buildPresetSwipeDraft(
                direction = SwipeDirectionPreset.UP,
                anchor = SwipeCoordinateAnchor.SCREEN,
                duration = 280L,
            )
        var nextSettings = built.copy(
            swipeDraft = toRuleSwipeDraft(selectedDraft),
            positionDraft = currentSettings.positionDraft,
        )
        if (snapshot?.activityId.isNullOrBlank() && currentSettings.activityIds.isNotBlank()) {
            nextSettings = nextSettings.copy(activityIds = currentSettings.activityIds)
        }
        return ActionModeSwitchOutcome(
            actionMode = ACTION_MODE_SWIPE,
            scenarioId = preset.id,
            ruleSettings = nextSettings,
            swipeDraft = selectedDraft,
            lastClickScenarioId = savedClickId,
            lastSwipeScenarioId = preset.id,
        )
    }

    val presets = presetsForActionMode(ACTION_MODE_CLICK)
    val preset = presets.firstOrNull { it.id == savedClickId }
        ?: presets.firstOrNull { it.id == "splash" }
        ?: presets.first()
    val built = preset.build(snapshot)
    val carriedRuleDraft = currentSettings.swipeDraft
        ?: effectiveDraft?.let(::toRuleSwipeDraft)
    val nextSettings = built.copy(
        swipeDraft = carriedRuleDraft,
        positionDraft = currentSettings.positionDraft,
    )
    return ActionModeSwitchOutcome(
        actionMode = ACTION_MODE_CLICK,
        scenarioId = preset.id,
        ruleSettings = nextSettings,
        swipeDraft = effectiveDraft,
        lastClickScenarioId = preset.id,
        lastSwipeScenarioId = savedSwipeId,
    )
}

fun toRuleSwipeDraft(draft: SwipeDraftConfig): RuleSwipeDraftConfig = RuleSwipeDraftConfig(
    anchor = draft.anchor.wire,
    direction = draft.direction.wire,
    start = draft.start,
    end = draft.end,
    duration = parseSwipeDraftDuration(draft) ?: 0L,
)

fun ruleSwipeDraftToDomain(draft: RuleSwipeDraftConfig): SwipeDraftConfig = SwipeDraftConfig(
    anchor = SwipeCoordinateAnchor.fromWire(draft.anchor) ?: SwipeCoordinateAnchor.SCREEN,
    direction = SwipeDirectionPreset.fromWire(draft.direction) ?: SwipeDirectionPreset.CUSTOM,
    start = draft.start,
    end = draft.end,
    duration = SwipeCoordValue.Number(draft.duration.toDouble()),
)

data class SwipeAxisKeys(
    val horizontalKey: String,
    val verticalKey: String,
)

fun resolveSwipeAxisKeys(draft: SwipeDraftConfig): SwipeAxisKeys {
    if (draft.anchor == SwipeCoordinateAnchor.SCREEN) {
        return SwipeAxisKeys(horizontalKey = "x", verticalKey = "y")
    }
    if (draft.anchor == SwipeCoordinateAnchor.NODE) {
        return SwipeAxisKeys(horizontalKey = "left", verticalKey = "top")
    }

    fun findKey(
        keys: List<String>,
        fallback: String,
    ): String {
        for (key in keys) {
            if (draft.start.value(key) != null && draft.end.value(key) != null) return key
        }
        for (key in keys) {
            if (draft.start.value(key) != null) return key
        }
        for (key in keys) {
            if (draft.end.value(key) != null) return key
        }
        return fallback
    }

    return SwipeAxisKeys(
        horizontalKey = findKey(HORIZONTAL_KEYS, "x"),
        verticalKey = findKey(VERTICAL_KEYS, "y"),
    )
}

fun parseSwipeDraftDuration(draft: SwipeDraftConfig): Long? {
    return when (val raw = draft.duration) {
        null -> null
        is SwipeCoordValue.Number -> {
            val value = raw.value
            if (
                value.isFinite() &&
                    value > 0.0 &&
                    value == kotlin.math.floor(value) &&
                    value <= SWIPE_MAX_SAFE_INTEGER.toDouble()
            ) {
                value.toLong()
            } else {
                null
            }
        }
        is SwipeCoordValue.Text -> {
            val trimmed = raw.value.trim()
            if (trimmed.isEmpty() || trimmed.any { it !in '0'..'9' }) return null
            val value = trimmed.toLongOrNull() ?: return null
            if (value > 0L && value <= SWIPE_MAX_SAFE_INTEGER) value else null
        }
    }
}

fun swipeCoordText(value: SwipeCoordValue?): String = when (value) {
    null -> ""
    is SwipeCoordValue.Text -> value.value
    is SwipeCoordValue.Number -> {
        val number = value.value
        if (number.isFinite() && number == kotlin.math.floor(number)) {
            number.toLong().toString()
        } else {
            number.toString()
        }
    }
}

fun swipeDurationText(draft: SwipeDraftConfig?): String =
    swipeCoordText(draft?.duration)

fun validateSwipeDraftFields(draft: SwipeDraftConfig): Map<String, String> {
    val errors = LinkedHashMap<String, String>()
    if (parseSwipeDraftDuration(draft) == null) {
        errors["duration"] = "时长必须是正整数（毫秒）"
    }
    val axisKeys = resolveSwipeAxisKeys(draft)

    fun validateExpression(value: SwipeCoordValue?): String? {
        if (value == null) return "请填写坐标表达式"
        val text = value.asStringOrNull()
        if (text != null && text.isBlank()) return "请填写坐标表达式"
        val compiled = validateGkdCoordinateExpression(value)
        if (compiled.ok) return null
        return compiled.error?.takeIf { it.isNotBlank() } ?: "坐标表达式不合法"
    }

    validateExpression(draft.start.value(axisKeys.horizontalKey))?.let {
        errors["startHorizontal"] = it
    }
    validateExpression(draft.start.value(axisKeys.verticalKey))?.let {
        errors["startVertical"] = it
    }
    validateExpression(draft.end.value(axisKeys.horizontalKey))?.let {
        errors["endHorizontal"] = it
    }
    validateExpression(draft.end.value(axisKeys.verticalKey))?.let {
        errors["endVertical"] = it
    }
    return errors
}

fun applySwipeDirectionPreset(
    draft: SwipeDraftConfig,
    direction: SwipeDirectionPreset,
): SwipeDraftConfig {
    val anchor = if (draft.anchor == SwipeCoordinateAnchor.NODE) {
        SwipeCoordinateAnchor.NODE
    } else {
        SwipeCoordinateAnchor.SCREEN
    }
    val duration = parseSwipeDraftDuration(draft) ?: if (anchor == SwipeCoordinateAnchor.SCREEN) {
        280L
    } else {
        200L
    }
    return buildPresetSwipeDraft(
        direction = if (direction == SwipeDirectionPreset.CUSTOM) {
            SwipeDirectionPreset.UP
        } else {
            direction
        },
        anchor = anchor,
        duration = duration,
    )
}

fun setSwipePositionAxis(
    draft: SwipeDraftConfig,
    which: String,
    axis: String,
    value: String,
    preserveOtherKeys: Boolean = draft.anchor == SwipeCoordinateAnchor.CUSTOM,
): SwipeDraftConfig {
    val axisKeys = resolveSwipeAxisKeys(draft)
    val key = if (axis == "horizontal") axisKeys.horizontalKey else axisKeys.verticalKey
    val position = if (which == "start") draft.start else draft.end
    val nextPosition = updatePositionAxis(
        position = position,
        axis = axis,
        key = key,
        value = SwipeCoordValue.Text(value),
        preserveOtherKeys = preserveOtherKeys,
    )
    return if (which == "start") {
        draft.copy(start = nextPosition)
    } else {
        draft.copy(end = nextPosition)
    }
}

private fun updatePositionAxis(
    position: SwipePosition,
    axis: String,
    key: String,
    value: SwipeCoordValue,
    preserveOtherKeys: Boolean,
): SwipePosition {
    var left = position.left
    var top = position.top
    var right = position.right
    var bottom = position.bottom
    var x = position.x
    var y = position.y
    if (!preserveOtherKeys) {
        if (axis == "horizontal") {
            left = null
            right = null
            x = null
        } else {
            top = null
            bottom = null
            y = null
        }
    }
    when (key) {
        "left" -> left = value
        "top" -> top = value
        "right" -> right = value
        "bottom" -> bottom = value
        "x" -> x = value
        "y" -> y = value
    }
    return SwipePosition(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        x = x,
        y = y,
    )
}

fun swipeScreenSize(snapshot: NormalizedSnapshot): SwipeScreenSize =
    SwipeScreenSize(screenWidth = snapshot.screenWidth, screenHeight = snapshot.screenHeight)

fun swipeTriggerBounds(triggerNode: NormalizedSnapshotNode?): SwipeTriggerBounds? {
    if (triggerNode == null) return null
    val left = minOf(triggerNode.attr.left, triggerNode.attr.right)
    val right = maxOf(triggerNode.attr.left, triggerNode.attr.right)
    val top = minOf(triggerNode.attr.top, triggerNode.attr.bottom)
    val bottom = maxOf(triggerNode.attr.top, triggerNode.attr.bottom)
    return SwipeTriggerBounds(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        width = right - left,
        height = bottom - top,
    )
}

private fun coordinateEnv(
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
) = buildCoordinateEnv(
    screenSize = swipeScreenSize(snapshot),
    triggerNode = swipeTriggerBounds(triggerNode),
)

private fun directionFromEvaluation(
    swipeArg: SwipeArg,
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
): SwipeDirectionPreset {
    val evaluation = evaluateGkdSwipeArg(
        swipeArg = swipeArg,
        env = coordinateEnv(snapshot, triggerNode),
    )
    if (evaluation !is SwipeEvaluationResult.Success || evaluation.isPressOnly) {
        return SwipeDirectionPreset.CUSTOM
    }
    return evaluation.direction ?: SwipeDirectionPreset.CUSTOM
}

fun draftFromSwipeArg(
    swipeArg: SwipeArg,
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
): SwipeDraftConfig = SwipeDraftConfig(
    anchor = detectSwipeAnchor(swipeArg),
    direction = directionFromEvaluation(swipeArg, snapshot, triggerNode),
    start = swipeArg.start,
    end = swipeArg.end ?: SwipePosition(),
    duration = SwipeCoordValue.Number(swipeArg.duration.toDouble()),
)

fun switchSwipeAnchorDraft(
    draft: SwipeDraftConfig,
    nextAnchor: SwipeCoordinateAnchor,
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
): SwipeDraftConfig {
    if (draft.anchor == nextAnchor) return draft
    val env = coordinateEnv(snapshot, triggerNode)
    val duration = parseSwipeDraftDuration(draft) ?: if (nextAnchor == SwipeCoordinateAnchor.SCREEN) {
        280L
    } else {
        200L
    }
    val resolved = resolveSwipeDraftToArg(draft)
    val swipeArg = resolved.swipeArg
    if (resolved.ok && swipeArg != null) {
        val evaluation = evaluateGkdSwipeArg(swipeArg = swipeArg, env = env)
        if (evaluation is SwipeEvaluationResult.Success) {
            val nextArg = pixelsToSwipeArg(
                points = SwipePixelPoints(
                    startX = evaluation.startX,
                    startY = evaluation.startY,
                    endX = evaluation.endX,
                    endY = evaluation.endY,
                ),
                anchor = nextAnchor,
                env = env,
                duration = duration,
            )
            return SwipeDraftConfig(
                anchor = nextAnchor,
                direction = directionFromEvaluation(nextArg, snapshot, triggerNode),
                start = nextArg.start,
                end = nextArg.end ?: SwipePosition(),
                duration = SwipeCoordValue.Number(duration.toDouble()),
            )
        }
    }
    val fallbackDirection = if (draft.direction == SwipeDirectionPreset.CUSTOM) {
        SwipeDirectionPreset.UP
    } else {
        draft.direction
    }
    return buildPresetSwipeDraft(
        direction = fallbackDirection,
        anchor = nextAnchor,
        duration = duration,
    )
}

fun draftFromSwipePixels(
    points: SwipePixelPoints,
    anchor: SwipeCoordinateAnchor,
    duration: Long,
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
): SwipeDraftConfig {
    val resolvedAnchor = if (anchor == SwipeCoordinateAnchor.NODE) {
        SwipeCoordinateAnchor.NODE
    } else {
        SwipeCoordinateAnchor.SCREEN
    }
    val env = coordinateEnv(snapshot, triggerNode)
    val swipeArg = pixelsToSwipeArg(
        points = points,
        anchor = resolvedAnchor,
        env = env,
        duration = duration,
    )
    return SwipeDraftConfig(
        anchor = resolvedAnchor,
        direction = directionFromEvaluation(swipeArg, snapshot, triggerNode),
        start = swipeArg.start,
        end = swipeArg.end ?: SwipePosition(),
        duration = SwipeCoordValue.Number(duration.toDouble()),
    )
}

fun resolveSwipePixels(
    draft: SwipeDraftConfig?,
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
): SwipePixelPoints? {
    if (draft == null) return null
    val fallbackDuration = parseSwipeDraftDuration(draft) ?: 280L
    val resolvableDraft = draft.copy(
        duration = SwipeCoordValue.Number(fallbackDuration.toDouble()),
    )
    val resolved = resolveSwipeDraftToArg(resolvableDraft)
    val swipeArg = resolved.swipeArg ?: return null
    if (!resolved.ok) return null
    val evaluation = evaluateGkdSwipeArg(
        swipeArg = swipeArg,
        env = coordinateEnv(snapshot, triggerNode),
    )
    if (evaluation !is SwipeEvaluationResult.Success) {
        return null
    }
    return SwipePixelPoints(
        startX = evaluation.startX,
        startY = evaluation.startY,
        endX = evaluation.endX,
        endY = evaluation.endY,
    )
}

fun resolveSwipeDraftDirection(
    draft: SwipeDraftConfig,
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
): SwipeDirectionPreset {
    val resolved = resolveSwipeDraftToArg(draft)
    val swipeArg = resolved.swipeArg ?: return draft.direction
    if (!resolved.ok) return draft.direction
    return directionFromEvaluation(swipeArg, snapshot, triggerNode)
}

fun isSwipeOutsideTriggerNode(
    draft: SwipeDraftConfig,
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
): Boolean {
    if (triggerNode == null) return false
    val resolved = resolveSwipeDraftToArg(draft)
    val swipeArg = resolved.swipeArg ?: return false
    if (!resolved.ok) return false
    val evaluation = evaluateGkdSwipeArg(
        swipeArg = swipeArg,
        env = coordinateEnv(snapshot, triggerNode),
    )
    if (evaluation !is SwipeEvaluationResult.Success) {
        return false
    }
    val left = minOf(triggerNode.attr.left, triggerNode.attr.right)
    val right = maxOf(triggerNode.attr.left, triggerNode.attr.right)
    val top = minOf(triggerNode.attr.top, triggerNode.attr.bottom)
    val bottom = maxOf(triggerNode.attr.top, triggerNode.attr.bottom)
    val startOutside = evaluation.startX < left ||
        evaluation.startX > right ||
        evaluation.startY < top ||
        evaluation.startY > bottom
    val endOutside = !evaluation.isPressOnly && (
        evaluation.endX < left ||
            evaluation.endX > right ||
            evaluation.endY < top ||
            evaluation.endY > bottom
        )
    return startOutside || endOutside
}

data class SwipeDraftValidation(
    val fieldErrors: Map<String, String> = emptyMap(),
    val hardErrors: List<String> = emptyList(),
    val softWarnings: List<SwipeSoftWarning> = emptyList(),
    val swipeArg: SwipeArg? = null,
    val evaluation: SwipeEvaluationResult.Success? = null,
)

private fun swipeErrorFieldLabel(key: String): String = when {
    key == "duration" -> "时长"
    key == "swipeArg" -> "滑动轨迹"
    key.startsWith("start.") -> {
        val axis = key.substringAfter('.')
        if (axis == "left" || axis == "right" || axis == "x") "起点水平坐标" else "起点垂直坐标"
    }
    key.startsWith("end.") -> {
        val axis = key.substringAfter('.')
        if (axis == "left" || axis == "right" || axis == "x") "终点水平坐标" else "终点垂直坐标"
    }
    else -> key
}

fun validateSwipeDraft(
    draft: SwipeDraftConfig?,
    snapshot: NormalizedSnapshot?,
    triggerNode: NormalizedSnapshotNode?,
    ruleContext: SwipeRuleContext? = null,
): SwipeDraftValidation {
    if (draft == null) {
        return SwipeDraftValidation(
            hardErrors = listOf("缺少滑动轨迹草稿"),
        )
    }
    val fieldErrors = validateSwipeDraftFields(draft)
    val resolved = resolveSwipeDraftToArg(draft)
    val axisKeys = resolveSwipeAxisKeys(draft)
    val hardErrors = ArrayList<String>()
    val fieldOrder = listOf(
        "duration",
        "startHorizontal",
        "startVertical",
        "endHorizontal",
        "endVertical",
    )
    for (key in fieldOrder) {
        fieldErrors[key]?.takeIf { it.isNotBlank() }?.let { hardErrors.add(it) }
    }
    if (!resolved.ok) {
        val coveredKeys = setOf(
            "duration",
            "start.${axisKeys.horizontalKey}",
            "start.${axisKeys.verticalKey}",
            "end.${axisKeys.horizontalKey}",
            "end.${axisKeys.verticalKey}",
        )
        for ((key, message) in resolved.errors) {
            if (key in coveredKeys) continue
            val text = "${swipeErrorFieldLabel(key)}：$message"
            if (text !in hardErrors) hardErrors.add(text)
        }
    }
    if (hardErrors.isEmpty() && (!resolved.ok || resolved.swipeArg == null)) {
        hardErrors.add("滑动轨迹草稿不完整，请检查高级设置")
    }
    if (hardErrors.isNotEmpty() || !resolved.ok || resolved.swipeArg == null) {
        return SwipeDraftValidation(
            fieldErrors = fieldErrors,
            hardErrors = hardErrors.distinct(),
        )
    }
    if (snapshot == null) {
        return SwipeDraftValidation(
            fieldErrors = fieldErrors,
            swipeArg = resolved.swipeArg,
        )
    }
    val report = evaluateSwipeGuardrails(
        swipeArg = resolved.swipeArg,
        screenSize = swipeScreenSize(snapshot),
        triggerBounds = swipeTriggerBounds(triggerNode),
        rule = ruleContext,
    )
    return SwipeDraftValidation(
        fieldErrors = fieldErrors,
        hardErrors = (hardErrors + report.hardErrors).distinct(),
        softWarnings = report.softWarnings,
        swipeArg = resolved.swipeArg,
        evaluation = report.evaluation,
    )
}

fun buildSwipeRuleContext(
    ruleSettings: RuleSettings,
    candidate: SelectorCandidate?,
): SwipeRuleContext {
    val configuredActivityIds = parseActivityIdsSetting(ruleSettings.activityIds)
    val activityIds = configuredActivityIds.ifEmpty {
        candidate?.actionPlan?.activityIds?.asList()
            ?: candidate?.rule?.activityIds?.asList()
            ?: emptyList()
    }
    val matchTime = ruleSettings.matchTime?.toLong()
        ?: candidate?.actionPlan?.matchTime?.toLong()
        ?: candidate?.rule?.matchTime?.toLong()
    val actionMaximum = ruleSettings.actionMaximum?.toLong()
        ?: candidate?.actionPlan?.actionMaximum?.toLong()
        ?: candidate?.rule?.actionMaximum?.toLong()
    val actionCd = ruleSettings.actionCd?.toLong()
        ?: candidate?.actionPlan?.actionCd?.toLong()
        ?: candidate?.rule?.actionCd?.toLong()
    return SwipeRuleContext(
        activityIds = activityIds.takeIf { it.isNotEmpty() },
        matchTime = matchTime,
        actionMaximum = actionMaximum,
        actionCd = actionCd,
        matches = candidate?.rule?.matches.orEmpty(),
        anyMatches = candidate?.rule?.anyMatches.orEmpty(),
    )
}

data class SwipeExportDecision(
    val canExport: Boolean,
    val reason: String? = null,
    val fieldErrors: Map<String, String> = emptyMap(),
    val hardErrors: List<String> = emptyList(),
)

fun evaluateSwipeExportGate(
    draft: SwipeDraftConfig?,
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
    appDraft: AppRuleDraft?,
    ruleContext: SwipeRuleContext? = null,
    isSwipeMode: Boolean = true,
): SwipeExportDecision {
    if (!isSwipeMode) return SwipeExportDecision(canExport = true)
    val validation = validateSwipeDraft(
        draft = draft,
        snapshot = snapshot,
        triggerNode = triggerNode,
        ruleContext = ruleContext,
    )
    if (validation.hardErrors.isNotEmpty()) {
        return SwipeExportDecision(
            canExport = false,
            reason = validation.hardErrors.first(),
            fieldErrors = validation.fieldErrors,
            hardErrors = validation.hardErrors,
        )
    }
    if (appDraft != null) {
        val appErrors = collectAppDraftSwipeHardErrors(
            app = appDraft.toJsonObject(),
            screenSize = swipeScreenSize(snapshot),
            triggerBounds = swipeTriggerBounds(triggerNode),
        )
        if (appErrors.isNotEmpty()) {
            return SwipeExportDecision(
                canExport = false,
                reason = appErrors.first(),
                fieldErrors = validation.fieldErrors,
                hardErrors = (validation.hardErrors + appErrors).distinct(),
            )
        }
    }
    return SwipeExportDecision(
        canExport = true,
        fieldErrors = validation.fieldErrors,
        hardErrors = validation.hardErrors,
    )
}

data class FlowWorkspaceStep(
    val id: String,
    val snapshotId: Long,
    val snapshot: NormalizedSnapshot? = null,
    val title: String = "",
    val note: String = "",
    val delayNote: String = FLOW_STEP_DELAY_NOTE,
    val scenarioId: String = FLOW_DEFAULT_SCENARIO_ID,
    val ruleSettings: RuleSettings = DEFAULT_RULE_SETTINGS,
    val pickResult: NodePickResult? = null,
    val candidates: List<SelectorCandidate> = emptyList(),
    val selectedCandidateId: String? = null,
    val extraFeatureNodeIds: List<Int> = emptyList(),
    val swipeDraft: SwipeDraftConfig? = null,
    val preKeys: List<Int>? = null,
) {
    val selectedCandidate: SelectorCandidate?
        get() = candidates.firstOrNull { it.id == selectedCandidateId } ?: candidates.firstOrNull()

    val actionMode: String
        get() = if (ruleSettings.action == ACTION_MODE_SWIPE) ACTION_MODE_SWIPE else ACTION_MODE_CLICK

    val isPositionMode: Boolean
        get() = actionMode != ACTION_MODE_SWIPE && isClickPositionEnabled(ruleSettings)
}

fun createFlowWorkspaceSteps(snapshots: List<NormalizedSnapshot>): List<FlowWorkspaceStep> {
    val functionPreset = getRuleSettingsPresetsForMode(ACTION_MODE_CLICK)
        .firstOrNull { it.id == FLOW_DEFAULT_SCENARIO_ID }
    return snapshots.mapIndexed { index, snapshot ->
        FlowWorkspaceStep(
            id = "android-flow-${snapshot.id}-${index + 1}",
            snapshotId = snapshot.id,
            snapshot = snapshot,
            scenarioId = FLOW_DEFAULT_SCENARIO_ID,
            ruleSettings = functionPreset?.build(snapshot) ?: DEFAULT_RULE_SETTINGS,
        )
    }
}

fun createAddedFlowWorkspaceStep(
    snapshot: NormalizedSnapshot,
    existingSteps: List<FlowWorkspaceStep>,
    ruleSettings: RuleSettings,
    scenarioId: String,
): FlowWorkspaceStep {
    val baseId = "android-flow-${snapshot.id}-${existingSteps.size + 1}"
    var stepId = baseId
    var suffix = 2
    while (existingSteps.any { it.id == stepId }) {
        stepId = "$baseId-${suffix++}"
    }
    return FlowWorkspaceStep(
        id = stepId,
        snapshotId = snapshot.id,
        snapshot = snapshot,
        scenarioId = scenarioId,
        ruleSettings = ruleSettings,
        swipeDraft = ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain),
    )
}

data class FlowStepRemoval(
    val steps: List<FlowWorkspaceStep>,
    val activeStepId: String?,
)

fun removeFlowStepAndResolveActive(
    steps: List<FlowWorkspaceStep>,
    activeStepId: String?,
    stepId: String,
): FlowStepRemoval {
    val removedIndex = steps.indexOfFirst { it.id == stepId }
    if (removedIndex < 0) return FlowStepRemoval(steps, activeStepId)
    val nextSteps = steps.filterNot { it.id == stepId }
    if (activeStepId != stepId) return FlowStepRemoval(nextSteps, activeStepId)
    if (nextSteps.isEmpty()) return FlowStepRemoval(emptyList(), null)
    val replacementIndex = (removedIndex - 1).coerceAtLeast(0).coerceAtMost(nextSteps.lastIndex)
    return FlowStepRemoval(nextSteps, nextSteps[replacementIndex].id)
}

fun moveFlowWorkspaceStep(
    steps: List<FlowWorkspaceStep>,
    stepId: String,
    direction: Int,
): List<FlowWorkspaceStep> {
    if (direction == 0) return steps
    val index = steps.indexOfFirst { it.id == stepId }
    if (index < 0) return steps
    val targetIndex = (index + direction).coerceIn(0, steps.lastIndex)
    if (targetIndex == index) return steps
    val mutable = steps.toMutableList()
    val moved = mutable.removeAt(index)
    mutable.add(targetIndex, moved)
    return mutable.toList()
}

fun reassignFlowWorkspaceStepSnapshot(
    step: FlowWorkspaceStep,
    snapshot: NormalizedSnapshot,
): FlowWorkspaceStep {
    if (step.snapshotId == snapshot.id && step.snapshot?.id == snapshot.id) return step
    return step.copy(
        snapshotId = snapshot.id,
        snapshot = snapshot,
        pickResult = null,
        candidates = emptyList(),
        selectedCandidateId = null,
        extraFeatureNodeIds = emptyList(),
        swipeDraft = step.swipeDraft
            ?: step.ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain),
    )
}

data class FlowStepCandidateResult(
    val candidates: List<SelectorCandidate>,
    val selectedCandidate: SelectorCandidate?,
    val extraFeatureNodes: List<NormalizedSnapshotNode>,
)

fun generateFlowStepCandidates(
    snapshot: NormalizedSnapshot,
    pickResult: NodePickResult,
    ruleSettings: RuleSettings,
    extraFeatureNodeIds: List<Int>,
    preferredMatchesKey: String?,
): FlowStepCandidateResult {
    val extraNodes = resolveExtraFeatureNodes(
        snapshot = snapshot,
        ids = extraFeatureNodeIds,
        primaryNodeId = pickResult.pickedNode.id,
    )
    val candidates = generateRegionSelectorCandidates(
        snapshot = snapshot,
        ruleSettings = ruleSettings,
        pickResult = pickResult,
        extraFeatureNodes = extraNodes,
    )
    return FlowStepCandidateResult(
        candidates = candidates,
        selectedCandidate = selectPreservedCandidate(candidates, preferredMatchesKey),
        extraFeatureNodes = extraNodes,
    )
}

fun applyStepScenarioPreset(
    step: FlowWorkspaceStep,
    preset: RuleSettingsPreset,
): FlowWorkspaceStep {
    val snapshot = step.snapshot
    val previousDraft = step.swipeDraft
        ?: step.ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)
    val applied = applyScenarioSettingsForMode(
        preset = preset,
        snapshot = snapshot,
        previousSettings = step.ruleSettings,
        previousSwipeDraft = previousDraft,
    )
    val preferredMatchesKey = step.selectedCandidate?.let(::candidateMatchesKey)
    val pick = step.pickResult
    val candidateResult = if (snapshot != null && pick != null) {
        generateFlowStepCandidates(
            snapshot = snapshot,
            pickResult = pick,
            ruleSettings = applied.ruleSettings,
            extraFeatureNodeIds = step.extraFeatureNodeIds,
            preferredMatchesKey = preferredMatchesKey,
        )
    } else {
        FlowStepCandidateResult(
            candidates = emptyList(),
            selectedCandidate = null,
            extraFeatureNodes = emptyList(),
        )
    }
    return step.copy(
        scenarioId = applied.scenarioId,
        ruleSettings = applied.ruleSettings,
        swipeDraft = applied.swipeDraft,
        candidates = candidateResult.candidates,
        selectedCandidateId = candidateResult.selectedCandidate?.id,
    )
}

fun FlowWorkspaceStep.toFlowStepInput(): FlowStepInput = FlowStepInput(
    id = id,
    title = title,
    note = note,
    delayNote = delayNote,
    preKeys = preKeys,
    ruleSettings = ruleSettings,
    scenarioId = scenarioId,
    snapshot = snapshot,
    pickResult = pickResult,
    candidates = candidates,
    selectedCandidate = selectedCandidate,
)

fun buildFlowDraftInput(
    flowName: String,
    flowDesc: String,
    steps: List<FlowWorkspaceStep>,
): FlowDraftInput = FlowDraftInput(
    flowName = flowName,
    flowDesc = flowDesc.trim().takeIf { it.isNotEmpty() },
    steps = steps.map { it.toFlowStepInput() },
)

data class FlowDraftPreview(
    val draft: AppRuleDraft?,
    val preview: String,
)

fun buildFlowDraftPreview(
    flowName: String,
    flowDesc: String,
    steps: List<FlowWorkspaceStep>,
): FlowDraftPreview {
    val draft = createFlowAppRuleDraft(buildFlowDraftInput(flowName, flowDesc, steps))
    return FlowDraftPreview(
        draft = draft,
        preview = draft?.let(::stringifyFlowRuleDraft).orEmpty(),
    )
}

data class FlowExportValidation(
    val canExport: Boolean,
    val message: String? = null,
    val blockedStepId: String? = null,
    val blockedStepKind: FlowStepActionKind? = null,
    val fieldErrors: Map<String, String> = emptyMap(),
)

fun validateFlowExport(
    flowName: String,
    steps: List<FlowWorkspaceStep>,
    draft: AppRuleDraft?,
): FlowExportValidation {
    if (flowName.trim().isEmpty()) {
        return FlowExportValidation(
            canExport = false,
            message = "无法继续：流程名称不能为空",
        )
    }
    if (draft == null) {
        return FlowExportValidation(
            canExport = false,
            message = "尚未选择步骤规则",
        )
    }
    for ((index, step) in steps.withIndex()) {
        if (step.ruleSettings.action == ACTION_MODE_SWIPE) {
            val domainDraft = step.swipeDraft
                ?: step.ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)
            if (domainDraft == null) {
                return FlowExportValidation(
                    canExport = false,
                    message = "无法继续：第 ${index + 1} 步滑动规则缺少轨迹配置",
                    blockedStepId = step.id,
                    blockedStepKind = FlowStepActionKind.SWIPE,
                )
            }
            val validation = validateSwipeDraft(
                draft = domainDraft,
                snapshot = step.snapshot,
                triggerNode = step.pickResult?.pickedNode,
                ruleContext = buildSwipeRuleContext(step.ruleSettings, step.selectedCandidate),
            )
            if (validation.hardErrors.isNotEmpty()) {
                return FlowExportValidation(
                    canExport = false,
                    message = "无法继续：第 ${index + 1} 步${validation.hardErrors.first()}",
                    blockedStepId = step.id,
                    blockedStepKind = FlowStepActionKind.SWIPE,
                    fieldErrors = validation.fieldErrors,
                )
            }
        } else if (isClickPositionEnabled(step.ruleSettings)) {
            val validation = validateClickPositionDraft(
                draft = step.ruleSettings.positionDraft,
                snapshot = step.snapshot,
                anchorNode = step.pickResult?.pickedNode,
                ruleContext = buildPositionRuleContext(step.ruleSettings, step.selectedCandidate),
            )
            if (validation.hardErrors.isNotEmpty()) {
                return FlowExportValidation(
                    canExport = false,
                    message = "无法继续：第 ${index + 1} 步${validation.hardErrors.first()}",
                    blockedStepId = step.id,
                    blockedStepKind = FlowStepActionKind.POSITION,
                    fieldErrors = validation.fieldErrors,
                )
            }
        }
    }
    val dualErrors = collectFlowDraftHardErrors(
        steps = steps.map { it.toFlowStepInput() },
        draft = draft,
    )
    if (dualErrors.isNotEmpty()) {
        return FlowExportValidation(
            canExport = false,
            message = "无法继续：${dualErrors.first()}",
        )
    }
    return FlowExportValidation(canExport = true)
}

fun resolveTabForMode(
    mode: com.gkdrulebuilder.android.nativeui.WorkspaceMode,
    activeTab: WorkspaceTab,
): WorkspaceTab = if (
    mode == com.gkdrulebuilder.android.nativeui.WorkspaceMode.SINGLE &&
        activeTab == WorkspaceTab.STEPS
) {
    WorkspaceTab.PROMPT
} else {
    activeTab
}
