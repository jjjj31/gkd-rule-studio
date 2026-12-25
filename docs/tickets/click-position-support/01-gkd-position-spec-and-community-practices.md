---
title: 调查 GKD 官方与社区的点击偏移（position）规范及实战最佳实践
status: closed
labels:
  - wayfinder:research
mode: AFK
assignee: gkd-position-spec-researcher
blocked_by: []
---

# 调查 GKD 官方与社区的点击偏移（position）规范及实战最佳实践

## 问题

虽然 [调查 GKD 官方与社区的滑动规则规范及实战坑点](../swipe-rule-support/01-gkd-swipe-spec-and-community-practices.md) 已经核实了 `GkdPosition` 的基础键名与 `v1.13+` 表达式白名单，但在把「点击偏移（`position`）」做成一等能力前，仍需针对**点击语境**核实一手源码与社区实战事实：

1. **`position` 与 `action` 的精确联动契约（GKD `v1.13+` 源码）**：
   - 规则或规则组配置了 `position` 且省略 `action` 时，GKD 运行时的默认动作是什么？显式写 `action: "clickCenter"` 与省略 `action` 有无行为差异？
   - 若规则同时配置了 `position` 和 `action: "clickNode"` / `action: "longClickNode"` / `action: "longClickCenter"` / `action: "back"` / `action: "none"`，GKD 编译期与运行期各自如何处理（报错、忽略 `position` 还是按 `position` 执行）？
   - 规则组级 `position` 与规则级 `position` 的继承/覆盖规则是什么？规则级能否清空或覆盖组级 `position`？
   - `position` 求值结果为负数、超出节点矩形（节点外偏移）或超出屏幕边界时，GKD 运行时的精确判定与失败日志行为是什么？
   - `/api/updateSubscription` 与 `/api/appendRules` 对带 `position` 规则的校验与错误码细节有无特别之处？
2. **社区主流订阅的真实 `position` 最佳实践**：
   - 调研主流开源 GKD 订阅（如 `AIsouler/GKD_subscription` 等）中高频使用的 `position` 写法模式：
     - **容器内偏移**（如弹窗右上角 `×`、广告角标）：社区更常用 `left/top` 还是 `right/top` / `right/bottom` 四角锚定？为何大量规则同时用 `width * 比例` 计算横向和纵向（例如 `right: "width * 0.13", top: "width * 0.08"`），在什么场景下用 `height * 比例` 更合适？
     - **锚点外偏移**（识别内部稳定文字/按钮，点击其外部的关闭按钮）：社区实际怎么写负数或超界表达式（如 `top: "-height * ..."`、`right: "-width * ..."` 或 `left + width`），有哪些稳定套路和踩坑点？
     - **按屏幕比例定位（`x/y`）与跨轴混搭（如 `x` + `top`）**：社区在哪些典型场景会使用它们？
3. **跨分辨率/宽高比漂移与防误触实战坑点**：
   - 面对不同分辨率、不同长宽比（16:9 / 20:9 / 平板 / 折叠屏）与系统刘海/状态栏，哪种 `position` 写法最稳、哪种最容易点偏？
   - 结合 [希望再加一个点击偏移](https://github.com/jjjj31/gkd-rule-studio/issues/17) 的快手弹窗场景（大容器 `ViewGroup` vs 内部稳定文字锚点），社区如何选择锚点节点以及配套的 `fastQuery`、`matchRoot`、`visibleToUser`、`actionDelay`、`actionCd`、`actionMaximum` 护栏参数？

## 解决结论

已完成 GKD `v1.13.2` 一手源码核实、两大头部社区订阅（7,307 条规则 / 115 条 `position` 规则）全量统计与 Issue #17 快手弹窗拆解，完整报告已落盘至 [gkd-click-position-spec-and-community-2026-12-20.md](../../research/gkd-click-position-spec-and-community-2026-12-20.md)。

核心决策依据摘要：
- **`action` 联动与规则级归属**：GKD 仅在规则级支持 `position`（规则组级会被解析器静默丢弃）；自动匹配下带 `position` 省略 `action` 默认走 `clickCenter`，但 `/api/execSelector` 省略会走 `none`，而显式 `click` 在节点 `clickable=true` 时会静默忽略 `position`，因此本工具生成偏移点击规则应统一落在规则级并显式输出 `action: "clickCenter"`（长按用 `"longClickCenter"`）。
- **编译与越界边界**：无论 `action` 为何，非法 `position` 均会使整组失效并让 `/api/appendRules` 返回 `RuleInvalidPosition`；`/api/updateSubscription` 则会静默入库后标记整组无效，需客户端前置拦截。节点外偏移（负数/超节点矩形）原生合法；仅当最终坐标超出屏幕闭区间或除零/非有限时中止且不回退中心点、不消耗次数。
- **坐标写法与锚点选择**：居中弹窗优先锚定弹窗卡片容器（搭配微偏移如 `right`/`top` 或 `left: "width * 1.05", top: "height * -0.06"`），全屏容器顶/底部按钮纵轴用 `width * k`，行内居中用 `height * 0.5`，避免对小文字锚点做高倍外推及在非全屏/小窗场景滥用 `x/y`。
