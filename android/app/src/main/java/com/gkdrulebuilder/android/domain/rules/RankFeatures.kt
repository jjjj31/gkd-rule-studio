package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.buildVisualTargetIds

val RANK_FEATURE_NAMES: List<String> = listOf(
    "baseScore",
    "riskScore",
    "rankAdjustment",
    "rankPenalty",
    "hitCount",
    "uniqueHit",
    "clickedPicked",
    "clickedClickableAncestor",
    "clickedVisualStack",
    "offTarget",
    "noClick",
    "planSimple",
    "planParentChild",
    "planSibling",
    "planContextSibling",
    "planMatchesChain",
    "planAncestorDescendant",
    "conditionCount",
    "hasText",
    "hasDesc",
    "hasId",
    "hasVid",
    "hasClickable",
    "hasWidth",
    "hasHeight",
    "hasChildCount",
    "hasIndex",
    "hasDepth",
    "hasVisible",
    "matchCount",
    "matchLength",
    "orCount",
    "atCount",
    "targetClickable",
    "targetChildCount",
    "targetDepth",
    "targetAreaRatio",
    "targetHasText",
    "targetHasDesc",
    "targetHasId",
    "targetHasVid",
    "strategyStructural",
    "strategyNarrowing",
    "strategyVisibleFallback",
    "strategyAncestorFallback",
    "strategyExactStable",
    "structuralCondition",
    "conditionsPerMatch",
)

data class RankContext(
    val snapshot: NormalizedSnapshot,
    val pickedNode: NormalizedSnapshotNode,
    val clickableAncestor: NormalizedSnapshotNode?,
    val visualTargetIds: Set<Int>,
    val screenArea: Double,
)

fun createRankContext(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode,
    clickableAncestor: NormalizedSnapshotNode?,
): RankContext = RankContext(
    snapshot = snapshot,
    pickedNode = pickedNode,
    clickableAncestor = clickableAncestor,
    visualTargetIds = buildVisualTargetIds(
        snapshot = snapshot,
        pickedNode = pickedNode,
        clickableAncestor = clickableAncestor,
    ),
    screenArea = maxOf(
        1.0,
        snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble(),
    ),
)

private val OR_PATTERN = Regex("""\|\|""")

fun extractRankFeatures(
    candidate: SelectorCandidate,
    context: RankContext,
): List<Double> {
    val selectorValidation = validateSelectorPlan(context.snapshot, candidate.plan)
    val clickedIds = selectorValidation.clickNodes.map { it.id }
    val unique = clickedIds.size == 1
    val clickedPicked = unique && clickedIds[0] == context.pickedNode.id
    val clickedAncestor = context.clickableAncestor != null &&
        clickedIds.contains(context.clickableAncestor.id)
    val insideStack = clickedIds.isNotEmpty() &&
        clickedIds.all { context.visualTargetIds.contains(it) }
    val offTarget = clickedIds.isNotEmpty() && !insideStack && !clickedAncestor

    val selectors = collectSimpleSelectors(candidate.plan)
    val conditions = selectors.flatMap { it.conditions }
    val attrs = conditions.mapTo(HashSet()) { it.attr }
    val matches = candidate.rule.matches
    val matchText = matches.joinToString(" ")
    val target = context.pickedNode
    val targetArea = maxOf(0, target.attr.width).toDouble() *
        maxOf(0, target.attr.height).toDouble()
    val orCount = OR_PATTERN.findAll(matchText).count()
    val atCount = matchText.count { it == '@' }

    val featureMap = linkedMapOf<String, Double>(
        "baseScore" to candidate.baseScore / 100.0,
        "riskScore" to candidate.risk.finalScore / 100.0,
        "rankAdjustment" to candidate.actionPlan.rankAdjustment / 100.0,
        "rankPenalty" to (candidate.rankPenalty) / 100.0,
        "hitCount" to minOf(selectorValidation.hitCount, 5) / 5.0,
        "uniqueHit" to if (unique) 1.0 else 0.0,
        "clickedPicked" to if (clickedPicked) 1.0 else 0.0,
        "clickedClickableAncestor" to if (clickedAncestor) 1.0 else 0.0,
        "clickedVisualStack" to if (insideStack) 1.0 else 0.0,
        "offTarget" to if (offTarget) 1.0 else 0.0,
        "noClick" to if (clickedIds.isEmpty()) 1.0 else 0.0,
        "planSimple" to if (candidate.plan is SelectorPlan.Simple) 1.0 else 0.0,
        "planParentChild" to if (candidate.plan is SelectorPlan.ParentChild) 1.0 else 0.0,
        "planSibling" to if (candidate.plan is SelectorPlan.Sibling) 1.0 else 0.0,
        "planContextSibling" to if (candidate.plan is SelectorPlan.ContextSibling) 1.0 else 0.0,
        "planMatchesChain" to if (candidate.plan is SelectorPlan.MatchesChain) 1.0 else 0.0,
        "planAncestorDescendant" to if (candidate.plan is SelectorPlan.AncestorDescendant) 1.0 else 0.0,
        "conditionCount" to minOf(conditions.size, 10) / 10.0,
        "hasText" to if (attrs.contains(SelectorAttr.TEXT)) 1.0 else 0.0,
        "hasDesc" to if (attrs.contains(SelectorAttr.DESC)) 1.0 else 0.0,
        "hasId" to if (attrs.contains(SelectorAttr.ID)) 1.0 else 0.0,
        "hasVid" to if (attrs.contains(SelectorAttr.VID)) 1.0 else 0.0,
        "hasClickable" to if (attrs.contains(SelectorAttr.CLICKABLE)) 1.0 else 0.0,
        "hasWidth" to if (attrs.contains(SelectorAttr.WIDTH)) 1.0 else 0.0,
        "hasHeight" to if (attrs.contains(SelectorAttr.HEIGHT)) 1.0 else 0.0,
        "hasChildCount" to if (attrs.contains(SelectorAttr.CHILD_COUNT)) 1.0 else 0.0,
        "hasIndex" to if (attrs.contains(SelectorAttr.INDEX)) 1.0 else 0.0,
        "hasDepth" to if (attrs.contains(SelectorAttr.DEPTH)) 1.0 else 0.0,
        "hasVisible" to if (attrs.contains(SelectorAttr.VISIBLE_TO_USER)) 1.0 else 0.0,
        "matchCount" to minOf(matches.size, 3) / 3.0,
        "matchLength" to minOf(matchText.length, 200) / 200.0,
        "orCount" to minOf(orCount, 4) / 4.0,
        "atCount" to minOf(atCount, 2) / 2.0,
        "targetClickable" to if (target.attr.clickable) 1.0 else 0.0,
        "targetChildCount" to minOf(target.attr.childCount, 5) / 5.0,
        "targetDepth" to minOf(target.attr.depth, 30) / 30.0,
        "targetAreaRatio" to minOf(targetArea / context.screenArea, 1.0),
        "targetHasText" to if (!target.attr.text.isNullOrEmpty()) 1.0 else 0.0,
        "targetHasDesc" to if (!target.attr.desc.isNullOrEmpty()) 1.0 else 0.0,
        "targetHasId" to if (!target.attr.id.isNullOrEmpty()) 1.0 else 0.0,
        "targetHasVid" to if (!target.attr.vid.isNullOrEmpty()) 1.0 else 0.0,
        "strategyStructural" to if (candidate.strategyName == MvpStrategyName.STRUCTURAL_TARGET_FALLBACK) 1.0 else 0.0,
        "strategyNarrowing" to if (candidate.strategyName == MvpStrategyName.AMBIGUOUS_TARGET_NARROWING) 1.0 else 0.0,
        "strategyVisibleFallback" to if (candidate.strategyName == MvpStrategyName.VISIBLE_NODE_FALLBACK) 1.0 else 0.0,
        "strategyAncestorFallback" to if (candidate.strategyName == MvpStrategyName.CLICKABLE_ANCESTOR_FALLBACK) 1.0 else 0.0,
        "strategyExactStable" to if (
            candidate.strategyName == MvpStrategyName.EXACT_VID ||
            candidate.strategyName == MvpStrategyName.EXACT_ID
        ) {
            1.0
        } else {
            0.0
        },
        "structuralCondition" to if (
            attrs.contains(SelectorAttr.CHILD_COUNT) ||
            attrs.contains(SelectorAttr.WIDTH) ||
            attrs.contains(SelectorAttr.HEIGHT) ||
            attrs.contains(SelectorAttr.INDEX) ||
            attrs.contains(SelectorAttr.DEPTH)
        ) {
            1.0
        } else {
            0.0
        },
        "conditionsPerMatch" to minOf(
            conditions.size.toDouble() / maxOf(1, matches.size).toDouble(),
            10.0,
        ) / 10.0,
    )

    return RANK_FEATURE_NAMES.map { featureMap.getValue(it) }
}

private fun collectSimpleSelectors(plan: SelectorPlan): List<SimpleSelector> = when (plan) {
    is SelectorPlan.Simple -> listOf(plan.selector)
    is SelectorPlan.ParentChild -> listOf(plan.parent, plan.child)
    is SelectorPlan.Sibling -> listOf(plan.target, plan.neighbor)
    is SelectorPlan.ContextSibling -> listOf(plan.context, plan.target)
    is SelectorPlan.MatchesChain -> listOf(plan.context, plan.target)
    is SelectorPlan.AncestorDescendant -> listOf(plan.ancestor, plan.descendant)
}
