package com.gkdrulebuilder.android.nativeui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.domain.flow.InlineTestStatus
import com.gkdrulebuilder.android.domain.library.LibraryGroupInspected
import com.gkdrulebuilder.android.domain.library.LibraryImportRecord
import com.gkdrulebuilder.android.domain.library.LibrarySelection
import com.gkdrulebuilder.android.domain.library.LibrarySource
import com.gkdrulebuilder.android.domain.library.SubscriptionGroup
import com.gkdrulebuilder.android.domain.library.inspectLibraryGroup
import com.gkdrulebuilder.android.domain.library.searchLibraryApps
import com.gkdrulebuilder.android.domain.library.selectLibraryGroup
import com.gkdrulebuilder.android.domain.library.stringifyLibraryJson
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdDashedEmptyState
import com.gkdrulebuilder.android.nativeui.design.GkdFilledTextField
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdSubCard
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import com.gkdrulebuilder.android.nativeui.inlineStatusLabel
import kotlinx.serialization.json.JsonElement
import java.util.Locale

internal data class LibraryGroupCardModel(
    val source: LibrarySource,
    val index: Int,
    val raw: JsonElement,
    val inspected: LibraryGroupInspected,
    val selection: LibrarySelection?,
    val error: String?,
)

internal data class LibrarySourceSection(
    val source: LibrarySource,
    val groups: List<LibraryGroupCardModel>,
)

internal fun buildLibrarySections(
    sources: List<LibrarySource>,
    appId: String,
    groupQuery: String,
): List<LibrarySourceSection> {
    val keyword = groupQuery.trim().lowercase(Locale.ROOT)
    return sources.mapNotNull { source ->
        val app = source.subscription.apps.firstOrNull { it.id == appId }
            ?: return@mapNotNull null
        val groups = app.groups.mapIndexedNotNull { index, raw ->
            val inspected = inspectLibraryGroup(raw)
            if (!inspected.name.lowercase(Locale.ROOT).contains(keyword)) {
                return@mapIndexedNotNull null
            }
            var selection: LibrarySelection? = null
            var error = inspected.error
            if (error == null) {
                try {
                    selection = selectLibraryGroup(source, app, index)
                } catch (e: Exception) {
                    error = e.message?.takeIf { it.isNotBlank() } ?: "规则组无法交付"
                }
            }
            LibraryGroupCardModel(
                source = source,
                index = index,
                raw = raw,
                inspected = inspected,
                selection = selection,
                error = error,
            )
        }
        if (groups.isEmpty()) null else LibrarySourceSection(source = source, groups = groups)
    }
}

@Composable
fun LibraryAppDetailScreen(
    controller: LibraryController,
    appId: String,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val sources = controller.sources
    val groupQuery = controller.groupQuery
    val selectedApp = remember(sources, appId) {
        searchLibraryApps(sources, "").firstOrNull { it.id == appId }
    }
    val sections = remember(sources, appId, groupQuery) {
        buildLibrarySections(sources, appId, groupQuery)
    }
    val matchedCount = sections.sumOf { it.groups.size }
    val totalCount = selectedApp?.groupCount ?: 0
    val importsLoadError = controller.importsLoadError

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GkdCircleIconButton(
                    icon = GkdLucideIcons.ChevronLeft,
                    contentDescription = "返回规则库",
                    onClick = { controller.handleBackPress() },
                    size = 38.dp,
                    iconSize = 18.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = selectedApp?.name ?: appId.ifBlank { "规则库" },
                        color = tokens.text,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = tokens.fontFamily,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = selectedApp?.id ?: appId,
                        color = tokens.muted,
                        fontSize = 12.sp,
                        fontFamily = tokens.fontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        item {
            GkdCard(padding = PaddingValues(tokens.cardPad)) {
                GkdFilledTextField(
                    value = groupQuery,
                    onValueChange = controller::updateGroupQuery,
                    placeholder = "输入规则组名称",
                    leadingIcon = GkdLucideIcons.Search,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "$matchedCount / $totalCount 个规则组",
                    color = tokens.muted,
                    fontSize = 12.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }

        if (importsLoadError != null) {
            item {
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.dangerSoft,
                    contentColor = tokens.danger,
                    border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = GkdLucideIcons.AlertTriangle,
                            contentDescription = null,
                            tint = tokens.danger,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = "导入记录异常，已暂停导入：$importsLoadError",
                            color = tokens.danger,
                            fontSize = 12.sp,
                            fontFamily = tokens.fontFamily,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        when {
            selectedApp == null -> {
                item {
                    GkdDashedEmptyState(
                        icon = GkdLucideIcons.BookOpen,
                        title = "未找到该应用的规则",
                        subtitle = "可能已删除对应的订阅来源，返回规则库重新选择",
                    )
                }
            }

            sections.isEmpty() -> {
                item {
                    GkdDashedEmptyState(
                        icon = GkdLucideIcons.BookOpen,
                        title = if (groupQuery.isBlank()) "没有可显示的规则组" else "未找到匹配的规则组",
                        subtitle = if (groupQuery.isBlank()) {
                            "该应用在当前订阅缓存中没有规则组"
                        } else {
                            "换个规则名称关键词试试"
                        },
                    )
                }
            }

            else -> {
                sections.forEach { section ->
                    item(key = "section:${section.source.url}") {
                        LibrarySourceSectionHeader(source = section.source)
                    }
                    itemsIndexed(
                        items = section.groups,
                        key = { _, group -> "group:${section.source.url}:${group.index}" },
                    ) { _, group ->
                        LibraryGroupCard(model = group, controller = controller)
                    }
                }
            }
        }
    }
}

@Composable
private fun LibrarySourceSectionHeader(source: LibrarySource) {
    val tokens = GkdTheme.tokens
    Column(
        modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = source.subscription.name,
                color = tokens.primary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = tokens.fontFamily,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "v${source.subscription.version} · 刷新于 ${formatLibraryTime(source.refreshedAt)}",
                color = tokens.muted,
                fontSize = 11.sp,
                fontFamily = tokens.fontFamily,
            )
        }
        val sourceError = source.error
        if (sourceError != null) {
            Text(
                text = "$sourceError；正在使用已保存的数据。",
                color = tokens.danger,
                fontSize = 11.5.sp,
                fontFamily = tokens.fontFamily,
            )
        }
    }
}

@Composable
private fun LibraryGroupCard(
    model: LibraryGroupCardModel,
    controller: LibraryController,
) {
    val tokens = GkdTheme.tokens
    val selection = model.selection
    val group = model.inspected.group
    val testItem = selection?.let(controller::testItemFor)
    val importedRecord = selection?.let(controller::importRecordFor)
    val busy = controller.busy
    val connected = controller.connected
    val importsLoadError = controller.importsLoadError
    val importing = selection != null && controller.activeTask == "import:${selection.id}"
    var expanded by remember(model.source.url, model.index) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GkdSubCard(padding = PaddingValues(14.dp)) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LibraryGroupHeader(
                    title = model.inspected.name.ifBlank { "未命名规则组" },
                    hasPosition = model.inspected.hasPosition,
                    status = testItem?.status,
                )
                LibraryGroupDescription(description = group?.desc)
                LibraryGroupMetaLine(group = group, importedRecord = importedRecord)
                if (model.inspected.compatibilityWarnings.isNotEmpty()) {
                    LibraryGroupCompatibilityWarningCard(
                        warnings = model.inspected.compatibilityWarnings,
                        canMigrate = !busy && group != null && model.inspected.legacyGroupLevelCoordFields.isNotEmpty(),
                        onMigrate = {
                            controller.migrateLegacyGroupToRuleLevel(
                                source = model.source,
                                appId = selection?.app?.id
                                    ?: model.source.subscription.apps.firstOrNull { app ->
                                        app.groups.getOrNull(model.index) == model.raw
                                    }?.id.orEmpty(),
                                groupIndex = model.index,
                            )
                        },
                    )
                }
                LibraryGroupErrorText(message = model.error)
                LibraryGroupActions(
                    selection = selection,
                    imported = importedRecord != null,
                    importing = importing,
                    testEnabled = !busy && connected,
                    importEnabled = !busy && connected && importsLoadError == null,
                    onTest = controller::startTest,
                    onCopy = controller::copyJson5,
                    onImport = controller::importToGkd,
                )
                LibraryGroupRawToggle(
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                )
            }
        }

        if (expanded) {
            LibraryGroupRawPreview(raw = model.raw)
        }
    }
}

@Composable
private fun LibraryGroupHeader(
    title: String,
    hasPosition: Boolean,
    status: InlineTestStatus?,
) {
    val tokens = GkdTheme.tokens
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            color = tokens.text,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.weight(1f),
        )
        if (hasPosition) {
            GkdStatusPill(text = "含偏移坐标", tone = GkdPillTone.PRIMARY)
        }
        LibraryTestStatusPill(status = status)
    }
}

@Composable
private fun LibraryGroupCompatibilityWarningCard(
    warnings: List<String>,
    canMigrate: Boolean,
    onMigrate: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.warnSoft,
        border = BorderStroke(1.dp, tokens.warn.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = GkdLucideIcons.AlertTriangle,
                    contentDescription = null,
                    tint = tokens.warn,
                    modifier = Modifier.size(15.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "历史规则组级字段兼容提示",
                        color = tokens.warn,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                    )
                    warnings.forEach { warning ->
                        Text(
                            text = warning,
                            color = tokens.text2,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                }
            }
            if (canMigrate) {
                GkdTonalButton(
                    text = "一键迁移至规则级",
                    icon = GkdLucideIcons.RefreshCw,
                    onClick = onMigrate,
                    compact = true,
                    emphasized = true,
                )
            }
        }
    }
}

@Composable
private fun LibraryGroupDescription(description: String?) {
    if (description.isNullOrBlank()) return
    val tokens = GkdTheme.tokens
    Text(
        text = description,
        color = tokens.text2,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        fontFamily = tokens.fontFamily,
    )
}

@Composable
private fun LibraryGroupMetaLine(
    group: SubscriptionGroup?,
    importedRecord: LibraryImportRecord?,
) {
    val meta = buildList {
        if (group != null) add("${group.rules.size} 条规则")
        if (group?.enable == false) add("源规则默认禁用")
        if (importedRecord != null) {
            val label = if (importedRecord.complete == false) {
                "部分写入，请核对"
            } else {
                "已导入固定副本"
            }
            add("$label · v${importedRecord.version}")
        }
    }.joinToString(" · ")
    if (meta.isEmpty()) return
    val tokens = GkdTheme.tokens
    Text(
        text = meta,
        color = tokens.muted,
        fontSize = 11.5.sp,
        fontFamily = tokens.fontFamily,
    )
}

@Composable
private fun LibraryGroupErrorText(message: String?) {
    if (message == null) return
    val tokens = GkdTheme.tokens
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = GkdLucideIcons.AlertTriangle,
            contentDescription = null,
            tint = tokens.danger,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = message,
            color = tokens.danger,
            fontSize = 12.sp,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LibraryGroupActions(
    selection: LibrarySelection?,
    imported: Boolean,
    importing: Boolean,
    testEnabled: Boolean,
    importEnabled: Boolean,
    onTest: (LibrarySelection) -> Unit,
    onCopy: (LibrarySelection) -> Unit,
    onImport: (LibrarySelection) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GkdTonalButton(
            text = "加入测试",
            onClick = { selection?.let(onTest) },
            icon = GkdLucideIcons.ListChecks,
            enabled = selection != null && testEnabled,
            compact = true,
        )
        GkdTonalButton(
            text = "复制",
            onClick = { selection?.let(onCopy) },
            icon = GkdLucideIcons.ClipboardCopy,
            enabled = selection != null,
            compact = true,
        )
        if (imported) {
            GkdTonalButton(
                text = "已导入",
                onClick = {},
                icon = GkdLucideIcons.Check,
                enabled = false,
                compact = true,
            )
        } else {
            GkdPrimaryButton(
                text = if (importing) "写入中…" else "写入本地规则",
                onClick = { selection?.let(onImport) },
                icon = if (importing) GkdLucideIcons.Loader2 else GkdLucideIcons.Download,
                enabled = selection != null && importEnabled,
                compact = true,
            )
        }
    }
}

@Composable
private fun LibraryGroupRawToggle(
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    Row(
        modifier = Modifier
            .clip(tokens.controlShape)
            .clickable(onClick = onToggle)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = if (expanded) "收起规则原文" else "查看规则原文",
            color = tokens.primary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
        )
        Icon(
            imageVector = GkdLucideIcons.ChevronRight,
            contentDescription = null,
            tint = tokens.primary,
            modifier = Modifier
                .size(14.dp)
                .rotate(if (expanded) 90f else 0f),
        )
    }
}

@Composable
private fun LibraryGroupRawPreview(raw: JsonElement) {
    val tokens = GkdTheme.tokens
    val rawText = remember(raw) { stringifyLibraryJson(raw) }
    Surface(
        shape = tokens.controlShape,
        color = tokens.codeBg,
        border = BorderStroke(1.dp, tokens.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            SelectionContainer {
                Text(
                    text = rawText,
                    color = tokens.codeFg,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun LibraryTestStatusPill(status: InlineTestStatus?) {
    val tone = when (status) {
        InlineTestStatus.TESTING -> GkdPillTone.PRIMARY
        InlineTestStatus.VALID -> GkdPillTone.SUCCESS
        InlineTestStatus.INVALID,
        InlineTestStatus.MISTOUCH,
        InlineTestStatus.OTHER,
        -> GkdPillTone.DANGER

        else -> GkdPillTone.NEUTRAL
    }
    GkdStatusPill(
        text = status?.let(::inlineStatusLabel) ?: "未测试",
        tone = tone,
    )
}
