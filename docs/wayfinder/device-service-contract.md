---
title: Android 设备服务接入契约
labels:
  - wayfinder:decision
status: active
parent: GKD Rule Studio 原生架构重构路线图
updated: 2026-12-20
---

# Android 设备服务接入契约

本文档基于现有网页端 [deviceApi.ts](../../src/lib/deviceApi.ts)、[gkdTarget.ts](../../src/lib/gkdTarget.ts) 与 Android 原生 [BridgeHttpHelper.java](../../android/app/src/main/java/com/gkdrulebuilder/android/BridgeHttpHelper.java) 的源码实测整理，定义 Android Compose 原生端直连 GKD HTTP 服务的统一接口、超时重试边界和可操作错误模型。

---

## 一、地址配置、默认值与网络前置条件

1. **默认地址与持久化继承**：
   - 优先从现有 `SharedPreferences` 键 `gkd-rule-builder-device-url` 读取上次成功连接地址（与 WebView 壳无缝互通）。
   - 若首次安装且无历史记录，输入框默认预填 `127.0.0.1:8888`（即本机同机运行的 GKD HTTP 服务），同时允许随时切换为局域网地址（如 `192.168.1.23:8888`）。
   - 第一阶段不把局域网自动发现作为前置条件，优先保证手动/记忆地址的连接、切换与错误恢复稳定。
2. **地址规范化规则（双端一致）**：
   - 去除首尾空白；空值不发请求，直接在输入框旁报 `INVALID_ADDRESS`。
   - 未写协议头时自动补 `http://`，只接受 `http` / `https` 协议，提取标准化 `origin`（如 `http://127.0.0.1:8888`）。
   - 保留 `extractDeviceOrigins(input)` 能力：当用户直接粘贴 GKD 复制出的多行服务信息时，能从中自动抽出合法候选地址。
3. **Android 明文通信与权限约束**：
   - 保留 `AndroidManifest.xml` 的 `INTERNET` 权限、`usesCleartextTraffic="true"` 与 `network_security_config.xml`（本机回环和局域网 GKD 服务均为明文 HTTP）。
   - 保留 `<queries>` 对 `li.songe.gkd` / `li.songe.gkd.debug` 的包可见性声明。

---

## 二、GKD HTTP 接口契约清单（已实测）

所有 GKD 设备接口均采用 **`POST <origin>/api/<method>`**，请求体为 UTF-8 JSON（`Content-Type: application/json`），无参数时发 `{}`：

| 接口方法 | 请求体 | 成功响应 | 业务规则与约束 |
| --- | --- | --- | --- |
| `getServerInfo` | `{}` | `DeviceServerInfo`（`device` + `gkdAppInfo`） | 握手必调；紧接执行官方 GKD 版本兼容校验（见第三节） |
| `getSnapshots` | `{}` | `DeviceSnapshotSummary[]` | 校验为数组，过滤缺合法数字 `id` 的残缺项，按 `id` 降序（最新在前）返回 |
| `getSnapshot` | `{ "id": <int64> }` | `RawGkdSnapshot` | 读取单条完整节点树 JSON；`activityId` 允许为 `null`（桌面/系统界面） |
| `getScreenshot` | `{ "id": <int64> }` | **原始二进制字节流**（`PNG` / `WebP`） | **不是 JSON**：原样读 `ByteArray`，按文件头魔数识别 `image/png` 或 `image/webp`；若响应头为 `application/json` 须先按 RPC 错误检查，防把报错 JSON 当图片解码 |
| `deleteSnapshot` | `{ "id": <int64> }` | 空或 JSON 确认 | **幂等处理**：若 GKD 返回 `SNAPSHOT_NOT_FOUND` / `SnapshotMissingOrDeleted`，视为目标状态已达成按成功返回，不中断批量删除 |
| `updateSubscription` | `RawSubscriptionDraft` | JSON 确认 | 发送前先过领域结构校验（拦截非法字段类型）；用于同步真机内联测试集合 |
| `getRules` | `{ "subsId": -2 }` | 本地规则订阅对象 | 用于写入前提取目标 `appId` 下已存在的规则组名列表，做重名预检 |
| `appendRules` | `{ "subsId": -2, "groupType": 2, "appId": "<pkg>", "source": "<JSON string>" }` | 写入后的规则组数组 | 单组时 `source` 序列化 `groups[0]`，多组时序列化整个 `app`；返回数组长度、每组整数 `key` 与每组 `rules.length` 必须与请求一致，否则报 `INCOMPLETE_APPEND_RESULT` |
| `captureSnapshot` | `{}` | `RawGkdSnapshot` | 保留接口定义与契约对齐（当前首页暂不放单独抓拍按钮） |

> **关键协议细节（已实测）**：GKD HTTP 服务在业务失败时经常返回 **HTTP 200** + `Content-Type: application/json` + `{ "code": ..., "message": ..., "__error": true }`。因此所有 JSON 响应（以及意外返回 `application/json` 的截图响应）都必须检查 `__error == true || (has("code") && has("message"))`，统一转为 `DeviceServiceError.RpcError`。

---

## 三、GKD 版本兼容性校验

与 [gkdTarget.ts](../../src/lib/gkdTarget.ts) 保持完全一致，不再让用户手动区分正式版/测试版渠道：
- 仅支持官方包名 `li.songe.gkd` 且 `versionName` 满足 **`>= 1.13.0`**（兼容 `-beta` / `-alpha` / `-rc` / `-preview` 后缀）。
- 包名不符 → 返回 `GKD_PACKAGE_UNSUPPORTED`（附当前包名与版本）。
- 版本号无法解析或低于 `1.13.0` → 返回 `GKD_VERSION_UNSUPPORTED`（附当前版本并提示升级 GKD）。

---

## 四、超时、取消与分层重试边界

### 1. 分场景超时配置

| 操作类型 | 连接超时 | 读取超时 | 看门狗强制中断 | 说明 |
| --- | --- | --- | --- | --- |
| 握手探测（`getServerInfo`） | `3,000 ms` | `5,000 ms` | `read + 1,500 ms` | 端口未开或 IP 填错时快速反馈，不让用户干等 |
| 常规 JSON 读写（列表/详情/删除/同步/追加） | `5,000 ms` | `8,000 ms` | `read + 1,500 ms` | 与现有 `deviceApi.ts` 的 `8000ms` 一致 |
| 截图拉取（`getScreenshot`） | `5,000 ms` | `15,000 ms` | `read + 1,500 ms` | 高分辨率 PNG 在弱 Wi-Fi 局域网下留足余量 |

- **并发取消**：重复触发连接或切换快照时，立即取消上一请求协程并关闭底层连接，避免旧响应回写覆盖新页面状态。

### 2. 重试红线（严格区分幂等与非幂等）

| 接口类别 | 网络瞬断自动重试 | 业务重名自动重试 | 说明 |
| --- | --- | --- | --- |
| 只读接口（`getServerInfo`、`getSnapshots`、`getSnapshot`、`getScreenshot`、`getRules`） | **允许 1 次** | 不适用 | 仅针对 `software caused connection abort` / `connection reset` / `broken pipe`（沿用 `BridgeHttpHelper.isRetriableNetworkAbort`） |
| 幂等写接口（`deleteSnapshot`、`updateSubscription`） | **允许 1 次** | 不适用 | `deleteSnapshot` 已对 `SNAPSHOT_NOT_FOUND` 幂等；`updateSubscription` 为测试订阅全量覆盖 |
| **非幂等写接口（`appendRules`、`captureSnapshot`）** | **严禁自动重试** | `appendRules` 仅允许针对明确 `RULE_NAME_DUPLICATE` 顺延组名重试（最多 5 次） | 响应丢失时 GKD 可能已写入，盲目重试会造成重复规则；`appendLocalRulesWithUniqueNames` 预检 + 冲突顺延 `名称 (2)` 逻辑须原样移植至 Kotlin |

---

## 五、原生结构化错误模型（`DeviceServiceError`）

平台适配层向界面层暴露统一错误模型 `{ code, message, hint, retryable, rpcCode?, httpStatus?, targetOrigin? }`，确保每一种常见故障都直接告诉用户**怎么改**：

| 错误码（`code`） | 典型触发场景 | 是否可点重试 | 给用户的修正指引（`hint`，按本机 / 局域网区分） |
| --- | --- | --- | --- |
| `INVALID_ADDRESS` | 地址为空、非法端口或非 `http/https` | 否（改输入） | 本机请填 `127.0.0.1:8888`，局域网设备请填 `IP:8888`（如 `192.168.1.23:8888`） |
| `CONNECTION_REFUSED` | `ConnectException` / 端口拒绝连接 | 是 | **本机**：请先打开 GKD 开启 HTTP 服务（默认端口 8888）后再重试；**局域网**：请确认目标手机已开启 GKD HTTP 服务且端口号一致 |
| `UNREACHABLE_OR_NO_ROUTE` | 主机不可达、无路由或 DNS 解析失败 | 是 | 请确认两台设备在同一 Wi-Fi，且未开启阻断局域网通信的代理/VPN；连接本机请改用 `127.0.0.1:8888` |
| `TIMEOUT` | 连接/读取超时或看门狗中断 | 是 | 请检查目标设备是否锁屏休眠、GKD 是否被后台清理，或切换更稳定的局域网环境后重试 |
| `GKD_PACKAGE_UNSUPPORTED` | 连到的不是 `li.songe.gkd` | 否（换 GKD） | 请安装并开启官方版 GKD（`li.songe.gkd`）`1.13.0` 及以上版本的 HTTP 服务 |
| `GKD_VERSION_UNSUPPORTED` | 官方 GKD 版本低于 `1.13.0` | 否（升级 GKD） | 请先将官方 GKD 升级到 `1.13.0` 及以上版本后再连接 |
| `HTTP_STATUS_ERROR` | 非 2xx HTTP 状态码（如 404/500） | 是 | 请确认地址对应的是 GKD HTTP 服务而非其它软件，必要时在 GKD 中重启 HTTP 服务 |
| `RPC_ERROR` | HTTP 200 但响应带 GKD 业务错误码 | 视错误码 | 展示 GKD 返回原因；已知码（`SNAPSHOT_NOT_FOUND`、`RULE_NAME_DUPLICATE`）由客户端按契约自动处理 |
| `INCOMPLETE_APPEND_RESULT` | `appendRules` 返回组数或规则数与请求不一致 | 否（先核对） | 请先打开 GKD 检查规则是否已写入，确认未写入后再重试，避免重复导入 |
| `INVALID_RESPONSE` | JSON 畸形、截图为空或无法识别图片头 | 是 | 请在 GKD 中重新刷新快照列表，或重启 GKD HTTP 服务后重试 |

---

## 六、Android 原生客户端接口设计建议

在 Kotlin 平台适配层定义纯接口 `GkdDeviceService`（不绑定 Android `Context` / `WebView`），底层传输层注入可替换 HTTP 实现：
- **读取与测试**：`connect(rawAddress)`、`getSnapshots()`、`getSnapshot(id)`、`getScreenshot(id): ScreenshotBytes(bytes, mimeType)`、`loadSnapshotBundle(id)`（并发拉取 JSON + 截图并调用领域层归一化）。
- **写入与管理**：`deleteSnapshot(id)`、`updateTestSubscription(draft)`、`getLocalGroupNames(appId)`、`appendLocalRulesWithUniqueNames(appDraft)`。
- **共存关系**：迁移期内 WebView 壳继续使用现有 Java `BridgeHttpHelper`；Compose 原生页走 `GkdDeviceService`，两端共享同一个 `SharedPreferences` 地址键。
- **单元测试验收基线**：使用 JVM 本地临时 `HttpServer` 对 `GkdDeviceService` 实测覆盖——本机/局域网地址规范化、HTTP 200 RPC 错误识别、PNG/WebP 二进制截图读取、`deleteSnapshot` 幂等、`appendRules` 绝不盲目网络重试 + `RULE_NAME_DUPLICATE` 自动顺延重命名、超时看门狗与断链重试 1 次。
