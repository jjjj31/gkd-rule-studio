---
title: 调查 GKD 官方与社区的滑动规则规范及实战坑点
status: closed
labels:
  - wayfinder:research
mode: AFK
assignee: gkd-swipe-spec-researcher
blocked_by: []
---

# 调查 GKD 官方与社区的滑动规则规范及实战坑点

## 问题

在敲定滑动规则的数据模型、坐标方案与防误滑护栏之前，需要从 GKD 官方文档/源码与主流社区订阅中核实以下客观事实：

1. **版本与运行边界**：GKD 从哪个最低版本开始支持 `action: "swipe"` 与 `swipeArg`？正式版与 Debug/Beta 版、以及本地规则下发/测试 API 对 `swipeArg` 有无已知限制或差异？
2. **`swipeArg` 与 `Position` 的精确契约**：
   - `start`、`end`、`duration` 的必填性、默认值、合法取值范围与异常回退行为是什么？
   - `Position` 在 GKD 运行时究竟支持哪些键（`left`/`top`/`right`/`bottom` 与 `x`/`y` 各自含义、是否互斥、只填部分键如何计算）？
   - 坐标表达式支持的变量白名单（如 `left`/`right`/`top`/`bottom`/`width`/`height`/`screenWidth`/`screenHeight`/`random`）、运算符与静态校验规则是什么？
3. **社区真实用法与常见坑点**：
   - 主流 GKD 订阅（如开源规则仓库）里真实的滑动规则典型案例有哪些（短视频/信息流划走、开屏滑动、卡片/横幅侧滑、弹窗下拉等）？
   - 社区常用的防连滑/防误滑参数组合（`actionCd`、`actionMaximum`、`resetMatch`、`matchTime`、`forcedTime`、`actionDelay`、`fastQuery`）是什么？
   - 滑动规则实战中最容易踩的坑（例如系统边缘手势拦截、持续时间过短/过长导致惯性不足或变成长按、特征节点滞留导致反复狂滑、不同分辨率/横竖屏下坐标失效等）有哪些？

## 解决结论

已完成面向 `gkd-kit/gkd`（`v1.12.0` / `v1.13.2`）、`gkd-kit/docs` 与主流社区订阅的一手源码与规则调研，完整报告见 [gkd-swipe-spec-and-community-2026-12-15.md](../../research/gkd-swipe-spec-and-community-2026-12-15.md)。核心结论如下：

1. **版本与运行边界**：GKD 自 `v1.12.0-beta.1` / `v1.12.0` 正式版起支持 `action: "swipe"`、`swipeArg` 与 `Position.x/y` + `screenWidth/screenHeight`；自 `v1.13.0` 起（也是本仓库 `MIN_SUPPORTED_GKD_VERSION`）切换为更严格的 `li.songe.expression` 编译期校验、100ms 分段可中断滑动（`ContinuousSwipe`）及特权触摸优化。正式版/Beta/Debug 在滑动能力上无差异；但 HTTP API 存在关键差异：`/api/appendRules` 会在导入期静态拦截非法 `Position`，`/api/updateSubscription` 仅接受严格 JSON，`/api/execSelector` 默认 `action = "none"` 且使用 `explicitNulls = true` 要求补全 `Position` 全部 6 键与字符串值。
2. **`swipeArg` 与 `Position` 精确契约**：
   - `start`（必填对象）、`duration`（**必填正整数 ms**，无默认值；运行时 `ContinuousSwipe` 强制 `> 0`）、`end`（可选对象，省略时回退为 `start` 原地按压；**严禁**序列化为 `null`，否则触发解析报错）。
   - `Position` 接受 `left`/`right`/`x` 与 `top`/`bottom`/`y`，横纵各至少填 1 个（支持跨轴混搭）；同轴优先级固定为 `left > right > x`、`top > bottom > y`，且 `v1.13.0+` 会静态编译**所有已填字段**（含被遮盖字段），并禁止把未用键写成 `null`。
   - 坐标表达式仅允许 9 个区分大小写变量（`left`/`top`/`right`/`bottom`/`width`/`height`/`screenWidth`/`screenHeight`/`random`）与 `+ - * / %`、单前缀 `+/-`、圆括号；**明确拒绝** `^`/`**`、`min`/`max`/`clamp` 等所有函数、`.5`/`2.`、隐式乘法（注意官方 `gkd-api` JSDoc 中的 `^` 示例已过时）。
   - 自动匹配省略 `action` 时优先级为 `position -> clickCenter` 先于 `swipeArg -> swipe`，滑动规则应始终显式输出 `action: "swipe"` 且不混带 `position`。
3. **社区实战与防误滑基线**：全屏短视频/短剧普遍采用 `screenWidth`/`screenHeight` 比例中轴上滑（`0.6~0.7 → 0.3`，`duration: 200~300ms`），列表卡片/通知侧滑采用节点相对坐标（`left`/`top` + `width`/`height`），弹窗滚行采用 `x` + `top` 混搭；选择器必须附带 `[visibleToUser=true]` 规避 `ViewPager` 离屏残留狂滑，信息流宜配 `actionDelay: 200` + `actionCd >= 1200`（不设 `actionMaximum: 1`），一次性/开屏场景配 `actionMaximum: 1` + `matchTime: 10000` + `resetMatch: "app"`，全屏坐标避开边缘手势区。
4. **当前代码库偏差**：`src/lib/gkdRuleValidation.ts` 将 `swipeArg.duration` 误判为可选且未校验 `> 0`、未校验 `Position` 双轴完备性/表达式白名单/禁止 `null` 键，`src/types/ruleDraft.ts` 亦未声明 `position`/`swipeArg` 类型，需在后续数据模型与校验票中同步补齐。

