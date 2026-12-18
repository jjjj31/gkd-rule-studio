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
 * 按模式返回输出契约：点击模式保持原契约不变（零多余 token）；
 * 滑动模式在基础字段契约后追加滑动专属契约。
 */
export function getAiRuleOutputContract(
  options?: { includeSwipe?: boolean },
): string {
  if (options?.includeSwipe === true) {
    return `${AI_RULE_OUTPUT_CONTRACT}\n\n${AI_SWIPE_RULE_CONTRACT}`;
  }
  return AI_RULE_OUTPUT_CONTRACT;
}

/**
 * 按模式返回示例：点击模式保持原示例不变；滑动模式追加两条标准滑动候选示例。
 */
export function getAiRuleOutputExample(
  options?: { includeSwipe?: boolean },
): string {
  if (options?.includeSwipe === true) {
    return `${AI_RULE_OUTPUT_EXAMPLE}\n\n${AI_SWIPE_RULE_EXAMPLE}`;
  }
  return AI_RULE_OUTPUT_EXAMPLE;
}
