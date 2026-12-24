# 来源与许可声明

本模块（`:gkd-selector`）复用官方 GKD 选择器引擎源码，用于让 Android 端与网页端使用完全同源的选择器解析、类型检查、fastQuery 判定与节点匹配实现。

- 上游仓库：`https://github.com/gkd-kit/gkd`（`gkd-selector` 模块）
- 上游 npm 包：`@gkd-kit/selector@0.6.1`
- 源码来源：`node_modules/@gkd-kit/selector/src/commonMain/kotlin/`
- 许可协议：`GPL-3.0-only`（完整协议文本见同目录 `LICENSE`，复制自上游 npm 包）
- 锁定版本：`0.6.1`（见同目录 `VERSION`，由 `scripts/check-selector-version.mjs` 与根目录 `package.json` 强制校验一致）

## 本次适配改动（2026-12-20）

1. `src/main/kotlin/li/gkd/selector/property/RegexCompiler.kt`：将文件末尾唯一的平台声明
   `internal expect fun String.compilePlatformRegex(): RegexCompileResult`
   替换为 JVM 实现，使用 Kotlin `Regex`（底层 `java.util.regex.Pattern`）编译，并以
   `Regex.matches` 做整串匹配，与网页端 `regex-wasm`（Kotlin/Wasm `Regex`）语义保持一致；
   语法错误会转换为 `RegexCompileResult.Failure` 诊断信息。
2. 新增 `src/main/kotlin/kotlin/js/JsCompatAnnotations.kt`：提供空实现注解
   `kotlin.js.JsExport`（含 `JsExport.Ignore`）与 `kotlin.js.JsStatic`，使上游 37 个
   `commonMain` 源文件无需修改注解即可在 Kotlin/JVM 下编译（`build.gradle` 中启用
   `-Xallow-kotlin-package`）。
3. Kotlin 2.0.21 兼容改写（上游代码使用了更新版本的语言特性，当前工程版本为 2.0.21）：
   - `src/main/kotlin/li/gkd/selector/property/BuiltinMembers.kt`：`BuiltinMethod.evaluate`
     由表达式体改为块体，保留原有的 `return` 逻辑（Kotlin 2.0.21 禁止在表达式体函数中使用 `return`）。
   - `src/main/kotlin/li/gkd/selector/property/ValueEvaluator.kt`：`finishCall`
     同样由表达式体改为块体，语义不变。
   - `src/main/kotlin/li/gkd/selector/property/ExpressionTypeChecker.kt`：
     `TypeCheckCollector` 的显式后备字段（`field = ...`）改为等价的后备属性；
     两处内联 lambda 中的 `continue` / `break` 改为普通 `if` 分支，语义不变。

除上述 4 个上游 Kotlin 源文件（`RegexCompiler.kt`、`BuiltinMembers.kt`、`ValueEvaluator.kt`、
`ExpressionTypeChecker.kt`）中的最小兼容改动外，`src/main/kotlin/li/gkd/` 下的其余 33 个
Kotlin 源文件与上游 `src/commonMain/kotlin/li/gkd/` 保持逐字节一致。

## 升级步骤

1. 升级根目录 `package.json` 的 `@gkd-kit/selector` 版本并重新安装依赖。
2. 用新版本 `node_modules/@gkd-kit/selector/src/commonMain/kotlin/` 覆盖
   `src/main/kotlin/li/gkd/`，并同步替换 `LICENSE` 与 `VERSION`。
3. 按上游差异重新应用上述 4 个文件的 Kotlin 2.0.21 / JVM 兼容改动（若上游已支持当前工程
   Kotlin 版本，可直接恢复上游原文），并重新运行 `:gkd-selector:test` 与
   `node scripts/check-selector-version.mjs`。
