package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.findSafeClickableAncestor
import com.gkdrulebuilder.android.domain.core.nodeArea

data class RuleRunObservation(
    val selectorMatched: Boolean,
    val hasTriggerRecord: Boolean = false,
    val actionExecuted: Boolean = false,
    val uiStateChanged: Boolean? = null,
    val clickedWrongTarget: Boolean? = null,
    val intermittent: Boolean? = null,
)

enum class RuleRunDiagnosis(val wire: String) {
    SELECTOR_FAILED("selector_failed"),
    ACTION_FAILED_OR_TOO_EARLY("action_failed_or_too_early"),
    UNSTABLE_TIMING_OR_REFRESH("unstable_timing_or_refresh"),
    DANGEROUS_OR_WRONG_TARGET("dangerous_or_wrong_target"),
    SUCCESS("success"),
    UNKNOWN("unknown"),
}

data class RuleRunDiagnosisResult(
    val diagnosis: RuleRunDiagnosis,
    val debugAdvice: List<String>,
)

private val DISMISS_RESOURCE_PATTERN = Regex("""(^|[_\-.])(skip|close|cancel)([_\-.]|$)""")
private val WORD_AD_PATTERN = Regex("""\bad\b""")
private val COUNTDOWN_NUMBER_PATTERN = Regex("""\d+""")

fun buildActionPlan(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode,
    plan: SelectorPlan,
    validation: SelectorValidation,
    strategyName: MvpStrategyName,
    ruleSettings: RuleSettings,
): RuleActionPlan {
    val targetNode = validation.clickNodes.firstOrNull() ?: pickedNode
    val relatedNodes = uniqueNodes(
        buildList {
            add(pickedNode)
            add(targetNode)
            addAll(validation.clickNodes)
            addAll(validation.supportNodes)
            addAll(ancestorsOf(snapshot, pickedNode))
            addAll(ancestorsOf(snapshot, targetNode))
        },
    )
    val pickedInAdLayer = hasAdContext(snapshot, pickedNode)
    val targetInAdLayer = hasAdContext(snapshot, targetNode)
    val pickedInWebView = hasWebViewContext(snapshot, pickedNode)
    val targetInWebView = hasWebViewContext(snapshot, targetNode)
    val planCrossesLayer = isCrossLayerPlan(plan)
    val hasCountdown = relatedNodes.any { isDynamicCountdownText(readActionText(it)) }
    val hasNativeDismissTarget = isSmallNativeDismissControl(snapshot, targetNode)
    val siblingAdSdk = if (pickedNode.pid >= 0) {
        val parent = snapshot.nodeById[pickedNode.pid]
        parent?.children.orEmpty().any { id ->
            val sibling = snapshot.nodeById[id]
            sibling != null &&
                sibling.attr.visibleToUser &&
                detectAdSdkForNode(sibling) != null
        }
    } else {
        false
    }
    val hasWebOrAdContext = targetInWebView ||
        pickedInWebView ||
        planCrossesLayer ||
        relatedNodes.any(::isWebViewNode) ||
        (
            !hasNativeDismissTarget &&
                (
                    targetInAdLayer ||
                        pickedInAdLayer ||
                        siblingAdSdk ||
                        relatedNodes.any { isLargeAdContainer(snapshot, it) }
                    )
            )
    val hasDynamicFullscreenContext = hasWebOrAdContext ||
        isSplashActivity(snapshot.activityId) ||
        (
            !hasNativeDismissTarget &&
                relatedNodes.any { isLargeAdContainer(snapshot, it) }
            )
    val rawSnapshotActivity = snapshot.activityId.orEmpty().trim()
    val hasDynamicActivity = rawSnapshotActivity.isNotEmpty() &&
        isDynamicActivityId(rawSnapshotActivity)
    val safeSnapshotActivity = if (hasDynamicActivity) "" else rawSnapshotActivity
    val configuredActivityIds = parseActivityIdsSetting(ruleSettings.activityIds)
    val configuredActivityValue = StringOrList.from(configuredActivityIds)
    val needsActivityGuard = configuredActivityIds.isEmpty() &&
        safeSnapshotActivity.isNotEmpty() &&
        isGenericDismissAction(targetNode, relatedNodes)
    val hasExplicitNativeSkipButton = !pickedInWebView &&
        !targetInWebView &&
        (
            hasNativeDismissTarget ||
                (
                    targetNode.attr.clickable &&
                        isSmallDismissControlWithContext(snapshot, targetNode, relatedNodes)
                    )
            )
    val shouldApplyCountdownRetry = hasCountdown &&
        (
            hasWebOrAdContext ||
                (
                    !hasExplicitNativeSkipButton &&
                        !targetNode.attr.clickable &&
                        !hasSafeClickableAncestor(snapshot, targetNode)
                    )
            )
    val likelyCoveredStableNode = strategyName == MvpStrategyName.STABLE_RESOURCE_SEMANTIC &&
        pickedInAdLayer &&
        targetNode.id != pickedNode.id &&
        !isAncestorOf(snapshot, targetNode, pickedNode)

    var actionPlan = RuleActionPlan(
        rankAdjustment = 0,
        riskNotes = emptyList(),
        debugAdvice = buildBaseDebugAdvice(),
    )
    val isSwipeMode = ruleSettings.action == "swipe"
    val isPositionMode = isClickPositionEnabled(ruleSettings)

    if (!isSwipeMode && !isPositionMode) {
        if (hasWebOrAdContext || planCrossesLayer) {
            actionPlan = actionPlan.copy(
                action = "clickCenter",
                matchRoot = true,
                rankAdjustment = actionPlan.rankAdjustment + 4,
                fastQuery = if (hasWebOrAdContext) false else actionPlan.fastQuery,
                riskNotes = actionPlan.riskNotes + "目标处于 WebView/广告容器或跨层级 selector，默认用 clickCenter 并开启 matchRoot。",
            )
        } else if (!targetNode.attr.clickable) {
            actionPlan = actionPlan.copy(
                action = "clickCenter",
                riskNotes = actionPlan.riskNotes + "最终点击节点 clickable=false，默认使用 clickCenter 坐标点击，避免 clickNode 无效。",
            )
        }

        if (!targetNode.attr.clickable && hasSafeClickableAncestor(snapshot, targetNode)) {
            actionPlan = actionPlan.copy(rankAdjustment = actionPlan.rankAdjustment - 12)
        }
    } else if (isPositionMode) {
        if (hasWebOrAdContext || planCrossesLayer) {
            actionPlan = actionPlan.copy(
                matchRoot = true,
                fastQuery = if (hasWebOrAdContext) false else actionPlan.fastQuery,
            )
        }
    }

    if (shouldApplyCountdownRetry) {
        actionPlan = actionPlan.copy(
            actionDelay = pickCountdownDelay(relatedNodes),
            actionMaximum = 3,
            actionCd = 1000,
            rankAdjustment = actionPlan.rankAdjustment + 6,
            riskNotes = actionPlan.riskNotes + "检测到跳过倒计时，延迟点击并允许重试，避免过早点一次后规则休眠。",
        )
    }

    if (needsActivityGuard) {
        actionPlan = actionPlan.copy(
            activityIds = StringOrList.Multiple(listOf(safeSnapshotActivity)),
            rankAdjustment = actionPlan.rankAdjustment + 10,
            riskNotes = actionPlan.riskNotes + "跳过/关闭类泛化动作默认补充当前 Activity，降低误触并减少无效扫描。",
        )
    } else if (configuredActivityIds.isEmpty() && hasDynamicActivity) {
        actionPlan = actionPlan.copy(
            riskNotes = actionPlan.riskNotes + "当前 Activity 含动态后缀，未自动锁定到 activityIds，避免换实例或 SDK 升级后失配。",
        )
    }

    if (hasDynamicFullscreenContext) {
        actionPlan = actionPlan.copy(
            activityIds = configuredActivityValue
                ?: actionPlan.activityIds
                ?: safeSnapshotActivity.takeIf { it.isNotEmpty() }?.let {
                    StringOrList.Multiple(listOf(it))
                },
            forcedTime = 10000,
            matchTime = 10000,
            riskNotes = actionPlan.riskNotes + "动态全屏广告可能不稳定触发无障碍事件，建议 forcedTime=10000。",
        )
    } else if (ruleSettings.matchTime != null) {
        actionPlan = actionPlan.copy(matchTime = ruleSettings.matchTime)
    }

    if (isSplashActivity(snapshot.activityId) || isAppEntryAd(ruleSettings)) {
        actionPlan = actionPlan.copy(resetMatch = "app")
    } else if (ruleSettings.resetMatch.isNotEmpty()) {
        actionPlan = actionPlan.copy(resetMatch = ruleSettings.resetMatch)
    }

    if (!shouldApplyCountdownRetry) {
        ruleSettings.actionMaximum?.let { actionPlan = actionPlan.copy(actionMaximum = it) }
        ruleSettings.actionCd?.let { actionPlan = actionPlan.copy(actionCd = it) }
    }

    actionPlan = applyExplicitActionSettings(
        actionPlan,
        ruleSettings,
        hasDynamicFullscreenContext = hasDynamicFullscreenContext,
        shouldApplyCountdownRetry = shouldApplyCountdownRetry,
    )

    if (strategyName == MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK && pickedInAdLayer) {
        actionPlan = actionPlan.copy(
            rankAdjustment = actionPlan.rankAdjustment + 25,
            riskNotes = actionPlan.riskNotes + "用户实际点击位于 WebView 广告层，优先把该层的跳过按钮作为动作目标。",
        )
    }

    if (likelyCoveredStableNode) {
        actionPlan = actionPlan.copy(
            rankAdjustment = actionPlan.rankAdjustment - 35,
            riskNotes = actionPlan.riskNotes + "稳定原生 ID 可能被上层 WebView/广告层遮挡，不能因为资源 ID 稳定就阻断兜底规则。",
        )
    }

    if (!isSwipeMode && !isPositionMode && isDangerousActionNode(targetNode)) {
        actionPlan = actionPlan.copy(
            rankAdjustment = actionPlan.rankAdjustment - 60,
            riskNotes = actionPlan.riskNotes + "点击目标疑似下载、打开、详情或广告热区，禁止作为首选动作目标。",
        )
    }

    if (isPositionMode) {
        val resolved = resolvePositionDraft(ruleSettings.positionDraft)
        val extraNotes = mutableListOf<String>()
        var extraRankAdjustment = 0
        if (resolved.ok && resolved.position != null) {
            val resolvedAction = if (actionPlan.action == "longClickCenter") {
                "longClickCenter"
            } else {
                "clickCenter"
            }
            actionPlan = actionPlan.copy(
                action = resolvedAction,
                position = resolved.position,
            )
            val effectiveActivityList =
                (actionPlan.activityIds ?: configuredActivityValue)?.asList()
            val report = evaluatePositionGuardrails(
                position = resolved.position,
                snapshot = snapshot,
                anchorNode = targetNode,
                rule = PositionRuleContext(
                    action = resolvedAction,
                    activityIds = effectiveActivityList,
                    matchTime = actionPlan.matchTime?.toLong(),
                    actionMaximum = actionPlan.actionMaximum?.toLong(),
                    actionCd = actionPlan.actionCd?.toLong(),
                    matches = serializePlan(plan),
                ),
            )
            if (report.softWarnings.any { it.code == "dangerous-cta-at-point" }) {
                extraRankAdjustment -= 60
                extraNotes.add("偏移落点疑似下载、打开、详情或广告热区，请调整落点避开危险控件。")
            }
            for (err in report.hardErrors) {
                extraNotes.add("偏移硬阻断：$err")
            }
            for (warning in report.softWarnings) {
                extraNotes.add("偏移风险：${warning.label}（${warning.reason}）")
            }
        } else {
            val firstError = resolved.errors.keys.sorted()
                .joinToString("；") { key -> "$key：${resolved.errors[key]}" }
            extraNotes.add("点击偏移草稿尚不完整，暂不生成 position：$firstError")
        }
        actionPlan = actionPlan.copy(
            rankAdjustment = actionPlan.rankAdjustment + extraRankAdjustment,
            riskNotes = actionPlan.riskNotes + extraNotes,
            debugAdvice = buildClickPositionDebugAdvice(),
        )
    }

    if (isSwipeMode) {
        actionPlan = actionPlan.copy(action = "swipe")
        val draft = ruleSettings.swipeDraft
        if (draft != null && draft.duration > 0) {
            actionPlan = actionPlan.copy(
                swipeArg = GkdSwipeArg(
                    start = draft.start,
                    end = draft.end,
                    duration = draft.duration,
                ),
            )
        } else {
            actionPlan = actionPlan.copy(
                riskNotes = actionPlan.riskNotes + "滑动草稿尚不完整，暂不生成 swipeArg：duration：滑动持续时长必须是大于 0 的整数",
            )
        }
        actionPlan = actionPlan.copy(debugAdvice = buildSwipeDebugAdvice())
    }

    return actionPlan
}

private fun buildClickPositionDebugAdvice(): List<String> = listOf(
    "偏移没点中目标：到 GKD 设置开启「轨迹提示」，核对真机点击红点是否落在关闭按钮上。",
    "换机型点偏了：优先选弹窗卡片或紧邻文案作锚点（按节点偏移），避免裸全屏容器或写死像素。",
    "点掉后误穿透底层：给选择器补 [visibleToUser=true]，并设置 actionMaximum=1 或 actionCd>=800ms。",
)

private fun buildSwipeDebugAdvice(): List<String> = listOf(
    "滑动没生效：到 GKD 设置开启「轨迹提示」，核对绿/橙落点与时长是否贴合触发节点。",
    "滑不动：把起点挪离屏幕边缘手势区，或改用「按屏幕滑动」并加大起终点距离。",
    "反复狂滑：给选择器补 [visibleToUser=true]，并锁定 activityIds 或设置 actionMaximum/actionCd。",
)

private fun applyExplicitActionSettings(
    initialPlan: RuleActionPlan,
    ruleSettings: RuleSettings,
    hasDynamicFullscreenContext: Boolean,
    shouldApplyCountdownRetry: Boolean,
): RuleActionPlan {
    var actionPlan = initialPlan
    val isDefaultSplashPreset =
        ruleSettings.groupName == DEFAULT_RULE_SETTINGS.groupName &&
            ruleSettings.resetMatch == DEFAULT_RULE_SETTINGS.resetMatch

    if (!ruleSettings.action.isNullOrEmpty()) {
        actionPlan = actionPlan.copy(action = ruleSettings.action)
    }
    ruleSettings.actionDelay?.let { actionPlan = actionPlan.copy(actionDelay = it) }
    ruleSettings.forcedTime?.let { actionPlan = actionPlan.copy(forcedTime = it) }
    ruleSettings.matchRoot?.let { actionPlan = actionPlan.copy(matchRoot = it) }
    ruleSettings.matchTime?.let { matchTime ->
        val keepDynamicMatchTime = hasDynamicFullscreenContext &&
            isDefaultSplashPreset &&
            matchTime == DEFAULT_RULE_SETTINGS.matchTime
        if (!keepDynamicMatchTime) {
            actionPlan = actionPlan.copy(matchTime = matchTime)
        }
    }
    ruleSettings.actionMaximum?.let { actionMaximum ->
        val keepCountdownMaximum = shouldApplyCountdownRetry &&
            isDefaultSplashPreset &&
            actionMaximum == DEFAULT_RULE_SETTINGS.actionMaximum
        if (!keepCountdownMaximum) {
            actionPlan = actionPlan.copy(actionMaximum = actionMaximum)
        }
    }
    ruleSettings.actionCd?.let { actionPlan = actionPlan.copy(actionCd = it) }
    return actionPlan
}

fun applyActionPlanToRule(
    rule: RuleDraft,
    actionPlan: RuleActionPlan,
): RuleDraft {
    val nextFastQuery = if (actionPlan.fastQuery == false) {
        null
    } else {
        actionPlan.fastQuery ?: rule.fastQuery
    }
    val resolvedAction = if (
        actionPlan.position != null &&
        rule.action == "longClickCenter" &&
        actionPlan.action == "clickCenter"
    ) {
        "longClickCenter"
    } else {
        actionPlan.action
    }
    val finalAction = resolvedAction ?: rule.action
    val nextSwipeArg = if (finalAction == "swipe") {
        actionPlan.swipeArg ?: rule.swipeArg
    } else {
        null
    }
    val nextPosition = if (finalAction == "swipe") {
        null
    } else {
        actionPlan.position ?: rule.position
    }
    return rule.copy(
        fastQuery = nextFastQuery,
        activityIds = actionPlan.activityIds ?: rule.activityIds,
        action = resolvedAction,
        actionDelay = actionPlan.actionDelay,
        matchTime = actionPlan.matchTime,
        actionMaximum = actionPlan.actionMaximum,
        actionCd = actionPlan.actionCd,
        forcedTime = actionPlan.forcedTime,
        matchRoot = actionPlan.matchRoot,
        resetMatch = actionPlan.resetMatch,
        swipeArg = nextSwipeArg,
        position = nextPosition,
    )
}

fun diagnoseRuleRun(observation: RuleRunObservation): RuleRunDiagnosisResult {
    if (observation.clickedWrongTarget == true) {
        return RuleRunDiagnosisResult(
            RuleRunDiagnosis.DANGEROUS_OR_WRONG_TARGET,
            listOf("点错广告或打开详情时，先检查危险 CTA 黑名单、广告热区和 selector 命中节点。") +
                buildBaseDebugAdvice(),
        )
    }
    if (observation.uiStateChanged == true) {
        return RuleRunDiagnosisResult(
            RuleRunDiagnosis.SUCCESS,
            listOf("selector 匹配、动作执行后 UI 已变化，规则可进入收紧参数阶段。"),
        )
    }
    if (observation.intermittent == true) {
        return RuleRunDiagnosisResult(
            RuleRunDiagnosis.UNSTABLE_TIMING_OR_REFRESH,
            listOf("偶尔关闭偶尔失败时，优先检查 forcedTime、actionDelay、WebView 动态刷新和倒计时变化。") +
                buildBaseDebugAdvice(),
        )
    }
    if (!observation.selectorMatched && !observation.hasTriggerRecord) {
        return RuleRunDiagnosisResult(
            RuleRunDiagnosis.SELECTOR_FAILED,
            listOf("没有触发记录时，优先检查 selector、activityIds、matchRoot 和 matchTime 窗口。") +
                buildBaseDebugAdvice(),
        )
    }
    if (
        observation.hasTriggerRecord ||
        observation.selectorMatched ||
        observation.actionExecuted
    ) {
        if (observation.uiStateChanged == false) {
            return RuleRunDiagnosisResult(
                RuleRunDiagnosis.ACTION_FAILED_OR_TOO_EARLY,
                listOf("有触发记录但广告没关，说明 selector 已经匹配，优先调整 actionDelay、clickCenter、actionMaximum 和 actionCd。") +
                    buildBaseDebugAdvice(),
            )
        }
    }
    return RuleRunDiagnosisResult(RuleRunDiagnosis.UNKNOWN, buildBaseDebugAdvice())
}

private fun buildBaseDebugAdvice(): List<String> = listOf(
    "没触发：检查 selector 是否命中、activityIds 是否过窄、是否需要 matchRoot。",
    "有触发但没关：检查 actionDelay、clickCenter、actionMaximum、actionCd。",
    "偶尔关偶尔不关：检查 forcedTime、倒计时变化和 WebView 动态刷新。",
    "点错广告：检查危险 CTA 黑名单、广告热区和大面积可点击容器。",
)

private fun pickCountdownDelay(nodes: List<NormalizedSnapshotNode>): Int {
    val countdownText = nodes.map(::readActionText).firstOrNull { isDynamicCountdownText(it) }
    val number = countdownText?.let { COUNTDOWN_NUMBER_PATTERN.find(it)?.value }
    if (number == null) return 2500
    return maxOf(2500, minOf((number.toIntOrNull() ?: 0) * 800, 3500))
}

private fun readActionText(node: NormalizedSnapshotNode): String =
    node.attr.text ?: node.attr.desc ?: ""

private fun isGenericDismissAction(
    targetNode: NormalizedSnapshotNode,
    relatedNodes: List<NormalizedSnapshotNode>,
): Boolean = (listOf(targetNode) + relatedNodes).any { node ->
    val value = listOf(node.attr.text, node.attr.desc, node.attr.id, node.attr.vid)
        .filter { !it.isNullOrEmpty() }
        .joinToString(" ")
        .lowercase()
    value.contains("跳过") ||
        value.contains("关闭") ||
        value.contains("取消") ||
        value.contains("暂不") ||
        DISMISS_RESOURCE_PATTERN.containsMatchIn(value)
}

private fun isCrossLayerPlan(plan: SelectorPlan): Boolean =
    plan is SelectorPlan.AncestorDescendant || plan is SelectorPlan.MatchesChain

private fun hasWebViewContext(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean = (listOf(node) + ancestorsOf(snapshot, node)).any(::isWebViewNode)

private fun hasAdContext(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean = (listOf(node) + ancestorsOf(snapshot, node)).any(::isAdLikeNode)

private fun ancestorsOf(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): List<NormalizedSnapshotNode> {
    val ancestors = mutableListOf<NormalizedSnapshotNode>()
    var pid = node.pid
    while (pid >= 0) {
        val parent = snapshot.nodeById[pid] ?: break
        ancestors.add(parent)
        pid = parent.pid
    }
    return ancestors
}

private fun hasSafeClickableAncestor(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean = findSafeClickableAncestor(snapshot, node) != null

private fun isAncestorOf(
    snapshot: NormalizedSnapshot,
    ancestor: NormalizedSnapshotNode,
    node: NormalizedSnapshotNode,
): Boolean {
    var pid = node.pid
    while (pid >= 0) {
        if (pid == ancestor.id) return true
        pid = snapshot.nodeById[pid]?.pid ?: -1
    }
    return false
}

private fun isWebViewNode(node: NormalizedSnapshotNode): Boolean =
    node.attr.name.lowercase().contains("webview")

private fun isAdLikeNode(node: NormalizedSnapshotNode): Boolean {
    if (detectAdSdkForNode(node) != null) return true
    val value = "${node.attr.id.orEmpty()} ${node.attr.vid.orEmpty()} ${node.attr.name}".lowercase()
    return value.contains("advert") ||
        value.contains("splash") ||
        value.contains("interstitial") ||
        value.contains("nativead") ||
        value.contains("ptgadvertlayout") ||
        value.contains("hotarea") ||
        WORD_AD_PATTERN.containsMatchIn(value)
}

private fun isLargeAdContainer(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean {
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    if (screenArea <= 0.0) return false
    return nodeArea(node.attr) / screenArea > 0.35 && isAdLikeNode(node)
}

private fun isSmallNativeDismissControl(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean {
    if (!node.attr.clickable) return false
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    val ratio = if (screenArea > 0.0) nodeArea(node.attr) / screenArea else 1.0
    if (ratio > 0.08) return false

    val value = listOf(node.attr.id, node.attr.vid, node.attr.text, node.attr.desc)
        .filter { !it.isNullOrEmpty() }
        .joinToString(" ")
        .lowercase()

    if (isDangerousActionNode(node)) return false
    if (
        value.contains("shade") ||
        value.contains("mask") ||
        value.contains("hotarea") ||
        value.contains("hot_area") ||
        value.contains("click_area") ||
        value.contains("clickarea") ||
        value.contains("ad_click") ||
        value.contains("splash_click")
    ) {
        return false
    }

    return value.contains("跳过") ||
        value.contains("关闭") ||
        value.contains("skip_ll") ||
        value.contains("skip_btn") ||
        value.contains("sound_and_skip") ||
        value.contains("sound_skip") ||
        value.contains("btn_skip") ||
        value.contains("tv_ad_skip") ||
        value.contains("ad_skip") ||
        value.contains("close") ||
        value.contains("cancel")
}

private fun isSmallDismissControlWithContext(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
    relatedNodes: List<NormalizedSnapshotNode>,
): Boolean {
    if (!node.attr.clickable) return false
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble()
    val ratio = if (screenArea > 0.0) nodeArea(node.attr) / screenArea else 1.0
    if (ratio > 0.08) return false
    if (isDangerousActionNode(node)) return false
    return isGenericDismissAction(node, relatedNodes)
}

private fun isSplashActivity(activityId: String?): Boolean =
    activityId.orEmpty().lowercase().contains("splash")

private fun isAppEntryAd(settings: RuleSettings): Boolean =
    settings.groupName.contains("开屏") || settings.groupName.contains("全屏广告")

private fun isDangerousActionNode(node: NormalizedSnapshotNode): Boolean {
    val value = listOf(node.attr.text, node.attr.desc, node.attr.id, node.attr.vid)
        .filter { !it.isNullOrEmpty() }
        .joinToString(" ")
        .lowercase()
    return listOf(
        "下载",
        "安装",
        "打开",
        "立即打开",
        "查看详情",
        "了解更多",
        "跳转",
        "第三方应用",
        "软件商店",
        "福利",
        "领取",
        "购买",
        "会员",
        "开通",
        "广告热区",
        "hotarea",
        "splashhotarea",
        "shade",
        "mask",
        "click_area",
        "clickarea",
        "click_group",
    ).any { value.contains(it.lowercase()) }
}

private fun uniqueNodes(nodes: List<NormalizedSnapshotNode>): List<NormalizedSnapshotNode> {
    val seen = HashSet<Int>()
    return nodes.filter { seen.add(it.id) }
}
