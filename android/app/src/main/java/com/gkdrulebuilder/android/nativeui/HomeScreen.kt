package com.gkdrulebuilder.android.nativeui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.device.DEFAULT_DEVICE_ADDRESS
import com.gkdrulebuilder.android.device.DeviceSnapshotSummary
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdDangerButton
import com.gkdrulebuilder.android.nativeui.design.GkdDashedEmptyState
import com.gkdrulebuilder.android.nativeui.design.GkdFilledTextField
import com.gkdrulebuilder.android.nativeui.design.GkdLeadingIconBadge
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdModalDialogShell
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdSubCard
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatSnapshotTime(snapshotId: Long): String = try {
    SimpleDateFormat("MM/dd HH:mm", Locale.CHINA).format(Date(snapshotId))
} catch (_: Exception) {
    snapshotId.toString()
}

fun snapshotAppName(snapshot: DeviceSnapshotSummary): String {
    val fromInfo = snapshot.appInfo?.name?.trim().orEmpty()
    if (fromInfo.isNotEmpty()) return fromInfo
    val direct = snapshot.appName?.trim().orEmpty()
    if (direct.isNotEmpty()) return direct
    return snapshot.appId.trim().ifEmpty { "未知应用" }
}

fun shortActivityLabel(activityId: String?): String {
    val trimmed = activityId?.trim().orEmpty()
    if (trimmed.isEmpty()) return "未知页面"
    return trimmed.split('.').filter { it.isNotEmpty() }.takeLast(2).joinToString(".").ifEmpty { trimmed }
}

fun applySnapshotRename(
    names: Map<Long, String>,
    snapshotId: Long,
    newName: String,
): Map<Long, String> {
    val trimmed = newName.trim()
    val next = names.toMutableMap()
    if (trimmed.isEmpty()) {
        next.remove(snapshotId)
    } else {
        next[snapshotId] = trimmed
    }
    return next
}

fun removeSnapshotNames(
    names: Map<Long, String>,
    removedIds: Set<Long>,
): Map<Long, String> {
    if (removedIds.isEmpty()) return names
    return names.filterKeys { it !in removedIds }
}

private fun snapshotOptionLabel(
    snapshot: DeviceSnapshotSummary,
    customName: String?,
): String {
    val base = "${formatSnapshotTime(snapshot.id)} · ${snapshotAppName(snapshot)}"
    val name = customName?.trim()
    return if (!name.isNullOrEmpty()) "$name（$base）" else base
}

@Composable
fun HomeScreen(
    controller: StudioAppController,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val homeState = controller.homeState
    val connectionState = controller.connectionState
    val snapshots = controller.snapshots
    val selectedIds = controller.navigation.selectedSnapshotIds
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(homeState.focusErrorTick) {
        if (homeState.focusErrorTick > 0) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    Box(modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 10.dp,
                bottom = if (selectedIds.isEmpty()) 24.dp else 164.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
        ) {
            item {
                ConnectionCard(controller = controller, focusRequester = focusRequester)
            }
            if (connectionState is StudioConnectionState.Connected) {
                item {
                    SnapshotSectionCard(
                        controller = controller,
                        snapshots = snapshots,
                        selectedIds = selectedIds,
                    )
                }
            }
        }

        if (selectedIds.isNotEmpty()) {
            SnapshotSelectionBar(
                selectedCount = selectedIds.size,
                onClear = { controller.clearSnapshotSelection() },
                onRename = { controller.openRenameSnapshotDialog() },
                onRedact = {
                    selectedIds.singleOrNull()?.let { controller.openRedactSnapshot(it) }
                },
                onDelete = { controller.openDeleteConfirmDialog() },
                onOpenWorkspace = { controller.openSelectedSnapshots() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun ConnectionCard(
    controller: StudioAppController,
    focusRequester: FocusRequester,
) {
    val tokens = GkdTheme.tokens
    val homeState = controller.homeState
    val connectionState = controller.connectionState
    val connected = connectionState as? StudioConnectionState.Connected

    if (connected != null && !homeState.connectionEditorExpanded) {
        GkdCard(padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GkdLeadingIconBadge(
                    icon = GkdLucideIcons.Smartphone,
                    size = 36.dp,
                    iconSize = 17.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = connected.origin,
                        color = tokens.text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val version = connected.serverInfo.gkdAppInfo.versionName
                    val subtitle = buildString {
                        append(if (version.isNullOrBlank()) "GKD HTTP 服务" else "官方 GKD $version")
                        append(" · ${controller.snapshots.size} 条快照")
                    }
                    Text(
                        text = subtitle,
                        color = tokens.muted,
                        fontSize = 11.5.sp,
                        fontFamily = tokens.fontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                GkdTonalButton(
                    text = "重连/切换",
                    onClick = { controller.toggleConnectionEditor() },
                    compact = true,
                )
            }
        }
        return
    }

    GkdCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (connected != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GkdLeadingIconBadge(
                        icon = GkdLucideIcons.Smartphone,
                        size = 34.dp,
                        iconSize = 16.dp,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = connected.origin,
                            color = tokens.text,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val version = connected.serverInfo.gkdAppInfo.versionName
                        Text(
                            text = if (version.isNullOrBlank()) "GKD HTTP 服务" else "官方 GKD $version",
                            color = tokens.muted,
                            fontSize = 11.5.sp,
                            fontFamily = tokens.fontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Text(
                    text = "连接 GKD 服务",
                    color = tokens.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = tokens.fontFamily,
                )
            }

            val failedError = (connectionState as? StudioConnectionState.Failed)?.error
            val fieldError = homeState.fieldError
            val errorText = when {
                fieldError != null -> listOfNotNull(
                    fieldError,
                    homeState.fieldErrorHint?.let { "修正指引：$it" },
                ).joinToString("。")

                failedError != null -> "${failedError.message}。修正指引：${failedError.hint}"
                else -> null
            }

            GkdFilledTextField(
                value = homeState.deviceUrlInput,
                onValueChange = { controller.updateDeviceUrlInput(it) },
                modifier = Modifier.focusRequester(focusRequester),
                label = "设备 HTTP 地址（必填）",
                placeholder = DEFAULT_DEVICE_ADDRESS,
                errorText = errorText,
                monospace = true,
            )

            val connecting = connectionState is StudioConnectionState.Connecting
            if (connecting) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = tokens.primary,
                    trackColor = tokens.surface2,
                )
                Text(
                    text = "正在校验 GKD 版本并读取快照列表…",
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    fontFamily = tokens.fontFamily,
                )
            }

            if (connected != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GkdPrimaryButton(
                        text = if (connecting) "连接中…" else "连接 GKD",
                        onClick = { controller.connect() },
                        icon = GkdLucideIcons.Smartphone,
                        enabled = !connecting,
                        modifier = Modifier.weight(1f),
                    )
                    GkdTonalButton(
                        text = "收起",
                        onClick = { controller.toggleConnectionEditor() },
                    )
                }
                GkdTonalButton(
                    text = "断开连接",
                    onClick = { controller.disconnect() },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                GkdPrimaryButton(
                    text = if (connecting) "连接中…" else "连接 GKD",
                    onClick = { controller.connect() },
                    icon = GkdLucideIcons.Smartphone,
                    enabled = !connecting,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun SnapshotSectionCard(
    controller: StudioAppController,
    snapshots: List<DeviceSnapshotSummary>,
    selectedIds: Set<Long>,
) {
    val tokens = GkdTheme.tokens
    GkdCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "设备快照",
                    color = tokens.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                )
                GkdTonalButton(
                    text = if (controller.isRefreshing) "刷新中…" else "刷新",
                    icon = GkdLucideIcons.RefreshCw,
                    onClick = { controller.refreshSnapshots() },
                    enabled = !controller.isRefreshing,
                    compact = true,
                )
            }

            if (snapshots.isEmpty()) {
                GkdDashedEmptyState(
                    icon = GkdLucideIcons.Camera,
                    title = "暂无快照",
                    subtitle = "请在手机上触发一次快照后点击刷新。",
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    snapshots.forEach { snapshot ->
                        SnapshotRow(
                            snapshot = snapshot,
                            customName = controller.snapshotNames[snapshot.id],
                            selected = snapshot.id in selectedIds,
                            exporting = controller.exportingSnapshotId == snapshot.id,
                            onToggle = { controller.toggleSnapshotSelection(snapshot.id) },
                            onEditRedact = { controller.openRedactSnapshot(snapshot.id) },
                            onExport = { controller.exportSnapshotToDownloads(snapshot.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SnapshotRow(
    snapshot: DeviceSnapshotSummary,
    customName: String?,
    selected: Boolean,
    exporting: Boolean,
    onToggle: () -> Unit,
    onEditRedact: () -> Unit,
    onExport: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val label = snapshotOptionLabel(snapshot, customName)
    GkdSubCard(
        selected = selected,
        onClick = onToggle,
        padding = PaddingValues(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Checkbox(
            checked = selected,
            onCheckedChange = { onToggle() },
            colors = CheckboxDefaults.colors(
                checkedColor = tokens.primary,
                uncheckedColor = tokens.muted,
                checkmarkColor = tokens.onPrimary,
            ),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = if (selected) tokens.onPrimarySoft else tokens.text,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontFamily = tokens.fontFamily,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        GkdCircleIconButton(
            icon = GkdLucideIcons.Pencil,
            contentDescription = "编辑打码",
            onClick = onEditRedact,
            size = 34.dp,
            iconSize = 15.dp,
        )
        Spacer(Modifier.width(6.dp))
        GkdCircleIconButton(
            icon = GkdLucideIcons.Download,
            contentDescription = "导出快照",
            onClick = onExport,
            enabled = !exporting,
            size = 34.dp,
            iconSize = 15.dp,
        )
    }
}

@Composable
private fun SnapshotSelectionBar(
    selectedCount: Int,
    onClear: () -> Unit,
    onRename: () -> Unit,
    onRedact: () -> Unit,
    onDelete: () -> Unit,
    onOpenWorkspace: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val singleSelected = selectedCount == 1
    Surface(
        shape = tokens.cardShape,
        color = tokens.surface,
        contentColor = tokens.text,
        border = BorderStroke(1.dp, tokens.borderStrong),
        shadowElevation = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GkdPrimaryButton(
                text = if (singleSelected) "打开工作区（单步）" else "打开工作区（$selectedCount 步）",
                onClick = onOpenWorkspace,
                icon = GkdLucideIcons.ListChecks,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (singleSelected) {
                    GkdTonalButton(
                        text = "重命名",
                        onClick = onRename,
                        compact = true,
                        horizontalPadding = 6.dp,
                        modifier = Modifier.weight(1f),
                    )
                    GkdTonalButton(
                        text = "打码",
                        onClick = onRedact,
                        compact = true,
                        horizontalPadding = 6.dp,
                        modifier = Modifier.weight(1f),
                    )
                    GkdDangerButton(
                        text = "删除",
                        onClick = onDelete,
                        compact = true,
                        horizontalPadding = 6.dp,
                        modifier = Modifier.weight(1f),
                    )
                    GkdTonalButton(
                        text = "取消",
                        onClick = onClear,
                        compact = true,
                        horizontalPadding = 6.dp,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    GkdDangerButton(
                        text = "删除",
                        onClick = onDelete,
                        icon = GkdLucideIcons.Trash2,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                    GkdTonalButton(
                        text = "取消",
                        onClick = onClear,
                        icon = GkdLucideIcons.X,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
fun SnapshotRenameDialogOverlay(controller: StudioAppController) {
    val snapshotId = controller.navigation.selectedSnapshotIds.singleOrNull() ?: return
    val currentName = controller.snapshotNames[snapshotId].orEmpty()
    var draft by remember(snapshotId, currentName) { mutableStateOf(currentName) }
    val tokens = GkdTheme.tokens

    GkdModalDialogShell(
        title = "重命名快照",
        subtitle = "快照 #$snapshotId · 备注仅保存在本机，用于列表展示与导出文件名。",
        onDismiss = { controller.popOverlay() },
    ) {
        GkdFilledTextField(
            value = draft,
            onValueChange = { draft = it },
            label = "快照备注名",
            placeholder = "留空保存将恢复默认名称",
        )
        Text(
            text = "留空保存将清除备注，恢复默认名称。",
            color = tokens.muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GkdTonalButton(
                text = "取消",
                onClick = { controller.popOverlay() },
            )
            Spacer(Modifier.width(8.dp))
            GkdPrimaryButton(
                text = "保存",
                onClick = {
                    controller.renameSnapshot(snapshotId, draft)
                    controller.popOverlay()
                },
            )
        }
    }
}

@Composable
fun SnapshotDeleteConfirmDialogOverlay(controller: StudioAppController) {
    val selectedIds = controller.navigation.selectedSnapshotIds
    val deleting = controller.navigation.deletingSnapshots
    val targets = remember(selectedIds, controller.snapshots, controller.snapshotNames) {
        val ordered = controller.snapshots
            .filter { it.id in selectedIds }
            .map { snapshot ->
                val customName = controller.snapshotNames[snapshot.id]?.takeIf { it.isNotBlank() }
                val appLabel = snapshotAppName(snapshot)
                val label = if (customName != null) {
                    "$customName · $appLabel（#${snapshot.id}）"
                } else {
                    "$appLabel（#${snapshot.id}）"
                }
                snapshot.id to label
            }
        val missing = selectedIds
            .filter { id -> controller.snapshots.none { it.id == id } }
            .map { id ->
                val customName = controller.snapshotNames[id]?.takeIf { it.isNotBlank() }
                id to if (customName != null) "$customName（#$id）" else "快照 #$id"
            }
        ordered + missing
    }
    if (targets.isEmpty()) return
    val tokens = GkdTheme.tokens

    GkdModalDialogShell(
        title = "删除快照",
        onDismiss = { if (!deleting) controller.popOverlay() },
        dismissOnClickOutside = !deleting,
        dismissOnBackPress = !deleting,
    ) {
        Text(
            text = "以下 ${targets.size} 条快照将从 GKD 中永久删除，删除后不可恢复：",
            color = tokens.danger,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontFamily = tokens.fontFamily,
        )
        Surface(
            shape = tokens.controlShape,
            color = tokens.surface2,
            border = BorderStroke(1.dp, tokens.border),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                targets.forEach { (_, label) ->
                    Text(
                        text = "• $label",
                        color = tokens.text,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        fontFamily = tokens.fontFamily,
                    )
                }
            }
        }
        Text(
            text = "仅成功删除的快照会同步清理本地备注；GKD 内的快照数据无法恢复。",
            color = tokens.muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
        if (deleting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = tokens.primary,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "正在删除，请勿退出…",
                    color = tokens.text,
                    fontSize = 13.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GkdTonalButton(
                text = "取消",
                onClick = { if (!deleting) controller.popOverlay() },
                enabled = !deleting,
            )
            Spacer(Modifier.width(8.dp))
            GkdDangerButton(
                text = if (deleting) "删除中…" else "确认删除",
                onClick = { controller.deleteSelectedSnapshots(targets.map { it.first }.toSet()) },
                icon = GkdLucideIcons.Trash2,
                enabled = !deleting,
                solid = true,
            )
        }
    }
}
