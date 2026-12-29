package com.gkdrulebuilder.android.domain.flow

import com.gkdrulebuilder.android.domain.core.NodePickResult
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdSwipeArg
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.SelectorCandidate
import com.gkdrulebuilder.android.domain.rules.collectAppDraftPositionHardErrors
import com.gkdrulebuilder.android.domain.rules.evaluatePositionGuardrails
import com.gkdrulebuilder.android.domain.rules.formatPositionSummary
import com.gkdrulebuilder.android.domain.rules.isClickPositionEnabled
import com.gkdrulebuilder.android.domain.rules.resolvePositionDraft
import com.gkdrulebuilder.android.domain.rules.toJsonElement
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateAnchor
import com.gkdrulebuilder.android.domain.swipe.SwipeDirectionPreset
import com.gkdrulebuilder.android.domain.swipe.SwipeDraftConfig as DomainSwipeDraftConfig
import com.gkdrulebuilder.android.domain.swipe.SwipeRuleContext
import com.gkdrulebuilder.android.domain.swipe.SwipeScreenSize
import com.gkdrulebuilder.android.domain.swipe.SwipeTriggerBounds
import com.gkdrulebuilder.android.domain.swipe.collectAppDraftSwipeHardErrors
import com.gkdrulebuilder.android.domain.swipe.evaluateSwipeGuardrails
import com.gkdrulebuilder.android.domain.swipe.formatSwipeSummary
import com.gkdrulebuilder.android.domain.swipe.resolveSwipeDraftToArg
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MIN_TRANSITION_ACTION_DELAY_MS = 300
private const val RECOMMENDED_SWIPE_TRANSITION_DELAY_MS = 400
private const val RECOMMENDED_POSITION_TRANSITION_DELAY_MS = 300

enum class FlowStepActionKind(val wire: String) {
    CLICK("click"),
    POSITION("position"),
    SWIPE("swipe"),
}

data class FlowStepActionBadge(
    val kind: FlowStepActionKind,
    val label: String,
    val isSwipe: Boolean,
    val isPosition: Boolean,
)

data class FlowStepTransitionHint(
    val stepId: String,
    val stepIndex: Int,
    val previousStepId: String,
    val previousStepIndex: Int,
    val previousActionKind: FlowStepActionKind,
    val currentActionDelay: Int?,
    val recommendedActionDelayMs: Int,
    val message: String,
)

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

/**
 * 统一步骤动作徽章摘要（TS + Kotlin 同构）：
 * - 普通点击："点击"
 * - 点击偏移："偏移 · <简短坐标摘要>"（草稿不合法时："偏移 · 坐标待修正"）
 * - 滑动："滑动 · <简短轨迹摘要>"（草稿不合法时："滑动 · 轨迹待修正"）
 */
fun formatFlowStepActionBadge(step: FlowStepInput): FlowStepActionBadge {
    val kind = resolveFlowStepActionKind(step)
    if (kind == FlowStepActionKind.SWIPE) {
        val swipeArg = resolveStepSwipeArg(step)
            ?: return FlowStepActionBadge(
                kind = FlowStepActionKind.SWIPE,
                label = "滑动 · 轨迹待修正",
                isSwipe = true,
                isPosition = false,
            )
        val summary = formatSwipeSummary(
            swipeArg = swipeArg,
            screenSize = step.snapshot?.let { SwipeScreenSize(it.screenWidth, it.screenHeight) },
            triggerBounds = step.pickResult?.pickedNode?.let(::toSwipeTriggerBounds),
        )
        return FlowStepActionBadge(
            kind = FlowStepActionKind.SWIPE,
            label = "滑动 · ${compactSwipeSummaryForBadge(summary)}",
            isSwipe = true,
            isPosition = false,
        )
    }

    if (kind == FlowStepActionKind.POSITION) {
        val position = resolveStepPosition(step)
            ?: return FlowStepActionBadge(
                kind = FlowStepActionKind.POSITION,
                label = "偏移 · 坐标待修正",
                isSwipe = false,
                isPosition = true,
            )
        val summary = formatPositionSummary(
            position = position,
            snapshot = step.snapshot,
            anchorNode = step.pickResult?.pickedNode,
        )
        return FlowStepActionBadge(
            kind = FlowStepActionKind.POSITION,
            label = "偏移 · ${compactPositionSummaryForBadge(summary)}",
            isSwipe = false,
            isPosition = true,
        )
    }

    return FlowStepActionBadge(
        kind = FlowStepActionKind.CLICK,
        label = "点击",
        isSwipe = false,
        isPosition = false,
    )
}

/**
 * 当多步流程中某一步的前置步骤是滑动或点击偏移、且本步未显式设置延迟（或低于 300ms）时，
 * 输出轻量过渡提示，提醒按需为本步预留 actionDelay，避免前一步动画尚未稳定就提前触发。
 */
fun collectFlowStepTransitionHints(steps: List<FlowStepInput>): List<FlowStepTransitionHint> {
    val hints = ArrayList<FlowStepTransitionHint>()
    for (index in 1 until steps.size) {
        val step = steps[index]
        val previousIndex = resolvePreviousFlowStepIndex(step, index) ?: continue
        val previousStep = steps[previousIndex]
        val previousKind = resolveFlowStepActionKind(previousStep)
        if (previousKind != FlowStepActionKind.SWIPE && previousKind != FlowStepActionKind.POSITION) {
            continue
        }

        val currentDelay = resolveStepEffectiveActionDelay(step)
        if (currentDelay != null && currentDelay >= MIN_TRANSITION_ACTION_DELAY_MS) {
            continue
        }

        val prevTitle = stepRuleName(previousStep, previousIndex)
        val recommendedActionDelayMs = if (previousKind == FlowStepActionKind.SWIPE) {
            RECOMMENDED_SWIPE_TRANSITION_DELAY_MS
        } else {
            RECOMMENDED_POSITION_TRANSITION_DELAY_MS
        }
        val actionLabel = if (previousKind == FlowStepActionKind.SWIPE) "滑动" else "点击偏移"
        val animLabel = if (previousKind == FlowStepActionKind.SWIPE) "滑动动画" else "弹窗关闭动画"
        val delaySuggestion = if (previousKind == FlowStepActionKind.SWIPE) "300–500ms" else "300ms"
        val message = if (currentDelay == null || currentDelay <= 0) {
            "前一步「$prevTitle」为${actionLabel}操作，建议按需为本步设置约 $delaySuggestion 的 actionDelay，避免${animLabel}尚未稳定就提前触发。"
        } else {
            "前一步「$prevTitle」为${actionLabel}操作，当前 actionDelay（${currentDelay}ms）偏短，建议按需调至 $delaySuggestion，避免${animLabel}尚未稳定就提前触发。"
        }

        hints.add(
            FlowStepTransitionHint(
                stepId = step.id,
                stepIndex = index,
                previousStepId = previousStep.id,
                previousStepIndex = previousIndex,
                previousActionKind = previousKind,
                currentActionDelay = currentDelay,
                recommendedActionDelayMs = recommendedActionDelayMs,
                message = message,
            ),
        )
    }
    return hints
}

/**
 * 多步流程下发/复制/导出前的双硬错误门禁（同时校验滑动与点击偏移）。
 */
fun collectFlowDraftHardErrors(
    steps: List<FlowStepInput>,
    draft: AppRuleDraft?,
): List<String> {
    if (draft == null) return emptyList()
    val errors = ArrayList<String>()
    fun pushUnique(msg: String) {
        val trimmed = msg.trim()
        if (trimmed.isNotEmpty() && trimmed !in errors) {
            errors.add(trimmed)
        }
    }

    for ((index, step) in steps.withIndex()) {
        val stepPrefix = "第 ${index + 1} 步："
        when (resolveFlowStepActionKind(step)) {
            FlowStepActionKind.SWIPE -> {
                val swipeDraft = step.ruleSettings.swipeDraft
                val resolvedSwipeArg: GkdSwipeArg? = if (swipeDraft != null) {
                    val res = resolveSwipeDraftToArg(toDomainSwipeDraft(swipeDraft))
                    if (!res.ok) {
                        for (key in res.errors.keys.sorted()) {
                            pushUnique("$stepPrefix${res.errors.getValue(key)}")
                        }
                        null
                    } else {
                        res.swipeArg
                    }
                } else {
                    val fallback = step.selectedCandidate?.rule?.swipeArg
                    if (fallback == null) {
                        pushUnique("${stepPrefix}缺少滑动轨迹配置")
                    }
                    fallback
                }
                val snapshot = step.snapshot
                if (resolvedSwipeArg != null && snapshot != null) {
                    val rule = step.selectedCandidate?.rule
                    val report = evaluateSwipeGuardrails(
                        swipeArg = resolvedSwipeArg,
                        screenSize = SwipeScreenSize(snapshot.screenWidth, snapshot.screenHeight),
                        triggerBounds = step.pickResult?.pickedNode?.let(::toSwipeTriggerBounds),
                        rule = rule?.let {
                            SwipeRuleContext(
                                activityIds = it.activityIds?.asList(),
                                matchTime = it.matchTime?.toLong(),
                                actionMaximum = it.actionMaximum?.toLong(),
                                actionCd = it.actionCd?.toLong(),
                                matches = it.matches,
                                anyMatches = it.anyMatches ?: emptyList(),
                            )
                        },
                    )
                    for (err in report.hardErrors) {
                        pushUnique("$stepPrefix$err")
                    }
                }
            }
            FlowStepActionKind.POSITION -> {
                val resolvedPosition: GkdPosition? = if (isClickPositionEnabled(step.ruleSettings)) {
                    val res = resolvePositionDraft(step.ruleSettings.positionDraft)
                    if (!res.ok) {
                        for (key in res.errors.keys.sorted()) {
                            pushUnique("$stepPrefix${res.errors.getValue(key)}")
                        }
                        null
                    } else {
                        res.position
                    }
                } else {
                    val fallback = step.selectedCandidate?.rule?.position?.takeUnless { it.isEmpty() }
                    if (fallback == null) {
                        pushUnique("${stepPrefix}缺少点击偏移配置")
                    }
                    fallback
                }
                val snapshot = step.snapshot
                if (resolvedPosition != null && snapshot != null) {
                    val report = evaluatePositionGuardrails(
                        position = resolvedPosition,
                        snapshot = snapshot,
                        anchorNode = step.pickResult?.pickedNode,
                        rule = step.selectedCandidate?.rule,
                    )
                    for (err in report.hardErrors) {
                        pushUnique("$stepPrefix$err")
                    }
                }
            }
            FlowStepActionKind.CLICK -> Unit
        }
    }

    val draftJson = draft.toJsonObject()
    for (err in collectAppDraftSwipeHardErrors(draftJson, null, null)) {
        pushUnique(err)
    }
    for (err in collectAppDraftPositionHardErrors(draftJson, null, null)) {
        pushUnique(err)
    }
    return errors
}

private fun resolveFlowStepActionKind(step: FlowStepInput): FlowStepActionKind {
    if (
        step.ruleSettings.action == "swipe" ||
        step.selectedCandidate?.rule?.action == "swipe"
    ) {
        return FlowStepActionKind.SWIPE
    }
    val candidatePos = step.selectedCandidate?.rule?.position
    if (
        isClickPositionEnabled(step.ruleSettings) ||
        (candidatePos != null && !candidatePos.isEmpty())
    ) {
        return FlowStepActionKind.POSITION
    }
    return FlowStepActionKind.CLICK
}

private fun toDomainSwipeDraft(
    draft: com.gkdrulebuilder.android.domain.rules.SwipeDraftConfig,
): DomainSwipeDraftConfig = DomainSwipeDraftConfig(
    anchor = SwipeCoordinateAnchor.fromWire(draft.anchor) ?: SwipeCoordinateAnchor.SCREEN,
    direction = SwipeDirectionPreset.fromWire(draft.direction) ?: SwipeDirectionPreset.CUSTOM,
    start = draft.start,
    end = draft.end,
    duration = GkdCoordValue.Number(draft.duration.toDouble()),
)

private fun toSwipeTriggerBounds(node: NormalizedSnapshotNode): SwipeTriggerBounds {
    val left = minOf(node.attr.left, node.attr.right)
    val right = maxOf(node.attr.left, node.attr.right)
    val top = minOf(node.attr.top, node.attr.bottom)
    val bottom = maxOf(node.attr.top, node.attr.bottom)
    return SwipeTriggerBounds(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        width = right - left,
        height = bottom - top,
    )
}

private fun resolveStepSwipeArg(step: FlowStepInput): GkdSwipeArg? {
    val swipeDraft = step.ruleSettings.swipeDraft
    if (swipeDraft != null) {
        val resolved = resolveSwipeDraftToArg(toDomainSwipeDraft(swipeDraft))
        return if (resolved.ok) resolved.swipeArg else null
    }
    return step.selectedCandidate?.rule?.swipeArg
}

private fun resolveStepPosition(step: FlowStepInput): GkdPosition? {
    if (isClickPositionEnabled(step.ruleSettings)) {
        val resolved = resolvePositionDraft(step.ruleSettings.positionDraft)
        return if (resolved.ok) resolved.position else null
    }
    val candidatePos = step.selectedCandidate?.rule?.position ?: return null
    return if (candidatePos.isEmpty()) null else candidatePos
}

private fun compactSwipeSummaryForBadge(summary: String): String {
    if (summary.startsWith("按屏幕·")) {
        return summary.removePrefix("按屏幕·").replace("，", " ")
    }
    if (summary.startsWith("按节点·")) {
        return "按节点 ${summary.removePrefix("按节点·").replace("，", " ")}"
    }
    return summary.replace("，", " ")
}

private fun compactPositionSummaryForBadge(summary: String): String {
    if (summary.startsWith("按节点 · ")) {
        return summary.removePrefix("按节点 · ")
    }
    if (summary.startsWith("按屏幕 · ")) {
        return "按屏幕 ${summary.removePrefix("按屏幕 · ")}"
    }
    return summary
}

private fun resolvePreviousFlowStepIndex(step: FlowStepInput, stepIndex: Int): Int? {
    val explicitPreKeys = step.preKeys
    if (!explicitPreKeys.isNullOrEmpty()) {
        var bestPrevIndex = -1
        for (preKey in explicitPreKeys) {
            if (preKey in 1..stepIndex && preKey - 1 > bestPrevIndex) {
                bestPrevIndex = preKey - 1
            }
        }
        return if (bestPrevIndex >= 0) bestPrevIndex else null
    }
    return if (stepIndex > 0) stepIndex - 1 else null
}

private fun resolveStepEffectiveActionDelay(step: FlowStepInput): Int? =
    step.ruleSettings.actionDelay
        ?: step.selectedCandidate?.rule?.actionDelay
        ?: step.selectedCandidate?.actionPlan?.actionDelay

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
    val kind = resolveFlowStepActionKind(step.step)
    val candidateRule = step.selectedCandidate.rule
    return when (kind) {
        FlowStepActionKind.SWIPE -> candidateRule.copy(
            key = key,
            name = stepRuleName(step.step, index),
            position = null,
            preKeys = preKeys,
        )
        FlowStepActionKind.POSITION -> {
            val nextPosition = resolveStepPosition(step.step)
                ?: candidateRule.position?.takeUnless { it.isEmpty() }
            val preserveLongClick =
                candidateRule.action == "longClickCenter" ||
                    step.step.ruleSettings.action == "longClickCenter"
            val nextAction = if (nextPosition != null) {
                if (preserveLongClick) "longClickCenter" else "clickCenter"
            } else {
                candidateRule.action
            }
            candidateRule.copy(
                key = key,
                name = stepRuleName(step.step, index),
                action = nextAction,
                swipeArg = null,
                position = nextPosition,
                preKeys = preKeys,
            )
        }
        FlowStepActionKind.CLICK -> candidateRule.copy(
            key = key,
            name = stepRuleName(step.step, index),
            swipeArg = null,
            position = null,
            preKeys = preKeys,
        )
    }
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
