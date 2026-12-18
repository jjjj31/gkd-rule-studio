---
title: 确定多步流程混排与存量滑动规则二次编辑边界
status: closed
labels:
  - wayfinder:grilling
mode: HITL
assignee: wayfinder-session
blocked_by:
  - 05-local-generation-presets-and-guardrails.md
---

# 确定多步流程混排与存量滑动规则二次编辑边界

## 问题

在 [确定滑动规则的领域术语、数据模型与跨分辨率坐标方案](03-domain-model-and-coordinates.md) 与 [设计滑动规则的创建入口与截图双轨交互原型](04-swipe-authoring-and-canvas-prototype.md) 落定，且 [设计本地滑动候选生成、预设场景与防误滑护栏策略](05-local-generation-presets-and-guardrails.md) 给出规则摘要与护栏规则后，需要拍板两个此前处于迷雾中的衔接边界：

1. **多步流程（Flow）混排**：
   - 在现有「流程（Flow）」里同时包含点击步骤和滑动步骤（例如“第 1 步先横滑露出按钮 → 第 2 步点击”）时，步骤条卡片、规则组装配（`preKeys` 衔接、仅规则级写 `action`/`swipeArg`）以及多快照正反例验证（含不同分辨率下 `swipeArg` 越界检查）如何呈现才不混乱？
   - `testSubscription.ts` 的“已导入重复检测”如何从仅比对 `matches` 扩展为区分 `action` 与 `swipeArg`，避免同选择器不同动作被误判重复？
2. **存量滑动规则二次编辑与条件编辑器**：
   - 从订阅规则库搜索/导入、或粘贴进工作区的现成滑动规则（可能带跨轴混搭表达式、组级继承 `action`/`swipeArg`、或合法省略 `end` 的原地按压）如何回显到改进版变体 A 的画布轨迹与轨迹条中？
   - `conditionEditor.ts` 对 `swipeArg` 应采取什么边界：只读透传并引导回画布/轨迹条修改（不再直接 `supported: false` 整条拒收），还是在条件表单内也支持直接改 `swipeArg`？

## 解决结论

已完成多步流程混排与存量滑动规则编辑的 2 项边界决策：

1. **多步「流程（Flow）」混排、多快照跨分辨率验证与导入去重**：
   - 每个 `FlowRuleStep` 独立承载动作模式与 `swipeDraft`；步骤条卡片显示简洁动作徽标（如 `点击` / `滑动 · 左滑 300ms`），切步骤时画布箭头与轨迹条自动同步；装配复用 `preKeys` 且 `action: "swipe"` 与 `swipeArg` 严格留在各自规则级（遵循 ADR-0005）；前一步为滑动且后一步为点击时给轻提示提醒按需留出后一步延迟。
   - `multiSnapshotValidation.ts` 正例验证除校验触发节点 `matches` 命中外，同步用对应快照自身的分辨率与命中节点边界求值 `swipeArg`，跨分辨率或横竖屏越界时明确报错；反例快照继续校验不误触发。
   - `testSubscription.ts` 将已导入判重（`wasSelectorImported` / `collectImportedRuleRecords`）升级为 `matches + action + 规范化 swipeArg/position`，并将 `action`/`swipeArg`/`position` 纳入 `GROUP_RUNTIME_FIELDS` 防止不同动作配置的同名组被 `canMergeGroups` 误合并。
2. **条件编辑器只读透传与外部存量滑动规则回显**：
   - `conditionEditor.ts` 将 `swipeArg`（及 `position`）升级为只读透传字段（补齐深比较 `sameValue` 与中文标签），不再直接返回 `supported: false` 拒收整条规则；用户可正常在表单内微调 `matches`、`visibleToUser`、`activityIds`、`actionCd` 等条件，轨迹字段仅展示人话摘要并引导回画布/轨迹条修改，保持单一编辑入口。
   - 外部存量滑动规则回显：组级继承的 `action: "swipe"` / `swipeArg` 按有效字段（`{ ...group, ...rule }`）展开渲染画布箭头与摘要；合法省略 `end` 的原地按压规则在画布渲染单点按压圆环（标 `按压 Nms`）并标注只读兼容，不擅自补 `end`；跨轴混搭/复杂表达式标 `custom` 照常预览，仅当用户主动拖动圆点时转为当前基准的标准比例表达式。
