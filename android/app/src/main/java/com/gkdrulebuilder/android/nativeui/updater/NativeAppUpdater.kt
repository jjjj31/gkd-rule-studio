package com.gkdrulebuilder.android.nativeui.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.gkdrulebuilder.android.ApkFileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 纯原生应用内更新服务：版本读取、多源清单拉取、镜像回退下载、SHA-256 强制校验、
 * 未知来源安装权限引导，以及复用 [ApkFileProvider] 调起系统安装器。
 */
object NativeAppUpdater {
    fun getInstalledVersion(context: Context): AppVersionInfo {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val versionName = info.versionName?.takeIf { it.isNotBlank() } ?: "0.0.0"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            info.versionCode
        }
        return AppVersionInfo(versionName = versionName, versionCode = versionCode)
    }

    /**
     * 依次尝试候选清单地址：网络错误/超时/非 2xx 换下一个源；
     * 已拿到 2xx 响应体但清单结构非法时直接抛错，避免把坏清单当成网络故障静默吞掉。
     */
    fun fetchLatestManifest(
        endpoints: List<String> = buildManifestUrls(),
        timeoutMs: Int = UPDATE_CHECK_TIMEOUT_MS,
    ): UpdateManifest {
        var lastHttpStatus: Int? = null
        for (rawEndpoint in endpoints) {
            val endpoint = rawEndpoint.trim()
            if (endpoint.isEmpty()) continue
            var connection: HttpURLConnection? = null
            var body: String? = null
            try {
                connection = URL(endpoint).openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.instanceFollowRedirects = true
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.useCaches = false
                connection.setRequestProperty("Accept", "application/json")
                val status = connection.responseCode
                if (status in 200..299) {
                    body = connection.inputStream
                        .bufferedReader(Charsets.UTF_8)
                        .use { reader -> reader.readText() }
                } else {
                    lastHttpStatus = status
                    runCatching { connection.errorStream?.close() }
                }
            } catch (_: IOException) {
                // 网络错误或超时：继续尝试下一个源。
            } catch (_: Exception) {
                // 地址非法或连接类型异常：继续尝试下一个源。
            } finally {
                connection?.disconnect()
            }
            if (body != null) {
                return parseUpdateManifest(body)
            }
        }
        val status = lastHttpStatus
        if (status != null) {
            throw UpdateException("检查更新失败:HTTP $status", status)
        }
        throw UpdateException("无法连接更新服务,请检查网络")
    }

    /**
     * 依次尝试 [urls] 下载 APK 到 [targetFile]。
     * 网络类失败或非 2xx 会删除半成品并换下一个地址；下载完成后强制校验 SHA-256，
     * 不匹配时立即删除脏文件并抛出 [UpdateException.checksumMismatch]，不再回退其他镜像。
     */
    fun downloadApkWithProgress(
        urls: List<String>,
        expectedSha256: String,
        targetFile: File,
        onProgress: (DownloadProgress) -> Unit = {},
        connectTimeoutMs: Int = 20_000,
        readTimeoutMs: Int = 60_000,
    ): File {
        val candidates = urls.map { it.trim() }.filter { it.isNotEmpty() }
        if (candidates.isEmpty()) {
            throw UpdateException("没有可用的下载地址")
        }
        val expected = expectedSha256.trim()
        if (expected.isEmpty()) {
            throw UpdateException("版本清单缺少 sha256，拒绝安装未经校验的安装包")
        }
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }

        var lastError = "没有可用的下载地址"
        for (urlValue in candidates) {
            runCatching { targetFile.delete() }
            var connection: HttpURLConnection? = null
            try {
                connection = URL(urlValue).openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.instanceFollowRedirects = true
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                connection.useCaches = false
                val status = connection.responseCode
                if (status !in 200..299) {
                    runCatching { connection.errorStream?.close() }
                    throw UpdateException("下载失败：HTTP $status", status)
                }
                val total = connection.contentLengthLong.coerceAtLeast(0L)
                var received = 0L
                var lastEmitAt = 0L
                emitProgress(
                    onProgress,
                    DownloadProgress(
                        percent = if (total > 0L) 0 else -1,
                        received = 0L,
                        total = total,
                    ),
                )
                connection.inputStream.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            output.write(buffer, 0, count)
                            received += count
                            val now = System.currentTimeMillis()
                            if (now - lastEmitAt >= 100L) {
                                lastEmitAt = now
                                emitProgress(onProgress, progressOf(received, total))
                            }
                        }
                        output.flush()
                    }
                }
                if (total > 0L && received != total) {
                    throw UpdateException("下载中断：已接收 $received/$total 字节")
                }
                val actualSha256 = sha256Hex(targetFile)
                if (!expected.equals(actualSha256, ignoreCase = true)) {
                    runCatching { targetFile.delete() }
                    throw UpdateException(
                        "校验失败:sha256 不匹配",
                        checksumMismatch = true,
                    )
                }
                emitProgress(
                    onProgress,
                    DownloadProgress(
                        percent = if (total > 0L) 100 else -1,
                        received = received,
                        total = total,
                    ),
                )
                return targetFile
            } catch (cause: UpdateException) {
                if (cause.checksumMismatch) throw cause
                runCatching { targetFile.delete() }
                lastError = cause.message?.takeIf { it.isNotBlank() } ?: "下载失败"
            } catch (cause: Exception) {
                runCatching { targetFile.delete() }
                lastError = cause.message?.takeIf { it.isNotBlank() } ?: "下载失败"
            } finally {
                connection?.disconnect()
            }
        }
        throw UpdateException(lastError)
    }

    fun canInstallPackages(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return try {
            context.packageManager.canRequestPackageInstalls()
        } catch (_: Exception) {
            true
        }
    }

    fun openUnknownSourcesSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            )
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists() || !apkFile.isFile) return false
        if (!canInstallPackages(context)) return false
        return try {
            val authority = ApkFileProvider.authority(context)
            val uri = Uri.parse("content://$authority${apkFile.absolutePath}")
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun defaultApkTargetFile(context: Context): File {
        val directory = context.getExternalFilesDir(null) ?: context.filesDir
        return File(directory, UPDATE_APK_FILE_NAME)
    }
}

private fun progressOf(received: Long, total: Long): DownloadProgress {
    val percent = if (total > 0L) {
        ((received.coerceAtLeast(0L) * 100L) / total).toInt().coerceIn(0, 100)
    } else {
        -1
    }
    return DownloadProgress(percent = percent, received = received, total = total)
}

private fun emitProgress(
    onProgress: (DownloadProgress) -> Unit,
    progress: DownloadProgress,
) {
    runCatching { onProgress(progress) }
}

fun getInstalledVersion(context: Context): AppVersionInfo =
    NativeAppUpdater.getInstalledVersion(context)

fun fetchLatestManifest(
    endpoints: List<String> = buildManifestUrls(),
    timeoutMs: Int = UPDATE_CHECK_TIMEOUT_MS,
): UpdateManifest = NativeAppUpdater.fetchLatestManifest(endpoints, timeoutMs)

fun downloadApkWithProgress(
    urls: List<String>,
    expectedSha256: String,
    targetFile: File,
    onProgress: (DownloadProgress) -> Unit = {},
    connectTimeoutMs: Int = 20_000,
    readTimeoutMs: Int = 60_000,
): File = NativeAppUpdater.downloadApkWithProgress(
    urls = urls,
    expectedSha256 = expectedSha256,
    targetFile = targetFile,
    onProgress = onProgress,
    connectTimeoutMs = connectTimeoutMs,
    readTimeoutMs = readTimeoutMs,
)

fun canInstallPackages(context: Context): Boolean =
    NativeAppUpdater.canInstallPackages(context)

fun openUnknownSourcesSettings(context: Context): Boolean =
    NativeAppUpdater.openUnknownSourcesSettings(context)

fun launchApkInstaller(context: Context, apkFile: File): Boolean =
    NativeAppUpdater.launchApkInstaller(context, apkFile)
