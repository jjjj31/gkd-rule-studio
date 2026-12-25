---
title: 设计本地点击偏移候选生成、锚点引导与防误触护栏策略
status: closed
labels:
  - wayfinder:grilling
mode: HITL
assignee: wayfinder-session
blocked_by:
  - 02-codebase-position-extension-points.md
  - 03-domain-model-and-position-coordinates.md
---

# 设计本地点击偏移候选生成、锚点引导与防误触护栏策略

## 问题

基于 [梳理现有代码库中点击偏移（position）的可复用底座与扩展冲突点](02-codebase-position-extension-points.md)、[确定点击偏移的领域术语、数据模型与跨分辨率坐标方案](03-domain-model-and-position-coordinates.md) 与 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)（TS + Kotlin 双端共享 `contracts/` 领域逻辑），拍板点击偏移开启后的本地生成、评分与护栏策略：

1. **锚点候选生成与排序分流**：
   - 开启点击偏移后，锚点节点不再要求 `clickable=true`（例如不可点击的弹窗卡片或标题文字往往更稳），本地策略与评分应如何跳过 `@` 抬升和同框可点重排（避免偷换锚点导致相对 `position` 漂移）、豁免不可点/大容器误杀扣分，以及如何决定 `matchRoot` / `fastQuery` / `visibleToUser`？
   - 当用户选中的锚点是无特征全屏 `ViewGroup`（如 [希望再加一个点击偏移](https://github.com/jjjj31/gkd-rule-studio/issues/17) 截图所示）时，工具如何发出高误触警示，并引导用户通过「加特征」或改选弹窗卡片/内部稳定节点来收窄锚点？
2. **硬阻断与软警示分级护栏**：
   - 偏移落点求值超出屏幕边界、除零/非有限（含零宽/零高退化锚点）、表达式语法非法、`position` 与 `click`/`clickNode`/`longClick`/`longClickNode`/`back`/`none`/`swipe` 冲突时如何硬阻断？
   - 偏移落点位于锚点矩形外部（合法的锚点外偏移，但大倍率外推如 `|k| > 1.5` 易受字体/DPI 漂移）、锚点为全屏拉伸容器导致跨 16:9/20:9/平板漂移风险、靠近系统边缘手势区、或在不同分辨率多快照上产生明显相对漂移时，应给什么级别的软警示与人话摘要？
3. **场景预设衔接与契约回归**：
   - 点击偏移是否复用现有点击场景的默认 `matchTime`/`actionMaximum`/`actionCd`/`resetMatch`（尤其页内动画弹窗慎用 `actionMaximum: 1`、按需建议 `actionDelay`），还是需要针对偏移点击做参数微调或补充预设？对应新增哪些 `contracts/fixtures/` 黄金样例？

## 解决结论

已完成本地点击偏移生成、评分分流、分级护栏、多快照跨分辨率诊断及场景/契约规划的 3 项核心决策（均按 `contracts/` 黄金样例保持 TS 与 Kotlin 双端一致）：

1. **锚点严格锁定与评分精准拆分**：
   - **防偷换锚点**：开启点击偏移后，跳过 `@` 抬升类策略（`clickableAncestorFallback`、`clickParentDirectChildText`、`clickParentByChildIdVid`、`adContainerSkipFallback`）及同框可点击提权，解除 `visibleNodeFallback` 对 `clickableAncestor` 的排斥，保证候选严格锁定用户选定的锚点节点边界；`findWebViewActionCandidate` 放行含 `position` 候选防兜底覆盖；选锚点/改锚点时允许通过祖先链选择大容器或弹窗卡片（不再一刀切屏蔽面积 ≥ 95% 节点）。
   - **默认可见性守卫**：本地生成的点击偏移候选默认附加 `[visibleToUser=true]`，避免离屏/后台残留节点盲点；`fastQuery` 与 `matchRoot` 沿现有选择器静态校验及动态/倒计时上下文逻辑处理。
   - **评分精准拆分**：豁免锚点节点的 `clickable=false` 降权（`-12`/`-8`/`-22`）及有文本/ID/子特征约束的卡片容器面积扣分；**裸全屏/无特征大容器锚点保留高风险重罚**并主动提示用户点「`+ 加特征`」或改选弹窗卡片；**危险 CTA / 广告热区检测不再检查锚点节点，改为检查偏移落点 `(px, py)` 处命中的真实控件**（仅落点真的落在“立即下载/领取”等危险按钮上才重罚）。
2. **硬阻断与软警示分级护栏、多快照诊断与人话摘要**：
   - **硬阻断（拦截测试、写入 GKD 与导出）**：① `position` 表达式语法非法、缺轴、含 `null` 键或非法变量/函数；② `strict` 下 `action` 与 `position` 静默失效冲突（`click`/`clickNode`/`longClick`/`longClickNode`/`back`/`none`/`swipe` 混带 `position`，或 `position` 与 `swipeArg` 并存）；③ 当前快照求值失败（零宽/零高除零、`NaN`/`Infinity`）或最终落点超出屏幕物理边界 `[0, screenWidth] × [0, screenHeight]`（合法节点外偏移不拦）；④ **多快照验证（正例）** 任一正例快照重算后除零或超出屏幕边界直接判 `fail` 并标出越界坐标。
   - **软警示（扣分+人话改法，允许确认后测试）**：① 裸全屏/无特征大容器锚点；② 节点外推倍率过高（`|k| > 1.5`）；③ 全屏拉伸容器用于居中类弹窗或使用 `x/y` 屏幕比例（跨长宽比/平板/分屏易漂移）；④ 屏幕轴写死绝对像素常量；⑤ 未限 `activityIds` 且无 `matchTime`、缺 `[visibleToUser=true]`、或无 `actionMaximum` 且 `actionCd < 800ms`（防关闭动画穿透误点底层）；⑥ 落点极贴系统边缘手势区（左右 6% / 顶底 5%）；⑦ 多快照跨分辨率验证中落点虽未出屏、但语义明显漂移落入危险 CTA 控件时发出漂移软警示。
   - **人话摘要与轻引导**：候选卡、抽屉、AI 卡片与流程徽章统一将「点击目标」改标为「**锚点节点**」，动作段输出 `偏移点击（按节点 · 右外 5.6%, 上外 5.7%）` / `偏移点击（按屏幕 · ...）` / `偏移点击（自定义表达式）`，待设备确认项补充提示可开启 GKD「轨迹提示」核对实际落点红点。
3. **复用现有 9 套点击预设与新增 `08-click-position/` 黄金样例**：
   - 不新增冗余点击偏移预设，直接复用点击模式现有 9 套预设（弹窗动画/防穿透场景仅通过软建议提示 `actionDelay` / `actionCd`，不强行改写用户已选参数）；自定义场景同步支持保存可选的 `positionDraft`。
   - 在 `contracts/fixtures/` 下新增 **`08-click-position/`** 黄金样例组，覆盖 ADR-0007 智能公式（4 位小数最近边、拉伸竖容器 `width*k`、节点外负偏移、换锚点锁落点反算）、严格校验（拒绝组级与非法 `action+position`）、本地偏移候选不抬升与落点 CTA 复检、硬阻断/软警示及多快照验界，确保 TS 与 Kotlin 100% 对齐。
