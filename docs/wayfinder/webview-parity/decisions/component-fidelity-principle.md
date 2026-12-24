---
title: WebView 形态还原与原生交互的取舍原则
labels:
  - wayfinder:grilling
status: closed
parent: 原生界面 1:1 还原 WebView 视觉系统路线图
---

## 问题

WebView 版包含大量精细自定义形态（扁平单层层次、细发丝描边、64×32 胶囊底栏、暗灰舞台双层发光节点框、行内两档分段开关、经典赛博斜切角与扫描线），与 Android Material 3 默认圆润控件存在差异。在 Compose 实现中如何取舍？

## 结论

**视觉严格贴近 WebView 形态，底层交互保留原生手感**：

- 不直接堆砌默认 Material 3 粗圆角厚重组件；建立与 `--gkd-*` 一一对应的 Compose 语义令牌与基础原语组件，1:1 复刻 WebView 的扁平层次、留白比例、细描边、暗灰舞台以及经典赛博的斜切角（`CutCornerShape`）与扫描线/微光质感。
- 交互层面充分发挥原生优势：保留 Compose 原生流畅滚动、原生 Canvas 2.6× 放大镜选点与滑动拖拽、硬件返回 8 级优先级消费与零白屏冷启动。
