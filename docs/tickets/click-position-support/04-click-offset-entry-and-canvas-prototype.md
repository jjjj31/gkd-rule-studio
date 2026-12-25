---
title: 设计点击偏移的创建入口与截图交互原型
status: closed
labels:
  - wayfinder:prototype
mode: HITL
assignee: wayfinder-session
blocked_by:
  - 03-domain-model-and-position-coordinates.md
---

# 设计点击偏移的创建入口与截图交互原型

## 问题

基于 [确定点击偏移的领域术语、数据模型与跨分辨率坐标方案](03-domain-model-and-position-coordinates.md) 与 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md) 敲定的领域概念、智能坐标方案与「新 UI 仅落 Android 原生 Kotlin/Compose」口径，在先查阅现有原生工作区实现（`ScreenshotMagnifierCanvas.kt`、`CanvasCoordinateMath.kt`、`SwipeTrajectoryBar.kt`、`WorkspaceScreen.kt`、`WorkspaceController.kt`）的基础上，制作多套可切换的交互实景原型，对比并敲定最贴合普通用户直觉的操作流：

1. **入口形态对比**：
   - 点击偏移是放在现有「点击」模式内部作为子开关/操作条，还是将顶部分段扩充为三档，抑或在用户选点命中大容器时提供情境快捷入口？
2. **核心双路径操作体验（直击 [希望再加一个点击偏移](https://github.com/jjjj31/gkd-rule-studio/issues/17) 场景）**：
   - **路径 A（先选锚点节点，再定偏移落点）**：用户先点选稳定锚点节点，再在画布上借助 **2.6× 相对位移放大镜** 精调偏移落点坐标（避免手指直接遮挡小 `×` 按钮）。
   - **路径 B（先用放大镜瞄准目标按钮，发现选不中后一键转偏移）**：用户像截图里那样瞄准右上角 `×` 却命中整屏 `ViewGroup` 时，如何一键将刚瞄准的 `(x, y)` 锁定为**偏移落点**，并自由改选弹窗卡片或内部文字作为更稳的**锚点节点**（且按 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md) 保持准星不跳变）？
3. **画布视觉表达与精调控件（适配 Compose 原生小屏交互）**：
   - 锚点节点命中框、偏移落点十字准星、锚点到落点的引导连线、屏幕越界红标、放大镜精调模式切换，以及坐标微调条（含坐标基准切换、人话公式摘要与高级表达式展开）在小屏手机上如何排布才不遮挡画布且不与现有选点/滑动手势冲突？

## 解决结论

通过可交互实景原型对比 3 套结构变体（A 点击内联 + 情境转偏移 / B 顶栏三档平级 + 像素微调 / C 画布悬浮双模式胶囊 + 极薄公式条），最终选定 **A + B + C 混搭融合定稿（定稿 D）**，完整四档原型已归档于 [click-position-interaction-prototype-2026-12-24.html](../../research/click-position-interaction-prototype-2026-12-24.html)（默认展示定稿 D，支持 `A/B/C/D` 自由回溯对比）：

1. **入口形态（取自变体 A）**：
   - 顶部分段保持现有两档 `点击 | 滑动`，不挤压右侧 Activity 副标题；
   - 点击模式下，`FeatureChipBar` 旁新增轻按钮 `⊕ 点击偏移`；
   - **情境一键转偏移（直击 Issue #17）**：普通点击选点命中全屏/超大容器时，画布上方轻柔浮出情境条「点中了大容器？保留刚瞄准的 `(x, y)`」+ `设为偏移落点` 按钮，一键进入偏移模式并锁定刚松手的像素坐标作为偏移落点，避免返工。
2. **画布交互与双模式切换（取自变体 C + 原生 2.6× 放大镜）**：
   - **视觉表达**：锚点节点绘制绿色命中框与中心绿点，偏移落点绘制高对比珊瑚红/白十字准星（屏幕越界时转警示红），两者之间用虚线相连；
   - **右下角悬浮双模式胶囊**：开启偏移后，在画布右下角（避开左下角图例）提供半透明高对比胶囊 `◎ 改锚点 | ⊕ 定偏移点`，单手一触切换画布意图，不挤压小屏截图面积；
   - **手势与放大镜隔离**：
     - 默认 `ADJUST_OFFSET` 态下按住画布呼出 **2.6× 放大镜（红圈）** 实时精调偏移落点（60fps 本地预览、松手提交），**锚点节点锁定不被误覆**；
     - 切入 `REPICK_ANCHOR` 态后呼出 **2.6× 放大镜（蓝圈）** 重选锚点节点（如弹窗卡片或内部文字），松手后严格按 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md) **锁死当前屏幕落点像素坐标不动**、即时反算等效公式并自动退回 `ADJUST_OFFSET` 态；
     - `BackHandler` 在 `REPICK_ANCHOR` / `ADD_FEATURE` 态按返回先退回 `ADJUST_OFFSET`，不误退出工作台。
3. **底部紧凑精调条（取自变体 B 精简版，`ClickPositionBar`）**：
   - 仅占紧凑 3 行（不压迫画布高度）：第 1 行展示锚点名 + `+ 加特征` + `关闭偏移`（关闭后保留 `positionDraft` 草稿不丢）；第 2 行展示人话公式摘要 + `按节点 | 按屏幕` 紧凑分段切换；第 3 行提供 `← ↑ ↓ →`（`±2px` 像素微调键）+ 当前落点像素 `(x, y)` + 默认折叠的 `高级表达式 ▼`（展开后编辑横/纵轴原始表达式，校验失败时原位字段旁报错并聚焦）。
4. **原生 Compose 落地映射**：
   - 复用并扩展 `CanvasPickIntent`（新增落点精调态与锚点重选隔离）、`ScreenshotMagnifierCanvas.kt`（叠加锚点-落点连线、红十字准星、红/蓝放大镜环与右下角悬浮胶囊）、`WorkspaceScreen.kt`（情境条 + `ClickPositionBar`），WebView 端按既定口径不新增 UI。
