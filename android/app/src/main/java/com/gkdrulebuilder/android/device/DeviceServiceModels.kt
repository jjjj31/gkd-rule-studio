package com.gkdrulebuilder.android.device

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.util.Locale

/** GKD 应用元信息（服务端 `gkdAppInfo` 与快照 `appInfo` 共用）。 */
@Serializable
data class SnapshotAppInfo(
    val id: String? = null,
    val name: String? = null,
    val versionCode: Long? = null,
    val versionName: String? = null,
    val isSystem: Boolean? = null,
)

/** GKD 返回的 Android 设备信息。 */
@Serializable
data class SnapshotDeviceInfo(
    val device: String? = null,
    val model: String? = null,
    val manufacturer: String? = null,
    val brand: String? = null,
    val sdkInt: Int? = null,
    val release: String? = null,
)

/** `getServerInfo` 的响应。 */
@Serializable
data class DeviceServerInfo(
    val device: SnapshotDeviceInfo = SnapshotDeviceInfo(),
    val gkdAppInfo: SnapshotAppInfo = SnapshotAppInfo(),
)

/** `getSnapshots` 返回的单条快照摘要。 */
@Serializable
data class DeviceSnapshotSummary(
    val id: Long,
    val appId: String = "",
    val activityId: String? = null,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val isLandscape: Boolean = false,
    val appInfo: SnapshotAppInfo? = null,
    val appName: String? = null,
    val appVersionName: String? = null,
    val appVersionCode: Long? = null,
)

/** 截图原始字节与按魔数识别出的 MIME 类型。 */
@Serializable
data class ScreenshotBytes(
    val bytes: ByteArray,
    val mimeType: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScreenshotBytes) return false
        return mimeType == other.mimeType && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + mimeType.hashCode()
}

/** `appendRules` 成功后的写入结果摘要（对齐 deviceApi.ts 的 LocalRulesAppendResponse）。 */
@Serializable
data class LocalRulesAppendResponse(
    val ok: Boolean,
    val action: String = "append",
    val appId: String,
    val appName: String? = null,
    val addedGroups: Int,
    val addedRules: Int,
    val skippedDuplicates: Int = 0,
)

/** 单个规则组因重名被顺延改名的记录。 */
@Serializable
data class RenamedRuleGroup(
    val from: String,
    val to: String,
)

/**
 * 本地规则导入草稿。
 * 规则组以 [JsonObject] 保存，避免平台层丢失 `desc`、`activityIds`、`swipeArg` 等字段。
 */
@Serializable
data class LocalRulesAppDraft(
    val id: String,
    val name: String? = null,
    val groups: List<JsonObject>,
)

/** `appendLocalRulesWithUniqueNames` 的完整结果。 */
@Serializable
data class AppendLocalRulesUniqueResult(
    val result: LocalRulesAppendResponse,
    val app: LocalRulesAppDraft,
    val renamedGroups: List<RenamedRuleGroup>,
)

/** 规则组名称去重结果。 */
@Serializable
data class DeduplicatedGroupNames(
    val names: List<String>,
    val renamedGroups: List<RenamedRuleGroup>,
)

/** 设备服务结构化错误码，严格对应接入契约中的 10 类故障。 */
@Serializable
enum class DeviceServiceErrorCode {
    INVALID_ADDRESS,
    CONNECTION_REFUSED,
    UNREACHABLE_OR_NO_ROUTE,
    TIMEOUT,
    GKD_PACKAGE_UNSUPPORTED,
    GKD_VERSION_UNSUPPORTED,
    HTTP_STATUS_ERROR,
    RPC_ERROR,
    INCOMPLETE_APPEND_RESULT,
    INVALID_RESPONSE,
}

/**
 * 平台适配层暴露给界面的统一错误模型。
 * [hint] 必须直接告诉用户怎么改；本机与局域网场景的修正指引由工厂函数区分。
 */
@Serializable
data class DeviceServiceError(
    val code: DeviceServiceErrorCode,
    val message: String,
    val hint: String,
    val retryable: Boolean,
    val rpcCode: String? = null,
    val httpStatus: Int? = null,
    val targetOrigin: String? = null,
)

class DeviceServiceException(val error: DeviceServiceError) : Exception(error.message) {
    val code: DeviceServiceErrorCode get() = error.code
}

object DeviceServiceHints {
    const val INVALID_ADDRESS =
        "本机请填 127.0.0.1:8888，局域网设备请填 IP:8888（如 192.168.1.23:8888）"
    const val CONNECTION_REFUSED_LOOPBACK =
        "请先打开 GKD 开启 HTTP 服务（默认端口 8888）后再重试"
    const val CONNECTION_REFUSED_LAN =
        "请确认目标手机已开启 GKD HTTP 服务且端口号一致"
    const val UNREACHABLE_OR_NO_ROUTE =
        "请确认两台设备在同一 Wi-Fi，且未开启阻断局域网通信的代理/VPN；连接本机请改用 127.0.0.1:8888"
    const val TIMEOUT =
        "请检查目标设备是否锁屏休眠、GKD 是否被后台清理，或切换更稳定的局域网环境后重试"
    const val GKD_PACKAGE_UNSUPPORTED =
        "请安装并开启官方版 GKD（li.songe.gkd）1.13.0 及以上版本的 HTTP 服务"
    const val GKD_VERSION_UNSUPPORTED =
        "请先将官方 GKD 升级到 1.13.0 及以上版本后再连接"
    const val HTTP_STATUS_ERROR =
        "请确认地址对应的是 GKD HTTP 服务而非其它软件，必要时在 GKD 中重启 HTTP 服务"
    const val RPC_ERROR =
        "请根据 GKD 返回原因处理；已知错误码（SNAPSHOT_NOT_FOUND、RULE_NAME_DUPLICATE）由客户端按契约自动处理"
    const val INCOMPLETE_APPEND_RESULT =
        "请先打开 GKD 检查规则是否已写入，确认未写入后再重试，避免重复导入"
    const val INVALID_RESPONSE =
        "请在 GKD 中重新刷新快照列表，或重启 GKD HTTP 服务后重试"
}

/** 统一构造 [DeviceServiceException]，避免各调用点散落提示文案。 */
object DeviceServiceErrors {
    fun invalidAddress(
        message: String = "请输入设备地址",
        targetOrigin: String? = null,
    ): DeviceServiceException = DeviceServiceException(
        DeviceServiceError(
            code = DeviceServiceErrorCode.INVALID_ADDRESS,
            message = message,
            hint = DeviceServiceHints.INVALID_ADDRESS,
            retryable = false,
            targetOrigin = targetOrigin,
        ),
    )

    fun connectionRefused(origin: String, detail: String? = null): DeviceServiceException {
        val loopback = isLoopbackOrigin(origin)
        val baseMessage = "连接设备服务被拒绝（$origin）"
        return DeviceServiceException(
            DeviceServiceError(
                code = DeviceServiceErrorCode.CONNECTION_REFUSED,
                message = appendDetail(baseMessage, detail),
                hint = if (loopback) {
                    DeviceServiceHints.CONNECTION_REFUSED_LOOPBACK
                } else {
                    DeviceServiceHints.CONNECTION_REFUSED_LAN
                },
                retryable = true,
                targetOrigin = origin,
            ),
        )
    }

    fun unreachable(origin: String, detail: String? = null): DeviceServiceException =
        DeviceServiceException(
            DeviceServiceError(
                code = DeviceServiceErrorCode.UNREACHABLE_OR_NO_ROUTE,
                message = appendDetail("无法访问设备服务（$origin）", detail),
                hint = DeviceServiceHints.UNREACHABLE_OR_NO_ROUTE,
                retryable = true,
                targetOrigin = origin,
            ),
        )

    fun timeout(origin: String, detail: String? = null): DeviceServiceException =
        DeviceServiceException(
            DeviceServiceError(
                code = DeviceServiceErrorCode.TIMEOUT,
                message = appendDetail("访问设备服务超时（$origin）", detail),
                hint = DeviceServiceHints.TIMEOUT,
                retryable = true,
                targetOrigin = origin,
            ),
        )

    fun gkdPackageUnsupported(appInfo: SnapshotAppInfo?): DeviceServiceException {
        val versionName = appInfo?.versionName ?: "未知版本"
        val packageId = appInfo?.id ?: "未知包名"
        return DeviceServiceException(
            DeviceServiceError(
                code = DeviceServiceErrorCode.GKD_PACKAGE_UNSUPPORTED,
                message = "仅支持官方 GKD（$OFFICIAL_GKD_PACKAGE_ID）$MIN_SUPPORTED_GKD_VERSION 及以上版本，" +
                    "当前连接到 $versionName（$packageId）",
                hint = DeviceServiceHints.GKD_PACKAGE_UNSUPPORTED,
                retryable = false,
            ),
        )
    }

    fun gkdVersionUnsupported(versionName: String?, unparsable: Boolean): DeviceServiceException {
        val current = versionName ?: "未知版本"
        val message = if (unparsable) {
            "无法识别 GKD 版本（$current），请升级到官方 GKD $MIN_SUPPORTED_GKD_VERSION 及以上版本"
        } else {
            "当前仅支持官方 GKD $MIN_SUPPORTED_GKD_VERSION 及以上版本，当前连接为 $current，请先升级 GKD"
        }
        return DeviceServiceException(
            DeviceServiceError(
                code = DeviceServiceErrorCode.GKD_VERSION_UNSUPPORTED,
                message = message,
                hint = DeviceServiceHints.GKD_VERSION_UNSUPPORTED,
                retryable = false,
            ),
        )
    }

    fun httpStatusError(
        methodName: String,
        statusCode: Int,
        origin: String?,
    ): DeviceServiceException = DeviceServiceException(
        DeviceServiceError(
            code = DeviceServiceErrorCode.HTTP_STATUS_ERROR,
            message = "设备接口 $methodName 返回 HTTP $statusCode",
            hint = DeviceServiceHints.HTTP_STATUS_ERROR,
            retryable = true,
            httpStatus = statusCode,
            targetOrigin = origin,
        ),
    )

    fun rpcError(
        message: String,
        rpcCode: String? = null,
        targetOrigin: String? = null,
    ): DeviceServiceException {
        val normalizedCode = rpcCode?.trim()?.uppercase(Locale.ROOT).orEmpty()
        return DeviceServiceException(
            DeviceServiceError(
                code = DeviceServiceErrorCode.RPC_ERROR,
                message = message,
                hint = DeviceServiceHints.RPC_ERROR,
                retryable = normalizedCode != "RULE_NAME_DUPLICATE",
                rpcCode = rpcCode?.trim()?.takeIf { it.isNotEmpty() },
                targetOrigin = targetOrigin,
            ),
        )
    }

    fun incompleteAppendResult(origin: String?): DeviceServiceException =
        DeviceServiceException(
            DeviceServiceError(
                code = DeviceServiceErrorCode.INCOMPLETE_APPEND_RESULT,
                message = "GKD 返回的导入结果不完整，请在 GKD 核对是否已写入后再重试",
                hint = DeviceServiceHints.INCOMPLETE_APPEND_RESULT,
                retryable = false,
                targetOrigin = origin,
            ),
        )

    fun invalidResponse(message: String, origin: String?): DeviceServiceException =
        DeviceServiceException(
            DeviceServiceError(
                code = DeviceServiceErrorCode.INVALID_RESPONSE,
                message = message,
                hint = DeviceServiceHints.INVALID_RESPONSE,
                retryable = true,
                targetOrigin = origin,
            ),
        )

    private fun appendDetail(base: String, detail: String?): String {
        val trimmed = detail?.trim().orEmpty()
        return if (trimmed.isEmpty()) base else "$base：$trimmed"
    }
}
