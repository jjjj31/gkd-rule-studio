---
title: 确定 Android 设备服务接入契约
labels:
  - wayfinder:grilling
status: closed
parent: GKD Rule Studio 原生架构重构路线图
blocked_by: []
---

## 问题

把当前网页端 `deviceApi.ts` 和 Android Java 桥接中的设备服务能力整理成原生端可用的接口边界。确定 `127.0.0.1:8888` 与局域网地址的配置方式、快照列表和详情获取、截图读取、超时、连接失败、服务版本不兼容和重试错误模型，并保证原生错误提示能告诉用户如何修正。

## 结论

已完成 Android 设备服务接入契约规范，完整文档见 [Android 设备服务接入契约](../device-service-contract.md)。

- **地址与继承**：优先继承现有 `SharedPreferences` 键 `gkd-rule-builder-device-url`，首次安装默认 `127.0.0.1:8888`，支持局域网地址切换与多行文本自动提取；保留明文 HTTP 与 `li.songe.gkd` 包可见性声明。
- **接口与协议细节（已实测）**：收敛全部 9 个 `POST /api/<name>` 接口；明确区分 JSON 响应与 `getScreenshot` 二进制 `PNG/WebP` 响应；强制检测 GKD 常见的 **HTTP 200 JSON-RPC 业务错误**。
- **安全与重试红线**：握手 3s/5s、常规 5s/8s、大图 5s/15s；幂等读/删/测试订阅允许瞬断自动重试 1 次；**非幂等 `appendRules` 严禁网络层自动重试**，仅针对明确 `RULE_NAME_DUPLICATE` 顺延组名重试（最多 5 次），并校验返回组数/规则数完整性。
- **可操作错误模型**：定义 10 类结构化 `DeviceServiceError`，按本机 `127.0.0.1:8888` 与局域网场景给出明确的中文修正指引。


