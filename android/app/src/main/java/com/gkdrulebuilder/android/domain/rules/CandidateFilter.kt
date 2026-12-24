package com.gkdrulebuilder.android.domain.rules

enum class CandidateFilterCategory(val wire: String) {
    ALL("all"),
    TEXT("text"),
    ID("id"),
    VARIANT("variant"),
}

data class CandidateFilterOption(
    val id: CandidateFilterCategory,
    val label: String,
)

data class CandidateFilterCounts(
    val all: Int,
    val text: Int,
    val id: Int,
    val variant: Int,
)

val CANDIDATE_FILTER_OPTIONS: List<CandidateFilterOption> = listOf(
    CandidateFilterOption(CandidateFilterCategory.ALL, "全部"),
    CandidateFilterOption(CandidateFilterCategory.TEXT, "文本"),
    CandidateFilterOption(CandidateFilterCategory.ID, "资源 ID"),
    CandidateFilterOption(CandidateFilterCategory.VARIANT, "写法变体"),
)

private val TEXT_STRATEGIES = setOf(
    MvpStrategyName.EXACT_DESC,
    MvpStrategyName.EXACT_TEXT_WITH_CONTEXT,
    MvpStrategyName.TEXT_SKIP_GUARDED,
    MvpStrategyName.CLICK_PARENT_DIRECT_CHILD_TEXT,
    MvpStrategyName.NEGATIVE_ACTION_VARIANT_UNION,
    MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK,
)

private val ID_STRATEGIES = setOf(
    MvpStrategyName.STABLE_RESOURCE_SEMANTIC,
    MvpStrategyName.EXACT_VID,
    MvpStrategyName.EXACT_ID,
    MvpStrategyName.CLICK_PARENT_BY_CHILD_ID_VID,
)

private val VARIANT_STRATEGIES = setOf(
    MvpStrategyName.CLICK_PARENT_DIRECT_CHILD_TEXT,
    MvpStrategyName.CLICK_PARENT_BY_CHILD_ID_VID,
    MvpStrategyName.SIMPLE_SIBLING_CANCEL_VS_CTA,
    MvpStrategyName.SIMPLE_CONTEXT_RELATION,
    MvpStrategyName.AMBIGUOUS_TARGET_NARROWING,
    MvpStrategyName.STRUCTURAL_TARGET_FALLBACK,
    MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK,
    MvpStrategyName.CLICKABLE_ANCESTOR_FALLBACK,
    MvpStrategyName.VISIBLE_NODE_FALLBACK,
    MvpStrategyName.NEGATIVE_ACTION_VARIANT_UNION,
)

private val DOUBLE_QUOTED_LITERAL = Regex("\"(?:\\\\.|[^\"\\\\])*\"")
private val SINGLE_QUOTED_LITERAL = Regex("'(?:\\\\.|[^'\\\\])*'")
private val BACKTICK_LITERAL = Regex("`(?:\\\\.|[^`\\\\])*`")
private val NEGATIVE_RELATION_PATTERN = Regex("""(?:^|\s)-(?:\s|\d|$)""")
private val TEXT_ATTR_PATTERN = Regex("""\[\s*(?:text|desc)\b""", RegexOption.IGNORE_CASE)
private val TEXT_OPERATOR_PATTERN = Regex(
    """\b(?:text|desc)\s*(?:=|!=|\^=|${'$'}=|\*=|~=|\|\|)""",
    RegexOption.IGNORE_CASE,
)
private val ID_ATTR_PATTERN = Regex("""\[\s*(?:id|vid)\b""", RegexOption.IGNORE_CASE)
private val ID_OPERATOR_PATTERN = Regex(
    """\b(?:id|vid)\s*(?:=|!=|\^=|\*=|~=)""",
    RegexOption.IGNORE_CASE,
)
private val TEXT_TITLE_PATTERN = Regex("""文本|跳过|倒计时|描述""")
private val ID_TITLE_PATTERN = Regex("""资源|\bvid\b|\bid\b""", RegexOption.IGNORE_CASE)

fun classifyCandidateCategories(
    candidate: SelectorCandidate,
): Set<CandidateFilterCategory> {
    val categories = linkedSetOf(CandidateFilterCategory.ALL)
    val selectorList = buildList {
        addAll(candidate.rule.matches)
        addAll(candidate.rule.anyMatches.orEmpty())
    }
    val combinedSelectors = selectorList.joinToString("\n")
    val unquotedCombined = stripQuotedLiterals(combinedSelectors)
    val title = candidate.title

    val isText = TEXT_ATTR_PATTERN.containsMatchIn(unquotedCombined) ||
        TEXT_OPERATOR_PATTERN.containsMatchIn(unquotedCombined) ||
        hasTextAttrInPlan(candidate.plan) ||
        candidate.strategyName in TEXT_STRATEGIES ||
        TEXT_TITLE_PATTERN.containsMatchIn(title)

    val isId = ID_ATTR_PATTERN.containsMatchIn(unquotedCombined) ||
        ID_OPERATOR_PATTERN.containsMatchIn(unquotedCombined) ||
        hasIdAttrInPlan(candidate.plan) ||
        candidate.strategyName in ID_STRATEGIES ||
        ID_TITLE_PATTERN.containsMatchIn(title)

    val isVariant = candidate.plan !is SelectorPlan.Simple ||
        candidate.rule.matches.size > 1 ||
        candidate.rule.anyMatches.orEmpty().isNotEmpty() ||
        candidate.rule.excludeMatches.orEmpty().isNotEmpty() ||
        selectorList.any(::hasCombinatorInSelector) ||
        candidate.strategyName in VARIANT_STRATEGIES

    if (isText) categories.add(CandidateFilterCategory.TEXT)
    if (isId) categories.add(CandidateFilterCategory.ID)
    if (isVariant) categories.add(CandidateFilterCategory.VARIANT)

    return categories
}

fun matchesCandidateFilter(
    candidate: SelectorCandidate,
    filter: CandidateFilterCategory,
): Boolean {
    if (filter == CandidateFilterCategory.ALL) return true
    return classifyCandidateCategories(candidate).contains(filter)
}

fun filterCandidates(
    candidates: List<SelectorCandidate>,
    filter: CandidateFilterCategory,
): List<SelectorCandidate> {
    if (filter == CandidateFilterCategory.ALL) return candidates.toList()
    return candidates.filter { matchesCandidateFilter(it, filter) }
}

fun countCandidateFilters(
    candidates: List<SelectorCandidate>,
): CandidateFilterCounts {
    var text = 0
    var id = 0
    var variant = 0
    for (candidate in candidates) {
        val categories = classifyCandidateCategories(candidate)
        if (categories.contains(CandidateFilterCategory.TEXT)) text += 1
        if (categories.contains(CandidateFilterCategory.ID)) id += 1
        if (categories.contains(CandidateFilterCategory.VARIANT)) variant += 1
    }
    return CandidateFilterCounts(
        all = candidates.size,
        text = text,
        id = id,
        variant = variant,
    )
}

private fun collectPlanSelectors(plan: SelectorPlan): List<SimpleSelector> = when (plan) {
    is SelectorPlan.Simple -> listOf(plan.selector)
    is SelectorPlan.ParentChild -> listOf(plan.parent, plan.child)
    is SelectorPlan.Sibling -> listOf(plan.target, plan.neighbor)
    is SelectorPlan.ContextSibling -> listOf(plan.context, plan.target)
    is SelectorPlan.MatchesChain -> listOf(plan.context, plan.target)
    is SelectorPlan.AncestorDescendant -> listOf(plan.ancestor, plan.descendant)
}

private fun stripQuotedLiterals(selector: String): String = selector
    .replace(DOUBLE_QUOTED_LITERAL, "\"\"")
    .replace(SINGLE_QUOTED_LITERAL, "''")
    .replace(BACKTICK_LITERAL, "``")

private fun stripBracketBlocks(unquotedSelector: String): String {
    val result = StringBuilder()
    var depth = 0
    for (ch in unquotedSelector) {
        if (ch == '[') {
            depth += 1
            continue
        }
        if (ch == ']') {
            depth = maxOf(0, depth - 1)
            continue
        }
        if (depth == 0) result.append(ch)
    }
    return result.toString()
}

private fun hasTextAttrInPlan(plan: SelectorPlan): Boolean =
    collectPlanSelectors(plan).any { selector ->
        selector.conditions.any { condition ->
            condition.attr == SelectorAttr.TEXT ||
                condition.attr == SelectorAttr.DESC ||
                condition.attr == SelectorAttr.TEXT_LENGTH
        }
    }

private fun hasIdAttrInPlan(plan: SelectorPlan): Boolean =
    collectPlanSelectors(plan).any { selector ->
        selector.conditions.any { condition ->
            condition.attr == SelectorAttr.ID || condition.attr == SelectorAttr.VID
        }
    }

private fun hasCombinatorInSelector(selector: String): Boolean {
    val unquoted = stripQuotedLiterals(selector)
    if (unquoted.contains("||")) return true
    val skeleton = stripBracketBlocks(unquoted)
    return skeleton.contains(">") ||
        skeleton.contains("+") ||
        skeleton.contains("<<") ||
        skeleton.contains("@") ||
        NEGATIVE_RELATION_PATTERN.containsMatchIn(skeleton)
}
