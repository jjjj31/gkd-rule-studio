# Android 版 GKD Rule Studio 滑动规则（`action: "swipe"`）产品设计规格

- **日期**：2026-12-16
- **适用范围**：Android 版 GKD Rule Studio（`src/`、`android/`、`index.html` 及配套测试与文档），满足 Chromium 74 WebView 基线（[ADR-0003](../adr/0003-minimum-webview-chrome87-baseline.md)）；**不改动** `site/`、根目录 `admin/`、`server/feedback/`。
- **目标 GKD 基线**：`GKD >= 1.13.0`（与现有 `MIN_SUPPORTED_GKD_VERSION` 一致；正式版 / Beta / Debug 滑动能力无渠道差异）。
- **权威上游依据**：
  - 规划地图：[Android 版 GKD Rule Studio 滑动规则一等能力规划地图](../tickets/swipe-rule-support/README.md)
  - 领域术语：[CONTEXT.md](../../CONTEXT.md#L77-L88)
  - 架构决策：[ADR-0005：滑动规则分层模型与 GKD v1.13+ 严格坐标契约](../adr/0005-swipe-rule-model-and-v113-coordinate-contract.md)
  - 一手调研：[GKD 官方与社区滑动规则规范调研](../research/gkd-swipe-spec-and-community-2026-12-15.md)、[代码库滑动规则扩展点与假设冲突盘点](../research/gkd-swipe-codebase-audit-2026-12-15.md)
  - 交互原型存档：[swipe-interaction-prototype-2026-12-16.html](../research/swipe-interaction-prototype-2026-12-16.html)

---

## 1. 背景与目标

GKD 1.12+ 原生支持滑动动作（`action: "swipe"` + `swipeArg`），在 1.13+ 补齐了可中断分段滑动与编译期坐标校验。当前 GKD Rule Studio 的校验与下发层仅弱兼容 `swipe` 枚举，整个“快照 → 选点 → 候选 → 验证 → AI 辅助 → 流程装配 → 测试导出”工作流仍隐含“规则 = 点击”的假设。

本规格定义将**滑动规则**建设为 Android 版 GKD Rule Studio **一等能力**的完整产品与工程边界：

- **范围内**：
  1. **认特征滑屏（按屏幕滑动）**：识别页面特征**触发节点**（如短视频「广告」标、短剧「上滑继续」提示），按整屏比例划走。
  2. **认节点滑节点（按节点滑动）**：识别目标**触发节点**，在该节点自身边界内相对滑动（如列表广告卡片/系统通知侧滑关闭、底部条下拉收起）。
  3. **多步流程（Flow）混排**：在现有「流程」中支持点击**步骤**与滑动**步骤**任意混排并通过 `preKeys` 衔接。
  4. **全链路闭环**：快捷方向预设 + 截图拖拽双轨交互、实时轨迹预览、GKD `v1.13+` 严格校验与前端求值、本地生成与防狂滑护栏、内置/外部 AI 生成与多轮失败反馈、多快照跨分辨率验界、存量规则回显与测试/导出交付。
- **范围外（明确不做）**：
  - 验证码/拼图缺口滑块识别与动态距离计算；
  - 无界面特征节点的纯定时盲滑；
  - 曲线手势、多指手势与多段折线滑动（GKD 仅支持单指两点线性滑动）；
  - 自定义点击坐标（`position`）独立能力规划（仅保持只读透传与校验兼容）；
  - 非 Android 主应用目录改动（`site/`、`admin/`、`server/feedback/`）。

---

## 2. 领域术语与分层数据模型

沿用并新增以下已固化至 [CONTEXT.md](../../CONTEXT.md#L77-L88) 的标准词汇：

- **触发节点（Trigger Node）**：滑动规则中由**选点**确定、供 `matches` 识别页面特征并触发滑动的**节点**；不需要可点击，也不一定是手指开始滑动的位置。
- **滑动轨迹（Swipe Trajectory）**：单指线性手势，由起点、终点与持续时长构成，序列化后对应 GKD `swipeArg`。
- **坐标基准（Coordinate Anchor）**：轨迹起终点的参考系，主界面分两档——**按屏幕滑动**（`x/y` + `screenWidth/screenHeight`）与**按节点滑动**（`left/top` + `width/height`）；底层同时兼容 `custom`（外部导入或 AI 生成的跨轴混搭/复杂表达式）。

### 2.1 编辑草稿态与产物态分层（ADR-0005）

| 层级 | 承载结构 | 设计契约 |
|---|---|---|
| **GKD 产物态** | `RuleDraft.swipeArg?: GkdSwipeArg`<br>`RuleActionPlan.swipeArg?: GkdSwipeArg`<br>（类型上兼容只读 `position?: GkdPosition`） | 本工具生成的所有滑动规则始终**仅落规则级**（不提升到规则组级，保障 Flow 混排无污染）；强制显式输出 `action: "swipe"`、不混带 `position`、必带 `start` / `end` 与正整数 `duration`、**严禁输出任何 `null` 键**。 |
| **编辑草稿态** | `RuleSettings.swipeDraft?: SwipeDraftConfig`<br>（`FlowRuleStep` 通过各自 `ruleSettings` 独立承载） | 记录 `anchor: "screen" | "node" | "custom"`、起终点与 `duration`、以及高级表单中用户正在编辑的原文。切换至非滑动动作时保留草稿不丢失，但装配产物时绝不输出 `swipeArg`；输入非法表达式时保留输入框内容并在字段旁提示修正，只阻断生成/测试，不清空输入。 |

### 2.2 跨分辨率坐标表达式生成规则

1. **标准输出格式（绝不默认生成写死绝对像素常量）**：
   - **按屏幕滑动**：`x: "screenWidth * 0.xx"`、`y: "screenHeight * 0.xx"`（两位小数比例）。
   - **按节点滑动**：`left: "width * 0.xx"`、`top: "height * 0.xx"`（统一从节点左上角正向算比例，规避 `right`/`bottom` 反向扣减心智负担）。
2. **默认基准与切换规则**：
   - 切入滑动默认「**按屏幕滑动**」（避免选中小「广告」标签时滑不出距离）；选到卡片/横幅侧滑预设时自动切「**按节点滑动**」。
   - 用户手动切换基准时，按当前快照尺寸与触发节点边界反算等效比例，保持截图中箭头视觉位置尽量不跳变（若起终点落在触发节点外则给轻量提示）；重新点击方向预设按钮时按当前基准重置为安全轨迹。
   - 遇到跨轴混搭（如 `x + top`）或复杂表达式时标为 `custom` 照常校验并画箭头，仅在用户主动拖动圆点微调时覆盖转为当前基准的标准比例表达式。

---

## 3. GKD v1.13+ 坐标求值引擎、校验器与交付通道

### 3.1 单一前端纯四则表达式解析/求值器

前端自建无 `eval` / 无 `new Function`、兼容 Chromium 74 的轻量 `v1.13+` 表达式解析与求值模块，同时服务 **静态校验、AI 幻觉拦截、截图箭头渲染、多快照跨分辨率越界检查**：

- **白名单变量（9 个，严格区分大小写）**：`left`、`top`、`right`、`bottom`、`width`、`height`、`screenWidth`、`screenHeight`、`random`（单表达式内同采样）。
- **允许语法**：整数、完整小数（如 `0.5`）、科学计数法、二元 `+ - * / %`、单前缀 `+`/`-`、圆括号 `(...)`、ASCII 空白。
- **编译期明确拒绝**：幂运算 `^` / `**`（注意：官方旧版 `gkd-api` JSDoc 残留的 `^` 示例在 `v1.13+` 会导致整组报废）、一切函数调用（`min`/`max`/`clamp`/`round` 等）、`.5` / `2.`、隐式乘法（`2width`）、连续前缀符号（`--2`）、数学常量（`pi`/`e`/`NaN`/`Infinity`）。

### 3.2 内外有别的严格校验边界（修复 `gkdRuleValidation.ts`）

- **本工具生成、用户编辑与 AI 候选（`strict: true` 穿透 `swipeArg` 与 `position` 子键）**：
  - `action === "swipe"` 时强制存在 `swipeArg` 且不混带 `position`；非滑动动作带 `swipeArg` 报错拦截。
  - `swipeArg.duration` 必须为**必填正整数**（`> 0`）。
  - `swipeArg.start` 与 `swipeArg.end` 均必填，且不得序列化任何 `null` 键；每个 `Position` 必须横轴（`left`/`right`/`x`）与纵轴（`top`/`bottom`/`y`）各至少填一个，且所有已填字段（含被同轴高优先级 `left > right > x`、`top > bottom > y` 遮盖的字段）均通过 `v1.13+` 表达式编译校验。
  - 拦截 AI 幻觉子键（如 `startX`、`endY`、`from`、`to`）。
- **外部订阅规则库导入（兼容存量合法规则）**：
  - 允许组级继承 `action`/`swipeArg`（将三字段补入 `GROUP_FIELDS`）及合法省略 `end`（GKD 支持的自定义时长原地按压）。
  - 对在 GKD `v1.13+` 必报错的写法（`null` 键、`end: null`、`duration <= 0` 或缺失、缺单轴、旧版 `^` / 函数表达式）直接报出明确兼容错误。

### 3.3 下发与交付通道

- 内存测试与写入本地订阅继续**仅使用** `/api/updateSubscription` 与 `/api/appendRules`；**不接入** `/api/execSelector`（规避其 `JsonUtils.keepingNulls` 必须补 6 个 `null` 键及省略 `action` 默认走 `none` 的相反契约）。
- 滑动规则在正式版复制与 Debug 直测面板附轻量提示：需 GKD `1.13+`，建议在 GKD 设置中开启「**轨迹提示**」便于真机一眼核对轨迹位置与时长。

---

## 4. 工作区交互与截图画布规范（改进版变体 A）

基于交互原型对比与实测（[原型存档](../research/swipe-interaction-prototype-2026-12-16.html)），定稿采用 **改进版变体 A**：

1. **顶部分段入口与未选特征引导**：
   - 在截图画布顶栏放置轻量分段切换 `[点击 | 滑动]`，默认「点击」对高频点击主路径零侵入。
   - **未选特征空态**：切到「滑动」且尚未选定**触发节点**时，**先不画轨迹箭头**；在画布下方轨迹条明示第 1 步引导：「请先在截图上点选需要识别的触发节点（如「广告」标签），选完后自动展开滑动方向与轨迹微调」。
   - **已选特征同屏双轨**：选定触发节点后，轨迹条第一行固定展示当前触发特征状态（如 `触发特征：[text="广告"] · 点截图其他位置可重选`），下方紧跟快捷方向预设（`↑ 上滑 / ↓ 下滑 / ← 左滑 / → 右滑`）与「按屏幕 / 按节点」坐标基准分段切换。
2. **截图双轨叠加层与触控冲突隔离**：
   - 空白区与节点区域照常通过 `dragMagnifier` 选点（更新触发节点时，「按屏幕滑动」保持原轨迹不动，「按节点滑动」按新触发节点边界更新轨迹）。
   - 轨迹连接线与箭头置于 `imageBox` 内的 `<svg>` 叠加层（`pointer-events: none`）；绿「起」/橙「终」圆点手柄热区 ≥ `44×44px`（视觉圆点可略小），独立设置 `pointer-events: auto`、`touch-action: none`、独立 `setPointerCapture` 与 `stopPropagation()`，从被按圆点自身坐标开始移动：
     - 彻底隔离 `ScreenshotCanvas.tsx` 外层容器的放大镜接管；
     - 不消费、不受限于 2 秒空闲滚动冷却（`nextTouchIsScrollRef`）；
     - 桌面 `click` 模式下阻止手柄松手 `click` 冒泡，避免误重选点；
     - 复刻 8 秒看门狗与 `window` 级 `pointerup`/`pointercancel`/`blur`/`visibilitychange` 防卡死释放机制。
   - 拖动起终点圆点或起终点落入系统边缘手势区（左右 10%、顶底 8%）时，在画布四周动态点亮淡红警示带并显示轻量风险提示。
3. **画布图例与高级参数收纳**：
   - 滑动模式下画布底栏图例将「命中」动态改标为「触发节点」，并追加「起点 / 终点（含时长 ms）」。
   - `duration` 与 4 项坐标表达式默认折叠在轨迹条底部的「高级设置」展开区；非法输入保留原文并在字段旁报错。

---

## 5. 本地候选生成、预设场景与防误滑护栏

### 5.1 触发节点生成与点击偏向豁免

- **策略调整（`selectorStrategies.ts` / `regionCandidates.ts`）**：滑动模式下优先精确命中用户选中的**触发节点**本身，屏蔽 `clickableAncestorFallback` 等强抬升可点击祖先的策略，不让同框可点击节点压过用户选中的特征标签；所有本地滑动候选默认附加 **`[visibleToUser=true]`**，规避 `ViewPager` 离屏缓存节点反复狂滑（GKD Issue `#1329`）。
- **动作计划与风险评分豁免（`actionPlan.ts` / `riskScoring.ts`）**：
  - 豁免 `clickable=false` 的 `-12` / `-22` 降权与 `clickCenter` 改写/提示污染；
  - 豁免广告热区（`-90`）与「下载/福利」等危险 CTA 词（`-60` / `-90`）的点击误触重罚；
  - 大容器面积惩罚按坐标基准区分：**按节点滑动**允许卡片/列表项容器，仅在**按屏幕滑动**且选中无具体文本/ID 的泛化整屏容器时保留误触警示；
  - 完整保留「唯一命中」「精确 `id`/`vid`/文本 + 上下文」「防动态倒计时」等跨版本稳定性打分；装配时确保 `findWebViewActionCandidate` 不会用 `adContainerSkipFallback` 覆盖滑动主候选。

### 5.2 开箱即用的 3 套滑动场景预设（`ruleSettings.ts`）

「运行场景」下拉列表随顶部 `[点击 | 滑动]` 模式自动分组过滤，切回另一模式时自动记忆并恢复上次选中的场景；自定义场景同步支持保存滑动参数。

| 预设场景 | 坐标基准与默认轨迹 | 默认时长 | 防狂滑运行参数 |
|---|---|---|---|
| **短视频/信息流自动划走（默认）** | 按屏幕 · 上滑（`x: screenWidth * 0.5`, `y: screenHeight * 0.72 → 0.28`） | `280ms` | 锁定当前 `activityIds`、`actionDelay: 200`、`actionCd: 1200`、**不设** `actionMaximum` / `matchTime` |
| **卡片/横幅侧滑关闭** | 按节点 · 右滑（`left: width * 0.18 → 0.82`, `top: height * 0.5`，可一键改左/下滑） | `200ms` | 锁定当前 `activityIds`、`actionDelay: 300`、`actionCd: 1200`、不设 `actionMaximum` |
| **开屏/引导页单次滑动** | 按屏幕 · 上滑（可一键改左/下滑） | `280ms` | `matchTime: 10000`、`actionMaximum: 1`、`actionCd: 1200`、`resetMatch: "app"`、不限 `activityIds` |

### 5.3 风险分级护栏与自然语言摘要

- **硬阻断（拦截测试与导出，字段旁说明改法）**：缺 `swipeArg`、非正整数 `duration`、坐标表达式非法/缺轴/含 `null` 键、起终点在当前快照求值超出屏幕闭区间 `[0, screenWidth] × [0, screenHeight]`。
- **软警示（扣分并给通俗原因，允许用户确认后继续测试）**：
  - 防狂滑：未限 `activityIds` 且无 `matchTime`；选择器缺 `[visibleToUser=true]`；无 `actionMaximum` 且 `actionCd < 800ms`；
  - 防滑不动：起点落入屏幕边缘手势区（左右 10% / 顶底 8%）；起终点距离 `< 8%` 屏短边或重合；`duration < 100ms` 或 `> 500ms`；「按节点滑动」时触发节点过小（建议切「按屏幕滑动」）。
- **自然语言规则摘要（`authoringPreview.ts`、`CandidateSummary`、`CandidateDrawer`）**：
  - 滑动规则下统一将“命中 N 个点击目标”改标为“**命中 N 个触发节点**”；
  - 动作段直出人话轨迹，如 `滑动（按屏幕·上滑，280ms）；页面：.main.MainActivity；间隔至少 1.2 秒；延迟 0.2 秒`（斜线或跨轴自定义标 `自定义轨迹`）；
  - 待设备确认项补充：“滑动惯性、边缘手势拦截与切页效果需真机测试确认”。

---

## 6. AI 辅助闭环（内置 AI / 外部 AI）

1. **条件注入契约与参考轨迹**：
   - 仅在滑动模式（或流程含滑动步骤）时，向 `aiRuleContract.ts`、`helpPrompt.ts`、`flowDraft.ts` 与 `aiModel.ts` 注入 GKD `v1.13+` `swipeArg` 硬规则与示例，**同时关闭**针对 `clickable=false` 的 `@` 抬升 / `clickCenter` 警示（点击模式零侵入）。
   - 用户当前轨迹意图（基准、方向、起终点、时长）放在 `"应用信息："` 之后防超长裁剪截断，告知 AI 优先沿用方向与基准、同时允许结合截图给更优轨迹与防连滑建议。
   - 滑动模式条件注入 2 条标准滑动范例（短视频按屏幕上滑、卡片按节点侧滑），通过 `helpPrompt.ts` 与 `aiRuleContract.ts` 仅在滑动模式按需注入（不污染现有点击场景的 `distilledFewShot.json` 检索基准与回归测试）。
2. **验靶、去重修复与画布原地微调**：
   - 修复 `aiCandidateVerification.ts` 的 `candidateCoreFingerprint` 遗漏 `swipeArg` / `position` 的去重 Bug，避免同选择器不同轨迹候选被静默吞掉。
   - 静态验靶复用前端 `v1.13+` 求值器与硬/软分级：硬错误触发自动返修（修正 `buildAiStaticFailurePrompt` 不再对滑动候选输出 `clickCenter` 指导）；软风险（含写死绝对像素常量）仅扣分与提示。
   - 选中 AI 滑动候选时画布实时渲染其触发节点与轨迹箭头；用户直接在画布拖动绿/橙圆点、点方向预设或改时长时，**原地覆盖更新该 AI 候选的 `swipeArg`** 并重跑静态校验与评分（无需重调大模型），卡片显示 `已微调轨迹` 轻标与一键「恢复 AI 原轨迹」。
3. **分根因多轮失败反馈与真机排查轻引导**：
   - 滑动候选反馈选项分流为：触发类（`未触发`、`误滑了正常页面`、`反复狂滑停不下来`）、手势类（`触发了但没滑走（距离/时长/边缘问题）`、`滑动方向反了或位置偏了`）、兜底（`其他`）。
   - `formatFeedbackHistoryForPrompt` 与 `buildExternalFeedbackPrompt` 完整输出历史 `action`、`swipeArg`、`actionCd`、`actionDelay`；仅在 `未触发` / `误滑了正常页面` 时禁重原 `matches`，对**手势类**或**反复狂滑**明确允许 AI **保留已命中的触发选择器**，集中调整 `swipeArg` 或防连滑参数。
   - 在滑动测试区与失败反馈栏内嵌 GKD「**轨迹提示**」轻引导。

---

## 7. 多步流程混排、多快照验界与存量规则兼容

1. **多步流程（Flow）混排**：
   - 每个 `FlowRuleStep` 独立保存动作模式与 `swipeDraft`；步骤条卡片显示简洁动作徽标（如 `点击` / `滑动 · 左滑 300ms`），切换步骤时画布箭头与轨迹条自动同步；规则装配复用 `preKeys` 且 `action`/`swipeArg` 仅落规则级；前一步为滑动且后一步为点击时轻提示按需留出后一步动画延迟。
2. **多快照正反例验证（`multiSnapshotValidation.ts`）**：
   - 正例快照除检验 `matches` 命中外，同步以对应快照自身的屏幕分辨率与命中节点边界求值 `swipeArg`，跨分辨率或横竖屏越界时明确报错；反例快照继续校验不误触发。
3. **导入去重与组级合并（`testSubscription.ts`）**：
   - 将 `wasSelectorImported` / `collectImportedRuleRecords` 判重口径升级为 `matches + action + 规范化 swipeArg/position`；将 `action`/`swipeArg`/`position` 纳入 `GROUP_RUNTIME_FIELDS`，防止不同动作配置的同名组被 `canMergeGroups` 误合并。
4. **条件编辑器与存量滑动规则回显**：
   - `conditionEditor.ts` 将 `swipeArg`（与 `position`）升级为只读透传字段（补齐深比较 `sameValue` 与中文标签），不再直接 `supported: false` 整条拒收；表单中显示轨迹人话摘要并引导回画布/轨迹条微调，保持单一编辑入口。
   - 外部存量规则回显：组级继承按有效字段 `{ ...group, ...rule }` 展开渲染；合法省略 `end` 的原地按压在画布渲染单点圆环（标 `按压 Nms`）并标注只读兼容，不擅自补 `end`；跨轴混搭/复杂表达式标 `custom` 照常预览，仅拖动圆点时再覆盖为标准比例表达式。

---

## 8. 建议实现拆分与必跑验收门槛

### 8.1 建议研发切片顺序

1. **M1 底层契约与求值引擎**：`GkdPosition` / `GkdSwipeArg` / `SwipeDraftConfig` 类型建模、无 `eval` GKD `v1.13+` 表达式解析求值模块、`gkdRuleValidation.ts` 严格校验与内外边界修复、单测回归。
2. **M2 本地生成、预设、护栏与摘要**：`ruleSettings.ts` 3 套滑动预设、`selectorStrategies.ts` / `regionCandidates.ts` / `actionPlan.ts` / `riskScoring.ts` 触发节点策略与点击偏向豁免、`authoringPreview.ts` 人话摘要、`conditionEditor.ts` 只读透传与 `testSubscription.ts` 去重/组级合并修复。
3. **M3 画布双轨交互与工作区 UI**：`ScreenshotCanvas.tsx` 轨迹 SVG 叠加层、独立隔离起终点圆点拖拽与边缘手势警示带、`AndroidLiteApp.tsx` 顶部分段 `[点击 | 滑动]`、未选特征引导、紧凑轨迹条、高级表单、流程步骤徽标与多快照跨分辨率验界 UI。
4. **M4 AI 闭环与多轮反馈**：`aiRuleContract.ts` / `helpPrompt.ts` / `flowDraft.ts` / `aiModel.ts` 条件注入与 few-shot、`aiCandidateVerification.ts` 指纹修复与硬/软验靶、AI 候选画布原地微调与恢复、分根因滑动失败反馈表单与 GKD「轨迹提示」引导。

### 8.2 验收与门禁

- **自动化检查（每次合入必跑）**：
  - `.\scripts\windows-pnpm.ps1 run check:ui`
  - `.\scripts\windows-pnpm.ps1 run typecheck`
  - `.\scripts\windows-pnpm.ps1 run test`（覆盖 `v1.13+` 表达式白名单/拒绝集、`null` 键与 `duration <= 0` 拦截、`candidateCoreFingerprint` 去重、点击偏向豁免、条件编辑器只读透传、Flow 混排与多快照越界）
  - 构建后必跑 `.\scripts\windows-pnpm.ps1 run check:compat`（Chromium 74 基线）与 `.\scripts\windows-pnpm.ps1 run check:layout`（手机小屏下轨迹条、画布图例与高级折叠区布局检查）。
- **真机实测验收项（明确区分于自动化测试，未在真机跑通前不得标为真机已验收）**：
  - Android 真机 WebView 下拖动绿/橙起终点圆点，验证停顿 > 2 秒后首拖不误触滚屏、不劫持放大镜、松手不重选点；
  - 连接 GKD `1.13+` 开启「轨迹提示」，实测通过 `/api/updateSubscription` 与 `/api/appendRules` 下发「短视频按屏幕上滑」与「卡片按节点侧滑」规则，验证无 `RuleInvalidPosition` 拒收、无离屏狂滑、滑动惯性与切页生效；
  - 验证正式版复制 JSON5 手动导入 GKD `1.13+` 正常解析与执行。
