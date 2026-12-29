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
    val position = candidate.rule.position
    if (candidate.rule.action != "swipe" && position != null) {
        val positionSummary = formatPositionSummary(position)
        if (
            index == 0 &&
            candidate.validation.hitCount == 1 &&
            candidate.risk.level == RiskLevel.LOW
        ) {
            return CandidateGuidance(
                tone = CandidateGuidanceTone.RECOMMEND,
                label = "建议选这个",
                reason = "锚点节点唯一命中且风险低，执行偏移点击（$positionSummary）；建议开启 GKD「轨迹提示」核对真机点击红点。",
            )
        }

        if (candidate.validation.hitCount != 1) {
            return CandidateGuidance(
                tone = CandidateGuidanceTone.CAUTION,
                label = "需要复核",
                reason = "当前命中 ${candidate.validation.hitCount} 个锚点节点，可能偏离目标位置。",
            )
        }

        if (candidate.risk.level == RiskLevel.HIGH) {
            val hasBareAnchor = candidate.risk.items.any { item ->
                item.label == "裸全屏锚点" ||
                    item.label == "无特征大容器锚点" ||
                    item.label == "裸大容器锚点"
            }
            if (hasBareAnchor) {
                return CandidateGuidance(
                    tone = CandidateGuidanceTone.DANGER,
                    label = "不建议",
                    reason = "锚点节点缺少特征约束，请点「+ 加特征」或换选弹窗卡片后再测试。",
                )
            }
            val hasPointDanger = candidate.risk.items.any { item ->
                item.label.contains("落点") || item.label == "偏移坐标错误"
            }
            if (hasPointDanger) {
                return CandidateGuidance(
                    tone = CandidateGuidanceTone.DANGER,
                    label = "不建议",
                    reason = "偏移落点存在越界或命中危险控件风险，请微调落点并开启 GKD「轨迹提示」核对红点。",
                )
            }
            return CandidateGuidance(
                tone = CandidateGuidanceTone.DANGER,
                label = "不建议",
                reason = "偏移规则风险较高，请核对锚点节点与落点，并开启 GKD「轨迹提示」确认点击红点。",
            )
        }

        return CandidateGuidance(
            tone = CandidateGuidanceTone.SAFE,
            label = "备选",
            reason = "偏移点击（$positionSummary）备选锚点节点；测试时建议开启 GKD「轨迹提示」核对红点。",
        )
    }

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
