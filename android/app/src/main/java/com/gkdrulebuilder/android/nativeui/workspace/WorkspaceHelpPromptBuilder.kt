package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.ai.AiCandidateVerification
import com.gkdrulebuilder.android.domain.ai.AiCandidateVerificationOptions
import com.gkdrulebuilder.android.domain.ai.AiRuleCandidate
import com.gkdrulebuilder.android.domain.ai.AiRuleVerification
import com.gkdrulebuilder.android.domain.ai.AiVerificationFailureCode
import com.gkdrulebuilder.android.domain.ai.AiVerificationStatus
import com.gkdrulebuilder.android.domain.ai.AiVerifiedNode
import com.gkdrulebuilder.android.domain.ai.CandidatePositionSummary
import com.gkdrulebuilder.android.domain.ai.FewShotHit
import com.gkdrulebuilder.android.domain.ai.analyzeRuleClickPosition
import com.gkdrulebuilder.android.domain.ai.candidateHasPositionRule
import com.gkdrulebuilder.android.domain.ai.collectCandidatePositionSummaries
import com.gkdrulebuilder.android.domain.ai.retrieveOnDeviceFewShot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.NodePickResult
import com.gkdrulebuilder.android.domain.core.buildVisualTargetIds
import com.gkdrulebuilder.android.domain.core.canSelectorFastQuery
import com.gkdrulebuilder.android.domain.core.findSafeClickableAncestorWithDiagnostics
import com.gkdrulebuilder.android.domain.core.getUnsafeClickableTargetReason
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.rules.ClickPositionAnchor
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdSwipeArg
import com.gkdrulebuilder.android.domain.rules.RiskWords
import com.gkdrulebuilder.android.domain.rules.RULE_SETTINGS_PRESETS
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.StringOrList
import com.gkdrulebuilder.android.domain.rules.detectPositionAnchor
import com.gkdrulebuilder.android.domain.rules.formatPositionSummary
import com.gkdrulebuilder.android.domain.rules.isClickPositionEnabled
import com.gkdrulebuilder.android.domain.rules.isDynamicActivityId
import com.gkdrulebuilder.android.domain.rules.isDynamicCountdownText
import com.gkdrulebuilder.android.domain.rules.isSkipLikeText
import com.gkdrulebuilder.android.domain.rules.resolvePositionDraft
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateAnchor
import com.gkdrulebuilder.android.domain.swipe.SwipeScreenSize
import com.gkdrulebuilder.android.domain.swipe.SwipeTriggerBounds
import com.gkdrulebuilder.android.domain.swipe.buildCoordinateEnv
import com.gkdrulebuilder.android.domain.swipe.collectAppDraftSwipeHardErrors
import com.gkdrulebuilder.android.domain.swipe.detectSwipeAnchor
import com.gkdrulebuilder.android.domain.swipe.evaluateGkdPosition
import com.gkdrulebuilder.android.domain.swipe.formatSwipeSummary
import com.gkdrulebuilder.android.domain.swipe.resolveSwipeDraftToArg
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

data class WorkspaceScenarioInfo(
    val label: String,
    val description: String? = null,
)

const val AI_RULE_OUTPUT_CONTRACT = """字段类型硬约束（违反任何一条都视为非法输出）：
- app.id 必须是非空字符串，且等于上下文给出的 appId。
- app.groups 必须是非空数组；groups[].key 必须是整数，name 必须是非空字符串，rules 必须是非空数组。
- rules[].matches、anyMatches、excludeMatches、excludeAllMatches 必须是选择器字符串数组，不能是对象、布尔值或数字。
- activityIds 和 excludeActivityIds 必须是字符串或字符串数组。
- fastQuery、enable、matchRoot 必须是布尔值 true/false。matchRoot 不是选择器，不能写 'content_container' 这类字符串。
- fastQuery: true 严苛适用条件：仅当规则中每条 selector 最右侧匹配单元都包含精确 id="..." / vid="..." 或非正则 text（= / ^= / ${'$'}= / *=），且 id/vid/text 必须位于最右侧节点首个独立 [...] 中，不与其它属性用 && 混写（如 [vid="x"][clickable=true] 支持，但 [clickable=true][vid="x"] 和 [vid="x" && clickable=true] 均不支持 fastQuery），且目标不在 WebView 内时才允许开启 fastQuery: true；纯 desc、纯类名/宽高结构、正则 ~=，或最右侧节点无 id/vid/text（如 [text="广告"] + @ImageView、FrameLayout > @ImageView[width<120]）必须省略 fastQuery 或设为 false。
- action 只能是 click、clickNode、clickCenter、longClick、longClickNode、longClickCenter、back、swipe、none。
- resetMatch 只能是 app、activity 或 match。
- actionDelay、actionCd、forcedTime、matchTime、actionMaximum 均为非负整数（其中 actionMaximum >= 1）。
- 不要新增或拼错字段名；字段名和值类型必须与下面示例一致。
- 所有 selector 只能出现在 matches/anyMatches/excludeMatches/excludeAllMatches 的字符串元素中，并且必须是合法 GKD selector。"""

const val AI_SWIPE_RULE_CONTRACT = """GKD v1.13+ 滑动规则硬约束（违反任何一条都会导致整组规则编译失败或狂滑，视为无效输出）：
- 滑动规则必须显式写 action: "swipe"，且严禁同时写 position 坐标（两者互斥）。
- 必须提供 swipeArg: { start, end, duration }：duration 必须是正整数毫秒（翻页建议 180~350ms，卡片侧滑建议 120~250ms），禁止 0、负数、小数。
- swipeArg.start 与 swipeArg.end 必须是合法 Position 对象：横轴（left/right/x）与纵轴（top/bottom/y）各至少填 1 个；严禁输出任何 null 键，未使用的键必须直接省略。
- 坐标表达式仅允许 GKD v1.13+ 的 9 个变量（left/top/right/bottom/width/height/screenWidth/screenHeight/random）+ 四则运算 + - * / % + 圆括号 + 单前缀 +/-。
- 严禁使用幂运算 ^ / **、任何函数（min/max/clamp/round 等）、.5 / 2. 这类残缺小数、隐式乘法（如 2width），以及写死的绝对像素常量（跨分辨率会偏离）。
- 按屏幕滑动用 x/y 配 screenWidth/screenHeight 的比例表达式（如 x: 'screenWidth * 0.5'）；按节点滑动用 left/top 配 width/height 的比例表达式（如 left: 'width * 0.2'）。
- 滑动触发节点只用于识别何时触发，不需要 clickable=true；不要为了可点击强行用 @ 抬升至外层容器，也不要把动作改写为 clickCenter。
- 选择器必须带 [visibleToUser=true]，规避 ViewPager 离屏缓存节点反复狂滑；并合理设置防连滑参数（如信息流 actionDelay: 200 + actionCd: 1200 且不设 actionMaximum: 1）。"""

const val AI_RULE_OUTPUT_EXAMPLE = """{
  candidates: [{
    id: 'candidate-a',
    title: '测试版 A',
    summary: '用稳定 vid 立即点击关闭按钮，满足 fastQuery 条件',
    risk: '若同页复用该 vid 可能误触',
    app: {
      id: 'com.example.app',
      name: '示例应用',
      groups: [{
        key: 0,
        name: '开屏广告',
        matchTime: 10000,
        actionMaximum: 1,
        resetMatch: 'app',
        rules: [{
          key: 0,
          matches: ['[vid="ad_close"][visibleToUser=true]'],
          activityIds: ['com.example.app.SplashActivity'],
          fastQuery: true,
        }],
      }],
    },
  }, {
    id: 'candidate-b',
    title: '测试版 B',
    summary: '无 ID 图标用业务文案多段锚点配合 clickCenter 立即点击，不开 fastQuery',
    risk: '若弹窗文案变动则无法触发',
    app: {
      id: 'com.example.app',
      name: '示例应用',
      groups: [{
        key: 0,
        name: '全屏广告',
        matchTime: 10000,
        actionMaximum: 1,
        resetMatch: 'activity',
        rules: [{
          key: 0,
          matches: ['[text="会员限时特惠"]', '[desc="关闭"][visibleToUser=true]'],
          action: 'clickCenter',
        }],
      }],
    },
  }],
}"""

const val AI_SWIPE_RULE_EXAMPLE = """{
  candidates: [{
    id: 'candidate-swipe-a',
    title: '测试版 A：短视频按屏幕上滑',
    summary: '按屏幕中轴从下往上滑动，把当前短视频/广告划走',
    risk: '若页面存在上下嵌套滚动容器可能只滚动内容而不切页',
    app: {
      id: 'com.example.app',
      name: '示例应用',
      groups: [{
        key: 0,
        name: '短视频自动上滑',
        activityIds: ['com.example.app.FeedActivity'],
        actionDelay: 200,
        actionCd: 1200,
        rules: [{
          key: 0,
          matches: ['[text="广告"][visibleToUser=true]'],
          action: 'swipe',
          swipeArg: {
            start: { x: 'screenWidth * 0.5', y: 'screenHeight * 0.72' },
            end: { x: 'screenWidth * 0.5', y: 'screenHeight * 0.28' },
            duration: 280,
          },
        }],
      }],
    },
  }, {
    id: 'candidate-swipe-b',
    title: '测试版 B：广告卡片按节点右滑关闭',
    summary: '在广告卡片自身边界内从左向右横向滑动，关闭该卡片',
    risk: '若卡片未监听水平滑动方向则可能滑不动',
    app: {
      id: 'com.example.app',
      name: '示例应用',
      groups: [{
        key: 0,
        name: '广告卡片侧滑关闭',
        activityIds: ['com.example.app.FeedActivity'],
        actionDelay: 300,
        actionCd: 1200,
        rules: [{
          key: 0,
          matches: ['[text="广告"][visibleToUser=true]'],
          action: 'swipe',
          swipeArg: {
            start: { left: 'width * 0.18', top: 'height * 0.5' },
            end: { left: 'width * 0.82', top: 'height * 0.5' },
            duration: 200,
          },
        }],
      }],
    },
  }],
}"""

const val AI_POSITION_RULE_CONTRACT = """GKD v1.13+ 点击偏移规则硬约束（违反任何一条都会导致规则静默失效或编译失败，视为无效输出）：
- 必须在规则级（rules[i]）显式写 action: "clickCenter"（存量长按保持 "longClickCenter"），严禁省略 action 或写成 click/clickNode/longClick/longClickNode/back/none/swipe（否则在可点击锚点上会静默忽略 position 或直接失效）。
- 严禁把 action 或 position 写到规则组级（groups[i]）：GKD v1.13.2 会静默丢弃规则组级 action/position/swipeArg，必须全部落到规则级 rules[i]。
- 必须提供规则级 position 对象：横轴（left/right/x）与纵轴（top/bottom/y）各至少填 1 个；严禁输出任何 null 键（未使用的键直接省略）；与 swipeArg 严格互斥，严禁同时携带 position 与 swipeArg。
- 坐标表达式仅允许 GKD v1.13+ 的 9 个变量（left/top/right/bottom/width/height/screenWidth/screenHeight/random）+ 四则运算 + - * / % + 圆括号 + 单前缀 +/-。
- 严禁使用幂运算 ^ / **、任何函数（min/max/clamp/round 等）、.5 / 2. 这类残缺小数、隐式乘法（如 2width），以及写死的绝对像素常量（注意：选择器内仍禁止 [left=...]/[top=...] 像素过滤，偏移坐标写在规则级 position 中用相对比例表达）。
- 跨分辨率写法：拉伸型竖向容器（高占比 >= 65% 或高宽比 >= 1.4）贴顶/贴底边缘点击（含外沿）纵轴乘 width（如 width * k）抗全面屏比例拉伸；弹窗卡片、横条、按钮或容器垂直中段纵轴乘 height（如 height * k）；点击锚点边界外的悬浮关闭按钮时允许近边负系数（如 right: '-width * 0.0563', top: '-height * 0.0571'），只要最终落点在屏幕物理边界内即合法。
- 选择器必须带 [visibleToUser=true] 防离屏或底层残留节点盲点；锚点节点只用于识别弹窗特征并作为坐标参考系，不需要 clickable=true，严禁为了可点击强行用 @ 抬升到改变边界的外层容器。
- 允许改选同弹窗内更稳的锚点节点（如弹窗卡片容器或内部稳定业务文案节点替代裸全屏 ViewGroup），并按新锚点边界重算相对 position，只要实算落点精准命中用户期望落点像素 (px, py) 附近即可。"""

const val AI_POSITION_RULE_EXAMPLE = """{
  candidates: [{
    id: 'candidate-position-a',
    title: '测试版 A：弹窗卡片右上角微外偏移关闭',
    summary: '以弹窗卡片为锚点，用规则级 clickCenter 与微外偏移精准点击右上角自绘关闭钮',
    risk: '若弹窗卡片文案变动可能无法触发',
    app: {
      id: 'com.example.app',
      name: '示例应用',
      groups: [{
        key: 0,
        name: '弹窗广告',
        matchTime: 10000,
        actionMaximum: 1,
        actionCd: 1200,
        resetMatch: 'activity',
        rules: [{
          key: 0,
          matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
          activityIds: ['com.example.app.TaskActivity'],
          action: 'clickCenter',
          position: {
            right: '-width * 0.0563',
            top: '-height * 0.0571',
          },
        }],
      }],
    },
  }, {
    id: 'candidate-position-b',
    title: '测试版 B：拉伸竖向容器贴顶 width * k 偏移关闭',
    summary: '锚定拉伸广告容器并按纵轴 width * k 定位顶部关闭按钮，适配不同长宽比全面屏',
    risk: '若顶部状态栏高度差异较大可能需在画布微调',
    app: {
      id: 'com.example.app',
      name: '示例应用',
      groups: [{
        key: 0,
        name: '全屏广告',
        matchTime: 10000,
        actionMaximum: 1,
        actionCd: 1200,
        resetMatch: 'activity',
        rules: [{
          key: 0,
          matches: ['@FrameLayout[vid="ad_splash_container"][visibleToUser=true] > [text="广告"]'],
          activityIds: ['com.example.app.AdActivity'],
          action: 'clickCenter',
          position: {
            right: 'width * 0.088',
            top: 'width * 0.148',
          },
        }],
      }],
    },
  }],
}"""

const val POSITION_TRAIL_HINT =
    "真机核对提示：建议开启 GKD「轨迹提示」，测试一次即可直接看到真机点击红点是否落在关闭按钮上。"

fun getAiRuleOutputContract(
    includeSwipe: Boolean = false,
    includePosition: Boolean = false,
): String {
    val parts = mutableListOf(AI_RULE_OUTPUT_CONTRACT)
    if (includeSwipe) parts += AI_SWIPE_RULE_CONTRACT
    if (includePosition) parts += AI_POSITION_RULE_CONTRACT
    return parts.joinToString("\n\n")
}

fun getAiRuleOutputExample(
    includeSwipe: Boolean = false,
    includePosition: Boolean = false,
): String {
    val parts = mutableListOf(AI_RULE_OUTPUT_EXAMPLE)
    if (includeSwipe) parts += AI_SWIPE_RULE_EXAMPLE
    if (includePosition) parts += AI_POSITION_RULE_EXAMPLE
    return parts.joinToString("\n\n")
}

private const val FULLSCREEN_MASK_AREA_THRESHOLD = 0.85

private val HOT_AREA_OR_MASK_RE =
    Regex("""(?:shade|mask|hot_?area|click_?area|ad_?click|splash_?click|click_?group)""", RegexOption.IGNORE_CASE)
private val HARDCODED_POSITION_ATTR_RE =
    Regex("""(?:^|[\s&|(,!])(?:left|top|right|bottom)\s*(?:=|!=|<|>|<=|>=)""")
private val TEXT_DESC_LITERAL_RE =
    Regex("""(?:^|[\s&|(])(?:text|desc)\s*=\s*(["'])((?:\\.|(?!\1).)*)\1""", RegexOption.DOT_MATCHES_ALL)
private val CHAINED_SPACE_TEXT_RE =
    Regex("""\[(?:text|desc)[^\]]*\][^\n]*\s+\[(?:text|desc)""")
private val GENERIC_DISMISS_LABELS = setOf(
    "关闭",
    "取消",
    "跳过",
    "确定",
    "确认",
    "知道",
    "知道了",
    "不再提示",
    "close",
    "cancel",
    "skip",
    "ok",
)
private val DANGEROUS_CTA_WORDS: List<String> = (
    RiskWords.DANGEROUS_CLICK_WORDS +
        listOf("下载", "安装", "打开", "立即打开", "查看详情", "了解更多", "跳转", "购买")
    ).distinct()

private val GKD_RULE_HARD_RULES = listOf(
    "硬规则（违反任一条都视为无效输出）：",
    "- 第一条候选（candidate-a）必须命中 pickedNode 本身、与它矩形重合的视觉摞，或它的安全 clickable 父容器；禁止用同屏标题、兄弟 CTA、无关关闭图标代替目标。",
    "- 属性名和值必须原样照抄节点树：树里写 id=... 就用 [id=\"...\"]；树里写 vid=... 才用 [vid=\"...\"]。不要把 id 的包名前缀去掉改成 vid。",
    "- 本任务只允许使用材料中出现的 selector 属性：id、vid、text、desc、clickable、visibleToUser、childCount、index、depth、width、height（width/height 仅作次级尺寸过滤）。禁止 [bounds=...]、[class=...] 以及 [left=...]/[top=...]/[right=...]/[bottom=...] 固定像素坐标；控件类名只能作为类型前缀。",
    "- 点击目标：如果文字节点的 clickable=false，而父/祖先有安全 clickable=true 容器（面积占比 <= 15% 且非遮罩/热区/正向 CTA），优先写 @[clickable=true] > [text=\"...\"]，或直接选安全可点击父容器；若外层仅是大面积容器或广告热区，严禁 @ 抬升，必须改用 action: \"clickCenter\"。",
    "- 如果写成 Parent > Child，且 Parent 是安全 clickable=true、Child 是 clickable=false，必须在 Parent 前加 @；没有 @ 时点击目标是 Child。",
    "- > 只匹配直接子节点；文字在孙节点时，用 @[clickable=true] > * > [text=\"...\"] 或 @[clickable=true] [text=\"...\"]（空格后代），不要盲写 > 导致 0 命中。",
    "- 同框挂多个文本/描述锚点时，禁止把两个 [text=...]/[desc=...] 用连续空格写进同一条 selector（例如 A [text=\"文案1\"] [text=\"文案2\"] 表示后者是前者的子孙，几乎必 0 命中）；请拆成 matches 多段数组（前几条写上下文锚点，最后一条写点击目标），或用兄弟关系 +。",
    "- 正向 CTA（下载/安装/打开/查看详情/立即购买等）只能作为上下文锚点，不能作为点击目标；如果 selector 的唯一命中是正向 CTA，action 必须是 back 或 none，不能 click/clickCenter。",
    "- 禁止用 [left=...]/[top=...]/[right=...]/[bottom=...] 等固定屏幕像素坐标定位控件（不同设备分辨率会失效）；当控件无 id/vid/text/desc 时，必须用弹窗内的稳定业务文案做前置锚点，若 clickable=false 则配 action: \"clickCenter\"。",
    "- 几何属性（width/height）只能作为已有 text/id/vid/desc 锚点之后的次级过滤；不要单独用 [clickable=true][width=...][height=...] 作为主选择器。",
    "- fastQuery: true 严苛约束：仅当规则中每条 selector 最右侧匹配单元都包含精确 id/vid 或非正则 text，且 id/vid/text 必须位于最右侧节点首个独立 [...] 中，不与其它属性用 && 混写（如 [vid=\"x\"][clickable=true] 支持，但 [clickable=true][vid=\"x\"] 和 [vid=\"x\" && clickable=true] 均不支持 fastQuery），且目标不在 WebView 内时才开启；纯 desc、无字图标、纯类名/宽高结构、或最右侧节点无 id/vid/text 必须省略 fastQuery 或设为 false。",
    "- 严禁默认添加 actionDelay；测试版 A/B 默认立即点击，仅在倒计时刚出现不可点或已触发未关闭时，才在测试版 C 按需测试 actionDelay。",
    "- 多分支请用 anyMatches 数组；不要把顶层逗号写进单条 selector。",
    "- 输出要短：summary 和 risk 各不超过 1 句话；默认 3 个候选，不要为了凑数输出第 4 个；接近长度限制时优先保证 JSON 完整闭合。",
)

private val GKD_RULE_DIAGNOSIS_STEPS = listOf(
    "5 步规则排查思路（按顺序完成后再落笔）：",
    "1. 查 clickable 与安全可点击父容器：锁定 pickedNode/视觉摞；不可点击时向上找安全 clickable=true 父容器（过滤面积 > 15%、shade/mask/hotArea/click_area/ad_click/splash_click/click_group 及正向 CTA），用 @ 抬升；若外层仅为大面积容器或广告热区，严禁 @ 抬升，改用 action: \"clickCenter\"。",
    "2. 查同屏冲突与全屏遮罩：核对是否存在同屏同名 text / 同 desc / 同 vid / 同 id 冲突节点及面积 > 85% 的全屏遮罩层；若有冲突必须补充兄弟/祖先/弹窗业务文案锚点收窄，禁止裸写冲突属性。",
    "3. 选稳定锚点并避坑：严禁写死倒计时数字（改用 text^=/text${'$'}=）、严禁写死 left/top/right/bottom 坐标、严禁写死带动态数字/匿名后缀的 activityId、严禁点击正向 CTA。",
    "4. 决策 action / fastQuery / actionDelay：严禁默认加 actionDelay；严禁对纯 desc、无字图标、WebView 或最右侧节点无 id/vid/text 的规则开 fastQuery: true；仅不可点且无安全父容器/WebView 自绘时设 action: \"clickCenter\"。",
    "5. 对照真实节点树自检：逐条确认 id/vid 真实存在且未混用、父子 > 与后代层级准确、@ 指向安全可点击节点、JSON5 字段类型合法完整。",
)

private val GKD_RULE_CONTRAST_EXAMPLES = listOf(
    "高频错误对照（只学写法，不要照抄示例里的值）：",
    "- 树里是 #8 Button id=com.demo:id/tv_cancel text=\"取消\"：写 [id=\"com.demo:id/tv_cancel\"]，不要写 [vid=\"tv_cancel\"]。",
    "- 目标是 #13 LinearLayout clickable=true，文字在 #15 TextView clickable=false：写 @[clickable=true] > [text=\"不感兴趣\"]，不要只写 [text=\"不感兴趣\"]。",
    "- 弹窗右上角无字无 ID 关闭图标：写 matches: ['[text=\"跳转微信\"]', 'FrameLayout > @ImageView[width<120 && height<120]'] 并设 action: \"clickCenter\"（且不开 fastQuery）；不要写 [left=...][top=...] 像素坐标，也不要用连续空格串联两个平行 [text=...] 节点。",
    "- 树里只给 bounds=...：不要写 [bounds=...]；用 text/id/vid/desc，几何属性（width/height）只做次级过滤。",
)

private val GKD_RULE_SELF_CHECK = listOf(
    "输出前自检（在内部完成，不要输出自检过程）：",
    "1. 每个 [vid=...] 对应的节点行真的有 vid= 吗？只有 id= 的必须写 [id=...]。",
    "2. selector 里有没有 bounds/class 或硬编码 left=/top=/right=/bottom= 像素坐标？有没有把两个平行 [text=...] 用空格串联？",
    "3. 第一条候选是否命中 pickedNode 本身、视觉摞或安全 clickable 父容器？有没有误抬升到大面积/热区遮罩，或跳到同屏标题、兄弟 CTA、无关关闭图标？",
    "4. 如果用了 Parent > Child，Parent 安全 clickable 且 Child 不可点击，Parent 前有没有 @？",
    "5. > 是否只用于直接子节点？文字在孙节点时有没有用 > * > 或空格后代？",
    "6. 最终点击节点是安全 clickable=true 吗？不可点且无安全父容器时是否设置了 action: \"clickCenter\"？",
    "7. 纯 desc / 无字图标 / WebView / 最右侧无 id/vid/text 的规则是否已关闭或省略 fastQuery？是否避免了无故默认加 actionDelay？",
    "8. 有没有把正向 CTA 当成点击目标？多分支是否放进了 anyMatches，而不是单条 selector 的顶层逗号？",
    "9. 只输出一个 json5 代码块，candidates 2-4 个。",
)

private val SWIPE_RULE_HARD_RULES = listOf(
    "滑动规则硬规则（GKD v1.13+）：",
    "- 必须显式写 action: \"swipe\" 且不混带 position；swipeArg 必须提供 start/end 与正整数 duration（翻页 180~350ms、卡片侧滑 120~250ms）。",
    "- swipeArg.start/end 横轴（left/right/x）与纵轴（top/bottom/y）各至少填 1 个，严禁任何 null 键；坐标表达式仅允许 left/top/right/bottom/width/height/screenWidth/screenHeight/random 这 9 个变量 + 四则运算 + 圆括号 + 单前缀。",
    "- 严禁使用 ^ / **、任何函数（min/max/clamp/round）、.5 / 2. 残缺小数、隐式乘法与写死的绝对像素常量。",
    "- 触发节点只用于识别何时触发，不需要 clickable=true；不要为了可点击强行用 @ 抬升至外层容器，也不要把动作改写为 clickCenter。",
    "- 选择器必须带 [visibleToUser=true]，并设 actionDelay + actionCd 防连滑（信息流 actionDelay: 200、actionCd: 1200，且不设 actionMaximum: 1）。",
)

private val SWIPE_RULE_SELF_CHECK = listOf(
    "输出前自检（在内部完成，不要输出自检过程）：",
    "1. 每条滑动规则是否显式 action: \"swipe\"、带 swipeArg，且不含 position？",
    "2. swipeArg.start/end 是否横纵轴齐全、没有 null 键、duration 为正整数？",
    "3. 坐标表达式是否只用了 9 个变量与四则运算，没有 ^、函数或写死像素？",
    "4. 选择器是否带 [visibleToUser=true]，并设置了 actionCd/actionDelay 防狂滑？",
    "5. 只输出一个 json5 代码块，candidates 2-4 个。",
)

private val SWIPE_FEW_SHOT_LINES = listOf(
    "滑动历史范例（只学习滑动字段结构与防连滑思路，appId/selector 不可照抄）：",
    "- 短视频按屏幕中轴上滑：matches: [\"[text=\\\"广告\\\"][visibleToUser=true]\"]；action: \"swipe\"；swipeArg: { start: { x: \"screenWidth * 0.5\", y: \"screenHeight * 0.72\" }, end: { x: \"screenWidth * 0.5\", y: \"screenHeight * 0.28\" }, duration: 280 }；actionDelay: 200；actionCd: 1200。",
    "- 广告卡片按节点右滑关闭：matches: [\"[text=\\\"广告\\\"][visibleToUser=true]\"]；action: \"swipe\"；swipeArg: { start: { left: \"width * 0.18\", top: \"height * 0.5\" }, end: { left: \"width * 0.82\", top: \"height * 0.5\" }, duration: 200 }；actionDelay: 300；actionCd: 1200。",
)

private val POSITION_RULE_HARD_RULES = listOf(
    "点击偏移规则硬规则（GKD v1.13+）：",
    "- 必须在规则级显式写 action: \"clickCenter\"（长按保持 \"longClickCenter\"），严禁把 action/position 写到规则组级，严禁与 swipeArg 或 click/clickNode/longClick/longClickNode/back/none/swipe 混用。",
    "- 规则级 position 横轴（left/right/x）与纵轴（top/bottom/y）各至少填 1 个，严禁任何 null 键；表达式仅允许 left/top/right/bottom/width/height/screenWidth/screenHeight/random 这 9 个变量 + 四则运算 + 圆括号 + 单前缀。",
    "- 严禁使用 ^ / **、任何函数（min/max/clamp/round）、.5 / 2. 残缺小数、隐式乘法与写死的绝对像素常量；选择器内仍严禁写 [left=...]/[top=...] 像素过滤。",
    "- 拉伸竖向容器贴顶/底边缘偏移（含节点外沿）纵轴乘 width（如 width * k）抗全面屏比例拉伸；弹窗卡片、横条或垂直中段纵轴乘 height（如 height * k）；允许负系数点击锚点边界外。",
    "- 锚点节点只用于识别弹窗特征并作为偏移坐标参考系，不需要 clickable=true；严禁为了可点击强行用 @ 抬升到外层容器，选择器必须带 [visibleToUser=true] 防盲点。",
    "- 允许改选同弹窗内更稳的锚点节点（如弹窗卡片或稳定业务文案节点）并重算相对 position，只要实算落点精准命中用户期望落点像素 (px, py) 附近且不落到正向危险 CTA 即可。",
)

private val POSITION_RULE_SELF_CHECK = listOf(
    "输出前自检（在内部完成，不要输出自检过程）：",
    "1. 每条点击偏移规则是否只在规则级显式写了 action: \"clickCenter\" 与 position，且规则组级无 action/position、无 swipeArg？",
    "2. position 是否横纵轴齐全、没有 null 键、仅用 9 变量纯四则表达式、没有 ^/函数/写死绝对像素？",
    "3. 锚点选择器是否带 [visibleToUser=true] 且具备稳定业务特征（无编造 vid/id、无硬编码倒计时或动态 activityId）？",
    "4. 按命中锚点边界实算出的落点像素是否精准落在用户期望落点 (px, py) 附近且在屏幕物理边界内、未命中下载/安装等正向 CTA？",
    "5. 只输出一个 json5 代码块，candidates 2-4 个。",
)

private data class ClickableTargetAnalysis(
    val visualStackNodes: List<NormalizedSnapshotNode>,
    val safeClickableTarget: NormalizedSnapshotNode?,
    val unsafeClickableCandidate: Pair<NormalizedSnapshotNode, String>?,
)

private data class ClickTargetHint(
    val expression: String,
    val usesDesc: Boolean,
)

private data class ConflictReport(
    val conflictLines: List<String>,
    val maskLines: List<String>,
    val conflictNodes: List<NormalizedSnapshotNode>,
    val fullscreenMasks: List<NormalizedSnapshotNode>,
)

fun buildSingleHelpPrompt(
    snapshot: NormalizedSnapshot,
    pickResult: NodePickResult?,
    ruleSettings: RuleSettings,
    extraFeatureNodes: List<NormalizedSnapshotNode> = emptyList(),
    fewShotHits: List<FewShotHit>? = null,
    scenario: WorkspaceScenarioInfo? = null,
): String {
    val isSwipeMode = ruleSettings.action == ACTION_MODE_SWIPE
    val isPositionMode = isClickPositionEnabled(ruleSettings)
    val outputFormatLines = buildOutputFormatLines(
        isSwipeMode = isSwipeMode,
        isPositionMode = isPositionMode,
        flowMode = false,
    )
    val importantPrincipleLines = when {
        isSwipeMode -> listOf(
            "重要原则：",
            "- 本次生成滑动规则：触发节点只用于识别何时触发，不需要 clickable=true；请按 GKD v1.13+ 契约输出 action: \"swipe\" 与 swipeArg，不要把滑动改写成 clickCenter，也不要为了可点击强行用 @ 抬升外层容器。",
            "- 优先沿用用户已设定的滑动方向与坐标基准；若结合截图发现起点落入边缘手势区，或有更稳的起终点/防连滑参数，可在候选中一并优化。",
        )

        isPositionMode -> listOf(
            "重要原则：",
            "- 本次生成点击偏移规则：锚点节点仅用于识别弹窗特征并作为坐标参考系，不需要 clickable=true；必须在规则级显式输出 action: \"clickCenter\" 与相对 position，严禁写到规则组级，严禁为了可点击强行用 @ 抬升破坏锚点边界。",
            "- 明确允许改选同弹窗内更稳的锚点节点（例如用弹窗卡片容器或内部稳定业务文案节点替代裸全屏 ViewGroup）并重算相对 position，只要实算落点精准命中用户期望落点像素 (px, py) 附近且避开正向危险 CTA 即可。",
        )

        else -> listOf(
            "重要原则：",
            "- pickedNode 是用户选中的目标区域，不是可以随意跳过的参考。第一条候选必须命中 pickedNode 本身，或与它矩形重合的视觉摞/它的安全 clickable 父容器；只有材料明确显示遮罩层、WebView 遮挡或真实按钮层时，才允许改点父子层或使用 clickCenter。禁止用同屏标题、兄弟 CTA、无关关闭图标代替目标。",
            "- 不要因为单次 exact text 命中就忽略倒计时、WebView 遮挡、广告热区和 action 执行策略。",
        )
    }
    val actionDiagnosisRequirement = when {
        isSwipeMode -> "- 有触发但没滑走或反复狂滑时，优先调整 swipeArg（起终点/方向/时长）与 [visibleToUser=true]/actionCd/actionDelay；触发 selector 命中时可保留，不要只改 selector。"
        isPositionMode -> "- 触发了但点偏或没点掉时，允许保留已验证命中的锚点 selector，优先调整规则级 position、actionDelay、actionCd、matchRoot，不要盲目丢弃正确锚点。"
        else -> "- 有触发记录但没关时，优先诊断 actionDelay、clickCenter、actionMaximum、actionCd、forcedTime、matchRoot，不要只改 selector。"
    }

    val lines = mutableListOf<String>()
    lines += "你是 GKD 规则专家。请根据下面的快照信息，为我生成稳定、低误触、尽量省电的 GKD 应用规则 JSON5。"
    lines += ""
    lines += importantPrincipleLines
    lines += ""
    lines += "要求："
    lines += "- 优先使用短、准、唯一命中的 selector。"
    lines += "- 如果目标是关闭/取消/暂不/跳过等泛化文本，请加上下文或 activityIds。"
    lines += "- 避免点击下载、安装、打开、查看详情等正向 CTA。"
    lines += "- 特别注意流氓广告/广告 SDK：资源名含 shade/mask/hotArea/click_area/ad_click/splash_click 的节点通常是遮罩或广告热区，即使同时含 skip/close 也不要当成首选点击目标；优先找真实跳过按钮/布局，例如 *_skip_ll、*_skip_btn、tv_ad_skip。"
    lines += actionDiagnosisRequirement
    lines += "- 说明 selector 为什么稳定，以及还需要人工确认的风险。"
    lines += "- 输出可放入订阅仓库的 JSON5 规则片段，并保留必要的省电参数。"
    lines += ""
    when {
        isSwipeMode -> lines += SWIPE_RULE_HARD_RULES
        isPositionMode -> lines += POSITION_RULE_HARD_RULES
        else -> {
            lines += GKD_RULE_DIAGNOSIS_STEPS
            lines += ""
            lines += GKD_RULE_HARD_RULES
            lines += ""
            lines += GKD_RULE_CONTRAST_EXAMPLES
        }
    }
    lines += ""
    lines += outputFormatLines
    when {
        isSwipeMode -> {
            lines += ""
            lines += AI_RULE_OUTPUT_CONTRACT
            lines += ""
            lines += AI_SWIPE_RULE_CONTRACT
            lines += ""
            lines += "标准滑动 JSON5 示例（只学习滑动字段结构，不要照抄 appId/selector）："
            lines += AI_SWIPE_RULE_EXAMPLE
            lines += ""
        }

        isPositionMode -> {
            lines += ""
            lines += AI_RULE_OUTPUT_CONTRACT
            lines += ""
            lines += AI_POSITION_RULE_CONTRACT
            lines += ""
            lines += "标准点击偏移 JSON5 示例（只学习偏移字段结构，不要照抄 appId/selector）："
            lines += AI_POSITION_RULE_EXAMPLE
            lines += ""
        }

        else -> {
            lines += ""
            lines += AI_RULE_OUTPUT_CONTRACT
            lines += ""
            lines += "完整 JSON5 示例（只学习字段结构，不要照抄 appId/selector）："
            lines += AI_RULE_OUTPUT_EXAMPLE
            lines += ""
        }
    }

    lines += "应用信息："
    lines += "- appId: ${snapshot.appId}"
    lines += "- appName: ${snapshot.appInfo?.name ?: "-"}"
    lines += "- activityId: ${snapshot.activityId ?: "-"}"
    if (isDynamicActivityId(snapshot.activityId)) {
        lines += "- ⚠️ 注意：当前 activityId（${snapshot.activityId}）带动态数字/匿名后缀，严禁写死进 activityIds！"
    }
    lines += "- screen: ${snapshot.screenWidth}x${snapshot.screenHeight}"
    lines += ""

    if (scenario != null) {
        lines += "场景："
        lines += "- 场景名称: ${scenario.label}"
        if (!scenario.description.isNullOrBlank()) {
            lines += "- 场景说明: ${scenario.description}"
        }
    }

    lines += "期望运行参数："
    lines += formatRuleSettingsLines(ruleSettings, snapshot, pickResult?.pickedNode)
    lines += ""

    val conflictNodesForTree = mutableListOf<NormalizedSnapshotNode>()
    val fullscreenMasksForTree = mutableListOf<NormalizedSnapshotNode>()

    if (pickResult != null) {
        val pickedNode = pickResult.pickedNode
        val uniqueExtraFeatures = extraFeatureNodes
            .filter { it.id != pickedNode.id }
            .distinctBy { it.id }
        lines += "用户点击的目标节点："
        lines += formatNodeDetail(pickedNode)
        lines += ""
        if (uniqueExtraFeatures.isNotEmpty()) {
            lines += "用户补充的联合特征节点（AND 必须同时出现才触发；请将它们的定位 selector 放在 matches 前置段，主目标节点放在 matches 最后一项）："
            uniqueExtraFeatures.forEachIndexed { index, node ->
                lines += "- 特征 ${index + 2}："
                lines += formatNodeDetail(node)
            }
            lines += ""
        }

        val clickAnalysis = analyzeClickableTarget(snapshot, pickResult)
        val visualStackNodes = clickAnalysis.visualStackNodes
        lines += "目标区域与可点击性事实："
        lines += "- pickedNode 可点击性: clickable=${pickedNode.attr.clickable}"
        if (visualStackNodes.size > 1) {
            lines += "- 视觉摞（同坐标重合层）：共 ${visualStackNodes.size} 个节点："
            visualStackNodes.forEach { node ->
                lines += "  * #${node.id} ${shortName(node.attr.name)} clickable=${node.attr.clickable} " +
                    "text=${node.attr.text?.let(::quoteJsonString) ?: "-"} " +
                    "desc=${node.attr.desc?.let(::quoteJsonString) ?: "-"} " +
                    "vid=${node.attr.vid ?: "-"} id=${node.attr.id ?: "-"}"
            }
        }
        if (isSwipeMode) {
            lines += "【滑动规则】当前为滑动规则，触发节点 (#${pickedNode.id}) 仅用于识别何时触发，不需要 clickable=true，请勿强行用 @ 抬升或改为 clickCenter，并务必带 [visibleToUser=true]。"
        } else if (isPositionMode) {
            lines += "【点击偏移规则】当前为点击偏移规则，锚点节点 (#${pickedNode.id}) 仅用于识别弹窗特征并作为偏移坐标参考系，不需要 clickable=true；请勿强行用 @ 抬升到外层可点击容器（以免破坏坐标基准），请在规则级显式设置 action: \"clickCenter\" 与相对 position，并务必带 [visibleToUser=true]。若当前锚点缺少稳定特征，允许改选同弹窗内更稳的锚点节点并按期望落点像素重算 position。"
        } else if (!pickedNode.attr.clickable) {
            if (clickAnalysis.safeClickableTarget != null) {
                val safe = clickAnalysis.safeClickableTarget
                val hint = formatClickTargetHint(pickedNode)
                val descNote = if (hint.usesDesc) {
                    "（注意：基于 desc 匹配时禁止开启 fastQuery: true）"
                } else {
                    ""
                }
                lines += "⚠️ 【关键警示】当前选中的 pickedNode (#${pickedNode.id}) clickable=false，无障碍服务直接点击它通常无效！"
                lines += "  可响应点击的父容器/同层节点为 #${safe.id} ${shortName(safe.attr.name)} (clickable=true)。"
                lines += "  如果用子节点属性收窄，必须使用 @ 抬升语法点击父容器，例如 @[clickable=true] > ${hint.expression} 或 @[clickable=true] ${hint.expression}$descNote，绝对不能只写不可点击的子节点。"
            } else if (clickAnalysis.unsafeClickableCandidate != null) {
                val (unsafe, reason) = clickAnalysis.unsafeClickableCandidate
                lines += "⚠️ 【关键警示】当前选中的 pickedNode (#${pickedNode.id}) clickable=false；其外层可点击容器 #${unsafe.id} ${shortName(unsafe.attr.name)}（$reason）属于大面积/广告热区/危险容器，严禁使用 @ 抬升点击该外层容器！规则必须直接定位目标并显式设置 action: \"clickCenter\"（坐标点击）。"
            } else {
                lines += "⚠️ 【关键警示】pickedNode (#${pickedNode.id}) clickable=false，且父链未发现安全 clickable=true 容器。规则必须显式设置 action: \"clickCenter\"（坐标点击），否则默认 clickNode 会点不动。"
            }
        }
        lines += ""

        val conflictReport = detectSameScreenConflictsAndMasks(
            snapshot = snapshot,
            pickedNode = pickedNode,
            safeClickableTarget = clickAnalysis.safeClickableTarget,
            visualStackNodes = visualStackNodes,
        )
        conflictNodesForTree += conflictReport.conflictNodes
        conflictNodesForTree += uniqueExtraFeatures
        fullscreenMasksForTree += conflictReport.fullscreenMasks
        if (conflictReport.conflictLines.isNotEmpty() || conflictReport.maskLines.isNotEmpty()) {
            lines += "同屏属性冲突与全屏遮罩告警："
            lines += conflictReport.conflictLines
            lines += conflictReport.maskLines
            lines += ""
        }

        val localNodes = buildList {
            addAll(visualStackNodes)
            add(pickedNode)
            addAll(uniqueExtraFeatures)
            addAll(pickResult.ancestors.take(6))
            addAll(pickResult.siblings.take(10))
            addAll(pickResult.nearbyTextNodes.take(10))
        }
        val realVids = localNodes.mapNotNull { it.attr.vid?.trim()?.takeIf { value -> value.isNotEmpty() } }
            .distinct()
        val realIds = localNodes.mapNotNull { it.attr.id?.trim()?.takeIf { value -> value.isNotEmpty() } }
            .distinct()
        lines += "局部节点真实属性白名单（防属性编造与 vid/id 混淆）："
        lines += "- 真实 vid 清单: " +
            if (realVids.isNotEmpty()) realVids.joinToString(", ") { "vid=\"$it\"" }
            else "无（该局部区域节点均无 vid 属性）"
        lines += "- 真实 id 清单: " +
            if (realIds.isNotEmpty()) realIds.take(8).joinToString(", ") { "id=\"$it\"" }
            else "无"
        lines += "- ⚠️ 严格约束：树中只有 id= 的节点严禁改写为 [vid=\"...\"]；绝对不要编造上述清单或树中未出现的 vid 名称！"
        lines += ""

        lines += "祖先链（从近到远）："
        lines += pickResult.ancestors.take(8).map(::formatNodeLine)
        lines += ""
        lines += "同级节点："
        lines += pickResult.siblings.take(12).map(::formatNodeLine)
        lines += ""
        lines += "附近文本/描述节点："
        lines += pickResult.nearbyTextNodes.take(12).map(::formatNodeLine)
        lines += ""

        val pickedGenericOrBlank = pickedNode.attr.id.isNullOrEmpty() && pickedNode.attr.vid.isNullOrEmpty() ||
            pickedNode.attr.text.isNullOrBlank() ||
            pickedNode.attr.text.trim().lowercase() in GENERIC_DISMISS_LABELS
        if (pickedGenericOrBlank) {
            val anchorNodes = collectNonGenericAnchorNodes(snapshot, pickedNode)
            if (anchorNodes.isNotEmpty()) {
                lines += "同屏业务文案锚点参考（防误触：严禁写死 left/top 像素坐标，优先拆成 matches 多段数组作前置锚点）："
                lines += "- " + anchorNodes.joinToString("；") { formatNodeLine(it).trim() }
                lines += ""
            }
        }
    } else {
        lines += "用户尚未选择目标节点。请先提示用户点击截图上的目标按钮。"
        lines += ""
    }

    if (fewShotHits != null && fewShotHits.isNotEmpty()) {
        lines += "相似历史案例（来自其它应用的官方标准答案，只学习属性选择、层级/兄弟/联合写法；案例里的 appId、vid、id、text、selector 都不能直接用于当前快照）："
        lines += formatFewShotExamples(fewShotHits)
        lines += ""
    } else if (isSwipeMode) {
        if (fewShotHits == null && pickResult != null) {
            val swipeFewShots = runCatching {
                retrieveOnDeviceFewShot(snapshot, pickResult, k = 2)
            }.getOrDefault(emptyList())
            if (swipeFewShots.isNotEmpty()) {
                lines += "相似历史案例（来自其它应用的官方标准答案，只学习属性选择、层级/兄弟/联合写法；案例里的 appId、vid、id、text、selector 都不能直接用于当前快照）："
                lines += formatFewShotExamples(swipeFewShots)
                lines += ""
            }
        }
        lines += SWIPE_FEW_SHOT_LINES
        lines += ""
    } else if (fewShotHits == null && pickResult != null) {
        val clickFewShots = runCatching {
            retrieveOnDeviceFewShot(
                snapshot = snapshot,
                pickResult = pickResult,
                k = 2,
                includePosition = isPositionMode,
            )
        }.getOrDefault(emptyList())
        if (clickFewShots.isNotEmpty()) {
            lines += if (isPositionMode) {
                "相似点击偏移案例（来自社区实测范例，只学习锚点选择与相对 position 比例写法；案例里的 appId、vid、id、text、selector 与具体系数都不能直接照抄）："
            } else {
                "相似历史案例（来自其它应用的官方标准答案，只学习属性选择、层级/兄弟/联合写法；案例里的 appId、vid、id、text、selector 都不能直接用于当前快照）："
            }
            lines += formatFewShotExamples(clickFewShots)
            lines += ""
        }
    }

    lines += "节点树摘要："
    lines += formatTreeExcerpt(
        snapshot = snapshot,
        pickedNode = pickResult?.pickedNode,
        conflictNodes = conflictNodesForTree,
        fullscreenMasks = fullscreenMasksForTree,
    )
    lines += ""
    lines += when {
        isSwipeMode -> SWIPE_RULE_SELF_CHECK
        isPositionMode -> POSITION_RULE_SELF_CHECK
        else -> GKD_RULE_SELF_CHECK
    }
    return lines.joinToString("\n")
}

fun buildFlowHelpPrompt(
    flowName: String,
    flowDesc: String,
    steps: List<FlowWorkspaceStep>,
): String {
    val resolvedName = flowName.trim().ifEmpty { "未命名流程" }
    val appIds = steps.mapNotNull { it.snapshot?.appId }.distinct()
    val hasSwipeStep = steps.any { it.ruleSettings.action == ACTION_MODE_SWIPE }
    val allSwipe = steps.isNotEmpty() && steps.all { it.ruleSettings.action == ACTION_MODE_SWIPE }
    val hasPositionStep = steps.any {
        it.ruleSettings.action != ACTION_MODE_SWIPE &&
            (isClickPositionEnabled(it.ruleSettings) || it.selectedCandidate?.rule?.position != null)
    }
    val allPosition = steps.isNotEmpty() && steps.all {
        it.ruleSettings.action != ACTION_MODE_SWIPE &&
            (isClickPositionEnabled(it.ruleSettings) || it.selectedCandidate?.rule?.position != null)
    }
    val lines = mutableListOf<String>()
    lines += "你是 GKD 规则专家。请根据下面的多快照流程信息生成完整的多步骤 GKD 规则。"
    lines += "这是一份求助 prompt：用户已经在本地选好了多个快照、步骤顺序和目标节点，你需要把这些信息合成为可用规则。"
    lines += ""
    lines += "重要限制："
    lines += "- 多步骤关系优先用 rules[].preKeys 表达，不要编造 workflow/state machine。"
    lines += "- 如果步骤之间的先后依赖、触发条件或场景不明确，先向用户追问；默认按步骤顺序串联 preKeys，不代表唯一正确关系。"
    lines += "- 运行场景默认按整个流程统一处理；除非快照或用户备注明确说明不同步骤需要不同场景，否则不要为每步强行拆分场景。"
    lines += "- 步骤备注和延迟说明只作为判断上下文，不要生成 GKD 不支持的字段。"
    lines += "- 避免点击下载、安装、打开、查看详情、广告热区等危险 CTA。"
    lines += "- 特别注意流氓广告/广告 SDK：资源名含 shade/mask/hotArea/click_area/ad_click/splash_click 的节点通常是遮罩或广告热区，即使同时含 skip/close 也不要当成首选点击目标；优先找真实跳过按钮/布局，例如 *_skip_ll、*_skip_btn、tv_ad_skip。"
    when {
        allSwipe -> {
            lines += "- 本流程包含滑动步骤：触发节点只用于识别何时触发，不需要 clickable=true；请按 GKD v1.13+ 契约输出 action: \"swipe\" 与 swipeArg，不要把滑动改写成 clickCenter，也不要为了可点击强行用 @ 抬升外层容器。"
        }

        allPosition -> {
            lines += "- 本流程包含点击偏移步骤：锚点节点仅用于识别弹窗特征并作为偏移坐标参考系，不需要 clickable=true；必须在规则级显式输出 action: \"clickCenter\" 与相对 position（严禁写到规则组级，严禁强行用 @ 抬升破坏坐标基准），并允许改选同弹窗内更稳的锚点节点重算相对 position。"
        }

        else -> {
            lines += "- pickedNode 是用户选中的目标区域，不是可以随意跳过的参考；第一条候选必须命中每步 pickedNode 本身、与它矩形重合的视觉摞或安全 clickable 父容器（禁止跳到同屏标题、兄弟 CTA 或无关关闭图标）。同时注意用户点击只是手指常点的大概区域，同一可视区域可能有多个节点（视觉摞、父子层、遮罩层与真实按钮层），在同一目标区域内不要把当前 pickedNode 当成唯一正确目标，必须结合每一步的节点树、bounds、clickable、id/vid/text、父子关系判断安全可点击层（无安全可点击父容器时改用 action: \"clickCenter\"）。"
            if (hasPositionStep) {
                lines += "- 对标记为点击偏移的步骤：锚点节点不需要 clickable=true，必须在规则级显式输出 action: \"clickCenter\" 与相对 position（严禁写到规则组级、严禁强行 @ 抬升），允许改选同弹窗内更稳的锚点节点并重算相对 position。"
            }
        }
    }
    lines += "- fastQuery: true 严苛约束：仅当规则中每条 selector 最右侧匹配单元都包含精确 id/vid 或非正则 text，且 id/vid/text 必须位于最右侧节点首个独立 [...] 中，不与其它属性用 && 混写（如 [vid=\"x\"][clickable=true] 支持，但 [clickable=true][vid=\"x\"] 和 [vid=\"x\" && clickable=true] 均不支持 fastQuery），且目标不在 WebView 内时才开启；纯 desc、无字图标、纯类名/宽高结构、或最右侧节点无 id/vid/text 必须省略 fastQuery 或设为 false。"
    lines += "- 严禁默认添加 actionDelay；测试版 A/B 默认立即点击，仅在倒计时刚出现不可点、过渡动画未就绪或已触发未关闭时，才在测试版 C 按需测试 actionDelay。"
    lines += "- 禁止编造 vid/id 或把 id 改写成 vid；禁止写死 left/top/right/bottom 固定像素坐标；禁止把带动态数字/匿名后缀的 activityId 写死进 activityIds；多分支用 anyMatches，不要写顶层逗号。"
    lines += ""
    lines += buildOutputFormatLines(
        isSwipeMode = hasSwipeStep,
        isPositionMode = hasPositionStep,
        flowMode = true,
    )
    if (hasSwipeStep || hasPositionStep) {
        lines += ""
        lines += AI_RULE_OUTPUT_CONTRACT
        if (hasSwipeStep) {
            lines += ""
            lines += AI_SWIPE_RULE_CONTRACT
            lines += ""
            lines += "标准滑动 JSON5 示例（只学习滑动字段结构，不要照抄 appId/selector）："
            lines += AI_SWIPE_RULE_EXAMPLE
        }
        if (hasPositionStep) {
            lines += ""
            lines += AI_POSITION_RULE_CONTRACT
            lines += ""
            lines += "标准点击偏移 JSON5 示例（只学习偏移字段结构，不要照抄 appId/selector）："
            lines += AI_POSITION_RULE_EXAMPLE
        }
        lines += ""
    } else {
        lines += ""
        lines += AI_RULE_OUTPUT_CONTRACT
        lines += ""
        lines += "完整 JSON5 示例（只学习字段结构，不要照抄 appId/selector）："
        lines += AI_RULE_OUTPUT_EXAMPLE
        lines += ""
    }
    lines += "流程信息："
    lines += "- flowName: $resolvedName"
    lines += "- flowDesc: ${flowDesc.trim().ifEmpty { "-" }}"
    lines += "- appIds: ${appIds.joinToString(", ").ifEmpty { "-" }}"
    lines += "- stepCount: ${steps.size}"
    lines += ""

    steps.forEachIndexed { index, step ->
        lines += formatStepForPrompt(step, index)
        lines += ""
    }

    if (!allSwipe && !allPosition) {
        lines += GKD_RULE_SELF_CHECK
    }
    return lines.joinToString("\n")
}

fun buildExternalStaticFailurePrompt(
    candidates: List<AiRuleCandidate>,
    verifications: List<AiCandidateVerification>,
    snapshot: NormalizedSnapshot? = null,
    pickedNode: NormalizedSnapshotNode? = null,
    options: AiCandidateVerificationOptions = AiCandidateVerificationOptions(),
): String {
    val allowActionDelay = options.allowActionDelay
    val desiredOffsetPoint = options.desiredOffsetPoint
    val involvesSwipe = candidates.any(::candidateHasSwipeRule)
    val involvesPosition = options.isClickPositionMode ||
        desiredOffsetPoint != null ||
        candidates.any(::candidateHasPositionRule)
    val lines = mutableListOf<String>()
    lines += "你上一轮生成的 GKD 规则测试版未能通过本地静态快照验证或稳定性体检，具体失败诊断如下："
    lines += ""

    candidates.forEach { candidate ->
        val verification = verifications.firstOrNull { it.candidateId == candidate.id }
        lines += "【${candidate.title} (${candidate.id})】"
        val entries = collectStaticRuleEntries(candidate, verification)
        if (entries.isEmpty()) {
            lines += "- 诊断: 候选不包含任何规则。"
            lines += ""
            return@forEach
        }
        for (entry in entries) {
            val rulePrefix = if (entries.size > 1) {
                "[组${entry.groupIndex + 1}/规则${entry.ruleIndex + 1}] "
            } else {
                ""
            }
            val selectorParts = buildList {
                if (entry.matches.isNotEmpty()) add("matches: ${entry.matches.joinToString(" && ")}")
                if (entry.anyMatches.isNotEmpty()) add("anyMatches: ${entry.anyMatches.joinToString(" || ")}")
            }
            lines += "- ${rulePrefix}生成的选择器: ${selectorParts.joinToString(" | ").ifEmpty { "-" }}"

            val rv = entry.verification
            val codes = rv?.failureCodes?.takeIf { it.isNotEmpty() }
                ?: verification?.failureCodes.orEmpty()
            val allSelectors = entry.matches + entry.anyMatches
            val hasChainedSpaceText = allSelectors.any { CHAINED_SPACE_TEXT_RE.containsMatchIn(it) }
            val diagnosticsText = rv?.diagnostics?.joinToString("；").orEmpty()

            when {
                AiVerificationFailureCode.ZERO_HIT in codes -> {
                    lines += "- ${rulePrefix}诊断: 快照中未找到任何匹配节点（0 命中）！请检查是否编造了不存在的 vid 或属性名。"
                    if (hasChainedSpaceText) {
                        lines += "- ${rulePrefix}语法纠偏: 你用连续空格串联了两个 [text=...]/[desc=...]（在 GKD 里空格表示祖先后代关系，平行同框节点必 0 命中！）。请拆成 matches 多段数组，如 [\"[text=\\\"文案A\\\"]\", \"@ImageView[width<120 && height<120]\"]，或使用 <<n / +。"
                    }
                }

                AiVerificationFailureCode.WRONG_POSITION in codes -> {
                    lines += "- ${rulePrefix}诊断: 点击偏移落点偏差过大（${diagnosticsText.ifBlank { "落点偏离用户目标" }}）。"
                }

                AiVerificationFailureCode.POSITION_OUT_OF_BOUNDS in codes -> {
                    lines += "- ${rulePrefix}诊断: 点击偏移落点超出屏幕物理边界（${diagnosticsText.ifBlank { "坐标越界" }}）。"
                }

                AiVerificationFailureCode.INVALID_POSITION in codes -> {
                    lines += "- ${rulePrefix}诊断: 点击偏移 position 配置非法（${diagnosticsText.ifBlank { "表达式语法错误、组级 position 或 action 冲突" }}）。"
                }

                AiVerificationFailureCode.WRONG_TARGET in codes -> {
                    lines += "- ${rulePrefix}诊断: 匹配到了错误节点（${diagnosticsText.ifBlank { "错靶" }}），未命中用户选中的目标区域。"
                }

                AiVerificationFailureCode.INVALID_SELECTOR in codes -> {
                    lines += "- ${rulePrefix}诊断: 选择器语法无效，无法解析（${diagnosticsText.ifBlank { "语法错误" }}）。"
                }

                AiVerificationFailureCode.APP_MISMATCH in codes -> {
                    val snapshotAppId = snapshot?.appId ?: "当前快照"
                    lines += "- ${rulePrefix}诊断: 规则 appId (${candidate.app.id}) 与快照 appId ($snapshotAppId) 不匹配。"
                }

                AiVerificationFailureCode.MULTI_HIT in codes -> {
                    lines += "- ${rulePrefix}诊断: 命中了多个非目标节点（${diagnosticsText.ifBlank { "多命中" }}），必须补充上下文或祖先/兄弟锚点收窄到唯一目标。"
                }

                AiVerificationFailureCode.UNSATISFIED_CONDITION in codes -> {
                    lines += "- ${rulePrefix}诊断: ${diagnosticsText.ifBlank { "规则被禁用（enable=false）或被 excludeMatches / anyMatches 条件拦下。" }}"
                }

                rv != null -> {
                    lines += "- ${rulePrefix}诊断: ${diagnosticsText.ifBlank { "静态验证通过，但需按上方稳定性诊断加固" }}"
                }

                verification != null && verification.diagnostics.isNotEmpty() -> {
                    lines += "- ${rulePrefix}诊断: ${verification.diagnostics.joinToString("；")}"
                }

                else -> {
                    lines += "- ${rulePrefix}诊断: 未通过本地静态验证，请检查选择器与上下文。"
                }
            }

            if (allSelectors.any(::hasHardcodedPositionAttrs)) {
                lines += "- ${rulePrefix}坐标禁忌: 严禁使用 left=/top=/right=/bottom= 像素坐标！请删除坐标属性，改为使用弹窗内真实业务文案作前置 matches 锚点。"
            }
            if (allSelectors.any(::hasDynamicCountdownLiteral)) {
                lines += "- ${rulePrefix}倒计时禁忌: 请勿写死倒计时数字，改用 text^=/text${'$'}= 或稳定容器 vid/id。"
            }
            val effectiveFastQuery = entry.rule.fastQuery ?: entry.group.fastQuery
            if (
                effectiveFastQuery == true &&
                allSelectors.isNotEmpty() &&
                allSelectors.any { !canSelectorFastQuery(it) }
            ) {
                lines += "- ${rulePrefix}fastQuery 纠偏: 当前选择器或 WebView 环境不支持 fastQuery: true，请设为 false 或省略。"
            }
            val effectiveDelay = entry.rule.actionDelay ?: entry.group.actionDelay
                ?: entry.rule.delay ?: entry.group.delay
            if (!allowActionDelay && effectiveDelay != null && effectiveDelay >= 1000) {
                lines += "- ${rulePrefix}延迟纠偏: 设置了 ${effectiveDelay}ms 延迟（actionDelay/delay），首选测试版 A/B 必须去掉延迟立即点击。"
            }
            val scopes = (entry.group.activityIds?.asList().orEmpty() + entry.rule.activityIds?.asList().orEmpty())
                .filter { it.isNotBlank() }
            if (scopes.any { isDynamicActivityId(it) }) {
                lines += "- ${rulePrefix}动态 Activity 禁忌: activityIds 含动态数字/匿名后缀（${scopes.joinToString(", ")}），请删去动态 activityIds。"
            }
            val effectiveAction = entry.rule.action ?: entry.group.action
            val ruleHasPosition = !isSwipeRule(entry.group, entry.rule) &&
                (entry.rule.position != null || entry.group.position != null)
            if (ruleHasPosition && snapshot != null) {
                val hitSnapshotNodes = rv?.hitNodes.orEmpty().mapNotNull { snapshot.nodeById[it.id] }
                val positionAnalysis = analyzeRuleClickPosition(
                    snapshot = snapshot,
                    group = entry.group,
                    rule = entry.rule,
                    hitNodes = hitSnapshotNodes,
                    options = options,
                )
                val ctaWarning = positionAnalysis.report?.softWarnings?.firstOrNull {
                    it.code == "dangerous-cta-at-point"
                }
                if (ctaWarning != null) {
                    lines += "- ${rulePrefix}落点危险 CTA 禁忌: ${ctaWarning.reason}"
                }
                val td = positionAnalysis.targetDeviation
                if (td != null) {
                    val dxR = Math.round(td.dx)
                    val dyR = Math.round(td.dy)
                    val dxStr = if (dxR > 0L) "+$dxR" else "$dxR"
                    val dyStr = if (dyR > 0L) "+$dyR" else "$dyR"
                    lines += "- ${rulePrefix}点击偏移偏差详情: 实算落点 (${Math.round(td.evalX)}, ${Math.round(td.evalY)})，目标落点 (${Math.round(td.targetX)}, ${Math.round(td.targetY)})，偏差 (Δx=${dxStr}px, Δy=${dyStr}px)；请据此修订规则级 position 或改选同弹窗内更稳锚点后重算相对 position。"
                }
                lines += "- ${rulePrefix}点击偏移修复指导（GKD v1.13+）: ${
                    positionAnalysis.hardDiagnostics.joinToString("；").ifBlank {
                        "在规则级显式设置 action: \"clickCenter\" 与 9 变量相对 position（严禁写到规则组级、严禁 null 键），锚点无需 clickable=true，严禁强行 @ 抬升外层容器或退化为点击容器中心，并带 [visibleToUser=true]。"
                    }
                }"
                val effPos = entry.rule.position ?: entry.group.position
                if (effPos != null) {
                    lines += "- ${rulePrefix}参考当前 position: ${rulePositionToJsonText(effPos)}"
                }
            } else if (
                effectiveAction !in setOf("back", "swipe", "none") &&
                rv != null &&
                snapshot != null
            ) {
                if (rv.hitNodes.any(::isDangerousCtaNode)) {
                    lines += "- ${rulePrefix}危险 CTA 禁忌: 命中节点包含下载/安装/打开/查看详情/跳转/购买等正向 CTA，严禁点击！"
                }
                if (rv.hitNodes.any { isOverlayOrHotAreaNode(snapshot, it) }) {
                    lines += "- ${rulePrefix}遮罩/热区禁忌: 命中节点面积占比 >35% 或含 shade/mask/hotArea/click_area 等热区词，严禁点击外层遮罩/热区！"
                }
            }
            if (isSwipeRule(entry.group, entry.rule)) {
                val effSwipeArg = entry.rule.swipeArg ?: entry.group.swipeArg
                val effPosition = entry.rule.position ?: entry.group.position
                val swipeReasons = mutableListOf<String>()
                if (effectiveAction == "swipe" && effSwipeArg == null) {
                    swipeReasons += "缺少 swipeArg（必须补 start/end 与正整数 duration）"
                }
                if (effPosition != null) {
                    swipeReasons += "混带 position（滑动规则禁止 position）"
                }
                val appSwipeErrors = collectAppDraftSwipeHardErrors(candidate.app.toJsonObject())
                swipeReasons += appSwipeErrors
                if (effSwipeArg != null) {
                    swipeReasons += validateRuleSwipeArgStatics(effSwipeArg)
                }
                lines += "- ${rulePrefix}滑动修复指导（GKD v1.13+）: ${
                    swipeReasons.distinct().joinToString("；").ifBlank {
                        "按参考 swipeArg 修正起终点/方向/时长，触发节点无需 clickable，不要改成 clickCenter 或强行 @ 抬升。"
                    }
                }"
                if (effSwipeArg != null) {
                    lines += "- ${rulePrefix}参考当前 swipeArg: ${ruleSwipeArgToJsonText(effSwipeArg)}"
                }
            }
        }
        lines += ""
    }

    if (pickedNode != null) {
        lines += "目标区域真实参考事实："
        lines += "- 目标节点: #${pickedNode.id} ${shortName(pickedNode.attr.name)} (clickable=${pickedNode.attr.clickable})"
        pickedNode.attr.text?.takeIf { it.isNotBlank() }?.let {
            lines += "- 真实文本: [text=${quoteJsonString(it)}]"
        }
        pickedNode.attr.desc?.takeIf { it.isNotBlank() }?.let {
            lines += "- 真实描述: [desc=${quoteJsonString(it)}]"
        }
        lines += if (!pickedNode.attr.vid.isNullOrBlank()) {
            "- 真实 vid: [vid=\"${pickedNode.attr.vid}\"]"
        } else {
            "- vid: 无"
        }
        lines += if (!pickedNode.attr.id.isNullOrBlank()) {
            "- 真实 id: [id=\"${pickedNode.attr.id}\"]"
        } else {
            "- id: 无"
        }
        if (desiredOffsetPoint != null) {
            lines += "- 用户期望偏移落点像素: (${Math.round(desiredOffsetPoint.x)}, ${Math.round(desiredOffsetPoint.y)})（允许改选同弹窗内更稳的锚点节点并重算相对 position）"
        }
        if (snapshot != null) {
            val anchors = collectContextualAnchorLiterals(snapshot, pickedNode)
            if (anchors.isNotEmpty()) {
                lines += "- 同屏可用于防误触的业务文案锚点: ${anchors.joinToString("、") { quoteJsonString(it) }}"
            }
        }
        lines += ""
    }

    val swipeRepairInstruction =
        "2. 滑动规则必须显式 action: \"swipe\" 且不混带 position，提供 swipeArg.start/end（横纵轴各至少一项、无 null 键）与正整数 duration；坐标只能用 left/top/right/bottom/width/height/screenWidth/screenHeight/random 的四则表达式，禁止 ^、函数、隐式乘法与写死像素常量，并带 [visibleToUser=true] 防狂滑。"
    val positionRepairInstruction =
        "2. 点击偏移规则必须在规则级显式写 action: \"clickCenter\"（严禁写到规则组级，严禁与 click/clickNode/swipeArg 混用），提供规则级 position（横轴 left/right/x 与纵轴 top/bottom/y 各至少一项、严禁 null 键）；表达式仅允许 9 变量纯四则运算，禁止 ^、函数与写死绝对像素；锚点无需 clickable=true，严禁强行用 @ 抬升外层容器或退化为点击容器中心，务必带 [visibleToUser=true] 并确保实算落点精准命中目标像素。"
    val clickRepairInstruction =
        "2. 若目标文本节点的 clickable=false，必须在可点击父容器前加 @，例如 @[clickable=true] > [text=\"...\"]；若无安全 clickable=true 祖先则必须设置 action: \"clickCenter\"。"
    lines += "请根据上述具体诊断重新生成 2-3 个符合 JSON5 规范的候选规则："
    lines += "1. 严格使用快照中真实存在的属性，严禁编造 vid；树中只有 id= 的必须写 [id=\"...\"]。"
    lines += when {
        involvesSwipe -> swipeRepairInstruction
        involvesPosition -> positionRepairInstruction
        else -> clickRepairInstruction
    }
    lines += "3. 禁止使用 left=/top=/right=/bottom= 坐标、动态倒计时数字、动态 activityIds 或点击正向 CTA；多文案锚点请写成 matches 多段数组（前段写上下文锚点、最后一段写点击目标），不要用连续空格串联。"
    lines += "4. 所有测试版必须放在唯一一个 ```json5 代码块中，块内格式为 { candidates: [...] }，不要输出节点树复述或无关长解释。"
    return lines.joinToString("\n")
}

data class WorkspaceFeedbackOption(
    val value: String,
    val label: String,
    val category: String,
    val evidence: String = "user-observation",
    val confidence: String = "user-reported",
    val reasons: List<String> = emptyList(),
    val knownLimitations: List<String> = emptyList(),
    val repairHint: String = "",
    val keepSelector: Boolean = false,
    val selectorPolicy: String = "unspecified",
)

data class WorkspaceFeedbackItem(
    val candidate: AiRuleCandidate,
    val option: WorkspaceFeedbackOption,
    val note: String = "",
    val flowMode: Boolean = false,
    val snapshotId: Long? = null,
    val staticValidation: String? = null,
)

val WORKSPACE_CLICK_FEEDBACK_OPTIONS: List<WorkspaceFeedbackOption> = listOf(
    WorkspaceFeedbackOption(
        value = "success",
        label = "有效",
        category = "success",
        keepSelector = true,
        selectorPolicy = "keep-trigger-selector",
        repairHint = "该测试版真机有效，可保留当前选择器并作为参照。",
    ),
    WorkspaceFeedbackOption(
        value = "not-triggered",
        label = "未触发",
        category = "not-triggered",
        selectorPolicy = "replace-selector",
        reasons = listOf("真机实测未触发规则"),
        repairHint = "更换选择器或补充上下文锚点，确保命中目标控件。",
    ),
    WorkspaceFeedbackOption(
        value = "triggered-no-close",
        label = "触发但没关闭",
        category = "triggered-no-close",
        selectorPolicy = "replace-selector",
        reasons = listOf("规则已触发但广告未关闭"),
        repairHint = "优先核对点击目标是否为真正关闭按钮，并调整 action/clickCenter/actionMaximum/actionCd。",
    ),
    WorkspaceFeedbackOption(
        value = "mistouch",
        label = "误触广告",
        category = "mistouch",
        selectorPolicy = "replace-selector",
        reasons = listOf("规则误触了广告或其它控件"),
        repairHint = "补充弹窗业务文案/祖先锚点收窄选择器，避免误触广告或正向 CTA。",
    ),
    WorkspaceFeedbackOption(
        value = "invalid",
        label = "无效",
        category = "invalid",
        selectorPolicy = "replace-selector",
        repairHint = "重新检查目标节点与选择器，改用更稳定的 id/vid/text 或上下文写法。",
    ),
    WorkspaceFeedbackOption(
        value = "other",
        label = "其他",
        category = "other",
        repairHint = "结合用户备注修正并重新验证。",
    ),
)

val WORKSPACE_SWIPE_FEEDBACK_OPTIONS: List<WorkspaceFeedbackOption> = listOf(
    WorkspaceFeedbackOption(
        value = "success",
        label = "有效",
        category = "success",
        keepSelector = true,
        selectorPolicy = "keep-trigger-selector",
        repairHint = "该滑动测试版真机有效，可保留当前选择器与轨迹并作为参照。",
    ),
    WorkspaceFeedbackOption(
        value = "not-triggered",
        label = "未触发",
        category = "not-triggered",
        selectorPolicy = "replace-selector",
        reasons = listOf("真机实测未触发滑动规则"),
        repairHint = "更换选择器或补充上下文锚点，确保命中触发节点。",
    ),
    WorkspaceFeedbackOption(
        value = "swipe-no-effect",
        label = "滑动无效果",
        category = "swipe-no-effect",
        keepSelector = true,
        selectorPolicy = "keep-trigger-selector",
        reasons = listOf("滑动手势已执行但页面没有响应"),
        repairHint = "重点调整 swipeArg 的起终点/坐标基准/时长，或补充 [visibleToUser=true] 与 actionCd/actionDelay。",
    ),
    WorkspaceFeedbackOption(
        value = "swipe-too-short",
        label = "滑动偏短",
        category = "swipe-too-short",
        keepSelector = true,
        selectorPolicy = "keep-trigger-selector",
        reasons = listOf("滑动距离不足，页面只移动了一点或回弹"),
        repairHint = "增大 swipeArg 起终点距离，优先保留已验证命中的触发 selector。",
    ),
    WorkspaceFeedbackOption(
        value = "swipe-too-long",
        label = "滑动偏长",
        category = "swipe-too-long",
        keepSelector = true,
        selectorPolicy = "keep-trigger-selector",
        reasons = listOf("滑动距离过长，触发边缘手势或回到了原页"),
        repairHint = "缩短 swipeArg 起终点距离，避免起点落入边缘手势区。",
    ),
    WorkspaceFeedbackOption(
        value = "swipe-wrong-direction",
        label = "滑动方向错",
        category = "swipe-wrong-direction",
        keepSelector = true,
        selectorPolicy = "keep-trigger-selector",
        reasons = listOf("滑动方向与页面预期方向相反或偏移"),
        repairHint = "调整 swipeArg 起终点方向，优先保留已验证命中的触发 selector。",
    ),
    WorkspaceFeedbackOption(
        value = "swipe-loop",
        label = "反复狂滑",
        category = "swipe-loop",
        keepSelector = true,
        selectorPolicy = "keep-trigger-selector",
        reasons = listOf("页面已滑走但仍反复触发滑动"),
        repairHint = "补充 [visibleToUser=true]，设置 actionDelay + actionCd 防连滑，并去掉 actionMaximum: 1。",
    ),
    WorkspaceFeedbackOption(
        value = "swipe-mistouch",
        label = "滑动误触",
        category = "swipe-mistouch",
        selectorPolicy = "replace-selector",
        reasons = listOf("滑动误触了非目标卡片或控件"),
        repairHint = "收窄触发 selector，避免命中无关卡片或广告热区。",
    ),
    WorkspaceFeedbackOption(
        value = "invalid",
        label = "无效",
        category = "invalid",
        selectorPolicy = "replace-selector",
        repairHint = "重新检查触发节点与滑动轨迹。",
    ),
    WorkspaceFeedbackOption(
        value = "other",
        label = "其他",
        category = "other",
        repairHint = "结合用户备注修正并重新验证。",
    ),
)

val WORKSPACE_POSITION_FEEDBACK_OPTIONS: List<WorkspaceFeedbackOption> = listOf(
    WorkspaceFeedbackOption(
        value = "position-no-trigger",
        label = "未触发（规则没匹配到锚点）",
        category = "position-no-trigger",
        keepSelector = false,
        selectorPolicy = "replace-selector",
        reasons = listOf("真机实测规则未匹配到锚点节点"),
        repairHint = "锚点选择器未命中目标弹窗，必须更换 matches（避开动态属性），必要时改选同弹窗内更稳的锚点并重算 position。",
    ),
    WorkspaceFeedbackOption(
        value = "position-false-trigger",
        label = "误触发了正常页面（锚点太宽泛）",
        category = "position-false-trigger",
        keepSelector = false,
        selectorPolicy = "replace-selector",
        reasons = listOf("锚点选择器过于宽泛导致误触正常页面"),
        repairHint = "必须更换并收窄 matches（补弹窗业务文案、activityIds 与 [visibleToUser=true]），严禁重用原选择器。",
    ),
    WorkspaceFeedbackOption(
        value = "position-off-target",
        label = "触发了但点偏了（落点没对准目标）",
        category = "position-off-target",
        keepSelector = true,
        selectorPolicy = "keep-anchor-selector",
        reasons = listOf("锚点已触发但偏移落点未对准目标关闭位置"),
        repairHint = "锚点已验证命中，允许保留原锚点 matches；建议开启 GKD「轨迹提示」核对真机红点，集中修订规则级 position 并保持 action: \"clickCenter\"。",
    ),
    WorkspaceFeedbackOption(
        value = "position-no-effect",
        label = "触发了但没点掉（疑似动画未稳/穿透连点或点击被遮挡）",
        category = "position-no-effect",
        keepSelector = true,
        selectorPolicy = "keep-anchor-selector",
        reasons = listOf("规则已触发但目标未被点掉，疑似动画未稳/穿透连点或点击被遮挡"),
        repairHint = "锚点已验证命中，允许保留原锚点 matches；建议开启 GKD「轨迹提示」核对真机红点，重点调整 actionDelay / actionCd / matchRoot 或微调 position，保持 action: \"clickCenter\"。",
    ),
    WorkspaceFeedbackOption(
        value = "other",
        label = "其他",
        category = "other",
        repairHint = "结合用户备注修正并重新验证。",
    ),
)

fun isPositionTriggerOrAnchorFeedback(category: String): Boolean =
    category == "position-no-trigger" || category == "position-false-trigger"

fun isPositionCoordOrTimingFeedback(category: String): Boolean =
    category == "position-off-target" || category == "position-no-effect"

private fun isSwipeGestureOrLoopFeedback(category: String): Boolean =
    category == "swipe-no-effect" ||
        category == "swipe-too-short" ||
        category == "swipe-too-long" ||
        category == "swipe-wrong-direction" ||
        category == "swipe-loop"

private fun isTriggerOrMistouchFeedback(category: String): Boolean =
    category == "not-triggered" ||
        category == "mistouch" ||
        category == "swipe-mistouch" ||
        isPositionTriggerOrAnchorFeedback(category)

data class WorkspaceAiFeedbackHistoryItem(
    val candidateId: String,
    val title: String,
    val result: String,
    val note: String = "",
    val selectors: List<String> = emptyList(),
    val action: String? = null,
    val swipeArg: GkdSwipeArg? = null,
    val position: GkdPosition? = null,
    val actionDelay: Int? = null,
    val actionCd: Int? = null,
    val matchRoot: Boolean? = null,
)

data class WorkspaceAiFeedbackHistoryRound(
    val generation: Int? = null,
    val note: String = "",
    val items: List<WorkspaceAiFeedbackHistoryItem> = emptyList(),
)

fun formatFeedbackHistoryForPrompt(
    feedbackHistory: List<WorkspaceAiFeedbackHistoryRound>,
): String {
    if (feedbackHistory.isEmpty()) return ""
    val anyGestureOrLoop = feedbackHistory.any { round ->
        round.items.any { isSwipeGestureOrLoopFeedback(it.result) }
    }
    val anyPositionCoordOrTiming = feedbackHistory.any { round ->
        round.items.any { isPositionCoordOrTimingFeedback(it.result) }
    }
    val lines = feedbackHistory.mapIndexed { index, round ->
        val roundNum = round.generation ?: (index + 1)
        if (round.items.isNotEmpty()) {
            val details = round.items.joinToString("\n") { item ->
                val selectors = if (item.selectors.isNotEmpty()) {
                    "（已失败 selector: ${item.selectors.joinToString(" && ")}）"
                } else {
                    ""
                }
                val noteText = item.note.trim().takeIf { it.isNotEmpty() }
                    ?.let { "，备注：$it" }
                    .orEmpty()
                val paramParts = buildList {
                    item.action?.let { add("action=$it") }
                    item.swipeArg?.let { add("swipeArg=${ruleSwipeArgToJsonText(it)}") }
                    item.position?.let { add("position=${rulePositionToJsonText(it)}") }
                    item.actionDelay?.let { add("actionDelay=$it") }
                    item.actionCd?.let { add("actionCd=$it") }
                    item.matchRoot?.let { add("matchRoot=$it") }
                }
                val paramDetail = if (paramParts.isNotEmpty()) {
                    "｜${paramParts.joinToString(" ")}"
                } else {
                    ""
                }
                val selectorPolicy = when {
                    isTriggerOrMistouchFeedback(item.result) ->
                        "（触发/锚点类：必须更换已失败的 selector）"
                    isPositionCoordOrTimingFeedback(item.result) ->
                        "（坐标/时机类：允许保留已验证命中的原锚点 matches，重点调 position / actionDelay / actionCd / matchRoot）"
                    isSwipeGestureOrLoopFeedback(item.result) ->
                        "（手势/防连滑类：允许保留已验证命中的 matches，重点调 swipeArg / 可见性 / 冷却）"
                    else -> ""
                }
                "  - ${item.title}: ${item.result}$paramDetail$selectors$noteText$selectorPolicy"
            }
            "第 $roundNum 轮历史反馈：\n$details"
        } else {
            "第 $roundNum 轮历史反馈：${round.note}"
        }
    }
    val headerLine = when {
        anyGestureOrLoop && anyPositionCoordOrTiming ->
            "历史轮次失败记录（触发/误触类失败须更换 selector；滑动手势/防连滑类允许保留 matches 调 swipeArg/冷却；点击偏移坐标/时机类允许保留已验证命中的原锚点 matches，重点调 position / actionDelay / actionCd / matchRoot）："
        anyPositionCoordOrTiming ->
            "历史轮次失败记录（触发/锚点类失败须更换 selector；点击偏移坐标/时机类失败允许保留已验证命中的原锚点 matches，重点调整规则级 position / actionDelay / actionCd / matchRoot）："
        anyGestureOrLoop ->
            "历史轮次失败记录（触发/误触类失败须更换 selector；滑动手势或防连滑类失败允许保留已验证命中的 matches，重点调整 swipeArg、[visibleToUser=true]、actionCd/actionDelay）："
        else ->
            "历史轮次失败记录（严禁重复以下已被真机测试证实失败的 selector 或方案）："
    }
    return (listOf(headerLine) + lines).joinToString("\n")
}

fun feedbackOptionsForCandidate(candidate: AiRuleCandidate): List<WorkspaceFeedbackOption> =
    when {
        candidateHasSwipeRule(candidate) -> WORKSPACE_SWIPE_FEEDBACK_OPTIONS
        candidateHasPositionRule(candidate) -> WORKSPACE_POSITION_FEEDBACK_OPTIONS
        else -> WORKSPACE_CLICK_FEEDBACK_OPTIONS
    }

fun buildExternalFeedbackPrompt(
    feedbackItems: List<WorkspaceFeedbackItem>,
    feedbackHistory: List<String> = emptyList(),
): String {
    val flowMode = feedbackItems.any { it.flowMode }
    val allowKeepSwipeSelector = feedbackItems.any {
        isSwipeGestureOrLoopFeedback(it.option.category) ||
            (it.option.keepSelector && it.option.selectorPolicy == "keep-trigger-selector" && !isPositionCoordOrTimingFeedback(it.option.category))
    }
    val allowKeepPositionAnchor = feedbackItems.any {
        isPositionCoordOrTimingFeedback(it.option.category) ||
            it.option.selectorPolicy == "keep-anchor-selector"
    }
    var hasPositionContext = false
    val lines = mutableListOf<String>()
    lines += if (flowMode) {
        "以上流程测试版的测试结果如下（每步是否触发、停在哪、是否误触见备注）："
    } else {
        "以上各测试版的测试结果如下："
    }
    feedbackItems.forEach { item ->
        val candidate = item.candidate
        val option = item.option
        val selectorSummary = collectAiCandidateSelectors(candidate)
            .take(4)
            .joinToString(" && ")
            .ifEmpty { "-" }
        val swipeSummaries = collectCandidateSwipeSummaries(candidate)
        val positionSummaries = collectCandidatePositionSummaries(candidate)
        if (
            positionSummaries.isNotEmpty() ||
            isPositionCoordOrTimingFeedback(option.category) ||
            isPositionTriggerOrAnchorFeedback(option.category)
        ) {
            hasPositionContext = true
        }
        val structured = buildJsonObject {
            put("result", option.category)
            put("label", option.label)
            put("evidence", option.evidence)
            put("confidence", option.confidence)
            put("userNote", item.note.trim().takeIf { it.isNotEmpty() }?.let(::JsonPrimitive) ?: JsonNull)
            put("snapshotId", item.snapshotId?.let(::JsonPrimitive) ?: JsonNull)
            put("appId", candidate.app.id)
            put("staticValidation", item.staticValidation?.let(::JsonPrimitive) ?: JsonNull)
            put("reasons", JsonArray(option.reasons.map(::JsonPrimitive)))
            put("knownLimitations", JsonArray(option.knownLimitations.map(::JsonPrimitive)))
            put("repairHint", option.repairHint)
            put(
                "swipe",
                buildJsonArray {
                    swipeSummaries.forEach { summary ->
                        add(
                            buildJsonObject {
                                put("action", summary.action)
                                put("swipeArg", summary.swipeArgJson)
                                put("actionCd", summary.actionCd?.let(::JsonPrimitive) ?: JsonNull)
                                put("actionDelay", summary.actionDelay?.let(::JsonPrimitive) ?: JsonNull)
                            },
                        )
                    }
                },
            )
            if (positionSummaries.isNotEmpty()) {
                put(
                    "position",
                    buildJsonArray {
                        positionSummaries.forEach { summary: CandidatePositionSummary ->
                            add(
                                buildJsonObject {
                                    put("action", summary.action)
                                    put("position", rulePositionToJson(summary.position))
                                    put("actionDelay", summary.actionDelay?.let(::JsonPrimitive) ?: JsonNull)
                                    put("actionCd", summary.actionCd?.let(::JsonPrimitive) ?: JsonNull)
                                    put("matchRoot", summary.matchRoot?.let(::JsonPrimitive) ?: JsonNull)
                                },
                            )
                        }
                    },
                )
            }
            put("selectorPolicy", option.selectorPolicy)
        }
        lines += "- ${candidate.title}：${option.label}（选择器：$selectorSummary）"
        if (swipeSummaries.isNotEmpty()) {
            lines += "滑动手势参数：" + swipeSummaries.joinToString("；") { summary ->
                "action=${summary.action} swipeArg=${summary.swipeArgJson} " +
                    "actionCd=${summary.actionCd ?: "-"} actionDelay=${summary.actionDelay ?: "-"}"
            }
        }
        if (positionSummaries.isNotEmpty()) {
            lines += "点击偏移参数：" + positionSummaries.joinToString("；") { summary ->
                "action=${summary.action} position=${rulePositionToJsonText(summary.position)} " +
                    "actionDelay=${summary.actionDelay ?: "-"} actionCd=${summary.actionCd ?: "-"} matchRoot=${summary.matchRoot ?: "-"}"
            }
        }
        lines += "testing feedback (structured):"
        lines += structured.toString()
    }
    if (feedbackHistory.isNotEmpty()) {
        lines += ""
        lines += "历史反馈轮次："
        lines += feedbackHistory
    }
    lines += ""
    lines += "证据规则：user-observation 只代表用户观察而非已确认根因；静态验证结果单独列出；修正版必须重新验证测试。"
    if (hasPositionContext) {
        lines += POSITION_TRAIL_HINT
    }
    lines += when {
        allowKeepSwipeSelector && allowKeepPositionAnchor ->
            "请基于本对话上面已经给出的测试版规则修正，只返回修正后的 JSON5 代码块，所有修正版必须放在唯一一个 ```json5 代码块中，作为一个 candidates 数组统一输出。格式：{ candidates: [...] }。滑动手势/防连滑类反馈允许保留已验证命中的触发 matches 并调 swipeArg/冷却；点击偏移坐标/时机类反馈允许保留已验证命中的原锚点 matches，重点修订规则级 position 或 actionDelay/actionCd/matchRoot；触发/误触类反馈仍必须更换已失败 selector，不要复述节点树或原始 prompt。"

        allowKeepPositionAnchor ->
            "请基于本对话上面已经给出的测试版规则修正，只返回修正后的 JSON5 代码块，所有修正版必须放在唯一一个 ```json5 代码块中，作为一个 candidates 数组统一输出。格式：{ candidates: [...] }。该条反馈属于点击偏移坐标或时机调参问题，明确允许保留已验证命中的原锚点 matches，请重点修订规则级 position（保持 action: \"clickCenter\"）或 actionDelay/actionCd/matchRoot；但触发/锚点类反馈仍必须更换已失败 selector，不要复述节点树或原始 prompt。"

        allowKeepSwipeSelector ->
            "请基于本对话上面已经给出的测试版规则修正，只返回修正后的 JSON5 代码块，所有修正版必须放在唯一一个 ```json5 代码块中，作为一个 candidates 数组统一输出。格式：{ candidates: [...] }。该条反馈属于滑动手势或防连滑调参问题，允许保留已验证命中的 matches 触发选择器，请重点调整 swipeArg（起终点/方向/时长）或 [visibleToUser=true]/actionCd/actionDelay；但触发/误触类反馈仍必须更换已失败 selector，不要复述节点树或原始 prompt。"

        else ->
            "请基于本对话上面已经给出的测试版规则修正，只返回修正后的 JSON5 代码块，所有修正版必须放在唯一一个 ```json5 代码块中，作为一个 candidates 数组统一输出。格式：{ candidates: [...] }。本轮候选严禁重复前面轮次已被证实失败的 selector，不要复述节点树或原始 prompt。"
    }
    return lines.joinToString("\n")
}

data class WorkspaceSwipeSummary(
    val action: String,
    val swipeArgJson: String,
    val actionCd: Int?,
    val actionDelay: Int?,
)

fun candidateHasSwipeRule(candidate: AiRuleCandidate): Boolean =
    candidate.app.groups.any { group ->
        group.action == ACTION_MODE_SWIPE ||
            group.swipeArg != null ||
            group.rules.any { it.action == ACTION_MODE_SWIPE || it.swipeArg != null }
    }

fun collectAiCandidateSelectors(candidate: AiRuleCandidate): List<String> =
    candidate.app.groups.flatMap { group ->
        group.rules.flatMap { rule ->
            rule.matches + rule.anyMatches.orEmpty()
        }
    }

fun collectCandidateSwipeSummaries(candidate: AiRuleCandidate): List<WorkspaceSwipeSummary> {
    val out = mutableListOf<WorkspaceSwipeSummary>()
    for (group in candidate.app.groups) {
        val groupSwipe = group.swipeArg
        if (group.action == ACTION_MODE_SWIPE || groupSwipe != null) {
            out += WorkspaceSwipeSummary(
                action = group.action ?: ACTION_MODE_SWIPE,
                swipeArgJson = groupSwipe?.let(::ruleSwipeArgToJsonText) ?: "null",
                actionCd = group.actionCd,
                actionDelay = group.actionDelay ?: group.delay,
            )
        }
        for (rule in group.rules) {
            val ruleSwipe = rule.swipeArg
            if (rule.action == ACTION_MODE_SWIPE || ruleSwipe != null) {
                out += WorkspaceSwipeSummary(
                    action = rule.action ?: group.action ?: ACTION_MODE_SWIPE,
                    swipeArgJson = ruleSwipe?.let(::ruleSwipeArgToJsonText) ?: "null",
                    actionCd = rule.actionCd ?: group.actionCd,
                    actionDelay = rule.actionDelay ?: rule.delay ?: group.actionDelay ?: group.delay,
                )
            }
        }
    }
    return out
}

fun formatAiVerificationSummary(verification: AiCandidateVerification?): String {
    if (verification == null) return "流程候选：加入测试后在真机验证各步骤"
    val passedRule = verification.rules.firstOrNull { it.status == AiVerificationStatus.PASS }
    val hit = passedRule?.hitNodes?.firstOrNull()
    if (verification.status == AiVerificationStatus.PASS && hit != null) {
        val label = hit.text?.takeIf { it.isNotBlank() } ?: hit.desc?.takeIf { it.isNotBlank() }
        val className = hit.className.substringAfterLast('.').ifEmpty { hit.className }
        val failedRules = verification.rules.count { it.status != AiVerificationStatus.PASS }
        val suffix = if (!verification.allRulesPass && failedRules > 0) {
            "；另有 $failedRules 条规则未通过"
        } else {
            ""
        }
        return "唯一命中 #${hit.id} $className${label?.let { " ${quoteJsonString(it)}" }.orEmpty()}$suffix"
    }
    if (verification.diagnostics.isNotEmpty()) {
        val extra = if (verification.diagnostics.size > 1) {
            "；另有 ${verification.diagnostics.size - 1} 条问题"
        } else {
            ""
        }
        return "${verification.diagnostics.first()}$extra"
    }
    if (verification.status == AiVerificationStatus.UNKNOWN) {
        return "缺少可对照的用户选点，只能确认命中数量。"
    }
    return "没有规则同时满足解析、唯一命中和目标一致。"
}

fun workspaceScenarioInfo(presetId: String): WorkspaceScenarioInfo? {
    val preset = RULE_SETTINGS_PRESETS.firstOrNull { it.id == presetId } ?: return null
    return WorkspaceScenarioInfo(
        label = preset.label,
        description = preset.description.takeIf { it.isNotBlank() },
    )
}

private fun buildOutputFormatLines(
    isSwipeMode: Boolean,
    isPositionMode: Boolean = false,
    flowMode: Boolean,
): List<String> {
    val swipeLine = "5. 测试版默认 3 个：A=保守方案（高置信稳定触发节点 selector + 标准 swipeArg 轨迹与合理防连滑参数），B=同框节点/父节点触发层验证或切换更稳的坐标基准/轨迹起终点，C=调整 actionDelay/actionCd/actionMaximum 等防连滑与触发时机参数；不要把滑动退化为 clickCenter，也不要为了凑数输出 4 个。"
    val positionLine = "5. 测试版默认 3 个：A=保守方案（高置信稳定锚点 selector + 规则级 action: \"clickCenter\" 与精准相对 position），B=改选同弹窗内更稳的卡片容器或文本锚点并重算相对 position（保持实算落点精准命中目标像素），C=调整 actionDelay/actionCd/matchRoot 等防穿透与动画就绪参数；不要为了凑数输出 4 个。"
    val clickLine = "5. 测试版默认 3 个：A=保守方案(高置信稳定 selector，不设 actionDelay 立即点击)，B=同框节点/父节点/真实按钮层验证（同样不设 actionDelay），C=调整 actionDelay/actionCd/actionMaximum 等执行参数（若当前已有明确跳过文案/容器，不要全套都加 actionDelay）；只有材料明确显示需要广告容器兜底时才加 D，不要为了凑数输出 4 个。"
    val flowLine = "5. 测试版应覆盖：A=保守方案(高置信稳定 selector，不设 actionDelay 立即点击)，B=同框节点/安全父节点/真实按钮层验证（同样不设 actionDelay），C=按需调整 actionDelay/actionCd/actionMaximum 与 preKeys 组合；如有 WebView/遮罩证据才加 D=广告容器兜底。"
    return listOf(
        "输出格式（严格按此格式输出，否则提取失败）：",
        "1. 所有测试版必须放在唯一一个 ```json5 代码块中，块内是一个 JSON 对象：{ candidates: [{ id, title, summary, risk, app }] }。candidates 数量 2-4 个。",
        "2. 每个候选的 id 使用 candidate-a/candidate-b 稳定短 id；title 使用“测试版 A / 测试版 B / 测试版 C”这种唯一短名称。",
        if (flowMode) {
            "3. app 必须是完整的 GKD 规则对象 { id, name, groups }，多步骤用 rules[].preKeys 表达先后关系。"
        } else {
            "3. app 必须是完整的 GKD 规则对象 { id, name, groups }，groups[].rules[].matches 是字符串数组。"
        },
        if (flowMode) {
            "4. summary 用 1-2 句说明验证思路和可能失败点；risk 说明误触风险。"
        } else {
            "4. summary 用 1 句话（≤60 字）说明验证思路和可能失败点；risk 用 1 句话（≤60 字）说明误触风险。"
        },
        when {
            flowMode -> flowLine
            isSwipeMode -> swipeLine
            isPositionMode -> positionLine
            else -> clickLine
        },
        "6. 如果内容接近长度限制，优先保证 JSON 完整闭合；不要重复节点树或规则解释。",
        "7. 代码块之后附上“测试反馈格式”，要求用户反馈${if (flowMode) "测试版编号、每一步是否触发、是否进入下一步、是否误触、失败在哪个 Activity" else "测试版编号、是否触发、是否关闭、是否误触、失败页面"}等信息。",
        "8. 不要输出节点树复述、不要输出无关长解释。不要加多个代码块——只允许一个 ```json5 块。",
    )
}

private fun formatRuleSettingsLines(
    ruleSettings: RuleSettings,
    snapshot: NormalizedSnapshot? = null,
    anchorNode: NormalizedSnapshotNode? = null,
): List<String> {
    val lines = mutableListOf(
        "- groupName: ${ruleSettings.groupName.ifBlank { "-" }}",
        "- activityIds: ${ruleSettings.activityIds.ifBlank { "(留空)" }}",
        "- matchTime: ${ruleSettings.matchTime ?: "(留空)"}",
        "- actionMaximum: ${ruleSettings.actionMaximum ?: "(留空)"}",
        "- actionCd: ${ruleSettings.actionCd ?: "(留空)"}",
        "- resetMatch: ${ruleSettings.resetMatch.ifBlank { "(留空)" }}",
        "- action: ${ruleSettings.action ?: "(工具自动判断)"}",
        "- actionDelay: ${ruleSettings.actionDelay ?: "(工具自动判断)"}",
        "- forcedTime: ${ruleSettings.forcedTime ?: "(工具自动判断)"}",
        "- matchRoot: ${ruleSettings.matchRoot ?: "(工具自动判断)"}",
    )
    if (ruleSettings.action == ACTION_MODE_SWIPE) {
        val draft = ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)
        val resolved = resolveSwipeDraftToArg(draft)
        if (resolved.ok && resolved.swipeArg != null) {
            val swipeArg = resolved.swipeArg
            val anchor = detectSwipeAnchor(swipeArg)
            val anchorLabel = when (anchor) {
                SwipeCoordinateAnchor.SCREEN -> "按屏幕滑动"
                SwipeCoordinateAnchor.NODE -> "按节点滑动"
                else -> "自定义轨迹"
            }
            val screenSize = snapshot?.let { SwipeScreenSize(it.screenWidth, it.screenHeight) }
            val summary = formatSwipeSummary(swipeArg, screenSize)
            lines += "- 用户当前滑动轨迹参考（优先沿用用户设定的方向与基准；若结合截图发现起点落入边缘手势区或有更稳的起终点/防连滑参数，可在候选中一并优化）："
            lines += "  - 基准: $anchorLabel"
            lines += "  - 轨迹摘要: $summary"
            lines += "  - start: ${swipePositionToJsonText(swipeArg.start)}"
            lines += "  - end: ${swipeArg.end?.let(::swipePositionToJsonText) ?: "{}"}"
            lines += "  - duration: ${swipeArg.duration}ms"
        }
    } else if (isClickPositionEnabled(ruleSettings)) {
        val resolved = resolvePositionDraft(ruleSettings.positionDraft)
        if (resolved.ok && resolved.position != null) {
            val position = resolved.position
            val anchor = detectPositionAnchor(position)
            val anchorLabel = when (anchor) {
                ClickPositionAnchor.SCREEN -> "按屏幕比例"
                ClickPositionAnchor.NODE -> "按节点偏移"
                ClickPositionAnchor.CUSTOM -> "自定义表达式"
            }
            val summary = formatPositionSummary(position, snapshot, anchorNode)
            var evaluatedPixelLine: String? = null
            var targetPixelText = "(px, py)"
            if (snapshot != null) {
                val env = buildCoordinateEnv(
                    screenSize = SwipeScreenSize(snapshot.screenWidth, snapshot.screenHeight),
                    triggerNode = anchorNode?.let {
                        SwipeTriggerBounds(
                            left = it.attr.left,
                            top = it.attr.top,
                            right = it.attr.right,
                            bottom = it.attr.bottom,
                            width = it.attr.width,
                            height = it.attr.height,
                        )
                    },
                ).copy(random = 0.5)
                val evalRes = evaluateGkdPosition(position, env)
                if (evalRes.ok && evalRes.x != null && evalRes.y != null) {
                    val px = Math.round(evalRes.x)
                    val py = Math.round(evalRes.y)
                    targetPixelText = "($px, $py)"
                    evaluatedPixelLine = "  - 用户期望偏移落点像素: ($px, $py)"
                }
            }
            lines += "- 用户当前点击偏移参考（允许改选同弹窗内更稳的锚点节点并重算相对 position，只要实算落点精准命中用户期望落点像素附近即可）："
            if (anchorNode != null) {
                lines += "  - 当前锚点节点: #${anchorNode.id} ${shortName(anchorNode.attr.name)} bounds=[${anchorNode.attr.left},${anchorNode.attr.top},${anchorNode.attr.right},${anchorNode.attr.bottom}] (${anchorNode.attr.width}x${anchorNode.attr.height})"
            }
            lines += "  - 坐标基准: $anchorLabel"
            lines += "  - 偏移摘要: $summary"
            if (evaluatedPixelLine != null) {
                lines += evaluatedPixelLine
            }
            lines += "  - 参考 position: ${rulePositionToJsonText(position)}"
            lines += "  - 换锚点说明: 若当前锚点为裸全屏/无特征大容器，允许改选同弹窗内更稳的卡片容器或文本节点作为锚点并重算相对 position，只要实算落点精准命中 $targetPixelText 附近即可。"
        }
    }
    return lines
}

private fun formatStepForPrompt(
    step: FlowWorkspaceStep,
    index: Int,
): List<String> {
    val snapshot = step.snapshot
    val pickResult = step.pickResult
    val stepTitle = step.title.trim().ifEmpty { "步骤 ${index + 1}" }
    val stepSwipe = step.ruleSettings.action == ACTION_MODE_SWIPE
    val stepPosition = !stepSwipe &&
        (isClickPositionEnabled(step.ruleSettings) || step.selectedCandidate?.rule?.position != null)
    val scenario = workspaceScenarioInfo(step.scenarioId)
    val lines = mutableListOf<String>()
    lines += "步骤 ${index + 1}：${stepTitle}"
    lines += "- note: ${step.note.trim().ifEmpty { "-" }}"
    lines += "- delayNote: ${step.delayNote.trim().ifEmpty { "-" }}"
    lines += "- preKeys: ${formatStepPreKeys(step, index)}"
    if (snapshot != null) {
        lines += "- appId: ${snapshot.appId}"
        lines += "- appName: ${snapshot.appInfo?.name ?: "-"}"
        lines += "- activityId: ${snapshot.activityId ?: "-"}"
        if (isDynamicActivityId(snapshot.activityId)) {
            lines += "  ⚠️ 注意：当前步骤 activityId（${snapshot.activityId}）带动态数字/匿名后缀，严禁写死进 activityIds！"
        }
        lines += "- sourceName: ${snapshot.sourceName}"
    } else {
        lines += "- appId: -"
        lines += "- appName: -"
        lines += "- activityId: -"
        lines += "- sourceName: -"
    }
    if (scenario != null) {
        lines += "- 场景: ${scenario.label}${scenario.description?.let { "（$it）" }.orEmpty()}"
    }
    lines += "- 场景参数："
    lines += formatRuleSettingsLines(step.ruleSettings, snapshot, pickResult?.pickedNode).map { "  $it" }

    if (snapshot != null && pickResult != null) {
        val pickedNode = pickResult.pickedNode
        lines += "- 用户点击的目标节点："
        lines += formatNodeDetail(pickedNode)
        val clickAnalysis = analyzeClickableTarget(snapshot, pickResult)
        val visualStackNodes = clickAnalysis.visualStackNodes
        if (stepSwipe) {
            lines += "  【滑动规则】本步为滑动步骤，触发节点 #${pickedNode.id} 仅用于识别触发时机，不需要 clickable=true；请勿强行用 @ 抬升或改为 clickCenter，并务必带 [visibleToUser=true]。"
        } else if (stepPosition) {
            lines += "  【点击偏移规则】本步为点击偏移步骤，锚点节点 #${pickedNode.id} 仅用于识别弹窗特征并作为偏移坐标参考系，不需要 clickable=true；请勿强行用 @ 抬升破坏坐标基准，请在规则级显式设置 action: \"clickCenter\" 与相对 position，并务必带 [visibleToUser=true]。允许改选同弹窗内更稳的锚点节点并按期望落点像素重算 position。"
        } else if (!pickedNode.attr.clickable) {
            if (clickAnalysis.safeClickableTarget != null) {
                val safe = clickAnalysis.safeClickableTarget
                val hint = formatClickTargetHint(pickedNode)
                val descNote = if (hint.usesDesc) "（基于 desc 匹配时禁止开启 fastQuery: true）" else ""
                lines += "  ⚠️ 警示：目标节点 #${pickedNode.id} clickable=false，安全可点击父容器为 #${safe.id} ${shortName(safe.attr.name)} (clickable=true)。若用子属性过滤，必须用 @ 语法提升点击目标（如 @[clickable=true] > ${hint.expression}$descNote）。"
            } else if (clickAnalysis.unsafeClickableCandidate != null) {
                val (unsafe, reason) = clickAnalysis.unsafeClickableCandidate
                lines += "  ⚠️ 警示：目标节点 #${pickedNode.id} clickable=false，外层可点击容器 #${unsafe.id} ${shortName(unsafe.attr.name)}（$reason）属于大面积/热区/危险容器，严禁 @ 抬升！必须显式设置 action: \"clickCenter\"。"
            } else {
                lines += "  ⚠️ 警示：目标节点 #${pickedNode.id} clickable=false，且父链未发现安全 clickable=true 容器。规则必须显式设置 action: \"clickCenter\"（坐标点击）。"
            }
        }

        val localNodes = buildList {
            addAll(visualStackNodes)
            add(pickedNode)
            addAll(pickResult.ancestors.take(6))
            addAll(pickResult.siblings.take(10))
            addAll(pickResult.nearbyTextNodes.take(10))
        }
        val realVids = localNodes.mapNotNull { it.attr.vid?.trim()?.takeIf { value -> value.isNotEmpty() } }
            .distinct()
        val realIds = localNodes.mapNotNull { it.attr.id?.trim()?.takeIf { value -> value.isNotEmpty() } }
            .distinct()
        lines += "- 本步真实 vid 白名单: " +
            if (realVids.isNotEmpty()) realVids.joinToString(", ") { "vid=\"$it\"" }
            else "无"
        lines += "- 本步真实 id 白名单: " +
            if (realIds.isNotEmpty()) realIds.take(8).joinToString(", ") { "id=\"$it\"" }
            else "无"
        lines += "- 祖先链（从近到远）："
        lines += pickResult.ancestors.take(6).map { "  ${formatNodeLine(it)}" }
        lines += "- 同级节点："
        lines += pickResult.siblings.take(8).map { "  ${formatNodeLine(it)}" }
        lines += "- 附近文本/描述节点："
        lines += pickResult.nearbyTextNodes.take(8).map { "  ${formatNodeLine(it)}" }
        lines += "- 当前步骤节点树摘要："
        lines += formatStepTreeExcerpt(snapshot, pickedNode).map { "  $it" }
    } else {
        lines += "- 用户点击的目标节点：未选择"
        if (snapshot != null) {
            lines += "- 当前步骤节点树摘要："
            lines += formatStepTreeExcerpt(snapshot, null).map { "  $it" }
        }
    }
    return lines
}

private fun formatStepPreKeys(step: FlowWorkspaceStep, index: Int): String {
    val preKeys = step.preKeys.orEmpty()
    if (preKeys.isNotEmpty()) return preKeys.joinToString(", ", prefix = "[", postfix = "]")
    if (index == 0) return "无(第 1 步)"
    return "默认线性全串"
}

private fun formatStepTreeExcerpt(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode?,
    maxLines: Int = 60,
): List<String> {
    val nodes = snapshot.nodes
    if (pickedNode == null) {
        val excerpt = nodes.take(maxLines)
        val lines = excerpt.map(::formatNodeLine).toMutableList()
        if (excerpt.size < nodes.size) {
            lines += "... 已省略 ${nodes.size - excerpt.size} 个节点"
        }
        return lines
    }
    val keep = LinkedHashSet<Int>()
    fun addChain(node: NormalizedSnapshotNode?) {
        var current = node
        while (current != null && keep.size < maxLines) {
            keep.add(current.id)
            current = if (current.pid >= 0) snapshot.nodeById[current.pid] else null
        }
    }
    addChain(pickedNode)
    for (id in buildVisualTargetIds(snapshot, pickedNode)) {
        addChain(snapshot.nodeById[id])
    }
    val parent = if (pickedNode.pid >= 0) snapshot.nodeById[pickedNode.pid] else null
    val grandParent = parent?.let { p -> if (p.pid >= 0) snapshot.nodeById[p.pid] else null }
    val structural = buildList {
        addAll(nodes.filter { it.pid == pickedNode.id })
        addAll(
            nodes.filter { it.pid == pickedNode.pid && it.id != pickedNode.id }
                .sortedBy { abs(it.attr.index - pickedNode.attr.index) },
        )
        if (parent != null) {
            addAll(
                nodes.filter { it.pid == parent.pid && it.id != parent.id }
                    .sortedBy { abs(it.attr.index - parent.attr.index) },
            )
        }
        if (grandParent != null) {
            addAll(
                nodes.filter { it.pid == grandParent.pid && it.id != grandParent.id }
                    .sortedBy { abs(it.attr.index - grandParent.attr.index) },
            )
        }
    }
    for (node in structural) {
        if (keep.size >= maxLines - 20) break
        keep.add(node.id)
    }
    for (node in nodes) {
        if (keep.size >= maxLines) break
        keep.add(node.id)
    }
    val excerpt = nodes.filter { it.id in keep }.take(maxLines)
    val lines = excerpt.map(::formatNodeLine).toMutableList()
    if (excerpt.size < nodes.size) {
        lines += "... 已省略 ${nodes.size - excerpt.size} 个节点"
    }
    return lines
}

private fun analyzeClickableTarget(
    snapshot: NormalizedSnapshot,
    pickResult: NodePickResult,
): ClickableTargetAnalysis {
    val pickedNode = pickResult.pickedNode
    val ancestorDiag = findSafeClickableAncestorWithDiagnostics(snapshot, pickedNode)
    val visualStackNodes = buildVisualTargetIds(
        snapshot = snapshot,
        pickedNode = pickedNode,
        clickableAncestor = ancestorDiag.safeAncestor,
    ).mapNotNull { snapshot.nodeById[it] }

    var unsafeClickableCandidate: Pair<NormalizedSnapshotNode, String>? =
        if (ancestorDiag.unsafeClickableAncestor != null && ancestorDiag.unsafeReason != null) {
            ancestorDiag.unsafeClickableAncestor to ancestorDiag.unsafeReason
        } else {
            null
        }

    for (candidate in visualStackNodes) {
        if (!candidate.attr.clickable || !candidate.attr.visibleToUser) continue
        val unsafeReason = getUnsafeClickableTargetReason(snapshot, candidate, pickedNode)
        if (unsafeReason == null) {
            return ClickableTargetAnalysis(
                visualStackNodes = visualStackNodes,
                safeClickableTarget = candidate,
                unsafeClickableCandidate = unsafeClickableCandidate,
            )
        }
        if (unsafeClickableCandidate == null) {
            unsafeClickableCandidate = candidate to unsafeReason
        }
    }
    if (ancestorDiag.safeAncestor != null) {
        return ClickableTargetAnalysis(
            visualStackNodes = visualStackNodes,
            safeClickableTarget = ancestorDiag.safeAncestor,
            unsafeClickableCandidate = unsafeClickableCandidate,
        )
    }
    return ClickableTargetAnalysis(
        visualStackNodes = visualStackNodes,
        safeClickableTarget = null,
        unsafeClickableCandidate = unsafeClickableCandidate,
    )
}

private fun formatClickTargetHint(pickedNode: NormalizedSnapshotNode): ClickTargetHint {
    val pickedText = pickedNode.attr.text?.trim().orEmpty()
    if (pickedText.isNotEmpty()) {
        if (isDynamicCountdownText(pickedText)) {
            val expr = when {
                pickedText.endsWith("跳过") && !pickedText.startsWith("跳过") -> "[text${'$'}=\"跳过\"]"
                Regex("""^skip\b""", RegexOption.IGNORE_CASE).containsMatchIn(pickedText) ->
                    "[text^=\"Skip\"]"
                Regex("""\bskip${'$'}""", RegexOption.IGNORE_CASE).containsMatchIn(pickedText) ->
                    "[text${'$'}=\"skip\"]"
                else -> "[text^=\"跳过\"]"
            }
            return ClickTargetHint(expression = expr, usesDesc = false)
        }
        return ClickTargetHint(
            expression = "[text=${quoteJsonString(pickedText)}]",
            usesDesc = false,
        )
    }
    val pickedDesc = pickedNode.attr.desc?.trim().orEmpty()
    if (pickedDesc.isNotEmpty()) {
        return ClickTargetHint(
            expression = "[desc=${quoteJsonString(pickedDesc)}]",
            usesDesc = true,
        )
    }
    pickedNode.attr.vid?.trim()?.takeIf { it.isNotEmpty() }?.let {
        return ClickTargetHint(expression = "[vid=${quoteJsonString(it)}]", usesDesc = false)
    }
    pickedNode.attr.id?.trim()?.takeIf { it.isNotEmpty() }?.let {
        return ClickTargetHint(expression = "[id=${quoteJsonString(it)}]", usesDesc = false)
    }
    return ClickTargetHint(expression = shortName(pickedNode.attr.name), usesDesc = false)
}

private fun detectSameScreenConflictsAndMasks(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode,
    safeClickableTarget: NormalizedSnapshotNode?,
    visualStackNodes: List<NormalizedSnapshotNode>,
): ConflictReport {
    val excludedIds = buildSet {
        add(pickedNode.id)
        if (safeClickableTarget != null) add(safeClickableTarget.id)
        visualStackNodes.forEach { add(it.id) }
    }
    val probeTargets = buildList {
        add(pickedNode)
        if (safeClickableTarget != null && safeClickableTarget.id != pickedNode.id) {
            add(safeClickableTarget)
        }
    }
    val probes = LinkedHashMap<String, Pair<String, String>>()
    for (target in probeTargets) {
        listOf(
            "text" to target.attr.text,
            "desc" to target.attr.desc,
            "vid" to target.attr.vid,
            "id" to target.attr.id,
        ).forEach { (key, value) ->
            val trimmed = value?.trim().orEmpty()
            if (trimmed.isNotEmpty()) {
                probes.putIfAbsent("$key:$trimmed", key to trimmed)
            }
        }
    }

    val conflictLines = mutableListOf<String>()
    val conflictNodes = LinkedHashMap<Int, NormalizedSnapshotNode>()
    for ((probeKey, pair) in probes) {
        val (key, value) = pair
        val matches = snapshot.nodes.filter { node ->
            node.attr.visibleToUser &&
                node.id !in excludedIds &&
                when (key) {
                    "text" -> node.attr.text?.trim() == value
                    "desc" -> node.attr.desc?.trim() == value
                    "vid" -> node.attr.vid?.trim() == value
                    "id" -> node.attr.id?.trim() == value
                    else -> false
                }
        }
        if (matches.isEmpty()) continue
        matches.take(6).forEach { conflictNodes.putIfAbsent(it.id, it) }
        val briefList = matches.take(4).joinToString("；") { node ->
            val ratio = nodeAreaRatio(snapshot, node) * 100.0
            "#${node.id} ${shortName(node.attr.name)} bounds=${node.attr.left},${node.attr.top},${node.attr.right},${node.attr.bottom} (占比${formatOneDecimal(ratio)}%)"
        }
        conflictLines += "- ⚠️ 同屏属性冲突：[$key=${quoteJsonString(value)}] 在同屏另命中 ${matches.size} 个非目标节点（$briefList）；禁止裸写该属性，必须加祖先/兄弟或弹窗业务文案锚点收窄！"
        @Suppress("UNUSED_VARIABLE")
        val keepProbeKey = probeKey
    }

    val fullscreenMasks = snapshot.nodes.filter { node ->
        if (!node.attr.visibleToUser || node.id in excludedIds) return@filter false
        val ratio = nodeAreaRatio(snapshot, node)
        if (ratio <= FULLSCREEN_MASK_AREA_THRESHOLD) return@filter false
        if (node.attr.clickable) return@filter true
        val signals = "${node.attr.vid.orEmpty()} ${node.attr.id.orEmpty()} ${node.attr.desc.orEmpty()}"
        HOT_AREA_OR_MASK_RE.containsMatchIn(signals)
    }
    val maskLines = fullscreenMasks.take(4).map { node ->
        val ratio = nodeAreaRatio(snapshot, node) * 100.0
        "- ⚠️ 全屏遮罩/热区层：#${node.id} ${shortName(node.attr.name)} clickable=${node.attr.clickable}" +
            node.attr.vid?.let { " vid=$it" }.orEmpty() +
            node.attr.id?.let { " id=$it" }.orEmpty() +
            " bounds=${node.attr.left},${node.attr.top},${node.attr.right},${node.attr.bottom} " +
            "(占屏 ${formatOneDecimal(ratio)}%)；严禁将其作为 @ 抬升或点击目标！"
    }
    return ConflictReport(
        conflictLines = conflictLines,
        maskLines = maskLines,
        conflictNodes = conflictNodes.values.toList(),
        fullscreenMasks = fullscreenMasks,
    )
}

private fun formatTreeExcerpt(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode?,
    conflictNodes: List<NormalizedSnapshotNode>,
    fullscreenMasks: List<NormalizedSnapshotNode>,
    maxKeptNodes: Int = 120,
): List<String> {
    if (snapshot.nodes.size <= maxKeptNodes) {
        return snapshot.nodes.map(::formatIndentedNode)
    }
    if (pickedNode == null) {
        return listOf("节点数量 ${snapshot.nodes.size}，未选择目标，仅展示前 $maxKeptNodes 个节点：") +
            snapshot.nodes.take(maxKeptNodes).map(::formatIndentedNode)
    }
    val keep = LinkedHashSet<Int>()
    fun addChain(node: NormalizedSnapshotNode?) {
        var current = node
        while (current != null && keep.size < maxKeptNodes) {
            keep.add(current.id)
            current = if (current.pid >= 0) snapshot.nodeById[current.pid] else null
        }
    }
    addChain(pickedNode)
    for (id in buildVisualTargetIds(snapshot, pickedNode)) {
        addChain(snapshot.nodeById[id])
    }
    conflictNodes.take(6).forEach(::addChain)
    fullscreenMasks.take(4).forEach(::addChain)

    val parent = if (pickedNode.pid >= 0) snapshot.nodeById[pickedNode.pid] else null
    val grandParent = parent?.let { node -> if (node.pid >= 0) snapshot.nodeById[node.pid] else null }
    val structural = buildList {
        addAll(snapshot.nodes.filter { it.pid == pickedNode.id })
        addAll(
            snapshot.nodes.filter { it.pid == pickedNode.pid && it.id != pickedNode.id }
                .sortedBy { abs(it.attr.index - pickedNode.attr.index) },
        )
        if (parent != null) {
            addAll(
                snapshot.nodes.filter { it.pid == parent.pid && it.id != parent.id }
                    .sortedBy { abs(it.attr.index - parent.attr.index) },
            )
        }
        if (grandParent != null) {
            addAll(
                snapshot.nodes.filter { it.pid == grandParent.pid && it.id != grandParent.id }
                    .sortedBy { abs(it.attr.index - grandParent.attr.index) },
            )
        }
    }
    val structuralLimit = max(keep.size, maxKeptNodes - max(8, maxKeptNodes / 4))
    for (node in structural) {
        if (keep.size >= structuralLimit) break
        keep.add(node.id)
    }

    val targetX = (pickedNode.attr.left + pickedNode.attr.right) / 2.0
    val targetY = (pickedNode.attr.top + pickedNode.attr.bottom) / 2.0
    val ancestorDepths = LinkedHashMap<Int, Int>()
    var cursor: NormalizedSnapshotNode? = pickedNode
    while (cursor != null) {
        ancestorDepths[cursor.id] = cursor.attr.depth
        cursor = if (cursor.pid >= 0) snapshot.nodeById[cursor.pid] else null
    }
    fun lcaDepth(node: NormalizedSnapshotNode): Int {
        var current: NormalizedSnapshotNode? = node
        while (current != null) {
            ancestorDepths[current.id]?.let { return it }
            current = if (current.pid >= 0) snapshot.nodeById[current.pid] else null
        }
        return -1
    }
    val candidates = snapshot.nodes
        .filter { it.id !in keep }
        .filter { node ->
            !node.attr.text.isNullOrBlank() ||
                !node.attr.desc.isNullOrBlank() ||
                Regex("""(?:title|close|cancel|skip|ad|btn|button|dialog|popup|banner|time|count)""", RegexOption.IGNORE_CASE)
                    .containsMatchIn("${node.attr.vid.orEmpty()} ${node.attr.id.orEmpty()}")
        }
        .map { node ->
            val nx = (node.attr.left + node.attr.right) / 2.0
            val ny = (node.attr.top + node.attr.bottom) / 2.0
            Triple(node, lcaDepth(node), hypot(nx - targetX, ny - targetY))
        }
        .sortedWith(compareByDescending<Triple<NormalizedSnapshotNode, Int, Double>> { it.second }
            .thenBy { it.third })
    for ((node, _, _) in candidates) {
        if (keep.size >= maxKeptNodes) break
        val path = mutableListOf<NormalizedSnapshotNode>()
        var current: NormalizedSnapshotNode? = node
        while (current != null && current.id !in keep) {
            path += current
            current = if (current.pid >= 0) snapshot.nodeById[current.pid] else null
        }
        if (keep.size + path.size <= maxKeptNodes) {
            path.forEach { keep.add(it.id) }
        }
    }
    return listOf("节点数量 ${snapshot.nodes.size}，展示目标节点相关子树（含关键文本/组件锚点）：") +
        snapshot.nodes.filter { it.id in keep }.take(maxKeptNodes).map(::formatIndentedNode)
}

private fun collectNonGenericAnchorNodes(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode,
): List<NormalizedSnapshotNode> {
    val targetX = (pickedNode.attr.left + pickedNode.attr.right) / 2.0
    val targetY = (pickedNode.attr.top + pickedNode.attr.bottom) / 2.0
    val ancestorDepths = LinkedHashMap<Int, Int>()
    var cursor: NormalizedSnapshotNode? = pickedNode
    while (cursor != null) {
        ancestorDepths[cursor.id] = cursor.attr.depth
        cursor = if (cursor.pid >= 0) snapshot.nodeById[cursor.pid] else null
    }
    val popupRootId = run {
        var current = if (pickedNode.pid >= 0) snapshot.nodeById[pickedNode.pid] else null
        var highest: Int? = null
        while (current != null) {
            if (nodeAreaRatio(snapshot, current) < FULLSCREEN_MASK_AREA_THRESHOLD && current.attr.depth >= 1) {
                highest = current.id
            }
            current = if (current.pid >= 0) snapshot.nodeById[current.pid] else null
        }
        highest
    }
    fun isDescendant(nodeId: Int, ancestorId: Int): Boolean {
        var current = snapshot.nodeById[nodeId]
        while (current != null) {
            if (current.id == ancestorId) return true
            current = if (current.pid >= 0) snapshot.nodeById[current.pid] else null
        }
        return false
    }
    fun lcaDepth(node: NormalizedSnapshotNode): Int {
        var current: NormalizedSnapshotNode? = node
        while (current != null) {
            ancestorDepths[current.id]?.let { return it }
            current = if (current.pid >= 0) snapshot.nodeById[current.pid] else null
        }
        return -1
    }
    data class AnchorCandidate(
        val node: NormalizedSnapshotNode,
        val raw: String,
        val inSamePopup: Boolean,
        val isBottomNav: Boolean,
        val lcaDepth: Int,
        val distance: Double,
    )
    val candidates = snapshot.nodes.mapNotNull { node ->
        if (node.id == pickedNode.id || !node.attr.visibleToUser) return@mapNotNull null
        val raw = (node.attr.text ?: node.attr.desc ?: "").trim()
        if (raw.length < 2 || raw.length > 40) return@mapNotNull null
        if (raw.all(Char::isDigit)) return@mapNotNull null
        if (raw.lowercase() in GENERIC_DISMISS_LABELS || isDynamicCountdownText(raw)) return@mapNotNull null
        val inSamePopup = popupRootId != null && isDescendant(node.id, popupRootId)
        val isBottomNav = !inSamePopup && snapshot.screenHeight > 0 &&
            node.attr.top >= snapshot.screenHeight * 0.88
        val nx = (node.attr.left + node.attr.right) / 2.0
        val ny = (node.attr.top + node.attr.bottom) / 2.0
        AnchorCandidate(
            node = node,
            raw = raw,
            inSamePopup = inSamePopup,
            isBottomNav = isBottomNav,
            lcaDepth = lcaDepth(node),
            distance = hypot(nx - targetX, ny - targetY),
        )
    }.sortedWith(
        compareByDescending<AnchorCandidate> { it.inSamePopup }
            .thenBy { it.isBottomNav }
            .thenByDescending { it.lcaDepth }
            .thenBy { it.distance },
    )
    val seenText = LinkedHashSet<String>()
    val out = mutableListOf<NormalizedSnapshotNode>()
    for (candidate in candidates) {
        if (!seenText.add(candidate.raw)) continue
        out += candidate.node
        if (out.size >= 6) break
    }
    return out
}

private fun collectContextualAnchorLiterals(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode,
): List<String> {
    val seen = LinkedHashSet<String>()
    val out = mutableListOf<String>()
    for (node in snapshot.nodes) {
        if (node.id == pickedNode.id || !node.attr.visibleToUser) continue
        val text = node.attr.text?.trim().orEmpty()
        val desc = node.attr.desc?.trim().orEmpty()
        for (raw in listOf(text, desc)) {
            if (raw.length !in 2..40) continue
            if (raw.all(Char::isDigit)) continue
            if (raw.lowercase() in GENERIC_DISMISS_LABELS || isDynamicCountdownText(raw)) continue
            if (isSkipLikeText(raw)) continue
            if (seen.add(raw)) out += raw
        }
        if (out.size >= 8) break
    }
    return out
}

private data class StaticRuleEntry(
    val group: AppRuleGroupDraft,
    val groupIndex: Int,
    val rule: RuleDraft,
    val ruleIndex: Int,
    val verification: AiRuleVerification?,
    val matches: List<String>,
    val anyMatches: List<String>,
)

private fun collectStaticRuleEntries(
    candidate: AiRuleCandidate,
    verification: AiCandidateVerification?,
): List<StaticRuleEntry> {
    val out = mutableListOf<StaticRuleEntry>()
    for ((groupIndex, group) in candidate.app.groups.withIndex()) {
        for ((ruleIndex, rule) in group.rules.withIndex()) {
            out += StaticRuleEntry(
                group = group,
                groupIndex = groupIndex,
                rule = rule,
                ruleIndex = ruleIndex,
                verification = verification?.rules?.firstOrNull {
                    it.groupIndex == groupIndex && it.ruleIndex == ruleIndex
                },
                matches = rule.matches,
                anyMatches = rule.anyMatches.orEmpty(),
            )
        }
    }
    return out
}

private fun hasHardcodedPositionAttrs(selector: String): Boolean =
    HARDCODED_POSITION_ATTR_RE.containsMatchIn(selector)

private fun hasDynamicCountdownLiteral(selector: String): Boolean =
    TEXT_DESC_LITERAL_RE.findAll(selector).any { match ->
        val value = match.groupValues.getOrNull(2).orEmpty()
        value.isNotEmpty() && isDynamicCountdownText(value)
    }

private fun isSwipeRule(group: AppRuleGroupDraft, rule: RuleDraft): Boolean =
    group.action == ACTION_MODE_SWIPE ||
        rule.action == ACTION_MODE_SWIPE ||
        group.swipeArg != null ||
        rule.swipeArg != null

private fun validateRuleSwipeArgStatics(swipeArg: GkdSwipeArg): List<String> {
    val errors = mutableListOf<String>()
    if (swipeArg.duration <= 0) {
        errors += "swipeArg.duration 必须是正整数毫秒"
    }
    val positions = listOfNotNull(swipeArg.start, swipeArg.end)
    for (position in positions) {
        for ((key, value) in position.entries()) {
            val raw = when (value) {
                is GkdCoordValue.Text -> value.value
                is GkdCoordValue.Number -> value.value.toString()
            }
            if (raw.contains("^") || raw.contains("**")) {
                errors += "swipeArg.$key 禁止使用幂运算 ^ 或 **"
            }
            if (Regex("""\b(?:min|max|clamp|round|floor|ceil|abs)\s*\(""").containsMatchIn(raw)) {
                errors += "swipeArg.$key 禁止使用函数"
            }
            val numeric = raw.toDoubleOrNull()
            if (numeric != null && abs(numeric) > 1.0) {
                errors += "swipeArg.$key 疑似写死绝对像素常量"
            }
        }
    }
    return errors.distinct()
}

private fun isDangerousCtaNode(node: AiVerifiedNode): Boolean {
    val text = listOfNotNull(node.text, node.desc).joinToString(" ").lowercase()
    if (text.isBlank()) return false
    return DANGEROUS_CTA_WORDS.any { word -> text.contains(word.lowercase()) }
}

private fun isOverlayOrHotAreaNode(
    snapshot: NormalizedSnapshot,
    node: AiVerifiedNode,
): Boolean {
    val width = max(0, node.right - node.left)
    val height = max(0, node.bottom - node.top)
    val screenArea = max(1, snapshot.screenWidth * snapshot.screenHeight).toDouble()
    val ratio = (width.toDouble() * height.toDouble()) / screenArea
    if (ratio > 0.35) return true
    val text = listOfNotNull(node.className, node.text, node.desc).joinToString(" ")
    return HOT_AREA_OR_MASK_RE.containsMatchIn(text)
}

private fun formatNodeDetail(node: NormalizedSnapshotNode): String {
    val width = max(0, node.attr.right - node.attr.left).let { if (it > 0) it else max(0, node.attr.width) }
    val height = max(0, node.attr.bottom - node.attr.top).let { if (it > 0) it else max(0, node.attr.height) }
    return buildJsonObject {
        put("id", node.id)
        put("pid", node.pid)
        put("name", node.attr.name)
        put("text", node.attr.text?.let(::JsonPrimitive) ?: JsonNull)
        put("desc", node.attr.desc?.let(::JsonPrimitive) ?: JsonNull)
        put("idAttr", node.attr.id?.let(::JsonPrimitive) ?: JsonNull)
        put("vid", node.attr.vid?.let(::JsonPrimitive) ?: JsonNull)
        put("clickable", node.attr.clickable)
        put("visibleToUser", node.attr.visibleToUser)
        put(
            "bounds",
            JsonArray(
                listOf(
                    node.attr.left,
                    node.attr.top,
                    node.attr.right,
                    node.attr.bottom,
                ).map(::JsonPrimitive),
            ),
        )
        put("width", width)
        put("height", height)
        put("childCount", node.attr.childCount)
        put("index", node.attr.index)
        put("depth", node.attr.depth)
    }.toString()
}

private fun formatNodeLine(node: NormalizedSnapshotNode): String {
    val width = max(0, node.attr.right - node.attr.left).let { if (it > 0) it else max(0, node.attr.width) }
    val height = max(0, node.attr.bottom - node.attr.top).let { if (it > 0) it else max(0, node.attr.height) }
    val parts = listOfNotNull(
        "#${node.id}",
        shortName(node.attr.name),
        if (node.attr.clickable) "clickable" else null,
        if (node.attr.visibleToUser) null else "hidden",
        "d=${node.attr.depth}",
        "p=#${node.pid}",
        "idx=${node.attr.index}",
        "${width}x${height}",
        node.attr.vid?.let { "vid=$it" },
        node.attr.id?.let { "id=$it" },
        node.attr.text?.let { "text=${quoteJsonString(it)}" },
        node.attr.desc?.let { "desc=${quoteJsonString(it)}" },
        "bounds=${node.attr.left},${node.attr.top},${node.attr.right},${node.attr.bottom}",
    )
    return parts.joinToString(" ")
}

private fun formatIndentedNode(node: NormalizedSnapshotNode): String =
    "  ".repeat(max(0, node.attr.depth)) + formatNodeLine(node)

private fun formatFewShotExamples(examples: List<FewShotHit>): List<String> {
    val lines = mutableListOf<String>()
    examples.forEachIndexed { index, hit ->
        val record = hit.record
        lines += "案例 ${index + 1}（相似度 ${formatTwoDecimals(hit.score)}，来自 ${record.appName}，形态 ${record.selectorShape.kind}）："
        lines += "  目标：${describeFewShotTarget(record.target)}"
        val siblings = record.context.siblings.take(3).map(::describeFewShotNode)
        if (siblings.isNotEmpty()) {
            lines += "  上下文：${siblings.joinToString("；")}"
        }
        lines += "  答案：${record.selector}"
        if (record.position != null) {
            lines += "  动作：action: ${quoteJsonString(record.action ?: "clickCenter")}, position: ${rulePositionToJsonText(record.position)}"
        }
    }
    return lines
}

private fun describeFewShotTarget(target: com.gkdrulebuilder.android.domain.ai.FewShotTarget): String =
    buildList {
        add(shortName(target.name))
        target.vid?.let { add("vid=\"$it\"") }
        target.text?.let { add("text=\"$it\"") }
        target.desc?.let { add("desc=\"$it\"") }
        add(if (target.clickable) "clickable=true" else "clickable=false")
        target.childCount?.let { add("childCount=$it") }
    }.joinToString(" ")

private fun describeFewShotNode(node: com.gkdrulebuilder.android.domain.ai.FewShotNodeBrief): String =
    buildList {
        add(shortName(node.name))
        node.vid?.let { add("vid=\"$it\"") }
        node.text?.let { add("text=\"$it\"") }
        node.desc?.let { add("desc=\"$it\"") }
        add(if (node.clickable) "clickable=true" else "clickable=false")
    }.joinToString(" ")

private fun nodeAreaRatio(snapshot: NormalizedSnapshot, node: NormalizedSnapshotNode): Double {
    val screenArea = max(1, snapshot.screenWidth * snapshot.screenHeight).toDouble()
    val width = max(0, node.attr.right - node.attr.left).let { if (it > 0) it else max(0, node.attr.width) }
    val height = max(0, node.attr.bottom - node.attr.top).let { if (it > 0) it else max(0, node.attr.height) }
    return (width.toDouble() * height.toDouble()) / screenArea
}

private fun shortName(name: String): String = name.substringAfterLast('.')

private fun quoteJsonString(value: String): String = JsonPrimitive(value).toString()

private fun formatOneDecimal(value: Double): String =
    java.util.Locale.US.let { locale -> String.format(locale, "%.1f", value) }

private fun formatTwoDecimals(value: Double): String =
    java.util.Locale.US.let { locale -> String.format(locale, "%.2f", value) }

private fun ruleSwipeArgToJsonText(swipeArg: GkdSwipeArg): String = buildJsonObject {
    put("start", rulePositionToJson(swipeArg.start))
    swipeArg.end?.let { put("end", rulePositionToJson(it)) }
    put("duration", swipeArg.duration)
}.toString()

private fun rulePositionToJson(position: GkdPosition): kotlinx.serialization.json.JsonObject =
    buildJsonObject {
        position.entries().forEach { (key, value) ->
            put(
                key,
                when (value) {
                    is GkdCoordValue.Text -> JsonPrimitive(value.value)
                    is GkdCoordValue.Number -> JsonPrimitive(value.value)
                },
            )
        }
    }

private fun rulePositionToJsonText(position: GkdPosition): String =
    rulePositionToJson(position).toString()

private fun swipePositionToJsonText(position: GkdPosition): String =
    rulePositionToJson(position).toString()

private fun StringOrList?.asList(): List<String> = when (this) {
    null -> emptyList()
    is StringOrList.Single -> listOf(value)
    is StringOrList.Multiple -> values
}

@Suppress("unused")
private fun GkdPosition.toDebugText(): String = entries().joinToString(", ") { (key, value) ->
    val raw = when (value) {
        is GkdCoordValue.Text -> value.value
        is GkdCoordValue.Number -> value.value.toString()
    }
    "$key=$raw"
}
