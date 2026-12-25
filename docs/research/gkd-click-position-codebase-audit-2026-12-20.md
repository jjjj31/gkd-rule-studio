# GKD Rule Studio 点击偏移（`position`）代码库可复用底座与扩展冲突盘点

- **审计日期**：2026-12-20
- **审计范围**：`src/` 前端核心逻辑与 `android/` 原生壳（只读审计，未改动任何业务代码或 `README.md`）
- **图谱与源码依据**：基于 `.code-review-graph/graph.db`（分支 `main`，提交 `2238edc51092cdc14b4eaeeaf6074b6ad201dd86`，4,134 节点 / 46,123 边）追踪 `callers_of` 调用链，并用 `git grep` 与源码通读逐行核实所有文件路径与行号。
- **关联 Ticket**：[02-codebase-position-extension-points.md](../tickets/click-position-support/02-codebase-position-extension-points.md)
- **文件命名核实说明**：
  - 仓库内**不存在** `src/lib/swipeTrajectory.ts`（实际对应为 [src/components/SwipeTrajectoryBar.tsx](../../src/components/SwipeTrajectoryBar.tsx) 与 [src/lib/swipeTrajectory.test.ts](../../src/lib/swipeTrajectory.test.ts)）；
  - 仓库内**不存在** `src/lib/selectorGenerator.ts`（实际本地候选生成链路分布在 [src/lib/nodePicker.ts](../../src/lib/nodePicker.ts) → [src/lib/regionCandidates.ts](../../src/lib/regionCandidates.ts) → [src/lib/selectorStrategies.ts](../../src/lib/selectorStrategies.ts) → [src/lib/selectorSerialize.ts](../../src/lib/selectorSerialize.ts) / [src/lib/visualTarget.ts](../../src/lib/visualTarget.ts) / [src/lib/rankFeatures.ts](../../src/lib/rankFeatures.ts)）；
  - 风险评分模块实际文件名为 [src/lib/riskScoring.ts](../../src/lib/riskScoring.ts)（非 `riskScore.ts`）；
  - `android/` 原生侧无任何 `position` / `swipeArg` 业务逻辑，规则下发均由 [src/lib/deviceApi.ts](../../src/lib/deviceApi.ts) 走纯 JSON 透传。

---

## 执行摘要

得益于前期滑动规则（`action: "swipe"` + `swipeArg`）已落地，当前代码库在**坐标表达式解析求值、静态语法校验、指纹去重与订阅透传**四处已经打下了高度可复用的 `position` 底座；但在**编辑态建模、`action + position` 跨字段联动、画布放大镜精调、本地候选分流、多快照验界以及 AI 契约/反馈调参**上仍存在明显缺口与隐含假设冲突：

1. **坐标求值与去重底座已就绪，但“只接通了 `swipe`，未接通 `position`”**：`swipeExpression.ts` 的 `evaluateGkdPosition`（支持 9 变量、四则运算、`left > right > x` / `top > bottom > y` 优先级及 `right/bottom` 反向语义）已完整实现，但 `code-review-graph` 检索表明非测试代码中**仅被 `evaluateGkdSwipeArg` 调用**；`testSubscription.ts`、`aiCandidateVerification.ts`、`conditionEditor.ts` 均已将 `position` 纳入指纹与白名单，但 `RuleSettings`、`RuleActionPlan`、`customScenario.ts` 与运行期越界门禁（`collectAppDraftSwipeHardErrors`）完全没有建模或接入 `position`。
2. **`gkdRuleValidation.ts` 存在关键动作-坐标联动漏洞与越界空白**：`checkOptionalPosition` 已拦截 `null` 键、缺轴与非法表达式，但 `validateActionSwipeLinkage` 只禁止了 `swipe + position`，**完全放行 `clickNode + position`、`longClickNode + position`、`back/none + position`**（在 GKD 端节点无障碍点击会静默忽略 `position`），且全链路缺乏 `position` 落点屏幕越界与除零门禁。
3. **画布触控与放大镜精调存在“遮挡手指 + 误选锚点”双冲突**：当前滑动手柄拖拽采用手指绝对坐标且**不呼出放大镜**（会直接挡住小关闭按钮），而普通点击模式下 `ScreenshotCanvas` 默认 `magnifierPickDisabled=false`、松手 `handlePointSelected` 会无条件覆盖 `pickResult`；新增点击偏移时必须借助 `canvasPickIntent` 锁定锚点，并在落点精调时复用 2.6× 相对位移放大镜（且在放大镜内补绘锚点框/落点十字）。
4. **本地候选引擎在非 `swipe` 模式下仍深度绑定“最终命中 = 小面积可点击按钮”**：点击偏移的锚点往往是不可点击文案或大面积弹窗/广告容器；当前仅 `isSwipeMode` 豁免了 `@` 抬升策略（`SWIPE_SKIPPED_STRATEGIES`）、同框 `clickable` 强提（`visualTargetRank`）、`actionPlan` 的 `-12/-60` 降权与 `riskScoring` 的 `-8/-22`（不可点）、`-18/-35/-60`（大容器）、`-90`（广告遮罩/热区/CTA）。如果不按“点击偏移模式”分流，**抬升父容器会导致相对 `position` 基准漂移，大容器锚点会被系统性打入高风险**。
5. **AI 链路与多快照验证对 `position` 处于“能解析保留，但既不引导也不验靶、反馈还会逼丢锚点”状态**：`aiRuleContract.ts` / `helpPrompt.ts` 未向 AI 开放 `position` 契约且对不可点击节点强推 `@` 抬升或 `clickCenter`；`multiSnapshotValidation.ts` 与 `aiCandidateVerification.ts` 仅对 `swipeArg` 做跨快照/单快照求值与越界校验，完全跳过 `position`；多轮反馈模板未回传 `position` 且强制禁止重复已失败 selector，会在“锚点对、落点偏”时逼迫 AI 丢弃正确的锚点选择器。

---

## 一、已有坐标 / 校验 / 序列化底座的可复用度与缺口

### 1.1 各模块对 `position` 的现状矩阵

| 模块与符号 | 精确位置 | 当前对 `position` 的支持状态 | 详细说明（可复用 / 缺失 / 隐患） |
| --- | --- | --- | --- |
| `GkdCoordValue` / `GkdPosition` | [src/types/ruleDraft.ts#L10-L20](../../src/types/ruleDraft.ts#L10-L20) | **已建模** | 已定义 6 键 `left/top/right/bottom/x/y`，注释明确禁止序列化 `null` 键 |
| `RuleSettings` | [src/types/ruleDraft.ts#L43-L55](../../src/types/ruleDraft.ts#L43-L55) | **缺失** | 仅有 `swipeDraft?: SwipeDraftConfig`，无点击偏移编辑态草稿字段（如 `positionDraft`） |
| `RuleDraft` / `AppRuleDraft.groups[number]` | [src/types/ruleDraft.ts#L176](../../src/types/ruleDraft.ts#L176), [L229](../../src/types/ruleDraft.ts#L229) | **已建模** | 规则级与组级均已有 `position?: GkdPosition` |
| `RuleActionPlan` | [src/types/ruleDraft.ts#L179-L193](../../src/types/ruleDraft.ts#L179-L193) | **缺失** | 有 `swipeArg?: GkdSwipeArg`（L189），**无 `position?: GkdPosition`** |
| `validateGkdCoordinateExpression` / `evaluateGkdCoordinateExpression` | [src/lib/swipeExpression.ts#L381-L406](../../src/lib/swipeExpression.ts#L381-L406) | **直接复用** | 纯 TS 手写递归下降，9 变量白名单，无 `eval`，兼容 Chromium 74（L78 修复 `Error` 原型链） |
| `evaluateGkdPosition` | [src/lib/swipeExpression.ts#L426-L503](../../src/lib/swipeExpression.ts#L426-L503) | **已实现未接入** | 完整实现同轴优先级 `left>right>x`、`top>bottom>y`、反向语义与闭区间 `inBounds`；CRG `callers_of` 显示生产代码仅 `evaluateGkdSwipeArg`（L576、L586）在用 |
| `createRuleDraft` | [src/lib/selectorSerialize.ts#L50-L97](../../src/lib/selectorSerialize.ts#L50-L97) | **未读取** | 只拷贝时机/作用域字段；`action`/`swipeArg`/`position` 依赖后续 `actionPlan` |
| `applyActionPlanToRule` | [src/lib/actionPlan.ts#L337-L363](../../src/lib/actionPlan.ts#L337-L363) | **仅被动保留** | L361 写死 `position: finalAction === "swipe" ? undefined : rule.position`，无法从 `actionPlan` 写入或覆盖 `position` |
| `createAppRuleDraft` / `splitGroupFields` / `stringifyRuleDraft` | [src/lib/ruleDraft.ts#L94-L113](../../src/lib/ruleDraft.ts#L94-L113), [L133-L185](../../src/lib/ruleDraft.ts#L133-L185) | **透传可用 / 有覆盖隐患** | `splitGroupFields` 将 `position` 留在 `ruleFields`；但 **`findWebViewActionCandidate`（L99）仅早退 `action === "swipe"`**，若带 `position` 的主候选为 `stableResourceSemantic`，会被 `adContainerSkipFallback` 的无 `position` `clickCenter` 覆盖 |
| `candidateDedupeKey` | [src/lib/candidateIdentity.ts#L14-L24](../../src/lib/candidateIdentity.ts#L14-L24) | **隐式依赖 `rule`** | 序列化 `{ rule, action, actionDelay, ... }`；只要 `position` 写入 `rule` 即可区分，若只放在 `actionPlan` 会误去重 |
| `testSubscription.ts`（合并/指纹/已导入） | [src/lib/testSubscription.ts#L145-L157](../../src/lib/testSubscription.ts#L145-L157), [L224](../../src/lib/testSubscription.ts#L224), [L512](../../src/lib/testSubscription.ts#L512), [L547-L549](../../src/lib/testSubscription.ts#L547-L549), [L618-L634](../../src/lib/testSubscription.ts#L618-L634) | **已较完整兼容** | `GROUP_RUNTIME_FIELDS`、`ruleFingerprint`、`effectiveRuleImportKey`、`wasSelectorImported`、`importedRuleKey` 均已纳入 `position`；调用方 `AndroidAiShared.ts#L108` 与 `AndroidLiteApp.tsx#L5636` 仅读 `rule.position` 未读组级继承 `group.position` |
| `customScenario.ts` | [src/lib/customScenario.ts#L23-L38](../../src/lib/customScenario.ts#L23-L38), [L64-L117](../../src/lib/customScenario.ts#L64-L117), [L135-L169](../../src/lib/customScenario.ts#L135-L169), [L206-L220](../../src/lib/customScenario.ts#L206-L220) | **丢弃** | `CustomScenarioPayload` 无 `position`、`buildCustomScenarioPrompt` 未介绍、`parseCustomScenario` 静默忽略；但私有 `coercePosition`（L206-L220）已现成可复用 |
| `deviceApi.ts` | [src/lib/deviceApi.ts#L135-L210](../../src/lib/deviceApi.ts#L135-L210) | **无损透传** | 走 `validateAppRuleDraft(..., { strict: false, validateSelectors: false })` 后直接 `JSON.stringify` 下发 |
| `gkdCapabilities.ts` / `ruleSettings.ts` | [src/lib/gkdCapabilities.ts#L28-L38](../../src/lib/gkdCapabilities.ts#L28-L38), [src/data/ruleSettings.ts#L6-L10](../../src/data/ruleSettings.ts#L6-L10), [L28](../../src/data/ruleSettings.ts#L28) | **仅列动作名** | `RuleSettingsPreset.mode` 仅为 `"click" \| "swipe"`；`RULE_SETTINGS_PRESETS`（L32-237）无点击偏移预设或引导 |

### 1.2 已通用化函数 vs 强耦合 `swipe` 的命名与实现

1. **已实质通用、只需解耦命名/导出即可复用**：
   - `normalizeSwipeArgForCompare`（[src/lib/swipeExpression.ts#L830-L864](../../src/lib/swipeExpression.ts#L830-L864)）：内部 `normalizeValue` 本身是对任意对象/数组/数字/字符串做键排序、去 `undefined`、`-0 -> 0`、`trim()` 的通用函数，且已被 `testSubscription.ts#L632`、`aiCandidateVerification.ts#L1975,L1988`、`conditionEditor.ts#L639-L640` 借用来规范化 `position`。建议抽为 `normalizeGkdCoordValueForCompare`（保留 `normalizeSwipeArgForCompare` 别名避免破坏存量调用）。
   - `buildCoordinateEnv`（[src/lib/swipeGuardrails.ts#L60-L75](../../src/lib/swipeGuardrails.ts#L60-L75)）：由 `snapshot` + `triggerNode` 构造 `GkdCoordinateEnv`，完全不依赖 `swipe`，可抽至共享坐标模块（如 `coordinateExpression.ts` 或从 `swipeExpression.ts` 重导出）。
   - `cleanPosition`（[src/lib/swipeGuardrails.ts#L96-L129](../../src/lib/swipeGuardrails.ts#L96-L129)）：目前是模块私有函数，已实现去 `undefined`/`null`、逐键表达式校验与缺轴检测，导出即可供 `resolvePositionDraft` 复用。
   - `formatRatioNumber`（[src/lib/swipeExpression.ts#L617-L620](../../src/lib/swipeExpression.ts#L617-L620)）：保留最多 2 位小数去尾零，完全通用。
2. **强耦合 `swipe` 需并行抽象或拆分**：
   - `pixelsToSwipeArg`（[src/lib/swipeExpression.ts#L703-L740](../../src/lib/swipeExpression.ts#L703-L740)）：一次转换 `{ startX, startY, endX, endY }` 并强绑 `duration`，且仅生成正向 `left`/`top` 或 `x`/`y`。点击偏移需要单点版 `pixelToGkdPosition(point, anchor, env)`，并视设计需要支持贴近右边/底边时输出 `right`/`bottom`（如右上角关闭按钮在弹窗变宽时贴右上角更稳：`right: "width * 0.08"` 或固定偏移）。
   - `detectSwipeAnchor`（[src/lib/swipeExpression.ts#L781-L828](../../src/lib/swipeExpression.ts#L781-L828)）：入参签名写死为 `GkdSwipeArg`，但循环体（L793-816）实际只是遍历 `GkdPosition[]`。抽成 `detectPositionAnchor(position: GkdPosition)` 即可双向复用。
   - `isHardcodedScreenPixels`（[src/lib/swipeGuardrails.ts#L198-L216](../../src/lib/swipeGuardrails.ts#L198-L216)）：入参耦合 `GkdSwipeArg`，且只检查 `x`/`y` 屏幕轴（点击偏移下若在 `left`/`top`/`right`/`bottom` 写死超大像素常量也可能需要软提示）。
   - `evaluateSwipeGuardrails`（[src/lib/swipeGuardrails.ts#L222-L361](../../src/lib/swipeGuardrails.ts#L222-L361)）与 `collectAppDraftSwipeHardErrors`（[L434-L485](../../src/lib/swipeGuardrails.ts#L434-L485)）：仅在 `action === "swipe" || swipeArg !== undefined` 时运行。测试/复制/导出门禁（`AndroidLiteApp.tsx#L1895, L3357`、`AndroidAiPanel.tsx#L375`）均只调 `collectAppDraftSwipeHardErrors`，**对带 `position` 的规则完全不设防**。
   - `SwipeTrajectoryBar.tsx`（[src/components/SwipeTrajectoryBar.tsx#L88-L275](../../src/components/SwipeTrajectoryBar.tsx#L88-L275)）：`resolveSwipeAxisKeys`、`validateSwipeDraftFields`、`switchSwipeAnchorDraft`、`setAxisValue` 均绑定双点 `start`/`end` + `duration` 的 `SwipeDraftConfig`。

### 1.3 `gkdRuleValidation.ts` 与运行期护栏的 6 大校验缺口

[src/lib/gkdRuleValidation.ts](../../src/lib/gkdRuleValidation.ts) 是 AI 严格解析（`strict: true`）与设备下发前（`strict: false`）的统一校验闸口。当前已具备 `GROUP_FIELDS`/`RULE_FIELDS` 中的 `"position"`（L74、L115）、`checkOptionalPosition`（L696-L752，拦截 `null` 键、缺轴、strict 未知键、表达式语法编译校验），以及 `validateActionSwipeLinkage`（L455-L457，拦截 `swipe + position`）。但存在以下 **6 个实质缺口**：

1. **`clickNode` / `longClickNode` + `position` 完全无校验**（[L437-L466](../../src/lib/gkdRuleValidation.ts#L437-L466)）：`validateActionSwipeLinkage` 只判断了 `actionIsSwipe`，未检查 `effectiveAction === "clickNode"` 或 `"longClickNode"` 同时携带 `effectivePosition`。在 GKD 端，`clickNode`/`longClickNode` 调用无障碍节点 `performAction`，**不会使用 `position`**，AI 或用户配置后属于静默失效陷阱。
2. **`back` / `none` + `position` 完全无校验**（[L437-L466](../../src/lib/gkdRuleValidation.ts#L437-L466)）：非点击类动作 `back`/`none` 混带 `position` 在 `strict: true` 下依然放行。
3. **`click` / `longClick`（或缺省 `action`）与 `clickCenter` / `longClickCenter` 携带 `position` 的联动口径未落地**：需结合 Ticket 01 的 GKD 上游源码核验结论明确——在 GKD v1.13+ 中，默认 `action`（省略/`click`/`longClick`）在有 `position` 时是自动改走坐标点击、还是当节点 `clickable=true` 时仍优先走 `clickNode` 导致 `position` 被忽略？如果仅 `clickCenter` / `longClickCenter` 或特定组合保证生效，则必须在 `validateActionSwipeLinkage`（应更名为 `validateActionCoordLinkage`）中强制约束。
4. **非 `strict` 模式下跳过全部动作-坐标联动校验**（[L428-L430](../../src/lib/gkdRuleValidation.ts#L428-L430)）：`if (context.strict) { validateActionSwipeLinkage(...); }`，导致 `deviceApi.ts` 下发阶段（`strict: false`）不拦截明显冲突的 `swipe + position` 或 `clickNode + position`（需区分“外部订阅容忍历史写法”与“本地生成/AI 严格阻断”边界）。
5. **缺少快照环境下的求值与屏幕越界检查**：`checkOptionalPosition` 只调用静态 `validateGkdCoordinateExpression`，无法发现运行时除零（如 `width = 0` 时 `100 / width`）或落点 `(x, y)` 超出屏幕 `[0, screenWidth] × [0, screenHeight]`；且当前没有任何类似 `collectAppDraftPositionHardErrors` 的统一门禁接入复制/测试/导入路径。
6. **同轴多键互相遮盖无告警**（[L725-L751](../../src/lib/gkdRuleValidation.ts#L725-L751)）：若同时写了 `{ left: "width * 0.5", x: "screenWidth * 0.5", top: "height * 0.5" }`，校验器静默放行，未提示 `left` 会完全遮盖 `x`（`strict` 下建议阻断或软警示同轴冗余键）。

---

## 二、画布、选点、放大镜与触控分层现状及冲突点

### 2.1 当前画布渲染栈、放大镜路径与触控隔离机制

核心实现位于 [src/components/ScreenshotCanvas.tsx](../../src/components/ScreenshotCanvas.tsx)、[src/lib/dragMagnifier.ts](../../src/lib/dragMagnifier.ts)、[src/components/AndroidLiteApp.tsx](../../src/components/AndroidLiteApp.tsx)、[src/styles.css](../../src/styles.css) 与 [src/styles/workspace-google.css](../../src/styles/workspace-google.css)：

1. **视觉叠加层 z-index 与 `pointer-events` 分层**：
   - `<img>` 底层截图（`object-fit: contain`，由 `getContainedImageBox` [ScreenshotCanvas.tsx#L1182-L1208](../../src/components/ScreenshotCanvas.tsx#L1182-L1208) + `ResizeObserver` [L137-L139](../../src/components/ScreenshotCanvas.tsx#L137-L139) 精确计算内容区 `offsetLeft/offsetTop/width/height`）。
   - `.node-rect`（[L618-L662](../../src/components/ScreenshotCanvas.tsx#L618-L662)，[styles.css#L242-L261](../../src/styles.css#L242-L261)）：按 `support`（橙）→ `hit`（绿）→ `picked`（蓝）顺序渲染，`position: absolute; pointer-events: none`。
   - `.swipe-overlay`（[L663-L678](../../src/components/ScreenshotCanvas.tsx#L663-L678)，[workspace-google.css#L1047-L1195](../../src/styles/workspace-google.css#L1047-L1195)）：定位在 `imageBox` 矩形内，`z-index: 3; pointer-events: none`；内含边缘警示带 `.swipe-edge-bands`、`<svg class="swipe-overlay-svg">`（虚线箭头，均 `pointer-events: none`），以及两个 `<button class="swipe-handle">`（44×44px 命中热区、28×28px 视觉圆点、`z-index: 2`、`touch-action: none; pointer-events: auto`）。
   - `.screenshot-magnifier`（[L679-L687](../../src/components/ScreenshotCanvas.tsx#L679-L687), [L1019-L1067](../../src/components/ScreenshotCanvas.tsx#L1019-L1067)，[styles.css#L263-L332](../../src/styles.css#L263-L332)）：`z-index: 5; pointer-events: none`，2.6× 放大、154×154px 圆形视野，自带 `::before`/`::after` 十字准星、`.magnifier-coordinate` 快照像素徽章及 `MagnifierNodeRect` 放大节点框。
2. **放大镜选点坐标传递路径**：
   - `stage` 监听 `onPointerDown/Move/Up/Cancel`（[L221-L354](../../src/components/ScreenshotCanvas.tsx#L221-L354)）：受 `magnifierPickDisabled`（L226）与 2 秒空闲滚动放行 `nextTouchIsScrollRef`（L231，可被 `magnifierForceReady` 清零 L118-L126）控制。
   - 拖动起点由 `getDragStartLocalPoint`（[L1275-L1313](../../src/components/ScreenshotCanvas.tsx#L1275-L1313)）按 `visibleLocal ?? savedMagnifierLocalRef ?? fallbackLocal(pickedNode 中心或画布中心)` 计算，随后由 `computeRelativeDragLocalPoint`（[dragMagnifier.ts#L15-L40](../../src/lib/dragMagnifier.ts#L15-L40)）做**相对位移拖动**（手指不必压在准星上），实时更新 `magnifier` state，松手后通过 `onPointSelected(nextPoint)` 交给 `AndroidLiteApp.tsx#L1330` 的 `handlePointSelected`。
3. **滑动手柄触控隔离机制**：
   - 手柄 `handleSwipeHandlePointerDown`（[L429-L473](../../src/components/ScreenshotCanvas.tsx#L429-L473)）调用 `event.stopPropagation()` + `event.preventDefault()` 彻底阻断事件冒泡到 `stage`；同时对按钮本身 `try/catch setPointerCapture` + `window` 级 `pointermove/pointerup/pointercancel/touchend/touchcancel/blur/visibilitychange` 监听兜底（[L148-L190](../../src/components/ScreenshotCanvas.tsx#L148-L190)）+ 8 秒看门狗。
   - 拖动中用 `toClampedSnapshotPointFromClient`（[L1223-L1245](../../src/components/ScreenshotCanvas.tsx#L1223-L1245)）写入局部 `swipeDragPreview` 做 60fps 预览，**松手才回调 `onChangePixels`**，且手柄 `onClick` 阻止冒泡（[L1004-L1007](../../src/components/ScreenshotCanvas.tsx#L1004-L1007)）防止桌面模式误选点。
4. **`AndroidLiteApp.tsx` 的选点意图隔离**：
   - 已有 `canvasPickIntent: "normal" | "repick" | "addFeature"` 状态机（[L1335-L1368](../../src/components/AndroidLiteApp.tsx#L1335-L1368), [L4665-L4670](../../src/components/AndroidLiteApp.tsx#L4665-L4670)）；在滑动模式下已选触发节点时自动置 `magnifierPickDisabled={true}` 锁定画布滚动/防误重选，点击「重选节点 / + 加特征」再借 `magnifierForceReady={true}` 立即唤醒放大镜。

### 2.2 点击偏移新增「锚点框 + 落点十字准星/连线 + 放大镜精调」的 6 大冲突与风险

| 冲突/风险点 | 源码位置 | 冲突机制 | 改造建议 |
| --- | --- | --- | --- |
| **1. 手柄直接拖拽无放大镜，手指遮挡小目标** | [ScreenshotCanvas.tsx#L403-L427](../../src/components/ScreenshotCanvas.tsx#L403-L427) | 滑动手柄拖动直接用手指绝对坐标且不显示 `Magnifier`。但点击偏移的核心场景是精准对准自绘小关闭图标 `×`，手指压在十字准星上根本看不清 | 两种互补路径：① 新增落点精调意图直接复用 `Stage` 的 **2.6× 相对位移放大镜**（防手指遮挡，体验最一致）；② 若保留可拖拽落点手柄，拖动时同步驱动 `Magnifier` 显示落点 2.6× 视野（中心向上偏置或复用相对位移） |
| **2. 普通点击模式未锁画布，拖偏即顶掉锚点** | [AndroidLiteApp.tsx#L4666-L4670](../../src/components/AndroidLiteApp.tsx#L4666-L4670), [L1360-L1369](../../src/components/AndroidLiteApp.tsx#L1360-L1369) | 当前仅 `showSwipeUi` 时设置 `magnifierPickDisabled`；点击模式下 `handlePointSelected` 每次松手都会 `setPickResult(nextPick)` 并重算候选。一旦开启点击偏移，用户微调落点稍偏出 44px 手柄热区就会误触发重选锚点 | 开启点击偏移且已选锚点时，复用 `canvasPickIntent` 分流：普通触摸进入“精调落点”或仅允许手柄操作（锁死锚点重选），显式点击「重选锚点」才进入 `"repick"` 意图 |
| **3. `Magnifier` 仅绘 `NodeRect`，缺失锚点/落点视觉区分** | [ScreenshotCanvas.tsx#L1019-L1093](../../src/components/ScreenshotCanvas.tsx#L1019-L1093) | `buildMagnifierOverlayNodes` 只传入 `support/hit/picked` 矩形，放大镜中心十字默认代表“选节点位置”。偏移定落点时若不区分“锚点节点框”与“最终落点十字/偏移坐标”，用户易混淆自己正在选锚点还是定落点 | 放大镜支持传入当前交互语义提示（如徽章显示 `落点 x, y` 或相对偏移 `left/top`）并在叠加层保留锚点框与落点标记；图例（[AndroidLiteApp.tsx#L4690-L4719](../../src/components/AndroidLiteApp.tsx#L4690-L4719)）补充「锚点」「点击落点」图例项 |
| **4. `clamp` 截断掩盖存量/手写越界坐标** | [ScreenshotCanvas.tsx#L756-L759](../../src/components/ScreenshotCanvas.tsx#L756-L759), [L793-L796](../../src/components/ScreenshotCanvas.tsx#L793-L796) | 滑动几何换算用 `clamp((value / total) * size, 0, size)` 把越界坐标强夹回画布边界。对点击偏移，若存量或手写表达式算出屏幕外落点，悄悄夹回边缘会误导用户以为落点合法 | `buildPositionGeometry` 保留原始 `inBounds` 标志：屏幕内正常画十字准星+锚点中心到落点虚线；越界时在画布边界显示红色越界指示箭头/告警态，并与下方校验错误联动 |
| **5. 拖拽逐帧触发全树候选重算的性能风险** | [ScreenshotCanvas.tsx#L425-L426](../../src/components/ScreenshotCanvas.tsx#L425-L426), [regionCandidates.ts#L69-L89](../../src/lib/regionCandidates.ts#L69-L89), [L275-L370](../../src/lib/regionCandidates.ts#L275-L370) | 滑动已采用“画布本地 60fps preview + 松手提交 + `reapplySwipeDraftToCandidates` O(N) 轻量重算”防卡顿；但 `buildRegionCandidateCacheKey` 无 `positionDraft` 且尚无 `reapplyPositionDraftToCandidates` | 必须沿用“拖拽本地态预览、松手提交”+ `reapplyPositionDraftToCandidates` O(N) 轻量更新通道，严禁每帧重跑 `generateRegionSelectorCandidates` |
| **6. 2 秒空闲滚动冷却与双意图交互冲突** | [ScreenshotCanvas.tsx#L231-L235](../../src/components/ScreenshotCanvas.tsx#L231-L235), [L520-L526](../../src/components/ScreenshotCanvas.tsx#L520-L526) | `nextTouchIsScrollRef` 在松手 2 秒后放行下一次 Stage 触摸为 `pan-y` 滚动。若点击“定位落点”按钮唤醒放大镜而未设置 `magnifierForceReady`，首次触摸会变成滚屏；手柄元素则必须独立 `touch-action: none` 且不触发 Stage 冷却 | 落点手柄独立设 `touch-action: none` + `stopPropagation()`；按钮触发的「精调落点 / 重选锚点」均纳入 `canvasPickIntent !== "normal"` 以自动触发 `magnifierForceReady` |

### 2.3 Chromium 74 基线兼容约束清单

依据 [scripts/compat-rules.mjs](../../scripts/compat-rules.mjs)（`check:ui` 与 `check:compat` 共享规则源）及 [ADR-0003](../adr/0003-minimum-webview-chrome87-baseline.md)：

- **CSS 硬禁区（CI 自动拦截，除非包裹 `@supports`）**：`:has()`、`@container`、`dvh/svh/lvh`、`text-wrap`、`@starting-style`、`overflow: clip`、`aspect-ratio`、`@layer`、`oklch/oklab/lab/lch`、`:is()/:where()`、`subgrid`（[compat-rules.mjs#L17-L29](../../scripts/compat-rules.mjs#L17-L29)）。
- **CSS 布局降级注意点（Chrome 74 不支持，虽未进硬禁表但会导致错位）**：不要依赖 `inset: 0`（Chrome 87）、flex `gap`（Chrome 84）、`min()/max()/clamp()`（Chrome 79）实现覆盖层关键居中定位；参考 `.swipe-overlay` / `.swipe-handle`（[workspace-google.css#L1091-L1157](../../src/styles/workspace-google.css#L1091-L1157)），使用显式 `top/right/bottom/left` 与 `margin-left: -22px; margin-top: -22px` 实现 44px 热区居中。
- **JS API 硬禁区**：禁用 `.at()`、`Object.hasOwn()`、`structuredClone()`、`.findLast()`、`.toSorted/.toReversed/.toSpliced()`、`Object/Map.groupBy()`、`Promise.withResolvers()`、`Array.fromAsync()`、`AbortSignal.timeout/any()`、`Promise.allSettled()`、`.replaceAll()`（[compat-rules.mjs#L35-L120](../../scripts/compat-rules.mjs#L35-L120)）。
- **SVG 与 WebView PointerCapture 约束**：
  - 若使用 `<svg>` 绘制锚点中心到点击落点的连线/准星，需设 `pointer-events: none`、`overflow: visible`，且若使用 `<marker>` 应避免全局固定 `id` 冲突（当前 [ScreenshotCanvas.tsx#L889](../../src/components/ScreenshotCanvas.tsx#L889) 已占用 `id="gkd-swipe-arrowhead"`）。
  - Android WebView 在系统手势打断或页面切换时可能丢弃 `pointerup` 或拒绝 `setPointerCapture`：新增落点拖拽手柄必须复用 [ScreenshotCanvas.tsx#L148-L190](../../src/components/ScreenshotCanvas.tsx#L148-L190) 的 `try/catch setPointerCapture` + `window` 全局释放兜底 + 8 秒看门狗模式。

---

## 三、本地候选生成、排序、场景预设与多快照验证冲突点

### 3.1 本地候选引擎隐含“可点小按钮”假设全景盘点

在点击偏移模式下，用户选中的**锚点节点（Anchor Node）**经常是：① 不可点击的 `TextView`/提示标签；② 面积 >20%/35%/85% 的弹窗根容器、卡片 `ViewGroup` 或广告大图；③ 甚至带有广告遮罩/CTA 关键词但真正关闭 `×` 画在角落且无独立节点的容器。现有引擎仅在 `isSwipeMode` 下解除了这些限制，对点击偏移存在以下 **8 处系统性冲突**：

| 模块与函数 | 精确位置 | 当前隐含假设 | 对点击偏移模式的破坏性后果 | 建议分流方式 |
| --- | --- | --- | --- | --- |
| **`selectorStrategies.ts`<br>`SWIPE_SKIPPED_STRATEGIES` 等** | [selectorStrategies.ts#L56-L94](../../src/lib/selectorStrategies.ts#L56-L94), [L578-L615](../../src/lib/selectorStrategies.ts#L578-L615), [L785-L838](../../src/lib/selectorStrategies.ts#L785-L838), [L1262-L1290](../../src/lib/selectorStrategies.ts#L1262-L1290) | 仅 `isSwipeMode` 跳过 `clickableAncestorFallback`、`clickParentDirectChildText`、`clickParentByChildIdVid`、`adContainerSkipFallback`；`visibleNodeFallback`（L605）在有 `clickableAncestor` 时直接弃用锚点自身 | **严重偏移 Bug**：上述 `@` 抬升策略会把命中节点从用户选的锚点（如 `TextView`）替换成外层可点击父容器，**导致 `left/top/width/height` 坐标系基准剧变，按原锚点算好的相对 `position` 彻底点歪！** | 点击偏移模式（尤其是 `anchor === "node"`）下应同样跳过 `@` 抬升类策略，保证最终命中节点严格锁定用户选定的锚点边界；并解除 `visibleNodeFallback` 对 `clickableAncestor` 的排斥 |
| **`regionCandidates.ts`<br>`findSameRegionNodes` / `visualTargetRank`** | [regionCandidates.ts#L531-L554](../../src/lib/regionCandidates.ts#L531-L554), [L677-L720](../../src/lib/regionCandidates.ts#L677-L720), [L811](../../src/lib/regionCandidates.ts#L811) | 非 swipe 模式下，`findSameRegionNodes`（L545）优先 `clickable=true`；`visualTargetRank`（L705-L711）在 `pickedNode` 不可点时把视觉摞里带 `skip/close/cancel` 的可点击节点强行提到 rank 0 压过精确命中 `pickedNode` 的候选 | 候选排名把非锚点节点推到第 1 位，若该节点边界与 `pickedNode` 不完全一致，相对 `position` 会偏离预期落点；且 `findCompactVisualRegion`（L811）限制面积 `<=18%` | 点击偏移模式下对齐 `isSwipeMode`：优先精确命中 `pickedNode`（锚点自身），不因 `clickable=true` 把其他同框节点强提至锚点之前 |
| **`nodePicker.ts`<br>`getNodeSelectionOptions` / `findNodesByPoint`** | [nodePicker.ts#L51-L65](../../src/lib/nodePicker.ts#L51-L65), [L194-L233](../../src/lib/nodePicker.ts#L194-L233), [L336-L345](../../src/lib/nodePicker.ts#L336-L345) | `findNodesByPoint` 剔除祖先容器、按面积升序返回最小最深子节点；`getNodeSelectionOptions`（L64）直接过滤面积 `>=95%` 的整屏节点（`isWholeScreenNode`） | 用户想以全屏/大半屏广告根容器或弹窗外层 `ViewGroup` 作为偏移锚点时，点选会被下钻到内部小文字/图标，且消歧列表里整屏容器被隐藏 | 点击偏移选锚点阶段提供“向上选父容器”快捷操作（利用 `pickResult.ancestors`），或在偏移模式下允许选择大容器/整屏根容器作为锚点 |
| **`actionPlan.ts`<br>`buildActionPlan` / `applyActionPlanToRule`** | [actionPlan.ts#L141-L164](../../src/lib/actionPlan.ts#L141-L164), [L237-L242](../../src/lib/actionPlan.ts#L237-L242), [L337-L363](../../src/lib/actionPlan.ts#L337-L363) | ① 非 swipe 且 `!targetNode.attr.clickable` 推入 `"默认使用 clickCenter 坐标点击"` 风险文案并扣 **`rankAdjustment -= 12`**（L161-163）；② `isDangerousActionNode(targetNode)` 一刀切扣 **`-60`**（L237-242）；③ `applyActionPlanToRule`（L361）无法从 `actionPlan` 写入 `position` | ① 锚点无需可点击，`-12` 会错误压低精确锚点；② 以广告大图容器作锚点偏到角落关闭时会被 `-60` 误杀；③ `actionPlan` 无法装配 `position` | ① 在 `RuleActionPlan` 增加 `position?: GkdPosition`；② 点击偏移启用时按 Ticket 01 结论决定默认 `action`（如 `clickCenter` 或 `longClickCenter`），跳过不可点击 `-12` 降权；③ 危险目标检查应**对落点 `(x, y)` 命中的真实控件评估**，而非盲目惩罚锚点节点 |
| **`riskScoring.ts`<br>`addClickableScore` / `addBoundsScore` / `addAdContextScore` / `addAdSdkOverlayScore` / `addTextRiskScore`** | [riskScoring.ts#L165-L298](../../src/lib/riskScoring.ts#L165-L298), [L318-L442](../../src/lib/riskScoring.ts#L318-L442), [L484-L512](../../src/lib/riskScoring.ts#L484-L512) | ① `addClickableScore`（L277）仅豁免 `swipe`；`clickCenter` 仍扣 **`-8`**，省略 `action` 直接扣 **`-22`**；② `addBoundsScore`（L243-267）对面积 `>20%/-18`、`>35%/-35`、`>85%/-60` 重罚；③ `addTextRiskScore` / `addAdSdkOverlayScore` / `addAdContextScore` 仅豁免 `swipe`，对广告遮罩/热区/CTA 锚点重扣 **`-90`**；④ 仅有 `addSwipeGuardrailScore`，无 `position` 求值越界/硬编码像素扣分 | **最严重的本地误杀源**：以不可点击文案或弹窗/广告大容器作为偏移锚点时，候选分直接跌破 50 被判 `high` 风险；同时如果落点真的越界或落到危险下载按钮上，评分系统完全盲区 | 识别 `Boolean(rule.position)`（有效点击偏移规则）：① `addClickableScore` 豁免锚点不可点扣分（前提动作与 `position` 兼容，若 `clickNode + position` 则应重罚 `-50`）；② `addBoundsScore` 参考 `swipe` 的 `node` 锚点分支（L193-222），仅惩罚无语义整屏容器；③ 遮罩/热区/CTA 惩罚改为检查 **`pickNodeAtPoint(snapshot, { x, y })` 落点处真实控件**；④ 新增 `addPositionGuardrailScore`（求值失败/越界 `-50`、屏幕轴写死绝对像素 `-8`） |
| **`rankFeatures.ts`** | [rankFeatures.ts#L17-L180](../../src/lib/rankFeatures.ts#L17-L180) | 特征集围绕点击目标本身（`clickedClickableAncestor`、`targetClickable`、`targetAreaRatio`） | 仅用于离线排序模型训练与对照，点击偏移下不含位置特征 | 短期只需确保 `regionCandidates` 排序不受旧点击偏置主导，长期若重训排序器需加 `hasPosition` 特征 |
| **`candidateGuidance.ts` / `authoringPreview.ts` / `CandidateDrawer.tsx`** | [candidateGuidance.ts#L12-L75](../../src/lib/candidateGuidance.ts#L12-L75), [authoringPreview.ts#L34-L95](../../src/lib/authoringPreview.ts#L34-L95), [CandidateDrawer.tsx#L52-L60](../../src/components/CandidateDrawer.tsx#L52-L60) | 仅识别 `swipe` 与 `swipeArg`，不摘要 `position`；`candidateGuidance` 对含 `shade/mask` 或倒计时文本的锚点给出点击类警告 | 候选卡片、抽屉与规则预览中完全看不出规则带了 `position` 偏移，用户难以分辨“直接点击”与“偏移点击” | 新增统一 `formatPositionSummary(position, snapshot?, anchorNode?)` 供三处及 `AndroidLiteApp.tsx#L7658` 的 `formatCandidateAction` / `RuntimeSummary` 复用 |
| **`ruleDraft.ts`<br>`findWebViewActionCandidate`** | [src/lib/ruleDraft.ts#L94-L113](../../src/lib/ruleDraft.ts#L94-L113) | 仅 L99 写 `if (primary.rule.action === "swipe") return primary;` | 若带 `position` 的主候选命中 `stableResourceSemantic` 且兜底存在 `adContainerSkipFallback`，会被静默替换掉导致 `position` 丢失 | L99 扩展为 `if (primary.rule.action === "swipe" || primary.rule.position) return primary;` |

### 3.2 `multiSnapshotValidation.ts` 与 `selectorMatcher.ts` 对 `position` 的支持缺口

1. **`multiSnapshotValidation.ts`（[L123-L130](../../src/lib/multiSnapshotValidation.ts#L123-L130), [L172-L211](../../src/lib/multiSnapshotValidation.ts#L172-L211)）**：
   - 正例校验时仅调用 `findSwipeTrajectoryFailure` 对 `action === "swipe" || swipeArg` 做跨快照分辨率求值与越界检查；**对 `rule.position ?? group.position` 完全不检查**。
   - **后果**：在多张不同分辨率/横竖屏/不同弹窗尺寸的正例快照上验证点击偏移规则时，即使 `position` 算出的 `(x, y)` 已飞出屏幕外或表达式除零，当前仍显示绿色的 `pass`！
   - **改造低成本**：仿照 `findSwipeTrajectoryFailure` 增加 `findClickPositionFailure(app, snapshot, ruleValidations)`，遍历 `result.status === "satisfied" && result.clickNodes.length > 0` 的规则，取 `effectivePosition = context.rule.position ?? context.group.position`，若存在则调用 `buildCoordinateEnv(snapshot, result.clickNodes[0])` + `evaluateGkdPosition(effectivePosition, env)`，求值失败或 `!inBounds` 时将 `verdict` 置为 `"fail"` 并给出明确越界像素与屏幕尺寸提示（同时对 `clickNode`/`longClickNode` + `position` 也可给出明确提示）。
2. **`selectorMatcher.ts`（[L366-L401](../../src/lib/selectorMatcher.ts#L366-L401)）**：
   - `validateRule` 仅负责求值选择器并产出 `clickNodes` / `supportNodes`，对点击偏移的锚点匹配本身可完全复用；仅 L374 报错文案写死 `"末项点击目标未命中"`（UI 展示层按需区分“锚点节点”语义即可）。

---

## 四、AI 链路、流程与存量规则编辑现状

### 4.1 AI 契约、提示词与多轮反馈循环

1. **`src/lib/aiRuleContract.ts`（[L3-L63](../../src/lib/aiRuleContract.ts#L3-L63), [L145-L164](../../src/lib/aiRuleContract.ts#L145-L164)）**：
   - 基础契约 `AI_RULE_OUTPUT_CONTRACT` 与示例 `AI_RULE_OUTPUT_EXAMPLE` **完全未提及 `position`**，且 L14 声明“字段名和值类型必须与下面示例一致”；仅有 `AI_SWIPE_RULE_CONTRACT`（L71）反面声明滑动禁用 `position`。
   - `getAiRuleOutputContract` / `getAiRuleOutputExample` 只有 `{ includeSwipe?: boolean }` 开关；需参照滑动的零污染按需注入模式，增加 `includePosition?: boolean` 及对应的 `AI_POSITION_RULE_CONTRACT` / `AI_POSITION_RULE_EXAMPLE`（写明 6 键语义、9 变量表达式、禁 `null` 键、锚点无需 `clickable=true`、与 `action` 的合法搭配，以及区分“选择器禁止 `[left=...]` 像素过滤”与“规则级 `position` 相对比例表达式”）。
2. **`src/lib/helpPrompt.ts`（[L52-L98](../../src/lib/helpPrompt.ts#L52-L98), [L257-L295](../../src/lib/helpPrompt.ts#L257-L295), [L407-L430](../../src/lib/helpPrompt.ts#L407-L430), [L568-L602](../../src/lib/helpPrompt.ts#L568-L602)）**：
   - `GKD_RULE_HARD_RULES`（L56, L62）禁止固定像素坐标，但未解释允许使用规则级相对 `position`；
   - 不可点击警示（L407-L430）仅用 `if (isSwipeMode)` 分流，点击偏移模式下会错误注入 `"⚠️ 【关键警示】...必须用 @ 抬升父容器 / 设 action: 'clickCenter'"`，诱导 AI 改换锚点破坏坐标基准；
   - `formatRuleSettingsLines`（L568-L602）只序列化 `swipeDraft`，不输出用户选定的点击偏移参考坐标、锚点边界与落点像素。注意：**新增的偏移参考段落必须放在 `"应用信息："` 之后**，以确保 [src/lib/aiModel.ts#L1830-L1846](../../src/lib/aiModel.ts#L1830-L1846) 的 `trimHeaderPreservingCriticalFacts` 在超长裁剪时保留关键事实而不截断！
3. **`src/lib/aiModel.ts`（[L127-L280](../../src/lib/aiModel.ts#L127-L280), [L346-L350](../../src/lib/aiModel.ts#L346-L350), [L1324-L1431](../../src/lib/aiModel.ts#L1324-L1431), [L2613-L2686](../../src/lib/aiModel.ts#L2613-L2686), [L2794-L2819](../../src/lib/aiModel.ts#L2794-L2819), [L3079-L3121](../../src/lib/aiModel.ts#L3079-L3121)）**：
   - **解析透传现状（好消息）**：`normalizeGroupDraft`（L3084-L3089）与 `normalizeRuleDraft`（L3108-L3120）使用 `{ ...value }` 展开，**不会剥离 AI 输出的 `position`**；`normalizeCandidate`（L3003）直接跑 `validateAppRuleDraft(..., { strict: true, validateSelectors: true })`。
   - **缺失能力 1（原地微调 AI 候选）**：滑动有 `AiRuleCandidate.originalSwipeArg`（L127）、`collectCandidateSwipeSummaries`（L169）、`overrideAiCandidateSwipeArg`（L219，注意 L247 会在切滑动时 `delete nextRule.position`）与 `restoreAiCandidateSwipeArg`（L261）；点击偏移目前没有对应的 `originalPosition` / `collectCandidatePositionSummaries` / `overrideAiCandidatePosition` / `restoreAiCandidatePosition`。
   - **缺失能力 2（系统提示词）**：`buildSystemPrompt`（L2794）仅支持 `(mode, includeSwipe)`，未支持 `includePosition`。
   - **严重冲突（反馈历史“禁复现 selector”）**：`AiFeedbackHistoryItem`（L346-L348）、`formatFeedbackHistoryForPrompt`（L1378-L1423）、`buildExternalFeedbackPrompt`（L2613-L2686）与 [src/lib/authoringFeedback.ts#L61-L109](../../src/lib/authoringFeedback.ts#L61-L109) 仅对滑动手势类反馈（`swipe-no-effect`/`swipe-wrong-direction`/`swipe-loop`）开放“允许保留已验证命中的 `matches`，集中调参”。对于点击偏移规则，反馈既**不回传 `position` 字段**，也没有“锚点命中但点击落点偏了”的类别，导致模板（[aiModel.ts#L1411](../../src/lib/aiModel.ts#L1411), [L2684](../../src/lib/aiModel.ts#L2684)）强硬要求“严禁重复已被证实失败的 selector”，反而逼 AI 放弃正确的锚点！
4. **Few-shot 语料**：[src/data/distilledFewShot.json](../../src/data/distilledFewShot.json) 经 `git grep` 核实，当前**不含任何 `position` 案例**。

### 4.2 AI 验靶、自动返修、去重与面板卡片

1. **`src/lib/aiCandidateVerification.ts`**：
   - **已就绪底座**：
     - `getEffectivePosition`（[L129-L134](../../src/lib/aiCandidateVerification.ts#L129-L134)）已支持规则级优先、缺省继承组级；
     - **`candidateCoreFingerprint`（[L1966-L2001](../../src/lib/aiCandidateVerification.ts#L1966-L2001)）已完整纳入组级 `group.position`（L1975）与规则级 `rule.position`（L1988）**（经 `normalizeSwipeArgForCompare` 规范化），因此同选择器、不同 `position` 的 AI 候选**不会被 `deduplicateCandidatesByRule` 静默吞掉**；
     - `repairAiCandidate`（[L1024-L1160](../../src/lib/aiCandidateVerification.ts#L1024-L1160)）使用 `{ ...rule }` 展开，修 `vid/id`、`fastQuery`、`matchRoot` 时**完整保留 `position`**。
   - **5 大验靶与返修缺口**：
     1. **`verifyRule`（[L465-L500](../../src/lib/aiCandidateVerification.ts#L465-L500)）跳过非滑动 `position` 静态验靶**：既不调用 `evaluateGkdPosition` 检查落点是否越界/除零，也不报 `clickNode`/`longClickNode`/`back`/`none` 混带 `position` 失败。
     2. **`wrong_target` 判定口径未兼容偏移场景（[L458-L463](../../src/lib/aiCandidateVerification.ts#L458-L463)）**：当用户选的是锚点而 AI 选用同弹窗内另一个更稳的锚点并重算相对 `position` 时，按视觉摞判 `wrong_target` 会误杀；当用户画布指定了落点坐标时，还需核对 `evaluateGkdPosition` 算出的落点与用户意图落点是否一致。
     3. **`assessAiAutoRepairNeed`（[L1609-L1675](../../src/lib/aiCandidateVerification.ts#L1609-L1675)）与 `executionReadinessAdjustment`（[L2227-L2282](../../src/lib/aiCandidateVerification.ts#L2227-L2282)）双重失配**：
        - 一方面**漏检** `position` 越界、求值失败与 `clickNode + position` 冲突，不会触发自动返修；
        - 另一方面对带 `position` 的规则，若锚点不可点击且 `action` 省略/非 `clickCenter` 会误扣 `-30` 并触发返修，若锚点是大容器（`>35%`）/遮罩/广告热区或带正向 CTA 文案会误扣 **`-40` / `-45`** 并触发返修！
     4. **`buildAiStaticFailurePrompt`（[L1865-L1964](../../src/lib/aiCandidateVerification.ts#L1865-L1964)）**：`machineHint`（L1745、L1944、L2033）不含 `position`；L1952 修复指令仍只按 `involvesSwipe` 二分，会把点击偏移错误导向 `@` 抬升父容器。
2. **`src/components/AndroidAiShared.ts` & `src/components/AndroidAiPanel.tsx`**：
   - `AndroidAiShared.ts#L97-L112` 的 `isAiCandidateImported` 已传递 `position: rule.position` 给 `wasSelectorImported`（注：若 `position` 写在组级，L108 与 `AndroidLiteApp.tsx#L5636` 均漏读 `group.position`，应改用 `rule.position ?? group.position`）。
   - `AndroidAiPanel.tsx`（[L331-L450](../../src/components/AndroidAiPanel.tsx#L331-L450)）：卡片仅展示 `swipeArg` 摘要（L424-L432）、微调徽章（L433-L450）并阻断 `swipeHardErrors`（L374-L392）；**对含 `position` 的 AI 候选完全没有摘要展示、画布预览联动、原地微调恢复以及复制/加测试前的越界门禁**。

### 4.3 条件编辑器、订阅规则库与多步流程（Flow）现状

1. **条件编辑器（[src/lib/conditionEditor.ts](../../src/lib/conditionEditor.ts) & [src/components/ConditionEditor.tsx](../../src/components/ConditionEditor.tsx)）**：
   - **已放行不截断**：`conditionEditor.ts` 已将 `"position"` 列入 `RULE_FIELDS`（L93）与 `RULE_PASSTHROUGH_FIELDS`（L108），并在 `executionValueSupported`（L658-L660）允许非数组对象，且 `applyConditionEditorDraft`（L264）用 `{ ...candidate.rule, matches }` 无损保留 `rule.position`。
   - **遗漏与只读限制**：
     - `RULE_CONTENT_FIELDS`（L111-L122）、`ACTION_PLAN_FIELDS`（L124-L135）、`actionPlanFromRule`（L560-L574）与 `preservedRuleFields`（L646-L654）均**不含 `"position"`**；目前是 `ConditionEditor.tsx#L127-L131` 手动打补丁把 `"position"` 拼进 `readOnlyRuleFields`。一旦 `RuleActionPlan` 正式引入 `position`，必须把 `"position"` 补齐进这四处，否则 `createConditionEditorModel` 会漏检不一致或丢失 `actionPlan.position`。
     - `ConditionEditor.tsx#L46` 与 `L164-L171` 将 `position` 标为 `"自定义坐标（只读）"` 并直接 `JSON.stringify` 裸显，缺少人话摘要和画布微调指引（且在 Android 发行版中 `ARCHIVED_RELEASE_UI.locatorEditor: false` [AndroidLiteApp.tsx#L353](../../src/components/AndroidLiteApp.tsx#L353) 默认隐藏该组件，主交互入口应在画布下方紧凑条）。
2. **订阅规则库（[src/lib/subscriptionLibrary.ts](../../src/lib/subscriptionLibrary.ts) & [src/components/SubscriptionLibrary.tsx](../../src/components/SubscriptionLibrary.tsx)）**：
   - **无截断/无丢失**：`parseLibrarySubscription`（L25-L47）、`inspectLibraryGroup`（L124-L158）、`normalizeLibraryRule`（L208-L223）全部使用对象展开且仅校验 `assertFiniteJson`（L247-L249），规则级与组级 `position` 在缓存、预览、复制、测试、追加导入链路**100% 原样保留**。
   - **回显与编辑缺口**：`SubscriptionLibrary.tsx`（L289-L305）只渲染组名、规则数、禁用标签和折叠的 `<details>查看规则原文</details>`（原始 JSON5），**既无 `position` 徽章/摘要提示，也不支持将存量 `position` 规则载入工作区画布进行可视化复核或二次微调**。
3. **多步流程（Flow）与持久化（[src/types/flowDraft.ts](../../src/types/flowDraft.ts)、[src/lib/flowDraft.ts](../../src/lib/flowDraft.ts)、[src/lib/androidLiteFlow.ts](../../src/lib/androidLiteFlow.ts)、[src/components/AndroidLiteApp.tsx](../../src/components/AndroidLiteApp.tsx)）**：
   - **规则装配透传**：`FlowRuleStep` 每步独立持有 `ruleSettings` 与 `selectedCandidate`，`createFlowRule`（[flowDraft.ts#L181-L200](../../src/lib/flowDraft.ts#L181-L200)）用 `{ ...step.selectedCandidate.rule, key, name, preKeys }` 展开，只要候选 `rule` 含 `position` 即可无损合入多步 `AppRuleDraft`。
   - **4 处缺口**：
     1. **Flow 步骤无持久化**：`flowSteps`（[AndroidLiteApp.tsx#L448](../../src/components/AndroidLiteApp.tsx#L448)）为纯内存态；单步 `SnapshotWorkspaceMemory`（[L358-L362](../../src/components/AndroidLiteApp.tsx#L358-L362)）仅持久化 `{ point, nodeId, selectedCandidateId }`，不保存 `ruleSettings` / `swipeDraft` / 未来 `positionDraft`（仅已加入 `inlineRuleTesting` 的测试项 `app` 与 `customScenarios` 落盘 `nativePrefs`）。
     2. **步骤徽章缺失**：`formatFlowStepActionBadge`（[AndroidLiteApp.tsx#L6348-L6363](../../src/components/AndroidLiteApp.tsx#L6348-L6363)）只区分 `"点击"` / `"滑动"`，不展示某步是否启用了偏移坐标。
     3. **下发前门禁缺失**：`validateFlowSwipeStepsBeforeAction`（[AndroidLiteApp.tsx#L1908-L1943](../../src/components/AndroidLiteApp.tsx#L1908-L1943)）只校验滑动步骤，不校验含偏移坐标的步骤是否完整或越界。
     4. **多步 Prompt 未分流**：`buildFlowHelpPrompt`（[flowDraft.ts#L78-L167](../../src/lib/flowDraft.ts#L78-L167)）与 `formatStepForPrompt`（[L212-L274](../../src/lib/flowDraft.ts#L212-L274)）仅判断 `step.ruleSettings.action === "swipe"`，点击偏移步骤会掉入不可点击警示并诱导 AI 使用 `@` 抬升。

---

## 五、改造建议清单（按依赖顺序与优先级）

### P0（底座与门禁——先定契约再动 UI 与 AI）
1. **抽离共享坐标底座并补齐一等类型**：
   - 在 [src/types/ruleDraft.ts](../../src/types/ruleDraft.ts) 为 `RuleSettings` 新增点击偏移草稿字段（如 `positionDraft?: ClickPositionDraftConfig`），为 `RuleActionPlan` 新增 `position?: GkdPosition`。
   - 从 [src/lib/swipeExpression.ts](../../src/lib/swipeExpression.ts) / [src/lib/swipeGuardrails.ts](../../src/lib/swipeGuardrails.ts) 抽离或补齐单点通用 API：`detectPositionAnchor(pos)`、`pixelToGkdPosition(point, anchor, env)`、`normalizeGkdCoordForCompare`（保留 `normalizeSwipeArgForCompare` 别名）、导出 `cleanPosition` 与 `buildCoordinateEnv`，并新增 `resolvePositionDraft`、`evaluatePositionGuardrails`、`formatPositionSummary`、`collectAppDraftPositionHardErrors`。
2. **补齐 `gkdRuleValidation.ts` 跨字段联动与门禁**：
   - 将 `validateActionSwipeLinkage` 扩展为 `validateActionCoordLinkage`，依据 Ticket 01 的 GKD 上游实测结论，严格拦截 `clickNode`/`longClickNode`/`back`/`none` 混带 `position`（以及确定默认 `click`/`longClick` 搭配 `position` 的合法性口径），并考虑同轴多键遮盖告警。
   - 将 `collectAppDraftPositionHardErrors` 接入 [AndroidLiteApp.tsx](../../src/components/AndroidLiteApp.tsx)（`validateSwipeDraftForApp`、`verifyCandidateBeforeTestZone`、Flow 步骤校验）与 [AndroidAiPanel.tsx](../../src/components/AndroidAiPanel.tsx) 复制/加测试门禁，防止越界或除零的 `position` 进入测试区。
3. **补齐 `multiSnapshotValidation.ts` 跨快照 `position` 求值与越界判定**：
   - 在 `evaluateMultiSnapshotSample` 中并列新增 `findClickPositionFailure`，对命中的 `position` 规则按当前快照分辨率做 `evaluateGkdPosition` 验界。

### P1（本地候选引擎与画布交互——消除核心冲突）
4. **本地候选引擎点击偏移分流（对齐滑动分流架构）**：
   - [src/lib/actionPlan.ts](../../src/lib/actionPlan.ts)：支持 `positionDraft` 装配到 `actionPlan.position` 并在 `applyActionPlanToRule` 中透传；偏移模式下豁免不可点击 `-12` 降权与锚点危险词 `-60` 误杀，危险检测改查落点处节点。
   - [src/lib/ruleDraft.ts](../../src/lib/ruleDraft.ts)：`findWebViewActionCandidate`（L99）放行 `Boolean(primary.rule.position)`，防兜底覆盖。
   - [src/lib/selectorStrategies.ts](../../src/lib/selectorStrategies.ts) & [src/lib/regionCandidates.ts](../../src/lib/regionCandidates.ts)：点击偏移模式下跳过 `@` 抬升类策略与同框 `clickable` 强提，确保锚点边界稳定；`buildRegionCandidateCacheKey` 纳入偏移开关并新增 `reapplyPositionDraftToCandidates` O(N) 轻量更新通道。
   - [src/lib/riskScoring.ts](../../src/lib/riskScoring.ts)：对含 `position` 规则豁免锚点 `clickable=false` / 大容器 / 遮罩热区误罚，改为检查落点 `(x, y)` 处真实控件风险，并新增 `addPositionGuardrailScore`。
5. **画布落点叠加层与放大镜精调隔离（严格守 Chromium 74 基线）**：
   - 在 [src/components/ScreenshotCanvas.tsx](../../src/components/ScreenshotCanvas.tsx) 新增 `positionOverlay`（锚点框 + 锚点中心到落点虚线 + 44×44px 落点十字准星手柄 + 越界红标指示，CSS 避开 `inset`/`gap`/`clamp` 关键定位与所有 Chrome >74 禁区）。
   - 在 [src/components/AndroidLiteApp.tsx](../../src/components/AndroidLiteApp.tsx) 复用 `canvasPickIntent` 锁定锚点防误重选，并为落点精调提供 **2.6× 相对位移放大镜模式**（避免手指遮挡小按钮），拖动本地 60fps 预览、松手提交。

### P2（AI 链路、存量回显与细节补齐）
6. **AI 契约、验靶、自动返修与反馈调参闭环**：
   - [src/lib/aiRuleContract.ts](../../src/lib/aiRuleContract.ts) & [src/lib/helpPrompt.ts](../../src/lib/helpPrompt.ts) & [src/lib/flowDraft.ts](../../src/lib/flowDraft.ts)：按需注入 `AI_POSITION_RULE_CONTRACT` / 示例与偏移上下文（置于 `"应用信息："` 之后），取消点击偏移下的 `@` 抬升警示。
   - [src/lib/aiCandidateVerification.ts](../../src/lib/aiCandidateVerification.ts)：在 `verifyRule`、`assessAiAutoRepairNeed`、`executionReadinessAdjustment`、`buildAiStaticFailurePrompt` 中接入 `evaluatePositionGuardrails`，并豁免锚点不可点/大容器误罚。
   - [src/lib/aiModel.ts](../../src/lib/aiModel.ts) & [src/lib/authoringFeedback.ts](../../src/lib/authoringFeedback.ts)：新增 `position` 原地微调/恢复（`originalPosition`）、反馈历史回传 `position`、新增“点击落点偏了（可保留锚点 selector，仅调 `position`）”反馈类。
7. **存量与展示补齐**：
   - [src/lib/conditionEditor.ts](../../src/lib/conditionEditor.ts) & [src/components/ConditionEditor.tsx](../../src/components/ConditionEditor.tsx)：把 `"position"` 补齐进 `RULE_CONTENT_FIELDS` / `ACTION_PLAN_FIELDS` / `actionPlanFromRule` / `preservedRuleFields`，替换裸 JSON 打印为人话坐标摘要与画布微调引导。
   - [src/components/AndroidAiShared.ts](../../src/components/AndroidAiShared.ts#L108) & [src/components/AndroidLiteApp.tsx](../../src/components/AndroidLiteApp.tsx#L5636)：`wasSelectorImported` 补读组级继承 `rule.position ?? group.position`；`AndroidAiPanel.tsx` / `CandidateDrawer.tsx` / `authoringPreview.ts` / Flow 步骤徽章统一展示 `position` 摘要；`customScenario.ts` 按需补 `position` 解析。
