---
title: 汇总输出点击偏移（position）正式产品设计规格
status: closed
labels:
  - wayfinder:task
mode: AFK
assignee: wayfinder-session
blocked_by:
  - 05-local-generation-and-offset-guardrails.md
  - 06-ai-position-generation-and-verification.md
  - 07-flow-mixing-and-existing-position-editing.md
---

# 汇总输出点击偏移（position）正式产品设计规格

## 问题

在全部研究、原型与设计决策 ticket（[调查 GKD 官方与社区的点击偏移（position）规范及实战最佳实践](01-gkd-position-spec-and-community-practices.md) 至 [确定多步流程混排、条件编辑与存量点击偏移规则兼容边界](07-flow-mixing-and-existing-position-editing.md)）关闭后，将所有已拍板决策、领域术语（[CONTEXT.md](../../../CONTEXT.md)）、架构约束（[ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)）、原生 Compose 交互定稿 D（[click-position-interaction-prototype-2026-12-24.html](../../research/click-position-interaction-prototype-2026-12-24.html)）、本地与 AI 护栏、多步流程与存量兼容边界、以及面向 TS + Kotlin 双端 `contracts/fixtures/08-click-position/` 黄金样例（含 Issue #17 快手弹窗脱敏回归案例）的研发切片与验收门禁，统一收敛为正式产品设计规格 `docs/specs/click-position-support-spec.md`，并附带面向 [希望再加一个点击偏移](https://github.com/jjjj31/gkd-rule-studio/issues/17) 的简短社区回复草稿（不自动发帖），供下一阶段直接交接进入实现。

## 解决结论

已汇总全部 7 份前置研究、原型与决策结论，生成并落盘正式产品设计规格：[Android 版 GKD Rule Studio 点击偏移（position）产品设计规格](../../specs/click-position-support-spec.md)，涵盖领域术语与分层模型（[ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)）、智能跨分辨率坐标公式与换锚点锁定反算、双端 `GkdRuleValidation` 历史偏差修复、原生 Compose 定稿 D 交互规范、本地锚点锁定与硬/软分级护栏、AI 多模态标注/三档偏差验靶/原地微调与分根因反馈、Flow 三态混排与存量规则兼容、M1–M4 研发切片与 TS+Kotlin/真机验收门禁，并附 Issue #17 社区回复草稿（未自动发帖）。整张规划地图 8/8 全部关闭，已抵达目的地，可交接进入实现。
