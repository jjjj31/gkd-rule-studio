---
title: 确定点击偏移的领域术语、数据模型与跨分辨率坐标方案
status: closed
labels:
  - wayfinder:grilling
mode: HITL
assignee: wayfinder-session
blocked_by:
  - 01-gkd-position-spec-and-community-practices.md
  - 02-codebase-position-extension-points.md
---

# 确定点击偏移的领域术语、数据模型与跨分辨率坐标方案

## 问题

基于 [调查 GKD 官方与社区的点击偏移（position）规范及实战最佳实践](01-gkd-position-spec-and-community-practices.md) 和 [梳理现有代码库中点击偏移（position）的可复用底座与扩展冲突点](02-codebase-position-extension-points.md) 的事实结论，需要拍板点击偏移的核心领域模型与坐标契约：

1. **领域术语（同步更新 `CONTEXT.md`）**：
   - 点击偏移中「被选择器匹配的节点」和「实际要点击的偏移坐标点」应采用什么标准中文/英文术语，如何与现有 `CONTEXT.md` 中的「选点」「触发节点」「坐标基准」保持清晰区分又不制造多余概念？
2. **跨分辨率坐标表达策略**：
   - 在容器内偏移、锚点外偏移、按屏幕比例定位三种场景下，工具默认生成的 `GkdPosition` 表达式应采用什么策略（例如：按最近边/四角自动选择 `left/right` × `top/bottom` 还是统一 `left/top`？横向/纵向是否支持等比 `width` 写法，还是统一按自身 `width`/`height` 比例？节点外偏移如何生成稳定表达式）？
   - 手动切换坐标基准（节点相对 / 屏幕比例 / 自定义表达式）时，如何按当前快照反算视觉等效坐标，避免准星跳变？
3. **分层数据模型与产物规则**：
   - 参照 [ADR-0005](../../adr/0005-swipe-rule-model-and-v113-coordinate-contract.md)，`RuleSettings` 如何承载编辑态 `positionDraft`（关闭偏移或切去滑动模式时保留草稿不丢失）？
   - 生成的产物规则是否始终落规则级、显式输出 `action: "clickCenter"`（或不写 `action`），并与 `swipeArg` / `clickNode` 保持严格互斥校验？
   - 是否需要新增 ADR 固化点击偏移的坐标契约与模型决策？

## 解决结论

已完成 4 项核心决策，并同步沉淀至 [CONTEXT.md](../../../CONTEXT.md#L77-L95) 与 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)：

1. **Kotlin 重构后的双端交付口径**：领域逻辑沿 `contracts/` 黄金样例保持 TypeScript 与 Kotlin 双端 100% 对齐；点击偏移的新交互 UI 仅在 Android 原生 Kotlin/Compose（`android/.../nativeui/`）落地，WebView（`src/components/`）仅保持数据兼容与无损透传，不再堆叠新前端 UI。
2. **领域术语（已即时写入 `CONTEXT.md`）**：新增「**锚点节点（Anchor Node）**」与「**偏移落点（Click Position）**」，并将「**坐标基准（Coordinate Anchor）**」泛化为滑动轨迹与点击偏移共用的「按节点 / 按屏幕」两档参考系，清晰区分普通点击目标、滑动触发节点与点击偏移锚点节点。
3. **确定性智能跨分辨率坐标契约**：
   - 默认坐标基准为**按节点偏移（`node`）**；比例系数保留**最多 4 位小数并去除尾零**（不隐式吸附）。
   - 自动选边与纵轴变量阈值：横轴以锚点中线分界取 `left` / `right`，纵轴以锚点中线分界取 `top` / `bottom`（锚点外偏移自动生成负系数）；拉伸型竖向容器（`height >= screenHeight * 0.65` 或 `height / width >= 1.4`）且落点在顶/底缘 35% 以内（含外沿）时纵轴乘 `width`，其余场景（卡片/横条/文字/中段）乘 `height`；按屏幕模式输出 `x: "screenWidth * k", y: "screenHeight * k"`；高级表单保留自由改写为 `custom`。
   - 切换基准或更换锚点节点时，锁定当前画布落点像素 `(px, py)` 反算等效表达式，保持准星不跳变；退化零宽/零高锚点禁止除零并给出字段级拦截。
4. **分层模型、显式动作契约与历史校验纠偏**：
   - `RuleSettings.positionDraft`（含 `enabled`、`anchor`、`position`）与规则级产物 `RuleDraft.position` / `RuleActionPlan.position` 分层承载，关闭偏移或切去滑动模式时草稿保留不丢；导出严格剥离 `null` 键并仅落规则级。
   - 生成的点击偏移规则强制显式输出 `action: "clickCenter"`（存量长按保持 `"longClickCenter"`），防止 `action: "click"` 被可点击容器截胡与 `/api/execSelector` 默认 `none`。
   - 双端 `GkdRuleValidation` 同步修正误允许规则组级 `action`/`position`/`swipeArg` 继承的缺陷（strict 下拒绝组级、非 strict 导入给兼容提示并支持迁移），并补齐 `action + position` 联动 strict 校验（拦截 `click`/`clickNode`/`longClick`/`longClickNode`/`back`/`none`/`swipe` 混带 `position`）；Kotlin 端同步将重复定义的 `domain.rules.GkdPosition` 与 `domain.swipe.GkdPosition` 收敛为共享坐标基础类型。
