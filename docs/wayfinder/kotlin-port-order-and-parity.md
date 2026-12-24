---
title: Kotlin 规则逻辑移植顺序与一致性验证方案
labels:
  - wayfinder:decision
status: active
parent: GKD Rule Studio 原生架构重构路线图
updated: 2026-12-20
---

# Kotlin 规则逻辑移植顺序与一致性验证方案

本文档基于 [领域契约边界](domain-contract-boundary.md) 与对 `src/lib/`、`bench/` 现有源码规模和基准测试的实测盘点，排定纯规则逻辑从 TypeScript 移植到 Kotlin 的分阶段顺序、跨端黄金样例体系，以及针对随机性、精度、版本差异、AI 候选和错误结果的一致性保障规则。

---

## 一、8 阶段 Kotlin 移植顺序（按依赖拓扑 + 业务波次推进）

原则：**先底层纯函数、后上层编排；先打通 Wave 1 主链路、再补全滑动/流程/AI/订阅；每完成一阶段立即接通双端黄金样例单测，绝不积压到最后统一对账。**

| 阶段 | 对应波次 | 移植范围（对应现行 `src/lib/` 与 `src/data/` 模块） | 关键依赖与产出 |
| --- | --- | --- | --- |
| **Stage 0** | Wave 0/1 | 接入本地 `:gkd-selector` 子模块（复用 `@gkd-kit/selector@0.6.1` 同源 37 个纯 Kotlin 文件 + JVM 正则 `actual`）+ 建立 `contracts/fixtures/` 双端测试夹具跑道 | Web `vitest` 与 Android `JUnit 4` 能共同读取同一份 JSON 样例 |
| **Stage 1** | Wave 1 | `snapshotNormalize.ts` → `nodePicker.ts`（355 行）→ `visualTarget.ts`（484 行） | 快照归一化、落点命中、视觉摞与周边上下文提取 |
| **Stage 2** | Wave 1 | `selectorSerialize.ts` → `selectorAdapter.ts`（对接 `:gkd-selector`）→ `selectorMatcher.ts`（435 行）→ `gkdRuleValidation.ts`（852 行） | 选择器编译、类型检查、`fastQuery` 资格判定、节点树反向命中与规则结构校验 |
| **Stage 3** | Wave 1 | `adSdkSignatures.ts` / `riskWords.ts` / `countdownText.ts` / `textVariableSelector.ts` → `selectorStrategies.ts`（2,075 行，先点击策略）→ `regionCandidates.ts`（850 行）→ `riskScoring.ts`（714 行）+ `rankFeatures.ts` + `candidateFilter.ts` + `candidateGuidance.ts` → `actionPlan.ts`（662 行）→ `ruleDraft.ts` | 完整本地点击候选生成、风险打分、首选排序与 GKD JSON5 规则序列化（**Wave 1 核心闭环达成**） |
| **Stage 4** | Wave 2 | `swipeExpression.ts`（864 行）→ `swipeGuardrails.ts`（485 行）→ `selectorStrategies.ts` / `regionCandidates.ts` 滑动与 `+ 加特征` 联合约束分支 | 9 变量坐标表达式求值/反算、双坐标基准、护栏硬错误/软提示、多特征 AND 候选生成 |
| **Stage 5** | Wave 2 | `androidLiteFlow.ts` + `flowSteps.ts` + `flowDraft.ts`（499 行）→ `testSubscription.ts`（703 行）+ `inlineRuleTesting.ts`（579 行）→ `snapshotExport.ts` + `customScenario.ts`（360 行） | 多步骤流程装配、内联测试状态机、测试订阅合成、快照 Markdown 导出与自定义场景解析 |
| **Stage 6** | Wave 3 | `aiRuleContract.ts` + `helpPrompt.ts`（1,066 行）→ `fewShotRetrieval.ts`（682 行，复用同一 `distilledFewShot.json`）→ `aiModel.ts` 纯逻辑层（配置规范化、思考档位翻译、JSON5 容错修复、候选解析、错误分类、自适应调优）→ `aiCandidateVerification.ts`（2,347 行：静态校验、确定性修复、重排、自动修复循环状态机） | 内置 AI 与外部 AI 全链路纯逻辑对齐（网络传输层单独归平台适配层） |
| **Stage 7** | Wave 3–4 | `subscriptionLibrary.ts` + `subscriptionTesting.ts` → `secretRedaction.ts` + `userFeedbackRedaction.ts` + `gkdCapabilities.ts` | 订阅链接归一化/解析/组检查、密钥与敏感词脱敏、GKD 能力速查数据 |

---

## 二、基准样例体系：把 TypeScript 设为黄金真相源

### 1. 共享黄金样例目录（`contracts/fixtures/`，每次提交必跑）
- 直接从现有成熟单测与回归集（如 `dongmanRegression.test.ts`、`selectorStrategies.test.ts`、`swipeGuardrails.test.ts`、`swipeTrajectory.test.ts`、`textVariableSelector.test.ts`、`aiCandidateVerification.test.ts`、`flowDraft.test.ts`）中抽取脱敏快照与代表场景，生成成对的 `input.json` + `expected.json`。
- **更新铁律（防双端漂移）**：
  - 每次有意改进规则算法时，先改 TypeScript 实现并跑通 `vitest` 与现有 `bench/` 指标（`bench:heuristic`、`bench:rank`、`bench:cross-version`、`bench:rag`），重新生成更新后的 `expected.json`；
  - 紧接着同步修改 Kotlin 实现，直到 Android `JUnit 4` 对同一套 `contracts/fixtures/` 100% 变绿，才允许合入。
- 首期必覆盖 7 组黄金夹具目录：
  1. `01-snapshot-normalize/`（含 `activityId: null` 桌面快照、深层嵌套树）
  2. `02-node-pick/`（视觉摞重叠图标/文字、不可点击子叶节点抬升、`+ 加特征`）
  3. `03-selector-validate/`（合法/非法语法、`fastQuery` 正反例、`getChild(-1)`、正则 `~=`）
  4. `04-click-candidates/`（开屏广告、弹窗关闭、倒计时文本变量化、广告 SDK 特征、重名/通用容器降权）
  5. `05-swipe-and-guardrails/`（按屏幕/按节点预设、9 变量表达式求值、非法时长/`position` 互斥硬错误、狂滑软提醒、原地按压只读兼容）
  6. `06-flow-and-export/`（多步骤 `preKeys` 链路、JSON5 导出无 `null` 键、快照 Markdown 导出）
  7. `07-ai-parse-and-verify/`（离线录制 AI 回复：残缺 JSON5 修复、静态校验失败诊断、确定性修复、重排、思考档位请求体翻译、Few-Shot Top-K 检索）

### 2. 现有 `bench/` 基准继续作为质量护栏
- 现有 `bench/heuristic.bench.ts`、`bench/rank.bench.ts`、`bench/cross-version.bench.ts`、`bench/rag.bench.ts` 与 `bench/llmReplay.bench.ts` 在网页/TS 侧继续保留，衡量跨版本命中率与召回质量；从中挑出高价值边缘样本定期沉淀进 `contracts/fixtures/` 锁定双端行为。

---

## 三、五大跨端漂移高发区处理规则

| 难点 | 漂移风险 | 强制一致性规则 |
| --- | --- | --- |
| **1. 随机性与时间** | `Date.now()` / `Math.random()` / 滑动表达式中的 `random` 变量导致输出不可比 | 领域纯函数严禁直调系统时钟与随机数，统一由入参注入 `nowMs`、`idSeed` 与 `randomValue`（跨端测试固定 `random = 0.5`） |
| **2. 浮点与取整差异** | JS `Math.round(-0.5) === 0` 与 JVM 舍入或浮点格式化细节差异 | 统一约定半值向正无穷取整 `floor(x + 0.5)`；坐标比例统一保留相同小数位规范化后再序列化；评分对比允许 `1e-6` 浮点容差，但**排序名次、首选 ID 与风险等级必须完全一致** |
| **3. 依赖与数据版本差异** | 网页升级 `@gkd-kit/selector` 或 `distilledFewShot.json` 后忘记同步 Android | 加一条自动化检查脚本：校验 `package.json` 的 `@gkd-kit/selector` 版本 == Android `:gkd-selector` 锁定版本；`distilledFewShot.json` 与 `gkdCapabilities` 保持单一文件源由构建脚本同步/共享，绝不手抄两份 |
| **4. AI 候选非确定性** | 在线 LLM 每次吐字不同，无法直接做双端等值断言 | **切开网络与纯逻辑**：在线模型请求不进一致性单测；把「提示词拼装 → Few-Shot 检索 → 请求参数构造 → 离线录制响应 JSON5 修复解析 → 静态验证 → 确定性修复 → 重排 → 自动修复判定」全部用录制夹具做 100% 确定性比对 |
| **5. 错误结果一致性** | 两端文案字眼略有不同导致测试脆弱，或漏报关键错误 | 跨端测试强制断言结构化 `DomainError` 的 `code`、`severity`（`hard`/`soft`）和 `field` 完全一致，同时校验 `message` 与 `hint` 非空可读 |

---

## 四、单阶段验收标准（Definition of Done）

任意 Stage（Stage 0 – Stage 7）只有同时满足以下 3 条才算移植完成：
1. 对应 `contracts/fixtures/<stage>/` 黄金样例已在 Web `vitest` 与 Android `testDebugUnitTest` 双端通过。
2. 未引入任何 Android `Context` / `Bitmap` / `View` 依赖到纯领域 Kotlin 包内（纯 JVM JUnit 4 毫秒级可跑）。
3. 现有 TypeScript 单测与 Android Java/Kotlin 全部既有单测零回归。
