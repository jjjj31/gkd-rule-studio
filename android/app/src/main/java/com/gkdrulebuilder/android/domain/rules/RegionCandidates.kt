package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NodePickResult
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.buildVisualTargetIds
import com.gkdrulebuilder.android.domain.core.canSelectorFastQuery
import com.gkdrulebuilder.android.domain.core.isClickWithinVisualTarget
import com.gkdrulebuilder.android.domain.core.nodeArea
import com.gkdrulebuilder.android.domain.core.pickExistingNode

private const val SAME_REGION_OFF_TARGET_PENALTY = 30
private const val STRONG_TARGET_BASE_SCORE = 70
private const val POSITION_DANGEROUS_POINT_NOTE =
    "偏移落点疑似下载、打开、详情或广告热区，请调整落点避开危险控件。"

private val STRATEGY_STABILITY_TIER = mapOf(
    MvpStrategyName.STABLE_RESOURCE_SEMANTIC to 1,
    MvpStrategyName.EXACT_ID to 2,
    MvpStrategyName.EXACT_VID to 2,
    MvpStrategyName.TYPE_PLUS_EXACT_ATTR to 2,
    MvpStrategyName.TEXT_SKIP_GUARDED to 2,
    MvpStrategyName.CLICK_PARENT_BY_CHILD_ID_VID to 2,
)

private val SAFE_CLICKABLE_RESOURCE_PATTERN = Regex("""(skip|close|cancel)""")

private fun isPositionRiskNote(note: String): Boolean =
    note.startsWith("偏移硬阻断：") ||
        note.startsWith("偏移风险：") ||
        note.startsWith("点击偏移草稿尚不完整") ||
        note == POSITION_DANGEROUS_POINT_NOTE

/**
 * 仅点击偏移草稿（坐标/基准）变化时，以 O(N) 轻量更新已有候选的规则级 position、
 * action、风险说明与评分，避免重跑全树选择器生成。
 */
fun reapplyPositionDraftToCandidates(
    candidates: List<SelectorCandidate>,
    snapshot: NormalizedSnapshot,
    ruleSettings: RuleSettings,
): List<SelectorCandidate> {
    if (!isClickPositionEnabled(ruleSettings) || candidates.isEmpty()) {
        return candidates.toList()
    }
    val resolved = resolvePositionDraft(ruleSettings.positionDraft)
    val configuredActivityIds = parseActivityIdsSetting(ruleSettings.activityIds)
    val allowNoActivityIds = configuredActivityIds.isEmpty() &&
        ruleSettings.matchTime != null &&
        ruleSettings.matchTime <= 30000 &&
        ruleSettings.actionMaximum == 1 &&
        (ruleSettings.resetMatch == "app" || ruleSettings.resetMatch == "match")
    val configuredActivityValue = StringOrList.from(configuredActivityIds)
    val invalidDraftNote = if (resolved.ok) {
        null
    } else {
        val details = resolved.errors.keys.sorted()
            .joinToString("；") { key -> "$key：${resolved.errors[key]}" }
        "点击偏移草稿尚不完整，暂不生成 position：$details"
    }

    return candidates.map { candidate ->
        val hadDangerousPointPenalty = candidate.actionPlan.riskNotes.contains(
            POSITION_DANGEROUS_POINT_NOTE,
        )
        val baseRankAdjustment =
            candidate.actionPlan.rankAdjustment + if (hadDangerousPointPenalty) 60 else 0
        val nextRiskNotes = candidate.actionPlan.riskNotes
            .filterNot(::isPositionRiskNote)
            .toMutableList()
        var nextRankAdjustment = baseRankAdjustment

        val preferredAction = if (
            ruleSettings.action == "longClickCenter" ||
            (
                ruleSettings.action.isNullOrEmpty() &&
                    (
                        candidate.rule.action == "longClickCenter" ||
                            candidate.actionPlan.action == "longClickCenter"
                        )
                )
        ) {
            "longClickCenter"
        } else {
            "clickCenter"
        }

        val nextActionPlan: RuleActionPlan
        val nextRule: RuleDraft

        if (resolved.ok && resolved.position != null) {
            val anchorNode = candidate.validation.clickNodes.firstOrNull()
            val effectiveActivityList =
                (candidate.actionPlan.activityIds ?: candidate.rule.activityIds ?: configuredActivityValue)
                    ?.asList()
            val report = evaluatePositionGuardrails(
                position = resolved.position,
                snapshot = snapshot,
                anchorNode = anchorNode,
                rule = PositionRuleContext(
                    action = preferredAction,
                    activityIds = effectiveActivityList,
                    matchTime = candidate.actionPlan.matchTime?.toLong(),
                    actionMaximum = candidate.actionPlan.actionMaximum?.toLong(),
                    actionCd = candidate.actionPlan.actionCd?.toLong(),
                    matches = if (candidate.rule.matches.isNotEmpty()) {
                        candidate.rule.matches
                    } else {
                        serializePlan(candidate.plan)
                    },
                ),
            )
            if (report.softWarnings.any { it.code == "dangerous-cta-at-point" }) {
                nextRankAdjustment -= 60
                nextRiskNotes.add(POSITION_DANGEROUS_POINT_NOTE)
            }
            for (err in report.hardErrors) {
                nextRiskNotes.add("偏移硬阻断：$err")
            }
            for (warning in report.softWarnings) {
                nextRiskNotes.add("偏移风险：${warning.label}（${warning.reason}）")
            }
            nextActionPlan = candidate.actionPlan.copy(
                action = preferredAction,
                swipeArg = null,
                position = resolved.position,
                rankAdjustment = nextRankAdjustment,
                riskNotes = nextRiskNotes,
            )
            nextRule = candidate.rule.copy(
                action = preferredAction,
                swipeArg = null,
                position = resolved.position,
            )
        } else {
            if (invalidDraftNote != null) {
                nextRiskNotes.add(invalidDraftNote)
            }
            val fallbackAction = ruleSettings.action?.takeIf { it.isNotEmpty() }
            nextActionPlan = candidate.actionPlan.copy(
                action = fallbackAction,
                swipeArg = null,
                position = null,
                rankAdjustment = nextRankAdjustment,
                riskNotes = nextRiskNotes,
            )
            nextRule = candidate.rule.copy(
                action = fallbackAction,
                swipeArg = null,
                position = null,
            )
        }

        val nextRisk = scoreCandidate(
            baseScore = candidate.baseScore,
            snapshot = snapshot,
            plan = candidate.plan,
            rule = nextRule,
            validation = candidate.validation,
            allowNoActivityIds = allowNoActivityIds,
        )

        candidate.copy(
            actionPlan = nextActionPlan,
            rule = nextRule,
            risk = nextRisk,
            riskNotes = nextRiskNotes,
        )
    }
}

fun generateRegionSelectorCandidates(
    snapshot: NormalizedSnapshot,
    ruleSettings: RuleSettings,
    pickResult: NodePickResult,
    extraFeatureNodes: List<NormalizedSnapshotNode> = emptyList(),
): List<SelectorCandidate> {
    val isSwipeMode = ruleSettings.action == "swipe"
    val isPositionMode = isClickPositionEnabled(ruleSettings)
    val isAnchorLocked = isSwipeMode || isPositionMode
    val normalizedExtras = normalizeExtraFeatureNodes(pickResult, extraFeatureNodes)
    val visualTargetIds = buildVisualTargetIds(
        snapshot = snapshot,
        pickedNode = pickResult.pickedNode,
        clickableAncestor = if (isPositionMode) null else pickResult.clickableAncestor,
    )
    val primary = generateForPick(snapshot, ruleSettings, pickResult)
    val sameRegionNodes = findSameRegionNodes(snapshot, pickResult.pickedNode, isAnchorLocked)
    val sameRegionCandidates = sameRegionNodes.flatMap { node ->
        val nodePick = pickExistingNode(snapshot, node)
        generateForPick(snapshot, ruleSettings, nodePick).map { candidate ->
            markSameRegionCandidate(
                snapshot = snapshot,
                candidate = candidate,
                node = node,
                primaryPick = pickResult,
                visualTargetIds = visualTargetIds,
            )
        }
    }
    val baseCandidates = sortCandidates(
        snapshot = snapshot,
        candidates = dedupeCandidates(primary + sameRegionCandidates),
        visualTargetIds = visualTargetIds,
        pickedNodeId = pickResult.pickedNode.id,
        pickedIsWeak = !hasTargetSignal(pickResult.pickedNode),
        isAnchorLocked = isAnchorLocked,
        isPositionMode = isPositionMode,
    )
    val finalCandidates = if (normalizedExtras.isNotEmpty()) {
        applyExtraFeaturesToCandidates(
            candidates = baseCandidates,
            snapshot = snapshot,
            ruleSettings = ruleSettings,
            extraFeatureNodes = normalizedExtras,
        )
    } else {
        baseCandidates
    }
    return finalCandidates.toList()
}

fun resolveBestExtraFeatureSelectors(
    snapshot: NormalizedSnapshot,
    featureNode: NormalizedSnapshotNode,
    ruleSettings: RuleSettings,
): List<String> {
    val featurePick = pickExistingNode(snapshot, featureNode)
    val featureSettings = ruleSettings.copy(
        action = "swipe",
        swipeDraft = null,
        positionDraft = null,
    )
    val candidates = generateSelectorCandidates(
        GenerationContext(
            snapshot = snapshot,
            ruleSettings = featureSettings,
            pickedNode = featurePick.pickedNode,
            ancestors = featurePick.ancestors,
            siblings = featurePick.siblings,
            clickableAncestor = featurePick.clickableAncestor,
            nearbyTextNodes = featurePick.nearbyTextNodes,
        ),
    )
    val best = candidates.firstOrNull()
    return best?.rule?.matches?.filter { it.isNotEmpty() }.orEmpty()
}

private fun normalizeExtraFeatureNodes(
    pickResult: NodePickResult,
    extraFeatureNodes: List<NormalizedSnapshotNode>,
): List<NormalizedSnapshotNode> {
    if (extraFeatureNodes.isEmpty()) return emptyList()
    val seen = linkedSetOf(pickResult.pickedNode.id)
    val list = mutableListOf<NormalizedSnapshotNode>()
    for (node in extraFeatureNodes) {
        if (!seen.add(node.id)) continue
        list.add(node)
    }
    return list
}

private fun applyExtraFeaturesToCandidates(
    candidates: List<SelectorCandidate>,
    snapshot: NormalizedSnapshot,
    ruleSettings: RuleSettings,
    extraFeatureNodes: List<NormalizedSnapshotNode>,
): List<SelectorCandidate> {
    if (extraFeatureNodes.isEmpty() || candidates.isEmpty()) return candidates
    val extraSelectors = mutableListOf<String>()
    val extraSelectorSet = linkedSetOf<String>()
    for (featureNode in extraFeatureNodes) {
        for (selector in resolveBestExtraFeatureSelectors(snapshot, featureNode, ruleSettings)) {
            if (extraSelectorSet.add(selector)) {
                extraSelectors.add(selector)
            }
        }
    }
    if (extraSelectors.isEmpty()) return candidates

    val allowNoActivityIds = ruleSettings.matchTime != null &&
        ruleSettings.matchTime <= 8000 &&
        ruleSettings.actionMaximum == 1
    val extraLabels = extraFeatureNodes.joinToString("、") { "#${it.id}" }

    val updated = candidates.map { candidate ->
        val mergedMatches = mutableListOf<String>()
        val seenSelector = linkedSetOf<String>()
        for (selector in extraSelectors) {
            if (seenSelector.add(selector)) mergedMatches.add(selector)
        }
        for (selector in candidate.rule.matches) {
            if (seenSelector.add(selector)) mergedMatches.add(selector)
        }
        val primaryLast = candidate.rule.matches.lastOrNull()
        if (primaryLast != null && mergedMatches.lastOrNull() != primaryLast) {
            val index = mergedMatches.indexOf(primaryLast)
            if (index >= 0) mergedMatches.removeAt(index)
            mergedMatches.add(primaryLast)
        }

        val canFastQuery = candidate.rule.fastQuery == true &&
            mergedMatches.all { canSelectorFastQuery(it) }
        val nextRule = candidate.rule.copy(
            matches = mergedMatches,
            fastQuery = if (canFastQuery) true else null,
        )
        val nextActionPlan = candidate.actionPlan.copy(
            fastQuery = if (canFastQuery) true else null,
        )
        val nextValidation = validateAppRuleAgainstSnapshot(
            snapshot,
            AppRuleDraft(
                id = snapshot.appId,
                name = snapshot.appInfo?.name ?: snapshot.appId,
                groups = listOf(
                    AppRuleGroupDraft(
                        key = 0,
                        name = candidate.groupName,
                        rules = listOf(nextRule),
                    ),
                ),
            ),
        ).first()
        val nextRisk = scoreCandidate(
            baseScore = candidate.baseScore,
            snapshot = snapshot,
            plan = candidate.plan,
            rule = nextRule,
            validation = nextValidation,
            allowNoActivityIds = allowNoActivityIds,
        )
        candidate.copy(
            rule = nextRule,
            actionPlan = nextActionPlan,
            validation = nextValidation,
            risk = nextRisk,
            debugReasons = listOf("联合补充特征 $extraLabels（AND 必须同时出现）") +
                candidate.debugReasons,
        )
    }
    return if (isClickPositionEnabled(ruleSettings)) {
        reapplyPositionDraftToCandidates(updated, snapshot, ruleSettings)
    } else {
        updated
    }
}

private fun generateForPick(
    snapshot: NormalizedSnapshot,
    ruleSettings: RuleSettings,
    pickResult: NodePickResult,
): List<SelectorCandidate> = generateSelectorCandidates(
    GenerationContext(
        snapshot = snapshot,
        ruleSettings = ruleSettings,
        pickedNode = pickResult.pickedNode,
        ancestors = pickResult.ancestors,
        siblings = pickResult.siblings,
        clickableAncestor = pickResult.clickableAncestor,
        nearbyTextNodes = pickResult.nearbyTextNodes,
    ),
)

private fun findSameRegionNodes(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode,
    isSwipeMode: Boolean,
): List<NormalizedSnapshotNode> {
    val visualRegion = findCompactVisualRegion(snapshot, pickedNode)
    val comparator = Comparator<NormalizedSnapshotNode> { a, b ->
        if (!isSwipeMode && b.attr.clickable != a.attr.clickable) {
            return@Comparator if (b.attr.clickable) 1 else -1
        }
        val bStable = hasStableSignal(b)
        val aStable = hasStableSignal(a)
        if (bStable != aStable) {
            return@Comparator if (bStable) 1 else -1
        }
        b.attr.depth - a.attr.depth
    }
    return snapshot.nodes
        .filter { it.id != pickedNode.id }
        .filter { it.attr.visibleToUser }
        .filter(::hasUsefulSelectorSignal)
        .filter { sameBounds(it, pickedNode) || isInsideVisualRegion(it, visualRegion) }
        .sortedWith(comparator)
        .take(12)
}

private fun markSameRegionCandidate(
    snapshot: NormalizedSnapshot,
    candidate: SelectorCandidate,
    node: NormalizedSnapshotNode,
    primaryPick: NodePickResult,
    visualTargetIds: Set<Int>,
): SelectorCandidate {
    val clickedIds = selectorClickIds(snapshot, candidate)
    val offTarget = clickedIds.isNotEmpty() &&
        !isClickWithinVisualTarget(clickedIds, visualTargetIds)
    return candidate.copy(
        id = "same-region-${node.id}-${candidate.id}",
        title = "同框节点 #${node.id} · ${candidate.title}",
        rankPenalty = if (offTarget) {
            maxOf(candidate.rankPenalty, SAME_REGION_OFF_TARGET_PENALTY)
        } else {
            candidate.rankPenalty
        },
        debugReasons = listOf("同框节点 #${node.id} ${node.attr.name}") +
            (
                if (offTarget) {
                    listOf("点击目标 #${clickedIds.joinToString(",")} 与用户所选 #${primaryPick.pickedNode.id} 的视觉摞不同，排序降权")
                } else {
                    emptyList()
                }
                ) +
            candidate.debugReasons,
    )
}

private fun dedupeCandidates(candidates: List<SelectorCandidate>): List<SelectorCandidate> {
    val seen = HashSet<String>()
    return candidates.filter { candidate ->
        seen.add(candidateDedupeKey(candidate))
    }
}

private fun sortCandidates(
    snapshot: NormalizedSnapshot,
    candidates: List<SelectorCandidate>,
    visualTargetIds: Set<Int>,
    pickedNodeId: Int,
    pickedIsWeak: Boolean,
    isAnchorLocked: Boolean,
    isPositionMode: Boolean,
): List<SelectorCandidate> = candidates.sortedWith(
    Comparator { a, b ->
        val bRank = visualTargetRank(
            snapshot,
            b,
            visualTargetIds,
            pickedNodeId,
            pickedIsWeak,
            isAnchorLocked,
            isPositionMode,
        )
        val aRank = visualTargetRank(
            snapshot,
            a,
            visualTargetIds,
            pickedNodeId,
            pickedIsWeak,
            isAnchorLocked,
            isPositionMode,
        )
        if (aRank != bRank) return@Comparator aRank - bRank
        val bTier = candidateStabilityTier(b)
        val aTier = candidateStabilityTier(a)
        if (aTier != bTier) return@Comparator aTier - bTier
        val bScore = effectiveScore(b)
        val aScore = effectiveScore(a)
        if (bScore != aScore) return@Comparator bScore - aScore
        if (b.risk.finalScore != a.risk.finalScore) {
            return@Comparator b.risk.finalScore - a.risk.finalScore
        }
        if (b.baseScore != a.baseScore) {
            return@Comparator b.baseScore - a.baseScore
        }
        b.risk.penaltyScore - a.risk.penaltyScore
    },
)

private fun candidateStabilityTier(candidate: SelectorCandidate): Int {
    val baseTier = STRATEGY_STABILITY_TIER[candidate.strategyName] ?: 3
    if (
        candidate.strategyName == MvpStrategyName.EXACT_ID ||
        candidate.strategyName == MvpStrategyName.EXACT_VID
    ) {
        val conditions = if (candidate.plan is SelectorPlan.Simple) {
            (candidate.plan as SelectorPlan.Simple).selector.conditions
        } else {
            emptyList()
        }
        val resCond = conditions.firstOrNull {
            it.attr == SelectorAttr.ID || it.attr == SelectorAttr.VID
        }
        val hasTextGuard = conditions.any {
            it.attr == SelectorAttr.TEXT || it.attr == SelectorAttr.DESC
        }
        val resVal = resCond?.value as? String ?: ""
        if (isObfuscatedResourceId(resVal)) {
            return 4
        }
        if (
            !hasTextGuard &&
            (
                resVal.startsWith("android:id/") ||
                    resVal.startsWith("miui:id/") ||
                    isHighCollisionGenericResource(resVal)
                )
        ) {
            return 3
        }
    }
    return baseTier
}

private fun visualTargetRank(
    snapshot: NormalizedSnapshot,
    candidate: SelectorCandidate,
    visualTargetIds: Set<Int>,
    pickedNodeId: Int,
    pickedIsWeak: Boolean,
    isAnchorLocked: Boolean,
    isPositionMode: Boolean,
): Int {
    val clickedIds = selectorClickIds(snapshot, candidate)
    if (clickedIds.isEmpty()) return 9

    val unique = clickedIds.size == 1
    val exact = unique && clickedIds[0] == pickedNodeId
    val insideCount = clickedIds.count { visualTargetIds.contains(it) }
    val inside = insideCount == clickedIds.size
    val strong = candidate.baseScore >= STRONG_TARGET_BASE_SCORE
    val pickedNode = snapshot.nodeById[pickedNodeId]
    val pickedClickable = pickedNode?.attr?.clickable == true
    val hasSafeClickableInVisualTarget = !pickedClickable &&
        visualTargetIds.any { id ->
            val node = snapshot.nodeById[id]
            node != null && isSafeClickableVisualTarget(snapshot, node)
        }

    if (!isAnchorLocked && hasSafeClickableInVisualTarget && inside && strong && unique) {
        val clickedNode = snapshot.nodeById[clickedIds[0]]
        if (clickedNode != null && isSafeClickableVisualTarget(snapshot, clickedNode)) {
            return 0
        }
        if (exact) return 1
    }

    if (exact && strong && (!pickedIsWeak || isPositionMode)) return 0
    if (inside && strong) return if (unique) 1 else 2
    if (exact) return 3
    if (inside) return if (unique) 4 else 5
    if (insideCount > 0) return 6
    return if (unique) 7 else 8
}

private fun isSafeClickableVisualTarget(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean {
    if (!node.attr.clickable || !node.attr.visibleToUser) return false
    val screenArea = maxOf(
        1.0,
        snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble(),
    )
    if (nodeArea(node) / screenArea > 0.15) return false
    val res = "${node.attr.id.orEmpty()} ${node.attr.vid.orEmpty()}".lowercase()
    if (
        res.contains("shade") ||
        res.contains("mask") ||
        res.contains("hotarea") ||
        res.contains("hot_area") ||
        res.contains("click_area") ||
        res.contains("clickarea") ||
        res.contains("click_group")
    ) {
        return false
    }
    return SAFE_CLICKABLE_RESOURCE_PATTERN.containsMatchIn(res)
}

private fun selectorClickIds(
    snapshot: NormalizedSnapshot,
    candidate: SelectorCandidate,
): List<Int> = validateSelectorPlan(snapshot, candidate.plan).clickNodes.map { it.id }

private fun hasTargetSignal(node: NormalizedSnapshotNode): Boolean =
    !node.attr.text.isNullOrEmpty() ||
        !node.attr.desc.isNullOrEmpty() ||
        !node.attr.id.isNullOrEmpty() ||
        !node.attr.vid.isNullOrEmpty() ||
        node.attr.clickable

private fun effectiveScore(candidate: SelectorCandidate): Int = maxOf(
    0,
    minOf(
        140,
        candidate.risk.finalScore +
            candidate.actionPlan.rankAdjustment -
            candidate.rankPenalty,
    ),
)

private fun sameBounds(
    a: NormalizedSnapshotNode,
    b: NormalizedSnapshotNode,
): Boolean = a.attr.left == b.attr.left &&
    a.attr.top == b.attr.top &&
    a.attr.right == b.attr.right &&
    a.attr.bottom == b.attr.bottom

private fun findCompactVisualRegion(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode,
): NormalizedSnapshotNode {
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    val maxRegionArea = maxOf(nodeArea(pickedNode) * 16.0, 180000.0)
    var current: NormalizedSnapshotNode = pickedNode
    var best = pickedNode

    while (current.pid >= 0) {
        val parent = snapshot.nodeById[current.pid] ?: break
        val area = nodeArea(parent)
        if (area <= maxRegionArea && area / screenArea <= 0.18) {
            best = parent
            current = parent
            continue
        }
        break
    }
    return best
}

private fun isInsideVisualRegion(
    node: NormalizedSnapshotNode,
    region: NormalizedSnapshotNode,
): Boolean {
    if (node.id == region.id) return false
    return node.attr.left >= region.attr.left &&
        node.attr.top >= region.attr.top &&
        node.attr.right <= region.attr.right &&
        node.attr.bottom <= region.attr.bottom
}

private fun hasUsefulSelectorSignal(node: NormalizedSnapshotNode): Boolean =
    hasStableSignal(node) ||
        !node.attr.text.isNullOrEmpty() ||
        !node.attr.desc.isNullOrEmpty() ||
        node.attr.clickable

private fun hasStableSignal(node: NormalizedSnapshotNode): Boolean =
    !node.attr.id.isNullOrEmpty() || !node.attr.vid.isNullOrEmpty()
