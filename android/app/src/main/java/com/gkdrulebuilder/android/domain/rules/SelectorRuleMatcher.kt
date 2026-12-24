package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.matchGkdSelectorString

private data class OrderedMatchResult(
    val clickIds: List<Int>,
    val supportIds: List<Int>,
    val unparsed: Boolean,
    val unparsedReason: String?,
    val canFastQuery: Boolean,
)

private fun buildDfsOrder(snapshot: NormalizedSnapshot): Map<Int, Int> {
    val order = HashMap<Int, Int>()
    val root = snapshot.nodes.firstOrNull { it.pid < 0 } ?: snapshot.nodes.firstOrNull() ?: return order
    val stack = root.children.mapNotNull { snapshot.nodeById[it] }.toMutableList()
    stack.reverse()
    val visited = HashSet<Int>()
    var index = 0
    while (stack.isNotEmpty()) {
        val node = stack.removeAt(stack.lastIndex)
        if (!visited.add(node.id)) continue
        order[node.id] = index
        index += 1
        val children = node.children.mapNotNull { snapshot.nodeById[it] }
        for (i in children.lastIndex downTo 0) {
            stack.add(children[i])
        }
    }
    return order
}

private fun matchSelectorOrdered(
    snapshot: NormalizedSnapshot,
    expr: String,
): OrderedMatchResult {
    val result = matchGkdSelectorString(snapshot, expr)
    if (result.unparsed) {
        return OrderedMatchResult(
            clickIds = result.clickIds,
            supportIds = result.supportIds,
            unparsed = true,
            unparsedReason = result.unparsedReason,
            canFastQuery = result.canFastQuery,
        )
    }
    val dfsOrder = buildDfsOrder(snapshot)
    val clickIds = result.clickIds.sortedWith(
        compareBy<Int> { dfsOrder[it] ?: Int.MAX_VALUE },
    )
    val supportIds = result.supportIds.sortedWith(
        compareBy<Int> { dfsOrder[it] ?: Int.MAX_VALUE },
    )
    return OrderedMatchResult(
        clickIds = clickIds,
        supportIds = supportIds,
        unparsed = false,
        unparsedReason = null,
        canFastQuery = result.canFastQuery,
    )
}

private fun resolveNodes(
    snapshot: NormalizedSnapshot,
    ids: Iterable<Int>,
): List<NormalizedSnapshotNode> {
    val out = mutableListOf<NormalizedSnapshotNode>()
    val seen = HashSet<Int>()
    for (id in ids) {
        val node = snapshot.nodeById[id]
        if (node != null && seen.add(id)) {
            out.add(node)
        }
    }
    return out
}

private fun uniqueNodes(nodes: List<NormalizedSnapshotNode>): List<NormalizedSnapshotNode> {
    val seen = HashSet<Int>()
    return nodes.filter { node ->
        if (!seen.add(node.id)) false else true
    }
}

internal fun emptyValidation(
    status: SelectorValidationStatus,
    reason: String,
    failureReason: String? = null,
): SelectorValidation = SelectorValidation(
    hitCount = 0,
    clickNodes = emptyList(),
    supportNodes = emptyList(),
    status = status,
    diagnostics = listOf(reason),
    failureReason = failureReason,
)

fun validateAppRuleAgainstSnapshot(
    snapshot: NormalizedSnapshot,
    app: AppRuleDraft,
): List<SelectorValidation> {
    val rules = app.groups.flatMap { group -> group.rules.map { group to it } }
    if (rules.isEmpty()) {
        return listOf(
            emptyValidation(
                SelectorValidationStatus.INVALID,
                "App 规则不包含任何规则",
                "invalid",
            ),
        )
    }
    if (app.id != snapshot.appId) {
        return rules.map {
            emptyValidation(
                SelectorValidationStatus.INVALID,
                "appId 不匹配：规则为 ${app.id}，快照为 ${snapshot.appId}",
                "invalid",
            )
        }
    }
    return rules.map { (group, rule) -> validateRule(snapshot, group, rule) }
}

fun validateSelectorPlan(
    snapshot: NormalizedSnapshot,
    plan: SelectorPlan,
): SelectorValidation {
    val app = AppRuleDraft(
        id = snapshot.appId,
        name = snapshot.appInfo?.name ?: snapshot.appId,
        groups = listOf(
            AppRuleGroupDraft(
                key = 0,
                name = "selector",
                rules = listOf(
                    RuleDraft(key = 0, matches = serializePlan(plan)),
                ),
            ),
        ),
    )
    return validateAppRuleAgainstSnapshot(snapshot, app)[0]
}

private fun validateRule(
    snapshot: NormalizedSnapshot,
    group: AppRuleGroupDraft,
    rule: RuleDraft,
): SelectorValidation {
    if (group.enable == false || rule.enable == false) {
        return emptyValidation(
            SelectorValidationStatus.UNSATISFIED,
            "规则或规则组 enable=false，已明确禁用",
            "disabled",
        )
    }

    val excludeActivityIds = rule.excludeActivityIds ?: group.excludeActivityIds
    if (
        excludeActivityIds != null &&
        !isExplicitEmptyList(excludeActivityIds) &&
        activityMatches(snapshot, excludeActivityIds)
    ) {
        return emptyValidation(
            SelectorValidationStatus.UNSATISFIED,
            "当前 Activity 被排除：${snapshot.activityId ?: "未知"}",
            "activity_mismatch",
        )
    }

    val activityIds = rule.activityIds ?: group.activityIds
    if (
        activityIds != null &&
        !isExplicitEmptyList(activityIds) &&
        !activityMatches(snapshot, activityIds)
    ) {
        return emptyValidation(
            SelectorValidationStatus.UNSATISFIED,
            "当前 Activity 不匹配：${snapshot.activityId ?: "未知"}",
            "activity_mismatch",
        )
    }

    if (hasUnsupportedScopeField(group, rule)) {
        return emptyValidation(
            SelectorValidationStatus.PARTIAL,
            "规则包含当前版本范围条件，静态快照验证不完整",
            "partial",
        )
    }

    val excluded = mutableListOf<String>()
    val unparsed = mutableListOf<String>()
    for (expr in rule.excludeMatches.orEmpty()) {
        val result = matchSelectorOrdered(snapshot, expr)
        if (result.unparsed) {
            unparsed.add(expr)
        } else if (result.clickIds.isNotEmpty()) {
            excluded.add(expr)
        }
    }

    val excludeAll = rule.excludeAllMatches.orEmpty()
    val allResults = excludeAll.map { matchSelectorOrdered(snapshot, it) }
    allResults.forEachIndexed { index, result ->
        if (result.unparsed) unparsed.add(excludeAll[index])
    }
    if (allResults.isNotEmpty() && allResults.all { it.clickIds.isNotEmpty() }) {
        excluded.addAll(excludeAll)
    }

    if (excluded.isNotEmpty()) {
        return emptyValidation(
            SelectorValidationStatus.UNSATISFIED,
            "规则被排除条件否决：${excluded.joinToString(" || ")}",
            "excluded",
        ).copy(
            excludedMatches = excluded,
            unparsedMatches = unparsed.takeIf { it.isNotEmpty() },
        )
    }
    if (unparsed.isNotEmpty()) {
        return emptyValidation(
            SelectorValidationStatus.PARTIAL,
            "排除条件不可完整验证：${unparsed.joinToString("；")}",
            "partial",
        ).copy(unparsedMatches = unparsed)
    }

    val matches = rule.matches
    val anyMatches = rule.anyMatches.orEmpty()
    if (matches.isEmpty() && anyMatches.isEmpty()) {
        return emptyValidation(
            SelectorValidationStatus.INVALID,
            "规则缺少 matches 和 anyMatches",
            "invalid",
        )
    }

    val anySupportIds = mutableListOf<Int>()
    if (anyMatches.isNotEmpty()) {
        val anyResults = anyMatches.map { matchSelectorOrdered(snapshot, it) }
        anyResults.forEach { result ->
            anySupportIds.addAll(result.clickIds)
            anySupportIds.addAll(result.supportIds)
        }
        anyResults.forEachIndexed { index, result ->
            if (result.unparsed) unparsed.add(anyMatches[index])
        }

        if (matches.isEmpty()) {
            if (unparsed.isNotEmpty()) {
                if (anyResults.all { it.unparsed }) {
                    return emptyValidation(
                        SelectorValidationStatus.INVALID,
                        "anyMatches 全部条件不可解析：${unparsed.joinToString("；")}",
                        "invalid",
                    ).copy(unparsedMatches = unparsed)
                }
                return emptyValidation(
                    SelectorValidationStatus.PARTIAL,
                    "可选分支不可完整验证：${unparsed.joinToString("；")}",
                    "partial",
                ).copy(unparsedMatches = unparsed)
            }

            val matchedBranches = anyResults.filter { it.clickIds.isNotEmpty() }
            if (matchedBranches.isEmpty()) {
                return emptyValidation(
                    SelectorValidationStatus.UNSATISFIED,
                    "anyMatches 的所有分支均未命中",
                    "any_matches_miss",
                )
            }
            val clickNodes = uniqueNodes(
                matchedBranches.flatMap { resolveNodes(snapshot, it.clickIds) },
            )
            val clickIds = clickNodes.mapTo(HashSet()) { it.id }
            val supportNodes = uniqueNodes(
                matchedBranches.flatMap { resolveNodes(snapshot, it.supportIds) },
            ).filter { it.id !in clickIds }
            return SelectorValidation(
                hitCount = clickNodes.size,
                clickNodes = clickNodes,
                supportNodes = supportNodes,
                status = SelectorValidationStatus.SATISFIED,
            )
        }

        if (unparsed.isEmpty() && anyResults.all { it.clickIds.isEmpty() }) {
            return emptyValidation(
                SelectorValidationStatus.UNSATISFIED,
                "anyMatches 的所有分支均未命中",
                "any_matches_miss",
            )
        }
    }

    val results = matches.map { matchSelectorOrdered(snapshot, it) }
    val matchesUnparsed = results.mapIndexedNotNull { index, result ->
        if (result.unparsed) matches[index] else null
    }
    if (matchesUnparsed.isNotEmpty()) {
        return emptyValidation(
            SelectorValidationStatus.INVALID,
            "必需条件不可解析：${matchesUnparsed.joinToString("；")}",
            "invalid",
        ).copy(unparsedMatches = unparsed + matchesUnparsed)
    }
    if (unparsed.isNotEmpty()) {
        return emptyValidation(
            SelectorValidationStatus.PARTIAL,
            "可选分支不可完整验证：${unparsed.joinToString("；")}",
            "partial",
        ).copy(unparsedMatches = unparsed)
    }

    val last = results.last()
    val missing = matches.indices.toList().dropLast(1).filter { index ->
        results[index].clickIds.isEmpty()
    }.map { matches[it] }
    if (missing.isNotEmpty() || last.clickIds.isEmpty()) {
        val isContextMiss = missing.isNotEmpty()
        val reason = if (isContextMiss) {
            "必需上下文未命中：${missing.joinToString("；")}"
        } else {
            "末项点击目标未命中"
        }
        return emptyValidation(
            SelectorValidationStatus.UNSATISFIED,
            reason,
            if (isContextMiss) "context_miss" else "target_miss",
        ).copy(
            supportNodes = uniqueNodes(
                results.dropLast(1).flatMap { resolveNodes(snapshot, it.clickIds) },
            ),
        )
    }

    val clickNodes = resolveNodes(snapshot, last.clickIds)
    val clickIds = clickNodes.mapTo(HashSet()) { it.id }
    val supportNodes = uniqueNodes(
        buildList {
            results.dropLast(1).forEach { addAll(resolveNodes(snapshot, it.clickIds)) }
            matches.forEachIndexed { index, _ ->
                addAll(resolveNodes(snapshot, results[index].supportIds))
            }
            addAll(resolveNodes(snapshot, anySupportIds))
        },
    ).filter { it.id !in clickIds }

    return SelectorValidation(
        hitCount = clickNodes.size,
        clickNodes = clickNodes,
        supportNodes = supportNodes,
        status = SelectorValidationStatus.SATISFIED,
    )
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

private fun hasUnsupportedScopeField(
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
