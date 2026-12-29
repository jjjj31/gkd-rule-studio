package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import java.util.Locale

val RULE_ACTION_NAMES: Map<String, String> = linkedMapOf(
    "click" to "点击",
    "clickNode" to "点击节点",
    "clickCenter" to "点击中心坐标",
    "longClick" to "长按",
    "longClickNode" to "长按节点",
    "longClickCenter" to "长按中心坐标",
    "back" to "返回",
    "swipe" to "滑动",
    "none" to "仅匹配",
)

val DEFAULT_RULE_SETTINGS: RuleSettings = RuleSettings(
    groupName = "开屏广告",
    activityIds = "",
    matchTime = 30000,
    actionMaximum = 1,
    actionCd = null,
    resetMatch = "app",
)

data class RuleSettingsPreset(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
    val detail: String,
    val mode: String? = null,
    val build: (NormalizedSnapshot?) -> RuleSettings,
)

private fun ratioExpression(base: String, ratio: Double): String =
    "$base * ${formatRatioNumber(ratio)}"

private fun formatRatioNumber(ratio: Double): String {
    val fixed = String.format(Locale.US, "%.2f", ratio)
    return fixed.trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

fun buildPresetSwipeDraft(
    direction: String,
    anchor: String,
    duration: Long? = null,
): SwipeDraftConfig {
    val resolvedDuration = duration ?: if (anchor == "screen") 280L else 200L
    val horizontalBase = if (anchor == "screen") "screenWidth" else "width"
    val verticalBase = if (anchor == "screen") "screenHeight" else "height"
    val horizontalKey = if (anchor == "screen") "x" else "left"
    val verticalKey = if (anchor == "screen") "y" else "top"

    val startHorizontal: Double
    val startVertical: Double
    val endHorizontal: Double
    val endVertical: Double

    if (anchor == "screen") {
        when (direction) {
            "up" -> {
                startHorizontal = 0.5
                startVertical = 0.72
                endHorizontal = 0.5
                endVertical = 0.28
            }

            "down" -> {
                startHorizontal = 0.5
                startVertical = 0.28
                endHorizontal = 0.5
                endVertical = 0.72
            }

            "left" -> {
                startHorizontal = 0.82
                startVertical = 0.5
                endHorizontal = 0.18
                endVertical = 0.5
            }

            else -> {
                startHorizontal = 0.18
                startVertical = 0.5
                endHorizontal = 0.82
                endVertical = 0.5
            }
        }
    } else {
        when (direction) {
            "up" -> {
                startHorizontal = 0.5
                startVertical = 0.82
                endHorizontal = 0.5
                endVertical = 0.18
            }

            "down" -> {
                startHorizontal = 0.5
                startVertical = 0.18
                endHorizontal = 0.5
                endVertical = 0.82
            }

            "left" -> {
                startHorizontal = 0.82
                startVertical = 0.5
                endHorizontal = 0.18
                endVertical = 0.5
            }

            else -> {
                startHorizontal = 0.18
                startVertical = 0.5
                endHorizontal = 0.82
                endVertical = 0.5
            }
        }
    }

    val start = positionWith(
        horizontalKey,
        ratioExpression(horizontalBase, startHorizontal),
        verticalKey,
        ratioExpression(verticalBase, startVertical),
    )
    val end = positionWith(
        horizontalKey,
        ratioExpression(horizontalBase, endHorizontal),
        verticalKey,
        ratioExpression(verticalBase, endVertical),
    )
    return SwipeDraftConfig(
        anchor = anchor,
        direction = direction,
        start = start,
        end = end,
        duration = resolvedDuration,
    )
}

private fun positionWith(
    horizontalKey: String,
    horizontalValue: String,
    verticalKey: String,
    verticalValue: String,
): GkdPosition {
    val horizontal = GkdCoordValue.Text(horizontalValue)
    val vertical = GkdCoordValue.Text(verticalValue)
    return when (horizontalKey) {
        "x" -> GkdPosition(x = horizontal, y = vertical)
        else -> GkdPosition(left = horizontal, top = vertical)
    }
}

val RULE_SETTINGS_PRESETS: List<RuleSettingsPreset> = listOf(
    RuleSettingsPreset(
        id = "splash",
        label = "开屏广告",
        shortLabel = "开屏",
        description = "打开应用后一段时间内出现，推荐 30 秒窗口，点一次后停止。",
        detail = "适合刚打开应用时出现的跳过、关闭、进入应用等广告。通常不写 activityIds，靠 matchTime 限制前 30 秒，actionMaximum=1 防止重复点击，resetMatch=app 表示下次重新打开应用再触发。",
        build = {
            RuleSettings(
                groupName = "开屏广告",
                activityIds = "",
                matchTime = 30000,
                actionMaximum = 1,
                actionCd = null,
                resetMatch = "app",
            )
        },
    ),
    RuleSettingsPreset(
        id = "page-modal",
        label = "进入页面弹窗",
        shortLabel = "入页弹窗",
        description = "进入某页面后短时间出现的广告/公告，推荐限制当前 Activity。",
        detail = "适合进入首页、详情页、播放页后立刻出现的公告、全屏广告、运营弹窗。通常填当前 activityIds，matchTime=10000，actionMaximum=1。resetMatch=activity 表示重新进入该页面后可以再处理。",
        build = { snapshot ->
            RuleSettings(
                groupName = "全屏广告",
                activityIds = snapshot?.activityId ?: "",
                matchTime = 10000,
                actionMaximum = 1,
                actionCd = null,
                resetMatch = "activity",
            )
        },
    ),
    RuleSettingsPreset(
        id = "periodic-video",
        label = "视频播放中周期弹窗",
        shortLabel = "播放中弹窗",
        description = "播放过程中反复出现，不推荐 matchTime，靠 match 重置和 actionCd 防连点。",
        detail = "适合看视频、直播、阅读过程中每隔一段时间弹出的广告。不要默认填 matchTime，因为广告不是只在进入页面前几秒出现。通常填当前 activityIds、actionMaximum=1、actionCd=3000、resetMatch=match。",
        build = { snapshot ->
            RuleSettings(
                groupName = "全屏广告",
                activityIds = snapshot?.activityId ?: "",
                matchTime = null,
                actionMaximum = 1,
                actionCd = 3000,
                resetMatch = "match",
            )
        },
    ),
    RuleSettingsPreset(
        id = "random-interstitial",
        label = "随机插屏广告",
        shortLabel = "随机插屏",
        description = "不知道什么时候会跳出来的全屏/半屏广告弹窗，不推荐短 matchTime。",
        detail = "适合使用应用过程中随机弹出的插屏、半屏、广告 SDK 弹窗。通常填当前 activityIds，不要填 matchTime，因为它不是进入应用或页面后固定几秒出现。建议 actionMaximum=1、actionCd=3000、resetMatch=match，目标消失后下次再出现可以重新处理，同时避免连续误点。",
        build = { snapshot ->
            RuleSettings(
                groupName = "插屏广告",
                activityIds = snapshot?.activityId ?: "",
                matchTime = null,
                actionMaximum = 1,
                actionCd = 3000,
                resetMatch = "match",
            )
        },
    ),
    RuleSettingsPreset(
        id = "resume-ad",
        label = "后台返回广告",
        shortLabel = "后台返回",
        description = "把应用放到后台再切回来后出现的广告，推荐限制当前 Activity。",
        detail = "适合切到后台、锁屏、从其它应用重新回到应用后弹出的广告。通常填当前 activityIds，matchTime=15000 覆盖重新回到应用后的短窗口，actionMaximum=1 防重复点击，resetMatch=activity 表示重新回到应用页面后可以再次判断。",
        build = { snapshot ->
            RuleSettings(
                groupName = "后台返回广告",
                activityIds = snapshot?.activityId ?: "",
                matchTime = 15000,
                actionMaximum = 1,
                actionCd = null,
                resetMatch = "activity",
            )
        },
    ),
    RuleSettingsPreset(
        id = "feed-ad",
        label = "局部/信息流广告",
        shortLabel = "局部广告",
        description = "页面内可能多次出现，推荐限制当前 Activity，不设 actionMaximum。",
        detail = "适合列表、信息流、卡片里的关闭按钮。不建议 actionMaximum=1，否则同一页面后续广告可能不再处理。建议填 activityIds 和 actionCd=3000，selector 本身必须足够窄。",
        build = { snapshot ->
            RuleSettings(
                groupName = "局部广告",
                activityIds = snapshot?.activityId ?: "",
                matchTime = null,
                actionMaximum = null,
                actionCd = 3000,
                resetMatch = "",
            )
        },
    ),
    RuleSettingsPreset(
        id = "update",
        label = "更新提示",
        shortLabel = "更新",
        description = "通常只需点一次，推荐 10 秒窗口并按 app 重置。",
        detail = "适合版本更新、升级提醒。通常填当前 activityIds，matchTime=10000，actionMaximum=1，resetMatch=app。按钮文本如取消、以后再说时要配合标题上下文。",
        build = { snapshot ->
            RuleSettings(
                groupName = "更新提示",
                activityIds = snapshot?.activityId ?: "",
                matchTime = 10000,
                actionMaximum = 1,
                actionCd = null,
                resetMatch = "app",
            )
        },
    ),
    RuleSettingsPreset(
        id = "permission",
        label = "权限/通知/评价提示",
        shortLabel = "权限/评价",
        description = "通常只需点一次，推荐限制当前 Activity，10 秒窗口。",
        detail = "适合通知权限、定位权限、好评评分、青少年模式等引导弹窗。通常填当前 activityIds，matchTime=10000，actionMaximum=1，resetMatch=app。",
        build = { snapshot ->
            RuleSettings(
                groupName = "权限提示",
                activityIds = snapshot?.activityId ?: "",
                matchTime = 10000,
                actionMaximum = 1,
                actionCd = null,
                resetMatch = "app",
            )
        },
    ),
    RuleSettingsPreset(
        id = "function",
        label = "功能类自动确认",
        shortLabel = "功能",
        description = "用户主动流程，推荐限制当前 Activity，不默认设置短窗口。",
        detail = "适合扫码登录确认、展开订单、勾选选项等用户主动操作流程。通常填 activityIds，不默认设置 matchTime/actionMaximum，避免正常流程中失效。",
        build = { snapshot ->
            RuleSettings(
                groupName = "功能类-自动生成",
                activityIds = snapshot?.activityId ?: "",
                matchTime = null,
                actionMaximum = null,
                actionCd = null,
                resetMatch = "",
            )
        },
    ),
    RuleSettingsPreset(
        id = "swipe-feed",
        mode = "swipe",
        label = "短视频/信息流自动划走",
        shortLabel = "信息流划走",
        description = "识别短视频/信息流里的广告特征节点后，按屏幕比例上滑划走。",
        detail = "适合短视频、信息流里的广告卡片/「广告」标签。锁定当前 activityIds，按屏幕从 72% 上滑到 28%，actionCd=1200 防连滑，不设 actionMaximum/matchTime。",
        build = { snapshot ->
            RuleSettings(
                groupName = "信息流滑动跳过",
                activityIds = snapshot?.activityId ?: "",
                action = "swipe",
                actionDelay = 200,
                actionCd = 1200,
                actionMaximum = null,
                matchTime = null,
                resetMatch = "",
                swipeDraft = buildPresetSwipeDraft("up", "screen", 280),
            )
        },
    ),
    RuleSettingsPreset(
        id = "swipe-card",
        mode = "swipe",
        label = "卡片/横幅侧滑关闭",
        shortLabel = "卡片侧滑",
        description = "在卡片/横幅触发节点自身边界内右滑关闭，可一键改左/下滑。",
        detail = "适合列表广告卡片、系统通知、底部横幅等局部容器。按节点从 18% 右滑到 82%，actionDelay=300、actionCd=1200 防连滑，不设 actionMaximum/matchTime。",
        build = { snapshot ->
            RuleSettings(
                groupName = "局部卡片侧滑",
                activityIds = snapshot?.activityId ?: "",
                action = "swipe",
                actionDelay = 300,
                actionCd = 1200,
                actionMaximum = null,
                matchTime = null,
                resetMatch = "",
                swipeDraft = buildPresetSwipeDraft("right", "node", 200),
            )
        },
    ),
    RuleSettingsPreset(
        id = "swipe-splash",
        mode = "swipe",
        label = "开屏/引导页单次滑动",
        shortLabel = "开屏滑动",
        description = "开屏或引导页出现时按屏幕上滑一次，10 秒窗口内仅执行一次。",
        detail = "适合开屏广告、引导页「上滑继续」等。不限 activityIds，靠 matchTime=10000 与 actionMaximum=1 限制单次，resetMatch=app 表示重新打开应用后再判断。",
        build = {
            RuleSettings(
                groupName = "开屏滑动跳过",
                activityIds = "",
                action = "swipe",
                actionDelay = null,
                actionCd = 1200,
                actionMaximum = 1,
                matchTime = 10000,
                resetMatch = "app",
                swipeDraft = buildPresetSwipeDraft("up", "screen", 280),
            )
        },
    ),
)

val DEFAULT_SWIPE_PRESET_ID: String = "swipe-feed"

fun getRuleSettingsPresetsForMode(mode: String): List<RuleSettingsPreset> =
    RULE_SETTINGS_PRESETS.filter { (it.mode ?: "click") == mode }
