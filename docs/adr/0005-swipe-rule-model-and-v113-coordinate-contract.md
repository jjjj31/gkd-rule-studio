---
status: accepted
---

# 滑动规则分层模型与 GKD v1.13+ 严格坐标契约

为将滑动规则建设为 Android 版 GKD Rule Studio 的一等能力，同时避免与「流程（Flow）」混排及 GKD `v1.13+` 编译期规则组报废机制冲突，我们决定：将**编辑草稿态**（`RuleSettings.swipeDraft`，保留**坐标基准** `screen | node | custom` 与未完成输入）与 **GKD 产物态**（规则级 `RuleDraft.swipeArg`）分层承载，所有生成的滑动规则仅落规则级并显式输出 `action: "swipe"` 且互斥不带 `position`；界面主路径保持「**按屏幕滑动** / **按节点滑动**」两档比例表达式输出（分别固定 `x/y` + `screenWidth/screenHeight` 与 `left/top` + `width/height`），底层通过内置的无 `eval` 轻量纯四则表达式解析/求值器严格对齐 GKD `v1.13+` 契约，并继续仅使用 `/api/updateSubscription` 与 `/api/appendRules` 下发而不接入 `/api/execSelector`。

## Considered Options

- **编辑层与产物层共用原始 `swipeArg`**：少一层结构转换，但从滑动切回点击再切回时草稿易丢失，且每次回显都需靠正则反推坐标基准，难以优雅承载用户在高级表单中编辑到一半的非法表达式。
- **界面直接暴露 X/Y 轴独立基准开关**：可直接在主 UI 点出 `x + top` 类跨轴混搭，但配置复杂度翻倍，显著抬高新手门槛；改为底层、预览与 AI 完整兼容跨轴/自定义表达式，主 UI 保持两档更清晰。
- **单步滑动规则将 `action` / `swipeArg` 提升到规则组级**：导出的 JSON 略短，但与「流程」内“先滑后点”混排直接冲突，也会使组级合并与条件编辑复杂度上升。
- **前端仅做 JSON 结构检查，不写坐标表达式解析器（或放宽兼容 GKD `v1.12` `exp4j` 语法）**：前者无法在截图画布预览 AI/手写表达式箭头，也拦不住 `^`、`min()` 等非法语法；后者与仓库 `MIN_SUPPORTED_GKD_VERSION = "1.13.0"` 矛盾，会导致导出规则在 `v1.13+` 整组编译失败。
- **接入 `/api/execSelector` 做单步远程试滑**：该端点在 GKD 源码中使用 `JsonUtils.keepingNulls`（要求补齐 6 个 `Position` 键为 `null`、坐标必须是字符串、且省略 `action` 默认走 `none`），与订阅解析器 `RawSubscriptionParser`（严禁 `null` 键）语义完全相反，维护双套序列化得不偿失。

## Consequences

- **领域术语固化**：[CONTEXT.md](../../CONTEXT.md) 已新增「**触发节点**」「**滑动轨迹**」「**坐标基准**（按屏幕滑动 / 按节点滑动）」，后续交互、本地评分与 AI 提示词统一使用该词汇，不再将触发节点称作点击目标。
- **单一前端表达式引擎**：实现需提供纯 JS/TS（兼容 Chromium 74）的 `v1.13+` 表达式解析与求值模块，严格白名单 9 个区分大小写变量（`left/top/right/bottom/width/height/screenWidth/screenHeight/random`）、`+ - * / %`、圆括号与单前缀 `+/-`，明确拒绝 `^`/`**`、全部函数、`.5`/`2.`、隐式乘法与 `null` 键；该模块同时复用于 `gkdRuleValidation.ts` 严格校验、AI 候选幻觉拦截、截图箭头渲染与多快照越界检查。
- **内外有别的校验边界**：本工具生成、用户编辑与 AI 候选强制要求显式 `action: "swipe"`、正整数 `duration`、双轴完备的 `start`/`end`、`strict` 穿透子键且不混带 `position`；外部订阅规则库导入兼容合法的组级继承与省略 `end`（自定义时长原地按压），但对 `v1.13+` 必报错的 `null` 键、`duration <= 0` 或旧 `^`/函数写法直接标出兼容错误。
- **跨基准切换与自定义表达式行为**：主 UI 仅生成两位小数正向比例表达式（规避 `right`/`bottom` 反向扣减心智负担）；手动切换基准时按当前快照反算视觉等效比例，遇到外部导入或 AI 生成的跨轴/复杂表达式时标记为 `custom` 并照常预览，用户拖动圆点微调后转为当前基准的标准比例表达式。
- **通道与交付指引**：测试与本地写入继续仅走 `/api/updateSubscription` 与 `/api/appendRules`；面向滑动规则的正式版复制与 Debug 测试面板补充 GKD `1.13+` 及开启「轨迹提示」的轻引导。
