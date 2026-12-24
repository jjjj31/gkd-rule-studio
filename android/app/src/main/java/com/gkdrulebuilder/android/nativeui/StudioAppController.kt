package com.gkdrulebuilder.android.nativeui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gkdrulebuilder.android.ThemeBridgeHelper
import com.gkdrulebuilder.android.device.AppendLocalRulesUniqueResult
import com.gkdrulebuilder.android.device.DEFAULT_DEVICE_ADDRESS
import com.gkdrulebuilder.android.device.DeviceServerInfo
import com.gkdrulebuilder.android.device.DeviceServiceError
import com.gkdrulebuilder.android.device.DeviceServiceErrorCode
import com.gkdrulebuilder.android.device.DeviceServiceErrors
import com.gkdrulebuilder.android.device.DeviceServiceException
import com.gkdrulebuilder.android.device.DeviceServiceHints
import com.gkdrulebuilder.android.device.DeviceSnapshotSummary
import com.gkdrulebuilder.android.device.GkdDeviceService
import com.gkdrulebuilder.android.device.LocalRulesAppDraft
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.flow.InlineRuleTestItem
import com.gkdrulebuilder.android.domain.flow.InlineRuleTestingState
import com.gkdrulebuilder.android.domain.flow.InlineTestStatus
import com.gkdrulebuilder.android.domain.flow.StartOfflineCandidateInput
import com.gkdrulebuilder.android.domain.flow.buildActiveTestSubscription
import com.gkdrulebuilder.android.domain.flow.buildSnapshotExport
import com.gkdrulebuilder.android.domain.flow.clearFinishedInlineTestItems as clearFinishedInlineTestItemsState
import com.gkdrulebuilder.android.domain.flow.deleteInlineTestItem
import com.gkdrulebuilder.android.domain.flow.endAllInlineTests as endAllInlineTestsState
import com.gkdrulebuilder.android.domain.flow.exportRawSubscriptionJson
import com.gkdrulebuilder.android.domain.flow.markInlineTestItemImported
import com.gkdrulebuilder.android.domain.flow.markInlineTestItemResult
import com.gkdrulebuilder.android.domain.flow.removeInlineTestItem
import com.gkdrulebuilder.android.domain.flow.restartInlineTestItem
import com.gkdrulebuilder.android.domain.flow.startOfflineCandidateTest as startOfflineCandidateTestState
import com.gkdrulebuilder.android.domain.flow.summarizeTestSubscription
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import com.gkdrulebuilder.android.nativeui.workspace.WorkspaceSnapshotMemory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.time.ZoneId

enum class StudioMessageTone {
    INFO,
    SUCCESS,
    ERROR,
}

data class StudioFloatingMessage(
    val id: Long,
    val text: String,
    val tone: StudioMessageTone = StudioMessageTone.INFO,
)

sealed interface StudioConnectionState {
    data object Disconnected : StudioConnectionState
    data class Connecting(val address: String) : StudioConnectionState
    data class Connected(
        val origin: String,
        val serverInfo: DeviceServerInfo,
    ) : StudioConnectionState

    data class Failed(
        val address: String,
        val error: DeviceServiceError,
    ) : StudioConnectionState
}

data class HomeUiState(
    val deviceUrlInput: String = DEFAULT_DEVICE_ADDRESS,
    val fieldError: String? = null,
    val fieldErrorHint: String? = null,
    val focusErrorTick: Int = 0,
    val connectionEditorExpanded: Boolean = false,
)

data class LoadedSnapshotBundle(
    val snapshot: NormalizedSnapshot,
    val screenshotBytes: ByteArray,
    val screenshotMimeType: String,
)

/**
 * 原生工作台的应用级单实例控制器（对应设计文档中的 AppController + HomeController）。
 * 对外只暴露不可变状态与命令方法；界面不直接触碰 SharedPreferences、GkdDeviceService 或协程。
 */
class StudioAppController(
    context: Context,
    initialSystemDark: Boolean,
) {
    private val appContext: Context = context.applicationContext ?: context
    private val prefs = appContext.getSharedPreferences(ThemeBridgeHelper.PREF_FILE_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val deviceService = GkdDeviceService()
    private val bundleCacheLock = Any()
    private val bundleCache = object : LinkedHashMap<Long, LoadedSnapshotBundle>(16, 0.75f, true) {}
    private var systemDark: Boolean = initialSystemDark

    private var connectJob: Job? = null
    private var refreshJob: Job? = null
    private var messageJob: Job? = null
    private var inlineSyncJob: Job? = null
    private var deleteJob: Job? = null
    private var redactJob: Job? = null
    private var connectAttempt: Int = 0
    private var inlineSyncPending: Boolean = false
    private var inlineSyncPendingMessage: String? = null
    private var redactToken: Int = 0
    private var messageSeq: Long = 0L
    private var deviceUrlTouched: Boolean = false

    private val initialAppearance = loadAppearanceStateFromPrefs(appContext)
    private val initialDeviceUrl = readInitialDeviceUrl()

    var appearance by mutableStateOf(initialAppearance)
        private set

    var themeState by mutableStateOf(
        resolveThemeStateFromPrefs(appContext, initialAppearance, systemDark),
    )
        private set

    var homeState by mutableStateOf(HomeUiState(deviceUrlInput = initialDeviceUrl))
        private set

    var connectionState by mutableStateOf<StudioConnectionState>(StudioConnectionState.Disconnected)
        private set

    var snapshots by mutableStateOf<List<DeviceSnapshotSummary>>(emptyList())
        private set

    var snapshotNames by mutableStateOf(readSnapshotNames())
        private set

    var isRefreshing by mutableStateOf(false)
        private set

    var floatingMessage by mutableStateOf<StudioFloatingMessage?>(null)
        private set

    var navigation by mutableStateOf(StudioNavigationState())
        private set

    var inlineTestingState by mutableStateOf(readInlineTestingState())
        private set

    var inlineSyncError by mutableStateOf<String?>(null)
        private set

    var importingItemIds by mutableStateOf<Set<String>>(emptySet())
        private set

    var isSyncingTests by mutableStateOf(false)
        private set

    var exportingSnapshotId by mutableStateOf<Long?>(null)
        private set

    var redactSnapshotId by mutableStateOf<Long?>(null)
        private set

    var redactBundle by mutableStateOf<LoadedSnapshotBundle?>(null)
        private set

    var isLoadingRedact by mutableStateOf(false)
        private set

    val activeTestingCount: Int
        get() = inlineTestingState.items.count { it.status == InlineTestStatus.TESTING }

    private fun readInlineTestingState(): InlineRuleTestingState =
        decodeInlineTestingState(prefs.getString(INLINE_TESTING_PREFS_KEY, null))

    private fun commitInlineTestingState(next: InlineRuleTestingState) {
        inlineTestingState = next
        prefs.edit()
            .putString(INLINE_TESTING_PREFS_KEY, encodeInlineTestingState(next))
            .apply()
    }

    private fun readInitialDeviceUrl(): String {
        val saved = prefs.getString(GkdThemePrefs.KEY_DEVICE_URL, null)?.trim().orEmpty()
        return saved.ifEmpty { DEFAULT_DEVICE_ADDRESS }
    }

    private fun readSnapshotNames(): Map<Long, String> {
        val raw = prefs.getString(GkdThemePrefs.KEY_SNAPSHOT_NAMES, null)?.trim().orEmpty()
        if (raw.isEmpty()) return emptyMap()
        return try {
            val obj = json.parseToJsonElement(raw) as? JsonObject ?: return emptyMap()
            obj.entries.mapNotNull { (key, value) ->
                val id = key.trim().toLongOrNull() ?: return@mapNotNull null
                val name = (value as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.content
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                if (name == null) null else id to name
            }.toMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun persistSnapshotNames(names: Map<Long, String>) {
        val payload = buildJsonObject {
            names.toSortedMap().forEach { (id, name) ->
                put(id.toString(), name)
            }
        }
        prefs.edit()
            .putString(GkdThemePrefs.KEY_SNAPSHOT_NAMES, payload.toString())
            .apply()
    }

    /** Activity onResume 时从 WebView 镜像键刷新外观、快照备注、内联测试与设备地址。 */
    fun onResumeSync() {
        val loadedAppearance = loadAppearanceStateFromPrefs(appContext)
        appearance = loadedAppearance
        themeState = resolveThemeStateFromPrefs(appContext, loadedAppearance, systemDark)
        snapshotNames = readSnapshotNames()
        inlineTestingState = readInlineTestingState()
        if (!deviceUrlTouched && connectionState !is StudioConnectionState.Connected) {
            val nextUrl = readInitialDeviceUrl()
            if (nextUrl != homeState.deviceUrlInput) {
                homeState = homeState.copy(deviceUrlInput = nextUrl)
            }
        }
    }

    fun onSystemDarkModeChanged(isDark: Boolean) {
        systemDark = isDark
        themeState = resolveThemeStateFromPrefs(appContext, appearance, systemDark)
    }

    fun selectPreset(preset: String) {
        val next = appearance.withPreset(preset)
        if (next == appearance) return
        applyAppearance(next)
        showMessage("已切换主题：${themePresetName(next.preset)}")
    }

    fun selectColorMode(mode: String) {
        if (appearance.preset == ThemeBridgeHelper.PRESET_CYBERPUNK) {
            showMessage("经典赛博预设固定为深色")
            return
        }
        val next = appearance.withColorMode(mode)
        if (next == appearance) return
        applyAppearance(next)
    }

    fun selectFontScale(fontScale: String) {
        val next = appearance.withFontScale(fontScale)
        if (next == appearance) return
        applyAppearance(next)
    }

    private fun applyAppearance(next: GkdAppearanceState) {
        appearance = next
        themeState = saveAppearanceToPrefs(appContext, next, systemDark)
    }

    fun updateDeviceUrlInput(value: String) {
        deviceUrlTouched = true
        val nextConnection = if (connectionState is StudioConnectionState.Failed) {
            StudioConnectionState.Disconnected
        } else {
            connectionState
        }
        connectionState = nextConnection
        homeState = homeState.copy(
            deviceUrlInput = value,
            fieldError = null,
            fieldErrorHint = null,
        )
    }

    fun toggleConnectionEditor() {
        homeState = homeState.copy(connectionEditorExpanded = !homeState.connectionEditorExpanded)
    }

    fun connect() {
        val trimmed = homeState.deviceUrlInput.trim()
        if (trimmed.isEmpty()) {
            val error = DeviceServiceErrors.invalidAddress().error
            homeState = homeState.copy(
                fieldError = error.message,
                fieldErrorHint = error.hint,
                focusErrorTick = homeState.focusErrorTick + 1,
            )
            return
        }

        connectJob?.cancel()
        val attempt = ++connectAttempt
        homeState = homeState.copy(fieldError = null, fieldErrorHint = null)
        connectionState = StudioConnectionState.Connecting(trimmed)

        connectJob = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    deviceService.cancelActiveRequest()
                    val info = deviceService.connect(trimmed)
                    val list = deviceService.getSnapshots()
                    info to list
                }
                if (attempt != connectAttempt) return@launch
                val info = result.first
                val list = result.second
                val origin = deviceService.origin ?: trimmed
                connectionState = StudioConnectionState.Connected(origin, info)
                snapshots = list
                navigation = navigation.copy(selectedSnapshotIds = emptySet())
                homeState = homeState.copy(
                    deviceUrlInput = origin,
                    connectionEditorExpanded = false,
                )
                deviceUrlTouched = false
                persistDeviceUrl(origin)
                val version = info.gkdAppInfo.versionName
                showMessage(
                    if (version.isNullOrBlank()) "已连接 GKD" else "已连接 GKD $version",
                    StudioMessageTone.SUCCESS,
                )
                if (
                    inlineTestingState.items.any { it.status == InlineTestStatus.TESTING } ||
                    inlineSyncError != null
                ) {
                    requestInlineSync("当前测试集合已同步到 GKD 测试")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                if (attempt != connectAttempt) return@launch
                connectionState = StudioConnectionState.Failed(trimmed, e.error)
                snapshots = emptyList()
                navigation = navigation.copy(selectedSnapshotIds = emptySet())
                homeState = homeState.copy(focusErrorTick = homeState.focusErrorTick + 1)
                showMessage("连接失败：${e.error.message}", StudioMessageTone.ERROR)
            } catch (e: Throwable) {
                if (attempt != connectAttempt) return@launch
                val error = DeviceServiceError(
                    code = DeviceServiceErrorCode.UNREACHABLE_OR_NO_ROUTE,
                    message = e.message?.takeIf { it.isNotBlank() } ?: "连接失败",
                    hint = DeviceServiceHints.UNREACHABLE_OR_NO_ROUTE,
                    retryable = true,
                    targetOrigin = trimmed,
                )
                connectionState = StudioConnectionState.Failed(trimmed, error)
                snapshots = emptyList()
                navigation = navigation.copy(selectedSnapshotIds = emptySet())
                homeState = homeState.copy(focusErrorTick = homeState.focusErrorTick + 1)
                showMessage("连接失败：${error.message}", StudioMessageTone.ERROR)
            }
        }
    }

    private fun persistDeviceUrl(url: String) {
        prefs.edit().putString(GkdThemePrefs.KEY_DEVICE_URL, url).apply()
    }

    fun disconnect() {
        connectAttempt += 1
        connectJob?.cancel()
        refreshJob?.cancel()
        isRefreshing = false
        scope.launch(Dispatchers.IO) {
            runCatching { deviceService.cancelActiveRequest() }
        }
        connectionState = StudioConnectionState.Disconnected
        snapshots = emptyList()
        navigation = navigation.copy(selectedSnapshotIds = emptySet())
        homeState = homeState.copy(connectionEditorExpanded = false)
        showMessage("已断开 GKD 连接")
    }

    fun refreshSnapshots() {
        if (connectionState !is StudioConnectionState.Connected) {
            showMessage("请先连接 GKD")
            return
        }
        if (isRefreshing) return
        refreshJob?.cancel()
        isRefreshing = true
        refreshJob = scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { deviceService.getSnapshots() }
                snapshots = list
                val existingIds = list.map { it.id }.toSet()
                navigation = navigation.copy(
                    selectedSnapshotIds = navigation.selectedSnapshotIds.intersect(existingIds),
                )
                showMessage("已刷新，共 ${list.size} 条快照", StudioMessageTone.SUCCESS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                showMessage("刷新失败：${e.error.message}", StudioMessageTone.ERROR)
            } catch (e: Throwable) {
                showMessage("刷新失败：${e.message ?: "未知错误"}", StudioMessageTone.ERROR)
            } finally {
                isRefreshing = false
            }
        }
    }

    fun toggleSnapshotSelection(id: Long) {
        navigation = navigation.toggleSnapshotSelection(id)
    }

    fun clearSnapshotSelection() {
        navigation = navigation.copy(selectedSnapshotIds = emptySet())
    }

    fun openSelectedSnapshots() {
        val orderedIds = snapshots.map { it.id }.filter { it in navigation.selectedSnapshotIds }
        if (orderedIds.isEmpty()) {
            showMessage("请先勾选至少一条快照")
            return
        }
        val mode = if (orderedIds.size == 1) WorkspaceMode.SINGLE else WorkspaceMode.FLOW
        navigation = navigation.openWorkspace(orderedIds, mode)
    }

    fun openRenameSnapshotDialog() {
        val targetId = navigation.selectedSnapshotIds.singleOrNull()
        if (targetId == null) {
            showMessage("重命名一次只能选 1 条快照")
            return
        }
        navigation = navigation.pushOverlay(StudioOverlay.SnapshotRenameDialog)
    }

    fun openDeleteConfirmDialog() {
        if (navigation.selectedSnapshotIds.isEmpty()) {
            showMessage("请先勾选至少一条快照")
            return
        }
        if (connectionState !is StudioConnectionState.Connected) {
            showMessage("请先连接 GKD")
            return
        }
        navigation = navigation.pushOverlay(StudioOverlay.DeleteConfirm)
    }

    fun renameSnapshot(snapshotId: Long, newName: String) {
        val trimmed = newName.trim()
        val next = applySnapshotRename(snapshotNames, snapshotId, trimmed)
        snapshotNames = next
        persistSnapshotNames(next)
        showMessage(
            if (trimmed.isEmpty()) "已恢复默认名称" else "已命名为「$trimmed」",
            StudioMessageTone.SUCCESS,
        )
    }

    fun deleteSelectedSnapshots(snapshotIds: Set<Long>) {
        if (snapshotIds.isEmpty()) return
        if (navigation.deletingSnapshots) return
        if (connectionState !is StudioConnectionState.Connected) {
            showMessage("请先连接 GKD", StudioMessageTone.ERROR)
            return
        }
        val orderedIds = snapshots.map { it.id }.filter { it in snapshotIds } +
            snapshotIds.filter { id -> snapshots.none { it.id == id } }
        navigation = navigation.withDeleting(true)
        deleteJob = scope.launch {
            val deletedIds = mutableListOf<Long>()
            val failures = mutableListOf<String>()
            try {
                withContext(Dispatchers.IO) {
                    for (id in orderedIds) {
                        try {
                            deviceService.deleteSnapshot(id)
                            deletedIds.add(id)
                        } catch (e: DeviceServiceException) {
                            failures.add("${snapshotFailureLabel(id)}：${e.error.message}")
                        } catch (e: Throwable) {
                            val detail = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                            failures.add("${snapshotFailureLabel(id)}：$detail")
                        }
                    }
                }
                val deletedSet = deletedIds.toSet()
                var refreshed: List<DeviceSnapshotSummary>? = null
                if (deletedIds.isNotEmpty()) {
                    refreshed = try {
                        withContext(Dispatchers.IO) { deviceService.getSnapshots() }
                    } catch (_: Throwable) {
                        null
                    }
                }
                val nextSnapshots = refreshed ?: snapshots.filter { it.id !in deletedSet }
                snapshots = nextSnapshots
                if (deletedIds.isNotEmpty()) {
                    synchronized(bundleCacheLock) {
                        deletedIds.forEach { bundleCache.remove(it) }
                    }
                    val nextNames = removeSnapshotNames(snapshotNames, deletedSet)
                    snapshotNames = nextNames
                    persistSnapshotNames(nextNames)
                }
                val existingIds = nextSnapshots.map { it.id }.toSet()
                val nextSelection = if (refreshed != null) {
                    navigation.selectedSnapshotIds.intersect(existingIds) - deletedSet
                } else {
                    navigation.selectedSnapshotIds - deletedSet
                }
                navigation = navigation.copy(
                    selectedSnapshotIds = nextSelection,
                    deletingSnapshots = false,
                ).let { state ->
                    if (state.overlayStack.lastOrNull() == StudioOverlay.DeleteConfirm) {
                        state.popOverlay()
                    } else {
                        state
                    }
                }
                if (failures.isNotEmpty()) {
                    val detail = if (failures.size > 3) {
                        failures.take(3).joinToString("；") +
                            "；另有 ${failures.size - 3} 条未列出（共失败 ${failures.size} 条）"
                    } else {
                        failures.joinToString("；")
                    }
                    showMessage(
                        "已删除 ${deletedIds.size} 条，失败 ${failures.size} 条：$detail",
                        StudioMessageTone.ERROR,
                    )
                } else {
                    showMessage(
                        "已从 GKD 删除 ${deletedIds.size} 条快照",
                        StudioMessageTone.SUCCESS,
                    )
                }
            } catch (cancelled: CancellationException) {
                navigation = navigation.withDeleting(false)
                throw cancelled
            } finally {
                if (navigation.deletingSnapshots) {
                    navigation = navigation.withDeleting(false)
                }
            }
        }
    }

    fun exportSnapshotToDownloads(snapshotId: Long) {
        if (exportingSnapshotId != null) {
            showMessage("正在导出，请稍候")
            return
        }
        if (connectionState !is StudioConnectionState.Connected) {
            showMessage("请先连接 GKD", StudioMessageTone.ERROR)
            return
        }
        exportingSnapshotId = snapshotId
        scope.launch {
            try {
                val bundle = loadSnapshotBundle(snapshotId)
                val files = buildSnapshotExport(
                    snapshot = bundle.snapshot,
                    nowMs = System.currentTimeMillis(),
                    customName = snapshotNames[snapshotId],
                    screenshotType = bundle.screenshotMimeType,
                    zoneId = ZoneId.systemDefault(),
                )
                val screenshotMimeType = if (bundle.screenshotMimeType == "image/webp") {
                    "image/webp"
                } else {
                    "image/png"
                }
                withContext(Dispatchers.IO) {
                    saveBytesToDownloads(
                        fileName = files.markdownName,
                        mimeType = "text/markdown",
                        bytes = files.markdownContent.toByteArray(Charsets.UTF_8),
                    )
                    saveBytesToDownloads(
                        fileName = files.screenshotName,
                        mimeType = screenshotMimeType,
                        bytes = bundle.screenshotBytes,
                    )
                }
                showMessage(
                    "已导出到 ${downloadDirectoryLabel()}：${files.markdownName} + ${files.screenshotName}",
                    StudioMessageTone.SUCCESS,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                showMessage(
                    "导出失败：${e.error.message}。修正指引：${e.error.hint}",
                    StudioMessageTone.ERROR,
                )
            } catch (e: Throwable) {
                showMessage(
                    "导出失败：${e.message?.takeIf { it.isNotBlank() } ?: "未知错误"}",
                    StudioMessageTone.ERROR,
                )
            } finally {
                exportingSnapshotId = null
            }
        }
    }

    fun openRedactSnapshot(snapshotId: Long) {
        if (connectionState !is StudioConnectionState.Connected) {
            showMessage("请先连接 GKD", StudioMessageTone.ERROR)
            return
        }
        if (redactSnapshotId != null) return
        redactJob?.cancel()
        val token = ++redactToken
        redactSnapshotId = snapshotId
        redactBundle = null
        isLoadingRedact = true
        navigation = navigation.pushOverlay(StudioOverlay.SheetSelect)
        redactJob = scope.launch {
            try {
                val bundle = loadSnapshotBundle(snapshotId)
                if (token != redactToken) return@launch
                redactBundle = bundle
                isLoadingRedact = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                if (token != redactToken) return@launch
                closeRedactInternal()
                navigation = navigation.popOverlayIfTop(StudioOverlay.SheetSelect)
                showMessage(
                    "读取快照失败：${e.error.message}。修正指引：${e.error.hint}",
                    StudioMessageTone.ERROR,
                )
            } catch (e: Throwable) {
                if (token != redactToken) return@launch
                closeRedactInternal()
                navigation = navigation.popOverlayIfTop(StudioOverlay.SheetSelect)
                showMessage(
                    "读取快照失败：${e.message?.takeIf { it.isNotBlank() } ?: "未知错误"}",
                    StudioMessageTone.ERROR,
                )
            }
        }
    }

    fun closeRedactSnapshot() {
        closeRedactInternal()
        navigation = navigation.popOverlayIfTop(StudioOverlay.SheetSelect)
    }

    fun exportRedactedPngToDownloads(snapshotId: Long, pngBytes: ByteArray) {
        if (pngBytes.isEmpty()) {
            showMessage("导出失败：PNG 数据为空", StudioMessageTone.ERROR)
            return
        }
        val fileName = "snapshot-$snapshotId-redacted.png"
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    saveBytesToDownloads(
                        fileName = fileName,
                        mimeType = "image/png",
                        bytes = pngBytes,
                    )
                }
                showMessage(
                    "已导出打码截图到 ${downloadDirectoryLabel()}：$fileName",
                    StudioMessageTone.SUCCESS,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                showMessage(
                    "导出失败：${e.message?.takeIf { it.isNotBlank() } ?: "未知错误"}",
                    StudioMessageTone.ERROR,
                )
            }
        }
    }

    private fun closeRedactInternal() {
        redactToken += 1
        redactJob?.cancel()
        redactJob = null
        redactSnapshotId = null
        redactBundle = null
        isLoadingRedact = false
    }

    private fun snapshotFailureLabel(snapshotId: Long): String {
        snapshotNames[snapshotId]?.let { return it }
        val summary = snapshots.firstOrNull { it.id == snapshotId }
        return summary?.let { "${snapshotAppName(it)}（#$snapshotId）" } ?: "快照 #$snapshotId"
    }

    private fun saveBytesToDownloads(
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
    ): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/GKD Rule Studio",
                )
            }
            val resolver = appContext.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建下载文件")
            try {
                val output = resolver.openOutputStream(uri)
                    ?: throw IllegalStateException("无法打开输出流")
                output.use {
                    it.write(bytes)
                    it.flush()
                }
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return "Download/GKD Rule Studio/$fileName"
        }
        val dir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
        val target = File(dir, fileName)
        FileOutputStream(target).use {
            it.write(bytes)
            it.flush()
        }
        return target.absolutePath
    }

    private fun downloadDirectoryLabel(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Download/GKD Rule Studio"
        } else {
            (appContext.getExternalFilesDir(null) ?: appContext.filesDir).absolutePath
        }

    /**
     * 拉取并规范化单条快照：JSON 与截图并发请求，命中内存 LRU 时不再走网络。
     * 缓存按访问顺序保留最近 [MAX_CACHED_SNAPSHOT_BUNDLES] 张，供工作区左右切换与从首页重进时毫秒级恢复。
     */
    suspend fun loadSnapshotBundle(snapshotId: Long): LoadedSnapshotBundle {
        synchronized(bundleCacheLock) {
            bundleCache[snapshotId]?.let { return it }
        }
        val sourceName = snapshotNames[snapshotId]?.takeIf { it.isNotBlank() } ?: "快照 #$snapshotId"
        val bundle = withContext(Dispatchers.IO) {
            coroutineScope {
                val snapshotJsonDeferred = async { deviceService.getSnapshotJson(snapshotId) }
                val screenshotDeferred = async { deviceService.getScreenshot(snapshotId) }
                val rawJson = snapshotJsonDeferred.await()
                val screenshot = screenshotDeferred.await()
                val raw = json.decodeFromString<RawGkdSnapshot>(rawJson)
                LoadedSnapshotBundle(
                    snapshot = normalizeSnapshot(raw, sourceName),
                    screenshotBytes = screenshot.bytes,
                    screenshotMimeType = screenshot.mimeType,
                )
            }
        }
        synchronized(bundleCacheLock) {
            bundleCache[snapshotId] = bundle
            while (bundleCache.size > MAX_CACHED_SNAPSHOT_BUNDLES) {
                val eldestKey = bundleCache.keys.firstOrNull() ?: break
                bundleCache.remove(eldestKey)
            }
        }
        return bundle
    }

    /** 复制文本到系统剪贴板，并通过可关闭浮动提示反馈结果。 */
    fun copyToClipboard(text: String): Boolean {
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            showMessage("复制失败：当前设备没有剪贴板服务", StudioMessageTone.ERROR)
            return false
        }
        return try {
            clipboard.setPrimaryClip(ClipData.newPlainText("GKD Rule Studio", text))
            showMessage("已复制到剪贴板", StudioMessageTone.SUCCESS)
            true
        } catch (e: Exception) {
            showMessage("复制失败：${e.message?.takeIf { it.isNotBlank() } ?: "未知错误"}", StudioMessageTone.ERROR)
            false
        }
    }

    fun loadWorkspaceSnapshotMemory(): WorkspaceSnapshotMemory =
        WorkspaceSnapshotMemory.parse(prefs.getString(WorkspaceSnapshotMemory.PREFS_KEY, null))

    fun saveWorkspaceSnapshotMemory(memory: WorkspaceSnapshotMemory) {
        prefs.edit()
            .putString(WorkspaceSnapshotMemory.PREFS_KEY, memory.serialize())
            .apply()
    }

    fun startOfflineCandidateTest(input: StartOfflineCandidateInput) {
        val next = startOfflineCandidateTestState(inlineTestingState, input)
        commitInlineTestingState(next)
        requestInlineSync("已加入当前测试集合并同步到 GKD 测试")
    }

    fun syncInlineTestsToGkd() {
        requestInlineSync("已重新同步当前测试集合到 GKD")
    }

    fun markInlineTestResult(itemId: String, status: InlineTestStatus) {
        val wasTesting = inlineTestingState.items.any {
            it.id == itemId && it.status == InlineTestStatus.TESTING
        }
        val next = markInlineTestItemResult(inlineTestingState, itemId, status)
        commitInlineTestingState(next)
        if (wasTesting) {
            requestInlineSync("已记录测试结果并同步 GKD")
        } else {
            showMessage("已标记为${inlineStatusLabel(status)}", StudioMessageTone.SUCCESS)
        }
    }

    fun endInlineTest(itemId: String) {
        val next = removeInlineTestItem(inlineTestingState, itemId)
        commitInlineTestingState(next)
        requestInlineSync("已结束这条测试并同步 GKD")
    }

    fun endAllInlineTests() {
        val next = endAllInlineTestsState(inlineTestingState)
        commitInlineTestingState(next)
        requestInlineSync("已结束全部当前测试并同步 GKD")
    }

    fun restartInlineTest(itemId: String) {
        val next = restartInlineTestItem(inlineTestingState, itemId)
        commitInlineTestingState(next)
        requestInlineSync("已重新加入当前测试集合并同步 GKD")
    }

    fun clearFinishedInlineTests() {
        val next = clearFinishedInlineTestItemsState(inlineTestingState)
        commitInlineTestingState(next)
        showMessage("已清理已完成/无效的测试记录", StudioMessageTone.SUCCESS)
    }

    fun deleteInlineTest(itemId: String) {
        val wasTesting = inlineTestingState.items.any {
            it.id == itemId && it.status == InlineTestStatus.TESTING
        }
        val next = deleteInlineTestItem(inlineTestingState, itemId)
        commitInlineTestingState(next)
        if (wasTesting) {
            requestInlineSync("已删除测试记录并同步 GKD")
        } else {
            showMessage("已删除测试记录", StudioMessageTone.SUCCESS)
        }
    }

    fun importInlineTestItemToGkd(item: InlineRuleTestItem) {
        if (item.id in importingItemIds) return
        if (!item.canImport) {
            showMessage("请先把这条规则标记为有效")
            return
        }
        val current = inlineTestingState.items.firstOrNull { it.id == item.id }
        if (item.importedAt != null || current?.importedAt != null) {
            showMessage("该规则已导入过 GKD 本地规则，无需重复导入")
            return
        }
        if (connectionState !is StudioConnectionState.Connected) {
            showMessage("请先连接 GKD", StudioMessageTone.ERROR)
            return
        }
        importingItemIds = importingItemIds + item.id
        scope.launch {
            try {
                val result = importAppRuleDraftToGkd(item.app)
                if (inlineTestingState.items.any { it.id == item.id }) {
                    commitInlineTestingState(
                        markInlineTestItemImported(inlineTestingState, item.id),
                    )
                }
                val renamed = result.renamedGroups
                val renameNote = if (renamed.isNotEmpty()) {
                    "，规则组重名已自动重命名为「${renamed.joinToString("、") { it.to }}」"
                } else {
                    ""
                }
                showMessage(
                    "已写入 GKD 本地规则（新增 ${result.result.addedGroups} 组 / " +
                        "${result.result.addedRules} 条）$renameNote",
                    StudioMessageTone.SUCCESS,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                showMessage(
                    "写入 GKD 失败：${e.error.message}。修正指引：${e.error.hint}",
                    StudioMessageTone.ERROR,
                )
            } catch (e: Throwable) {
                val detail = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                showMessage(
                    "写入 GKD 失败：$detail。请先在 GKD 中核对规则是否已写入，确认未写入后再重试",
                    StudioMessageTone.ERROR,
                )
            } finally {
                importingItemIds = importingItemIds - item.id
            }
        }
    }

    private fun requestInlineSync(successMessage: String) {
        inlineSyncPending = true
        inlineSyncPendingMessage = successMessage
        if (inlineSyncJob?.isActive == true) return
        inlineSyncJob = scope.launch {
            isSyncingTests = true
            try {
                while (inlineSyncPending) {
                    inlineSyncPending = false
                    val currentMessage = inlineSyncPendingMessage ?: "当前测试集合已同步到 GKD 测试"
                    inlineSyncPendingMessage = null
                    if (connectionState !is StudioConnectionState.Connected) {
                        val message = "未连接 GKD 1.13+ HTTP 服务，测试变更尚未同步到 GKD"
                        inlineSyncError = message
                        showMessage(message, StudioMessageTone.ERROR)
                        break
                    }
                    val stateToSync = inlineTestingState
                    val draft = buildActiveTestSubscription(stateToSync)
                    val summary = summarizeTestSubscription(draft)
                    val payload = exportRawSubscriptionJson(draft)
                    try {
                        withContext(Dispatchers.IO) {
                            deviceService.updateSubscriptionJson(payload)
                        }
                        inlineSyncError = null
                        if (!inlineSyncPending) {
                            showMessage(
                                "$currentMessage：${summary.ruleCount} 条规则",
                                StudioMessageTone.SUCCESS,
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: DeviceServiceException) {
                        val message = "同步到 GKD 失败：${e.error.message}。" +
                            "GKD 可能仍在运行上一次测试，请重试同步。"
                        inlineSyncError = message
                        showMessage(message, StudioMessageTone.ERROR)
                        if (!inlineSyncPending) break
                    } catch (e: Throwable) {
                        val detail = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                        val message = "同步到 GKD 失败：$detail。" +
                            "GKD 可能仍在运行上一次测试，请重试同步。"
                        inlineSyncError = message
                        showMessage(message, StudioMessageTone.ERROR)
                        if (!inlineSyncPending) break
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                val detail = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                val message = "同步到 GKD 失败：$detail。" +
                    "GKD 可能仍在运行上一次测试，请重试同步。"
                inlineSyncError = message
                showMessage(message, StudioMessageTone.ERROR)
            } finally {
                inlineSyncPending = false
                inlineSyncPendingMessage = null
                isSyncingTests = false
                inlineSyncJob = null
            }
        }
    }

    /**
     * 将当前候选草稿序列化为纯净 JSON（无 null 键）后写入 GKD 本地规则。
     * 组名冲突由 [GkdDeviceService.appendLocalRulesWithUniqueNames] 自动顺延重命名。
     */
    suspend fun importAppRuleDraftToGkd(appDraft: AppRuleDraft): AppendLocalRulesUniqueResult {
        val pureJson = appDraft.toJsonObject().toString()
        val root = json.parseToJsonElement(pureJson) as? JsonObject
            ?: throw IllegalArgumentException("规则草稿不是合法的 JSON 对象")
        val groups = (root["groups"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()
        if (groups.isEmpty()) {
            throw IllegalArgumentException("规则草稿没有可写入的规则组")
        }
        val localDraft = LocalRulesAppDraft(
            id = appDraft.id,
            name = appDraft.name,
            groups = groups,
        )
        return withContext(Dispatchers.IO) {
            deviceService.appendLocalRulesWithUniqueNames(localDraft)
        }
    }

    fun openTab(tab: MainTab) {
        navigation = navigation.openMainTab(tab)
    }

    fun openLibraryDetail(appId: String) {
        navigation = navigation.openLibraryDetail(appId)
    }

    fun exitWorkspace() {
        navigation = navigation.exitWorkspace()
    }

    fun pushOverlay(overlay: StudioOverlay) {
        navigation = navigation.pushOverlay(overlay)
    }

    fun popOverlay() {
        val top = navigation.overlayStack.lastOrNull() ?: return
        navigation = navigation.popOverlay()
        if (top == StudioOverlay.SheetSelect && redactSnapshotId != null) {
            closeRedactInternal()
        }
    }

    fun setCanvasPickIntent(intent: CanvasPickIntent) {
        navigation = navigation.withCanvasPickIntent(intent)
    }

    fun setDeletingSnapshots(deleting: Boolean) {
        navigation = navigation.withDeleting(deleting)
    }

    fun setCancellableLoading(loading: Boolean) {
        navigation = navigation.withCancellableLoading(loading)
    }

    fun shouldInterceptBack(): Boolean =
        reduceBackPress(navigation) != BackDecision.HandToSystem

    fun handleBackPress(): BackDecision {
        val decision = reduceBackPress(navigation)
        navigation = navigation.applyBackDecision(decision)
        if (
            decision is BackDecision.PopOverlay &&
            decision.overlay == StudioOverlay.SheetSelect &&
            redactSnapshotId != null
        ) {
            closeRedactInternal()
        }
        return decision
    }

    fun showMessage(
        text: String,
        tone: StudioMessageTone = StudioMessageTone.INFO,
    ) {
        messageSeq += 1
        val message = StudioFloatingMessage(id = messageSeq, text = text, tone = tone)
        floatingMessage = message
        messageJob?.cancel()
        messageJob = scope.launch {
            delay(if (tone == StudioMessageTone.ERROR) 6000L else 4000L)
            if (floatingMessage?.id == message.id) {
                floatingMessage = null
            }
        }
    }

    fun dismissMessage() {
        messageJob?.cancel()
        floatingMessage = null
    }

    fun close() {
        connectAttempt += 1
        connectJob?.cancel()
        refreshJob?.cancel()
        inlineSyncJob?.cancel()
        deleteJob?.cancel()
        redactJob?.cancel()
        messageJob?.cancel()
        scope.cancel()
        synchronized(bundleCacheLock) { bundleCache.clear() }
        runCatching { deviceService.close() }
    }

    private companion object {
        const val MAX_CACHED_SNAPSHOT_BUNDLES = 6
    }
}
