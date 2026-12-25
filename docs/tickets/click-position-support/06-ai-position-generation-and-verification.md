---
title: 设计 AI 辅助的点击偏移生成、校验与失败反馈闭环
status: closed
labels:
  - wayfinder:grilling
mode: HITL
assignee: wayfinder-session
blocked_by:
  - 01-gkd-position-spec-and-community-practices.md
  - 02-codebase-position-extension-points.md
  - 03-domain-model-and-position-coordinates.md
---

# 设计 AI 辅助的点击偏移生成、校验与失败反馈闭环

## 问题

基于 [调查 GKD 官方与社区的点击偏移（position）规范及实战最佳实践](01-gkd-position-spec-and-community-practices.md)、[梳理现有代码库中点击偏移（position）的可复用底座与扩展冲突点](02-codebase-position-extension-points.md)、[确定点击偏移的领域术语、数据模型与跨分辨率坐标方案](03-domain-model-and-position-coordinates.md) 与 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)（含 TS `helpPrompt.ts`/`aiCandidateVerification.ts` 与 Kotlin `WorkspaceHelpPromptBuilder.kt`/`AiCandidateVerification.kt` 双端契约对齐），拍板内置 AI 与外部 AI 的点击偏移闭环：

1. **提示词上下文与坐标契约注入**：
   - 当用户开启点击偏移或标明了“期望偏移落点 `(x, y)` 但选不到节点”时，提示词应如何向 AI 传递锚点节点候选、期望落点像素坐标、屏幕与锚点几何信息，以及 GKD `v1.13+` `position` 表达式白名单、显式规则级 `action: "clickCenter"` 与禁止项（取消不可点节点强推 `@` 抬升）？
   - 多模态截图（若开启，如 Kotlin `WorkspaceAiImageEncoder.kt`）上是否需要标注用户期望点击的十字准星或锚点框，帮助视觉模型判断偏移位置？
2. **AI 候选解析、验靶与原地微调**：
   - AI 返回带 `position` 的规则时，如何校验表达式合法性、`action`/`position` 联动与屏幕越界、计算实际落点并对比用户期望落点偏差、豁免大容器锚点误罚，并确保指纹去重不会误合并不同 `position` 的同选择器候选？
   - 用户在原生 Compose 工作区采纳 AI 生成的带 `position` 候选后，如何支持在画布上原地预览与通过放大镜微调落点？
3. **失败反馈回流**：
   - 当用户反馈“触发了但点偏了 / 没点到关闭按钮”时，重试提示词如何回传上一轮 `position` 并区分“锚点选择器漂移”与“仅偏移落点坐标不准（保留原锚点 selector，放宽禁复现限制）”两类根因？

## 解决结论

已完成内置 AI 与外部 AI 的点击偏移提示词契约、多模态视觉标注、三档偏差验靶与分根因反馈闭环 3 项核心决策（纯领域验靶/提示词与黄金样例按 `contracts/` 双端对齐，画布原地微调与多模态截图绘制落地原生 Kotlin/Compose）：

1. **按需注入 `position` 契约、允许换更稳锚点与多模态绿框/红十字标注**：
   - 仅在开启点击偏移（或流程含偏移步骤）时，向双端提示词构建器（`aiRuleContract.ts` / `helpPrompt.ts` / `flowDraft.ts` 及 Kotlin `WorkspaceHelpPromptBuilder.kt`）注入 `AI_POSITION_RULE_CONTRACT` 与标准示例：强制规则级显式 `action: "clickCenter"`、严禁写规则组级、9 变量纯四则、禁 `^`/函数/`null`/写死像素、与 `swipeArg` 互斥、说明拉伸竖容器贴边用 `width * k` 与 `[visibleToUser=true]`，并**关闭**不可点击节点强推 `@` 抬升警示。
   - 用户当前锚点边界、期望偏移落点像素 `(px, py)` 与参考 `position` 表达式作为上下文置于 `"应用信息："` 之后（防止超长裁剪丢失），并**显式允许 AI 改选同弹窗内更稳的锚点节点（如将全屏 `ViewGroup` 换为弹窗卡片）并重算相对 `position`**。
   - 多模态开启时，[WorkspaceAiImageEncoder.kt](../../../android/app/src/main/java/com/gkdrulebuilder/android/nativeui/workspace/WorkspaceAiImageEncoder.kt) 升级绘制与画布一致的**绿色锚点框 + 珊瑚红偏移落点十字准星 + 虚线连接**；在 TS 与 Android 同步的 `distilledFewShot.json` 中补充 2～3 条社区实测点击偏移范例（弹窗卡片微外偏移、全屏贴边 `width * k`、行内 `height * 0.5`），仅偏移模式召回。
2. **三档落点偏差验靶、自动返修门禁与画布原地微调**：
   - **验靶真值切换**：对含有效 `position` 且存在用户期望落点 `(targetX, targetY)` 的 AI 候选，以选择器命中的锚点节点实时求值 `(evalX, evalY)`，按屏幕短边 `shortSide = min(screenWidth, screenHeight)` 欧氏距离分三档判定（不再因 AI 换了更稳的锚点而误判 `wrong_target`）：
     - `≤ 4% shortSide`（1080p 约 ≤ 43px）：**精准通过**，不扣分；
     - `4% ~ 8% shortSide`（1080p 约 43~86px）：**通过并给软提醒**（提示偏移像素，可在画布原地微调），不强制重跑 AI；
     - `> 8% shortSide`（1080p > 86px）：判 **`wrong_position` 静态失败并触发自动返修**，向 AI 反馈 `(evalX, evalY)` 与 `(targetX, targetY)` 的精确偏差 `(Δx, Δy)`。
   - **硬错误返修与评分校准**：`position` 表达式非法/缺轴/`null` 键、规则组级 `position`、`action+position` 静默冲突、求值除零或屏幕越界直接判静态失败触发自动返修（且 `buildAiStaticFailurePrompt` 严禁对偏移候选建议 `@` 抬升）；`executionReadinessAdjustment` 同步沿用 [设计本地点击偏移候选生成、锚点引导与防误触护栏策略](05-local-generation-and-offset-guardrails.md) 口径，豁免锚点不可点/有特征卡片扣分，危险 CTA 改查 `(evalX, evalY)` 处控件；保持 `candidateCoreFingerprint` 纳入 `position`（去重不吞异坐标候选）。
   - **画布原地微调（零重调大模型）**：原生 Compose 工作区选中含 `position` 的 AI 候选时画布实时渲染绿色锚点框 + 珊瑚红准星；用户用 2.6× 放大镜、`±2px` 微调键、切基准或高级表达式修改时，**原地覆写该候选的规则级 `position`**（保留 `originalPosition`）、重跑静态验靶与评分，卡片挂 `已微调落点` 徽章并支持一键「恢复 AI 原坐标」；复制/加入测试前统一过 `collectAppDraftPositionHardErrors` 硬门禁。
3. **分根因多轮真机失败反馈与「轨迹提示」引导**：
   - 点击偏移候选专用结构化反馈项：
     - **触发/锚点类**（禁复现原 `matches`，要求换锚点或加特征收窄）：`未触发（规则没匹配到锚点）`、`误触发了正常页面（锚点太宽泛）`；
     - **坐标/时机类**（明确允许保留已验证命中的原锚点 `matches`，集中修订 `position` 或时机参数）：`触发了但点偏了（落点没对准目标）`、`触发了但没点掉（疑似动画未稳/穿透连点或点击被遮挡）`；
     - **兜底**：`其他`。
   - 反馈历史与外部 AI 重试提示词完整回传上一轮的 `action`、`position`、`actionDelay`、`actionCd`、`matchRoot`；在点击偏移测试区与失败反馈顶部附轻量引导，建议开启 GKD「轨迹提示」直观看清真机红点落位。
