# 跨端领域契约黄金样例（contracts/）

本目录是网页端 TypeScript 与 Android 端 Kotlin 纯领域逻辑共享的行为真相源。两端读取同一份 `contracts/fixtures/` 黄金样例，任一端的输出偏离即红灯拦截。

- **`contractVersion`**：`1`
- **锁定选择器引擎**：`@gkd-kit/selector` `0.6.1`（对应 GKD `>= 1.13.0`；Android `:gkd-selector` 子模块必须与根目录 `package.json` 保持同一版本，升级时双端同步）
- **对外 GKD 产物**：遵循官方 GKD JSON5 规范，严禁 `null` 键，严禁注入 `schemaVersion` 等工具私有字段。

## 目录结构

```text
contracts/
  README.md
  fixtures/
    01-snapshot-normalize/       # 快照归一化（嵌套应用快照 + activityId: null 桌面快照）
    02-node-pick/                # 选点命中（视觉摞重叠图标/文字 + 不可点击子节点抬升）
    03-selector-validate/        # @gkd-kit/selector 匹配与 fastQuery 判定
    04-click-candidates/         # 点击候选生成、排序、风险等级与 AppRuleDraft 导出
    05-swipe-and-guardrails/     # 滑动预设、9 变量表达式、草稿校验、护栏与硬错误
    06-flow-and-export/          # 多步流程装配、快照 Markdown 导出、自定义场景解析与合并
    07-ai-parse-and-verify/      # 离线 AI 回复解析、静态校验/修复/重排、思考档位与端侧 Few-Shot 检索
    08-click-position/           # 点击偏移智能跨分辨率公式、换锚点/切基准锁落点、护栏与严格校验纠偏
```

至此 8 组黄金夹具（含点击偏移契约）全部建齐。

每组夹具由成对文件组成，文件名使用同一前缀：

- `<name>.input.json`：脱敏输入，必带 `"schemaVersion": 1` 与 `"operation"`。
- `<name>.expected.json`：真实 TypeScript 领域函数产生的期望输出，顶层固定为 `{ "schemaVersion": 1, "result": ... }`。

所有样例均为脱敏构造（包名 `com.demo.*`、资源名与文案为演示数据），不包含真实应用数据、设备截图或浏览器 `blob:` URL。

## 通用约定

1. **字段省略**：输入中省略的可选字段按对应领域函数语义处理；`expected.json` 只写领域函数真实产出的字段，不补占位值。
2. **节点引用**：跨端 JSON 契约中的节点一律用整数节点 ID（`number` / `number[]`）引用，不内嵌完整节点对象；运行态再按 `nodeById` 还原。
3. **集合排序**：选择器匹配的 `clickIds`、`supportIds` 以及候选验证的 `clickNodeIds`、`supportNodeIds` 在契约输出中按数值升序排列，保证跨语言集合比较确定。
4. **浮点规范化**：表达式求值结果、滑动求值坐标与距离在契约输出中保留 6 位小数（`round6`），避免不同平台浮点格式化细节导致假失败；排序名次、首选候选、风险等级与错误字段必须完全一致。
5. **随机与时钟**：领域函数不读取系统时钟与随机数；滑动表达式中的 `random` 通过输入 `env.random` 注入，黄金样例固定为 `0.5`。
6. **错误结构**：当前阶段直接锁定 TypeScript 领域函数的真实错误字段、错误码与可读文案（见 `05-swipe-and-guardrails/`）；后续统一迁移到结构化 `DomainError` 时须递增 `contractVersion` / `schemaVersion` 并提供迁移说明。

## 各夹具输入输出字段

### 01-snapshot-normalize（`operation: "snapshot-normalize"`）

- 输入：`sourceName`、`rawSnapshot`（原始平铺节点数组，`activityId` 允许 `null`）。浏览器 `screenshotUrl` 属于平台适配层参数，由测试固定注入，不进入契约输入/输出。
- 输出 `result`：
  - `root`：`id`、`appId`、`activityId`、`screenWidth`、`screenHeight`、`isLandscape`、`sourceName`、`rootNodeId` 以及存在时的 `appInfo` / `device` / `gkdAppInfo`；**不含 `screenshotUrl`**。
  - `nodes[]`：`id`、`pid`、`idQf`、`textQf`、`children`（由归一化派生的子节点 ID 数组）、`attr`（补齐 `id`/`vid`/`text`/`desc` 的 `null` 与各布尔默认值后的完整属性）。

### 02-node-pick（`operation: "node-pick"`）

- 输入：`snapshot`、`point: { x, y }`。
- 输出 `result`：`point`、`pickedNodeId`、`containingNodeIds`、`ancestorIds`、`siblingIds`、`clickableAncestorId`（无则为 `null`）、`nearbyTextNodeIds`、`selectionOptions[]`（每项仅含 `nodeId` 与标签/角色/边界等原始值，不内嵌节点对象）。

### 03-selector-validate（`operation: "selector-validate"`）

- 输入：`snapshot`、`cases[]`（`id` + `selector`）。
- 输出 `result.results[]`：`id`、`selector`、`unparsed`、`hasUnparsedReason`、`canFastQuery`、`clickIds`、`supportIds`。
- 必须覆盖：合法 fastQuery、不满足 fastQuery 的 `[clickable=true][vid="x"]`、正则 `~=`、`getChild(-1)` 与越界索引、链路支持节点 `supportIds`、非法语法、未命中。

### 04-click-candidates（`operation: "click-candidates"`）

- 输入：`snapshot`、`ruleSettings`、`point`、`topCandidateCount`。
- 输出 `result`：
  - `pickedNodeId`、`clickableAncestorId`、`candidateCount`。
  - `topCandidates[]`：`rank`、`strategyName`、`matches`、`riskLevel`、`finalScore`、`rankPenalty`、`validationStatus`、`hitCount`、`clickNodeIds`、`supportNodeIds`，顺序即真实排序结果。
  - `ruleDraft`：对首选候选调用 `createAppRuleDraft` 导出的完整 `AppRuleDraft`，不得含 `null` 键，不得含 `schemaVersion`、`strategyName`、`risk`、`validation` 等工具私有字段，且必须通过严格 `validateAppRuleDraft`。

### 05-swipe-and-guardrails

- `swipe-presets`：输入 `snapshot`、`triggerNodeId`、`presets[]`（`direction` / `anchor` / `duration`）；输出每项 `draft`、`swipeArg`、`anchor`、`summary`、`evaluation`（屏幕/节点坐标求值与方向）。
- `swipe-expression`：输入固定 `env`（含 9 个变量与 `random: 0.5`）、`cases[]`；输出每项 `compileOk`，可求值时为 `evalOk` + 6 位小数 `value`，运行期错误时为结构化 `errorCode`。
- `swipe-draft-validation`：输入 `cases[]`（`draft`）；输出每项 `ok`，成功时给出无 `null` 键的 `swipeArg`，失败时给出排序后的 `errorFields` 与逐字段错误文案（覆盖 `0`、负数、小数等非法 `duration`）。
- `swipe-guardrails`：输入 `snapshot`、`cases[]`（`swipeArg`、`rule`、可选 `group` / `triggerNodeId`）；输出 `anchor`、`evaluation`、`hardErrors` 与 `softWarnings[]`（`code`、`penalty`、`label`、`reason`，覆盖防连滑/范围/可见性/手势区/短距离/极短时长等软提醒）。
- `swipe-app-draft`：输入 `snapshot`、`triggerNodeId`、`cases[]`（完整 `appDraft`）；输出 `valid`、严格校验 `issues[]` 与 `collectAppDraftSwipeHardErrors` 的 `hardErrors`（覆盖 `action: "swipe"` 与 `position` 互斥及缺 `swipeArg` 的硬错误）。

### 06-flow-and-export

- `flow-assembly`：输入 `flowName`、`flowDesc?`、`groupKey?` 与 `steps[]`（每步 `id`、`title`、`note`、`delayNote`、可选 `preKeys`、`scenarioId`、独立 `ruleSettings`、`point`、可选 `selectedCandidateIndex`、原始 `snapshot`）。测试以固定 sourceName 归一化快照、按 `point` 选点、调用 `generateRegionSelectorCandidates` 生成候选并按 `selectedCandidateIndex`（默认 `0`）选中，组装 `FlowRuleStep[]` 后调用 `createFlowAppRuleDraft` 与 `stringifyFlowRuleDraft`。`preKeys` 省略时默认串联全部前序步骤，显式提供时以输入为准。输出 `result.ruleDraft`（完整 `AppRuleDraft`，无 `null` 键、无工具私有字段、必须通过严格 `validateAppRuleDraft`）与 `result.ruleDraftJson5`（`stringifyFlowRuleDraft` 的规范化 JSON5 文本，可解析回同一对象）。
- `snapshot-markdown-export`：输入 `cases[]`（`id`、固定本地时间 `nowIso`、原始 `snapshot`、可选 `customName` 与 `screenshotType`，默认 `image/png`，支持 `image/webp`）。测试归一化快照后调用 `buildSnapshotExport(snapshot, new Date(nowIso), customName, screenshotType)`。输出每项 `id`、`markdownName`、`screenshotName`、`markdownContent`：文件名主干优先取清洗后的自定义备注名（非法字符替换为空格、折叠空白、去尾部点/空格、最多 60 字符），否则按 `snapshot.id` 的本地时间戳与清洗后的 `appId` 生成 `gkd-snapshot-<YYYYMMDD-HHmmss>-<appId>`；`nowIso` 注入固定导出时间保证 100% 确定性，覆盖 PNG/WebP 扩展名、表格转义、节点树标志、未挂载节点与截图链接 URI 编码。
- `custom-scenario-parse`：输入 `cases[]`（`id`、`input`（JSON/JSON5 文本或 Markdown 代码块）、`fallbackName`、可选 `resolveSnapshots[]`（每项 `id` 与 `activityId` 或 `null`））。测试调用 `parseCustomScenario(input, null, fallbackName)`；成功时输出 `ok: true`、`generatedIdMatchesPattern`（固定要求 `custom-<毫秒时间戳>`）、`scenario`（省略含 `Date.now()` 的非确定性 `id`）与 `resolved[]`（用仅含 `activityId` 的快照上下文调用 `resolveCustomScenarioSettings`）；失败时输出 `ok: false` 与真实 `errorMessage`。覆盖合法 JSON/JSON5、代码块、默认参数补全、`current` 模式随快照 Activity 解析（动态后缀 Activity 自动留空）、`empty`/`literal` 模式、字段类型归一化，以及缺失/空白 `name`、无 JSON5 对象、非法 JSON5 等报错。

### 07-ai-parse-and-verify

本组把大模型网络请求与纯逻辑彻底切开：所有 `source` 均为脱敏、离线录制的模型回复，测试不发起任何网络请求，也不读取任何真实 API Key。

- `ai-parse-and-repair`：输入 `cases[]`（`id` + 原始模型回复文本 `source`）。测试对每个 `source` 调用 `tryRepairJson5(source)` 与 `parseAiCandidates(source)`，输出每项 `id`、`repairedSource`、`candidateCount` 与 `candidates[]`（只保留 `id`、`title`、`summary`、`risk`、`app`，其中 `app` 为完整 `AppRuleDraft` 且不得含 `null` 键）。覆盖标准 JSON5（注释 + 尾逗号）、带说明文字和 `export default` 的 Markdown `json5` 代码块、缺少外层 `candidates` 花括号的裸数组 + 尾逗号（触发 `tryRepairJson5` 包裹修复）、滑动规则候选（`action: "swipe"` + `swipeArg`），以及重复 `id`/标题归一化。
- `ai-verify-and-rerank`：输入脱敏 `snapshot`、选点 `point`、多条离线 `candidates[]`（`id`/`title`/`summary`/`risk`/`app`）与 `assessmentCases[]`（`id` + `candidateIds` 子集）。测试用 `pickNodeAtPoint` 得到 `pickedNode`，输出 `result`：
  - `pickedNodeId`。
  - `verifications[]`：对原始候选调用 `verifyAiCandidates` 的确定性投影；规则与候选的节点引用只保留 `hitNodeIds`、`extraNodeIds`、`matchedNodeIds` 升序整数数组，不内嵌完整节点对象（无 `hitNodes`）。
  - `repairs[]`：对每条候选调用 `repairAiCandidate`，输出 `candidateId`、`repaired`、`changes` 与纠偏后的完整 `candidate`（覆盖不满足官方 fastQuery 条件的 `fastQuery: true` 被确定性关闭）。
  - `cases[]`：按 `candidateIds` 顺序取候选子集，先调用 `rerankAiCandidates`（输出 `rankedCandidateIds`、`bestPassed`、`repairedCount` 与重排后的 `verifications`），再调用 `assessAiAutoRepairNeed`（输出 `needsRepair` 与 `reasons`）。覆盖命中正确目标、误命中错误目标（`wrong_target`）、未命中（`zero_hit`）、语法错误（`invalid_selector`）与可修复 `fastQuery: true`。
- `ai-thinking-and-fewshot`：
  - `thinkingModels[]`（`id` + `model`）、`thinkingLevels[]` 与 `maxTokensFieldCases[]`（`id` + `model` + `maxTokensField`）：输出每个模型的 `family`（`detectAiThinkingFamily`）及每个档位的 `thinkingParams`（`buildAiThinkingParams`），并输出 `resolveAiMaxTokensField` 对 `auto` / 显式字段的解析结果（用 `normalizeAiConfig` 构造配置）。输入档位 `default` 对应领域枚举 `none`（跟随服务端默认、不发送思考字段），输出保留输入档位名以便跨端比对；覆盖 OpenAI `o3`/`gpt-5`、Claude、Gemini、DeepSeek、Qwen、GLM 与未知模型。
  - 脱敏 `snapshot` + 选点 `point` + `fewShotTopK`：输出 `fewShot.pickedNodeId`、`fewShot.query`（`buildQueryFromSnapshot` 的 `targetPath`、`features`、升序 `anchorIds`）以及 `fewShot.hits[]`（`retrieveOnDeviceFewShot` 的 Top-K 记录 `recordId`、`selector`、`kind` 与 6 位小数 `score`）。

### 08-click-position

本组验证 ADR-0007 点击偏移分层模型、确定性智能跨分辨率坐标公式、护栏分级与 GKD `v1.13.2` 严格校验纠偏：

- `adaptive-coordinates`（`operation: "click-position-adaptive"`）：覆盖 `formatPositionRatio`（最多 4 位小数去尾零、`-0` 归一、不做中心吸附）、`pixelToAdaptivePosition`（脱敏 Issue #17 快手弹窗卡片右上角微外偏移、全屏拉伸容器贴顶/贴底 `width * k`、卡片中段 `height * k`、高宽比 `>= 1.4` 外沿负值、按屏幕比例以及零宽/零高除零字段级拦截）、`detectPositionAnchor`（`node` / `screen` / `custom`）、`switchPositionDraftAnchor`（`node ↔ screen` 锁落点、`random = 0.5`、`fallbackPixel`）、`reanchorPositionDraft`（全屏容器换弹窗卡片锁落点不跳变、退化锚点保留原草稿）与 `resolvePositionDraft`（清理 `undefined`/`null` 键与逐字段报错）。
- `position-guardrails`（`operation: "click-position-guardrails"`）：覆盖 `evaluatePositionGuardrails`（合法节点外偏移通过、屏幕越界/除零/`action` 冲突/`swipeArg` 共存硬阻断、以及全部 9 个软警示码：裸大容器锚点、`|k| > 1.5` 外推、全屏/屏幕比例漂移、写死绝对像素、缺范围/缺 `visibleToUser`/低 `actionCd`、左右 6%/顶底 5% 手势区、落点命中危险 CTA 与广告热区控件）与 `formatPositionSummary`（`按节点 · 右外 5.6%, 上外 5.7%`、`按屏幕 · 89.8%, 27.4%`、`自定义表达式`）。
- `strict-validation-and-hard-errors`（`operation: "click-position-validation"`）：覆盖严格校验拒绝规则组级 `action`/`position`/`swipeArg`、放行 `clickCenter`/`longClickCenter`/省略 `action` 搭配 `position`、拦截 `click`/`clickNode`/`longClick`/`longClickNode`/`back`/`none`/`swipe` 搭配 `position` 及 `position + swipeArg` 共存、非 `strict` 兼容保留并记录 `warnings`、以及 `collectAppDraftPositionHardErrors` 统一硬门禁（校验错误 + 组级 `position` + 运行期除零 + 屏幕越界）。
- `local-offset-candidates`（`operation: "click-position-local-candidates"`）：覆盖本地点击偏移候选生成与评分分流——① 脱敏 Issue #17 快手弹窗卡片右上角微外偏移 `×`（跳过 `@` 抬升、豁免锚点不可点与卡片面积扣分、默认附加 `[visibleToUser=true]`、输出规则级 `action: "clickCenter"` + 干净 `position` 与 `AppRuleDraft` 严格校验通过）；② 裸全屏 `ViewGroup` 锚点保留高风险重罚并输出「+ 加特征」/弹窗卡片引导；③ 落点落在危险“立即下载”CTA 按钮触发落点 CTA 惩罚（`-90` + `-40` + 动作计划 `-60`）；④ `reapplyPositionDraftToCandidates` O(N) 轻量更新与全量重算逐字段一致；⑤ `getNodeSelectionOptions(..., includeFullscreenContainers)` 祖先链大容器选点与 `CustomScenario` 可选 `positionDraft` 解析/序列化对齐。
- `flow-and-library-compat`（`operation: "click-position-flow-and-library"`）：覆盖三态混排 Flow（普通点击 + 点击偏移 + 滑动 + 低延迟确认）的规则级装配、`stringifyFlowRuleDraft`、`collectFlowDraftHardErrors`、三态步骤徽章 `formatFlowStepActionBadge` 与过渡延迟提示 `collectFlowStepTransitionHints`；订阅规则库 `inspectLibraryGroup` 的 `hasPosition`、历史组级 `action`/`position`/`swipeArg` 兼容警告与 `migrateLegacyGroupCoordsToRules` 无损下沉迁移；以及测试订阅已导入判重 `wasSelectorImported`/`importedRuleKey`（区分不同 `position` 与无 `position`）与同名组 `canMergeGroups` 运行时隔离。
- `ai-position-verify`（`operation: "click-position-ai-verify"`）：覆盖 AI 点击偏移三档落点偏差验靶与自动返修（① AI 改选更稳弹窗卡片锚点且实算落点距离 `<= 4% shortSide` 精准通过不判 `wrong_target`；② `4%~8% shortSide` 通过并记录软提醒且 `needsRepair: false`；③ `> 8% shortSide` 判 `wrong_position` 且 `needsRepair: true`；④ 组级 `position`、`clickNode + position` 冲突、屏幕越界 `position_out_of_bounds`、落点命中危险下载 CTA 判失败/触发自动返修）；`overrideAiCandidatePosition` / `restoreAiCandidatePosition` 多次覆写保原值与 `longClickCenter` 保留；以及 `retrieveOnDeviceFewShot` 默认模式零污染过滤 `click_position` 范例与 `includePosition: true` 优先召回对照。

## 更新算法时的操作顺序

1. **先改 TypeScript 实现**，并跑通现有 `vitest` 与相关 `bench/` 指标（如 `bench:heuristic`、`bench:rank`、`bench:cross-version`、`bench:rag`）。
2. **同步更新黄金样例**：修改 `*.input.json` 后，用真实 TypeScript 领域函数重新计算并更新对应 `*.expected.json`；禁止手写期望值。核对 `src/lib/domainContracts.test.ts` 全部通过，且对外 `AppRuleDraft` 仍无 `null` 键与工具私有字段。
3. **紧接着同步 Kotlin 实现**，直到 Android `JUnit 4` 对同一套 `contracts/fixtures/` 100% 通过，才允许合入。
4. **破坏性契约变更**：递增 `contractVersion` / `schemaVersion`，在 README 记录变更原因，并提供确定性迁移函数与旧数据回归测试。
5. 升级 `@gkd-kit/selector` 时，必须先同步根目录 `package.json` 与 Android `:gkd-selector` 的锁定版本，再更新选择器相关黄金样例。
