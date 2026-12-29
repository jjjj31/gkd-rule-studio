package com.gkdrulebuilder.android.nativeui.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.nativeui.WorkspaceMode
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

    WorkspaceAiIntro()
    WorkspaceAiModelCard(
        configSnapshot = configSnapshot,
        onOpenSettings = onOpenSettings,
    )
    WorkspaceAiSessionHeader(
        sessionCount = store.sessions.size,
        isLoading = isLoading,
        onNewSession = onNewSession,
    )
    if (store.sessions.isEmpty()) {
        WorkspaceAiSessionEmpty()
    } else {
        val firstSessionId = store.sessions.firstOrNull()?.id
        store.sessions.asReversed().forEach { session ->
            val active = session.id == store.activeSessionId ||
                (store.activeSessionId == null && session.id == firstSessionId)
            WorkspaceAiSessionCard(
                session = session,
                active = active,
                isLoading = isLoading,
                onSelect = { onSelectSession(session.id) },
                onDelete = { onDeleteSession(session.id) },
            )
        }
    }
    if (activeSession != null) {
        WorkspaceAiActiveSessionCard(
            session = activeSession,
            isLoading = isLoading,
            onGenerate = onGenerate,
        )
    }
    if (isLoading) {
        WorkspaceAiLoadingRow()
    }
    aiState.errorMessage?.let { error ->
        WorkspaceAiErrorCard(error = error, onCopyError = onCopyError)
    }
    aiState.statusMessage?.let { status ->
        GkdStatusPill(text = status, tone = GkdPillTone.PRIMARY)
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
    }
}

@Composable
private fun WorkspaceAiIntro() {
    WorkspacePanelHeading(
        title = "AI 规则候选",
        subtitle = "配置模型后可一键生成候选，并把真机测试反馈回传给 AI 多轮修正；未配置时仍可使用「Prompt」Tab 的外部 AI 免配置模式。",
    )
}

@Composable
private fun WorkspaceAiModelCard(
    configSnapshot: WorkspaceAiConfigSnapshot,
    onOpenSettings: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    WorkspaceBlock(
        selected = false,
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (!configSnapshot.isConfigured) {
            WorkspaceAiUnconfiguredGuide(onOpenSettings = onOpenSettings)
        } else {
            WorkspaceAiConfiguredSummary(
                configSnapshot = configSnapshot,
                onOpenSettings = onOpenSettings,
            )
        }
        if (!configSnapshot.isConfigured) {
            Surface(
                shape = tokens.controlShape,
                color = tokens.surface,
                border = BorderStroke(1.dp, tokens.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "提示：Prompt Tab 的外部 AI 免配置模式无需填写模型信息。",
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun WorkspaceAiUnconfiguredGuide(onOpenSettings: () -> Unit) {
    val tokens = GkdTheme.tokens
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "尚未配置内置 AI 模型",
            color = tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.weight(1f),
        )
        GkdStatusPill(text = "未配置", tone = GkdPillTone.WARN)
    }
    Text(
        text = "请前往「设置 → 内置 AI 模型配置」填写 Base URL、API Key 与模型；也可以使用 Prompt Tab 的外部 AI 免配置模式。",
        color = tokens.muted,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontFamily = tokens.fontFamily,
    )
    GkdPrimaryButton(
        text = "前往设置配置模型",
        icon = GkdLucideIcons.Settings,
        onClick = onOpenSettings,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun WorkspaceAiConfiguredSummary(
    configSnapshot: WorkspaceAiConfigSnapshot,
    onOpenSettings: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "当前模型",
            color = tokens.text2,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.weight(1f),
        )
        GkdStatusPill(text = "已配置", tone = GkdPillTone.SUCCESS)
    }
    Text(
        text = configSnapshot.config.model.ifBlank { "未填写模型" },
        color = tokens.text,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = tokens.fontFamily,
    )
    val profileName = configSnapshot.profileName.ifBlank { "默认配置" }
    Text(
        text = "配置档案：$profileName（共 ${configSnapshot.profileCount} 个配置）",
        color = tokens.muted,
        fontSize = 11.5.sp,
        fontFamily = tokens.fontFamily,
    )
    WorkspaceCodeBlock(
        text = "Base URL：${configSnapshot.config.baseURL}",
        maxLines = 2,
    )
    Text(
        text = "API Key：已配置（不会在界面或错误信息中显示）",
        color = tokens.muted,
        fontSize = 11.5.sp,
        fontFamily = tokens.fontFamily,
    )
    Text(
        text = "多模态截图：${if (configSnapshot.config.supportsMultimodal) "已开启（生成时附带当前快照与选点标注）" else "关闭"}",
        color = tokens.muted,
        fontSize = 11.5.sp,
        fontFamily = tokens.fontFamily,
    )
    GkdTonalButton(
        text = "前往设置查看/切换模型",
        icon = GkdLucideIcons.Settings,
        onClick = onOpenSettings,
        compact = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun WorkspaceAiSessionHeader(
    sessionCount: Int,
    isLoading: Boolean,
    onNewSession: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "多轮会话（$sessionCount）",
            color = tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.weight(1f),
        )
        GkdTonalButton(
            text = "新建会话",
            icon = GkdLucideIcons.Plus,
            onClick = onNewSession,
            enabled = !isLoading,
            compact = true,
            emphasized = true,
        )
    }
}

@Composable
private fun WorkspaceAiSessionEmpty() {
    val tokens = GkdTheme.tokens
    WorkspaceBlock(
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "还没有 AI 会话",
            color = tokens.text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
        )
        Text(
            text = "点击「新建会话」后，系统会基于当前快照、选点与场景生成求助提示词；随后点击「生成」开始第 1 轮。",
            color = tokens.muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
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
private fun WorkspaceAiActiveSessionCard(
    session: WorkspaceAiSession,
    isLoading: Boolean,
    onGenerate: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    WorkspaceBlock(
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = session.title,
                color = tokens.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            GkdStatusPill(text = "第 ${session.generation} 轮", tone = GkdPillTone.PRIMARY)
        }
        Text(
            text = "上下文：${session.contextSummary}",
            color = tokens.muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
        WorkspaceAiFeedbackHistory(session = session)
        WorkspaceAiGenerateAction(
            session = session,
            isLoading = isLoading,
            onGenerate = onGenerate,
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
private fun WorkspaceAiGenerateAction(
    session: WorkspaceAiSession,
    isLoading: Boolean,
    onGenerate: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    if (session.generation == 0) {
        Spacer(Modifier.size(2.dp))
        GkdPrimaryButton(
            text = if (isLoading) {
                "生成中…"
            } else if (session.mode == WorkspaceMode.FLOW) {
                "生成多步流程候选"
            } else {
                "生成 AI 规则候选"
            },
            icon = if (isLoading) null else GkdLucideIcons.Sparkles,
            onClick = onGenerate,
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        Text(
            text = "当前会话已有第 ${session.generation} 轮候选；请在下方提交测试反馈生成下一轮，或新建会话重新生成。",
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
