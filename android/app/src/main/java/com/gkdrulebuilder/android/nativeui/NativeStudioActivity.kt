package com.gkdrulebuilder.android.nativeui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gkdrulebuilder.android.FeedbackDiagnostics
import com.gkdrulebuilder.android.MainActivity
import com.gkdrulebuilder.android.ThemeBridgeHelper
import com.gkdrulebuilder.android.nativeui.design.GkdBottomNavBar
import com.gkdrulebuilder.android.nativeui.design.GkdCyberScanlineOverlay
import com.gkdrulebuilder.android.nativeui.design.GkdFloatingToast
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdNavTabItem
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTopAppBar
import com.gkdrulebuilder.android.nativeui.extras.Announcement
import com.gkdrulebuilder.android.nativeui.extras.AnnouncementService
import com.gkdrulebuilder.android.nativeui.extras.AnnouncementSheet
import com.gkdrulebuilder.android.nativeui.extras.AnnouncementStore
import com.gkdrulebuilder.android.nativeui.extras.hasUnreadAnnouncement
import com.gkdrulebuilder.android.nativeui.extras.shouldShowAnnouncement
import com.gkdrulebuilder.android.nativeui.library.LibraryAppDetailScreen
import com.gkdrulebuilder.android.nativeui.library.LibraryController
import com.gkdrulebuilder.android.nativeui.library.LibraryScreen
import com.gkdrulebuilder.android.nativeui.updater.UpdateSheet
import com.gkdrulebuilder.android.nativeui.workspace.WorkspaceScreen
import com.gkdrulebuilder.android.runtime.StartupCrashFuse
import com.gkdrulebuilder.android.runtime.UiRuntimeEngine
import com.gkdrulebuilder.android.runtime.UiRuntimeRouter
import kotlinx.coroutines.launch

/**
 * Wave 0/1 Compose 原生主壳。
 * 与默认启动的 WebView 壳 [com.gkdrulebuilder.android.MainActivity] 双 Activity 并行共存：
 * 从 WebView 设置页「Compose 原生工作台（实验）」进入，关闭本 Activity 即回到经典界面。
 */
class NativeStudioActivity : ComponentActivity() {
    private lateinit var controller: StudioAppController
    private lateinit var libraryController: LibraryController
    private val mainHandler = Handler(Looper.getMainLooper())
    private var startupTripped = false
    private val markHealthyRunnable = Runnable {
        if (!isFinishing && !isDestroyed && !startupTripped) {
            UiRuntimeRouter.markComposeHealthy(this)
        }
    }

    private fun isSystemDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FeedbackDiagnostics.install(this)

        val startup = UiRuntimeRouter.beginComposeStart(this)
        if (startup.tripped) {
            startupTripped = true
            launchClassicWebView()
            return
        }

        actionBar?.hide()
        enableEdgeToEdge()
        controller = StudioAppController(applicationContext, isSystemDark())
        libraryController = LibraryController(applicationContext, controller)
        setContent {
            GkdStudioTheme(themeState = controller.themeState) {
                StudioRoot(
                    controller = controller,
                    libraryController = libraryController,
                    onSwitchToWebView = { switchToClassicWebView() },
                )
            }
        }
        mainHandler.postDelayed(markHealthyRunnable, StartupCrashFuse.HEALTHY_STABLE_MS)
    }

    private fun switchToClassicWebView() {
        if (isFinishing || isDestroyed) return
        UiRuntimeRouter.setPreferredEngine(this, UiRuntimeEngine.WEBVIEW)
        UiRuntimeRouter.markComposeHealthy(this)
        launchClassicWebView()
    }

    private fun launchClassicWebView() {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(UiRuntimeRouter.EXTRA_FORCE_WEBVIEW, true)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        try {
            startActivity(intent)
        } catch (cause: Throwable) {
            Toast.makeText(this, "无法打开经典 WebView 模式", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (::controller.isInitialized) {
            controller.onResumeSync()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::controller.isInitialized) {
            controller.onSystemDarkModeChanged(isSystemDark())
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(markHealthyRunnable)
        if (!startupTripped && (isFinishing || isChangingConfigurations)) {
            // 正常退出或配置重建不是启动崩溃，主动清掉启动中标记避免误熔断。
            UiRuntimeRouter.markComposeHealthy(this)
        }
        if (::libraryController.isInitialized) {
            libraryController.close()
        }
        if (::controller.isInitialized) {
            controller.close()
        }
        super.onDestroy()
    }
}

@Composable
private fun StudioRoot(
    controller: StudioAppController,
    libraryController: LibraryController,
    onSwitchToWebView: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navigation = controller.navigation
    val route = navigation.route
    val shouldInterceptBack = reduceBackPress(navigation) != BackDecision.HandToSystem
    val announcementStore = remember(context) {
        AnnouncementStore(
            context.getSharedPreferences(ThemeBridgeHelper.PREF_FILE_NAME, Context.MODE_PRIVATE),
        )
    }
    val announcementService = remember(announcementStore) { AnnouncementService(announcementStore) }
    var announcement by remember { mutableStateOf<Announcement?>(announcementStore.getCachedAnnouncement()) }
    var lastReadAnnouncementId by remember { mutableStateOf(announcementStore.getStoredLastReadId()) }
    var announcementOpen by remember { mutableStateOf(false) }
    var announcementChecking by remember { mutableStateOf(false) }
    var updateOpen by remember { mutableStateOf(false) }
    val hasUnreadNotice = hasUnreadAnnouncement(announcement, lastReadAnnouncementId)

    LaunchedEffect(announcementService) {
        val fetched = announcementService.fetchAnnouncement()
        if (fetched != null) {
            announcement = fetched
            if (shouldShowAnnouncement(fetched, announcementStore.getStoredLastReadId())) {
                announcementOpen = true
            }
        }
    }

    fun openAnnouncement() {
        val current = announcement
        if (current != null && current.enabled) {
            announcementOpen = true
            return
        }
        if (announcementChecking) return
        announcementChecking = true
        scope.launch {
            val fetched = announcementService.fetchAnnouncement()
            announcementChecking = false
            if (fetched != null && fetched.enabled) {
                announcement = fetched
                announcementOpen = true
            } else {
                controller.showMessage("当前暂无新公告")
            }
        }
    }

    BackHandler(enabled = shouldInterceptBack) {
        if (route is StudioRoute.LibraryDetail) {
            libraryController.handleBackPress()
        } else {
            controller.handleBackPress()
        }
    }

    val selectionBarVisible = route is StudioRoute.MainShell &&
        route.tab == MainTab.HOME &&
        navigation.selectedSnapshotIds.isNotEmpty()
    val toastBottomPadding: Dp = when {
        controller.redactSnapshotId != null -> 96.dp
        route is StudioRoute.Workspace -> 20.dp
        selectionBarVisible -> 168.dp
        else -> 82.dp
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GkdTheme.tokens.bg),
    ) {
        if (route is StudioRoute.Workspace) {
            WorkspaceScreen(
                controller = controller,
                snapshotIds = route.snapshotIds,
                mode = route.mode,
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                if (route is StudioRoute.MainShell) {
                    val connectedInfo = controller.connectionState as? StudioConnectionState.Connected
                    val gkdVersion = connectedInfo?.serverInfo?.gkdAppInfo?.versionName
                    val topBarTitle = when (route.tab) {
                        MainTab.HOME -> "GKD Rule Studio"
                        MainTab.LIBRARY -> "订阅规则库"
                        MainTab.TESTS -> "测试管理"
                        MainTab.SETTINGS -> "设置"
                    }
                    GkdTopAppBar(
                        title = topBarTitle,
                        connected = connectedInfo != null,
                        statusText = if (connectedInfo != null) {
                            "GKD ${gkdVersion?.takeIf { it.isNotBlank() } ?: "已连接"}"
                        } else {
                            "未连接"
                        },
                        onStatusClick = {
                            controller.openTab(MainTab.HOME)
                            if (!controller.homeState.connectionEditorExpanded) {
                                controller.toggleConnectionEditor()
                            }
                        },
                        onAnnouncementClick = { openAnnouncement() },
                        hasUnreadAnnouncement = hasUnreadNotice,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .then(
                            if (route is StudioRoute.LibraryDetail) {
                                Modifier.statusBarsPadding()
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    when (route) {
                        is StudioRoute.MainShell -> when (route.tab) {
                            MainTab.HOME -> HomeScreen(
                                controller = controller,
                                modifier = Modifier.fillMaxSize(),
                            )

                            MainTab.LIBRARY -> LibraryScreen(
                                controller = libraryController,
                                modifier = Modifier.fillMaxSize(),
                            )

                            MainTab.TESTS -> TestsScreen(
                                controller = controller,
                                modifier = Modifier.fillMaxSize(),
                            )

                            MainTab.SETTINGS -> SettingsScreen(
                                controller = controller,
                                onSwitchToWebView = onSwitchToWebView,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        is StudioRoute.LibraryDetail -> LibraryAppDetailScreen(
                            controller = libraryController,
                            appId = route.appId,
                            modifier = Modifier.fillMaxSize(),
                        )

                        is StudioRoute.Workspace -> Unit
                    }
                }

                GkdBottomNavBar(
                    items = listOf(
                        GkdNavTabItem(
                            id = MainTab.HOME.name,
                            label = "快照",
                            icon = GkdLucideIcons.Camera,
                        ),
                        GkdNavTabItem(
                            id = MainTab.LIBRARY.name,
                            label = "规则库",
                            icon = GkdLucideIcons.BookOpen,
                        ),
                        GkdNavTabItem(
                            id = MainTab.TESTS.name,
                            label = "测试",
                            icon = GkdLucideIcons.ListChecks,
                            badgeCount = controller.activeTestingCount,
                        ),
                        GkdNavTabItem(
                            id = MainTab.SETTINGS.name,
                            label = "设置",
                            icon = GkdLucideIcons.Settings,
                        ),
                    ),
                    selectedId = when (route) {
                        is StudioRoute.MainShell -> route.tab.name
                        is StudioRoute.LibraryDetail -> MainTab.LIBRARY.name
                        is StudioRoute.Workspace -> ""
                    },
                    onSelect = { id ->
                        MainTab.entries.firstOrNull { it.name == id }?.let { controller.openTab(it) }
                    },
                )
            }
        }

        GkdCyberScanlineOverlay(modifier = Modifier.matchParentSize())

        StudioOverlayLayer(controller = controller)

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
                    updateOpen = true
                },
                onOpenLink = { url ->
                    runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                            addCategory(Intent.CATEGORY_BROWSABLE)
                            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    }.onFailure {
                        controller.showMessage("无法打开链接：$url", StudioMessageTone.ERROR)
                    }
                },
            )
        }

        if (updateOpen) {
            UpdateSheet(
                onClose = { updateOpen = false },
                modifier = Modifier.fillMaxSize(),
            )
        }

        StudioFloatingMessageHost(
            message = controller.floatingMessage,
            bottomPadding = toastBottomPadding,
            onDismiss = { controller.dismissMessage() },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
        )
    }
}

@Composable
private fun StudioOverlayLayer(controller: StudioAppController) {
    val topOverlay = controller.navigation.overlayStack.lastOrNull()
    when {
        topOverlay == StudioOverlay.SnapshotRenameDialog ->
            SnapshotRenameDialogOverlay(controller = controller)

        topOverlay == StudioOverlay.DeleteConfirm ->
            SnapshotDeleteConfirmDialogOverlay(controller = controller)

        topOverlay == StudioOverlay.SheetSelect && controller.redactSnapshotId != null ->
            ScreenshotRedactSheet(controller = controller)

        else -> StudioOverlayHost(controller = controller)
    }
}

@Composable
private fun StudioFloatingMessageHost(
    message: StudioFloatingMessage?,
    bottomPadding: Dp,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (message == null) return
    val tone = when (message.tone) {
        StudioMessageTone.INFO -> GkdPillTone.NEUTRAL
        StudioMessageTone.SUCCESS -> GkdPillTone.SUCCESS
        StudioMessageTone.ERROR -> GkdPillTone.DANGER
    }
    GkdFloatingToast(
        text = message.text,
        tone = tone,
        onDismiss = onDismiss,
        modifier = modifier.padding(bottom = bottomPadding),
    )
}
