---
title: 确定滑动规则的领域术语、数据模型与跨分辨率坐标方案
status: closed
labels:
  - wayfinder:grilling
mode: HITL
assignee: wayfinder-session
blocked_by:
  - 01-gkd-swipe-spec-and-community-practices.md
  - 02-codebase-swipe-extension-points.md
---

# 确定滑动规则的领域术语、数据模型与跨分辨率坐标方案

## 问题

基于 [调查 GKD 官方与社区的滑动规则规范及实战坑点](01-gkd-swipe-spec-and-community-practices.md) 和 [梳理现有代码库中滑动规则的扩展点与假设冲突](02-codebase-swipe-extension-points.md) 的事实结论，需要拍板滑动规则的核心领域建模与数据结构决策：

1. **领域术语（同步更新 `CONTEXT.md`）**：
   - 如何精确区分点击规则中的「选点 / 目标节点」与滑动规则中的「触发特征节点（`matches`）」及「滑动轨迹（起点、终点、时长）」？
   - 「认特征滑屏（屏幕比例坐标）」与「认节点滑节点（节点相对坐标）」在界面和文档中应采用什么通俗且无歧义的标准命名？
2. **跨分辨率坐标表达策略**：
   - 在截图上选预设或拖拽起终点后，工具应生成哪种 GKD `Position` 表达式格式（例如优先使用 `screenWidth`/`screenHeight` 比例还是 `left`/`top`/`width`/`height` 相对表达式）？
   - 两种坐标基准之间何时自动选用、是否允许用户手动切换、切换时坐标如何换算与保留精度？
3. **数据模型与兼容性边界**：
   - `RuleDraft`、`RuleSettings`、`RuleActionPlan`、流程 `Step` 如何承载 `swipeArg` 及未完成轨迹的草稿态？
   - 面向低版本 GKD 或正式版/Debug 版交付时，是否需要版本兼容提示或校验降级策略？

## 解决结论

已完成 4 项核心决策，并同步沉淀至 [CONTEXT.md](../../../CONTEXT.md#L77-L88) 与 [ADR-0005](../../adr/0005-swipe-rule-model-and-v113-coordinate-contract.md)：

1. **领域术语（已内联写入 `CONTEXT.md`）**：确立「**触发节点（Trigger Node）**」「**滑动轨迹（Swipe Trajectory）**」「**坐标基准（Coordinate Anchor）**（分为**按屏幕滑动**与**按节点滑动**两档）」的标准词汇，彻底解耦滑动触发节点与点击目标。
2. **跨分辨率坐标方案**：主界面保持「按屏幕滑动 / 按节点滑动」两档，统一生成两位小数正向比例表达式（分别采用 `x/y` + `screenWidth/screenHeight` 与 `left/top` + `width/height`，避免 `right`/`bottom` 反向扣减混淆，绝不生成写死像素常量）。默认「按屏幕滑动」，卡片/横幅侧滑预设自动切「按节点滑动」；手动切换基准按当前快照反算等效比例保持箭头位置尽量不跳变，点方向预设按当前基准重算安全轨迹；底层、预览与 AI 完整兼容跨轴混搭/复杂表达式（标记 `custom`）。
3. **分层数据模型与规则级归属**：编辑草稿态（`RuleSettings.swipeDraft`，记录 `anchor`、起终点与 `duration`）与 GKD 产物态（规则级 `RuleDraft.swipeArg` / `RuleActionPlan.swipeArg`）分层；非滑动动作保留草稿但不输出 `swipeArg`；异常表达式保留输入并字段旁报错；本工具生成的 `action: "swipe"` 与 `swipeArg` 始终落规则级、不提升至组级，保证「流程」中点击与滑动步骤安全混排。
4. **严格校验、前端求值器与通道兼容**：前端自建无 `eval`、兼容 Chromium 74 的 GKD `v1.13+` 纯四则表达式解析/求值器，同时服务静态校验、AI 拦截、画布预览与多快照越界检查；本工具/AI 生成强制显式 `action: "swipe"`、正整数 `duration`、双轴完备 `start`/`end`、无 `null` 键、不混带 `position`、`strict` 穿透子键；外部订阅导入兼容合法组级继承与省略 `end`，但对 `v1.13+` 必报错写法直接报兼容错误；下发继续仅走 `/api/updateSubscription` 与 `/api/appendRules`（不接入 `/api/execSelector`），交付时附 GKD `1.13+` 与「轨迹提示」轻引导。
