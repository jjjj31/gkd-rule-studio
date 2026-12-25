---
status: accepted
---

# 点击偏移分层模型、智能跨分辨率坐标与严格动作契约

为在完成 Kotlin/Compose 原生重构后将「点击偏移（`position`）」建设为 Android 版 GKD Rule Studio 的一等能力，同时保持双端领域契约一致并规避 GKD `v1.13.2` 的动作截胡与跨长宽比漂移坑，我们决定：领域逻辑沿 `contracts/` 黄金样例保持 TypeScript 与 Kotlin 双端 100% 对齐，新交互 UI 仅在 Android 原生 Kotlin/Compose 落地（WebView 仅维持数据兼容/透传）；编辑态草稿（`RuleSettings.positionDraft`，含 `enabled`、`anchor: "node" | "screen" | "custom"` 与 `position`）与产物态（规则级 `RuleDraft.position` / `RuleActionPlan.position`）分层承载；所有生成的点击偏移规则仅落规则级、显式输出 `action: "clickCenter"`（存量长按保持 `"longClickCenter"`）且与 `swipeArg` 互斥；「按节点偏移」采用确定性**智能场景化公式**（四边自动取最近边 `left/right` × `top/bottom`，拉伸型竖向容器贴顶/底缘时纵轴乘 `width`，其余乘 `height`，比例最多 4 位小数去尾零且不吸附），并在切基准或换锚点时锁定当前屏幕落点像素坐标反算等效表达式；同步修正双端校验器误允规则组级 `action`/`position`/`swipeArg` 继承与漏拦无效 `action + position` 组合的历史偏差，并收敛 Kotlin 端重复定义的 `GkdPosition`。

## Considered Options

- **新 UI 同时在原生 Compose 与 WebView 两套前端实现（或仅改 Kotlin 不再维护 `contracts/`）**：前者会为过渡期 WebView 壳重复维护一套复杂画布与放大镜精调代码，后者会撕裂 `contracts/` 跨端黄金样例与离线基准回归链路。
- **按节点偏移一律生成正向 `left: "width * a", top: "height * b"`（或沿用滑动规则的 2 位小数）**：虽然写法最简单，但 2 位小数在 2400px 屏高下最大有 ±12px 舍入误差易点偏小关闭钮；更重要的是，社区全量统计显示 76.5% 的 `position` 规则纵轴使用 `width * k`——在 16:9 与 21:9 全面屏间切换时，全屏拉伸容器的顶/底部按钮按 `height * k` 会明显漂移，底部按钮不锚定 `bottom` 也会直接失准。
- **把公式风格（宽高比例 / 贴边等比 / 屏幕比例）做成主 UI 三选一**：对不了解 Android `dp` 缩放与屏占比差异的普通用户增加了理解门槛；改为默认自动按确定性规则生成，高级编辑区仍保留完全自由的 `custom` 表达式入口。
- **产物省略 `action`（沿用社区手写习惯）**：虽在自动匹配时默认走 `clickCenter`，但在 `POST /api/execSelector` 单步试跑下会默认走 `none` 什么都不点；若用户或 AI 误填成 `action: "click"`，遇到可点击锚点容器更会直接走节点点击而静默忽略 `position`。
- **继续保留校验器中的规则组级 `action`/`position`/`swipeArg` 继承假设**：经 GKD `v1.13.2` 源码证实，`RawSubscriptionParser` 根本不读取组级这三个字段（写了会静默丢弃），继续放行只会制造假通过的坏规则。

## Consequences

- **领域术语统一**：[CONTEXT.md](../../CONTEXT.md) 已新增「**锚点节点（Anchor Node）**」「**偏移落点（Click Position）**」，并将「**坐标基准（Coordinate Anchor）**」泛化为滑动轨迹与点击偏移共用的「按节点 / 按屏幕」两档参考系。
- **确定性智能坐标换算契约（TS / Kotlin 黄金样例共用）**：
  - 点击偏移默认基准为「按节点偏移（`node`）」（与滑动规则默认按屏幕相反，避开分屏/小窗下 `x`/`y` 偏移风险）。
  - 节点偏移自动选边规则：横轴 `px <= left + width / 2` 取 `left`、否则取 `right`；纵轴 `py <= top + height / 2` 取 `top`、否则取 `bottom`；落点位于锚点外部时对应近边系数自然为负（如 `right: "-width * 0.0557"`、`top: "-height * 0.0569"`）。
  - 纵轴比例变量判定：当锚点为拉伸型竖向容器（`height >= screenHeight * 0.65` 或 `width > 0 && height / width >= 1.4`）且落点处于顶/底缘区（距最近上下边 ≤ `0.35 * height`，含节点外沿）时使用 `width * k`；其余场景（弹窗卡片、横条、文字节点或容器垂直中段）使用 `height * k`。
  - 系数统一保留最多 4 位小数并去除尾零（如 `0.5`、`0.1352`），不做隐式中心吸附；按屏幕模式使用 `x: "screenWidth * k"`、`y: "screenHeight * k"`。
  - 手动切换坐标基准或更换锚点节点时，锁定当前画布落点像素 `(px, py)` 反算新表达式保持准星不跳变；若锚点宽或高为 `0`（除零退化节点），禁止生成该轴按节点比例并给出字段级错误拦截。
- **分层数据模型与代码收敛**：
  - `RuleSettings.positionDraft` 与规则级 `RuleDraft.position` / `RuleActionPlan.position` 分离，关闭偏移或切去滑动模式时草稿保留不丢；产物严格剥离 `undefined`/`null` 键且只落规则级。
  - Kotlin 端将目前重复定义的 `domain.rules.GkdPosition` 与 `domain.swipe.GkdPosition`（及 `GkdCoordValue`）收敛为共享坐标基础类型，与 TS 端坐标求值/表达式引擎保持单一契约源。
- **双端严格校验升级**：
  - TS 与 Kotlin `GkdRuleValidation` 同步在 `strict` 模式下拒绝规则组级 `action`/`position`/`swipeArg`（非 `strict` 导入存量外部订阅时标记兼容提示并支持在编辑期迁移至规则级）。
  - `strict` 模式下，规则携带 `position` 时仅允许 `action` 为 `"clickCenter"`、`"longClickCenter"` 或省略，拦截 `click` / `clickNode` / `longClick` / `longClickNode` / `back` / `none` / `swipe` 与 `position` 的静默失效组合；同时继续要求 `position` 与 `swipeArg` 严格互斥。
