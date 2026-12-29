/** 内置 AI 和外部 AI 共用的 GKD 输出契约，避免两套 prompt 漂移。 */

export const AI_RULE_OUTPUT_CONTRACT = [
  "字段类型硬约束（违反任何一条都视为非法输出）：",
  "- app.id 必须是非空字符串，且等于上下文给出的 appId。",
  "- app.groups 必须是非空数组；groups[].key 必须是整数，name 必须是非空字符串，rules 必须是非空数组。",
  "- rules[].matches、anyMatches、excludeMatches、excludeAllMatches 必须是选择器字符串数组，不能是对象、布尔值或数字。",
  "- activityIds 和 excludeActivityIds 必须是字符串或字符串数组。",
  "- fastQuery、enable、matchRoot 必须是布尔值 true/false。matchRoot 不是选择器，不能写 'content_container' 这类字符串。",
  "- fastQuery: true 严苛适用条件：仅当规则中每条 selector 最右侧匹配单元都包含精确 id=\"...\" / vid=\"...\" 或非正则 text（= / ^= / $= / *=），且 id/vid/text 必须位于最右侧节点首个独立 [...] 中，不与其它属性用 && 混写（如 [vid=\"x\"][clickable=true] 支持，但 [clickable=true][vid=\"x\"] 和 [vid=\"x\" && clickable=true] 均不支持 fastQuery），且目标不在 WebView 内时才允许开启 fastQuery: true；纯 desc、纯类名/宽高结构、正则 ~=，或最右侧节点无 id/vid/text（如 [text=\"广告\"] + @ImageView、FrameLayout > @ImageView[width<120]）必须省略 fastQuery 或设为 false。",
  "- action 只能是 click、clickNode、clickCenter、longClick、longClickNode、longClickCenter、back、swipe、none。",
  "- resetMatch 只能是 app、activity 或 match。",
  "- actionDelay、actionCd、forcedTime、matchTime、actionMaximum 均为非负整数（其中 actionMaximum >= 1）。",
  "- 不要新增或拼错字段名；字段名和值类型必须与下面示例一致。",
  "- 所有 selector 只能出现在 matches/anyMatches/excludeMatches/excludeAllMatches 的字符串元素中，并且必须是合法 GKD selector。",
].join("\n");

export const AI_RULE_OUTPUT_EXAMPLE = `{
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
}`;

/**
 * GKD v1.13+ 滑动规则专属输出契约（仅在滑动模式注入，点击模式完全不携带，保证零污染）。
 * 与 AI_RULE_OUTPUT_CONTRACT 叠加使用：字段类型硬约束仍以 AI_RULE_OUTPUT_CONTRACT 为准。
 */
export const AI_SWIPE_RULE_CONTRACT = [
  "GKD v1.13+ 滑动规则硬约束（违反任何一条都会导致整组规则编译失败或狂滑，视为无效输出）：",
  '- 滑动规则必须显式写 action: "swipe"，且严禁同时写 position 坐标（两者互斥）。',
  "- 必须提供 swipeArg: { start, end, duration }：duration 必须是正整数毫秒（翻页建议 180~350ms，卡片侧滑建议 120~250ms），禁止 0、负数、小数。",
  "- swipeArg.start 与 swipeArg.end 必须是合法 Position 对象：横轴（left/right/x）与纵轴（top/bottom/y）各至少填 1 个；严禁输出任何 null 键，未使用的键必须直接省略。",
  "- 坐标表达式仅允许 GKD v1.13+ 的 9 个变量（left/top/right/bottom/width/height/screenWidth/screenHeight/random）+ 四则运算 + - * / % + 圆括号 + 单前缀 +/-。",
  "- 严禁使用幂运算 ^ / **、任何函数（min/max/clamp/round 等）、.5 / 2. 这类残缺小数、隐式乘法（如 2width），以及写死的绝对像素常量（跨分辨率会偏离）。",
  "- 按屏幕滑动用 x/y 配 screenWidth/screenHeight 的比例表达式（如 x: 'screenWidth * 0.5'）；按节点滑动用 left/top 配 width/height 的比例表达式（如 left: 'width * 0.2'）。",
  "- 滑动触发节点只用于识别何时触发，不需要 clickable=true；不要为了可点击强行用 @ 抬升至外层容器，也不要把动作改写为 clickCenter。",
  "- 选择器必须带 [visibleToUser=true]，规避 ViewPager 离屏缓存节点反复狂滑；并合理设置防连滑参数（如信息流 actionDelay: 200 + actionCd: 1200 且不设 actionMaximum: 1）。",
].join("\n");

/**
 * 两个符合 validateAppRuleDraft(..., { strict: true }) 的标准滑动候选示例：
 * 一个「短视频按屏幕中轴上滑」，一个「广告卡片按节点横向右滑」。
 */
export const AI_SWIPE_RULE_EXAMPLE = `{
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
}`;

/**
 * GKD v1.13+ 点击偏移规则专属输出契约（仅在点击偏移模式注入，普通点击与滑动模式完全不携带，保证零污染）。
 * 与 AI_RULE_OUTPUT_CONTRACT 叠加使用：字段类型硬约束仍以 AI_RULE_OUTPUT_CONTRACT 为准。
 */
export const AI_POSITION_RULE_CONTRACT = [
  "GKD v1.13+ 点击偏移规则硬约束（违反任何一条都会导致规则静默失效或编译失败，视为无效输出）：",
  '- 必须在规则级（rules[i]）显式写 action: "clickCenter"（存量长按保持 "longClickCenter"），严禁省略 action 或写成 click/clickNode/longClick/longClickNode/back/none/swipe（否则在可点击锚点上会静默忽略 position 或直接失效）。',
  "- 严禁把 action 或 position 写到规则组级（groups[i]）：GKD v1.13.2 会静默丢弃规则组级 action/position/swipeArg，必须全部落到规则级 rules[i]。",
  "- 必须提供规则级 position 对象：横轴（left/right/x）与纵轴（top/bottom/y）各至少填 1 个；严禁输出任何 null 键（未使用的键直接省略）；与 swipeArg 严格互斥，严禁同时携带 position 与 swipeArg。",
  "- 坐标表达式仅允许 GKD v1.13+ 的 9 个变量（left/top/right/bottom/width/height/screenWidth/screenHeight/random）+ 四则运算 + - * / % + 圆括号 + 单前缀 +/-。",
  "- 严禁使用幂运算 ^ / **、任何函数（min/max/clamp/round 等）、.5 / 2. 这类残缺小数、隐式乘法（如 2width），以及写死的绝对像素常量（注意：选择器内仍禁止 [left=...]/[top=...] 像素过滤，偏移坐标写在规则级 position 中用相对比例表达）。",
  "- 跨分辨率写法：拉伸型竖向容器（高占比 >= 65% 或高宽比 >= 1.4）贴顶/贴底边缘点击（含外沿）纵轴乘 width（如 width * k）抗全面屏比例拉伸；弹窗卡片、横条、按钮或容器垂直中段纵轴乘 height（如 height * k）；点击锚点边界外的悬浮关闭按钮时允许近边负系数（如 right: '-width * 0.0563', top: '-height * 0.0571'），只要最终落点在屏幕物理边界内即合法。",
  "- 选择器必须带 [visibleToUser=true] 防离屏或底层残留节点盲点；锚点节点只用于识别弹窗特征并作为坐标参考系，不需要 clickable=true，严禁为了可点击强行用 @ 抬升到改变边界的外层容器。",
  "- 允许改选同弹窗内更稳的锚点节点（如弹窗卡片容器或内部稳定业务文案节点替代裸全屏 ViewGroup），并按新锚点边界重算相对 position，只要实算落点精准命中用户期望落点像素 (px, py) 附近即可。",
].join("\n");

/**
 * 两个符合 validateAppRuleDraft(..., { strict: true, validateSelectors: true }) 的标准点击偏移候选示例：
 * 一个「弹窗卡片右上角微外偏移 ×」，一个「拉伸竖向容器贴顶边缘 width * k 偏移」。
 */
export const AI_POSITION_RULE_EXAMPLE = `{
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
}`;

/**
 * 按模式返回输出契约：普通点击模式保持原契约不变（零多余 token）；
 * 滑动/点击偏移模式分别按需在基础字段契约后追加对应专属契约。
 */
export function getAiRuleOutputContract(
  options?: { includeSwipe?: boolean; includePosition?: boolean },
): string {
  const parts: string[] = [AI_RULE_OUTPUT_CONTRACT];
  if (options?.includeSwipe === true) {
    parts.push(AI_SWIPE_RULE_CONTRACT);
  }
  if (options?.includePosition === true) {
    parts.push(AI_POSITION_RULE_CONTRACT);
  }
  return parts.join("\n\n");
}

/**
 * 按模式返回示例：普通点击模式保持原示例不变；
 * 滑动/点击偏移模式分别按需追加标准候选示例。
 */
export function getAiRuleOutputExample(
  options?: { includeSwipe?: boolean; includePosition?: boolean },
): string {
  const parts: string[] = [AI_RULE_OUTPUT_EXAMPLE];
  if (options?.includeSwipe === true) {
    parts.push(AI_SWIPE_RULE_EXAMPLE);
  }
  if (options?.includePosition === true) {
    parts.push(AI_POSITION_RULE_EXAMPLE);
  }
  return parts.join("\n\n");
}
