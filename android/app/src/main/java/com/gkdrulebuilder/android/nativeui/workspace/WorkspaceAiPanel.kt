package com.gkdrulebuilder.android.nativeui.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.nativeui.WorkspaceMode
import com.gkdrulebuilder.android.nativeui.design.GkdBottomSheetShell
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdDangerButton
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton

@Composable
fun WorkspaceAiPanel(
    state: WorkspaceUiState,
    onNewSession: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onGenerate: () -> Unit,
    onSendFeedback: (List<WorkspaceFeedbackItem>) -> Unit,
    onSelectCandidate: (String) -> Unit,
    onAddToTest: (String) -> Unit,
    onCopyJson5: (String) -> Unit,
    onImportToGkd: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onCopyError: (String) -> Unit,
    onRefreshConfig: () -> Unit = {},
    onRestoreCandidatePosition: (String) -> Unit = {},
) {
    LaunchedEffect(Unit) {
        onRefreshConfig()
    }
    val configSnapshot = state.aiState.configSnapshot
    val aiState = state.aiState
    val store = aiState.store
    val activeSession = store.activeSession
    val isLoading = aiState.isLoading
    val tokens = GkdTheme.tokens
    var sessionSheetOpen by remember { mutableStateOf(false) }

    val canGenerate = configSnapshot.isConfigured &&
        !isLoading &&
        (activeSession == null || activeSession.generation == 0)
    val generateLabel = when {
        isLoading -> "生成中…"
        activeSession != null && activeSession.generation > 0 -> "新 session 后生成"
        state.mode == WorkspaceMode.FLOW -> "生成流程规则"
        else -> "生成 AI 规则"
    }

    // 标题行：左侧「AI 规则候选 + 当前模型」，右侧浅蓝「会话 (N)」按钮
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onOpenSettings),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "AI 规则候选",
                color = tokens.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = tokens.fontFamily,
            )
            val modelText = configSnapshot.config.model.ifBlank { "未配置" }
            val sessionSuffix = activeSession?.let {
                " · ${if (it.generation > 0) "第 ${it.generation} 轮" else "新会话（待生成）"}"
            }.orEmpty()
            Text(
                text = "当前模型：$modelText$sessionSuffix",
                color = tokens.muted,
                fontSize = 12.sp,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Surface(
            shape = tokens.buttonShape,
            color = tokens.primarySoft,
            border = BorderStroke(1.dp, tokens.border),
            modifier = Modifier
                .defaultMinSize(minHeight = 36.dp)
                .clip(tokens.buttonShape)
                .clickable(enabled = !isLoading) { sessionSheetOpen = true },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = GkdLucideIcons.ListChecks,
                    contentDescription = null,
                    tint = tokens.onPrimarySoft,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "会话 (${store.sessions.size})",
                    color = tokens.onPrimarySoft,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                )
            }
        }
    }

    if (!configSnapshot.isConfigured) {
        Surface(
            shape = tokens.controlShape,
            color = tokens.warnSoft,
            border = BorderStroke(1.dp, tokens.warn.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "尚未配置内置 AI 模型",
                    color = tokens.warn,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                )
                GkdTonalButton(
                    text = "前往设置",
                    icon = GkdLucideIcons.Settings,
                    onClick = onOpenSettings,
                    compact = true,
                )
            }
        }
    }

    if (activeSession != null && (activeSession.generation > 0 || activeSession.feedbackHistory.isNotEmpty())) {
        WorkspaceAiCompactSessionBanner(session = activeSession)
    }

    // 双按钮行：+ 新 session | 生成 AI 规则
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GkdTonalButton(
            text = "新 session",
            icon = GkdLucideIcons.Plus,
            onClick = onNewSession,
            enabled = !isLoading,
            modifier = Modifier.weight(1f),
        )
        GkdPrimaryButton(
            text = generateLabel,
            icon = if (isLoading) null else GkdLucideIcons.Bot,
            onClick = onGenerate,
            enabled = canGenerate,
            modifier = Modifier.weight(1f),
        )
    }

    if (isLoading) {
        WorkspaceAiLoadingRow()
    }
    aiState.errorMessage?.let { error ->
        WorkspaceAiErrorCard(error = error, onCopyError = onCopyError)
    }
    aiState.statusMessage?.let { status ->
        Text(
            text = status,
            color = tokens.text2,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
    }
    if (activeSession != null && activeSession.results.isNotEmpty()) {
        WorkspaceAiResultsSection(
            state = state,
            session = activeSession,
            isLoading = isLoading,
            onSelectCandidate = onSelectCandidate,
            onAddToTest = onAddToTest,
            onCopyJson5 = onCopyJson5,
            onImportToGkd = onImportToGkd,
            onRestoreCandidatePosition = onRestoreCandidatePosition,
            onSendFeedback = onSendFeedback,
        )
    } else {
        Text(
            text = "AI 会结合整张截图与控件树自动写规则（适合多特征防误触、滑动轨迹建议）；实测无效时选一下原因还能自动帮你改下一版。",
            color = tokens.muted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontFamily = tokens.fontFamily,
        )
    }

    if (sessionSheetOpen) {
        WorkspaceAiSessionManagerSheet(
            sessions = store.sessions,
            activeSessionId = store.activeSessionId,
            isLoading = isLoading,
            onNewSession = {
                sessionSheetOpen = false
                onNewSession()
            },
            onSelectSession = { id ->
                sessionSheetOpen = false
                onSelectSession(id)
            },
            onDeleteSession = onDeleteSession,
            onDismiss = { sessionSheetOpen = false },
        )
    }
}

@Composable
private fun WorkspaceAiCompactSessionBanner(session: WorkspaceAiSession) {
    val tokens = GkdTheme.tokens
    var showHistory by remember(session.id) { mutableStateOf(false) }
    WorkspaceBlock(
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = buildString {
                    if (!session.appName.isNullOrBlank()) append("${session.appName} · ")
                    session.nodeId?.let { append("节点 #$it · ") }
                    append("第 ${session.generation} 轮候选（共 ${session.results.size} 条）")
                },
                color = tokens.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = session.contextSummary +
                if (session.feedbackHistory.isNotEmpty()) {
                    " · 已完成 ${session.feedbackHistory.size} 轮反馈迭代"
                } else {
                    ""
                },
            color = tokens.muted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontFamily = tokens.fontFamily,
        )
        if (session.feedbackHistory.isNotEmpty()) {
            Text(
                text = if (showHistory) {
                    "收起反馈记录"
                } else {
                    "查看前 ${session.feedbackHistory.size} 轮反馈记录"
                },
                color = tokens.primary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.clickable { showHistory = !showHistory },
            )
            if (showHistory) {
                WorkspaceAiFeedbackHistory(session = session)
            }
        }
    }
}

@Composable
private fun WorkspaceAiSessionManagerSheet(
    sessions: List<WorkspaceAiSession>,
    activeSessionId: String?,
    isLoading: Boolean,
    onNewSession: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val firstSessionId = sessions.firstOrNull()?.id
    GkdBottomSheetShell(
        title = "AI Sessions",
        subtitle = "每个 Session 独立冻结快照选点与多轮反馈，互不干扰",
        onDismiss = onDismiss,
    ) {
        GkdTonalButton(
            text = "新 session",
            icon = GkdLucideIcons.Plus,
            onClick = onNewSession,
            enabled = !isLoading,
            emphasized = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (sessions.isEmpty()) {
            Surface(
                shape = tokens.controlShape,
                color = tokens.surface2,
                border = BorderStroke(1.dp, tokens.borderStrong),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "暂无会话",
                    color = tokens.muted,
                    fontSize = 13.sp,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(sessions.asReversed(), key = { it.id }) { session ->
                    val active = session.id == activeSessionId ||
                        (activeSessionId == null && session.id == firstSessionId)
                    WorkspaceAiSessionCard(
                        session = session,
                        active = active,
                        isLoading = isLoading,
                        onSelect = { onSelectSession(session.id) },
                        onDelete = { onDeleteSession(session.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceAiSessionCard(
    session: WorkspaceAiSession,
    active: Boolean,
    isLoading: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.controlShape
    Surface(
        shape = shape,
        color = if (active) tokens.primarySoft else tokens.surface2,
        border = BorderStroke(1.dp, if (active) tokens.primary else tokens.border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(enabled = !isLoading) { onSelect() },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
        ) {
            WorkspaceAiSessionSummary(
                session = session,
                active = active,
                modifier = Modifier.weight(1f),
            )
            GkdCircleIconButton(
                icon = GkdLucideIcons.Trash2,
                contentDescription = "删除会话",
                onClick = onDelete,
                enabled = !isLoading,
                size = 32.dp,
                iconSize = 15.dp,
            )
        }
    }
}

@Composable
private fun WorkspaceAiSessionSummary(
    session: WorkspaceAiSession,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = session.title,
                color = if (active) tokens.onPrimarySoft else tokens.text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (active) {
                GkdStatusPill(text = "当前", tone = GkdPillTone.PRIMARY)
            }
        }
        Text(
            text = "${if (session.mode == WorkspaceMode.FLOW) "多步" else "单步"} · 第 ${session.generation} 轮 · 候选 ${session.results.size}",
            color = if (active) tokens.onPrimarySoft.copy(alpha = 0.84f) else tokens.muted,
            fontSize = 11.5.sp,
            fontFamily = tokens.fontFamily,
        )
        Text(
            text = session.contextSummary,
            color = if (active) tokens.onPrimarySoft.copy(alpha = 0.78f) else tokens.muted,
            fontSize = 11.sp,
            fontFamily = tokens.fontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WorkspaceAiFeedbackHistory(session: WorkspaceAiSession) {
    val tokens = GkdTheme.tokens
    if (session.feedbackHistory.isEmpty()) return
    Text(
        text = "反馈记录（${session.feedbackHistory.size}）",
        color = tokens.text2,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = tokens.fontFamily,
    )
    session.feedbackHistory.takeLast(3).forEach { round ->
        Text(
            text = "• 第 ${round.generation} 轮：${round.summary}",
            color = tokens.muted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontFamily = tokens.fontFamily,
        )
    }
}

@Composable
private fun WorkspaceAiLoadingRow() {
    val tokens = GkdTheme.tokens
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = tokens.primary,
        )
        Text(
            text = "AI 正在生成候选，通常需要 20-60 秒，请稍候…",
            color = tokens.muted,
            fontSize = 12.sp,
            fontFamily = tokens.fontFamily,
        )
    }
}

@Composable
private fun WorkspaceAiErrorCard(
    error: String,
    onCopyError: (String) -> Unit,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.dangerSoft,
        border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "AI 请求失败（错误信息已脱敏，不会包含 API Key）",
                color = tokens.danger,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
            Text(
                text = error,
                color = tokens.text2,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontFamily = tokens.fontFamily,
            )
            GkdDangerButton(
                text = "复制错误信息",
                icon = GkdLucideIcons.Copy,
                onClick = { onCopyError(error) },
                solid = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun WorkspaceAiResultsSection(
    state: WorkspaceUiState,
    session: WorkspaceAiSession,
    isLoading: Boolean,
    onSelectCandidate: (String) -> Unit,
    onAddToTest: (String) -> Unit,
    onCopyJson5: (String) -> Unit,
    onImportToGkd: (String) -> Unit,
    onRestoreCandidatePosition: (String) -> Unit,
    onSendFeedback: (List<WorkspaceFeedbackItem>) -> Unit,
) {
    val tokens = GkdTheme.tokens
    val isFlow = session.mode == WorkspaceMode.FLOW
    val readySnapshot = state.readyBundle?.snapshot
    val desiredOffset = session.desiredOffsetPoint ?: state.currentDesiredOffsetPoint

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "第 ${session.generation} 轮候选（${session.results.size}）",
            color = tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "点击卡片高亮画布",
            color = tokens.muted,
            fontSize = 11.5.sp,
            fontFamily = tokens.fontFamily,
        )
    }
    val selectedId = session.selectedResult?.candidate?.id
    session.results.forEachIndexed { index, result ->
        val positionPreview = remember(
            result,
            readySnapshot?.id,
            state.pickResult?.pickedNode?.id,
            desiredOffset,
        ) {
            resolveAiCandidatePositionPreview(
                snapshot = readySnapshot,
                result = result,
                fallbackAnchorNode = state.pickResult?.pickedNode,
                desiredOffsetPoint = desiredOffset,
            )
        }
        WorkspaceAiCandidateCard(
            result = result,
            rank = index + 1,
            selected = result.candidate.id == selectedId,
            flowMode = isFlow,
            isImporting = state.isImportingToGkd,
            positionPreview = positionPreview,
            onSelect = { onSelectCandidate(result.candidate.id) },
            onAddToTest = { onAddToTest(result.candidate.id) },
            onCopyJson5 = { onCopyJson5(result.candidate.id) },
            onImportToGkd = { onImportToGkd(result.candidate.id) },
            onRestorePosition = { onRestoreCandidatePosition(result.candidate.id) },
        )
    }
    WorkspaceFeedbackSection(
        results = session.results,
        flowMode = isFlow,
        isClickPositionMode = session.isClickPositionMode || state.isClickPositionEnabled,
        snapshotId = session.snapshotId ?: state.activeSnapshotId,
        actionLabel = "发送反馈并生成下一轮",
        actionEnabled = !isLoading,
        onAction = onSendFeedback,
    )
}
