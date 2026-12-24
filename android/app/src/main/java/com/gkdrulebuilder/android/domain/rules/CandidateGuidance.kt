package com.gkdrulebuilder.android.domain.rules

enum class CandidateGuidanceTone(val wire: String) {
    RECOMMEND("recommend"),
    SAFE("safe"),
    CAUTION("caution"),
    DANGER("danger"),
}

data class CandidateGuidance(
    val tone: CandidateGuidanceTone,
    val label: String,
    val reason: String,
)

private val AD_OVERLAY_WORDS = listOf(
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

fun getCandidateGuidance(
    candidate: SelectorCandidate,
    index: Int,
): CandidateGuidance {
    val selectorText = candidate.rule.matches.joinToString(" && ").lowercase()

    if (isAdOverlaySelector(selectorText)) {
        return CandidateGuidance(
            tone = CandidateGuidanceTone.DANGER,
            label = "不要优先选",
            reason = "像遮罩或广告热区，可能会打开广告。",
        )
    }

    if (targetsCountdownText(candidate, selectorText)) {
        return CandidateGuidance(
            tone = CandidateGuidanceTone.CAUTION,
            label = "先看父节点",
            reason = "这是倒计时文字层，真正可点通常在外层父节点。",
        )
    }

    if (isClickableParentStrategy(candidate.strategyName)) {
        return CandidateGuidance(
            tone = CandidateGuidanceTone.SAFE,
            label = "可选",
            reason = "用文字或子控件定位，并点击外层可点区域。",
        )
    }

    if (
        index == 0 &&
        candidate.validation.hitCount == 1 &&
        candidate.risk.level == RiskLevel.LOW
    ) {
        return CandidateGuidance(
            tone = CandidateGuidanceTone.RECOMMEND,
            label = "建议选这个",
            reason = "小白用户直接选这项；它唯一命中且风险最低。",
        )
    }

    if (candidate.validation.hitCount != 1) {
        return CandidateGuidance(
            tone = CandidateGuidanceTone.CAUTION,
            label = "需要复核",
            reason = "当前命中 ${candidate.validation.hitCount} 个，可能点到相似控件。",
        )
    }

    if (candidate.risk.level == RiskLevel.HIGH) {
        return CandidateGuidance(
            tone = CandidateGuidanceTone.DANGER,
            label = "不建议",
            reason = "风险分较高，除非推荐项失败再测试。",
        )
    }

    return CandidateGuidance(
        tone = CandidateGuidanceTone.SAFE,
        label = "备选",
        reason = "可作为推荐项失败后的测试候选。",
    )
}

private fun isAdOverlaySelector(selectorText: String): Boolean =
    AD_OVERLAY_WORDS.any { selectorText.contains(it) }

private fun targetsCountdownText(
    candidate: SelectorCandidate,
    selectorText: String,
): Boolean {
    if (
        candidate.strategyName == MvpStrategyName.CLICK_PARENT_DIRECT_CHILD_TEXT ||
        candidate.strategyName == MvpStrategyName.CLICK_PARENT_BY_CHILD_ID_VID ||
        candidate.strategyName == MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK
    ) {
        return false
    }
    return selectorText.contains("text^=\"跳过\"") ||
        selectorText.contains("text=\"跳过") ||
        selectorText.contains("text^=\"skip\"") ||
        selectorText.contains("text=\"skip")
}

private fun isClickableParentStrategy(strategyName: MvpStrategyName): Boolean =
    strategyName == MvpStrategyName.CLICK_PARENT_DIRECT_CHILD_TEXT ||
        strategyName == MvpStrategyName.CLICK_PARENT_BY_CHILD_ID_VID
