# Android 版 GKD Rule Studio 点击偏移（`position`）产品设计规格

- **日期**：2026-12-24
- **来源需求**：社区 Issue [#17 希望再加一个点击偏移](https://github.com/jjjj31/gkd-rule-studio/issues/17)（快手极速版弹窗右上角 `×` 无独立节点，仅能识别外层 `ViewGroup` 或弹窗内其他节点）
- **交付范围**：
  - **领域层（TS + Kotlin 双端黄金契约同步）**：沿 [contracts/README.md](../../contracts/README.md) 保持 TypeScript（`src/lib/`、`src/types/`，仍满足 Chromium 74 基线 [ADR-0003](../adr/0003-minimum-webview-chrome87-baseline.md)）与 Android Kotlin（`android/.../domain/`）100% 行为对齐，新增 `contracts/fixtures/08-click-position/` 黄金样例组。
  - **UI 层（Android 原生 Kotlin/Compose 主交付）**：所有点击偏移新增交互 UI 仅在 `android/.../nativeui/` 落地；过渡期 WebView（`src/components/`）仅维持数据兼容、只读保护与无损透传，不再堆叠新前端 UI。
  - **非主应用不动**：不改动 `site/`、根目录 `admin/`、`server/feedback/`。
- **目标 GKD 基线**：`GKD >= 1.13.0`（已核实 `v1.13.2` 源码；正式版 / Beta / Debug 在 `position` 解析与执行上无渠道差异）。
- **权威上游依据**：
  - 规划地图：[Android 版 GKD Rule Studio 点击偏移（position）一等能力规划地图](../tickets/click-position-support/README.md)
  - 领域术语：[CONTEXT.md](../../CONTEXT.md#L77-L95)
  - 架构决策：[ADR-0005](../adr/0005-swipe-rule-model-and-v113-coordinate-contract.md)、[ADR-0007：点击偏移分层模型、智能跨分辨率坐标与严格动作契约](../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)
  - 一手调研：[GKD 官方与社区点击偏移规范与实战调研](../research/gkd-click-position-spec-and-community-2026-12-20.md)、[代码库点击偏移底座与扩展冲突盘点](../research/gkd-click-position-codebase-audit-2026-12-20.md)
  - 交互原型存档（定稿 D 含 A/B/C 对比）：[click-position-interaction-prototype-2026-12-24.html](../research/click-position-interaction-prototype-2026-12-24.html)

---

## 1. 背景与目标

实际写 GKD 规则时，广告或营销弹窗的关闭 `×` 经常由自绘 Canvas / WebView / 复合 `ViewGroup` 渲染，无障碍节点树里不存在关闭按钮的独立节点，用户用放大镜瞄准 `×` 却只能命中整屏容器。GKD 原生通过规则级 **`position`（自定义点击坐标）** 解决这一痛点（主流开源订阅 7,307 条规则中约 1.57% 使用 `position`，其中 16.5% 属于锚点外偏移）。

本规格定义将**点击偏移（`position`）**建设为 Android 版 GKD Rule Studio **一等能力**的完整产品与工程契约：

- **范围内**：
  1. **容器内偏移**：命中弹窗卡片或区域容器，点击其内部指定偏移位（如右上角/底部 `×`）。
  2. **锚点外偏移**：锚定弹窗卡片主体或内部稳定文字/按钮，利用负系数或超界比例点击锚点边界外的悬浮关闭按钮（越界硬门禁按**屏幕物理边界**判定，不拦截合法节点外偏移）。
  3. **按屏幕比例定位**：仅把命中节点作为“弹窗出现信号”，偏移落点按屏幕宽高比例（`x/y` + `screenWidth/screenHeight`）定位。
  4. **全链路闭环**：定稿 D 原生 Compose 交互（大容器一键转偏移 + 悬浮双模式胶囊 + 2.6× 放大镜隔离精调 + `±2px` 微调）、智能跨分辨率公式、本地锚点锁定与评分分流、硬/软分级护栏、多快照跨分辨率验界、AI 辅助（含多模态绿框/红十字标注、三档偏差验靶与分根因反馈）、多步流程三态混排与存量 `position` 规则无损兼容。
- **范围外（明确不做）**：
  - 长按偏移（`longClickCenter`）专有编辑模式（底层与存量规则导入保持兼容预览与原动作保留）；
  - `random` 防风控随机微抖动可视化配置（底层校验与预览兼容 `random`，预览固定采样 `0.5`）；
  - 基于图像识别 / OCR 的自动寻址关闭按钮；
  - 多点连点宏或组合手势；
  - 过渡期 WebView（`src/components/`）新增点击偏移交互 UI；
  - 非 Android 主应用模块改动（`site/`、`admin/`、`server/feedback/`）。

---

## 2. 领域术语与分层数据模型（ADR-0007）

沿用并新增以下已写入 [CONTEXT.md](../../CONTEXT.md#L77-L95) 的标准词汇：

- **锚点节点（Anchor Node）**：点击偏移规则中通过**选点**确定、由选择器识别页面特征并作为偏移坐标参考系的**节点**；不需要可点击，实际落点既可在其内部，也可在其边界之外。
- **偏移落点（Click Position）**：点击偏移规则中实际落下手指执行点击的坐标位置，序列化后对应 GKD 规则级 `position`。
- **坐标基准（Coordinate Anchor）**：滑动轨迹起终点与点击偏移落点共用的计算参考系，分两档——**按节点**（相对锚点/触发节点边界）与**按屏幕**（相对整块屏幕宽高）；底层同时兼容 `custom`（外部导入、AI 生成或手写的跨轴/复杂表达式）。

### 2.1 编辑草稿态与产物态分层

| 层级 | 承载结构（TS / Kotlin 双端同步） | 设计契约 |
|---|---|---|
| **GKD 产物态** | `RuleDraft.position?: GkdPosition`<br>`RuleActionPlan.position?: GkdPosition` | 本工具生成的所有点击偏移规则**仅落规则级**（绝不放规则组级）；强制显式输出 **`action: "clickCenter"`**（存量长按保持 `"longClickCenter"`）；与 `swipeArg` 严格互斥；导出严格剥离所有 `undefined`/`null` 键。 |
| **编辑草稿态** | `RuleSettings.positionDraft?: ClickPositionDraftConfig`<br>（含 `enabled: boolean`、`anchor: "node" | "screen" | "custom"`、`position: GkdPosition`） | 由单步工作区、自定义场景与每个 `FlowRuleStep` 独立承载。关闭点击偏移或切去「滑动」模式时保留草稿不丢失，但不装配进产物；高级表达式非法输入时保留原文并在字段旁报错，只阻断测试/导出，不清空输入。 |
| **Kotlin 模型收敛** | 收敛 `domain.rules.GkdPosition` 与 `domain.swipe.GkdPosition`（及 `GkdCoordValue`） | 消除当前 Kotlin 端两份重复同名坐标类型定义，统一沉淀为共享坐标基础类型，与 TS 端坐标求值/表达式引擎共享同一语义模型。 |

### 2.2 智能跨分辨率坐标表达契约（确定性算法）

基于两大头部社区订阅 115 条真实 `position` 规则统计（76.5% 纵轴采用 `width * k` 抗全面屏长宽比拉伸）与小关闭按钮精度需求，规定如下 100% 确定性公式（TS 与 Kotlin 必须输出逐字符一致结果）：

1. **默认坐标基准**：开启点击偏移默认使用 **按节点偏移（`node`）**（与滑动默认按屏幕相反，避免分屏/小窗下 `x/y` 失准）。
2. **数值精度与格式**：比例系数保留**最多 4 位小数并去除末尾无意义 0**（如 `0.5`、`0.1352`，1080p 误差 `< 0.1px`），**不做隐式中心吸附**；绝不自动生成写死绝对像素常量。
3. **按节点模式（`node`）自动选边与纵轴变量判定**：
   - 设锚点边界 `[left, top, right, bottom]`，宽 `w = right - left`、高 `h = bottom - top`，中心 `(cx, cy) = (left + w/2, top + h/2)`，偏移落点像素 `(px, py)`。
   - **除零保护**：若 `w <= 0` 或 `h <= 0`（退化节点），禁止生成该轴按节点比例并输出字段级拦截错误。
   - **水平选边**：`px <= cx` 取 `left`（距离 `hDist = px - left`），否则取 `right`（距离 `hDist = right - px`）；`hRatio = hDist / w`，输出 `width * k` 或 `-width * |k|`（落点位于节点左右外沿时自然带负号）。
   - **垂直选边**：`py <= cy` 取 `top`（距离 `vDist = py - top`），否则取 `bottom`（距离 `vDist = bottom - py`）。
   - **纵轴基准（`width` vs `height`）**：当锚点满足**拉伸型竖向容器**（`h >= screenHeight * 0.65` 或 `h / w >= 1.4`）且落点处于**顶/底缘区**（`vDist <= 0.35 * h`，含节点上下外沿的负值）时，纵轴乘 **`width`**（`vRatio = vDist / w`）；其余场景（弹窗卡片主体、横条、按钮、文字节点或容器垂直中段）乘 **`height`**（`vRatio = vDist / h`）。
4. **按屏幕模式（`screen`）**：输出 `{ x: "screenWidth * rx", y: "screenHeight * ry" }`（同样最多 4 位小数去尾零）。
5. **换锚点 / 切基准锁定落点不跳变**：
   - 用户手动切换坐标基准（`node ↔ screen`）或更换锚点节点（如从全屏 `ViewGroup` 改选为弹窗卡片）时，**锁定当前画布落点屏幕像素 `(px, py)` 不动**，按新锚点与新基准即时反算视觉等效表达式，红十字准星保持静止。
   - 遇到外部导入/AI 生成/手写的跨轴或复杂表达式时标为 `custom` 原样预览；仅在用户主动拖动放大镜或点 `±2px` 微调时覆盖转为当前基准的标准智能公式。

---

## 3. GKD v1.13+ 严格校验纠偏与交付通道

### 3.1 修复双端校验器两处已证实历史偏差（`gkdRuleValidation.ts` / `GkdRuleValidation.kt`）

依据 GKD `v1.13.2` 源码铁证（`RawSubscriptionParser.kt`、`RuleExecutionParameters.kt`、`ActionPerformer.kt`、`RuleGroupCompilation.kt`）：

1. **废弃“规则组级 `action`/`position`/`swipeArg` 继承”错误假设**：
   - GKD `v1.13.2` 的 `RawAppGroup`/`RawGlobalGroup` 完全不读取这三个字段（写了会静默丢弃）。
   - **`strict: true`**：明确拒绝在规则组级出现 `action`、`position`、`swipeArg`，要求全部落到规则级 `rules[i]`。
   - **非 `strict`（外部订阅/存量导入）**：检测到组级写了上述字段时，标出明确兼容警告（提示 GKD `v1.13.2` 会静默丢弃），并在载入工作区编辑/修复时自动下沉迁移至各未显式覆盖的子规则级。
2. **补齐 `action + position` 严格联动校验（`validateActionCoordLinkage`）**：
   - **`strict: true`**：当规则携带 `position` 时，仅允许 `action` 为 `"clickCenter"`、`"longClickCenter"` 或省略；严格拦截 `click`（节点可点时静默截胡忽略 `position`）、`clickNode`、`longClick`、`longClickNode`、`back`、`none`、`swipe` 混带 `position`；并继续强拦截 `position` 与 `swipeArg` 并存。
   - 复用既有 `v1.13+` 9 变量纯四则解析/求值器（拒绝 `^`/`**`、所有函数、`.5`/`2.`、隐式乘法、`null` 键、缺轴与同轴非法冗余键），并新增单点通用校验入口 `resolvePositionDraft` / `evaluatePositionGuardrails` / `collectAppDraftPositionHardErrors`。

### 3.2 下发与交付通道护栏

- 内存测试与写入本地订阅继续**仅使用** `/api/updateSubscription` 与 `/api/appendRules`（不接入 `/api/execSelector`）。
- 因 `/api/updateSubscription` 仅做结构解析、会放行非法 `position` 表达式或 `null` 键入库后导致整组静默 `valid = false`，客户端必须在发起 `/api/updateSubscription`、`/api/appendRules` 或复制 JSON5 前强制执行 `collectAppDraftPositionHardErrors` 硬门禁并剥离全部 `null` 键。

---

## 4. Android 原生 Compose 交互规范（定稿 D）

基于多套结构变体实景对比与确认（[click-position-interaction-prototype-2026-12-24.html](../research/click-position-interaction-prototype-2026-12-24.html)），新 UI 仅在原生 Compose 工作区（`ScreenshotMagnifierCanvas.kt`、`WorkspaceScreen.kt`、`WorkspaceController.kt`、`CanvasCoordinateMath.kt`）落地 **融合定稿 D**：

1. **双通路零返工入口（取自变体 A）**：
   - 顶部分段保持现有两档 `点击 | 滑动`，不压缩右侧 Activity 副标题空间；
   - **常规入口**：点击模式下，画布下方 `FeatureChipBar` 旁新增轻按钮 `⊕ 点击偏移`；
   - **Issue #17 情境一键转偏移**：普通点击选点命中全屏或超大容器（如面积 ≥ 35% 或接近整屏）且未开偏移时，画布上方轻柔浮出情境条「点中了大容器？保留刚瞄准的 `(x, y)`」+ `[设为偏移落点]`，一键开启偏移并直接把刚松手的 `(x, y)` 锁定为偏移落点，无需重新找 `×`。
2. **画布视觉叠层、悬浮双模式胶囊与 2.6× 放大镜隔离（取自变体 C）**：
   - **视觉叠层**：锚点节点绘制绿色命中框与中心绿点；偏移落点绘制高对比珊瑚红/白十字准星（屏幕越界时转警示红）；锚点中心与落点之间绘制珊瑚红虚线。
   - **右下角悬浮双模式胶囊**：开启点击偏移后，在画布右下角（避开左下角图例 `锚点 / 偏移落点`）显示半透明高对比胶囊 `◎ 改锚点 | ⊕ 定偏移点`，单手一触切换画布意图，不挤压小屏截图面积。
   - **手势与放大镜状态机（扩展 `CanvasPickIntent`）**：
     - **`ADJUST_OFFSET`（默认）**：按住画布拖动即呼出 **2.6× 相对位移/避让放大镜（红圈）** 实时精调落点像素（60fps 本地预览、松手提交并触发 O(N) 轻量候选更新 `reapplyPositionDraftToCandidates`），**严格锁定锚点节点不被误覆**；
     - **`REPICK_ANCHOR`**：点 `◎ 改锚点` 切入，按住画布呼出 **2.6× 放大镜（蓝圈）** 重选更稳的锚点（如弹窗卡片或标题文字）；松手后严格按 §2.2 **锁定当前落点像素不动**反算新表达式，并自动切回 `ADJUST_OFFSET`；
     - **`ADD_FEATURE`**：点 `+ 加特征` 切入，与现有补充特征选点一致；
     - **`BackHandler`**：处于 `REPICK_ANCHOR` 或 `ADD_FEATURE` 时按系统返回先退回 `ADJUST_OFFSET`，不误退出工作台。
3. **底部紧凑精调条（取自变体 B 精简版，`ClickPositionBar`）**：
   - 保持紧凑 3 行以免压迫小屏画布：
     - 第 1 行：`锚点：<label>` + `+ 加特征` + `关闭偏移`（关闭后恢复普通点击，草稿保留于 `positionDraft` 不丢）；
     - 第 2 行：人话坐标摘要（如 `按节点 · 右外 5.6%, 上外 5.7%`）+ `按节点 | 按屏幕` 紧凑分段开关；
     - 第 3 行：`← ↑ ↓ →`（`±2px` 像素微调键）+ 当前落点像素 `(x, y)` + 默认折叠的 `高级表达式 ▼`（展开后编辑横/纵轴原始表达式，非法输入保留原文并在字段旁报错且支持焦点跳转）。

---

## 5. 本地候选生成、评分分流、分级护栏与场景衔接

### 5.1 锚点锁定与评分精准拆分（TS + Kotlin 双端同步）

- **锚点防偷换（`SelectorStrategies` / `RegionCandidates` / `NodePicker` / `RuleDraftExporter`）**：
  - 开启点击偏移时，跳过 `@` 抬升类策略（`clickableAncestorFallback`、`clickParentDirectChildText`、`clickParentByChildIdVid`、`adContainerSkipFallback`）及同框可点击提权，解除 `visibleNodeFallback` 对 `clickableAncestor` 的排斥，保证候选精确命中用户选定的锚点边界；
  - `findWebViewActionCandidate` 放行 `Boolean(primary.rule.position)`，防兜底覆盖丢失偏移；
  - 点击偏移选锚点/改锚点时允许通过祖先链选择大容器与弹窗卡片（不再一刀切过滤面积 ≥ 95% 节点）；
  - 本地生成的点击偏移候选**默认附加 `[visibleToUser=true]`**，防离屏/底层残留节点盲点。
- **评分精准拆分（`ActionPlan` / `RiskScoring`）**：
  - 豁免锚点节点的 `clickable=false` 降权（`-12`/`-8`/`-22`）及带有文本/ID/子特征约束的卡片容器面积扣分；
  - **裸全屏/无特征大容器锚点保留高风险重罚**，明确提示用户点「`+ 加特征`」或改选弹窗卡片/内部稳定节点；
  - **危险 CTA / 广告热区检测不再检查锚点节点，改为检查偏移落点 `(px, py)` 处命中的真实控件**（仅落点真的命中“立即下载/领取”等危险按钮时重罚）。

### 5.2 硬阻断与软警示分级护栏、多快照诊断与人话摘要

- **硬阻断（拦截测试、写入 GKD 与导出）**：
  1. `position` 表达式语法非法、缺轴、含 `null` 键或使用非 `v1.13+` 白名单变量/函数；
  2. `strict` 下 `action` 与 `position` 静默失效冲突（`click`/`clickNode`/`longClick`/`longClickNode`/`back`/`none`/`swipe` 混带 `position`，或与 `swipeArg` 并存）或规则组级误写 `position`；
  3. 当前快照求值失败（零宽/零高除零、`NaN`/`Infinity`）或最终落点超出屏幕物理边界 `[0, screenWidth] × [0, screenHeight]`（**合法节点外偏移不拦**）；
  4. **多快照验证（正例）**：任一正例快照命中锚点后，用该快照分辨率与锚点尺寸重算 `position`，除零或越出屏幕边界直接判 `fail` 并标出越界坐标。
- **软警示（扣分 + 人话改法，允许确认后继续测试）**：
  1. 裸全屏/无特征大容器锚点（引导 `+ 加特征` 或改选弹窗卡片）；
  2. 节点外推倍率过高（`|k| > 1.5`，大字体/DPI 机型易漂移，建议改选更近/更大容器）；
  3. 全屏拉伸容器用于居中弹窗类偏移，或使用 `x/y` 屏幕比例（跨长宽比/平板/分屏易漂移）；
  4. 屏幕轴写死绝对像素常量；
  5. 未限 `activityIds` 且无 `matchTime`、缺 `[visibleToUser=true]`、或无 `actionMaximum` 且 `actionCd < 800ms`（防关闭动画穿透误点底层）；
  6. 落点极贴系统边缘手势区（左右 6% / 顶底 5%）；
  7. 多快照跨分辨率正例验证中，落点虽未出屏但语义明显漂移落入危险 CTA 控件时发出漂移软警示。
- **人话摘要与真机轻引导**：
  - 候选卡片、抽屉、AI 卡片与流程步骤徽章统一将「点击目标」改标为「**锚点节点**」，动作段输出 `偏移点击（按节点 · 右外 5.6%, 上外 5.7%）` / `偏移点击（按屏幕 · 89.8%, 27.4%）` / `偏移点击（自定义表达式）`；
  - 待设备确认项及测试区附轻量提示：建议开启 GKD「**轨迹提示**」，真机一眼确认点击红点是否落在关闭按钮上。

### 5.3 场景预设与跨端黄金样例

- **场景衔接**：直接复用点击模式现有 9 套预设（不新增冗余偏移场景；弹窗动画/防穿透场景仅给 `actionDelay` / `actionCd` 软建议，不强改已选参数）；自定义场景（`CustomScenario`）同步支持保存可选的 `positionDraft`。
- **跨端黄金样例**：在 `contracts/fixtures/` 新增 **`08-click-position/`**，包含脱敏的 Issue #17 快手弹窗卡片微外偏移样例、全屏拉伸容器贴顶/贴底 `width * k` 样例、换锚点锁落点反算、严格校验纠偏（拒绝组级与非法 `action+position`）、本地不抬升与落点 CTA 检测、硬阻断/软警示及多快照验界用例。

---

## 6. AI 辅助闭环（内置 AI / 外部 AI）

1. **按需注入 `position` 契约、允许换更稳锚点与多模态标注**：
   - 仅在开启点击偏移（或流程含偏移步骤）时，向双端提示词构建器（`aiRuleContract.ts` / `helpPrompt.ts` / `flowDraft.ts` 与 `WorkspaceHelpPromptBuilder.kt`）注入 `AI_POSITION_RULE_CONTRACT` 与示例：强制规则级显式 `action: "clickCenter"`、严禁组级、9 变量纯四则、禁 `^`/函数/`null`/写死像素、与 `swipeArg` 互斥、说明拉伸容器贴边 `width * k` 与 `[visibleToUser=true]`，并**关闭**不可点击节点 `@` 抬升警示。
   - 当前锚点边界、期望落点像素 `(px, py)` 与参考 `position` 置于 `"应用信息："` 之后防超长裁剪丢失，并**显式允许 AI 改选同弹窗内更稳的锚点节点并重算 `position`**。
   - 多模态开启时，`WorkspaceAiImageEncoder.kt` 升级绘制与画布一致的**绿色锚点框 + 珊瑚红偏移落点十字准星 + 虚线连接**；在双端同步的 `distilledFewShot.json` 中补充 2～3 条社区实测 `position` 范例，仅偏移模式召回。
2. **三档落点偏差验靶、自动返修与画布原地微调**：
   - **落点贴合度验靶**：对含有效 `position` 且存在期望落点 `(targetX, targetY)` 的 AI 候选，按命中锚点实算 `(evalX, evalY)` 与目标点的欧氏距离占屏幕短边 `shortSide = min(screenWidth, screenHeight)` 比例分三档判定（不再因 AI 换了更稳锚点而误判 `wrong_target`）：
     - `≤ 4% shortSide`（1080p 约 ≤ 43px）：精准通过，不扣分；
     - `4% ~ 8% shortSide`（1080p 约 43~86px）：通过并给软提醒（提示偏移约 N px，可在画布原地微调），不强制重跑 AI；
     - `> 8% shortSide`（1080p > 86px）：判 **`wrong_position` 静态失败并触发自动返修**，回传 `(evalX, evalY)` 与 `(targetX, targetY)` 精确偏差 `(Δx, Δy)`。
   - **硬错误返修与去重**：表达式非法/缺轴/`null` 键、规则组级 `position`、`action+position` 冲突、除零或出屏直接触发自动返修（修正 `buildAiStaticFailurePrompt` 严禁对偏移候选建议 `@` 抬升）；`executionReadinessAdjustment` 同步 §5.1 评分口径；保持 `candidateCoreFingerprint` 纳入 `position` 防止吞掉异坐标候选。
   - **画布原地微调**：原生 Compose 选中含 `position` 的 AI 候选时画布实时预览绿框+红准星；用户用 2.6× 放大镜、`±2px` 微调键、切基准或高级表达式微调即**原地覆写该候选规则级 `position`**（保留 `originalPosition`）并重跑验靶评分，卡片挂 `已微调落点` 徽章并支持一键「恢复 AI 原坐标」；复制/加入测试前统一过 `collectAppDraftPositionHardErrors`。
3. **分根因多轮真机失败反馈**：
   - 点击偏移候选反馈选项拆为两类：
     - **触发/锚点类**（禁复现原 `matches`）：`未触发（规则没匹配到锚点）`、`误触发了正常页面（锚点太宽泛）`；
     - **坐标/时机类**（明确允许保留已验证命中的原锚点 `matches`，集中修订 `position` 或时机参数）：`触发了但点偏了（落点没对准目标）`、`触发了但没点掉（疑似动画未稳/穿透连点或点击被遮挡）`；
     - **兜底**：`其他`。
   - 反馈历史与外部 AI 重试提示词完整回传上一轮 `action`、`position`、`actionDelay`、`actionCd`、`matchRoot`，并附开启 GKD「轨迹提示」轻引导。

---

## 7. 多步流程混排、条件编辑与存量规则兼容

1. **多步流程（Flow）三态混排与单步记忆**：
   - 每个 `FlowRuleStep` 独立承载 `positionDraft`（与 `swipeDraft` 平行隔离）；原生 Compose 步骤条徽章扩展为三态（`点击` / `偏移 · 右外 5.6%, 上外 5.7%` / `滑动 · 上滑 280ms`），切步骤自动同步画布与 `ClickPositionBar`；
   - 规则装配仅在规则级输出 `action: "clickCenter"` 与 `position` 并串联 `preKeys`；前一步为滑动或偏移时轻提示后一步按需留 `actionDelay`；多步 Prompt 按步注入对应契约；
   - 复制/测试/写入前统一过滑动与偏移双硬门禁；已导入判重保持 `matches + action + 规范化 swipeArg/position`（按规则级为准）；
   - 单步工作区 `WorkspaceSnapshotMemory` 内存缓存各快照上次的 `positionDraft`，切回同一快照不丢偏移落点。
2. **存量 `position` 规则无损回显与组级迁移**：
   - 经外部 AI 粘贴或存量草稿进入画布的 `right`/`bottom`、跨轴混搭（`x + top`）、含 `random`（画布预览固定按 `0.5` 求值，不改写原式）或复杂四则表达式，统一标 `anchor = "custom"` 无损预览；仅用户主动拖放大镜或 `±2px` 微调后转为 ADR-0007 标准公式。
   - 存量 `longClickCenter + position` 画布照常预览、导出保持 `action: "longClickCenter"`。
   - 订阅规则库对含 `position` 规则组挂 `含偏移坐标` 徽章并 100% 无损透传；检测到历史误写的规则组级 `position`/`action`/`swipeArg` 时标兼容警告（提示 GKD `v1.13.2` 会静默丢弃），载入编辑或修复时自动下沉迁移至未显式覆盖的子规则级。
3. **动作切换与条件编辑边界**：
   - 点击偏移切去「滑动」保留 `positionDraft` 不输出 `position`；
   - `conditionEditor.ts` 将 `"position"` 补齐至 `RULE_CONTENT_FIELDS`、`ACTION_PLAN_FIELDS`、`actionPlanFromRule` 与 `preservedRuleFields`，过渡壳 WebView 中维持只读无损透传与人话摘要；
   - 若用户将带 `position` 规则的 `action` 改成 `click`/`clickNode`/`longClick`/`longClickNode`/`back`/`none` 等静默失效组合，字段旁报错并提供「切回 `clickCenter` / 清除偏移坐标」一键修正。

---

## 8. 建议研发切片与必跑验收门禁

### 8.1 建议研发切片顺序（先 TS + 黄金样例，再同步 Kotlin 领域，最后落原生 Compose UI）

1. **M1 跨端契约、智能坐标公式与严格校验纠偏**：
   - TS 与 Kotlin 同步新增 `ClickPositionDraftConfig`、`RuleSettings.positionDraft`、`RuleActionPlan.position`；收敛 Kotlin 端重复 `GkdPosition`/`GkdCoordValue`；
   - 实现 ADR-0007 确定性智能坐标公式、换锚点/切基准锁落点反算、`resolvePositionDraft`、`evaluatePositionGuardrails`、`collectAppDraftPositionHardErrors`、`formatPositionSummary`；
   - 双端 `GkdRuleValidation` 修正规则组级继承错误假设并补齐 `validateActionCoordLinkage`；建立 `contracts/fixtures/08-click-position/` 黄金样例并在双端全绿通过。
2. **M2 本地候选分流、评分、多快照验界、Flow 与存量兼容（TS + Kotlin 双端）**：
   - `SelectorStrategies` / `RegionCandidates` / `NodePicker` / `ActionPlan` / `RiskScoring` / `RuleDraftExporter` 接入偏移锚点锁定、默认 `[visibleToUser=true]`、落点 CTA 复检与硬/软分级评分；
   - `multiSnapshotValidation` 补齐正例跨快照 `position` 验界与漂移软警示；
   - `CustomScenario`、`FlowDraftAssembler`、`TestSubscriptionState`、`SubscriptionLibraryLogic`（含组级警告/迁移）与 `conditionEditor` 补齐 `position` 完整字段支持。
3. **M3 Android 原生 Compose 定稿 D 画布与工作区 UI**：
   - `ScreenshotMagnifierCanvas.kt` 扩展绿锚点框、珊瑚红落点十字准星与虚线、红/蓝 2.6× 放大镜隔离与右下角悬浮双模式胶囊 `◎ 改锚点 | ⊕ 定偏移点`；
   - `WorkspaceScreen.kt` & `WorkspaceController.kt` 落地大容器情境一键转偏移、3 行紧凑 `ClickPositionBar`（`±2px` 微调、基准切换、折叠高级表达式与字段旁报错聚焦）、`BackHandler` 分层退回、`FlowStepsPanel` 三态徽章、`WorkspaceSnapshotMemory` 记忆及 `LibraryAppDetailScreen` `含偏移坐标` 徽章与警告。
4. **M4 AI 辅助闭环与多轮反馈**：
   - TS 与 Kotlin 提示词构建器按需注入 `AI_POSITION_RULE_CONTRACT` / 示例与偏移上下文，补 2～3 条偏移 `distilledFewShot.json`；
   - `WorkspaceAiImageEncoder.kt` 升级绿框 + 红十字 + 虚线多模态标注；
   - `AiCandidateVerification` 实现三档落点偏差验靶（`4%`/`8%` 短边）、`wrong_position` 自动返修与评分校准；
   - 原生 Compose `WorkspaceAiPanel` / `WorkspacePromptPanel` 接入 AI 候选画布联动预览、原地微调覆写与一键恢复、分根因反馈选项与 GKD「轨迹提示」引导。

### 8.2 自动化验收门禁

- **前端 / 契约 / 兼容检查（每次合入必跑）**：
  - `.\scripts\windows-pnpm.ps1 run check:ui`
  - `.\scripts\windows-pnpm.ps1 run typecheck`
  - `.\scripts\windows-pnpm.ps1 run test`（必须覆盖 `contracts/fixtures/08-click-position/`、`contracts/fixtures/07-ai-parse-and-verify/`、`gkdRuleValidation` 组级拒绝与 `action+position` 拦截、本地锚点锁定与落点 CTA 检测、多快照验界、Flow 三态装配、`conditionEditor` 只读透传）
  - 执行 `build` / `build:android-assets` 后必跑 `.\scripts\windows-pnpm.ps1 run check:compat`（Chromium 74 基线）。
- **Android 原生检查（每次合入必跑）**：
  - `.\scripts\windows-pnpm.ps1 run test:android`（确保 Android JUnit 4 对 `08-click-position` 等全部 `contracts/fixtures/` 100% 通过，以及 Compose 画布坐标 math、控制器状态机与编码器单测全绿）。

### 8.3 真机实测验收清单（未在真机跑通前不得标为真机已验收）

- [ ] 在 Android 真机原生 Compose 模式下，复现快手极速版等居中弹窗无节点 `×` 场景：验证「放大镜点 `×` 命中大容器 → 一键设为偏移落点 → 点右下角 `◎ 改锚点` 选弹窗卡片 → 红准星锁定不跳变 → 生成短距离微外偏移公式」全程流畅无误触。
- [ ] 验证在 `ADJUST_OFFSET` 态用 2.6× 放大镜精调落点及连按 `±2px` 微调键时，锚点节点绝不被覆盖，且开启 `REPICK_ANCHOR` 后按系统返回键先退回 `ADJUST_OFFSET` 而不退出工作台。
- [ ] 连接 GKD `1.13+` 开启「轨迹提示」，通过 `/api/updateSubscription` 与 `/api/appendRules` 下发「卡片微外偏移」与「全屏贴边 `width * k` 偏移」规则，验证无 `RuleInvalidPosition` 拒收、红点精准命中 `×`、无误穿透底层页面。
- [ ] 验证 AI 生成（含多模态截图绿框+红十字）与「触发了但点偏了」多轮反馈，确认画布原地微调与一键恢复工作正常。

---

## 附录：面向 Issue #17 的社区回复草稿（供确认后手动发布，不自动发帖）

> 感谢反馈和对滑动规则的认可！快手这类弹窗右上角 `×` 无独立节点、只能点到外层 `ViewGroup` 的确是最高频的痛点，我们刚把**点击偏移（GKD `position`）**的完整方案规划完了，接下来会优先在新的 Android 原生版里落地，核心体验会包括：
>
> 1. **零返工一键转偏移**：像你截图里那样用放大镜瞄准 `×` 却命中大容器时，直接一键把刚才瞄准的坐标锁定为偏移落点，再改选弹窗卡片或内部稳定文字当锚点（改锚点时落点红准星锁在原位不跳变）；
> 2. **防换机型点歪**：自动按最近边和拉伸容器特点生成 GKD `v1.13+` 相对比例公式（并显式输出规则级 `action: "clickCenter"`），支持容器内偏移、锚点外偏移和按屏幕比例定位，附 2.6× 放大镜与 `±2px` 像素微调；
> 3. **全链路打通**：支持防误触护栏、多步流程混排，以及内置/外部 AI 辅助生成和原地微调。
>
> 开发完成后会在这个 Issue 里同步更新进度和体验包～
