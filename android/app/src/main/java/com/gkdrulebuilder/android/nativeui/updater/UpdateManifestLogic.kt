package com.gkdrulebuilder.android.nativeui.updater

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/** 固定检查地址，永远指向最新 Release 的 update.json（与 `src/lib/androidUpdater.ts` 对齐）。 */
const val UPDATE_MANIFEST_URL =
    "https://github.com/jjjj31/gkd-rule-studio/releases/latest/download/update.json"

/** 版本清单等轻量请求超时（毫秒）；APK 下载单独使用更长的读超时。 */
const val UPDATE_CHECK_TIMEOUT_MS = 15_000

/** 下载 APK 时写入应用外部私有目录的固定文件名。 */
const val UPDATE_APK_FILE_NAME = "gkd-rule-studio-update.apk"

/** GitHub Release 国内代理前缀，顺序即回退顺序。 */
val UPDATE_MIRROR_PREFIXES: List<String> = listOf(
    "https://ghproxy.net/",
    "https://gh-proxy.com/",
    "https://ghfast.top/",
)

val UpdateJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

class UpdateException(
    message: String,
    val statusCode: Int? = null,
    val checksumMismatch: Boolean = false,
) : Exception(message)

data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val forced: Boolean,
    val apkUrl: String,
    val mirrors: List<String> = emptyList(),
    val sha256: String? = null,
    val notes: String? = null,
)

data class AppVersionInfo(
    val versionName: String,
    val versionCode: Int,
)

data class DownloadProgress(
    /** 0-100；远端不提供大小时为 -1。 */
    val percent: Int,
    val received: Long,
    val total: Long,
)

fun parseUpdateManifest(jsonText: String): UpdateManifest {
    val root = try {
        UpdateJson.parseToJsonElement(jsonText)
    } catch (_: Exception) {
        throw UpdateException("版本清单格式错误")
    }
    val obj = root as? JsonObject
        ?: throw UpdateException("版本清单格式错误")

    val versionCode = (obj["versionCode"] as? JsonPrimitive)
        ?.takeIf { !it.isString }
        ?.contentOrNull
        ?.trim()
        ?.toIntOrNull()
    val versionName = (obj["versionName"] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.trim()
        .orEmpty()
    val apkUrl = (obj["apkUrl"] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.trim()
        .orEmpty()
    if (versionCode == null || versionCode <= 0 || versionName.isEmpty() || apkUrl.isEmpty()) {
        throw UpdateException("版本清单缺少必要字段(versionCode/versionName/apkUrl)")
    }

    val mirrors = (obj["mirrors"] as? JsonArray)
        ?.mapNotNull { element ->
            (element as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }
        .orEmpty()
    val sha256 = (obj["sha256"] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    val notes = (obj["notes"] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content

    return UpdateManifest(
        versionCode = versionCode,
        versionName = versionName,
        forced = parseForced(obj["forced"]),
        apkUrl = apkUrl,
        mirrors = mirrors,
        sha256 = sha256,
        notes = notes,
    )
}

/** 兼容发版脚本的数字 1/0、布尔值与字符串 "1"/"0"/"true"/"false"。 */
fun parseForced(value: JsonElement?): Boolean {
    val primitive = value as? JsonPrimitive ?: return false
    val raw = primitive.contentOrNull?.trim()?.lowercase(Locale.ROOT) ?: return false
    return raw == "1" || raw == "true"
}

fun isUpdateAvailable(remote: UpdateManifest, current: AppVersionInfo): Boolean =
    remote.versionCode > current.versionCode

/**
 * 组装 APK 候选下载地址：国内镜像优先，全部失败后回退清单里的直链，自动去重并保持顺序。
 */
fun buildCandidateDownloadUrls(manifest: UpdateManifest): List<String> {
    val seen = LinkedHashSet<String>()
    val sources = manifest.mirrors + manifest.apkUrl
    for (raw in sources) {
        val url = raw.trim()
        if (url.isNotEmpty()) {
            seen.add(url)
        }
    }
    return seen.toList()
}

/** 清单候选地址：GitHub 直链在前，国内代理镜像在后。 */
fun buildManifestUrls(): List<String> = buildList {
    add(UPDATE_MANIFEST_URL)
    UPDATE_MIRROR_PREFIXES.forEach { prefix -> add(prefix + UPDATE_MANIFEST_URL) }
}

fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.toHexString()
}

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered(64 * 1024).use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toHexString()
}

private val HEX_CHARS = "0123456789abcdef".toCharArray()

private fun ByteArray.toHexString(): String {
    val chars = CharArray(size * 2)
    for (index in indices) {
        val value = this[index].toInt() and 0xFF
        chars[index * 2] = HEX_CHARS[value ushr 4]
        chars[index * 2 + 1] = HEX_CHARS[value and 0x0F]
    }
    return String(chars)
}
