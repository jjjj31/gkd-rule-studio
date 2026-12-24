---
title: 建立现有功能保留矩阵
labels:
  - wayfinder:task
status: closed
parent: GKD Rule Studio 原生架构重构路线图
blocked_by: []
---

## 问题

从当前 `src/`、`android/` 和网页入口中整理完整功能清单，标记每项能力的现状、用户入口、领域依赖、原生迁移目标、网页保留要求和验收方式。清单必须覆盖规则生成、选点、快照、测试、流程、AI、订阅、反馈、设置、导入导出、设备连接和更新能力，作为后续拆分的范围基线。

## 结论

已基于主线代码实测完成完整功能保留矩阵，产出文档见 [GKD Rule Studio 现有功能保留矩阵](../feature-preservation-matrix.md)。

- 覆盖 9 大活跃能力域共 **41 项能力**（设备连接与快照、截图选点、规则生成/场景/候选与滑动轨迹、多步流程、内置/外部 AI、真机内联测试与交付、订阅规则库、外观/设置/帮助/反馈、Android 平台与护栏），并划分 **Wave 0 – Wave 4** 渐进迁移波次。
- 单列 **6 项已下架/未挂载或纯网页回退模块**（如 `ARCHIVED_RELEASE_UI`、`MultiSnapshotValidationPanel`、`networkExtension`），防止误删或盲目迁移。
- 整理了 **12 项已原生镜像键 + 其余浏览器存储键** 的覆盖安装继承清单，确保共存期和升级期不丢失用户配置。
- 已解除下游票据 [定义网页与 Android 共用的领域契约边界](domain-contract-boundary.md) 的前置阻塞。


