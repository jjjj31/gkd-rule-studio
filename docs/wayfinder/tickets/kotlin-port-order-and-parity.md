---
title: 确定 Kotlin 规则逻辑移植顺序与一致性验证
labels:
  - wayfinder:grilling
status: closed
parent: GKD Rule Studio 原生架构重构路线图
blocked_by:
  - 定义网页与 Android 共用的领域契约边界
---

## 问题

按照领域契约确定 Kotlin 移植顺序，至少覆盖快照归一化、选点上下文、选择器候选生成、候选验证、风险排序、规则序列化和流程装配。确定哪些 TypeScript 结果作为基准样例，如何处理随机性、版本差异、AI 候选和错误结果，确保网页端与 Android 端不会生成不同的规则。

## 结论

已完成 Kotlin 移植顺序与跨端一致性验证方案，完整规范见 [Kotlin 规则逻辑移植顺序与一致性验证方案](../kotlin-port-order-and-parity.md)。

- **8 阶段拓扑移植（Stage 0 – Stage 7）**：从 `:gkd-selector` 子模块与 `contracts/fixtures/` 跑道起步，依次交付快照归一化/选点 → 选择器校验 → 本地点击候选与 JSON5 导出（Wave 1 闭环）→ 滑动表达式/护栏/`+ 加特征` → 多步流程/内联测试/快照导出（Wave 2 闭环）→ AI 提示词/Few-Shot/解析/静态验证与自动修复（Wave 3）→ 订阅库与脱敏工具（Wave 3–4）。
- **黄金真相源与 7 组共享夹具**：以 TypeScript 实现 + 现有 `bench/` 回归集为真相源，在 `contracts/fixtures/` 沉淀 7 组脱敏 `input.json` + `expected.json`，由 Web `vitest` 与 Android `JUnit 4` 共同校验。
- **5 大漂移防线**：时间/随机数/滑动 `random` 全参注入；半值统一 `floor(x + 0.5)` 与排序/首选全等；自动脚本锁定 `@gkd-kit/selector` 版本与共享 `distilledFewShot.json`；AI 链路拆开网络与确定性纯逻辑用离线录制夹具比对；错误统一断言 `DomainError` 的 `code`/`severity`/`field`。


