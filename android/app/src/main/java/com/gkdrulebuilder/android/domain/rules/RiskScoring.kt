package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.nodeArea
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue

private val SEMANTIC_RULE_SELECTOR_PATTERN =
    Regex("""\b(?:text|desc|id|vid)\s*(?:=|!=|\*=|\^=|\$=|~=)""")
private val AD_LIKE_WORD_PATTERN = Regex("""\bad\b""")
private val SKIP_DIGIT_PREFIX_PATTERN = Regex(
    """^(?:跳过|skip)[\s|｜·•:：\-/()（）]*\d+""",
    RegexOption.IGNORE_CASE,
)
private val COUNTDOWN_BEFORE_SKIP_PATTERN = Regex(
    """\d+[\s|｜·•:：\-/()（）]*(?:s|秒)?[\s|｜·•:：\-/()（）]*后?[\s|｜·•:：\-/()（）]*(?:跳过|skip)""",
    RegexOption.IGNORE_CASE,
)
private val COUNTDOWN_PAREN_PATTERN = Regex(
    """^\(?（?\d+\s*(?:s|秒)[)）]?$""",
    RegexOption.IGNORE_CASE,
)

fun scoreCandidate(
    baseScore: Int,
    snapshot: NormalizedSnapshot,
    plan: SelectorPlan,
    rule: RuleDraft,
    validation: SelectorValidation,
    allowNoActivityIds: Boolean = false,
): RiskBreakdown {
    val items = mutableListOf(
        RiskItem(
            label = "基础策略",
            value = baseScore,
            reason = "来自 selector 策略优先级",
        ),
    )

    if (validation.status != null && validation.status != SelectorValidationStatus.SATISFIED) {
        items.add(
            RiskItem(
                label = "规则不可执行",
                value = -100,
                reason = "必需条件不满足、结果不完整或包含非法选择器",
            ),
        )
    }

    val target = validation.clickNodes.firstOrNull()
    val rulePosition = rule.position
    val isClickPosition = rule.action != "swipe" && rulePosition != null
    val positionReport = if (isClickPosition) {
        evaluatePositionGuardrails(
            position = rulePosition!!,
            snapshot = snapshot,
            anchorNode = target,
            rule = rule,
        )
    } else {
        null
    }
    val evaluatedPointTargets = if (isClickPosition) {
        collectEvaluatedClickPointTargets(snapshot, positionReport, target)
    } else {
        emptyList()
    }

    addHitCountScore(items, validation.hitCount)
    addActivityScore(items, rule.activityIds, allowNoActivityIds)
    addBoundsScore(items, snapshot, target, rule, plan)
    addClickableScore(items, target, rule.action, isClickPosition)
    addTextRiskScore(
        items,
        validation.clickNodes,
        plan,
        rule.action,
        isClickPosition,
        evaluatedPointTargets,
        target,
        snapshot,
    )
    addAnonymousAnchorScore(items, plan)
    addDynamicCountdownScore(items, plan)
    addAdSdkOverlayScore(
        items,
        validation.clickNodes,
        rule.action,
        isClickPosition,
        evaluatedPointTargets,
        target,
        snapshot,
    )
    addAdSdkSignatureScore(items, validation.clickNodes)
    addAdContextScore(
        items,
        snapshot,
        validation.clickNodes,
        rule.action,
        isClickPosition,
        evaluatedPointTargets,
        target,
    )
    addParentRiskScore(items, snapshot, plan, validation, isClickPosition)
    addComplexityScore(items, plan)
    addPositionGuardrailScore(items, positionReport)

    if (rule.action == "swipe") {
        for (index in items.indices) {
            if (items[index].reason.contains("点击目标")) {
                items[index] = items[index].copy(
                    reason = items[index].reason.replace("点击目标", "触发节点"),
                )
            }
        }
    } else if (isClickPosition) {
        for (index in items.indices) {
            if (items[index].reason.contains("点击目标")) {
                items[index] = items[index].copy(
                    reason = items[index].reason.replace("点击目标", "锚点节点"),
                )
            }
        }
    }

    val positiveScore = items.filter { it.value > 0 }.sumOf { it.value }
    val penaltyScore = items.filter { it.value < 0 }.sumOf { it.value }
    val cappedPositiveScore = minOf(100, positiveScore)
    val finalScore = maxOf(0, minOf(100, cappedPositiveScore + penaltyScore))

    return RiskBreakdown(
        finalScore = finalScore,
        level = when {
            finalScore >= 85 -> RiskLevel.LOW
            finalScore >= 70 -> RiskLevel.MEDIUM
            else -> RiskLevel.HIGH
        },
        items = items,
        positiveScore = positiveScore,
        cappedPositiveScore = cappedPositiveScore,
        penaltyScore = penaltyScore,
    )
}

private fun addHitCountScore(items: MutableList<RiskItem>, hitCount: Int) {
    if (hitCount == 1) {
        items.add(
            RiskItem(
                label = "唯一命中",
                value = 18,
                reason = "当前快照只命中一个点击目标",
            ),
        )
        return
    }
    if (hitCount == 0) {
        items.add(
            RiskItem(
                label = "未命中",
                value = -50,
                reason = "生成 selector 在当前快照没有点击目标",
            ),
        )
        return
    }
    items.add(
        RiskItem(
            label = "多命中",
            value = -12 * (hitCount - 1),
            reason = "当前快照命中 $hitCount 个点击目标",
        ),
    )
}

private fun addActivityScore(
    items: MutableList<RiskItem>,
    activityIds: StringOrList?,
    allowNoActivityIds: Boolean,
) {
    val normalizedIds = activityIds.orEmptyList()
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    if (normalizedIds.isNotEmpty()) {
        if (normalizedIds.any(::isDynamicActivityId)) {
            items.add(
                RiskItem(
                    label = "动态 activityIds",
                    value = -15,
                    reason = "activityIds 含运行期或 SDK 动态后缀，换实例或升级后易失配",
                ),
            )
        } else {
            items.add(
                RiskItem(
                    label = "activityIds",
                    value = 12,
                    reason = "规则被限制在当前 Activity",
                ),
            )
        }
    } else if (allowNoActivityIds) {
        items.add(
            RiskItem(
                label = "短窗口替代",
                value = 4,
                reason = "未限制 Activity，但有短窗口/单次点击约束",
            ),
        )
    } else {
        items.add(
            RiskItem(
                label = "缺少 activityIds",
                value = -18,
                reason = "非明确开屏场景不建议裸 selector",
            ),
        )
    }
}

private fun StringOrList?.orEmptyList(): List<String> = when (this) {
    null -> emptyList()
    is StringOrList.Single -> listOf(value)
    is StringOrList.Multiple -> values
}

private fun addBoundsScore(
    items: MutableList<RiskItem>,
    snapshot: NormalizedSnapshot,
    target: NormalizedSnapshotNode?,
    rule: RuleDraft,
    plan: SelectorPlan,
) {
    if (target == null) return
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    val ratio = if (screenArea > 0.0) nodeArea(target.attr) / screenArea else 1.0
    val isSwipe = rule.action == "swipe"
    val isClickPosition = !isSwipe && rule.position != null

    if (isSwipe) {
        if (ratio <= 0.03) {
            items.add(
                RiskItem(
                    label = "小目标",
                    value = 12,
                    reason = "触发节点面积不超过屏幕 3%",
                ),
            )
            return
        }
        if (ratio <= 0.08) {
            items.add(
                RiskItem(
                    label = "目标尺寸",
                    value = 6,
                    reason = "触发节点面积不超过屏幕 8%",
                ),
            )
            return
        }
        val anchor = if (rule.swipeArg != null) detectSwipeAnchor(rule.swipeArg) else "screen"
        val hasSemantic = !target.attr.text.isNullOrEmpty() ||
            !target.attr.desc.isNullOrEmpty() ||
            !target.attr.id.isNullOrEmpty() ||
            !target.attr.vid.isNullOrEmpty()
        if (anchor == "node") {
            if (ratio > 0.9 && !hasSemantic) {
                items.add(
                    RiskItem(
                        label = "整屏无锚点容器",
                        value = -10,
                        reason = "按节点滑动的触发节点几乎覆盖整屏且无文字/资源锚点，可能是误选的背景容器。",
                    ),
                )
            }
            return
        }
        if (!hasSemantic && ratio > 0.85) {
            items.add(
                RiskItem(
                    label = "全屏目标",
                    value = -60,
                    reason = "触发节点几乎覆盖全屏且无文字/资源锚点，极可能是背景遮罩或广告容器",
                ),
            )
        } else if (!hasSemantic && ratio > 0.35) {
            items.add(
                RiskItem(
                    label = "目标过大",
                    value = -35,
                    reason = "触发节点面积超过屏幕 35% 且无具体锚点，可能是泛化整屏容器",
                ),
            )
        }
        return
    }

    if (isClickPosition) {
        if (ratio <= 0.03) {
            items.add(
                RiskItem(
                    label = "小目标",
                    value = 12,
                    reason = "锚点节点面积不超过屏幕 3%",
                ),
            )
            return
        }
        if (ratio <= 0.08) {
            items.add(
                RiskItem(
                    label = "目标尺寸",
                    value = 6,
                    reason = "锚点节点面积不超过屏幕 8%",
                ),
            )
            return
        }
        val hasNodeSemantic = !target.attr.text.isNullOrEmpty() ||
            !target.attr.desc.isNullOrEmpty() ||
            !target.attr.id.isNullOrEmpty() ||
            !target.attr.vid.isNullOrEmpty()
        val hasFeatureConstraint = hasNodeSemantic ||
            planHasSemanticFeature(plan) ||
            ruleSelectorsHaveSemanticFeature(rule)
        if (hasFeatureConstraint) return

        if (ratio > 0.85) {
            items.add(
                RiskItem(
                    label = "裸全屏锚点",
                    value = -60,
                    reason = "锚点节点几乎覆盖全屏且缺少文字/ID/子特征约束，极易误触，请点「+ 加特征」或改选弹窗卡片",
                ),
            )
        } else if (ratio > 0.35) {
            items.add(
                RiskItem(
                    label = "无特征大容器锚点",
                    value = -35,
                    reason = "锚点节点面积超过屏幕 35% 且缺少文字/ID/子特征约束，建议点「+ 加特征」或改选弹窗卡片",
                ),
            )
        } else if (ratio > 0.2) {
            items.add(
                RiskItem(
                    label = "无特征容器偏大",
                    value = -18,
                    reason = "锚点节点面积超过屏幕 20% 且缺少文字/ID/子特征约束，建议补充特征约束",
                ),
            )
        }
        return
    }

    if (ratio <= 0.03) {
        items.add(
            RiskItem(
                label = "小目标",
                value = 12,
                reason = "点击目标面积不超过屏幕 3%",
            ),
        )
        return
    }
    if (ratio <= 0.08) {
        items.add(
            RiskItem(
                label = "目标尺寸",
                value = 6,
                reason = "点击目标面积不超过屏幕 8%",
            ),
        )
        return
    }
    if (ratio > 0.85) {
        items.add(
            RiskItem(
                label = "全屏目标",
                value = -60,
                reason = "点击目标几乎覆盖全屏，极可能是背景遮罩或广告容器",
            ),
        )
        return
    }
    if (ratio > 0.35) {
        items.add(
            RiskItem(
                label = "目标过大",
                value = -35,
                reason = "点击目标面积超过屏幕 35%",
            ),
        )
        return
    }
    if (ratio > 0.2) {
        items.add(
            RiskItem(
                label = "目标偏大",
                value = -18,
                reason = "点击目标面积超过屏幕 20%",
            ),
        )
    }
}

private fun detectSwipeAnchor(swipeArg: GkdSwipeArg): String {
    val values = buildList {
        addAll(swipeArg.start.entries().map { it.second })
        swipeArg.end?.entries()?.forEach { add(it.second) }
    }
    val text = values.filterIsInstance<GkdCoordValue.Text>().joinToString(" ") { it.value }
    if (text.contains("screenWidth") || text.contains("screenHeight")) return "screen"
    if (
        text.contains("width") ||
        text.contains("height") ||
        text.contains("left") ||
        text.contains("top") ||
        text.contains("right") ||
        text.contains("bottom")
    ) {
        return "node"
    }
    return "screen"
}

private fun addClickableScore(
    items: MutableList<RiskItem>,
    target: NormalizedSnapshotNode?,
    action: String?,
    isClickPosition: Boolean,
) {
    if (target == null) return
    if (action == "swipe") return

    if (isClickPosition) {
        val isCompatible = action == null ||
            action == "clickCenter" ||
            action == "longClickCenter"
        if (!isCompatible) {
            items.add(
                RiskItem(
                    label = "动作与偏移坐标冲突",
                    value = -50,
                    reason = "action \"$action\" 与 position 冲突，节点点击会静默忽略偏移坐标，请改用 clickCenter",
                ),
            )
        }
        return
    }

    if (target.attr.clickable) {
        items.add(
            RiskItem(
                label = "可点击目标",
                value = 8,
                reason = "最终点击节点本身 clickable=true",
            ),
        )
    } else if (action == "clickCenter" || action == "longClickCenter") {
        items.add(
            RiskItem(
                label = "不可点击目标",
                value = -8,
                reason = "最终点击节点不可点击，已使用 clickCenter 坐标点击",
            ),
        )
    } else {
        items.add(
            RiskItem(
                label = "不可点击且未坐标点击",
                value = -22,
                reason = "最终点击节点 clickable=false 且未使用 clickCenter，无障碍点击可能无效",
            ),
        )
    }
}

private fun addAnonymousAnchorScore(items: MutableList<RiskItem>, plan: SelectorPlan) {
    if (planHasSemanticFeature(plan)) return
    items.add(
        RiskItem(
            label = "无语义锚点",
            value = -35,
            reason = "纯匿名结构选择器缺少文字或资源 ID 锚点，同页面极易误触",
        ),
    )
}

private fun addTextRiskScore(
    items: MutableList<RiskItem>,
    clickNodes: List<NormalizedSnapshotNode>,
    plan: SelectorPlan,
    action: String?,
    isClickPosition: Boolean,
    evaluatedPointTargets: List<NormalizedSnapshotNode>,
    anchorNode: NormalizedSnapshotNode?,
    snapshot: NormalizedSnapshot,
) {
    if (clickNodes.isEmpty()) return

    if (isClickPosition) {
        val hasDangerousPointHit = evaluatedPointTargets.any { node ->
            val textDesc = listOf(node.attr.text, node.attr.desc)
                .filter { !it.isNullOrEmpty() }
                .joinToString(" ")
                .lowercase()
            if (RiskWords.DANGEROUS_CLICK_WORDS.any { word -> textDesc.contains(word.lowercase()) }) {
                return@any true
            }
            if (isLargeSelfAnchor(snapshot, node, anchorNode)) {
                return@any false
            }
            val idVid = listOf(node.attr.id, node.attr.vid)
                .filter { !it.isNullOrEmpty() }
                .joinToString(" ")
                .lowercase()
            RiskWords.DANGEROUS_CLICK_WORDS.any { word -> idVid.contains(word.lowercase()) }
        }
        if (hasDangerousPointHit) {
            items.add(
                RiskItem(
                    label = "落点危险 CTA",
                    value = -90,
                    reason = "偏移落点命中的控件含下载、安装、打开等高危词",
                ),
            )
        }
    } else if (action != "swipe") {
        val hasDangerousHit = clickNodes.any { node ->
            val nodeText = listOf(node.attr.text, node.attr.desc, node.attr.id, node.attr.vid)
                .filter { !it.isNullOrEmpty() }
                .joinToString(" ")
                .lowercase()
            RiskWords.DANGEROUS_CLICK_WORDS.any { word ->
                nodeText.contains(word.lowercase())
            }
        }
        if (hasDangerousHit) {
            items.add(
                RiskItem(
                    label = "危险 CTA",
                    value = -90,
                    reason = if (clickNodes.size > 1) {
                        "命中集合中包含下载、安装、打开等高危 CTA 节点"
                    } else {
                        "最终点击目标含下载、安装、打开等高危词"
                    },
                ),
            )
        }
    }

    val target = clickNodes[0]
    val text = target.attr.text ?: target.attr.desc ?: ""
    if (
        text.isNotEmpty() &&
        RiskWords.GENERIC_ACTION_TEXT.contains(text) &&
        usesUnprotectedGenericText(plan, text)
    ) {
        items.add(
            RiskItem(
                label = "泛化短词",
                value = -20,
                reason = "短动作词缺少上下文 selector",
            ),
        )
    }
}

private fun addDynamicCountdownScore(items: MutableList<RiskItem>, plan: SelectorPlan) {
    if (!usesExactDynamicCountdownText(plan)) return
    items.add(
        RiskItem(
            label = "动态倒计时",
            value = -45,
            reason = "selector 匹配了含具体秒数的跳过倒计时文本，跨秒数不稳定",
        ),
    )
}

private fun addAdSdkOverlayScore(
    items: MutableList<RiskItem>,
    clickNodes: List<NormalizedSnapshotNode>,
    action: String?,
    isClickPosition: Boolean,
    evaluatedPointTargets: List<NormalizedSnapshotNode>,
    anchorNode: NormalizedSnapshotNode?,
    snapshot: NormalizedSnapshot,
) {
    if (action == "swipe") return
    if (isClickPosition) {
        val hasPointOverlay = evaluatedPointTargets.any { node ->
            !isLargeSelfAnchor(snapshot, node, anchorNode) && isAdSdkOverlayTarget(node)
        }
        if (hasPointOverlay) {
            items.add(
                RiskItem(
                    label = "落点广告遮罩热区",
                    value = -90,
                    reason = "偏移落点命中广告 SDK 遮罩/热区，可能打开广告详情",
                ),
            )
        }
        return
    }
    if (!clickNodes.any(::isAdSdkOverlayTarget)) return
    items.add(
        RiskItem(
            label = "广告遮罩热区",
            value = -90,
            reason = "最终点击目标像广告 SDK 遮罩/热区，可能打开广告详情",
        ),
    )
}

private fun addAdSdkSignatureScore(
    items: MutableList<RiskItem>,
    clickNodes: List<NormalizedSnapshotNode>,
) {
    val target = clickNodes.firstOrNull() ?: return
    if (clickNodes.any(::isAdSdkOverlayTarget)) return
    val match = matchAdSdkSkipSignal(target) ?: return
    items.add(
        RiskItem(
            label = "${match.sdk.label}跳过控件",
            value = 12,
            reason = "命中 ${match.sdk.label} SDK 的跳过控件特征 ${match.signal}",
        ),
    )
}

private fun addAdContextScore(
    items: MutableList<RiskItem>,
    snapshot: NormalizedSnapshot,
    clickNodes: List<NormalizedSnapshotNode>,
    action: String?,
    isClickPosition: Boolean,
    evaluatedPointTargets: List<NormalizedSnapshotNode>,
    anchorNode: NormalizedSnapshotNode?,
) {
    val target = clickNodes.firstOrNull() ?: return

    if (isClickPosition) {
        val hasPointHotArea = evaluatedPointTargets.any { node ->
            !isLargeSelfAnchor(snapshot, node, anchorNode) && isLargeAdHotArea(snapshot, node)
        }
        if (hasPointHotArea) {
            items.add(
                RiskItem(
                    label = "落点广告热区",
                    value = -90,
                    reason = "偏移落点命中广告热区或整屏广告容器",
                ),
            )
            return
        }
    } else if (action != "swipe" && clickNodes.any { isLargeAdHotArea(snapshot, it) }) {
        items.add(
            RiskItem(
                label = "广告热区",
                value = -90,
                reason = if (clickNodes.size > 1) {
                    "命中集合中包含广告热区或整屏广告容器"
                } else {
                    "最终点击目标像广告热区或整屏广告容器"
                },
            ),
        )
        return
    }

    if (hasAdAncestor(snapshot, target) && isSkipOrCloseNode(target)) {
        items.add(
            RiskItem(
                label = "广告容器上下文",
                value = 8,
                reason = "目标位于广告容器内，且具有跳过/关闭语义",
            ),
        )
    }
}

private fun addParentRiskScore(
    items: MutableList<RiskItem>,
    snapshot: NormalizedSnapshot,
    plan: SelectorPlan,
    validation: SelectorValidation,
    isClickPosition: Boolean,
) {
    if (isClickPosition) return
    if (plan !is SelectorPlan.ParentChild || plan.clickTarget != "parent") return
    val parent = validation.clickNodes.firstOrNull() ?: return
    val child = validation.supportNodes.firstOrNull() ?: return
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    val parentRatio = if (screenArea > 0.0) nodeArea(parent.attr) / screenArea else 1.0
    val childArea = maxOf(1.0, nodeArea(child.attr))
    val areaRatio = nodeArea(parent.attr) / childArea

    if (parentRatio > 0.35 || (areaRatio > 6.0 && parentRatio > 0.2)) {
        items.add(
            RiskItem(
                label = "父节点过大",
                value = -20,
                reason = "@ 抬升后的父节点点击区域偏大",
            ),
        )
    }
}

private fun addComplexityScore(items: MutableList<RiskItem>, plan: SelectorPlan) {
    if (plan is SelectorPlan.Simple) return
    val value = if (plan is SelectorPlan.MatchesChain) 6 else -4
    items.add(
        RiskItem(
            label = "结构复杂度",
            value = value,
            reason = if (plan is SelectorPlan.MatchesChain) {
                "上下文链降低泛化短词风险"
            } else {
                "使用了一跳结构关系，需要验证"
            },
        ),
    )
}

private fun addPositionGuardrailScore(
    items: MutableList<RiskItem>,
    positionReport: PositionGuardrailReport?,
) {
    if (positionReport == null) return
    for (err in positionReport.hardErrors) {
        items.add(
            RiskItem(
                label = "偏移坐标错误",
                value = -50,
                reason = err,
            ),
        )
    }
    for (warning in positionReport.softWarnings) {
        items.add(
            RiskItem(
                label = warning.label,
                value = warning.penalty,
                reason = warning.reason,
            ),
        )
    }
}

private fun collectEvaluatedClickPointTargets(
    snapshot: NormalizedSnapshot,
    positionReport: PositionGuardrailReport?,
    anchorNode: NormalizedSnapshotNode?,
): List<NormalizedSnapshotNode> {
    val evaluation = positionReport?.evaluation ?: return emptyList()
    if (!evaluation.inBounds) return emptyList()
    val targetPoint = NodePoint(
        x = Math.round(evaluation.x).toInt(),
        y = Math.round(evaluation.y).toInt(),
    )
    val pick = pickNodeAtPoint(snapshot, targetPoint) ?: return emptyList()
    val targets = mutableListOf(pick.pickedNode)
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    val clickableAncestor = pick.clickableAncestor
    if (
        clickableAncestor != null &&
        clickableAncestor.id != pick.pickedNode.id &&
        (anchorNode == null || clickableAncestor.id != anchorNode.id) &&
        screenArea > 0.0 &&
        nodeArea(clickableAncestor.attr) / screenArea <= 0.25
    ) {
        targets.add(clickableAncestor)
    }
    return targets
}

private fun isLargeSelfAnchor(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
    anchorNode: NormalizedSnapshotNode?,
): Boolean {
    if (anchorNode == null || node.id != anchorNode.id) return false
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    return screenArea > 0.0 && nodeArea(node.attr) / screenArea > 0.35
}

private fun planHasSemanticFeature(plan: SelectorPlan): Boolean =
    getPlanSelectors(plan).any { selector ->
        selector.conditions.any { condition ->
            condition.attr == SelectorAttr.ID ||
                condition.attr == SelectorAttr.VID ||
                condition.attr == SelectorAttr.TEXT ||
                condition.attr == SelectorAttr.DESC
        }
    }

private fun ruleSelectorsHaveSemanticFeature(rule: RuleDraft): Boolean {
    val selectors = ArrayList<String>(rule.matches.size + (rule.anyMatches?.size ?: 0))
    selectors.addAll(rule.matches)
    rule.anyMatches?.let(selectors::addAll)
    return selectors.any { SEMANTIC_RULE_SELECTOR_PATTERN.containsMatchIn(it) }
}

private fun hasContext(plan: SelectorPlan): Boolean =
    plan is SelectorPlan.MatchesChain ||
        plan is SelectorPlan.ContextSibling ||
        plan is SelectorPlan.Sibling

private fun usesUnprotectedGenericText(plan: SelectorPlan, text: String): Boolean {
    if (hasContext(plan)) return false
    if (hasGuardedTextSelector(plan)) return false
    return when (plan) {
        is SelectorPlan.Simple -> selectorUsesGenericText(plan.selector, text)
        is SelectorPlan.ParentChild ->
            selectorUsesGenericText(plan.child, text) ||
                selectorUsesGenericText(plan.parent, text)

        is SelectorPlan.Sibling,
        is SelectorPlan.ContextSibling,
        is SelectorPlan.MatchesChain,
        -> false

        is SelectorPlan.AncestorDescendant ->
            selectorUsesGenericText(plan.descendant, text) ||
                selectorUsesGenericText(plan.ancestor, text)
    }
}

private fun hasGuardedTextSelector(plan: SelectorPlan): Boolean =
    getPlanSelectors(plan).any { selector ->
        val hasText = selector.conditions.any {
            it.attr == SelectorAttr.TEXT || it.attr == SelectorAttr.DESC
        }
        if (!hasText) return@any false
        val guardAttrs = selector.conditions.mapTo(HashSet()) { it.attr }
        (
            guardAttrs.contains(SelectorAttr.TEXT_LENGTH) &&
                guardAttrs.contains(SelectorAttr.VISIBLE_TO_USER)
            ) ||
            (
                hasStableResourceAnchor(selector) &&
                    guardAttrs.contains(SelectorAttr.VISIBLE_TO_USER)
                )
    }

private fun hasStableResourceAnchor(selector: SimpleSelector): Boolean =
    selector.conditions.any { condition ->
        (condition.attr == SelectorAttr.ID || condition.attr == SelectorAttr.VID) &&
            condition.op == SelectorOperator.EQ
    }

private fun selectorUsesGenericText(
    selector: SimpleSelector,
    text: String,
): Boolean = selector.conditions.any { condition ->
    if (condition.attr != SelectorAttr.TEXT && condition.attr != SelectorAttr.DESC) {
        return@any false
    }
    val value = condition.value.toString()
    value == text || text.contains(value) || value.contains(text)
}

private fun usesExactDynamicCountdownText(plan: SelectorPlan): Boolean =
    getPlanSelectors(plan).any { selector ->
        selector.conditions.any { condition ->
            if (condition.attr != SelectorAttr.TEXT && condition.attr != SelectorAttr.DESC) {
                return@any false
            }
            val value = condition.value.toString().trim()
            if (value.isEmpty()) return@any false
            when (condition.op) {
                SelectorOperator.EQ -> isDynamicCountdownText(value)
                SelectorOperator.STARTS_WITH,
                SelectorOperator.CONTAINS,
                SelectorOperator.ENDS_WITH,
                -> isCountdownDigitLiteral(value)

                else -> false
            }
        }
    }

private fun isCountdownDigitLiteral(value: String): Boolean {
    if (isDynamicCountdownText(value)) return true
    if (SKIP_DIGIT_PREFIX_PATTERN.containsMatchIn(value)) return true
    if (COUNTDOWN_BEFORE_SKIP_PATTERN.containsMatchIn(value)) return true
    if (COUNTDOWN_PAREN_PATTERN.matches(value)) return true
    return false
}

private fun hasAdAncestor(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean {
    var pid = node.pid
    while (pid >= 0) {
        val parent = snapshot.nodeById[pid] ?: return false
        if (isAdLikeNode(parent)) return true
        pid = parent.pid
    }
    return false
}

private fun isLargeAdHotArea(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean {
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    val ratio = if (screenArea > 0.0) nodeArea(node.attr) / screenArea else 1.0
    return ratio > 0.2 && isAdLikeNode(node)
}

private fun isAdSdkOverlayTarget(node: NormalizedSnapshotNode): Boolean {
    val value = listOf(node.attr.id, node.attr.vid, node.attr.desc, node.attr.text)
        .filter { !it.isNullOrEmpty() }
        .joinToString(" ")
        .lowercase()
    val hasSkipOrClose = value.contains("skip") ||
        value.contains("跳过") ||
        value.contains("close") ||
        value.contains("关闭")
    val hasOverlaySignal = value.contains("shade") ||
        value.contains("mask") ||
        value.contains("hotarea") ||
        value.contains("hot_area") ||
        value.contains("click_area") ||
        value.contains("clickarea") ||
        value.contains("click_group") ||
        value.contains("ad_click") ||
        value.contains("splash_click")

    return hasOverlaySignal &&
        (hasSkipOrClose || isAdLikeValue(value) || value.contains("click_group"))
}

private fun isAdLikeValue(value: String): Boolean =
    value.contains("advert") ||
        value.contains("splash") ||
        value.contains("interstitial") ||
        value.contains("nativead") ||
        value.contains("ad_") ||
        value.contains("_ad")

private fun isAdLikeNode(node: NormalizedSnapshotNode): Boolean {
    if (detectAdSdkForNode(node) != null) return true
    val value = "${node.attr.id.orEmpty()} ${node.attr.vid.orEmpty()} ${node.attr.name}".lowercase()
    return value.contains("advert") ||
        value.contains("splash") ||
        value.contains("interstitial") ||
        value.contains("nativead") ||
        value.contains("ptgadvertlayout") ||
        value.contains("hotarea") ||
        AD_LIKE_WORD_PATTERN.containsMatchIn(value)
}

private fun isSkipOrCloseNode(node: NormalizedSnapshotNode): Boolean {
    val value = listOf(node.attr.text, node.attr.desc, node.attr.id, node.attr.vid)
        .filter { !it.isNullOrEmpty() }
        .joinToString(" ")
        .lowercase()
    return value.contains("跳过") ||
        value.contains("关闭") ||
        value.contains("skip") ||
        value.contains("close") ||
        value.contains("cancel")
}

private fun getPlanSelectors(plan: SelectorPlan): List<SimpleSelector> = when (plan) {
    is SelectorPlan.Simple -> listOf(plan.selector)
    is SelectorPlan.ParentChild -> listOf(plan.parent, plan.child)
    is SelectorPlan.Sibling -> listOf(plan.target, plan.neighbor)
    is SelectorPlan.ContextSibling -> listOf(plan.context, plan.target)
    is SelectorPlan.MatchesChain -> listOf(plan.context, plan.target)
    is SelectorPlan.AncestorDescendant -> listOf(plan.ancestor, plan.descendant)
}
