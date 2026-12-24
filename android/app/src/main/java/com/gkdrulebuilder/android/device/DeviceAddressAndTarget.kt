package com.gkdrulebuilder.android.device

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

const val DEFAULT_DEVICE_ADDRESS = "127.0.0.1:8888"
const val OFFICIAL_GKD_PACKAGE_ID = "li.songe.gkd"
const val MIN_SUPPORTED_GKD_VERSION = "1.13.0"
const val MIME_IMAGE_PNG = "image/png"
const val MIME_IMAGE_WEBP = "image/webp"

private val SCHEME_PREFIX_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
private val HTTP_SCHEME_SEARCH_REGEX = Regex("https?://", RegexOption.IGNORE_CASE)
private val GKD_VERSION_REGEX = Regex(
    "^(\\d+)\\.(\\d+)\\.(\\d+)(?:-(?:beta|alpha|rc|preview)(?:[.\\d-]+)?)?$",
    RegexOption.IGNORE_CASE,
)
private val IPV4_OR_LOCALHOST_CANDIDATE_REGEX = Regex(
    "^(?:localhost|(?:\\d{1,3}\\.){3}\\d{1,3})(?::\\d{1,5})?$",
    RegexOption.IGNORE_CASE,
)
private val DOMAIN_WITH_PORT_CANDIDATE_REGEX = Regex(
    "^(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}:\\d{1,5}$",
)
private val BRACKETED_IPV6_CANDIDATE_REGEX = Regex(
    "^\\[[0-9a-fA-F:]+](?::\\d{1,5})?$",
)
private val IPV4_SHAPE_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
private val GROUP_SEQUENCE_SUFFIX_REGEX = Regex("\\s*\\(\\d+\\)$")
private val LOOPBACK_NAME_REGEX = Regex("^127(\\.\\d{1,3}){3}$")

/**
 * 规范化设备地址为标准 `origin`。
 *
 * 规则对齐 deviceApi.ts：去首尾空白，缺协议补 `http://`，只允许 `http` / `https`，
 * 丢弃路径与查询串，并移除默认端口（80/443）。非法输入抛 `INVALID_ADDRESS`。
 */
fun normalizeDeviceOrigin(input: String?): String {
    val trimmed = input?.trim().orEmpty()
    if (trimmed.isEmpty()) {
        throw DeviceServiceErrors.invalidAddress("请输入设备地址")
    }

    val withScheme = if (SCHEME_PREFIX_REGEX.containsMatchIn(trimmed)) trimmed else "http://$trimmed"
    val uri = try {
        URI(withScheme)
    } catch (e: URISyntaxException) {
        throw DeviceServiceErrors.invalidAddress("设备地址格式不正确：$trimmed")
    }

    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme != "http" && scheme != "https") {
        throw DeviceServiceErrors.invalidAddress("仅支持 http 或 https 协议：$trimmed")
    }

    val rawHost = uri.host
    if (rawHost.isNullOrBlank()) {
        throw DeviceServiceErrors.invalidAddress("设备地址缺少有效主机名或 IP：$trimmed")
    }

    val port = uri.port
    if (port != -1 && (port < 1 || port > 65535)) {
        throw DeviceServiceErrors.invalidAddress("设备地址端口号超出范围（1-65535）：$trimmed")
    }

    val hostWithoutBrackets = rawHost.removeSurrounding("[", "]").lowercase(Locale.ROOT)
    if (IPV4_SHAPE_REGEX.matches(hostWithoutBrackets) && hostWithoutBrackets.split('.').any { it.toInt() > 255 }) {
        throw DeviceServiceErrors.invalidAddress("IPv4 地址无效：$trimmed")
    }

    val authorityHost = if (hostWithoutBrackets.contains(':')) "[$hostWithoutBrackets]" else hostWithoutBrackets
    val defaultPort = if (scheme == "https") 443 else 80
    return if (port == -1 || port == defaultPort) {
        "$scheme://$authorityHost"
    } else {
        "$scheme://$authorityHost:$port"
    }
}

/**
 * 从用户粘贴的多行/逗号/分号文本中提取合法设备地址（去重、保持出现顺序）。
 * 非地址片段（版本号、包名、说明文字）会被忽略。
 */
fun extractDeviceOrigins(input: String): List<String> {
    if (input.isBlank()) return emptyList()

    val tokens = input.split(Regex("[\\s,，;；]+"))
        .map { token ->
            token.trim()
                .replace(Regex("^[\"'(<]+"), "")
                .replace(Regex("[>\"')]+$"), "")
                .trim()
        }
        .filter { it.isNotEmpty() }

    val candidates = if (tokens.isEmpty()) listOf(input.trim()) else tokens
    val origins = LinkedHashSet<String>()
    for (rawCandidate in candidates) {
        val candidate = extractAddressCandidate(rawCandidate) ?: continue
        try {
            origins.add(normalizeDeviceOrigin(candidate))
        } catch (_: DeviceServiceException) {
            // 忽略复制文本里的非地址片段。
        }
    }
    return origins.toList()
}

private fun extractAddressCandidate(token: String): String? {
    val schemeMatch = HTTP_SCHEME_SEARCH_REGEX.find(token)
    if (schemeMatch != null) {
        return token.substring(schemeMatch.range.first).trimEnd('.', ',', '，', '。')
    }
    val looksLikeAddress = IPV4_OR_LOCALHOST_CANDIDATE_REGEX.matches(token) ||
        DOMAIN_WITH_PORT_CANDIDATE_REGEX.matches(token) ||
        BRACKETED_IPV6_CANDIDATE_REGEX.matches(token)
    return if (looksLikeAddress) token else null
}

/** 判断 origin 是否指向本机回环地址（用于区分本机/局域网的修正指引）。 */
fun isLoopbackOrigin(origin: String?): Boolean {
    val trimmed = origin?.trim().orEmpty()
    if (trimmed.isEmpty()) return false
    val host = try {
        val uri = URI(if (SCHEME_PREFIX_REGEX.containsMatchIn(trimmed)) trimmed else "http://$trimmed")
        uri.host
    } catch (_: Exception) {
        null
    } ?: return false
    val normalized = host.removeSurrounding("[", "]").lowercase(Locale.ROOT)
    if (normalized == "localhost" || normalized == "::1" || normalized == "0:0:0:0:0:0:0:1") {
        return true
    }
    return LOOPBACK_NAME_REGEX.matches(normalized)
}

/** 严格对齐 gkdTarget.ts：仅 `li.songe.gkd` 且版本号 >= 1.13.0。 */
fun isSupportedGkdApp(appInfo: SnapshotAppInfo?): Boolean {
    if (appInfo?.id != OFFICIAL_GKD_PACKAGE_ID) return false
    val version = parseGkdVersion(appInfo.versionName) ?: return false
    return version.major > 1 || (version.major == 1 && version.minor >= 13)
}

/**
 * 校验 GKD 包名与版本。
 * 包名不符抛 `GKD_PACKAGE_UNSUPPORTED`；版本无法解析或低于 1.13.0 抛 `GKD_VERSION_UNSUPPORTED`。
 */
fun validateSupportedGkdApp(appInfo: SnapshotAppInfo?) {
    if (appInfo?.id != OFFICIAL_GKD_PACKAGE_ID) {
        throw DeviceServiceErrors.gkdPackageUnsupported(appInfo)
    }
    val version = parseGkdVersion(appInfo.versionName)
    if (version == null) {
        throw DeviceServiceErrors.gkdVersionUnsupported(appInfo.versionName, unparsable = true)
    }
    if (!(version.major > 1 || (version.major == 1 && version.minor >= 13))) {
        throw DeviceServiceErrors.gkdVersionUnsupported(appInfo.versionName, unparsable = false)
    }
}

private data class ParsedGkdVersion(val major: Int, val minor: Int)

private fun parseGkdVersion(versionName: String?): ParsedGkdVersion? {
    if (versionName.isNullOrBlank()) return null
    val normalized = versionName.trim().replace(Regex("^v", RegexOption.IGNORE_CASE), "")
    val match = GKD_VERSION_REGEX.matchEntire(normalized) ?: return null
    return ParsedGkdVersion(
        major = match.groupValues[1].toIntOrNull() ?: return null,
        minor = match.groupValues[2].toIntOrNull() ?: return null,
    )
}

/** 按文件头魔数识别截图类型：PNG 或 WebP；空字节/未知头抛 `INVALID_RESPONSE`。 */
fun detectScreenshotMimeType(bytes: ByteArray): String {
    if (isPng(bytes)) return MIME_IMAGE_PNG
    if (isWebp(bytes)) return MIME_IMAGE_WEBP
    if (bytes.isEmpty()) {
        throw DeviceServiceErrors.invalidResponse("截图数据为空，设备未返回有效图片", null)
    }
    throw DeviceServiceErrors.invalidResponse("截图不是有效的 PNG 或 WebP 数据", null)
}

private fun isPng(bytes: ByteArray): Boolean {
    val magic = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )
    if (bytes.size < magic.size) return false
    return magic.indices.all { bytes[it] == magic[it] }
}

private fun isWebp(bytes: ByteArray): Boolean {
    if (bytes.size < 12) return false
    val riff = byteArrayOf(0x52, 0x49, 0x46, 0x46)
    val webp = byteArrayOf(0x57, 0x45, 0x42, 0x50)
    return riff.indices.all { bytes[it] == riff[it] } &&
        webp.indices.all { bytes[it + 8] == webp[it] }
}

/**
 * 规则组名称去重，对齐 deviceApi.ts 的 `deduplicateAppGroupNames`：
 * 重名顺延为 `名称 (2)`、`名称 (3)`，空名回落为 `自动生成规则`。
 */
fun deduplicateGroupNames(
    groupNames: List<String>,
    existingNames: Iterable<String>,
): DeduplicatedGroupNames {
    val used = LinkedHashSet<String>()
    for (name in existingNames) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) used.add(trimmed)
    }

    val renamedGroups = ArrayList<RenamedRuleGroup>()
    val nextNames = ArrayList<String>(groupNames.size)
    for (rawName in groupNames) {
        val originalName = rawName.trim()
        val baseName = originalName.ifEmpty { "自动生成规则" }
        var candidate = baseName

        if (used.contains(candidate)) {
            val stem = baseName.replace(GROUP_SEQUENCE_SUFFIX_REGEX, "").trim().ifEmpty { baseName }
            var seq = 2
            while (used.contains("$stem ($seq)")) {
                seq += 1
            }
            candidate = "$stem ($seq)"
            renamedGroups.add(
                RenamedRuleGroup(
                    from = originalName.ifEmpty { baseName },
                    to = candidate,
                ),
            )
        }

        used.add(candidate)
        nextNames.add(candidate)
    }

    return DeduplicatedGroupNames(names = nextNames, renamedGroups = renamedGroups)
}
