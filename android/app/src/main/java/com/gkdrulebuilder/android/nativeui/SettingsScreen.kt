package com.gkdrulebuilder.android.nativeui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.gkdrulebuilder.android.ThemeBridgeHelper
import com.gkdrulebuilder.android.ai.AiProfileStore
import com.gkdrulebuilder.android.device.DEFAULT_DEVICE_ADDRESS
import com.gkdrulebuilder.android.nativeui.ai.AiConfigSheet
import com.gkdrulebuilder.android.nativeui.ai.AiConnectionStatusCapsule
import com.gkdrulebuilder.android.nativeui.ai.summarizeAiProfileStore
import com.gkdrulebuilder.android.nativeui.design.GkdBrandMark
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdLeadingIconBadge
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentOption
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentedControl
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import com.gkdrulebuilder.android.nativeui.extras.ABOUT_APP_NAME
import com.gkdrulebuilder.android.nativeui.extras.ABOUT_DESCRIPTION
import com.gkdrulebuilder.android.nativeui.extras.ABOUT_LICENSE
import com.gkdrulebuilder.android.nativeui.extras.ABOUT_PACKAGE_ID
import com.gkdrulebuilder.android.nativeui.extras.Announcement
import com.gkdrulebuilder.android.nativeui.extras.AnnouncementService
import com.gkdrulebuilder.android.nativeui.extras.AnnouncementSheet
import com.gkdrulebuilder.android.nativeui.extras.AnnouncementStore
import com.gkdrulebuilder.android.nativeui.extras.DebugLogSheet
import com.gkdrulebuilder.android.nativeui.extras.GkdCapabilitiesSheet
import com.gkdrulebuilder.android.nativeui.extras.SupportAuthorDialog
import com.gkdrulebuilder.android.nativeui.extras.collectSavedApiKeys
import com.gkdrulebuilder.android.nativeui.extras.hasUnreadAnnouncement
import com.gkdrulebuilder.android.nativeui.feedback.FeedbackSheet
import com.gkdrulebuilder.android.nativeui.updater.NativeAppUpdater
import com.gkdrulebuilder.android.nativeui.updater.UpdateSheet
import com.gkdrulebuilder.android.runtime.UiRuntimeEngine
import com.gkdrulebuilder.android.runtime.UiRuntimeRouter
import kotlinx.coroutines.launch

private enum class SettingsSubSheet {
    NONE,
    AI_CONFIG,
    CAPABILITIES,
    DEBUG_LOG,
    UPDATE,
    FEEDBACK,
}

private fun openExternalLinkSafely(context: Context, url: String): Boolean = try {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    true
} catch (_: Exception) {
    false
}

@Composable
fun SettingsScreen(
    controller: StudioAppController,
    onSwitchToWebView: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val connectionState = controller.connectionState
    val themeState = controller.themeState
    val appearance = controller.appearance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sharedPrefs = remember(context) {
        context.getSharedPreferences(ThemeBridgeHelper.PREF_FILE_NAME, Context.MODE_PRIVATE)
    }
    val aiProfileStore = remember(sharedPrefs) { AiProfileStore(sharedPrefs) }
    val announcementStore = remember(sharedPrefs) { AnnouncementStore(sharedPrefs) }
    val announcementService = remember(announcementStore) { AnnouncementService(announcementStore) }

    var aiStoreState by remember { mutableStateOf(aiProfileStore.loadStore()) }
    var aiConnectionStatus by remember { mutableStateOf(aiProfileStore.loadConnectionStatus()) }
    var activeSheet by remember { mutableStateOf(SettingsSubSheet.NONE) }
    var preferredEngine by remember(context) {
        mutableStateOf(UiRuntimeRouter.getPreferredEngine(context))
    }
    var announcement by remember { mutableStateOf<Announcement?>(announcementStore.getCachedAnnouncement()) }
    var lastReadAnnouncementId by remember { mutableStateOf(announcementStore.getStoredLastReadId()) }
    var checkingAnnouncement by remember { mutableStateOf(false) }
    var announcementOpen by remember { mutableStateOf(false) }
    var supportOpen by remember { mutableStateOf(false) }

    val installedVersionName = remember(context) {
        runCatching { NativeAppUpdater.getInstalledVersion(context).versionName }.getOrDefault("")
    }
    val hasUnreadNotice = hasUnreadAnnouncement(announcement, lastReadAnnouncementId)

    LaunchedEffect(announcementService) {
        val fetched = announcementService.fetchAnnouncement()
        if (fetched != null) {
            announcement = fetched
        }
    }

    val connectedInfo = connectionState as? StudioConnectionState.Connected
    val connectedGkdVersion = connectedInfo?.serverInfo?.gkdAppInfo?.versionName.orEmpty()
    val connectedGkdChannel = connectedInfo?.serverInfo?.gkdAppInfo?.id.orEmpty()

    val presetMeta = GKD_THEME_PRESETS.firstOrNull { it.id == appearance.preset }
        ?: GKD_THEME_PRESETS.first()
    val resolvedModeLabel = if (themeState.resolvedDark) "深色" else "浅色"
    val colorModeLabel = when {
        appearance.preset == ThemeBridgeHelper.PRESET_CYBERPUNK -> "锁定深色"
        appearance.colorMode == ThemeBridgeHelper.MODE_SYSTEM -> "跟随系统（$resolvedModeLabel）"
        else -> resolvedModeLabel
    }

    val aiSummary = summarizeAiProfileStore(aiStoreState)
    val aiSubtitle = if (aiSummary.profileCount > 0) {
        val modelPart = if (aiSummary.model.isNotBlank()) " / ${aiSummary.model}" else ""
        "当前配置：${aiSummary.activeName}$modelPart（共 ${aiSummary.profileCount} 个）"
    } else {
        "共 ${aiSummary.profileCount} 个模型配置"
    }

    val connectionSubtitle = if (connectedInfo != null) {
        buildString {
            append(connectedInfo.origin)
            if (connectedGkdVersion.isNotBlank()) {
                append(" · 官方 GKD $connectedGkdVersion")
            }
        }
    } else {
        val lastUrl = controller.homeState.deviceUrlInput.trim().ifEmpty { DEFAULT_DEVICE_ADDRESS }
        "上次地址：$lastUrl"
    }

    val noticeSubtitle = when {
        checkingAnnouncement -> "正在拉取最新公告…"
        announcement?.enabled == true && !announcement?.title.isNullOrBlank() -> announcement?.title.orEmpty()
        else -> "查看近期更新说明与重要通知"
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsGroupLabel("外观与显示")
            GkdCard(padding = PaddingValues(0.dp)) {
                GkdSettingsRow(
                    icon = GkdLucideIcons.Palette,
                    title = "主题外观",
                    showArrow = true,
                    onClick = { controller.pushOverlay(StudioOverlay.AppearanceSheet) },
                    trailing = {
                        ThemeSwatchDot(color = Color(presetMeta.swatchArgb))
                        Text(
                            text = "${themePresetName(appearance.preset)} · $colorModeLabel",
                            color = tokens.text2,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                            textAlign = TextAlign.End,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 136.dp),
                        )
                    },
                )
                SettingsRowDivider()
                GkdSettingsRow(
                    icon = GkdLucideIcons.Type,
                    title = "界面字号",
                    trailing = {
                        GkdSegmentedControl(
                            options = listOf(
                                GkdSegmentOption(FONT_SCALE_STANDARD, "标准"),
                                GkdSegmentOption(FONT_SCALE_LARGE, "大号"),
                            ),
                            selected = appearance.fontScale,
                            onSelect = { controller.selectFontScale(it) },
                            compact = true,
                        )
                    },
                )
            }

            SettingsGroupLabel("AI 助手")
            GkdCard(padding = PaddingValues(0.dp)) {
                GkdSettingsRow(
                    icon = GkdLucideIcons.Bot,
                    title = "内置 AI 模型配置",
                    subtitle = aiSubtitle,
                    showArrow = true,
                    onClick = {
                        aiStoreState = aiProfileStore.loadStore()
                        aiConnectionStatus = aiProfileStore.loadConnectionStatus()
                        activeSheet = SettingsSubSheet.AI_CONFIG
                    },
                    trailing = {
                        AiConnectionStatusCapsule(status = aiConnectionStatus)
                    },
                )
            }

            SettingsGroupLabel("设备连接")
            GkdCard(padding = PaddingValues(0.dp)) {
                GkdSettingsRow(
                    icon = GkdLucideIcons.Smartphone,
                    title = "GKD HTTP 服务连接",
                    subtitle = connectionSubtitle,
                    showArrow = true,
                    onClick = { controller.openTab(MainTab.HOME) },
                    trailing = {
                        GkdStatusPill(
                            text = if (connectedInfo != null) "已连接" else "未连接",
                            tone = if (connectedInfo != null) GkdPillTone.SUCCESS else GkdPillTone.NEUTRAL,
                        )
                    },
                )
            }

            SettingsGroupLabel("运行模式")
            GkdCard(padding = PaddingValues(0.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        GkdLeadingIconBadge(icon = GkdLucideIcons.SlidersHorizontal)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "默认启动引擎",
                                color = tokens.text,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = tokens.fontFamily,
                            )
                            Text(
                                text = "含 30 秒双崩溃自动回落保护",
                                color = tokens.muted,
                                fontSize = 12.sp,
                                fontFamily = tokens.fontFamily,
                            )
                        }
                    }
                    GkdSegmentedControl(
                        options = listOf(
                            GkdSegmentOption(UiRuntimeEngine.WEBVIEW, "经典 WebView"),
                            GkdSegmentOption(UiRuntimeEngine.COMPOSE, "Compose 原生"),
                        ),
                        selected = preferredEngine,
                        onSelect = { engine ->
                            UiRuntimeRouter.setPreferredEngine(context, engine)
                            preferredEngine = engine
                            if (engine == UiRuntimeEngine.WEBVIEW) {
                                controller.showMessage("下次启动将默认进入经典 WebView 界面")
                            } else {
                                controller.showMessage(
                                    "下次启动将直接进入 Compose 原生工作台",
                                    StudioMessageTone.SUCCESS,
                                )
                            }
                        },
                        fillWidth = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                SettingsRowDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "双壳共享外观、设备地址、AI 配置、快照备注与测试状态。" +
                            "若原生壳在 30 秒内连续异常退出 2 次，会自动回落至经典界面。",
                        color = tokens.muted,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        fontFamily = tokens.fontFamily,
                    )
                    GkdTonalButton(
                        text = "立即切回经典 WebView 模式",
                        onClick = onSwitchToWebView,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            SettingsGroupLabel("帮助与反馈")
            GkdCard(padding = PaddingValues(0.dp)) {
                GkdSettingsRow(
                    icon = GkdLucideIcons.Shield,
                    title = "GKD 支持能力速查",
                    subtitle = "9 种动作、文本匹配形式与 14 个属性操作符",
                    showArrow = true,
                    onClick = { activeSheet = SettingsSubSheet.CAPABILITIES },
                )
                SettingsRowDivider()
                GkdSettingsRow(
                    icon = GkdLucideIcons.Megaphone,
                    title = "软件公告",
                    subtitle = noticeSubtitle,
                    showUnreadDot = hasUnreadNotice,
                    showArrow = true,
                    onClick = {
                        val current = announcement
                        if (current != null && current.enabled) {
                            announcementOpen = true
                        } else if (!checkingAnnouncement) {
                            checkingAnnouncement = true
                            scope.launch {
                                val fetched = announcementService.fetchAnnouncement()
                                checkingAnnouncement = false
                                if (fetched != null && fetched.enabled) {
                                    announcement = fetched
                                    announcementOpen = true
                                } else {
                                    controller.showMessage("当前暂无新公告")
                                }
                            }
                        }
                    },
                )
                SettingsRowDivider()
                GkdSettingsRow(
                    icon = GkdLucideIcons.ScrollText,
                    title = "调试日志",
                    subtitle = "查看并复制全局调试报告与 AI 请求日志",
                    showArrow = true,
                    onClick = { activeSheet = SettingsSubSheet.DEBUG_LOG },
                )
                SettingsRowDivider()
                GkdSettingsRow(
                    icon = GkdLucideIcons.Download,
                    title = "检查更新",
                    subtitle = if (installedVersionName.isNotBlank()) {
                        "当前版本 v${installedVersionName.removePrefix("v")} · 支持镜像回退与 SHA-256 校验"
                    } else {
                        "检测新版本并下载应用内安装包"
                    },
                    showArrow = true,
                    onClick = { activeSheet = SettingsSubSheet.UPDATE },
                )
                SettingsRowDivider()
                GkdSettingsRow(
                    icon = GkdLucideIcons.MessageSquareWarning,
                    title = "意见反馈",
                    subtitle = "上传隐私打码快照、规则文本与错误上下文",
                    showArrow = true,
                    onClick = { activeSheet = SettingsSubSheet.FEEDBACK },
                )
                SettingsRowDivider()
                GkdSettingsRow(
                    icon = GkdLucideIcons.Star,
                    title = "支持作者",
                    subtitle = "GitHub 仓库与开发者关注入口",
                    showArrow = true,
                    onClick = { supportOpen = true },
                )
            }

            SettingsGroupLabel("关于")
            GkdCard(padding = PaddingValues(0.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GkdBrandMark(size = 38.dp)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = ABOUT_APP_NAME,
                            color = tokens.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                        )
                        Text(
                            text = ABOUT_DESCRIPTION,
                            color = tokens.muted,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                    if (installedVersionName.isNotBlank()) {
                        GkdStatusPill(
                            text = "v${installedVersionName.trim().removePrefix("v")}",
                            tone = GkdPillTone.SUCCESS,
                        )
                    }
                }
                SettingsRowDivider()
                GkdSettingsRow(
                    title = "官方包名",
                    subtitle = "固定签名与官方应用内更新标识",
                    trailing = {
                        Text(
                            text = ABOUT_PACKAGE_ID,
                            color = tokens.text2,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 168.dp),
                        )
                    },
                )
                SettingsRowDivider()
                GkdSettingsRow(
                    title = "开源协议",
                    subtitle = "SATA（Star And Thank Author）开源协议",
                    trailing = {
                        GkdStatusPill(text = ABOUT_LICENSE, tone = GkdPillTone.NEUTRAL)
                    },
                )
            }
        }

        if (activeSheet == SettingsSubSheet.AI_CONFIG ||
            activeSheet == SettingsSubSheet.CAPABILITIES ||
            activeSheet == SettingsSubSheet.DEBUG_LOG
        ) {
            BackHandler { activeSheet = SettingsSubSheet.NONE }
        }

        when (activeSheet) {
            SettingsSubSheet.NONE -> Unit
            SettingsSubSheet.AI_CONFIG -> AiConfigSheet(
                store = aiProfileStore,
                initialStore = aiStoreState,
                initialStatus = aiConnectionStatus,
                onStoreChanged = { aiStoreState = it },
                onStatusChanged = { aiConnectionStatus = it },
                onClose = { activeSheet = SettingsSubSheet.NONE },
                modifier = Modifier.fillMaxSize(),
            )

            SettingsSubSheet.CAPABILITIES -> GkdCapabilitiesSheet(
                onClose = { activeSheet = SettingsSubSheet.NONE },
                modifier = Modifier.fillMaxSize(),
            )

            SettingsSubSheet.DEBUG_LOG -> DebugLogSheet(
                onClose = { activeSheet = SettingsSubSheet.NONE },
                onMessage = { controller.showMessage(it) },
                modifier = Modifier.fillMaxSize(),
            )

            SettingsSubSheet.UPDATE -> UpdateSheet(
                onClose = { activeSheet = SettingsSubSheet.NONE },
                modifier = Modifier.fillMaxSize(),
            )

            SettingsSubSheet.FEEDBACK -> FeedbackSheet(
                onClose = { activeSheet = SettingsSubSheet.NONE },
                gkdVersion = connectedGkdVersion,
                gkdChannel = connectedGkdChannel,
                secrets = remember(aiStoreState) { collectSavedApiKeys(sharedPrefs) },
                modifier = Modifier.fillMaxSize(),
            )
        }

        val visibleAnnouncement = announcement
        if (announcementOpen && visibleAnnouncement != null && visibleAnnouncement.enabled) {
            AnnouncementSheet(
                announcement = visibleAnnouncement,
                onClose = { announcementOpen = false },
                onMarkRead = { item ->
                    announcementStore.setStoredLastReadId(item.id)
                    lastReadAnnouncementId = item.id
                },
                onOpenUpdate = { item ->
                    announcementStore.setStoredLastReadId(item.id)
                    lastReadAnnouncementId = item.id
                    announcementOpen = false
                    activeSheet = SettingsSubSheet.UPDATE
                },
                onOpenLink = { url ->
                    if (!openExternalLinkSafely(context, url)) {
                        controller.showMessage("无法打开链接：$url", StudioMessageTone.ERROR)
                    }
                },
            )
        }

        if (supportOpen) {
            SupportAuthorDialog(
                onClose = { supportOpen = false },
                onMessage = { controller.showMessage(it) },
            )
        }
    }
}

@Composable
private fun SettingsGroupLabel(text: String) {
    val tokens = GkdTheme.tokens
    Text(
        text = text,
        color = tokens.primary,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = tokens.fontFamily,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

@Composable
private fun SettingsRowDivider() {
    HorizontalDivider(
        thickness = 1.dp,
        color = GkdTheme.tokens.border.copy(alpha = 0.72f),
    )
}

@Composable
private fun ThemeSwatchDot(color: Color) {
    val tokens = GkdTheme.tokens
    val shape = if (tokens.isCyberpunk) RoundedCornerShape(2.dp) else CircleShape
    Box(
        modifier = Modifier
            .size(12.dp)
            .clip(shape)
            .background(color)
            .border(1.5.dp, tokens.borderStrong, shape),
    )
}

@Composable
private fun GkdSettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    showUnreadDot: Boolean = false,
    showArrow: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val tokens = GkdTheme.tokens
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) {
            GkdLeadingIconBadge(
                icon = icon,
                size = 34.dp,
                iconSize = 17.dp,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = tokens.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = tokens.fontFamily,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null || showUnreadDot || showArrow) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (trailing != null) {
                    trailing()
                }
                if (showUnreadDot) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(tokens.danger),
                    )
                }
                if (showArrow) {
                    Icon(
                        imageVector = GkdLucideIcons.ChevronRight,
                        contentDescription = null,
                        tint = tokens.muted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun StudioOverlayHost(controller: StudioAppController) {
    val overlay = controller.navigation.overlayStack.lastOrNull() ?: return
    if (overlay == StudioOverlay.AppearanceSheet) {
        AppearanceBottomSheet(
            controller = controller,
            onDismiss = { controller.popOverlay() },
        )
        return
    }
    Dialog(onDismissRequest = { controller.popOverlay() }) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = overlayTitle(overlay),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "该浮层将在后续波次接入完整交互；当前可按返回键或点击关闭退出。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { controller.popOverlay() }) { Text("关闭") }
                }
            }
        }
    }
}

private fun overlayTitle(overlay: StudioOverlay): String = when (overlay) {
    StudioOverlay.AppearanceSheet -> "主题外观"
    StudioOverlay.SheetSelect -> "请选择"
    StudioOverlay.DeleteConfirm -> "删除确认"
    StudioOverlay.CandidateDrawer -> "全部候选"
    StudioOverlay.AiConfigSheet -> "内置 AI 模型配置"
    StudioOverlay.AnnouncementSheet -> "软件公告"
    StudioOverlay.LogSheet -> "调试日志"
    StudioOverlay.UpdateSheet -> "检查更新"
    StudioOverlay.FeedbackSheet -> "意见反馈"
    StudioOverlay.SupportSheet -> "支持作者"
    StudioOverlay.SnapshotRenameDialog -> "快照备注"
}
