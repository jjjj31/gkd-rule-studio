package com.gkdrulebuilder.android.nativeui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.domain.library.LibraryAppSummary
import com.gkdrulebuilder.android.domain.library.LibrarySource
import com.gkdrulebuilder.android.domain.library.searchLibraryApps
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdDashedEmptyState
import com.gkdrulebuilder.android.nativeui.design.GkdFilledTextField
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdSubCard
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun formatLibraryTime(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.SIMPLIFIED_CHINESE).format(Date(millis))

@Composable
fun LibraryScreen(
    controller: LibraryController,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val sources = controller.sources
    val query = controller.query
    val busy = controller.busy
    val activeTask = controller.activeTask
    val linkErrorTick = controller.linkErrorTick
    val apps = remember(sources, query) { searchLibraryApps(sources, query) }
    val focusRequester = remember { FocusRequester() }
    var sourcesExpanded by remember { mutableStateOf(sources.isEmpty()) }
    val refreshingUrl = activeTask
        ?.takeIf { it.startsWith("refresh:") }
        ?.removePrefix("refresh:")

    LaunchedEffect(sources.isEmpty()) {
        sourcesExpanded = sources.isEmpty()
    }

    LaunchedEffect(linkErrorTick) {
        if (linkErrorTick > 0) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
    ) {
        item {
            GkdCard(padding = PaddingValues(tokens.cardPad)) {
                GkdFilledTextField(
                    value = query,
                    onValueChange = controller::updateQuery,
                    placeholder = "输入软件名或包名",
                    leadingIcon = GkdLucideIcons.Search,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "${sources.size} 个来源 · ${apps.size} 个应用",
                    color = tokens.muted,
                    fontSize = 12.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }

        item {
            ManageSourcesCard(
                sources = sources,
                expanded = sourcesExpanded,
                onToggle = { sourcesExpanded = !sourcesExpanded },
                linkInput = controller.linkInput,
                linkError = controller.linkError,
                busy = busy,
                adding = activeTask == "add",
                refreshingUrl = refreshingUrl,
                focusRequester = focusRequester,
                onLinkChange = controller::updateLinkInput,
                onSubmit = controller::submitLink,
                onRefresh = { controller.refreshSource(it) },
                onDelete = { controller.deleteSource(it) },
            )
        }

        when {
            sources.isEmpty() -> {
                item {
                    GkdDashedEmptyState(
                        icon = GkdLucideIcons.BookOpen,
                        title = "还没有可浏览的规则",
                        subtitle = "添加订阅来源后，应用和规则会显示在这里",
                    )
                }
            }

            apps.isEmpty() -> {
                item {
                    GkdDashedEmptyState(
                        icon = GkdLucideIcons.Search,
                        title = "未找到应用",
                        subtitle = "换个应用名或包名关键词试试，也可以清空搜索查看全部应用",
                    )
                }
            }

            else -> {
                items(items = apps, key = { "app:${it.id}" }) { app ->
                    LibraryAppRow(
                        app = app,
                        onClick = { controller.openLibraryDetail(app.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ManageSourcesCard(
    sources: List<LibrarySource>,
    expanded: Boolean,
    onToggle: () -> Unit,
    linkInput: String,
    linkError: String?,
    busy: Boolean,
    adding: Boolean,
    refreshingUrl: String?,
    focusRequester: FocusRequester,
    onLinkChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onRefresh: (LibrarySource) -> Unit,
    onDelete: (LibrarySource) -> Unit,
) {
    val tokens = GkdTheme.tokens
    GkdCard(padding = PaddingValues(horizontal = tokens.cardPad, vertical = 12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(tokens.controlShape)
                .clickable(onClick = onToggle)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = GkdLucideIcons.ChevronRight,
                contentDescription = if (expanded) "收起管理订阅来源" else "展开管理订阅来源",
                tint = tokens.text2,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(if (expanded) 90f else 0f),
            )
            Text(
                text = "管理订阅来源（${sources.size}）",
                color = tokens.text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
        }

        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "订阅文件链接（必填）",
                color = tokens.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GkdFilledTextField(
                    value = linkInput,
                    onValueChange = onLinkChange,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    placeholder = "粘贴订阅 JSON/JSON5 文件链接",
                    errorText = linkError,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                )
                GkdPrimaryButton(
                    text = if (busy && adding) "处理中…" else "添加",
                    onClick = onSubmit,
                    icon = if (busy && adding) GkdLucideIcons.Loader2 else GkdLucideIcons.Plus,
                    enabled = !busy,
                    compact = true,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .height(44.dp),
                )
            }

            sources.forEach { source ->
                Spacer(Modifier.height(10.dp))
                LibrarySourceItem(
                    source = source,
                    busy = busy,
                    refreshing = refreshingUrl == source.url,
                    onRefresh = { onRefresh(source) },
                    onDelete = { onDelete(source) },
                )
            }
        }
    }
}

@Composable
private fun LibrarySourceItem(
    source: LibrarySource,
    busy: Boolean,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    GkdSubCard(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = source.subscription.name,
                    color = tokens.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = "v${source.subscription.version}",
                    color = tokens.muted,
                    fontSize = 11.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
            Text(
                text = buildString {
                    val author = source.subscription.author
                    if (!author.isNullOrBlank()) append(author).append(" · ")
                    append("刷新于 ").append(formatLibraryTime(source.refreshedAt))
                    append(" · ").append(source.subscription.apps.size).append(" 个应用")
                },
                color = tokens.text2,
                fontSize = 11.5.sp,
                fontFamily = tokens.fontFamily,
            )
            Text(
                text = source.url,
                color = tokens.muted,
                fontSize = 11.sp,
                fontFamily = tokens.fontFamily,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val sourceError = source.error
            if (sourceError != null) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = GkdLucideIcons.AlertTriangle,
                        contentDescription = null,
                        tint = tokens.danger,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "刷新失败：$sourceError。当前仍使用已保存的 v${source.subscription.version}。",
                        color = tokens.danger,
                        fontSize = 11.5.sp,
                        fontFamily = tokens.fontFamily,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GkdCircleIconButton(
                icon = if (refreshing) GkdLucideIcons.Loader2 else GkdLucideIcons.RefreshCw,
                contentDescription = if (refreshing) "正在刷新来源" else "刷新来源",
                onClick = onRefresh,
                enabled = !busy,
                size = 34.dp,
                iconSize = 15.dp,
            )
            GkdCircleIconButton(
                icon = GkdLucideIcons.Trash2,
                contentDescription = "删除来源",
                onClick = onDelete,
                enabled = !busy,
                size = 34.dp,
                iconSize = 15.dp,
            )
        }
    }
}

@Composable
private fun LibraryAppRow(
    app: LibraryAppSummary,
    onClick: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    GkdCard(
        modifier = Modifier
            .clip(tokens.cardShape)
            .clickable(onClick = onClick),
        padding = PaddingValues(horizontal = tokens.cardPad, vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = app.name,
                    color = tokens.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = app.id,
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${app.sourceCount} 个来源 · ${app.groupCount} 个规则组",
                    color = tokens.text2,
                    fontSize = 11.5.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
            Icon(
                imageVector = GkdLucideIcons.ChevronRight,
                contentDescription = "查看应用规则",
                tint = tokens.muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
