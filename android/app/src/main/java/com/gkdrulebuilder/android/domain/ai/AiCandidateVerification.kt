package com.gkdrulebuilder.android.domain.ai

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.buildVisualTargetIds
import com.gkdrulebuilder.android.domain.core.canSelectorFastQuery
import com.gkdrulebuilder.android.domain.core.findSafeClickableAncestor
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.rules.ClickPositionAnchor
import com.gkdrulebuilder.android.domain.rules.ClickPositionDraftConfig
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdSwipeArg
import com.gkdrulebuilder.android.domain.rules.PositionGuardrailReport
import com.gkdrulebuilder.android.domain.rules.RiskWords
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.StringOrList
import com.gkdrulebuilder.android.domain.rules.detectPositionAnchor
import com.gkdrulebuilder.android.domain.rules.evaluatePositionGuardrails
import com.gkdrulebuilder.android.domain.rules.isDynamicActivityId
import com.gkdrulebuilder.android.domain.rules.isDynamicCountdownText
import com.gkdrulebuilder.android.domain.rules.isSkipLikeText
import com.gkdrulebuilder.android.domain.rules.resolvePositionDraft
import com.gkdrulebuilder.android.domain.rules.toJsonElement
import com.gkdrulebuilder.android.domain.rules.validateAppRuleAgainstSnapshot
import com.gkdrulebuilder.android.domain.swipe.SwipeGuardrailResult
import com.gkdrulebuilder.android.domain.swipe.SwipeRuleContext
import com.gkdrulebuilder.android.domain.swipe.SwipeScreenSize
import com.gkdrulebuilder.android.domain.swipe.SwipeTriggerBounds
import com.gkdrulebuilder.android.domain.swipe.evaluateSwipeGuardrails
import com.gkdrulebuilder.android.domain.swipe.normalizeSwipeArgForCompare
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import java.util.Locale

private val OVERLAY_RESOURCE_SIGNALS = listOf(
    "shade",
    "mask",
    "hotarea",
    "hot_area",
    "click_area",
    "clickarea",
    "click_group",
    "ad_click",
    "splash_click",
)

private const val HIGH_RISK_AREA_RATIO = 0.35

private val DANGEROUS_CTA_WORDS = LinkedHashSet<String>().apply {
    addAll(RiskWords.DANGEROUS_CLICK_WORDS)
    addAll(
        listOf(
            "下载",
            "安装",
            "打开",
            "立即打开",
            "查看详情",
            "了解更多",
            "跳转",
            "购买",
        ),
    )
}.toList()

private val NEGATIVE_DISMISS_GUARD_RE = Regex(
    """(?:取消|关闭|跳过|暂不|拒绝|放弃|忽略|不感兴趣|不再提示|不了|稍后|以后再说|残忍拒绝|退出)""",
)

private val NON_CLICK_ACTIONS = setOf("back", "swipe", "none")
private val CENTER_CLICK_ACTIONS = setOf("clickCenter", "longClickCenter")

private val GENERIC_DISMISS_LABELS = setOf(
    "关闭",
    "取消",
    "跳过",
    "确定",
    "确认",
    "知道",
    "知道了",
    "不再提示",
    "close",
    "cancel",
    "skip",
    "ok",
)

private val SIGNAL_ATTR_NAME_CHAR = Regex("""[A-Za-z0-9_.]""")
private val HARDCODED_POSITION_ATTR_RE = Regex(
    """(?:^|[\s&|(,!])(?:left|top|right|bottom)\s*(?:=|!=|<|>|<=|>=)""",
)
private val DYNAMIC_COUNTDOWN_LITERAL_RE = Regex(
    """(?:^|[\s&|(])(?:text|desc)\s*=\s*(["'])((?:\\.|(?!\1).)*)\1""",
    RegexOption.DOT_MATCHES_ALL,
)
private val NON_GENERIC_CONTEXTUAL_TEXT_RE = Regex(
    """(?:^|[\s&|(])(?:text|desc)\s*(?:\^=|${'$'}=|\*=|=)\s*(["'])((?:\\.|(?!\1).)*)\1""",
    RegexOption.DOT_MATCHES_ALL,
)
private val NON_GENERIC_CONTEXTUAL_VID_RE = Regex(
    """(?:^|[\s&|(])vid\s*(?:\^=|${'$'}=|\*=|=)\s*(["'])((?:\\.|(?!\1).)*)\1""",
    RegexOption.DOT_MATCHES_ALL,
)
private val NON_GENERIC_CONTEXTUAL_ID_RE = Regex(
    """(?:^|[\s&|(])id\s*(?:\^=|${'$'}=|\*=|=)\s*(["'])((?:\\.|(?!\1).)*)\1""",
    RegexOption.DOT_MATCHES_ALL,
)
private val SEMANTIC_ATTR_RE = Regex(
    """(?:^|[\s&|(])(?:id|vid|text|desc)(?:\s*(?:=|!=|\^=|${'$'}=|\*=|~=)|\b)""",
)
private val ONLY_VID_ATTR_RE = Regex(
    """(?:^|[\s&|(])vid(?:\s*(?:=|!=|\^=|${'$'}=|\*=|~=)|\b)""",
)
private val ONLY_TEXT_DESC_ATTR_RE = Regex(
    """(?:^|[\s&|(])(?:text|desc)(?:\s*(?:=|!=|\^=|${'$'}=|\*=|~=)|\b)""",
)
private val ID_VALUE_RE = Regex(
    """(?:^|[\s&|(])id\s*(?:\^=|${'$'}=|\*=|=)\s*(["'])((?:\\.|(?!\1).)*)\1""",
    RegexOption.DOT_MATCHES_ALL,
)
private val GENERIC_FRAMEWORK_ID_RE = Regex(
    """^(?:android:id/|com\.android\.systemui:id/)""",
    RegexOption.IGNORE_CASE,
)
private val WEBVIEW_NAME_RE = Regex("webview", RegexOption.IGNORE_CASE)
private val DIGITS_ONLY_RE = Regex("""^[0-9]+$""")

data class RulePositionDeviation(
    val tier: String, // "exact" | "soft_drift" | "wrong_position"
    val evalX: Double,
    val evalY: Double,
    val targetX: Double,
    val targetY: Double,
    val dx: Double,
    val dy: Double,
    val distPx: Double,
    val shortSide: Double,
    val softDiagnostic: String? = null,
    val hardDiagnostic: String? = null,
)

data class RuleClickPositionAnalysis(
    val isPositionRule: Boolean,
    val hasGroupPosition: Boolean,
    val hasRulePosition: Boolean,
    val hasValidRulePosition: Boolean,
    val failureCodes: List<AiVerificationFailureCode>,
    val hardDiagnostics: List<String>,
    val softDiagnostics: List<String>,
    val report: PositionGuardrailReport?,
    val targetDeviation: RulePositionDeviation?,
    val positionTargetAccepted: Boolean,
)

private fun formatSignedPx(delta: Long): String =
    if (delta > 0L) "+$delta" else "$delta"

fun analyzeRuleClickPosition(
    snapshot: NormalizedSnapshot,
    group: AppRuleGroupDraft,
    rule: RuleDraft,
    hitNodes: List<NormalizedSnapshotNode>,
    options: AiCandidateVerificationOptions = AiCandidateVerificationOptions(),
): RuleClickPositionAnalysis {
    if (isEffectiveSwipeRule(group, rule)) {
        return RuleClickPositionAnalysis(
            isPositionRule = false,
            hasGroupPosition = false,
            hasRulePosition = false,
            hasValidRulePosition = false,
            failureCodes = emptyList(),
            hardDiagnostics = emptyList(),
            softDiagnostics = emptyList(),
            report = null,
            targetDeviation = null,
            positionTargetAccepted = false,
        )
    }

    val hasGroupPosition = group.position != null
    val hasRulePosition = rule.position != null
    if (!hasGroupPosition && !hasRulePosition) {
        val effectiveAction = getEffectiveAction(group, rule)
        val isNonClickAction = effectiveAction != null && effectiveAction in NON_CLICK_ACTIONS
        val desired = options.desiredOffsetPoint
        if (
            options.isClickPositionMode &&
            desired != null &&
            desired.x.isFinite() &&
            desired.y.isFinite() &&
            !isNonClickAction
        ) {
            val anchorNode = hitNodes.firstOrNull()
            if (anchorNode != null) {
                val cx = (anchorNode.attr.left + anchorNode.attr.right) / 2.0
                val cy = (anchorNode.attr.top + anchorNode.attr.bottom) / 2.0
                val shortSide = max(1, min(snapshot.screenWidth, snapshot.screenHeight)).toDouble()
                val dx = cx - desired.x
                val dy = cy - desired.y
                val distPx = hypot(dx, dy)
                val tier2Max = shortSide * 0.08
                if (distPx > tier2Max) {
                    val centerXR = Math.round(cx)
                    val centerYR = Math.round(cy)
                    val targetXR = Math.round(desired.x)
                    val targetYR = Math.round(desired.y)
                    val dxR = Math.round(dx)
                    val dyR = Math.round(dy)
                    val distR = Math.round(distPx)
                    val hardDiagnostic =
                        "点击偏移模式下缺少 position 字段，退化为点击节点中心 ($centerXR, $centerYR)，距目标落点 ($targetXR, $targetYR) 偏差 (Δx=${formatSignedPx(dxR)}px, Δy=${formatSignedPx(dyR)}px)，距离约 ${distR}px（超出短边 8% 阈值 ${Math.round(tier2Max)}px），请补充相对 position 坐标。"
                    return RuleClickPositionAnalysis(
                        isPositionRule = true,
                        hasGroupPosition = false,
                        hasRulePosition = false,
                        hasValidRulePosition = false,
                        failureCodes = listOf(AiVerificationFailureCode.WRONG_POSITION),
                        hardDiagnostics = listOf(hardDiagnostic),
                        softDiagnostics = emptyList(),
                        report = null,
                        targetDeviation = RulePositionDeviation(
                            tier = "wrong_position",
                            evalX = cx,
                            evalY = cy,
                            targetX = desired.x,
                            targetY = desired.y,
                            dx = dx,
                            dy = dy,
                            distPx = distPx,
                            shortSide = shortSide,
                            hardDiagnostic = hardDiagnostic,
                        ),
                        positionTargetAccepted = false,
                    )
                }
            }
            return RuleClickPositionAnalysis(
                isPositionRule = true,
                hasGroupPosition = false,
                hasRulePosition = false,
                hasValidRulePosition = false,
                failureCodes = listOf(AiVerificationFailureCode.INVALID_POSITION),
                hardDiagnostics = listOf(
                    "点击偏移模式下缺少 position 字段，退化为点击节点中心，请补充相对 position 坐标。",
                ),
                softDiagnostics = emptyList(),
                report = null,
                targetDeviation = null,
                positionTargetAccepted = false,
            )
        }
        return RuleClickPositionAnalysis(
            isPositionRule = false,
            hasGroupPosition = false,
            hasRulePosition = false,
            hasValidRulePosition = false,
            failureCodes = emptyList(),
            hardDiagnostics = emptyList(),
            softDiagnostics = emptyList(),
            report = null,
            targetDeviation = null,
            positionTargetAccepted = false,
        )
    }

    val failureCodes = LinkedHashSet<AiVerificationFailureCode>()
    val hardDiagnostics = mutableListOf<String>()
    val softDiagnostics = mutableListOf<String>()

    if (hasGroupPosition) {
        failureCodes.add(AiVerificationFailureCode.INVALID_POSITION)
        hardDiagnostics.add(
            "规则组级 position 会被 GKD v1.13+ 静默丢弃，必须写到规则级 rules[].position 并显式设置 action: \"clickCenter\"。",
        )
    }

    val ruleAction = rule.action
    val groupAction = group.action
    var hasActionConflict = false
    if (
        ruleAction != null &&
        ruleAction != "clickCenter" &&
        ruleAction != "longClickCenter"
    ) {
        hasActionConflict = true
        failureCodes.add(AiVerificationFailureCode.INVALID_POSITION)
        hardDiagnostics.add(
            "action \"$ruleAction\" 与点击偏移 position 冲突：请改用 \"clickCenter\"（或 \"longClickCenter\"）或移除 position。",
        )
    } else if (
        ruleAction == null &&
        groupAction != null &&
        groupAction != "clickCenter" &&
        groupAction != "longClickCenter"
    ) {
        hasActionConflict = true
        failureCodes.add(AiVerificationFailureCode.INVALID_POSITION)
        hardDiagnostics.add(
            "规则组级 action \"$groupAction\" 与点击偏移 position 冲突且组级 action 会被 GKD 静默忽略，请在规则级显式设置 action: \"clickCenter\"。",
        )
    }

    var report: PositionGuardrailReport? = null
    var targetDeviation: RulePositionDeviation? = null

    val rulePosition = rule.position
    if (rulePosition != null) {
        val resolved = resolvePositionDraft(
            ClickPositionDraftConfig(
                enabled = true,
                anchor = ClickPositionAnchor.CUSTOM,
                position = rulePosition,
            ),
        )
        if (!resolved.ok || resolved.position == null) {
            failureCodes.add(AiVerificationFailureCode.INVALID_POSITION)
            for (key in resolved.errorFields) {
                hardDiagnostics.add("position.$key 非法：${resolved.errors[key]}")
            }
        } else {
            val anchorForEval = hitNodes.firstOrNull()
            val posAnchor = detectPositionAnchor(resolved.position)
            if (anchorForEval != null || posAnchor == ClickPositionAnchor.SCREEN) {
                report = evaluatePositionGuardrails(
                    position = resolved.position,
                    snapshot = snapshot,
                    anchorNode = anchorForEval,
                    rule = rule,
                    group = group,
                )
                val evaluation = report.evaluation
                if (evaluation == null) {
                    failureCodes.add(AiVerificationFailureCode.INVALID_POSITION)
                    for (err in report.hardErrors) {
                        if (hasActionConflict && err.contains("与点击偏移 position 冲突")) {
                            continue
                        }
                        hardDiagnostics.add("点击偏移静态校验失败：$err")
                    }
                } else if (!evaluation.inBounds) {
                    failureCodes.add(AiVerificationFailureCode.POSITION_OUT_OF_BOUNDS)
                    hardDiagnostics.add(
                        "点击偏移落点越界：(${Math.round(evaluation.x)}, ${Math.round(evaluation.y)}) 超出屏幕 [0,${snapshot.screenWidth}] × [0,${snapshot.screenHeight}]。",
                    )
                } else {
                    for (warning in report.softWarnings) {
                        softDiagnostics.add("偏移风险：${warning.label}（${warning.reason}）")
                    }
                    val desired = options.desiredOffsetPoint
                    if (desired != null && desired.x.isFinite() && desired.y.isFinite()) {
                        val shortSide = max(
                            1,
                            min(snapshot.screenWidth, snapshot.screenHeight),
                        ).toDouble()
                        val dx = evaluation.x - desired.x
                        val dy = evaluation.y - desired.y
                        val distPx = hypot(dx, dy)
                        val tier1Max = shortSide * 0.04
                        val tier2Max = shortSide * 0.08
                        val evalXR = Math.round(evaluation.x)
                        val evalYR = Math.round(evaluation.y)
                        val targetXR = Math.round(desired.x)
                        val targetYR = Math.round(desired.y)
                        val distR = Math.round(distPx)
                        if (distPx <= tier1Max) {
                            targetDeviation = RulePositionDeviation(
                                tier = "exact",
                                evalX = evaluation.x,
                                evalY = evaluation.y,
                                targetX = desired.x,
                                targetY = desired.y,
                                dx = dx,
                                dy = dy,
                                distPx = distPx,
                                shortSide = shortSide,
                            )
                        } else if (distPx <= tier2Max) {
                            val pct = String.format(Locale.US, "%.1f", (distPx / shortSide) * 100.0)
                            val softDiag =
                                "偏移落点轻微漂移：实算落点 ($evalXR, $evalYR) 距目标 ($targetXR, $targetYR) 偏移约 ${distR}px（短边 $pct%），可在画布原地微调。"
                            softDiagnostics.add(softDiag)
                            targetDeviation = RulePositionDeviation(
                                tier = "soft_drift",
                                evalX = evaluation.x,
                                evalY = evaluation.y,
                                targetX = desired.x,
                                targetY = desired.y,
                                dx = dx,
                                dy = dy,
                                distPx = distPx,
                                shortSide = shortSide,
                                softDiagnostic = softDiag,
                            )
                        } else {
                            val dxR = Math.round(dx)
                            val dyR = Math.round(dy)
                            val hardDiag =
                                "偏移落点偏差过大：实算落点 ($evalXR, $evalYR)，目标落点 ($targetXR, $targetYR)，偏差 (Δx=${formatSignedPx(dxR)}px, Δy=${formatSignedPx(dyR)}px)，距离约 ${distR}px（超出短边 8% 阈值 ${Math.round(tier2Max)}px）。"
                            failureCodes.add(AiVerificationFailureCode.WRONG_POSITION)
                            hardDiagnostics.add(hardDiag)
                            targetDeviation = RulePositionDeviation(
                                tier = "wrong_position",
                                evalX = evaluation.x,
                                evalY = evaluation.y,
                                targetX = desired.x,
                                targetY = desired.y,
                                dx = dx,
                                dy = dy,
                                distPx = distPx,
                                shortSide = shortSide,
                                hardDiagnostic = hardDiag,
                            )
                        }
                    }
                }
            }
        }
    }

    val hasValidRulePosition =
        hasRulePosition &&
            !hasGroupPosition &&
            AiVerificationFailureCode.INVALID_POSITION !in failureCodes &&
            AiVerificationFailureCode.POSITION_OUT_OF_BOUNDS !in failureCodes &&
            report?.evaluation?.inBounds == true

    val positionTargetAccepted =
        hasValidRulePosition &&
            targetDeviation != null &&
            targetDeviation.tier != "wrong_position" &&
            hitNodes.size == 1

    return RuleClickPositionAnalysis(
        isPositionRule = true,
        hasGroupPosition = hasGroupPosition,
        hasRulePosition = hasRulePosition,
        hasValidRulePosition = hasValidRulePosition,
        failureCodes = failureCodes.toList(),
        hardDiagnostics = hardDiagnostics,
        softDiagnostics = softDiagnostics,
        report = report,
        targetDeviation = targetDeviation,
        positionTargetAccepted = positionTargetAccepted,
    )
}

fun verifyAiCandidates(
    snapshot: NormalizedSnapshot,
    candidates: List<AiRuleCandidate>,
    pickedNode: NormalizedSnapshotNode?,
    options: AiCandidateVerificationOptions = AiCandidateVerificationOptions(),
): List<AiCandidateVerification> {
    val expectedNode = pickedNode?.let { snapshot.nodeById[it.id] }
    return candidates.map { verifyCandidate(snapshot, it, expectedNode, options) }
}

private fun verifyCandidate(
    snapshot: NormalizedSnapshot,
    candidate: AiRuleCandidate,
    pickedNode: NormalizedSnapshotNode?,
    options: AiCandidateVerificationOptions,
): AiCandidateVerification {
    val candidateCodes = LinkedHashSet<AiVerificationFailureCode>()
    val candidateDiagnostics = mutableListOf<String>()
    val rules = mutableListOf<AiRuleVerification>()

    if (candidate.app.id != snapshot.appId) {
        candidateCodes.add(AiVerificationFailureCode.APP_MISMATCH)
        candidateDiagnostics.add(
            "规则 appId 是 ${candidate.app.id}，当前快照是 ${snapshot.appId}。",
        )
    }
    if (pickedNode == null) {
        candidateCodes.add(AiVerificationFailureCode.PICKED_NODE_MISSING)
        candidateDiagnostics.add(
            "没有可对照的用户选点，只能报告命中数量，不能判断是否点对。",
        )
    }

    val clickableAncestor = pickedNode?.let { findSafeClickableAncestor(snapshot, it) }
    val targetIds = pickedNode?.let {
        buildVisualTargetIds(snapshot, it, clickableAncestor)
    }

    for ((groupIndex, group) in candidate.app.groups.withIndex()) {
        for ((ruleIndex, rule) in group.rules.withIndex()) {
            val result = verifyRule(
                snapshot = snapshot,
                group = group,
                rule = rule,
                groupIndex = groupIndex,
                ruleIndex = ruleIndex,
                pickedNode = pickedNode,
                targetIds = targetIds,
                appIdMismatch = candidate.app.id != snapshot.appId,
                options = options,
            )
            rules.add(result)
            candidateCodes.addAll(result.failureCodes)
            for (diagnostic in result.diagnostics) {
                if (diagnostic !in candidateDiagnostics) {
                    candidateDiagnostics.add(diagnostic)
                }
            }
        }
    }

    if (rules.isEmpty()) {
        candidateCodes.add(AiVerificationFailureCode.MISSING_MATCHES)
        candidateDiagnostics.add("候选没有任何可验证的规则。")
    }

    val matchedNodeIds = uniqueSorted(rules.flatMap { it.hitNodeIds })
    val hitPickedNode =
        (targetIds != null && matchedNodeIds.any { it in targetIds }) ||
            rules.any { it.hitPickedNode }
    val extraNodeIds = uniqueSorted(rules.flatMap { it.extraNodeIds })

    val dangerousFailedRules = rules.filter { rule ->
        rule.failureCodes.contains(AiVerificationFailureCode.INVALID_SELECTOR) ||
            rule.failureCodes.contains(AiVerificationFailureCode.WRONG_TARGET) ||
            rule.failureCodes.contains(AiVerificationFailureCode.INVALID_POSITION) ||
            rule.failureCodes.contains(AiVerificationFailureCode.POSITION_OUT_OF_BOUNDS) ||
            rule.failureCodes.contains(AiVerificationFailureCode.WRONG_POSITION) ||
            (
                rule.failureCodes.contains(AiVerificationFailureCode.MULTI_HIT) &&
                    rule.extraNodeIds.isNotEmpty()
                )
    }
    for (badRule in dangerousFailedRules) {
        val badCodes = badRule.failureCodes.filter {
            it == AiVerificationFailureCode.INVALID_SELECTOR ||
                it == AiVerificationFailureCode.WRONG_TARGET ||
                it == AiVerificationFailureCode.INVALID_POSITION ||
                it == AiVerificationFailureCode.POSITION_OUT_OF_BOUNDS ||
                it == AiVerificationFailureCode.WRONG_POSITION ||
                it == AiVerificationFailureCode.MULTI_HIT
        }
        candidateDiagnostics.add(
            "第 ${badRule.groupIndex + 1} 组第 ${badRule.ruleIndex + 1} 条规则存在高危失败（${badCodes.joinToString("/") { it.wire }}），整候选判为不通过。",
        )
    }

    val allDisabled = rules.isNotEmpty() && rules.all { rule ->
        rule.status == AiVerificationStatus.FAIL &&
            rule.diagnostics.any { it.contains("enable=false") }
    }

    val status = when {
        candidate.app.id != snapshot.appId ||
            rules.isEmpty() ||
            dangerousFailedRules.isNotEmpty() ||
            allDisabled -> AiVerificationStatus.FAIL

        pickedNode == null -> AiVerificationStatus.UNKNOWN
        rules.any { it.status == AiVerificationStatus.PASS } -> AiVerificationStatus.PASS
        rules.any { it.status == AiVerificationStatus.UNKNOWN } -> AiVerificationStatus.UNKNOWN
        else -> AiVerificationStatus.FAIL
    }

    return AiCandidateVerification(
        candidateId = candidate.id,
        title = candidate.title,
        status = status,
        allRulesPass =
            rules.isNotEmpty() && rules.all { it.status == AiVerificationStatus.PASS },
        rules = rules,
        matchedNodeIds = matchedNodeIds,
        extraNodeIds = extraNodeIds,
        hitPickedNode = hitPickedNode,
        failureCodes = candidateCodes.toList(),
        diagnostics = uniqueStrings(candidateDiagnostics),
    )
}

private fun verifyRule(
    snapshot: NormalizedSnapshot,
    group: AppRuleGroupDraft,
    rule: RuleDraft,
    groupIndex: Int,
    ruleIndex: Int,
    pickedNode: NormalizedSnapshotNode?,
    targetIds: Set<Int>?,
    appIdMismatch: Boolean,
    options: AiCandidateVerificationOptions,
): AiRuleVerification {
    val failureCodes = LinkedHashSet<AiVerificationFailureCode>()
    val diagnostics = mutableListOf<String>()
    val matches = rule.matches.toList()
    val anyMatches = rule.anyMatches.orEmpty().toList()

    if (appIdMismatch) {
        failureCodes.add(AiVerificationFailureCode.APP_MISMATCH)
    }

    if (group.enable == false || rule.enable == false) {
        failureCodes.add(AiVerificationFailureCode.UNSATISFIED_CONDITION)
        diagnostics.add("规则或规则组 enable=false，已明确禁用。")
        return ruleResult(
            groupIndex = groupIndex,
            ruleIndex = ruleIndex,
            matches = matches,
            anyMatches = anyMatches,
            status = AiVerificationStatus.FAIL,
            hitNodes = emptyList(),
            pickedNode = pickedNode,
            targetIds = targetIds,
            failureCodes = failureCodes,
            diagnostics = diagnostics,
        )
    }

    val scope = describeActivityScope(snapshot, group, rule)
    if (scope.mismatch) {
        failureCodes.add(AiVerificationFailureCode.ACTIVITY_MISMATCH)
        diagnostics.add(scope.message)
    }
    if (hasVersionScope(group, rule)) {
        failureCodes.add(AiVerificationFailureCode.PARTIAL_SCOPE)
        diagnostics.add("规则包含版本范围条件，本地快照无法完整验证。")
    }

    if (matches.isEmpty() && anyMatches.isEmpty()) {
        failureCodes.add(AiVerificationFailureCode.MISSING_MATCHES)
        diagnostics.add("规则缺少 matches 和 anyMatches。")
        return ruleResult(
            groupIndex = groupIndex,
            ruleIndex = ruleIndex,
            matches = matches,
            anyMatches = anyMatches,
            status = AiVerificationStatus.FAIL,
            hitNodes = emptyList(),
            pickedNode = pickedNode,
            targetIds = targetIds,
            failureCodes = failureCodes,
            diagnostics = diagnostics,
        )
    }

    val validation = validateForVerification(
        snapshot = snapshot,
        group = group,
        rule = rule,
        matches = matches,
        anyMatches = anyMatches,
    )
    val hitNodes = validation.clickNodes
    val outsideTarget = if (targetIds == null) {
        hitNodes
    } else {
        hitNodes.filter { it.id !in targetIds }
    }

    if (
        validation.status == com.gkdrulebuilder.android.domain.rules.SelectorValidationStatus.INVALID ||
        !validation.unparsedMatches.isNullOrEmpty()
    ) {
        failureCodes.add(AiVerificationFailureCode.INVALID_SELECTOR)
        diagnostics.add(
            validation.diagnostics?.joinToString("；")?.takeIf { it.isNotBlank() }
                ?: "无法解析 selector：${validation.unparsedMatches?.joinToString("；") ?: "未知错误"}",
        )
    } else if (
        validation.status == com.gkdrulebuilder.android.domain.rules.SelectorValidationStatus.PARTIAL
    ) {
        failureCodes.add(AiVerificationFailureCode.PARTIAL_SCOPE)
        diagnostics.add(
            validation.diagnostics?.joinToString("；")?.takeIf { it.isNotBlank() }
                ?: "规则包含本地无法确认的条件。",
        )
    } else if (
        validation.status == com.gkdrulebuilder.android.domain.rules.SelectorValidationStatus.UNSATISFIED
    ) {
        val reason = validation.failureReason
        if (reason == "disabled") {
            failureCodes.add(AiVerificationFailureCode.UNSATISFIED_CONDITION)
            diagnostics.add(
                validation.diagnostics?.joinToString("；")?.takeIf { it.isNotBlank() }
                    ?: "规则或规则组 enable=false，已明确禁用。",
            )
        } else if (
            reason == "excluded" ||
            reason == "any_matches_miss" ||
            !validation.excludedMatches.isNullOrEmpty()
        ) {
            failureCodes.add(AiVerificationFailureCode.UNSATISFIED_CONDITION)
            diagnostics.add(
                validation.diagnostics?.joinToString("；")?.takeIf { it.isNotBlank() }
                    ?: "规则条件不满足：被 excludeMatches 否决，或 anyMatches 全部分支未命中。",
            )
        } else if (reason == "context_miss" || reason == "target_miss") {
            failureCodes.add(AiVerificationFailureCode.ZERO_HIT)
            diagnostics.add(
                validation.diagnostics?.joinToString("；")?.takeIf { it.isNotBlank() }
                    ?: "selector 在当前快照上没有命中任何节点。",
            )
        }
    }

    if (hitNodes.isEmpty()) {
        if (
            !failureCodes.contains(AiVerificationFailureCode.INVALID_SELECTOR) &&
            !failureCodes.contains(AiVerificationFailureCode.PARTIAL_SCOPE) &&
            !failureCodes.contains(AiVerificationFailureCode.UNSATISFIED_CONDITION) &&
            !failureCodes.contains(AiVerificationFailureCode.ZERO_HIT)
        ) {
            failureCodes.add(AiVerificationFailureCode.ZERO_HIT)
            diagnostics.add("selector 在当前快照上没有命中任何节点。")
        }
    } else if (hitNodes.size > 1) {
        if (outsideTarget.isNotEmpty()) {
            failureCodes.add(AiVerificationFailureCode.MULTI_HIT)
            diagnostics.add(
                "selector 命中 ${hitNodes.size} 个节点：${formatNodeList(hitNodes)}；需要收窄到唯一目标。",
            )
        } else {
            diagnostics.add(
                "selector 命中 ${hitNodes.size} 个节点，但都属于用户所选控件的视觉摞，按同一目标处理。",
            )
        }
    }

    val positionAnalysis = analyzeRuleClickPosition(
        snapshot = snapshot,
        group = group,
        rule = rule,
        hitNodes = hitNodes,
        options = options,
    )
    val usesDesiredOffsetPoint = positionAnalysis.isPositionRule &&
        options.desiredOffsetPoint != null &&
        options.desiredOffsetPoint.x.isFinite() &&
        options.desiredOffsetPoint.y.isFinite()

    if (pickedNode != null && outsideTarget.isNotEmpty() && !usesDesiredOffsetPoint) {
        failureCodes.add(AiVerificationFailureCode.WRONG_TARGET)
        diagnostics.add(
            "selector 命中了 ${formatNodeList(outsideTarget)}，但用户选的是 ${formatNode(pickedNode)}。",
        )
    }

    if (positionAnalysis.isPositionRule) {
        failureCodes.addAll(positionAnalysis.failureCodes)
        diagnostics.addAll(positionAnalysis.hardDiagnostics)
        diagnostics.addAll(positionAnalysis.softDiagnostics)
    }

    if (isEffectiveSwipeRule(group, rule)) {
        val effectiveAction = getEffectiveAction(group, rule)
        val effectiveSwipeArg = getEffectiveSwipeArg(group, rule)
        val effectivePosition = getEffectivePosition(group, rule)
        if (effectiveAction == "swipe" && effectiveSwipeArg == null) {
            failureCodes.add(AiVerificationFailureCode.SWIPE_INVALID)
            diagnostics.add(
                "滑动规则 action: swipe 缺少 swipeArg，必须在规则级提供 start/end/duration。",
            )
        }
        if (effectivePosition != null) {
            failureCodes.add(AiVerificationFailureCode.SWIPE_INVALID)
            diagnostics.add("滑动规则不能同时携带 position 坐标，请移除 position。")
        }
        if (effectiveSwipeArg != null) {
            val report = evaluateSwipeGuardrailsFor(
                swipeArg = effectiveSwipeArg,
                snapshot = snapshot,
                triggerNode = pickedNode,
                rule = rule,
                group = group,
            )
            for (hardError in report.hardErrors) {
                failureCodes.add(AiVerificationFailureCode.SWIPE_INVALID)
                diagnostics.add("滑动轨迹静态校验失败：$hardError")
            }
            for (warning in report.softWarnings) {
                diagnostics.add("滑动风险：${warning.label}（${warning.reason}）")
            }
        }
    }

    val hasHardPositionFailure =
        failureCodes.contains(AiVerificationFailureCode.INVALID_POSITION) ||
            failureCodes.contains(AiVerificationFailureCode.POSITION_OUT_OF_BOUNDS) ||
            failureCodes.contains(AiVerificationFailureCode.WRONG_POSITION)

    val status = when {
        failureCodes.contains(AiVerificationFailureCode.INVALID_SELECTOR) ||
            failureCodes.contains(AiVerificationFailureCode.SWIPE_INVALID) ||
            hasHardPositionFailure -> {
            AiVerificationStatus.FAIL
        }

        pickedNode == null -> AiVerificationStatus.UNKNOWN
        failureCodes.isEmpty() -> AiVerificationStatus.PASS
        failureCodes.contains(AiVerificationFailureCode.PARTIAL_SCOPE) -> {
            AiVerificationStatus.UNKNOWN
        }

        else -> AiVerificationStatus.FAIL
    }

    val effectiveTargetIds =
        if (
            positionAnalysis.positionTargetAccepted &&
            !failureCodes.contains(AiVerificationFailureCode.MULTI_HIT)
        ) {
            buildSet {
                if (targetIds != null) addAll(targetIds)
                hitNodes.forEach { add(it.id) }
            }
        } else {
            targetIds
        }

    return ruleResult(
        groupIndex = groupIndex,
        ruleIndex = ruleIndex,
        matches = matches,
        anyMatches = anyMatches,
        status = status,
        hitNodes = hitNodes,
        pickedNode = pickedNode,
        targetIds = effectiveTargetIds,
        failureCodes = failureCodes,
        diagnostics = diagnostics,
    )
}

private fun ruleResult(
    groupIndex: Int,
    ruleIndex: Int,
    matches: List<String>,
    anyMatches: List<String>,
    status: AiVerificationStatus,
    hitNodes: List<NormalizedSnapshotNode>,
    pickedNode: NormalizedSnapshotNode?,
    targetIds: Set<Int>?,
    failureCodes: Set<AiVerificationFailureCode>,
    diagnostics: List<String>,
): AiRuleVerification {
    val hitNodeIds = uniqueSorted(hitNodes.map { it.id })
    val acceptableIds = targetIds ?: pickedNode?.let { setOf(it.id) }
    return AiRuleVerification(
        groupIndex = groupIndex,
        ruleIndex = ruleIndex,
        matches = matches,
        anyMatches = anyMatches.takeIf { it.isNotEmpty() },
        status = status,
        hitCount = hitNodes.size,
        hitNodes = hitNodes.map(::toVerifiedNode),
        hitNodeIds = hitNodeIds,
        extraNodeIds = if (acceptableIds == null) {
            hitNodeIds
        } else {
            hitNodeIds.filter { it !in acceptableIds }
        },
        hitPickedNode =
            acceptableIds != null && hitNodeIds.any { it in acceptableIds },
        failureCodes = failureCodes.toList(),
        diagnostics = uniqueStrings(diagnostics),
    )
}

private fun validateForVerification(
    snapshot: NormalizedSnapshot,
    group: AppRuleGroupDraft,
    rule: RuleDraft,
    matches: List<String>,
    anyMatches: List<String>,
) = validateAppRuleAgainstSnapshot(
    snapshot,
    AppRuleDraft(
        id = snapshot.appId,
        name = "AI 候选验证",
        groups = listOf(
            AppRuleGroupDraft(
                key = 0,
                name = "verify",
                enable = group.enable,
                rules = listOf(
                    RuleDraft(
                        key = rule.key ?: 0,
                        matches = matches,
                        anyMatches = anyMatches.takeIf { it.isNotEmpty() },
                        excludeMatches = rule.excludeMatches,
                        excludeAllMatches = rule.excludeAllMatches,
                        enable = rule.enable,
                    ),
                ),
            ),
        ),
    ),
).first()

private data class ActivityScopeCheck(
    val mismatch: Boolean,
    val message: String,
)

private fun describeActivityScope(
    snapshot: NormalizedSnapshot,
    group: AppRuleGroupDraft,
    rule: RuleDraft,
): ActivityScopeCheck {
    val excludeActivityIds = rule.excludeActivityIds ?: group.excludeActivityIds
    if (
        excludeActivityIds != null &&
        !isExplicitEmptyList(excludeActivityIds) &&
        activityMatches(snapshot, excludeActivityIds)
    ) {
        return ActivityScopeCheck(
            mismatch = true,
            message = "规则排除当前 Activity：${formatScopeValue(excludeActivityIds)}，快照是 ${snapshot.activityId ?: "未知"}。",
        )
    }

    val activityIds = rule.activityIds ?: group.activityIds
    if (
        activityIds != null &&
        !isExplicitEmptyList(activityIds) &&
        !activityMatches(snapshot, activityIds)
    ) {
        return ActivityScopeCheck(
            mismatch = true,
            message = "规则限定 Activity：${formatScopeValue(activityIds)}，快照是 ${snapshot.activityId ?: "未知"}。",
        )
    }
    return ActivityScopeCheck(mismatch = false, message = "")
}

private fun activityMatches(
    snapshot: NormalizedSnapshot,
    value: StringOrList,
): Boolean {
    val snapshotActivityId = snapshot.activityId
    if (snapshotActivityId.isNullOrEmpty()) return false
    val rawIds = value.asList()
    if (rawIds.isEmpty()) return false
    return rawIds.any { rawId ->
        val trimmed = rawId.trim()
        if (trimmed.isEmpty()) return@any false
        val normalizedId = if (trimmed.startsWith(".")) {
            "${snapshot.appId}$trimmed"
        } else {
            trimmed
        }
        snapshotActivityId == normalizedId
    }
}

private fun isExplicitEmptyList(value: StringOrList): Boolean =
    value is StringOrList.Multiple && value.values.isEmpty()

private fun formatScopeValue(value: StringOrList): String =
    value.asList().joinToString(" | ")

private fun hasVersionScope(
    group: AppRuleGroupDraft,
    rule: RuleDraft,
): Boolean = listOf(
    group.versionCode != null,
    group.versionName != null,
    group.versionCodes != null,
    group.versionNames != null,
    group.excludeVersionCodes != null,
    group.excludeVersionNames != null,
    rule.versionCode != null,
    rule.versionName != null,
    rule.versionCodes != null,
    rule.versionNames != null,
    rule.excludeVersionCodes != null,
    rule.excludeVersionNames != null,
).any { it }

private fun formatNodeList(nodes: List<NormalizedSnapshotNode>): String {
    val visible = nodes.take(5).map(::formatNode)
    return if (nodes.size > visible.size) {
        "${visible.joinToString("、")} 等 ${nodes.size} 个"
    } else {
        visible.joinToString("、")
    }
}

private fun formatNode(node: NormalizedSnapshotNode): String {
    val label = firstNonEmpty(
        node.attr.text,
        node.attr.desc,
        node.attr.vid,
        node.attr.id,
    )
    val className = node.attr.name.substringAfterLast(".").ifEmpty { node.attr.name }
    return buildString {
        append("#${node.id} $className")
        if (label != null) append(" ${jsonStringLiteral(label)}")
    }
}

private fun toVerifiedNode(node: NormalizedSnapshotNode): AiVerifiedNode = AiVerifiedNode(
    id = node.id,
    className = node.attr.name,
    text = node.attr.text,
    desc = node.attr.desc,
    left = node.attr.left,
    top = node.attr.top,
    right = node.attr.right,
    bottom = node.attr.bottom,
)

private fun uniqueStrings(values: List<String>): List<String> =
    values.filter { it.isNotEmpty() }.distinct()

private fun uniqueSorted(values: List<Int>): List<Int> =
    values.distinct().sorted()

private fun getEffectiveAction(
    group: AppRuleGroupDraft,
    rule: RuleDraft,
): String? = rule.action ?: group.action

private fun getEffectiveSwipeArg(
    group: AppRuleGroupDraft,
    rule: RuleDraft,
): GkdSwipeArg? = rule.swipeArg ?: group.swipeArg

private fun getEffectivePosition(
    group: AppRuleGroupDraft,
    rule: RuleDraft,
): GkdPosition? = rule.position ?: group.position

private fun isEffectiveSwipeRule(
    group: AppRuleGroupDraft,
    rule: RuleDraft,
): Boolean =
    getEffectiveAction(group, rule) == "swipe" || getEffectiveSwipeArg(group, rule) != null

private fun nodeAreaRatio(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Double {
    val screenArea = max(
        1,
        snapshot.screenWidth * snapshot.screenHeight,
    ).toDouble()
    val width = if (node.attr.right > node.attr.left) {
        node.attr.right - node.attr.left
    } else {
        max(0, node.attr.width)
    }
    val height = if (node.attr.bottom > node.attr.top) {
        node.attr.bottom - node.attr.top
    } else {
        max(0, node.attr.height)
    }
    return (width.toDouble() * height.toDouble()) / screenArea
}

private fun isNodeInsideWebView(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean {
    var current: NormalizedSnapshotNode? = node
    var guard = 0
    while (current != null && guard < 128) {
        if (WEBVIEW_NAME_RE.containsMatchIn(current.attr.name)) return true
        current = if (current.pid >= 0) snapshot.nodeById[current.pid] else null
        guard += 1
    }
    return false
}

private fun isOverlayOrHotAreaNode(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean {
    if (nodeAreaRatio(snapshot, node) > HIGH_RISK_AREA_RATIO) return true
    val signals = listOfNotNull(node.attr.id, node.attr.vid, node.attr.desc)
        .joinToString(" ")
        .lowercase()
    return OVERLAY_RESOURCE_SIGNALS.any { it in signals }
}

private fun isDangerousCtaNode(node: NormalizedSnapshotNode): Boolean {
    val textLabel = listOfNotNull(node.attr.text, node.attr.desc)
        .joinToString(" ")
        .trim()
    if (textLabel.isEmpty()) return false
    if (
        NEGATIVE_DISMISS_GUARD_RE.containsMatchIn(textLabel) ||
        isSkipLikeText(textLabel)
    ) {
        return false
    }
    val lower = textLabel.lowercase()
    return DANGEROUS_CTA_WORDS.any { lower.contains(it.lowercase()) }
}

private fun resolveEffectiveDelay(
    group: AppRuleGroupDraft,
    rule: RuleDraft,
): Int = rule.actionDelay
    ?: rule.delay
    ?: group.actionDelay
    ?: group.delay
    ?: 0

private fun extractBracketContents(selector: String): List<String> {
    val contents = mutableListOf<String>()
    var inBracket = false
    var bracketStart = -1
    var quote: Char? = null
    var escaped = false
    var index = 0
    while (index < selector.length) {
        val char = selector[index]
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
        if (char == '"' || char == '\'') {
            quote = char
            index += 1
            continue
        }
        if (char == '[' && !inBracket) {
            inBracket = true
            bracketStart = index + 1
            index += 1
            continue
        }
        if (char == ']' && inBracket) {
            contents.add(selector.substring(bracketStart, index))
            inBracket = false
            bracketStart = -1
            index += 1
            continue
        }
        index += 1
    }
    return contents
}

private fun mapSelectorBrackets(
    selector: String,
    transform: (String) -> String,
): String {
    val out = StringBuilder()
    var inBracket = false
    var bracketStart = -1
    var quote: Char? = null
    var escaped = false
    var index = 0
    while (index < selector.length) {
        val char = selector[index]
        if (quote != null) {
            if (escaped) {
                escaped = false
            } else if (char == '\\') {
                escaped = true
            } else if (char == quote) {
                quote = null
            }
            if (!inBracket) out.append(char)
            index += 1
            continue
        }
        if (char == '"' || char == '\'') {
            quote = char
            if (!inBracket) out.append(char)
            index += 1
            continue
        }
        if (char == '[' && !inBracket) {
            inBracket = true
            bracketStart = index + 1
            index += 1
            continue
        }
        if (char == ']' && inBracket) {
            val inner = selector.substring(bracketStart, index)
            out.append('[').append(transform(inner)).append(']')
            inBracket = false
            bracketStart = -1
            index += 1
            continue
        }
        if (!inBracket) out.append(char)
        index += 1
    }
    if (inBracket && bracketStart >= 0) {
        out.append('[').append(selector.substring(bracketStart))
    }
    return out.toString()
}

private fun maskQuotedLiterals(text: String): String {
    val out = StringBuilder()
    var index = 0
    while (index < text.length) {
        val char = text[index]
        if (char == '"' || char == '\'') {
            val quote = char
            val start = index
            index += 1
            while (index < text.length) {
                if (text[index] == '\\' && index + 1 < text.length) {
                    index += 2
                    continue
                }
                if (text[index] == quote) {
                    index += 1
                    break
                }
                index += 1
            }
            val length = index - start
            if (length >= 2) {
                out.append(quote)
                repeat(max(0, length - 2)) { out.append(' ') }
                out.append(quote)
            } else {
                out.append(text.substring(start, index))
            }
        } else {
            out.append(char)
            index += 1
        }
    }
    return out.toString()
}

private data class AttrEqualsMatch(
    val matched: String,
    val quote: Char,
    val rawValue: String,
)

private fun matchAttrEquals(rest: String): AttrEqualsMatch? {
    var index = 0
    while (index < rest.length && rest[index].isWhitespace()) index += 1
    if (index >= rest.length || rest[index] != '=') return null
    index += 1
    while (index < rest.length && rest[index].isWhitespace()) index += 1
    if (index >= rest.length) return null
    val quote = rest[index]
    if (quote != '"' && quote != '\'') return null
    index += 1
    val valueStart = index
    while (index < rest.length) {
        val char = rest[index]
        if (char == '\\' && index + 1 < rest.length) {
            index += 2
            continue
        }
        if (char == quote) {
            val valueEnd = index
            index += 1
            return AttrEqualsMatch(
                matched = rest.substring(0, index),
                quote = quote,
                rawValue = rest.substring(valueStart, valueEnd),
            )
        }
        index += 1
    }
    return null
}

private fun isAttrNameChar(char: Char): Boolean =
    char in 'a'..'z' ||
        char in 'A'..'Z' ||
        char in '0'..'9' ||
        char == '_' ||
        char == '.'

private fun rewriteBracketAttrEquals(
    inner: String,
    attrName: String,
    replacer: (quote: String, value: String) -> String?,
): String {
    val out = StringBuilder()
    var index = 0
    val length = inner.length
    while (index < length) {
        val char = inner[index]
        if (char == '"' || char == '\'') {
            val quote = char
            out.append(char)
            index += 1
            while (index < length) {
                val cur = inner[index]
                out.append(cur)
                index += 1
                if (cur == '\\' && index < length) {
                    out.append(inner[index])
                    index += 1
                } else if (cur == quote) {
                    break
                }
            }
            continue
        }

        val prevChar = if (index > 0) inner[index - 1] else '\u0000'
        val isBoundary = !isAttrNameChar(prevChar)
        if (isBoundary && inner.startsWith(attrName, index)) {
            val afterName = index + attrName.length
            val nextChar = if (afterName < length) inner[afterName] else '\u0000'
            if (!isAttrNameChar(nextChar)) {
                val rest = inner.substring(afterName)
                val match = matchAttrEquals(rest)
                if (match != null) {
                    val replaced = replacer(match.quote.toString(), match.rawValue)
                    if (replaced != null) {
                        out.append(replaced)
                    } else {
                        out.append(attrName).append(match.matched)
                    }
                    index = afterName + match.matched.length
                    continue
                }
            }
        }

        out.append(char)
        index += 1
    }
    return out.toString()
}

private fun isGenericFrameworkId(idValue: String): Boolean =
    GENERIC_FRAMEWORK_ID_RE.containsMatchIn(idValue.trim())

private fun findBestMatchingIdNode(
    snapshot: NormalizedSnapshot,
    vidValue: String,
    visualTargetIds: Set<Int>?,
): NormalizedSnapshotNode? {
    val candidates = snapshot.nodes.filter { node ->
        val id = node.attr.id
        !id.isNullOrEmpty() &&
            (
                id == "${snapshot.appId}:id/$vidValue" ||
                    id.endsWith(":id/$vidValue") ||
                    id.endsWith("/$vidValue")
                )
    }
    if (candidates.isEmpty()) return null

    if (visualTargetIds != null) {
        candidates.firstOrNull { it.id in visualTargetIds }?.let { return it }
    }
    candidates.firstOrNull { it.attr.id == "${snapshot.appId}:id/$vidValue" }?.let {
        return it
    }
    candidates.firstOrNull { node ->
        val id = node.attr.id
        !id.isNullOrEmpty() && !isGenericFrameworkId(id)
    }?.let { return it }
    return candidates.firstOrNull()
}

fun repairAiCandidateSelector(
    selector: String,
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode? = null,
): AiSelectorRepairResult {
    var hasRepair = false
    val notes = mutableListOf<String>()

    val expectedNode = pickedNode?.let { snapshot.nodeById[it.id] }
    val clickableAncestor = expectedNode?.let { findSafeClickableAncestor(snapshot, it) }
    val visualTargetIds = expectedNode?.let {
        buildVisualTargetIds(snapshot, it, clickableAncestor)
    }

    val modified = mapSelectorBrackets(selector) { inner ->
        var next = rewriteBracketAttrEquals(inner, "vid") { quote, vidValue ->
            val hasRealVid = snapshot.nodes.any { it.attr.vid == vidValue }
            if (hasRealVid) return@rewriteBracketAttrEquals null

            val matchingNode = findBestMatchingIdNode(snapshot, vidValue, visualTargetIds)
            val matchingId = matchingNode?.attr?.id
            if (!matchingId.isNullOrEmpty()) {
                hasRepair = true
                notes.add(
                    "将不存在的 vid=\"$vidValue\" 纠正为真实存在的 id=\"$matchingId\"",
                )
                "id=$quote$matchingId$quote"
            } else {
                null
            }
        }

        next = rewriteBracketAttrEquals(next, "id") { quote, idValue ->
            val hasRealId = snapshot.nodes.any { it.attr.id == idValue }
            if (hasRealId) return@rewriteBracketAttrEquals null

            val vidMatches = snapshot.nodes.filter { it.attr.vid == idValue }
            val matchingNode = visualTargetIds?.let { targetIds ->
                vidMatches.firstOrNull { it.id in targetIds }
            } ?: vidMatches.firstOrNull()
            val matchingVid = matchingNode?.attr?.vid
            if (!matchingVid.isNullOrEmpty()) {
                hasRepair = true
                notes.add(
                    "将不存在的 id=\"$idValue\" 纠正为真实存在的 vid=\"$matchingVid\"",
                )
                "vid=$quote$matchingVid$quote"
            } else {
                null
            }
        }

        next
    }

    return AiSelectorRepairResult(
        selector = modified,
        repaired = hasRepair,
        note = uniqueStrings(notes).joinToString("；").takeIf { it.isNotEmpty() },
    )
}

fun repairAiCandidate(
    candidate: AiRuleCandidate,
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode? = null,
): AiRepairResult {
    var anyRepaired = false
    val allChanges = mutableListOf<String>()

    val nextGroups = candidate.app.groups.map { group ->
        val nextRules = group.rules.map { rule ->
            var ruleRepaired = false

            fun repairList(list: List<String>?): List<String>? {
                if (list == null) return null
                return list.map { selector ->
                    val result = repairAiCandidateSelector(selector, snapshot, pickedNode)
                    if (result.repaired) {
                        ruleRepaired = true
                        anyRepaired = true
                        result.note?.let(allChanges::add)
                        result.selector
                    } else {
                        selector
                    }
                }
            }

            val nextMatches = repairList(rule.matches)
            val nextAnyMatches = repairList(rule.anyMatches)
            val nextExcludeMatches = repairList(rule.excludeMatches)
            val nextExcludeAllMatches = repairList(rule.excludeAllMatches)

            val effectiveMatches = nextMatches.orEmpty()
            val effectiveAnyMatches = nextAnyMatches.orEmpty()
            val primarySelectors = effectiveMatches + effectiveAnyMatches
            val allFastQuerySelectors =
                primarySelectors +
                    nextExcludeMatches.orEmpty() +
                    nextExcludeAllMatches.orEmpty()

            var matchedNodes = emptyList<NormalizedSnapshotNode>()
            if (primarySelectors.isNotEmpty()) {
                val validation = validateAppRuleAgainstSnapshot(
                    snapshot,
                    AppRuleDraft(
                        id = snapshot.appId,
                        name = "repair-check",
                        groups = listOf(
                            AppRuleGroupDraft(
                                key = 0,
                                name = "check",
                                rules = listOf(
                                    RuleDraft(
                                        key = rule.key ?: 0,
                                        matches = effectiveMatches,
                                        anyMatches = effectiveAnyMatches.takeIf { it.isNotEmpty() },
                                        excludeMatches = nextExcludeMatches,
                                        excludeAllMatches = nextExcludeAllMatches,
                                    ),
                                ),
                            ),
                        ),
                    ),
                ).first()
                matchedNodes = validation.clickNodes + validation.supportNodes
            }

            val inWebView = matchedNodes.any { isNodeInsideWebView(snapshot, it) }
            var nextFastQuery = rule.fastQuery
            var nextMatchRoot = rule.matchRoot

            val effectiveFastQuery = rule.fastQuery ?: group.fastQuery
            if (effectiveFastQuery == true && allFastQuerySelectors.isNotEmpty()) {
                val hasIncompatibleSelector =
                    allFastQuerySelectors.any { !canSelectorFastQuery(it) }
                if (hasIncompatibleSelector || inWebView) {
                    nextFastQuery = false
                    ruleRepaired = true
                    anyRepaired = true
                    allChanges.add(
                        when {
                            inWebView && hasIncompatibleSelector ->
                                "选择器不满足 fastQuery 条件且命中节点位于 WebView 内，已将 fastQuery 纠正为 false"

                            inWebView ->
                                "命中节点位于 WebView 祖先链下，已将 fastQuery 纠正为 false"

                            else ->
                                "选择器不满足官方 fastQuery 条件（缺少右端精确 id/vid/text），已将 fastQuery 纠正为 false"
                        },
                    )
                }
            }

            if (
                (effectiveMatches.size >= 2 || inWebView) &&
                rule.matchRoot == null &&
                group.matchRoot == null
            ) {
                nextMatchRoot = true
                ruleRepaired = true
                anyRepaired = true
                allChanges.add(
                    when {
                        inWebView && effectiveMatches.size >= 2 ->
                            "多段 matches 且命中节点位于 WebView 内，已自动补充 matchRoot: true"

                        inWebView ->
                            "命中节点位于 WebView 祖先链下，已自动补充 matchRoot: true"

                        else ->
                            "多段 matches 跨分支匹配，已自动补充 matchRoot: true"
                    },
                )
            }

            if (!ruleRepaired) return@map rule

            rule.copy(
                matches = nextMatches ?: rule.matches,
                anyMatches = if (nextAnyMatches != null) nextAnyMatches else rule.anyMatches,
                excludeMatches = if (nextExcludeMatches != null) {
                    nextExcludeMatches
                } else {
                    rule.excludeMatches
                },
                excludeAllMatches = if (nextExcludeAllMatches != null) {
                    nextExcludeAllMatches
                } else {
                    rule.excludeAllMatches
                },
                fastQuery = if (nextFastQuery != null) nextFastQuery else rule.fastQuery,
                matchRoot = if (nextMatchRoot != null) nextMatchRoot else rule.matchRoot,
            )
        }

        if (
            group.fastQuery == true &&
            nextRules.isNotEmpty() &&
            nextRules.all { it.fastQuery == false }
        ) {
            anyRepaired = true
            group.copy(fastQuery = false, rules = nextRules)
        } else {
            group.copy(rules = nextRules)
        }
    }

    val uniqueChanges = uniqueStrings(allChanges)
    if (!anyRepaired) {
        return AiRepairResult(
            candidate = candidate,
            repaired = false,
            changes = emptyList(),
        )
    }

    val repairedSummary = if (candidate.summary.isNotEmpty()) {
        "${candidate.summary} (已自动纠偏: ${uniqueChanges.joinToString("，")})"
    } else {
        "(已自动纠偏: ${uniqueChanges.joinToString("，")})"
    }

    return AiRepairResult(
        candidate = candidate.copy(
            summary = repairedSummary,
            app = candidate.app.copy(groups = nextGroups),
        ),
        repaired = true,
        changes = uniqueChanges,
    )
}

private data class ScoredCandidateEntry(
    val candidate: AiRuleCandidate,
    val verification: AiCandidateVerification?,
    val score: Int,
    val originalIndex: Int,
)

private data class RankedCandidatesResult(
    val scored: List<ScoredCandidateEntry>,
    val rankedCandidates: List<AiRuleCandidate>,
    val verifications: List<AiCandidateVerification>,
    val bestPassed: Boolean,
    val bestScore: Int,
)

private fun scoreAndRankPreRepaired(
    snapshot: NormalizedSnapshot,
    candidates: List<AiRuleCandidate>,
    pickedNode: NormalizedSnapshotNode?,
    options: AiCandidateVerificationOptions,
): RankedCandidatesResult {
    val verifications = verifyAiCandidates(snapshot, candidates, pickedNode, options)
    val verificationByCandidateId = LinkedHashMap<String, AiCandidateVerification>()
    verifications.forEach { verificationByCandidateId[it.candidateId] = it }

    val scored = candidates.mapIndexed { originalIndex, candidate ->
        val verification = verificationByCandidateId[candidate.id]
        var score = 0

        if (verification != null) {
            if (verification.status == AiVerificationStatus.PASS) {
                score = if (verification.hitPickedNode) {
                    if (verification.extraNodeIds.isEmpty()) 100 else 75
                } else {
                    55
                }
            } else if (
                verification.status == AiVerificationStatus.UNKNOWN &&
                verification.failureCodes.contains(AiVerificationFailureCode.PICKED_NODE_MISSING)
            ) {
                val hasZeroHit =
                    verification.failureCodes.contains(AiVerificationFailureCode.ZERO_HIT)
                score = when {
                    verification.matchedNodeIds.size == 1 && !hasZeroHit -> 65
                    verification.matchedNodeIds.size > 1 && !hasZeroHit -> 50
                    hasZeroHit -> 10
                    else -> 0
                }
            } else {
                score = when {
                    verification.failureCodes.contains(AiVerificationFailureCode.ACTIVITY_MISMATCH) -> 45
                    verification.failureCodes.contains(AiVerificationFailureCode.WRONG_TARGET) -> 30
                    verification.failureCodes.contains(AiVerificationFailureCode.MULTI_HIT) -> 25
                    verification.failureCodes.contains(AiVerificationFailureCode.WRONG_POSITION) -> 20
                    verification.failureCodes.contains(AiVerificationFailureCode.ZERO_HIT) -> 10
                    else -> 0
                }
            }

            if (
                verification.status == AiVerificationStatus.PASS ||
                verification.status == AiVerificationStatus.UNKNOWN
            ) {
                score += executionReadinessAdjustment(
                    snapshot,
                    candidate,
                    verification,
                    options,
                )
            }

            if (verification.failureCodes.contains(AiVerificationFailureCode.PICKED_NODE_MISSING)) {
                score = min(score, 69)
            }
        }

        ScoredCandidateEntry(
            candidate = candidate,
            verification = verification,
            score = score,
            originalIndex = originalIndex,
        )
    }

    val sorted = scored.sortedWith(
        compareByDescending<ScoredCandidateEntry> { it.score }
            .thenBy { it.originalIndex },
    )
    val rankedCandidates = sorted.map { it.candidate }
    val rankedVerifications = sorted.mapNotNull { it.verification }
    val top = sorted.firstOrNull()
    val bestScore = top?.score ?: 0
    val bestPassed = top != null &&
        top.verification != null &&
        top.verification.status == AiVerificationStatus.PASS &&
        !top.verification.failureCodes.contains(AiVerificationFailureCode.PICKED_NODE_MISSING) &&
        bestScore >= 70

    return RankedCandidatesResult(
        scored = sorted,
        rankedCandidates = rankedCandidates,
        verifications = rankedVerifications,
        bestPassed = bestPassed,
        bestScore = bestScore,
    )
}

fun rerankAiCandidates(
    snapshot: NormalizedSnapshot,
    candidates: List<AiRuleCandidate>,
    pickedNode: NormalizedSnapshotNode?,
    options: AiCandidateVerificationOptions = AiCandidateVerificationOptions(),
): RerankedAiCandidatesResult {
    var repairedCount = 0
    val repairedCandidates = candidates.map { candidate ->
        val result = repairAiCandidate(candidate, snapshot, pickedNode)
        if (result.repaired) repairedCount += 1
        result.candidate
    }

    val ranked = scoreAndRankPreRepaired(
        snapshot,
        repairedCandidates,
        pickedNode,
        options,
    )

    return RerankedAiCandidatesResult(
        rankedCandidates = ranked.rankedCandidates,
        verifications = ranked.verifications,
        bestPassed = ranked.bestPassed,
        repairedCount = repairedCount,
    )
}

private data class CandidateRuleEntry(
    val group: AppRuleGroupDraft,
    val groupIndex: Int,
    val rule: RuleDraft,
    val ruleIndex: Int,
    val ruleVerification: AiRuleVerification?,
    val matches: List<String>,
    val anyMatches: List<String>,
    val allMatches: List<String>,
    val hitNodes: List<NormalizedSnapshotNode>,
    val primaryHitNode: NormalizedSnapshotNode?,
)

private fun collectCandidateRuleEntries(
    snapshot: NormalizedSnapshot,
    candidate: AiRuleCandidate,
    verification: AiCandidateVerification?,
): List<CandidateRuleEntry> {
    val entries = mutableListOf<CandidateRuleEntry>()
    for ((groupIndex, group) in candidate.app.groups.withIndex()) {
        for ((ruleIndex, rule) in group.rules.withIndex()) {
            val ruleVerification = verification?.rules?.firstOrNull {
                it.groupIndex == groupIndex && it.ruleIndex == ruleIndex
            }
            val matches = rule.matches
            val anyMatches = rule.anyMatches.orEmpty()
            val hitNodes = ruleVerification?.hitNodes.orEmpty().mapNotNull { verified ->
                snapshot.nodeById[verified.id]
            }
            entries.add(
                CandidateRuleEntry(
                    group = group,
                    groupIndex = groupIndex,
                    rule = rule,
                    ruleIndex = ruleIndex,
                    ruleVerification = ruleVerification,
                    matches = matches,
                    anyMatches = anyMatches,
                    allMatches = matches + anyMatches,
                    hitNodes = hitNodes,
                    primaryHitNode = hitNodes.firstOrNull(),
                ),
            )
        }
    }
    return entries
}

private fun hasHardcodedPositionAttrs(selectors: List<String>): Boolean =
    selectors.any { expr ->
        extractBracketContents(expr).any { inner ->
            val masked = maskQuotedLiterals(inner)
            HARDCODED_POSITION_ATTR_RE.containsMatchIn(masked)
        }
    }

private fun hasDynamicCountdownLiteral(selectors: List<String>): Boolean {
    for (expr in selectors) {
        for (inner in extractBracketContents(expr)) {
            for (match in DYNAMIC_COUNTDOWN_LITERAL_RE.findAll(inner)) {
                val value = match.groupValues.getOrNull(2)
                if (!value.isNullOrEmpty() && isDynamicCountdownText(value)) {
                    return true
                }
            }
        }
    }
    return false
}

private fun isBareGenericDismissText(value: String): Boolean {
    val trimmed = value.trim().lowercase()
    if (trimmed.isEmpty()) return true
    if (trimmed in GENERIC_DISMISS_LABELS) return true
    return isDynamicCountdownText(trimmed)
}

private fun collectContextualAnchorLiterals(snapshot: NormalizedSnapshot): List<String> {
    val seen = LinkedHashSet<String>()
    val out = mutableListOf<String>()
    for (node in snapshot.nodes) {
        if (!node.attr.visibleToUser) continue
        for (raw in listOf(node.attr.text, node.attr.desc)) {
            val value = raw?.trim()
            if (value.isNullOrEmpty() || value.length < 2 || value.length > 40) continue
            if (DIGITS_ONLY_RE.matches(value)) continue
            if (isBareGenericDismissText(value)) continue
            if (!seen.add(value)) continue
            out.add(value)
            if (out.size >= 6) return out
        }
    }
    return out
}

private fun hasNonGenericContextualAnchor(
    selectors: List<String>,
    anyMatches: List<String> = emptyList(),
): Boolean {
    for (expr in selectors + anyMatches) {
        for (inner in extractBracketContents(expr)) {
            for (match in NON_GENERIC_CONTEXTUAL_TEXT_RE.findAll(inner)) {
                val value = match.groupValues.getOrNull(2)
                if (!value.isNullOrEmpty() && !isBareGenericDismissText(value)) {
                    return true
                }
            }
            for (match in NON_GENERIC_CONTEXTUAL_VID_RE.findAll(inner)) {
                val value = match.groupValues.getOrNull(2)
                if (!value.isNullOrBlank()) return true
            }
            for (match in NON_GENERIC_CONTEXTUAL_ID_RE.findAll(inner)) {
                val value = match.groupValues.getOrNull(2)
                if (!value.isNullOrBlank() && !isGenericFrameworkId(value)) {
                    return true
                }
            }
        }
    }
    return false
}

private fun hasSemanticAttrInSelectors(selectors: List<String>): Boolean =
    selectors.any { expr ->
        extractBracketContents(expr).any { inner ->
            val masked = maskQuotedLiterals(inner)
            SEMANTIC_ATTR_RE.containsMatchIn(masked)
        }
    }

private fun hasOnlyGenericSystemId(selectors: List<String>): Boolean {
    val idMatches = mutableListOf<String>()
    var hasVid = false
    var hasTextDesc = false

    for (expr in selectors) {
        for (inner in extractBracketContents(expr)) {
            val masked = maskQuotedLiterals(inner)
            if (ONLY_VID_ATTR_RE.containsMatchIn(masked)) hasVid = true
            if (ONLY_TEXT_DESC_ATTR_RE.containsMatchIn(masked)) hasTextDesc = true
            for (match in ID_VALUE_RE.findAll(inner)) {
                val value = match.groupValues.getOrNull(2)
                if (!value.isNullOrEmpty()) idMatches.add(value)
            }
        }
    }

    return idMatches.isNotEmpty() &&
        !hasVid &&
        !hasTextDesc &&
        idMatches.all(::isGenericFrameworkId)
}

private fun hasIncompatibleFastQuery(
    snapshot: NormalizedSnapshot,
    entry: CandidateRuleEntry,
): Boolean {
    val effectiveFastQuery = entry.rule.fastQuery ?: entry.group.fastQuery
    if (effectiveFastQuery != true) return false
    val allSelectors =
        entry.allMatches +
            entry.rule.excludeMatches.orEmpty() +
            entry.rule.excludeAllMatches.orEmpty()
    if (allSelectors.any { !canSelectorFastQuery(it) }) return true
    return entry.hitNodes.any { isNodeInsideWebView(snapshot, it) }
}

fun assessAiAutoRepairNeed(
    snapshot: NormalizedSnapshot,
    reranked: RerankedAiCandidatesResult,
    pickedNode: NormalizedSnapshotNode?,
    options: AiCandidateVerificationOptions = AiCandidateVerificationOptions(),
): AiAutoRepairAssessment {
    val reasons = mutableListOf<String>()
    val topCandidate = reranked.rankedCandidates.firstOrNull()
    val topVerification = reranked.verifications.firstOrNull()

    if (topCandidate == null || topVerification == null) {
        reasons.add("未返回有效候选或未能完成本地快照静态验证")
        return AiAutoRepairAssessment(needsRepair = true, reasons = reasons)
    }

    if (!reranked.bestPassed) {
        when {
            topVerification.failureCodes.contains(AiVerificationFailureCode.ZERO_HIT) ->
                reasons.add("候选在当前快照中 0 命中")

            topVerification.failureCodes.contains(AiVerificationFailureCode.WRONG_POSITION) ->
                reasons.add("候选点击偏移实算落点与用户期望目标偏差过大（超过短边 8%）")

            topVerification.failureCodes.contains(AiVerificationFailureCode.POSITION_OUT_OF_BOUNDS) ->
                reasons.add("候选点击偏移落点超出屏幕物理边界")

            topVerification.failureCodes.contains(AiVerificationFailureCode.INVALID_POSITION) ->
                reasons.add("候选点击偏移 position 配置不合法（语法错误、组级 position、action 冲突或除零）")

            topVerification.failureCodes.contains(AiVerificationFailureCode.WRONG_TARGET) ->
                reasons.add("候选未命中用户选中的目标节点（错靶）")

            topVerification.failureCodes.contains(AiVerificationFailureCode.INVALID_SELECTOR) ->
                reasons.add("候选选择器语法无法解析")

            topVerification.failureCodes.contains(AiVerificationFailureCode.MULTI_HIT) ->
                reasons.add("候选命中多个非视觉摞节点，存在高误触风险")

            topVerification.failureCodes.contains(AiVerificationFailureCode.UNSATISFIED_CONDITION) ->
                reasons.add("候选被禁用（enable=false）或条件不满足（excludeMatches / anyMatches 未命中）")

            else ->
                reasons.add("首选候选未达到静态稳定性通过线（可能缺少锚点或含硬编码风险）")
        }
    }

    val entries = collectCandidateRuleEntries(snapshot, topCandidate, topVerification)
    val contextLiterals = collectContextualAnchorLiterals(snapshot)
    val targetLacksSelfKey =
        pickedNode == null ||
            (pickedNode.attr.id.isNullOrEmpty() && pickedNode.attr.vid.isNullOrEmpty())

    var flaggedCoords = false
    var flaggedUnclickable = false
    var flaggedOverlay = false
    var flaggedDangerousCta = false
    var flaggedCountdown = false
    var flaggedDynamicActivity = false
    var flaggedFastQuery = false
    var flaggedMissingAnchor = false
    var flaggedSwipeNoArg = false
    var flaggedSwipePosition = false
    var flaggedSwipeHard = false
    var flaggedPositionHard = false

    for (entry in entries) {
        val action = getEffectiveAction(entry.group, entry.rule)
        val isNonClickAction = action != null && action in NON_CLICK_ACTIONS
        val isCenterClick = action != null && action in CENTER_CLICK_ACTIONS
        val positionAnalysis = analyzeRuleClickPosition(
            snapshot = snapshot,
            group = entry.group,
            rule = entry.rule,
            hitNodes = entry.hitNodes,
            options = options,
        )
        val isValidPositionRule = positionAnalysis.hasValidRulePosition

        if (positionAnalysis.isPositionRule && !flaggedPositionHard && positionAnalysis.hardDiagnostics.isNotEmpty()) {
            flaggedPositionHard = true
            reasons.addAll(positionAnalysis.hardDiagnostics)
        }

        if (isEffectiveSwipeRule(entry.group, entry.rule)) {
            val effectiveSwipeArg = getEffectiveSwipeArg(entry.group, entry.rule)
            val effectivePosition = getEffectivePosition(entry.group, entry.rule)
            if (!flaggedSwipeNoArg && action == "swipe" && effectiveSwipeArg == null) {
                flaggedSwipeNoArg = true
                reasons.add(
                    "滑动规则 action: swipe 缺少 swipeArg，必须补全 start/end（无 null 键）与正整数 duration",
                )
            }
            if (!flaggedSwipePosition && effectivePosition != null) {
                flaggedSwipePosition = true
                reasons.add(
                    "滑动规则混带 position 坐标，必须移除 position（滑动与坐标点击互斥）",
                )
            }
            if (!flaggedSwipeHard && effectiveSwipeArg != null) {
                val report = evaluateSwipeGuardrailsFor(
                    swipeArg = effectiveSwipeArg,
                    snapshot = snapshot,
                    triggerNode = entry.primaryHitNode,
                    rule = entry.rule,
                    group = entry.group,
                )
                if (report.hardErrors.isNotEmpty()) {
                    flaggedSwipeHard = true
                    reasons.add(
                        "滑动轨迹静态校验失败：${report.hardErrors.joinToString("；")}",
                    )
                }
            }
        }

        if (!flaggedCoords && hasHardcodedPositionAttrs(entry.allMatches)) {
            flaggedCoords = true
            reasons.add(
                "规则硬编码了 left/top/right/bottom 屏幕像素坐标，换分辨率或弹窗位移易失效",
            )
        }

        if (
            !flaggedUnclickable &&
            !isNonClickAction &&
            !isCenterClick &&
            !isValidPositionRule &&
            entry.primaryHitNode != null &&
            !entry.primaryHitNode.attr.clickable
        ) {
            flaggedUnclickable = true
            reasons.add("实际点击目标 clickable=false 但未设置 action: \"clickCenter\"")
        }

        if (
            !flaggedOverlay &&
            !isNonClickAction &&
            !isValidPositionRule &&
            entry.hitNodes.any { isOverlayOrHotAreaNode(snapshot, it) }
        ) {
            flaggedOverlay = true
            reasons.add(
                "命中目标面积过大（>35%）或包含广告遮罩/热区关键词（shade/mask/hotArea/click_area 等），极易误触广告跳转",
            )
        }

        if (!flaggedDangerousCta && !isNonClickAction) {
            if (isValidPositionRule) {
                val ctaWarning = positionAnalysis.report?.softWarnings?.firstOrNull {
                    it.code == "dangerous-cta-at-point"
                }
                if (ctaWarning != null) {
                    flaggedDangerousCta = true
                    reasons.add("${ctaWarning.label}：${ctaWarning.reason}")
                }
            } else if (entry.hitNodes.any(::isDangerousCtaNode)) {
                flaggedDangerousCta = true
                reasons.add(
                    "命中目标包含下载/安装/打开/查看详情/跳转/购买等正向危险 CTA 文案，禁止作为点击目标",
                )
            }
        }

        if (!flaggedCountdown && hasDynamicCountdownLiteral(entry.allMatches)) {
            flaggedCountdown = true
            reasons.add(
                "选择器写死了动态倒计时数字，应改用前缀/后缀匹配（text^=/text$=）或稳定容器属性",
            )
        }

        val scopes = listOf(entry.group.activityIds, entry.rule.activityIds)
            .flatMap { it?.asList().orEmpty() }
            .filter { it.isNotEmpty() }
        if (!flaggedDynamicActivity && scopes.any(::isDynamicActivityId)) {
            flaggedDynamicActivity = true
            reasons.add("规则写死了带动态数字/匿名后缀的 activityIds，下次启动极易失效")
        }

        if (!flaggedFastQuery && hasIncompatibleFastQuery(snapshot, entry)) {
            flaggedFastQuery = true
            reasons.add(
                "规则开启了 fastQuery: true 但选择器不满足官方 fastQuery 条件或位于 WebView 内",
            )
        }

        if (
            !flaggedMissingAnchor &&
            targetLacksSelfKey &&
            contextLiterals.isNotEmpty() &&
            entry.allMatches.isNotEmpty() &&
            (
                !hasNonGenericContextualAnchor(entry.matches, entry.anyMatches) ||
                    hasOnlyGenericSystemId(entry.allMatches)
                )
        ) {
            flaggedMissingAnchor = true
            reasons.add(
                "缺少非泛用业务文案上下文锚点（例如 ${contextLiterals.take(3).joinToString(" / ") { jsonStringLiteral(it) }}），裸写泛用词或系统容器极易误触",
            )
        }
    }

    val passingCandidates = reranked.rankedCandidates.filterIndexed { index, _ ->
        reranked.verifications.getOrNull(index)?.status == AiVerificationStatus.PASS
    }
    if (
        !options.allowActionDelay &&
        passingCandidates.isNotEmpty() &&
        passingCandidates.all { candidate ->
            candidate.app.groups.any { group ->
                group.rules.any { rule -> resolveEffectiveDelay(group, rule) >= 1000 }
            }
        }
    ) {
        reasons.add(
            "所有通过验靶的候选均设置了 >=1000ms 的 actionDelay，3 秒开屏/弹窗会直接超时错过；首选测试版 A/B 必须去掉 actionDelay 实现立即点击",
        )
    }

    return AiAutoRepairAssessment(
        needsRepair = reasons.isNotEmpty(),
        reasons = uniqueStrings(reasons),
    )
}

private fun executionReadinessAdjustment(
    snapshot: NormalizedSnapshot,
    candidate: AiRuleCandidate,
    verification: AiCandidateVerification,
    options: AiCandidateVerificationOptions,
): Int {
    val entries = collectCandidateRuleEntries(snapshot, candidate, verification)
    if (entries.isEmpty()) return 0

    var delta = 0
    var unclickablePenalized = false
    var overlayPenalized = false
    var ctaPenalized = false
    var dynamicActivityPenalized = false
    var countdownPenalized = false
    var coordsPenalized = false
    var noSemanticPenalized = false
    var genericSystemIdPenalized = false
    var fastQueryPenalized = false
    var maxDelay = 0

    var rulesWithSelectors = 0
    var rulesWithAnchor = 0
    val appliedSwipeWarnings = LinkedHashSet<String>()
    val appliedPositionWarnings = LinkedHashSet<String>()
    var softDriftPenalized = false

    for (entry in entries) {
        val action = getEffectiveAction(entry.group, entry.rule)
        val isNonClickAction = action != null && action in NON_CLICK_ACTIONS
        val isCenterClick = action != null && action in CENTER_CLICK_ACTIONS
        val positionAnalysis = analyzeRuleClickPosition(
            snapshot = snapshot,
            group = entry.group,
            rule = entry.rule,
            hitNodes = entry.hitNodes,
            options = options,
        )
        val isValidPositionRule = positionAnalysis.hasValidRulePosition

        if (isEffectiveSwipeRule(entry.group, entry.rule)) {
            val effectiveSwipeArg = getEffectiveSwipeArg(entry.group, entry.rule)
            if (effectiveSwipeArg != null) {
                val report = evaluateSwipeGuardrailsFor(
                    swipeArg = effectiveSwipeArg,
                    snapshot = snapshot,
                    triggerNode = entry.primaryHitNode,
                    rule = entry.rule,
                    group = entry.group,
                )
                for (warning in report.softWarnings) {
                    if (!appliedSwipeWarnings.add(warning.code)) continue
                    delta += warning.penalty
                }
            }
        }

        if (isValidPositionRule && positionAnalysis.report != null) {
            for (warning in positionAnalysis.report.softWarnings) {
                if (!appliedPositionWarnings.add(warning.code)) continue
                delta += warning.penalty
            }
            if (!softDriftPenalized && positionAnalysis.targetDeviation?.tier == "soft_drift") {
                delta -= 5
                softDriftPenalized = true
            }
        }

        if (
            !unclickablePenalized &&
            !isNonClickAction &&
            !isCenterClick &&
            !isValidPositionRule &&
            entry.primaryHitNode != null &&
            !entry.primaryHitNode.attr.clickable
        ) {
            delta -= 30
            unclickablePenalized = true
        }

        if (
            !overlayPenalized &&
            !isNonClickAction &&
            !isValidPositionRule &&
            entry.hitNodes.any { isOverlayOrHotAreaNode(snapshot, it) }
        ) {
            delta -= 40
            overlayPenalized = true
        }

        if (
            !ctaPenalized &&
            !isNonClickAction &&
            !isValidPositionRule &&
            entry.hitNodes.any(::isDangerousCtaNode)
        ) {
            delta -= 45
            ctaPenalized = true
        }

        val scopes = listOf(entry.group.activityIds, entry.rule.activityIds)
            .flatMap { it?.asList().orEmpty() }
            .filter { it.isNotEmpty() }
        if (!dynamicActivityPenalized && scopes.any(::isDynamicActivityId)) {
            delta -= 15
            dynamicActivityPenalized = true
        }

        if (!countdownPenalized && hasDynamicCountdownLiteral(entry.allMatches)) {
            delta -= 20
            countdownPenalized = true
        }

        if (!coordsPenalized && hasHardcodedPositionAttrs(entry.allMatches)) {
            delta -= 40
            coordsPenalized = true
        }

        if (entry.allMatches.isNotEmpty()) {
            rulesWithSelectors += 1
            if (
                !noSemanticPenalized &&
                !hasSemanticAttrInSelectors(entry.allMatches)
            ) {
                delta -= 25
                noSemanticPenalized = true
            } else if (
                !genericSystemIdPenalized &&
                hasOnlyGenericSystemId(entry.allMatches)
            ) {
                delta -= 25
                genericSystemIdPenalized = true
            }

            if (hasNonGenericContextualAnchor(entry.matches, entry.anyMatches)) {
                rulesWithAnchor += 1
            }
        }

        if (!fastQueryPenalized && hasIncompatibleFastQuery(snapshot, entry)) {
            delta -= 25
            fastQueryPenalized = true
        }

        val effectiveDelay = resolveEffectiveDelay(entry.group, entry.rule)
        if (effectiveDelay > maxDelay) maxDelay = effectiveDelay
    }

    if (rulesWithSelectors > 0) {
        if (rulesWithAnchor == rulesWithSelectors) {
            delta += 12
        } else if (collectContextualAnchorLiterals(snapshot).isNotEmpty()) {
            delta -= 15
        }
    }

    if (!options.allowActionDelay && maxDelay >= 1000) {
        delta -= if (maxDelay >= 2000) 30 else 20
    }

    return delta
}

fun deduplicateCandidatesByRule(
    candidates: List<AiRuleCandidate>,
): List<AiRuleCandidate> {
    val seenFingerprints = LinkedHashSet<String>()
    val out = mutableListOf<AiRuleCandidate>()
    for (candidate in candidates) {
        val fingerprint = candidateCoreFingerprint(candidate)
        if (!seenFingerprints.add(fingerprint)) continue
        out.add(candidate)
    }
    return out
}

private fun candidateCoreFingerprint(candidate: AiRuleCandidate): String {
    val groups = buildJsonArray {
        for (group in candidate.app.groups) {
            add(
                buildJsonObject {
                    put("enable", group.enable.toJsonValue())
                    put("fastQuery", group.fastQuery.toJsonValue())
                    put("matchRoot", group.matchRoot.toJsonValue())
                    put("activityIds", group.activityIds?.toJsonElement() ?: JsonNull)
                    put(
                        "excludeActivityIds",
                        group.excludeActivityIds?.toJsonElement() ?: JsonNull,
                    )
                    put("action", group.action.toJsonValue())
                    put("swipeArg", group.swipeArg.toComparableSwipeJson())
                    put("position", group.position.toComparablePositionJson())
                    put("actionDelay", (group.actionDelay ?: group.delay).toJsonValue())
                    put(
                        "rules",
                        buildJsonArray {
                            for (rule in group.rules) {
                                add(
                                    buildJsonObject {
                                        put("enable", rule.enable.toJsonValue())
                                        put("matches", rule.matches.toJsonArrayValue())
                                        put(
                                            "anyMatches",
                                            rule.anyMatches.orEmpty().toJsonArrayValue(),
                                        )
                                        put(
                                            "excludeMatches",
                                            rule.excludeMatches.orEmpty().toJsonArrayValue(),
                                        )
                                        put(
                                            "excludeAllMatches",
                                            rule.excludeAllMatches.orEmpty().toJsonArrayValue(),
                                        )
                                        put("action", rule.action.toJsonValue())
                                        put(
                                            "swipeArg",
                                            rule.swipeArg.toComparableSwipeJson(),
                                        )
                                        put(
                                            "position",
                                            rule.position.toComparablePositionJson(),
                                        )
                                        put(
                                            "actionDelay",
                                            (rule.actionDelay ?: rule.delay).toJsonValue(),
                                        )
                                        put("fastQuery", rule.fastQuery.toJsonValue())
                                        put("matchRoot", rule.matchRoot.toJsonValue())
                                        put(
                                            "activityIds",
                                            rule.activityIds?.toJsonElement() ?: JsonNull,
                                        )
                                        put(
                                            "excludeActivityIds",
                                            rule.excludeActivityIds?.toJsonElement() ?: JsonNull,
                                        )
                                        put("preKeys", rule.preKeys.toJsonIntArrayValue())
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }
    }
    return buildJsonObject {
        put("id", candidate.app.id)
        put("groups", groups)
    }.toString()
}

private fun String?.toJsonValue(): JsonElement =
    this?.let(::JsonPrimitive) ?: JsonNull

private fun Boolean?.toJsonValue(): JsonElement =
    this?.let(::JsonPrimitive) ?: JsonNull

private fun Int?.toJsonValue(): JsonElement =
    this?.let(::JsonPrimitive) ?: JsonNull

private fun List<String>.toJsonArrayValue(): JsonArray =
    buildJsonArray { forEach { add(JsonPrimitive(it)) } }

private fun List<Int>?.toJsonIntArrayValue(): JsonElement {
    if (this == null) return JsonNull
    return buildJsonArray { forEach { add(JsonPrimitive(it)) } }
}

private fun GkdSwipeArg?.toComparableSwipeJson(): JsonElement =
    if (this == null) {
        JsonNull
    } else {
        normalizeSwipeArgForCompare(this)
    }

private fun GkdPosition?.toComparablePositionJson(): JsonElement =
    if (this == null) {
        JsonNull
    } else {
        normalizeSwipeArgForCompare(this.toJsonObject())
    }

private fun evaluateSwipeGuardrailsFor(
    swipeArg: GkdSwipeArg,
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
    rule: RuleDraft,
    group: AppRuleGroupDraft,
): SwipeGuardrailResult = evaluateSwipeGuardrails(
    swipeArg = swipeArg,
    screenSize = SwipeScreenSize(snapshot.screenWidth, snapshot.screenHeight),
    triggerBounds = triggerNode?.let {
        SwipeTriggerBounds(
            left = it.attr.left,
            top = it.attr.top,
            right = it.attr.right,
            bottom = it.attr.bottom,
            width = it.attr.width,
            height = it.attr.height,
        )
    },
    rule = rule.toSwipeRuleContext(),
    group = group.toSwipeRuleContext(),
)

private fun RuleDraft.toSwipeRuleContext(): SwipeRuleContext = SwipeRuleContext(
    activityIds = activityIds?.asList(),
    matchTime = matchTime?.toLong(),
    actionMaximum = actionMaximum?.toLong(),
    actionCd = actionCd?.toLong(),
    matches = matches,
    anyMatches = anyMatches.orEmpty(),
)

private fun AppRuleGroupDraft.toSwipeRuleContext(): SwipeRuleContext = SwipeRuleContext(
    activityIds = activityIds?.asList(),
    matchTime = matchTime?.toLong(),
    actionMaximum = actionMaximum?.toLong(),
    actionCd = actionCd?.toLong(),
)

private fun firstNonEmpty(vararg values: String?): String? =
    values.firstOrNull { !it.isNullOrEmpty() }

private fun jsonStringLiteral(value: String): String =
    JsonPrimitive(value).toString()

fun candidateHasPositionRule(candidate: AiRuleCandidate): Boolean =
    candidate.app.groups.any { group ->
        group.rules.any { rule ->
            !isEffectiveSwipeRule(group, rule) &&
                (rule.position != null || group.position != null)
        }
    }

fun collectCandidatePositionSummaries(
    candidate: AiRuleCandidate,
): List<CandidatePositionSummary> {
    val summaries = mutableListOf<CandidatePositionSummary>()
    for (group in candidate.app.groups) {
        for (rule in group.rules) {
            if (isEffectiveSwipeRule(group, rule)) continue
            val pos = rule.position ?: group.position ?: continue
            if (pos.entries().isEmpty()) continue
            summaries.add(
                CandidatePositionSummary(
                    action = getEffectiveAction(group, rule) ?: "clickCenter",
                    position = pos,
                    actionDelay = rule.actionDelay ?: rule.delay ?: group.actionDelay ?: group.delay,
                    actionCd = rule.actionCd ?: rule.cd ?: group.actionCd ?: group.cd,
                    matchRoot = rule.matchRoot ?: group.matchRoot,
                ),
            )
        }
    }
    return summaries
}

private fun findPrimaryPositionRuleIndex(candidate: AiRuleCandidate): Pair<Int, Int>? {
    for ((gIdx, group) in candidate.app.groups.withIndex()) {
        for ((rIdx, rule) in group.rules.withIndex()) {
            if (!isEffectiveSwipeRule(group, rule) && (rule.position != null || group.position != null)) {
                return gIdx to rIdx
            }
        }
    }
    if (candidate.app.groups.isNotEmpty() && candidate.app.groups[0].rules.isNotEmpty()) {
        return 0 to 0
    }
    return null
}

fun overrideAiCandidatePosition(
    candidate: AiRuleCandidate,
    nextPosition: GkdPosition,
): AiRuleCandidate {
    val target = findPrimaryPositionRuleIndex(candidate) ?: return candidate
    val (targetGroupIdx, targetRuleIdx) = target
    val group = candidate.app.groups[targetGroupIdx]
    val originalRule = group.rules[targetRuleIdx]
    val previousPosition = originalRule.position ?: group.position
    val resolvedAction =
        if (originalRule.action == "longClickCenter" || group.action == "longClickCenter") {
            "longClickCenter"
        } else {
            "clickCenter"
        }

    val nextGroups = candidate.app.groups.mapIndexed { gIdx, grp ->
        if (gIdx != targetGroupIdx) {
            grp
        } else {
            grp.copy(
                position = null,
                rules = grp.rules.mapIndexed { rIdx, rule ->
                    if (rIdx != targetRuleIdx) {
                        rule
                    } else {
                        rule.copy(
                            action = resolvedAction,
                            position = nextPosition,
                            swipeArg = null,
                        )
                    }
                },
            )
        }
    }

    return candidate.copy(
        app = candidate.app.copy(groups = nextGroups),
        originalPosition = candidate.originalPosition ?: previousPosition,
    )
}

fun restoreAiCandidatePosition(candidate: AiRuleCandidate): AiRuleCandidate {
    val originalPos = candidate.originalPosition ?: return candidate
    val target = findPrimaryPositionRuleIndex(candidate) ?: return candidate
    val (targetGroupIdx, targetRuleIdx) = target
    val group = candidate.app.groups[targetGroupIdx]
    val originalRule = group.rules[targetRuleIdx]
    val resolvedAction =
        if (originalRule.action == "longClickCenter" || group.action == "longClickCenter") {
            "longClickCenter"
        } else {
            "clickCenter"
        }

    val nextGroups = candidate.app.groups.mapIndexed { gIdx, grp ->
        if (gIdx != targetGroupIdx) {
            grp
        } else {
            grp.copy(
                rules = grp.rules.mapIndexed { rIdx, rule ->
                    if (rIdx != targetRuleIdx) {
                        rule
                    } else {
                        rule.copy(
                            action = resolvedAction,
                            position = originalPos,
                            swipeArg = null,
                        )
                    }
                },
            )
        }
    }
    return candidate.copy(app = candidate.app.copy(groups = nextGroups))
}
