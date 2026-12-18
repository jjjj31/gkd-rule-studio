# GKD Rule Studio 滑动规则（`action: "swipe"` + `swipeArg`）代码库扩展点与假设冲突盘点

- **审计日期**：2026-12-15
- **审计范围**：`src/` 前端核心逻辑与 Android 交互层（未改动任何产品代码）
- **图谱与源码依据**：通过 `code-review-graph` MCP 检索（仓库根目录，图谱提交 `79d1436c4759eab014afe72f3ab7d2f03c57d16f` 与当前 `HEAD` 一致，3,746 节点 / 41,406 边）并逐文件核验源码行号。
- **关联 Ticket**：[02-codebase-swipe-extension-points.md](../tickets/swipe-rule-support/02-codebase-swipe-extension-points.md)

---

## 执行摘要

当前代码库对 `action: "swipe"` 仅停留在**枚举白名单和部分透传层兼容**（如 `gkdCapabilities.ts`、`ruleSettings.ts` 的 `RULE_ACTION_NAMES`、`gkdRuleValidation.ts` 的 `RULE_FIELDS`/`ACTION_NAMES`、`testSubscription.ts` 的 `ruleFingerprint`、`aiCandidateVerification.ts` 的 `NON_CLICK_ACTIONS`），但在**类型建模、参数透传、校验边界、本地动作计划与风险评分、条件编辑器、画布触控以及 AI 提示词/去重**上广泛存在“规则 = 点击”的隐含假设：

1. **全链路缺失 `swipeArg` 一等类型建模**：`RuleSettings`、`RuleDraft`、`RuleActionPlan` 均无 `swipeArg`（与 `position`）字段；本地生成链路（`createRuleDraft` → `buildActionPlan` → `applyActionPlanToRule`）与工作区场景设置面板均无法表达或透传 `swipeArg`。而订阅库、AI 解析与 `testSubscription` 依赖 `{ ...value }` 对象展开才意外保留了运行时字段。
2. **结构校验存在明显宽松漏洞与缺漏**：`checkOptionalSwipeArg` 将 `end` 视为可选、允许 `duration <= 0`、不校验 `action === "swipe"` 与 `swipeArg` 的跨字段联动，且 `strict: true` 不会拦截 `swipeArg`/`position` 内部的非法子键（如 `startX`/`from`/`to`）。
3. **本地评分与动作计划对非点击/大容器目标系统性惩罚**：`actionPlan.ts` 仍会为不可点击目标写入 `clickCenter` 风险提示并扣 `-12`；`riskScoring.ts` 的 `addClickableScore` 未豁免 `swipe`（不可点击目标直接扣 `-22`），`addBoundsScore` 对全屏/大容器锚点重扣 `-35 ~ -60`，`conditionEditor.ts` 的白名单会直接拒绝任何含 `swipeArg` 的候选。
4. **截图画布与滑动拖拽存在四类直接事件冲突**：`ScreenshotCanvas.tsx` 在容器层 `setPointerCapture` 捕获全部指针、使用相对位移拖动放大镜，且包含 2 秒空闲后将下一次触摸切换为 `touch-action: pan-y` 的滚动放行机制（`nextTouchIsScrollRef`）；叠加可拖拽起终点圆点若不隔离冒泡与冷却状态，极易触发放大镜劫持或首次拖动误滚动页面。
5. **AI 链路存在自相矛盾的提示词与静默丢弃 bug**：`aiRuleContract.ts` 未文档化 `swipeArg` 字段；`helpPrompt.ts` 与 `flowDraft.ts` 对 `clickable=false` 节点无条件注入“必须 `@` 抬升或设 `action: "clickCenter"`”的警示；更隐蔽的是 `aiCandidateVerification.ts` 的 `candidateCoreFingerprint` 遗漏了 `swipeArg`，会导致同选择器、不同滑动参数的多条 AI 候选在自动返修去重时被**静默吞掉**。

---

## 一、类型定义、草稿装配与序列化链路

### 1.1 各模块对 `swipe` / `swipeArg` 的现状矩阵

| 模块与符号 | 位置 | `action: "swipe"` | `swipeArg` 现状 | 行为说明（透传 / 丢弃 / 未建模） |
| --- | --- | --- | --- | --- |
| `RuleSettings` | [ruleDraft.ts](../../src/types/ruleDraft.ts#L10-L21) | 有 `action?: string` | **无字段** | 场景与工作区设置无法承载滑动起终点与时长 |
| `RuleDraft` | [ruleDraft.ts](../../src/types/ruleDraft.ts#L112-L141) | 有 `action?: string` | **无字段** | 类型层缺失 `swipeArg` 与 `position` |
| `RuleActionPlan` | [ruleDraft.ts](../../src/types/ruleDraft.ts#L143-L156) | 有 `action?: string` | **无字段** | 动作计划无法输出或调整 `swipeArg` |
| `AppRuleDraft.groups[number]` | [ruleDraft.ts](../../src/types/ruleDraft.ts#L170-L191) | **无字段** | **无字段** | 组级不支持 `action` / `swipeArg` / `position` |
| `FlowRuleStep` | [flowDraft.ts](../../src/types/flowDraft.ts#L11-L25) | 借 `ruleSettings` | **无字段** | 多步流程每步无法独立携带滑动参数 |
| `createRuleDraft` | [selectorSerialize.ts](../../src/lib/selectorSerialize.ts#L50-L97) | **未读取** | **未读取** | 只拷贝 `activityIds`/`matchTime`/`actionMaximum`/`actionCd`/`resetMatch`，`action` 依赖后续 `actionPlan` |
| `applyActionPlanToRule` | [actionPlan.ts](../../src/lib/actionPlan.ts#L288-L309) | 拷贝 `actionPlan.action` | **未透传** | 显式列出各字段，无 `swipeArg`；若原 `rule` 有运行时字段虽被 `...rule` 保留，但无法通过 `actionPlan` 写入或覆盖 |
| `createAppRuleDraft` / `splitGroupFields` | [ruleDraft.ts](../../src/lib/ruleDraft.ts#L20-L55), [L157-L182](../../src/lib/ruleDraft.ts#L157-L182) | 透传至 `rule` | 运行时 `...ruleFields` **可透传** | `splitGroupFields` 仅抽离 6 个组级时机字段，其余字段留在 `ruleFields` |
| `stringifyRuleDraft` / `compactSingletonMatches` | [ruleDraft.ts](../../src/lib/ruleDraft.ts#L131-L155) | 透传 | **可透传** | 递归遍历对象仅压缩单元素 `matches`，保留 `swipeArg` 嵌套结构 |
| `createFlowAppRuleDraft` / `createFlowRule` | [flowDraft.ts](../../src/lib/flowDraft.ts#L34-L60), [L156-L175](../../src/lib/flowDraft.ts#L156-L175) | 透传 | 运行时 `...step.selectedCandidate.rule` **可透传** | 组级 `removeUndefined` 仅保留顶层有限字段；规则级使用 spread 保留已有字段 |
| `parseCustomScenario` | [customScenario.ts](../../src/lib/customScenario.ts#L17-L43), [L126-L157](../../src/lib/customScenario.ts#L126-L157) | `VALID_ACTIONS` 含 `"swipe"` | **丢弃** | `CustomScenarioPayload` 与返回 `settings` 显式白名单构筑，不含 `swipeArg` |
| `subscriptionLibrary.ts`（读/检/导出） | [subscriptionLibrary.ts](../../src/types/subscriptionLibrary.ts#L1-L25), [lib/subscriptionLibrary.ts](../../src/lib/subscriptionLibrary.ts#L25-L47), [L124-L158](../../src/lib/subscriptionLibrary.ts#L124-L158), [L208-L223](../../src/lib/subscriptionLibrary.ts#L208-L223) | **完整透传** | **完整透传** | `SubscriptionRule` / `SubscriptionGroup` 带 `[field: string]: unknown`，`normalizeLibraryRule` 与 `inspectLibraryGroup` 均用 `{ ...value }` 展开并仅检查非有限数值 |
| `testSubscription.ts` | [testSubscription.ts](../../src/lib/testSubscription.ts#L415-L438), [L475-L510](../../src/lib/testSubscription.ts#L475-L510) | **完整透传** | **规则级透传，指纹已含** | `normalizeRuleForStorage` 用 `{ ...record }` 保留；`ruleFingerprint`（L495、L501）已含 `swipeArg` 和 `position` |
| `inlineRuleTesting.ts` | [inlineRuleTesting.ts](../../src/lib/inlineRuleTesting.ts#L40), [L481-L490](../../src/lib/inlineRuleTesting.ts#L481-L490) | 透传 | **透传** | 直接持有 `app: AppRuleDraft` 并持久化为 JSON |
| `deviceApi.ts` | [deviceApi.ts](../../src/lib/deviceApi.ts#L135-L210) | 透传 | **透传** | `updateSubscription` / `appendLocalRules` 走 `validateAppRuleDraft(..., { strict: false, validateSelectors: false })` 后直接 JSON 发送 |

### 1.2 容易忽略的链路断裂与冲突点

1. **单步装配 `findWebViewActionCandidate` 的 clickCenter 晋升假设**（[ruleDraft.ts#L94-L111](../../src/lib/ruleDraft.ts#L94-L111)）：当主候选是 `stableResourceSemantic` 且兜底候选含 `action === "clickCenter"` 时，会静默将主候选替换为 `adContainerSkipFallback`。若主候选是滑动规则，需要确保不会被广告点击兜底覆盖。
2. **`candidateDedupeKey` 隐式依赖 `rule` 完整对象**（[candidateIdentity.ts#L14-L24](../../src/lib/candidateIdentity.ts#L14-L24)）：目前序列化 `{ rule, action, actionDelay, actionMaximum, actionCd, matchRoot }`。只要 `swipeArg` 正确写入 `rule` 和 `actionPlan`，去重就能区分不同滑动参数；但若 `swipeArg` 只在 `actionPlan` 而未同步写入 `rule` 则会被误去重。
3. **`testSubscription.ts` 已导入跟踪只认 `matches`**（[testSubscription.ts#L144-L149](../../src/lib/testSubscription.ts#L144-L149), [L529-L550](../../src/lib/testSubscription.ts#L529-L550)）：
   - `wasSelectorImported` 仅比较 `selectorKey(matches)`，`collectImportedRuleRecords` 的 `id` 为 `[app.id, group.key, rule.key, selectorKey(matches)].join("|")`；
   - `AndroidLiteApp.tsx`（[L6433](../../src/components/AndroidLiteApp.tsx#L6433)）和 `AndroidAiShared.ts`（[L91-L102](../../src/components/AndroidAiShared.ts#L91-L102)）据此显示“相同选择器导入过”或标记“已导入”，当同一选择器分别用于 `click` 和 `swipe`（或不同 `swipeArg`）时会误报重复导入。
4. **`testSubscription.ts` 组级合并未比对 `action`/`swipeArg`/`position`**（[testSubscription.ts#L194-L221](../../src/lib/testSubscription.ts#L194-L221), [L269-L287](../../src/lib/testSubscription.ts#L269-L287)）：`GROUP_RUNTIME_FIELDS` 不含这三个字段。如果未来支持组级默认 `action`/`swipeArg`，`canMergeGroups` 会把动作配置不同的两个同名规则组错误合并。

---

## 二、校验与测试下发层

### 2.1 `gkdRuleValidation.ts` 实现细节与边界漏洞

[gkdRuleValidation.ts](../../src/lib/gkdRuleValidation.ts) 是 AI 严格模式解析（`strict: true`）与设备下发前校验（`strict: false`）的统一闸口。当前与滑动相关的实现如下：

- **已支持项**：
  - `RULE_FIELDS` 包含 `"action"`（[L78](../../src/lib/gkdRuleValidation.ts#L78)）、`"position"`（[L111](../../src/lib/gkdRuleValidation.ts#L111)）、`"swipeArg"`（[L112](../../src/lib/gkdRuleValidation.ts#L112)）；
  - `ACTION_NAMES` 包含 `"swipe"`（[L123](../../src/lib/gkdRuleValidation.ts#L123)）；
  - `validateRule` 调用了 `checkOptionalPosition`（[L355](../../src/lib/gkdRuleValidation.ts#L355)）和 `checkOptionalSwipeArg`（[L356](../../src/lib/gkdRuleValidation.ts#L356)）。

- **已发现的 7 个边界缺陷**：
  1. **`swipeArg.end` 被当成可选字段**（[L673-L675](../../src/lib/gkdRuleValidation.ts#L673-L675)）：代码写的是 `if (value.end !== undefined && value.end !== null) { checkOptionalPosition(...); }`，如果 AI 漏掉 `end` 或输出 `end: null`，校验会直接通过，但在 GKD 端无法构成有效滑动轨迹。
  2. **`swipeArg.duration` 允许 0 和负数**（[L676](../../src/lib/gkdRuleValidation.ts#L676)）：调用的是 `checkOptionalInteger` 而非 `checkOptionalPositiveInteger`，`duration: 0` 或 `duration: -500` 都会通过校验（且未对 Android 手势时长上限/下限给出提示）。
  3. **缺少 `action` 与 `swipeArg` 的跨字段一致性校验**（[L298](../../src/lib/gkdRuleValidation.ts#L298), [L356](../../src/lib/gkdRuleValidation.ts#L356)）：
     - `action: "swipe"` 但缺少 `swipeArg` 时**不报错**；
     - `action: "click"`（或省略 `action`）却带有 `swipeArg` 时也不告警/拦截。
  4. **`checkOptionalPosition` 校验过于宽松且含口径风险**（[L635-L656](../../src/lib/gkdRuleValidation.ts#L635-L656)）：
     - 仅遍历 `["left", "top", "right", "bottom", "x", "y"]` 检查是否为 `string | number`；
     - 允许空对象 `{}`、缺单轴（如仅有 `left` 无 `top`/`bottom`）、同轴冲突（同时给 `left` 和 `right`）、空字符串 `""`、`NaN`/`Infinity`（`typeof NaN === "number"`）；
     - 同时把 `x`/`y` 列入检查，需与上游 GKD `RawPosition` 规范核对（上游是否仅支持 `left`/`right` + `top`/`bottom` 相对表达式，若上游不支持 `x`/`y`，此处会在 `strict` 模式下放行无效键）。
  5. **`strict: true` 未穿透 `position` 和 `swipeArg` 内部子字段**（[L635-L677](../../src/lib/gkdRuleValidation.ts#L635-L677)）：两个函数甚至未接收 `strict` 参数，AI 幻觉出 `{ startX: 500, endX: 500, from: ..., to: ... }` 不会触发 `unknown-field` 拦截。
  6. **`GROUP_FIELDS` 不含 `action` / `position` / `swipeArg`**（[L37-L72](../../src/lib/gkdRuleValidation.ts#L37-L72)）：如果上游 GKD 允许组级继承（需对照 Ticket 01 确认），当前严格模式会把组级 `action`/`swipeArg` 判为 `unknown-field`。
  7. **未校验 `position` 表达式语法与可求值性**：诸如 `"width * 0.5"`、`"(left + right) / 2"` 等坐标表达式目前无静态词法/变量白名单校验。

### 2.2 `selectorMatcher.ts` 与 `multiSnapshotValidation.ts` 中的 `clickNodes` 语义

- **`SelectorValidation.clickNodes` 命名与诊断文案隐含“点击”**（[ruleDraft.ts#L194-L213](../../src/types/ruleDraft.ts#L194-L213), [selectorMatcher.ts#L137-L169](../../src/lib/selectorMatcher.ts#L137-L169), [L370-L400](../../src/lib/selectorMatcher.ts#L370-L400)）：
  - 在 `selectorMatcher.ts` 内部，`validateRule` 仅负责求值 `matches`/`anyMatches`/`excludeMatches`/`excludeAllMatches` 并把末项命中的触发/锚点节点放进 `clickNodes`；这一机制对 `swipe` 的触发节点匹配本身是可复用的（`swipe` 规则依然需要 `matches` 命中节点作为触发条件及相对坐标基准）。
  - 但 `validateRule` 未检查 `action: "swipe"` 下的 `swipeArg` 是否可基于命中节点与屏幕尺寸求值（例如是否越出屏幕范围、起终点是否重合导致零距离滑动），且 [L374](../../src/lib/selectorMatcher.ts#L374) 报错文案写死为 `"末项点击目标未命中"`。
- **`multiSnapshotValidation.ts`**（[multiSnapshotValidation.ts#L116-L135](../../src/lib/multiSnapshotValidation.ts#L116-L135), [L157-L176](../../src/lib/multiSnapshotValidation.ts#L157-L176)）：
  - 正反例判定只依赖 `status` 与 `clickNodes` 非空，可自然复用于校验滑动规则的触发条件是否误触发反例；但无法在多快照（不同分辨率/横竖屏）下验证 `swipeArg` 坐标表达式是否越界。

---

## 三、本地候选生成、预设、评分与预览层

### 3.1 预设与场景：`ruleSettings.ts` 与 `customScenario.ts`

- [src/data/ruleSettings.ts](../../src/data/ruleSettings.ts)：
  - 文件头注释（[L1](../../src/data/ruleSettings.ts#L1)）提到了“分段滑动”，`RULE_ACTION_NAMES`（[L8](../../src/data/ruleSettings.ts#L8)）已有 `swipe: "滑动"`；
  - 但 9 个 `RULE_SETTINGS_PRESETS`（[L29-L174](../../src/data/ruleSettings.ts#L29-L174)）**全部面向点击场景**，没有任何滑动预设（如上滑关闭广告、左滑/右滑引导页、列表自动下滑等），且文案均写“防止重复点击”“点一次后停止”。
- [src/lib/customScenario.ts](../../src/lib/customScenario.ts)：
  - `VALID_ACTIONS`（[L41](../../src/lib/customScenario.ts#L41)）接受 `"swipe"`；
  - 但 `buildCustomScenarioPrompt`（[L63-L101](../../src/lib/customScenario.ts#L63-L101)）写死“自动点击规则”，且 [L82](../../src/lib/customScenario.ts#L82) 限制提示为 `action: 'clickCenter | empty'`，根本未向 AI 介绍 `swipe` 和 `swipeArg`；`parseCustomScenario`（[L144-L155](../../src/lib/customScenario.ts#L144-L155)）也未解析 `swipeArg`。

### 3.2 `actionPlan.ts` 的“强行 `clickCenter`”与点击偏向

[src/lib/actionPlan.ts](../../src/lib/actionPlan.ts) 在生成 `RuleActionPlan` 时存在四处直接冲突：

1. **无视显式 `action: "swipe"` 先行写入 `clickCenter` 并污染风险说明**（[L139-L154](../../src/lib/actionPlan.ts#L139-L154)）：
   - 只要 `hasWebOrAdContext || planCrossesLayer` 或 `!targetNode.attr.clickable`，就立刻设 `actionPlan.action = "clickCenter"` 并向 `actionPlan.riskNotes` 推入 `"最终点击节点 clickable=false，默认使用 clickCenter 坐标点击，避免 clickNode 无效。"` 或 WebView `clickCenter` 说明；
   - 虽然随后 `applyExplicitActionSettings`（[L253-L255](../../src/lib/actionPlan.ts#L253-L255)）会把 `actionPlan.action` 覆盖回 `ruleSettings.action`（`"swipe"`），但已推入的 `clickCenter` 风险说明**不会被清除**，导致 UI 展示自相矛盾的提示。
2. **对不可点击目标无条件降权 `-12`**（[L156-L158](../../src/lib/actionPlan.ts#L156-L158)）：
   - `if (!targetNode.attr.clickable && hasSafeClickableAncestor(snapshot, targetNode)) { actionPlan.rankAdjustment -= 12; }`
   - 滑动规则常以不可点击的提示文本（如“上滑查看更多/关闭”）或非可点击容器为触发锚点，此规则会误降权。
3. **对危险词/大热区一刀切降权 `-60`**（[L231-L236](../../src/lib/actionPlan.ts#L231-L236), [L564-L593](../../src/lib/actionPlan.ts#L564-L593)）：
   - `isDangerousActionNode` 包含 `hotarea`、`shade`、`mask`、`打开`、`福利` 等词；滑动场景下若触发锚点恰好是带这些词的广告/卡片容器，会被压低 `-60`。
4. **未透传 `swipeArg` 且调试建议全为点击语义**（[L288-L309](../../src/lib/actionPlan.ts#L288-L309), [L311-L380](../../src/lib/actionPlan.ts#L311-L380)）：
   - `applyActionPlanToRule` 未拷贝 `swipeArg`；`diagnoseRuleRun` 与 `buildBaseDebugAdvice` 仅建议调整 `clickCenter`、检查“点错广告”。

### 3.3 `riskScoring.ts` 对滑动规则的系统性误杀

[src/lib/riskScoring.ts](../../src/lib/riskScoring.ts) 是本地候选评分里**冲突最严重**的模块：

| 评分函数 | 位置 | 当前逻辑 | 对滑动规则的冲突后果 |
| --- | --- | --- | --- |
| `addClickableScore` | [L208-L234](../../src/lib/riskScoring.ts#L208-L234) | 仅豁免 `clickCenter` / `longClickCenter`（仍扣 `-8`）；其余 `clickable=false` 全部走 `else` 扣 **`-22`** | **`action: "swipe"` 命中不可点击节点时会被扣 `-22`**，并报 `"最终点击节点 clickable=false 且未使用 clickCenter，无障碍点击可能无效"` |
| `addBoundsScore` | [L154-L206](../../src/lib/riskScoring.ts#L154-L206) | 小目标 `<=3%` `+12`、`<=8%` `+6`；大目标 `>20%` `-18`、`>35%` **`-35`**、`>85%` **`-60`**（`"全屏目标"`） | 滑动规则常以 `ViewPager`/`RecyclerView`/全屏广告根容器为参考节点，会被直接打入 `high` 风险 |
| `addAdContextScore` | [L342-L369](../../src/lib/riskScoring.ts#L342-L369), [L524-L531](../../src/lib/riskScoring.ts#L524-L531) | `ratio > 0.2 && isAdLikeNode(node)` 扣 **`-90`**（`"广告热区"`） | 若对全屏/半屏广告容器触发上滑/左滑关闭，会被判定为点击广告热区而归零 |
| `addAdSdkOverlayScore` / `addTextRiskScore` | [L254-L300](../../src/lib/riskScoring.ts#L254-L300), [L312-L323](../../src/lib/riskScoring.ts#L312-L323) | 命中遮罩词或危险 CTA 词扣 **`-90`** | 未按 `rule.action === "swipe"` 区分风险（点击危险 CTA 会跳转下载，而以页面文案做触发锚点执行滑动的风险语义完全不同） |
| `addHitCountScore` 等文案 | [L88-L112](../../src/lib/riskScoring.ts#L88-L112) | 文案均为“点击目标” | 展示给用户时产生概念混淆 |

### 3.4 候选生成、选点、排序与可视化编辑器

- **`nodePicker.ts`**（[L63-L64](../../src/lib/nodePicker.ts#L63-L64), [L194-L233](../../src/lib/nodePicker.ts#L194-L233), [L336-L345](../../src/lib/nodePicker.ts#L336-L345)）：
  - `getNodeSelectionOptions` 过滤掉面积占比 `>= 95%` 的整屏节点（`isWholeScreenNode`），`findNodesByPoint` 优先返回最小最深可见子节点；如果用户想选中整屏容器/可滚动列表作为滑动参考节点，选点消歧器会把它隐藏。
- **`regionCandidates.ts`**（[L119-L122](../../src/lib/regionCandidates.ts#L119-L122), [L249-L290](../../src/lib/regionCandidates.ts#L249-L290)）：
  - `findSameRegionNodes` 排序优先 `clickable=true`；
  - `visualTargetRank`（[L268-L282](../../src/lib/regionCandidates.ts#L268-L282)）在 `pickedNode` 不可点时会把同视觉摞内带 `skip/close/cancel` 的可点击节点强行提到 rank 0（压过精确命中 `pickedNode` 的候选）；且 `findCompactVisualRegion`（[L382](../../src/lib/regionCandidates.ts#L382)）限制区域面积 `<= 18%`。
- **`selectorStrategies.ts`**（[L56-L105](../../src/lib/selectorStrategies.ts#L56-L105), [L1412-L1497](../../src/lib/selectorStrategies.ts#L1412-L1497)）：
  - 17 种策略全部围绕点击按钮（尤其是 `clickParentDirectChildText`、`clickParentByChildIdVid`、`clickableAncestorFallback`、`textSkipGuarded`）；对滑动常见的可滚动容器（`scrollable=true`、`RecyclerView`/`ViewPager`）或页面状态锚点无专门策略（注意：`SelectorAttr` [ruleDraft.ts#L29-L41](../../src/types/ruleDraft.ts#L29-L41) 甚至未包含 `scrollable` 属性）。
- **`rankFeatures.ts`**（[L17-L66](../../src/lib/rankFeatures.ts#L17-L66)）：排序特征全部基于点击目标（`clickedPicked`、`clickedClickableAncestor`、`targetClickable`、`targetAreaRatio` 等），无动作类型或滑动特征。
- **`candidateGuidance.ts`**（[L12-L75](../../src/lib/candidateGuidance.ts#L12-L75)）：未读取 `candidate.rule.action`，所有文案均为点击提示（如“可能点到相似控件”“点击外层可点区域”）。
- **`authoringPreview.ts`**（[L5-L58](../../src/lib/authoringPreview.ts#L5-L58)）：
  - [L13](../../src/lib/authoringPreview.ts#L13) 已通过 `RULE_ACTION_NAMES` 将 `swipe` 渲染为 `"滑动"`；
  - 但 `summaries` 完全未摘要 `swipeArg`（方向、起终点、时长），且 [L48](../../src/lib/authoringPreview.ts#L48)、[L54](../../src/lib/authoringPreview.ts#L54) 仍写死“命中 N 个点击目标 / 没有已确认的点击目标”。
- **`conditionEditor.ts`**（[L77-L128](../../src/lib/conditionEditor.ts#L77-L128), [L134-L169](../../src/lib/conditionEditor.ts#L134-L169), [L553-L566](../../src/lib/conditionEditor.ts#L553-L566), [L620-L648](../../src/lib/conditionEditor.ts#L620-L648)）：
  - **直接阻断风险**：`RULE_FIELDS`、`RULE_PASSTHROUGH_FIELDS`、`RULE_CONTENT_FIELDS`、`ACTION_PLAN_FIELDS` 均不含 `swipeArg`（和 `position`）。一旦候选 `rule` 带有 `swipeArg`，`createConditionEditorModel` 在 [L137-L144](../../src/lib/conditionEditor.ts#L137-L144) 会立即返回 `supported: false`（`"规则字段 swipeArg 不能由条件表单完整表示。"`），退化为只读高级 JSON。
  - 若要放行 `swipeArg` 作为只读透传字段，还必须同步修改：`sameValue`（[L620-L623](../../src/lib/conditionEditor.ts#L620-L623)，当前只支持原始值 `===` 和字符串数组，无法深比较对象）、`executionValueSupported`（[L635-L648](../../src/lib/conditionEditor.ts#L635-L648)，默认分支要求 `typeof value === "number"`）以及 `actionPlanFromRule`（[L553-L566](../../src/lib/conditionEditor.ts#L553-L566)）。
  - 对应 UI [ConditionEditor.tsx#L40-L45](../../src/components/ConditionEditor.tsx#L40-L45) 的 `EXECUTION_LABELS` 也缺少 `swipeArg` 中文标签，[L157](../../src/components/ConditionEditor.tsx#L157) 写死“点击目标”。

---

## 四、工作区交互与截图画布机制

### 4.1 工作区现状（`AndroidLiteApp.tsx` 与配套组件）

- **缺失动作与滑动编辑入口**：
  - `AndroidScenePanel`（[AndroidLiteApp.tsx#L5546-L5660](../../src/components/AndroidLiteApp.tsx#L5546-L5660)）仅有场景下拉框与自定义场景导入框，**没有任何选择 `action`（点击 / 滑动）或配置 `swipeArg` 的交互控件**。
  - `RuntimeSummary`（[AndroidLiteApp.tsx#L6679-L6690](../../src/components/AndroidLiteApp.tsx#L6679-L6690)）只展示 `group`/`activity`/`matchTime`/`max`/`cd`/`reset`，不显示 `action` 和 `swipeArg`。
  - `CandidateSummary` 的 `formatCandidateAction`（[AndroidLiteApp.tsx#L6665-L6677](../../src/components/AndroidLiteApp.tsx#L6665-L6677)）仅输出 `action=swipe`，不展示滑动方向/坐标/时长。
  - `CandidateDrawer`（[CandidateDrawer.tsx#L50-L53](../../src/components/CandidateDrawer.tsx#L50-L53), [L186-L188](../../src/components/CandidateDrawer.tsx#L186-L188)）的 `formatActionLabel` 直接输出原始英文 `action`（如 `swipe`），无 `swipeArg` 展示。
  - `ARCHIVED_RELEASE_UI`（[AndroidLiteApp.tsx#L319-L323](../../src/components/AndroidLiteApp.tsx#L319-L323)）当前在发行版中隐藏了 `NodeSelectionPanel`、`ConditionEditor`、`RulePreviewPanel`，但它们仍保留在源码与测试中，且画布图例（[L3940-L3953](../../src/components/AndroidLiteApp.tsx#L3940-L3953)）只有“选点 / 命中 / 支持”三色。

### 4.2 截图画布（`ScreenshotCanvas.tsx` + `dragMagnifier.ts`）可复用点

在 [ScreenshotCanvas.tsx](../../src/components/ScreenshotCanvas.tsx) 与 [dragMagnifier.ts](../../src/lib/dragMagnifier.ts) 中，叠加“滑动轨迹预览 + 起终点圆点拖拽”可直接复用以下成熟基础设施：

1. **`ImageBox` 响应式布局追踪**（[ScreenshotCanvas.tsx#L57-L75](../../src/components/ScreenshotCanvas.tsx#L57-L75), [L624-L650](../../src/components/ScreenshotCanvas.tsx#L624-L650)）：`getContainedImageBox(img)` 已精确处理 `object-fit: contain` 的留白偏移（`offsetLeft`/`offsetTop`/`width`/`height`），并挂载了 `ResizeObserver`、`window.resize` 与 `img.onLoad`。
2. **双向坐标换算函数**（[ScreenshotCanvas.tsx#L652-L691](../../src/components/ScreenshotCanvas.tsx#L652-L691), [L615-L618](../../src/components/ScreenshotCanvas.tsx#L615-L618)）：
   - 屏幕客户端坐标 → 图片局部坐标 → 快照像素坐标：`toLocalImagePointFromClient` + `localPointToSnapshotPoint`；
   - 快照像素坐标 → 舞台 CSS 像素：`box.offsetLeft + (x / snapshot.screenWidth) * box.width`（同 `NodeRect`）。
3. **放大镜与防卡死保护模式**（[ScreenshotCanvas.tsx#L77-L95](../../src/components/ScreenshotCanvas.tsx#L77-L95), [L161-L168](../../src/components/ScreenshotCanvas.tsx#L161-L168), [L461-L509](../../src/components/ScreenshotCanvas.tsx#L461-L509)）：
   - Android WebView 指针中断的 `try/catch setPointerCapture`、8 秒看门狗 `dragWatchdogTimerRef`、以及 `window` 级 `pointerup`/`pointercancel`/`touchend`/`touchcancel`/`blur`/`visibilitychange` 兜底释放逻辑可直接复用；
   - 2.6× `Magnifier` 可复用于拖动起终点圆点时的精细定位预览。
4. **打码画布的指针拖拽模式参考**（[useRedactionCanvas.ts#L83-L96](../../src/components/useRedactionCanvas.ts#L83-L96)）：仓库中已有基于 `clientPointToCanvasPoint` + 防抖阈值的直接拖拽实现，可供设计起终点手柄交互参考。

### 4.3 叠加滑动轨迹与起终点拖拽的 5 大事件/渲染冲突点

| 冲突类型 | 源码位置 | 冲突机制 | 改造时必须规避的坑 |
| --- | --- | --- | --- |
| **1. Stage 容器级 Pointer Capture 劫持子手柄** | [ScreenshotCanvas.tsx#L126-L173](../../src/components/ScreenshotCanvas.tsx#L126-L173), [L373-L387](../../src/components/ScreenshotCanvas.tsx#L373-L387) | `screenshot-stage` 在外层 `div` 上监听 `onPointerDown` 并立刻 `setPointerCapture` 启动放大镜拖动 | 起终点圆点手柄必须在 `onPointerDown` 中 `stopPropagation()` 并单独管理 pointer capture（或由统一状态机按命中目标分发 `"magnifier" \| "swipeStart" \| "swipeEnd"`），否则拖圆点会触发放大镜重选点 |
| **2. 2 秒空闲滚动冷却（`nextTouchIsScrollRef`）冲突** | [ScreenshotCanvas.tsx#L54-L55](../../src/components/ScreenshotCanvas.tsx#L54-L55), [L131-L135](../../src/components/ScreenshotCanvas.tsx#L131-L135), [L297-L309](../../src/components/ScreenshotCanvas.tsx#L297-L309) | 选点松手 2 秒后 `nextTouchIsScrollRef = true`，下一次触摸 stage 时改为 `touchAction = "pan-y"` 并直接 `return` 让用户滚动页面 | 用户看清截图停顿 >2 秒后再去拖起终点圆点时，若未隔离手柄触摸与 `nextTouchIsScrollRef`，第一次拖圆点会变成页面上下滚动！手柄元素自身应始终独立声明 `touch-action: none` 且不消费舞台的滚动冷却状态 |
| **3. 相对位移 vs 直接定位模式差异** | [ScreenshotCanvas.tsx#L148-L160](../../src/components/ScreenshotCanvas.tsx#L148-L160), [dragMagnifier.ts#L15-L52](../../src/lib/dragMagnifier.ts#L15-L52) | `dragMagnifier` 故意从“上次放大镜位置”做相对 delta 拖动（防手指遮挡），而不跳到手指落点 | 拖动滑动起终点圆点时，手柄必须从**被按住的圆点自身坐标**开始相对移动（而不是从 `savedMagnifierLocalRef` 跳走），且拖动中不应覆盖 `savedMagnifierLocalRef` 或触发 `onPointSelected` |
| **4. 桌面 `click` 模式松手触发误选点** | [ScreenshotCanvas.tsx#L97-L115](../../src/components/ScreenshotCanvas.tsx#L97-L115) | `interactionMode="click"` 下，在子手柄上按下-拖动-松手会在鼠标抬起时向 `stage` 冒泡一次 `click` | 手柄必须阻止 `onClick` 冒泡（或记录拖动标记），否则松手瞬间会重新选点并刷新候选列表 |
| **5. 叠加层层级与 CSS `pointer-events` / `touch-action`** | [ScreenshotCanvas.tsx#L398-L435](../../src/components/ScreenshotCanvas.tsx#L398-L435), [styles.css#L198-L273](../../src/styles.css#L198-L273), [workspace-google.css#L135-L167](../../src/styles/workspace-google.css#L135-L167) | 当前仅有 `pointer-events: none` 的 HTML `NodeRect` 和 `z-index: 5` 的 `Magnifier`，尚无 `<svg>` 轨迹层；`.android-shell .screenshot-stage` 默认 `touch-action: none` | 新增轨迹 `<svg>` 需定位在 `imageBox` 矩形内、线条/箭头设 `pointer-events: none`，仅起终点圆点（建议命中热区 ≥ 44×44px、视觉圆点可较小）设 `pointer-events: auto` + `touch-action: none`；`z-index` 需高于 `.node-rect` 且低于 `z-index: 5` 的放大镜（或拖拽圆点时让放大镜显示在圆点上方） |

---

## 五、AI 辅助链路盘点

### 5.1 契约与提示词构建

1. **`aiRuleContract.ts` 缺失 `swipeArg` 契约与示例**（[aiRuleContract.ts#L3-L63](../../src/lib/aiRuleContract.ts#L3-L63)）：
   - 仅在 [L11](../../src/lib/aiRuleContract.ts#L11) 列出 `swipe` 是合法 `action`；
   - 未写明 `swipeArg` 的字段结构（`start`/`end`/`duration` 与表达式变量）、未提供滑动规则示例，且 [L14](../../src/lib/aiRuleContract.ts#L14) 要求“字段名和值类型必须与下面示例一致”，客观上抑制或误导模型输出 `swipeArg`。
2. **`helpPrompt.ts` 对不可点击节点强行注入 `clickCenter` 指令**（[helpPrompt.ts#L45-L91](../../src/lib/helpPrompt.ts#L45-L91), [L229](../../src/lib/helpPrompt.ts#L229), [L326-L346](../../src/lib/helpPrompt.ts#L326-L346), [L478-L491](../../src/lib/helpPrompt.ts#L478-L491)）：
   - `GKD_RULE_HARD_RULES`、`GKD_RULE_DIAGNOSIS_STEPS`、`GKD_RULE_SELF_CHECK` 和 A/B/C/D 诊断矩阵完全以点击为核心；
   - **直接冲突**：[L326-L346](../../src/lib/helpPrompt.ts#L326-L346) 在 `!pickedNode.attr.clickable` 时**不判断 `ruleSettings.action === "swipe"`**，直接输出 `⚠️ 【关键警示】...必须使用 @ 抬升语法点击父容器 / 规则必须显式设置 action: "clickCenter"`；
   - `formatRuleSettingsLines`（[L478-L491](../../src/lib/helpPrompt.ts#L478-L491)）无法输出用户绘制的滑动轨迹/起终点/时长上下文；
   - [L49](../../src/lib/helpPrompt.ts#L49) 禁止在选择器中写 `[left=...]/[top=...]`，若加入 `swipeArg` 需明确区分“选择器禁止硬编码像素坐标”与“`swipeArg.start/end` 优先使用相对比例表达式（如 `width * 0.5`）”。
3. **`flowDraft.ts` 的多步求助提示词存在相同冲突**（[flowDraft.ts#L88-L100](../../src/lib/flowDraft.ts#L88-L100), [L225-L243](../../src/lib/flowDraft.ts#L225-L243)）：同样在 `!pickedNode.attr.clickable` 时无条件注入 `clickCenter` 警示，且未输出步骤级滑动轨迹信息。
4. **`aiModel.ts` 的 `buildSystemPrompt` 与 Prompt 压缩器**（[aiModel.ts#L2550-L2568](../../src/lib/aiModel.ts#L2550-L2568), [L1571-L1630](../../src/lib/aiModel.ts#L1571-L1630)）：
   - `buildSystemPrompt` 诊断矩阵写死“立即点击”“真实按钮层”“重点击”；
   - `trimHeaderPreservingCriticalFacts`（[L1615](../../src/lib/aiModel.ts#L1615)）以 `"应用信息："` 为界保留关键事实，新增的滑动轨迹段落必须放在 `"应用信息："` 之后（例如紧跟“期望运行参数：”或“目标节点”），否则超长裁剪时会被截断。
5. **Few-shot 语料零覆盖**（`src/data/distilledFewShot.json`）：经全文件检索，目前不含任何 `swipe` 案例。

### 5.2 AI 候选解析、验证、自动返修与去重

1. **`aiModel.ts` 解析层（可透传，但依赖偏宽松的校验）**：
   - `normalizeRuleDraft`（[aiModel.ts#L2842-L2870](../../src/lib/aiModel.ts#L2842-L2870)）使用 `{ ...value }` 展开，运行时**会保留** `swipeArg` 与 `position`；
   - `normalizeCandidate`（[L2752-L2755](../../src/lib/aiModel.ts#L2752-L2755)）与 `normalizeAiCandidatePayload`（[L2688-L2691](../../src/lib/aiModel.ts#L2688-L2691)）调用 `validateAppRuleDraft(..., { strict: true, validateSelectors: true })`，继承了第 2.1 节列出的 `checkOptionalSwipeArg` 所有宽松漏洞。
2. **`aiCandidateVerification.ts`（已有部分豁免，但存在严重盲区与去重 Bug）**：
   - **已兼容点**：[L101](../../src/lib/aiCandidateVerification.ts#L101) 定义了 `NON_CLICK_ACTIONS = new Set(["back", "swipe", "none"])`，并在 `assessAiAutoRepairNeed`（[L1521-L1556](../../src/lib/aiCandidateVerification.ts#L1521-L1556)）、`buildAiStaticFailurePrompt`（[L1753-L1771](../../src/lib/aiCandidateVerification.ts#L1753-L1771)）和 `executionReadinessAdjustment`（[L2070-L2103](../../src/lib/aiCandidateVerification.ts#L2070-L2103)）中**已豁免** `swipe` 的 `clickable=false`、大面积遮罩 `>35%` 与正向危险 CTA 扣分/返修触发。
   - **严重 Bug — `candidateCoreFingerprint` 遗漏 `swipeArg` 与 `position`**（[L1813-L1843](../../src/lib/aiCandidateVerification.ts#L1813-L1843)）：`deduplicateCandidatesByRule`（[L1845-L1857](../../src/lib/aiCandidateVerification.ts#L1845-L1857)）仅把 `matches`/`action`/`actionDelay` 等字段计入指纹，**不含 `swipeArg`**！结果：当 AI 在同一选择器下生成两条不同滑动方向/坐标/时长的候选，或自动返修仅修正 `swipeArg` 时，后续候选会被误判为重复并**静默丢弃**。
   - **缺失 `swipeArg` 语义体检**：`verifyRule`（[L244-L438](../../src/lib/aiCandidateVerification.ts#L244-L438)）、`assessAiAutoRepairNeed`（[L1474-L1612](../../src/lib/aiCandidateVerification.ts#L1474-L1612)）与 `executionReadinessAdjustment`（[L2044-L2169](../../src/lib/aiCandidateVerification.ts#L2044-L2169)）完全不检查：`action: "swipe"` 是否缺少 `swipeArg`、起终点是否重合/越界、硬编码绝对像素 vs 相对表达式、`duration` 是否合理。
   - **`verifyRule` 的 `wrong_target` 判定依赖选点视觉摞**（[L140-L146](../../src/lib/aiCandidateVerification.ts#L140-L146), [L408-L413](../../src/lib/aiCandidateVerification.ts#L408-L413)）：如果滑动规则以“全屏特征文案”作为触发条件而非用户选点（或无选点纯画轨迹），需要明确 `pickedNode` 的语义，否则易被判 `wrong_target` 或 `picked_node_missing`。
   - **`buildAiStaticFailurePrompt`**（[L1624-L1627](../../src/lib/aiCandidateVerification.ts#L1624-L1627), [L1792-L1808](../../src/lib/aiCandidateVerification.ts#L1792-L1808)）：[L1803](../../src/lib/aiCandidateVerification.ts#L1803) 仍无条件叮嘱 AI `clickable=false` 必须 `@` 抬升或用 `clickCenter`；`machineHint` 也不携带 `swipeArg`。
   - **`repairAiCandidate`**（[L937-L1114](../../src/lib/aiCandidateVerification.ts#L937-L1114)）：使用 `{ ...rule }` 展开，修复 selector/`fastQuery`/`matchRoot` 时能保留 `swipeArg`，但不会修复 `swipeArg` 问题。

### 5.3 多轮失败反馈面板与历史上下文

- **`authoringFeedback.ts`**（[L3-L71](../../src/lib/authoringFeedback.ts#L3-L71)）与 **`FailureFeedbackPanel.tsx`**（[L33-L37](../../src/components/FailureFeedbackPanel.tsx#L33-L37)）及 **`AndroidAiPanel.tsx`**（[L602-L606](../../src/components/AndroidAiPanel.tsx#L602-L606)）：
  - 批量反馈下拉框仅提供 4 项：`未触发`、`触发但没关闭`、`误触广告`、`其他`；`REPAIR_HINTS["triggered-no-close"]` 写死 `"检查动作和目标是否属于关闭控件。"`；
  - 缺少滑动常见失败现象的快捷分类或引导提示（如“滑反了/方向不对”“滑得太短/太快未翻页”“起点在系统边缘被拦截”）。
- **`formatFeedbackHistoryForPrompt` 与 `buildExternalFeedbackPrompt`**（[aiModel.ts#L1189-L1214](../../src/lib/aiModel.ts#L1189-L1214), [L2396-L2442](../../src/lib/aiModel.ts#L2396-L2442)）：
  - 历史轮次摘要与外部反馈模板只列出 `selectors`（`matches`/`anyMatches`），不输出 `action` 和 `swipeArg`；
  - 且 [L1211](../../src/lib/aiModel.ts#L1211) 与 [L2440](../../src/lib/aiModel.ts#L2440) 要求“严禁重复已被证实失败的 selector”——在滑动调参场景中，**selector 往往是对的、只需要调整 `swipeArg`（方向/起终点/时长）**，这条硬约束反而会逼迫 AI 放弃正确的触发选择器！

---

## 六、最容易踩坑的隐含假设 TOP 8（后续设计必看）

1. **`candidateCoreFingerprint` 遗漏 `swipeArg`**：AI 多候选与自动返修中，同选择器不同 `swipeArg` 会被 `deduplicateCandidatesByRule` 静默删除（[aiCandidateVerification.ts#L1813-L1857](../../src/lib/aiCandidateVerification.ts#L1813-L1857)）。
2. **`riskScoring.ts` 惩罚不可点击节点与大容器**：`addClickableScore` 对 `action: "swipe"` 命中 `clickable=false` 扣 `-22`，`addBoundsScore` 对大容器扣 `-35 ~ -60`，`addAdContextScore` 扣 `-90`（[riskScoring.ts#L154-L234](../../src/lib/riskScoring.ts#L154-L234), [L342-L360](../../src/lib/riskScoring.ts#L342-L360)）。
3. **`gkdRuleValidation.ts` 放行残缺 `swipeArg`**：`end` 可省略、`duration` 可为 `<=0`、`action: "swipe"` 无 `swipeArg` 也能通过、内部非法键在 `strict` 模式不报错（[gkdRuleValidation.ts#L635-L677](../../src/lib/gkdRuleValidation.ts#L635-L677)）。
4. **`helpPrompt.ts` / `flowDraft.ts` 矛盾警示**：`clickable=false` 时无条件告诉 AI 必须 `clickCenter` 或 `@` 抬升，直接与滑动目标打架（[helpPrompt.ts#L326-L346](../../src/lib/helpPrompt.ts#L326-L346), [flowDraft.ts#L225-L243](../../src/lib/flowDraft.ts#L225-L243)）。
5. **`conditionEditor.ts` 严格白名单一票否决**：`RULE_FIELDS` 不含 `swipeArg`，含 `swipeArg` 的候选直接无法进入可视化条件编辑（[conditionEditor.ts#L77-L144](../../src/lib/conditionEditor.ts#L77-L144)）。
6. **`ScreenshotCanvas.tsx` 2 秒空闲滚动放行 + 舞台指针捕获**：手柄不隔离冒泡与 `touch-action: none` 时，拖圆点要么被放大镜劫持，要么停顿 2 秒后首拖变页面滚动（[ScreenshotCanvas.tsx#L126-L173](../../src/components/ScreenshotCanvas.tsx#L126-L173), [L297-L309](../../src/components/ScreenshotCanvas.tsx#L297-L309)）。
7. **反馈历史“禁止重复 selector”与滑动调参冲突**：滑动失败经常只需要改 `swipeArg` 而不是改 `matches`，历史反馈模板当前未展示 `swipeArg` 且禁止复现已失败 selector（[aiModel.ts#L1189-L1214](../../src/lib/aiModel.ts#L1189-L1214), [L2440](../../src/lib/aiModel.ts#L2440)）。
8. **导入去重只按 `matches` 建键**：`testSubscription.ts` 的 `wasSelectorImported` 与 `CandidateSummary` 仅检查 `matches`，同一选择器配不同 `action`/`swipeArg` 会被误判“已导入”（[testSubscription.ts#L144-L149](../../src/lib/testSubscription.ts#L144-L149), [AndroidLiteApp.tsx#L6433](../../src/components/AndroidLiteApp.tsx#L6433)）。
