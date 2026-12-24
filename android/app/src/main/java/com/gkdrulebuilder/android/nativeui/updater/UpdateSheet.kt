package com.gkdrulebuilder.android.nativeui.updater

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdFloatingToast
import com.gkdrulebuilder.android.nativeui.design.GkdLeadingIconBadge
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdSubCard
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private enum class UpdatePhase {
    IDLE,
    CHECKING,
    CHECK_FAILED,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    DOWNLOAD_FAILED,
    DOWNLOADED,
    INSTALLING,
    INSTALL_FAILED,
    PERMISSION_DENIED,
}

/**
 * 原生「应用内自更新」全屏面板：
 * 打开自动检查 → 版本对比与更新说明 → 镜像回退下载 + 进度条 → SHA-256 校验 →
 * 未知来源权限引导 → 通过 [com.gkdrulebuilder.android.ApkFileProvider] 调起系统安装器。
 */
@Composable
fun UpdateSheet(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    autoCheck: Boolean = true,
) {
    val tokens = GkdTheme.tokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var phase by remember { mutableStateOf(UpdatePhase.IDLE) }
    var currentVersion by remember { mutableStateOf<AppVersionInfo?>(null) }
    var manifest by remember { mutableStateOf<UpdateManifest?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<DownloadProgress?>(null) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    val busy = phase == UpdatePhase.CHECKING ||
        phase == UpdatePhase.DOWNLOADING ||
        phase == UpdatePhase.INSTALLING
    val canClose = !busy && manifest?.forced != true

    fun checkForUpdate() {
        if (busy && phase == UpdatePhase.CHECKING) return
        phase = UpdatePhase.CHECKING
        errorMessage = null
        manifest = null
        progress = null
        downloadedFile = null
        notice = null
        scope.launch {
            try {
                val installed = withContext(Dispatchers.IO) {
                    NativeAppUpdater.getInstalledVersion(context)
                }
                currentVersion = installed
                val remote = withContext(Dispatchers.IO) {
                    NativeAppUpdater.fetchLatestManifest()
                }
                if (isUpdateAvailable(remote, installed)) {
                    manifest = remote
                    phase = UpdatePhase.AVAILABLE
                } else {
                    manifest = null
                    phase = UpdatePhase.UP_TO_DATE
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cause: Exception) {
                errorMessage = cause.message?.takeIf { it.isNotBlank() } ?: "检查更新失败"
                phase = UpdatePhase.CHECK_FAILED
            }
        }
    }

    fun startDownload() {
        val update = manifest ?: return
        if (phase == UpdatePhase.DOWNLOADING) return
        val sha256 = update.sha256?.trim().orEmpty()
        val urls = buildCandidateDownloadUrls(update)
        if (urls.isEmpty()) {
            errorMessage = "版本清单缺少下载地址"
            phase = UpdatePhase.DOWNLOAD_FAILED
            return
        }
        if (sha256.isEmpty()) {
            errorMessage = "版本清单缺少 sha256，拒绝安装未经校验的安装包"
            phase = UpdatePhase.DOWNLOAD_FAILED
            return
        }
        phase = UpdatePhase.DOWNLOADING
        progress = null
        errorMessage = null
        notice = null
        scope.launch {
            try {
                val target = withContext(Dispatchers.IO) {
                    NativeAppUpdater.downloadApkWithProgress(
                        urls = urls,
                        expectedSha256 = sha256,
                        targetFile = NativeAppUpdater.defaultApkTargetFile(context),
                        onProgress = { item ->
                            scope.launch {
                                if (phase == UpdatePhase.DOWNLOADING) {
                                    progress = item
                                }
                            }
                        },
                    )
                }
                downloadedFile = target
                phase = UpdatePhase.DOWNLOADED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cause: Exception) {
                errorMessage = cause.message?.takeIf { it.isNotBlank() } ?: "下载失败"
                phase = UpdatePhase.DOWNLOAD_FAILED
            }
        }
    }

    fun startInstall() {
        val file = downloadedFile ?: return
        if (phase == UpdatePhase.INSTALLING) return
        phase = UpdatePhase.INSTALLING
        errorMessage = null
        notice = null
        if (!NativeAppUpdater.canInstallPackages(context)) {
            phase = UpdatePhase.PERMISSION_DENIED
            return
        }
        if (NativeAppUpdater.launchApkInstaller(context, file)) {
            onClose()
        } else {
            errorMessage = "无法调起系统安装器，请确认已允许「安装未知应用」后重试。"
            phase = UpdatePhase.INSTALL_FAILED
        }
    }

    fun openInstallSettings() {
        val opened = NativeAppUpdater.openUnknownSourcesSettings(context)
        notice = if (opened) {
            "请在系统设置中允许本应用安装未知应用，返回后点击「已开启，继续安装」。"
        } else {
            "无法打开系统设置，请手动进入「设置 → 应用 → 安装未知应用」允许本应用。"
        }
    }

    LaunchedEffect(Unit) {
        if (autoCheck) {
            checkForUpdate()
        }
    }

    BackHandler {
        if (canClose) onClose()
    }

    Box(modifier = modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = tokens.bg,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (canClose) {
                        GkdCircleIconButton(
                            icon = GkdLucideIcons.X,
                            contentDescription = "关闭软件更新",
                            onClick = onClose,
                            size = 38.dp,
                            iconSize = 18.dp,
                        )
                    } else {
                        Spacer(Modifier.size(38.dp))
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = "软件更新",
                            color = tokens.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = tokens.fontFamily,
                        )
                        val currentLabel = currentVersion?.let {
                            "${it.versionName} (${it.versionCode})"
                        } ?: "读取中…"
                        val targetSuffix = manifest?.let { " · 最新版本 ${it.versionName}" }.orEmpty()
                        Text(
                            text = "当前版本 $currentLabel$targetSuffix",
                            color = tokens.muted,
                            fontSize = 11.5.sp,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                    manifest?.let { update ->
                        GkdStatusPill(
                            text = "v${update.versionName}",
                            tone = if (update.forced) GkdPillTone.DANGER else GkdPillTone.PRIMARY,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
                ) {
                    when (phase) {
                        UpdatePhase.IDLE, UpdatePhase.CHECKING -> {
                            CenteredBlock {
                                CircularProgressIndicator(color = tokens.primary)
                                Text(
                                    text = "正在检查更新…",
                                    color = tokens.text2,
                                    fontSize = 13.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                            }
                        }

                        UpdatePhase.UP_TO_DATE -> {
                            GkdCard {
                                CenteredBlock {
                                    GkdLeadingIconBadge(
                                        icon = GkdLucideIcons.Check,
                                        size = 56.dp,
                                        iconSize = 26.dp,
                                        containerColor = tokens.successSoft,
                                        iconTint = tokens.success,
                                    )
                                    Text(
                                        text = "已是最新版本",
                                        color = tokens.text,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = tokens.fontFamily,
                                    )
                                    currentVersion?.let { version ->
                                        Text(
                                            text = "当前版本 ${version.versionName} (${version.versionCode})",
                                            color = tokens.muted,
                                            fontSize = 12.5.sp,
                                            fontFamily = tokens.fontFamily,
                                        )
                                    }
                                }
                            }
                            GkdTonalButton(
                                text = "重新检查",
                                onClick = { checkForUpdate() },
                                icon = GkdLucideIcons.RefreshCw,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        UpdatePhase.CHECK_FAILED -> {
                            ErrorBlock(message = errorMessage ?: "检查更新失败")
                            GkdPrimaryButton(
                                text = "重试",
                                onClick = { checkForUpdate() },
                                icon = GkdLucideIcons.RefreshCw,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        UpdatePhase.AVAILABLE -> {
                            val update = manifest
                            if (update != null) {
                                GkdCard {
                                    CenteredBlock {
                                        GkdLeadingIconBadge(
                                            icon = GkdLucideIcons.Sparkles,
                                            size = 52.dp,
                                            iconSize = 24.dp,
                                        )
                                        Text(
                                            text = "发现新版本 ${update.versionName}",
                                            color = tokens.text,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = tokens.fontFamily,
                                            textAlign = TextAlign.Center,
                                        )
                                        GkdStatusPill(
                                            text = if (update.forced) "强制更新" else "可选更新",
                                            tone = if (update.forced) GkdPillTone.DANGER else GkdPillTone.PRIMARY,
                                        )
                                    }
                                }
                                GkdCard {
                                    Text(
                                        text = "版本信息",
                                        color = tokens.text,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = tokens.fontFamily,
                                    )
                                    Spacer(Modifier.size(8.dp))
                                    GkdSubCard {
                                        UpdateInfoRow(
                                            label = "当前版本",
                                            value = currentVersion?.let {
                                                "${it.versionName} (${it.versionCode})"
                                            } ?: "未知",
                                        )
                                    }
                                    Spacer(Modifier.size(6.dp))
                                    GkdSubCard {
                                        UpdateInfoRow(
                                            label = "最新版本",
                                            value = "${update.versionName} (${update.versionCode})",
                                        )
                                    }
                                }
                                if (update.forced) {
                                    Surface(
                                        shape = tokens.controlShape,
                                        color = tokens.dangerSoft,
                                        contentColor = tokens.danger,
                                        border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.35f)),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = GkdLucideIcons.AlertTriangle,
                                                contentDescription = null,
                                                tint = tokens.danger,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = "这是强制更新，完成安装前无法关闭更新面板。",
                                                color = tokens.danger,
                                                fontSize = 12.sp,
                                                lineHeight = 18.sp,
                                                fontFamily = tokens.fontFamily,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                                val notes = update.notes?.trim().orEmpty()
                                if (notes.isNotEmpty()) {
                                    GkdCard {
                                        Text(
                                            text = "更新说明",
                                            color = tokens.text,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = tokens.fontFamily,
                                        )
                                        Spacer(Modifier.size(8.dp))
                                        Text(
                                            text = notes,
                                            color = tokens.text2,
                                            fontSize = 13.sp,
                                            lineHeight = 20.sp,
                                            fontFamily = tokens.fontFamily,
                                        )
                                    }
                                }
                                GkdPrimaryButton(
                                    text = "下载并安装",
                                    onClick = { startDownload() },
                                    icon = GkdLucideIcons.Download,
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (!update.forced) {
                                    GkdTonalButton(
                                        text = "暂不更新",
                                        onClick = onClose,
                                        enabled = !busy,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }

                        UpdatePhase.DOWNLOADING -> {
                            val currentProgress = progress
                            GkdCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "正在下载 ${manifest?.versionName ?: "更新包"}…",
                                        color = tokens.text,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = tokens.fontFamily,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (currentProgress != null && currentProgress.percent >= 0) {
                                        GkdStatusPill(
                                            text = "${currentProgress.percent}%",
                                            tone = GkdPillTone.PRIMARY,
                                        )
                                    } else {
                                        GkdStatusPill(text = "下载中", tone = GkdPillTone.PRIMARY)
                                    }
                                }
                                Spacer(Modifier.size(10.dp))
                                if (currentProgress != null && currentProgress.percent >= 0) {
                                    LinearProgressIndicator(
                                        progress = { currentProgress.percent / 100f },
                                        color = tokens.primary,
                                        trackColor = tokens.surface3,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Spacer(Modifier.size(8.dp))
                                    Text(
                                        text = "${currentProgress.percent}% · " +
                                            "${formatBytes(currentProgress.received)}" +
                                            if (currentProgress.total > 0L) {
                                                " / ${formatBytes(currentProgress.total)}"
                                            } else {
                                                ""
                                            },
                                        color = tokens.text2,
                                        fontSize = 12.sp,
                                        fontFamily = tokens.fontFamily,
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        color = tokens.primary,
                                        trackColor = tokens.surface3,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Spacer(Modifier.size(8.dp))
                                    Text(
                                        text = if (currentProgress != null) {
                                            "已下载 ${formatBytes(currentProgress.received)}"
                                        } else {
                                            "正在连接下载源…"
                                        },
                                        color = tokens.text2,
                                        fontSize = 12.sp,
                                        fontFamily = tokens.fontFamily,
                                    )
                                }
                                Spacer(Modifier.size(8.dp))
                                Text(
                                    text = "将依次尝试镜像地址，下载完成后强制校验 SHA-256。",
                                    color = tokens.muted,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                            }
                        }

                        UpdatePhase.DOWNLOAD_FAILED -> {
                            ErrorBlock(message = errorMessage ?: "下载失败")
                            GkdPrimaryButton(
                                text = "重试下载",
                                onClick = { startDownload() },
                                icon = GkdLucideIcons.RefreshCw,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GkdTonalButton(
                                text = "重新检查更新",
                                onClick = { checkForUpdate() },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        UpdatePhase.DOWNLOADED -> {
                            GkdCard {
                                CenteredBlock {
                                    GkdLeadingIconBadge(
                                        icon = GkdLucideIcons.Check,
                                        size = 56.dp,
                                        iconSize = 26.dp,
                                        containerColor = tokens.successSoft,
                                        iconTint = tokens.success,
                                    )
                                    Text(
                                        text = "下载完成",
                                        color = tokens.text,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = tokens.fontFamily,
                                        textAlign = TextAlign.Center,
                                    )
                                    GkdStatusPill(
                                        text = "SHA-256 校验通过",
                                        tone = GkdPillTone.SUCCESS,
                                    )
                                    manifest?.let { update ->
                                        Text(
                                            text = "新版本 ${update.versionName} (${update.versionCode})",
                                            color = tokens.muted,
                                            fontSize = 12.sp,
                                            fontFamily = tokens.fontFamily,
                                        )
                                    }
                                }
                            }
                            GkdPrimaryButton(
                                text = "立即安装",
                                onClick = { startInstall() },
                                icon = GkdLucideIcons.Download,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (manifest?.forced != true) {
                                GkdTonalButton(
                                    text = "稍后安装",
                                    onClick = onClose,
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        UpdatePhase.INSTALLING -> {
                            CenteredBlock {
                                CircularProgressIndicator(color = tokens.primary)
                                Text(
                                    text = "正在调起系统安装器…",
                                    color = tokens.text2,
                                    fontSize = 13.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                            }
                        }

                        UpdatePhase.PERMISSION_DENIED -> {
                            GkdCard {
                                CenteredBlock {
                                    GkdLeadingIconBadge(
                                        icon = GkdLucideIcons.ShieldAlert,
                                        size = 52.dp,
                                        iconSize = 24.dp,
                                        containerColor = tokens.warnSoft,
                                        iconTint = tokens.warn,
                                    )
                                    Text(
                                        text = "需要允许本应用「安装未知应用」",
                                        color = tokens.text,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = tokens.fontFamily,
                                        textAlign = TextAlign.Center,
                                    )
                                    Text(
                                        text = "在系统设置中打开「允许来自此来源的应用」后返回，继续完成安装。",
                                        color = tokens.muted,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        fontFamily = tokens.fontFamily,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            GkdPrimaryButton(
                                text = "去系统设置开启",
                                onClick = { openInstallSettings() },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GkdTonalButton(
                                text = "已开启，继续安装",
                                onClick = { startInstall() },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        UpdatePhase.INSTALL_FAILED -> {
                            ErrorBlock(message = errorMessage ?: "安装失败")
                            GkdPrimaryButton(
                                text = "重试安装",
                                onClick = { startInstall() },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GkdTonalButton(
                                text = "重新下载安装包",
                                onClick = { startDownload() },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        notice?.let { message ->
            GkdFloatingToast(
                text = message,
                tone = GkdPillTone.SUCCESS,
                onDismiss = { notice = null },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun CenteredBlock(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun ErrorBlock(message: String) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.dangerSoft,
        contentColor = tokens.danger,
        border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = GkdLucideIcons.AlertTriangle,
                contentDescription = null,
                tint = tokens.danger,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                color = tokens.danger,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun UpdateInfoRow(label: String, value: String) {
    val tokens = GkdTheme.tokens
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            color = tokens.muted,
            fontSize = 12.sp,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.width(72.dp),
        )
        Text(
            text = value,
            color = tokens.text,
            fontSize = 12.5.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    return String.format(Locale.US, "%.1f MB", kb / 1024.0)
}
