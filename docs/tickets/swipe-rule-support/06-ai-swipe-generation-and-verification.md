---
title: 设计 AI 辅助的滑动生成、校验与失败反馈闭环
status: closed
labels:
  - wayfinder:grilling
mode: HITL
assignee: wayfinder-session
blocked_by:
  - 01-gkd-swipe-spec-and-community-practices.md
  - 03-domain-model-and-coordinates.md
  - 05-local-generation-presets-and-guardrails.md
---

# 设计 AI 辅助的滑动生成、校验与失败反馈闭环

## 问题

依据 [调查 GKD 官方与社区的滑动规则规范及实战坑点](01-gkd-swipe-spec-and-community-practices.md)、[确定滑动规则的领域术语、数据模型与跨分辨率坐标方案](03-domain-model-and-coordinates.md) 与 [设计本地滑动候选生成、预设场景与防误滑护栏策略](05-local-generation-presets-and-guardrails.md) 的结论，确定内置 AI 与外部 AI 在滑动规则中的完整闭环设计：

1. **求助提示词与输出契约**：
   - 提示词如何准确向大模型传达当前是滑动规则、用户选中的特征节点、以及用户已设定的轨迹意图（或请求 AI 结合截图建议轨迹与时长）？
   - `aiRuleContract.ts` 如何规范 `action: "swipe"` + `swipeArg` 的输出示例与约束，减少大模型编造非法字段或函数调用？
2. **AI 候选提取、静态校验与用户覆盖**：
   - `aiCandidateVerification.ts` 需要增加哪些滑动专属校验（`swipeArg` 字段与表达式白名单校验、在当前快照尺寸下试算起终点像素坐标检查越界/过短、豁免 `clickable=false` 检查、防狂滑参数检查）？
   - 当 AI 给出的 `matches` 很好但轨迹不够准时，用户如何在不重新请求 AI 的情况下直接拖拽起终点覆盖并保留该候选？
3. **实测失败反馈迭代**：
   - 在多轮 AI 反馈表单中，针对滑动规则特有的失败现象（如“触发了但没滑走/距离太短”“滑动方向反了”“连续反复滑停不下来”“误触发了非目标页面”），应提供哪些结构化反馈选项并回传给 AI 修订？

## 解决结论

已完成 AI 辅助滑动规则生成、验靶去重与多轮失败反馈的 3 项核心决策（同时收口了原迷雾中的「真机调试与轨迹核对辅助」）：

1. **按动作模式条件注入滑动契约与参考轨迹**：
   - 仅在滑动模式（或流程含滑动步骤）时，向 `aiRuleContract.ts`、`helpPrompt.ts`、`flowDraft.ts` 与 `aiModel.ts` 注入 GKD `v1.13+` `swipeArg` 硬规则与标准示例（显式 `action: "swipe"`、正整数 `duration`、9 变量纯四则、严禁 `^`/函数/`null` 键/写死像素、不混带 `position`、必加 `[visibleToUser=true]` 与防连滑参数），**同时关闭**对 `clickable=false` 的 `clickCenter`/`@` 抬升警示，避免污染点击模式与浪费 token。
   - 用户当前已选/已画的坐标基准、方向、起终点与时长作为「可优化参考」置于 `"应用信息："` 之后（防止被 `trimHeaderPreservingCriticalFacts` 裁剪），允许 AI 结合截图给更安全/更准的轨迹或防连滑建议。
   - 在 `distilledFewShot.json` 中补充 2～3 条社区实测滑动范例（短视频按屏幕上滑、卡片按节点侧滑），仅滑动模式下召回。
2. **验靶去重修复与画布原地微调 AI 候选**：
   - 修复 `aiCandidateVerification.ts` 的 `candidateCoreFingerprint` 遗漏 `swipeArg`（及 `position`）的 Bug，彻底消除同选择器不同轨迹被 `deduplicateCandidatesByRule` 静默吞掉的问题。
   - 复用 ADR-0005 的前端表达式求值器与 Ticket 05 的硬/软分级：缺 `swipeArg`、非正整数 `duration`、非法表达式、`null` 键、混带 `position` 或起终点越界直接判静态失败并触发自动返修（修正 `buildAiStaticFailurePrompt` 不再对滑动候选输出 `clickCenter` 提示）；写死绝对像素、落入边缘手势区、距离过短、缺 `[visibleToUser=true]` 或冷却过短仅扣分与提示，不强行重跑 AI。
   - 选中 AI 滑动候选时画布实时预览其触发节点与轨迹箭头；用户直接在画布拖动绿/橙圆点、点方向预设或改时长时，**原地覆盖更新该 AI 候选的 `swipeArg`** 并重跑静态校验与评分（无需重调大模型），卡片挂 `已微调轨迹` 轻标并支持一键「恢复 AI 原轨迹」。
3. **分根因多轮滑动失败反馈与真机「轨迹提示」引导**：
   - 滑动候选专用反馈选项：触发类（`未触发`、`误滑了正常页面`、`反复狂滑停不下来`）、手势类（`触发了但没滑走（距离/时长/边缘问题）`、`滑动方向反了或位置偏了`）、兜底（`其他`）。
   - `formatFeedbackHistoryForPrompt` 与 `buildExternalFeedbackPrompt` 完整附带历史 `action`、`swipeArg`、`actionCd`、`actionDelay`；仅在 `未触发` / `误滑了正常页面` 时禁止复用原 `matches`，对**手势类**或**反复狂滑**反馈明确允许 AI **保留已命中的触发选择器**，集中修订 `swipeArg` 或防连滑参数。
   - 在滑动规则的测试区与失败反馈顶部附一句轻量引导：建议在 GKD 设置中开启「**轨迹提示**」，真机直观分辨是未触发还是划偏/太短/边缘拦截，不做繁琐诊断弹窗。
