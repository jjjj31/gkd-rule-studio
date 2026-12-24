package com.gkdrulebuilder.android.nativeui.extras

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.ThemeBridgeHelper
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdDangerButton
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdSubCard
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DEBUG_LOG_TIME_FORMAT = SimpleDateFormat("HH:mm:ss", Locale.US)

private fun formatDebugLogTime(timestamp: Long): String =
    synchronized(DEBUG_LOG_TIME_FORMAT) {
        DEBUG_LOG_TIME_FORMAT.format(Date(timestamp))
    }

private fun copyPlainText(context: Context, text: String): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText("GKD Rule Studio Debug Log", text))
    return true
}

/**
 * 调试日志面板：展示全局运行日志（≤300 条）与 AI 请求日志（≤100 条），
 * 复制与导出均强制经 [NativeDebugLogger] + `SecretRedactor` 脱敏所有已保存 API Key。
 */
@Composable
fun DebugLogSheet(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    secrets: List<String> = emptyList(),
    onMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val tokens = GkdTheme.tokens
    val savedSecrets = remember(secrets) {
        val prefs = context.getSharedPreferences(ThemeBridgeHelper.PREF_FILE_NAME, Context.MODE_PRIVATE)
        (secrets + collectSavedApiKeys(prefs)).distinct()
    }
    var refreshTick by remember { mutableIntStateOf(0) }
    val globalLogs = remember(refreshTick) { NativeDebugLogger.globalSnapshot() }
    val aiLogs = remember(refreshTick) { NativeDebugLogger.aiSnapshot() }

    fun refresh() {
        refreshTick += 1
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = tokens.bg,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GkdCircleIconButton(
                    icon = GkdLucideIcons.X,
                    contentDescription = "关闭调试日志",
                    onClick = onClose,
                    size = 38.dp,
                    iconSize = 18.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = "调试日志",
                        color = tokens.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = tokens.fontFamily,
                    )
                    Text(
                        text = "复制前自动脱敏所有已保存 API Key，不会输出明文密钥",
                        color = tokens.muted,
                        fontSize = 11.5.sp,
                        fontFamily = tokens.fontFamily,
                    )
                }
                GkdCircleIconButton(
                    icon = GkdLucideIcons.RefreshCw,
                    contentDescription = "刷新调试日志",
                    onClick = { refresh() },
                    size = 38.dp,
                    iconSize = 18.dp,
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item {
                    LogSectionHeader(
                        title = "全局运行日志",
                        countText = "${globalLogs.size}/${NativeDebugLogger.MAX_GLOBAL_ENTRIES}",
                        copyLabel = "复制调试报告",
                        onCopy = {
                            val report = NativeDebugLogger.exportReport(savedSecrets)
                            val copied = copyPlainText(context, report)
                            onMessage(if (copied) "调试报告已复制到剪贴板" else "复制失败：无法访问剪贴板")
                        },
                        onClear = {
                            NativeDebugLogger.clearGlobal()
                            refresh()
                            onMessage("全局运行日志已清空")
                        },
                    )
                }
                if (globalLogs.isEmpty()) {
                    item { EmptyLogHint("暂无全局运行日志") }
                } else {
                    items(globalLogs.takeLast(80).asReversed()) { entry ->
                        GlobalLogRow(entry = entry)
                    }
                }

                item {
                    Spacer(Modifier.height(4.dp))
                    LogSectionHeader(
                        title = "AI 请求日志",
                        countText = "${aiLogs.size}/${NativeDebugLogger.MAX_AI_ENTRIES}",
                        copyLabel = "复制 AI 日志",
                        onCopy = {
                            val text = NativeDebugLogger.exportAiLog(savedSecrets)
                            val copied = copyPlainText(context, text)
                            onMessage(if (copied) "AI 请求日志已复制到剪贴板" else "复制失败：无法访问剪贴板")
                        },
                        onClear = {
                            NativeDebugLogger.clearAi()
                            refresh()
                            onMessage("AI 请求日志已清空")
                        },
                    )
                }
                if (aiLogs.isEmpty()) {
                    item { EmptyLogHint("暂无 AI 请求日志") }
                } else {
                    items(aiLogs.takeLast(50).asReversed()) { entry ->
                        AiLogRow(entry = entry)
                    }
                }
                item {
                    GkdDangerButton(
                        text = "清空全部日志",
                        onClick = {
                            NativeDebugLogger.clearAll()
                            refresh()
                            onMessage("全部调试日志已清空")
                        },
                        icon = GkdLucideIcons.Trash2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LogSectionHeader(
    title: String,
    countText: String,
    copyLabel: String,
    onCopy: () -> Unit,
    onClear: () -> Unit,
) {
    val tokens = GkdTheme.tokens

    GkdCard(padding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                color = tokens.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
            GkdStatusPill(text = countText, tone = GkdPillTone.NEUTRAL)
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GkdTonalButton(
                text = copyLabel,
                onClick = onCopy,
                icon = GkdLucideIcons.Copy,
                compact = true,
                modifier = Modifier.weight(1f),
            )
            GkdTonalButton(
                text = "清空",
                onClick = onClear,
                icon = GkdLucideIcons.Trash2,
                compact = true,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun EmptyLogHint(text: String) {
    val tokens = GkdTheme.tokens

    GkdSubCard(padding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)) {
        Text(
            text = text,
            color = tokens.muted,
            fontSize = 12.5.sp,
            fontFamily = tokens.fontFamily,
        )
    }
}

@Composable
private fun GlobalLogRow(entry: NativeDebugLogEntry) {
    val tokens = GkdTheme.tokens
    val categoryLabel = NATIVE_DEBUG_CATEGORY_LABELS[entry.category] ?: entry.category

    GkdSubCard(padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = formatDebugLogTime(entry.timestamp),
                    color = tokens.muted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                GkdStatusPill(text = categoryLabel, tone = GkdPillTone.PRIMARY)
                Text(
                    text = entry.action,
                    color = tokens.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            entry.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.codeBg,
                    border = BorderStroke(1.dp, tokens.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = detail,
                        color = tokens.codeFg,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AiLogRow(entry: NativeAiDebugLogEntry) {
    val tokens = GkdTheme.tokens

    GkdSubCard(padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) {
        Text(
            text = formatDebugLogTime(entry.timestamp),
            color = tokens.muted,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = entry.line,
            color = tokens.text,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f),
        )
    }
}
