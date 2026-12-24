package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.canSelectorFastQuery
import kotlin.math.abs
import kotlin.math.floor

private val ACTIVITY_ID_SEPARATOR = Regex("""[,，\r\n]+""")
private val SELECTOR_CONTROL_CHARS = Regex("""[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]""")

fun parseActivityIdsSetting(raw: String?): List<String> {
    if (raw.isNullOrEmpty()) return emptyList()
    return raw.split(ACTIVITY_ID_SEPARATOR)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
}

fun serializePlan(plan: SelectorPlan): List<String> = when (plan) {
    is SelectorPlan.Simple -> listOf(formatSimpleSelector(plan.selector))

    is SelectorPlan.ParentChild -> listOf(
        "${formatSimpleSelector(plan.parent.copy(at = plan.clickTarget == "parent"))} > " +
            formatSimpleSelector(plan.child.copy(at = plan.clickTarget == "child")),
    )

    is SelectorPlan.Sibling -> listOf(
        "${formatSimpleSelector(plan.target.copy(at = true))} " +
            "${formatRelation(plan.relation, plan.distance)} " +
            formatSimpleSelector(plan.neighbor),
    )

    is SelectorPlan.ContextSibling -> listOf(
        "${formatSimpleSelector(plan.context)} " +
            "${formatRelation(plan.relation, plan.distance)} " +
            formatSimpleSelector(plan.target),
    )

    is SelectorPlan.MatchesChain -> listOf(
        formatSimpleSelector(plan.context),
        formatSimpleSelector(plan.target),
    )

    is SelectorPlan.AncestorDescendant -> listOf(
        "${formatSimpleSelector(plan.ancestor)} ${formatSimpleSelector(plan.descendant)}",
    )
}

fun createRuleDraft(
    plan: SelectorPlan,
    ruleSettings: RuleSettings,
    name: String? = null,
): RuleDraft {
    val matches = serializePlan(plan)
    var rule = RuleDraft(
        key = 0,
        matches = matches,
    )

    if (!name.isNullOrEmpty()) {
        rule = rule.copy(name = name)
    }

    val activityIds = parseActivityIdsSetting(ruleSettings.activityIds)
    StringOrList.from(activityIds)?.let { rule = rule.copy(activityIds = it) }

    if (
        plan !is SelectorPlan.AncestorDescendant &&
        matches.isNotEmpty() &&
        matches.all(::canSelectorFastQuery)
    ) {
        rule = rule.copy(fastQuery = true)
    }

    ruleSettings.matchTime?.let { rule = rule.copy(matchTime = it) }
    ruleSettings.actionMaximum?.let { rule = rule.copy(actionMaximum = it) }
    ruleSettings.actionCd?.let { rule = rule.copy(actionCd = it) }
    if (ruleSettings.resetMatch.isNotEmpty()) {
        rule = rule.copy(resetMatch = ruleSettings.resetMatch)
    }

    return rule
}

fun formatSimpleSelector(selector: SimpleSelector): String {
    val prefix = "${if (selector.at) "@" else ""}${selector.typeName.orEmpty()}"
    return prefix + selector.conditions.joinToString("") { formatCondition(it) }
}

fun exactSelector(
    attr: SelectorAttr,
    value: String,
    typeName: String? = null,
): SimpleSelector = SimpleSelector(
    typeName = typeName,
    conditions = listOf(
        SelectorCondition(attr, SelectorOperator.EQ, value),
    ),
)

fun clickableSelector(at: Boolean = false): SimpleSelector = SimpleSelector(
    at = at,
    conditions = listOf(
        SelectorCondition(SelectorAttr.CLICKABLE, SelectorOperator.EQ, true),
    ),
)

fun firstFastQueryAttr(selector: SimpleSelector): Boolean {
    if (selector.conditions.isEmpty()) return false
    return canSelectorFastQuery(formatSimpleSelector(selector))
}

private fun formatRelation(
    relation: String,
    distance: SelectorDistance,
): String {
    val symbol = if (relation == "next") "+" else "-"
    return when (distance) {
        is SelectorDistance.Fixed -> if (distance.distance == 1) symbol else "$symbol${distance.distance}"
        is SelectorDistance.Tuple -> "$symbol(${distance.distances.joinToString(",")})"
        SelectorDistance.AnyPositive -> "${symbol}n"
    }
}

private fun formatCondition(condition: SelectorCondition): String {
    val attr = condition.attr.wire
    val value = condition.value
    return when (condition.op) {
        SelectorOperator.EQ -> when (value) {
            is Boolean -> "[$attr=${if (value) "true" else "false"}]"
            is Number -> "[$attr=${formatNumber(value)}]"
            else -> "[$attr=\"${escapeSelectorString(value.toString())}\"]"
        }

        SelectorOperator.NOT_EQ -> if (value is Number) {
            "[$attr!=${formatNumber(value)}]"
        } else {
            "[$attr!=\"${escapeSelectorString(value.toString())}\"]"
        }

        SelectorOperator.CONTAINS ->
            "[$attr*=\"${escapeSelectorString(value.toString())}\"]"

        SelectorOperator.STARTS_WITH ->
            "[$attr^=\"${escapeSelectorString(value.toString())}\"]"

        SelectorOperator.NOT_STARTS_WITH ->
            "[$attr!^=\"${escapeSelectorString(value.toString())}\"]"

        SelectorOperator.ENDS_WITH ->
            "[$attr\$=\"${escapeSelectorString(value.toString())}\"]"

        SelectorOperator.NOT_ENDS_WITH ->
            "[$attr!\$=\"${escapeSelectorString(value.toString())}\"]"

        SelectorOperator.MATCHES ->
            "[$attr~=\"${escapeSelectorString(value.toString())}\"]"

        SelectorOperator.NOT_MATCHES ->
            "[$attr!~=\"${escapeSelectorString(value.toString())}\"]"

        SelectorOperator.LT -> "[$attr<${formatNumberOrText(value)}]"
        SelectorOperator.LTE -> "[$attr<=${formatNumberOrText(value)}]"
        SelectorOperator.GT -> "[$attr>${formatNumberOrText(value)}]"
        SelectorOperator.GTE -> "[$attr>=${formatNumberOrText(value)}]"
        SelectorOperator.OR_EQ -> {
            val values = (value as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            if (values.isEmpty()) {
                ""
            } else {
                val variants = values.joinToString(" || ") { item ->
                    "$attr=\"${escapeSelectorString(item)}\""
                }
                "[$variants]"
            }
        }
    }
}

private fun formatNumberOrText(value: Any): String =
    if (value is Number) formatNumber(value) else escapeSelectorString(value.toString())

private fun formatNumber(value: Number): String {
    if (value is Int || value is Long || value is Short || value is Byte) {
        return value.toLong().toString()
    }
    val doubleValue = value.toDouble()
    if (
        doubleValue.isFinite() &&
        doubleValue == floor(doubleValue) &&
        abs(doubleValue) <= 9_007_199_254_740_991.0
    ) {
        return doubleValue.toLong().toString()
    }
    return doubleValue.toString()
}

fun escapeSelectorString(value: String): String = value
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
    .replace("\n", "\\n")
    .replace("\r", "\\r")
    .replace("\t", "\\t")
    .replace(SELECTOR_CONTROL_CHARS, "")
