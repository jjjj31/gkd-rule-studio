package com.gkdrulebuilder.android.nativeui.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.domain.ai.AiCandidateVerification
import com.gkdrulebuilder.android.domain.ai.AiRuleCandidate
import com.gkdrulebuilder.android.domain.ai.AiVerificationStatus
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.nativeui.WorkspaceMode
import com.gkdrulebuilder.android.nativeui.design.GkdDangerButton
import com.gkdrulebuilder.android.nativeui.design.GkdFilledTextField
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import com.gkdrulebuilder.android.nativeui.shortActivityLabel

@Composable
fun WorkspacePromptPanel(
    state: WorkspaceUiState,
    snapshot: NormalizedSnapshot,
    onCopyHelpPrompt: () -> Unit,
    onPasteTextChange: (String) -> Unit,
    onParseReply: () -> Unit,
    onSelectCandidate: (String) -> Unit,
    onAddToTest: (String) -> Unit,
    onCopyJson5: (String) -> Unit,
    onImportToGkd: (String) -> Unit,
    onCopyStaticFailurePrompt: () -> Unit,
    onDismissStaticFailure: () -> Unit,
    onCopyFeedback: (List<WorkspaceFeedbackItem>) -> Unit,
) {
    val promptState = state.promptState
    val isFlow = state.mode == WorkspaceMode.FLOW

    WorkspacePromptIntro(snapshot = snapshot)
    WorkspacePromptHelpCard(
        state = state,
        snapshot = snapshot,
        isFlow = isFlow,
        onCopyHelpPrompt = onCopyHelpPrompt,
    )
    WorkspacePromptPasteSection(
        promptState = promptState,
        onPasteTextChange = onPasteTextChange,
        onParseReply = onParseReply,
    )
    if (promptState.showStaticFailure && promptState.staticFailurePrompt != null) {
        WorkspacePromptStaticFailureCard(
            onCopyStaticFailurePrompt = onCopyStaticFailurePrompt,
            onDismissStaticFailure = onDismissStaticFailure,
        )
    }
    if (promptState.results.isNotEmpty()) {
        WorkspacePromptCandidateList(
            state = state,
            promptState = promptState,
            isFlow = isFlow,
            onSelectCandidate = onSelectCandidate,
            onAddToTest = onAddToTest,
            onCopyJson5 = onCopyJson5,
            onImportToGkd = onImportToGkd,
            onCopyFeedback = onCopyFeedback,
        )
    } else if (!promptState.isProcessing) {
        WorkspacePromptEmptyGuide()
    }
}

@Composable
private fun WorkspacePromptIntro(snapshot: NormalizedSnapshot) {
    WorkspacePanelHeading(
        title = "外部 AI Prompt",
        subtitle = "无需配置模型：复制求助提示词到任意外部 AI，粘贴其回复后即可在本地解析、校验、自动纠偏并加入测试。",
    )
}

@Composable
private fun WorkspacePromptHelpCard(
    state: WorkspaceUiState,
    snapshot: NormalizedSnapshot,
    isFlow: Boolean,
    onCopyHelpPrompt: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val appName = snapshot.appInfo?.name?.trim()?.takeIf { it.isNotEmpty() }
        ?: snapshot.appId.trim().ifBlank { "未知应用" }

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
                text = if (isFlow) "多步流程求助" else "单步求助",
                color = tokens.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
            GkdStatusPill(
                text = if (isFlow) "多步" else "单步",
                tone = GkdPillTone.PRIMARY,
            )
        }
        Text(
            text = if (isFlow) {
                "流程：${state.flowName.trim().ifBlank { FLOW_DEFAULT_NAME }} · ${state.steps.size} 步 · 当前快照 #${snapshot.id}"
            } else {
                "上下文：$appName · ${shortActivityLabel(snapshot.activityId)} · " +
                    "${snapshot.screenWidth}x${snapshot.screenHeight} · " +
                    (state.pickResult?.pickedNode?.let { "目标节点 #${it.id} ${workspacePromptNodeLabel(it)}" }
                        ?: "尚未选择目标节点")
            },
            color = tokens.text2,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
        Text(
            text = if (isFlow) {
                "提示词将包含流程名/说明、步骤顺序与 preKeys、每步快照与选点、场景参数、节点树摘要以及点击/滑动硬约束。"
            } else {
                "提示词将包含应用/页面/分辨率、主目标与视觉摞、邻近文本与祖先节点、场景参数、端侧 Few-Shot 示例与点击/滑动硬约束。"
            },
            color = tokens.muted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontFamily = tokens.fontFamily,
        )
        GkdPrimaryButton(
            text = if (isFlow) "复制多步流程求助提示词" else "复制单步求助提示词",
            icon = GkdLucideIcons.Copy,
            onClick = onCopyHelpPrompt,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun WorkspacePromptPasteSection(
    promptState: WorkspacePromptState,
    onPasteTextChange: (String) -> Unit,
    onParseReply: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    GkdFilledTextField(
        value = promptState.pasteText,
        onValueChange = onPasteTextChange,
        label = "粘贴外部 AI 回复（JSON5 / Markdown 代码块）",
        placeholder = "示例：```json5\n{ candidates: [ ... ] }\n```",
        errorText = promptState.errorMessage,
        singleLine = false,
        minLines = 4,
        maxLines = 10,
        enabled = !promptState.isProcessing,
        monospace = true,
    )
    GkdPrimaryButton(
        text = if (promptState.isProcessing) "正在解析并校验…" else "解析并校验候选",
        icon = if (promptState.isProcessing) null else GkdLucideIcons.Sparkles,
        onClick = onParseReply,
        enabled = !promptState.isProcessing,
        modifier = Modifier.fillMaxWidth(),
    )
    promptState.statusMessage?.let { status ->
        GkdStatusPill(
            text = status,
            tone = GkdPillTone.PRIMARY,
        )
    }
}

@Composable
private fun WorkspacePromptStaticFailureCard(
    onCopyStaticFailurePrompt: () -> Unit,
    onDismissStaticFailure: () -> Unit,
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                GkdStatusPill(text = "静态校验未通过", tone = GkdPillTone.DANGER)
            }
            Text(
                text = "部分候选未通过本地静态校验（0 命中/错靶/语法错误）",
                color = tokens.danger,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
            Text(
                text = "可将静态失败诊断提示词复制回外部 AI，要求其按具体失败码修正后重新输出 JSON5。",
                color = tokens.text2,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontFamily = tokens.fontFamily,
            )
            GkdDangerButton(
                text = "复制静态失败诊断提示词",
                icon = GkdLucideIcons.Copy,
                onClick = onCopyStaticFailurePrompt,
                solid = true,
                modifier = Modifier.fillMaxWidth(),
            )
            GkdTonalButton(
                text = "关闭",
                icon = GkdLucideIcons.X,
                onClick = onDismissStaticFailure,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun WorkspacePromptCandidateList(
    state: WorkspaceUiState,
    promptState: WorkspacePromptState,
    isFlow: Boolean,
    onSelectCandidate: (String) -> Unit,
    onAddToTest: (String) -> Unit,
    onCopyJson5: (String) -> Unit,
    onImportToGkd: (String) -> Unit,
    onCopyFeedback: (List<WorkspaceFeedbackItem>) -> Unit,
) {
    val tokens = GkdTheme.tokens
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "候选列表（${promptState.results.size}）",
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
    val selectedId = promptState.selectedResult?.candidate?.id
    promptState.results.forEachIndexed { index, result ->
        WorkspaceAiCandidateCard(
            result = result,
            rank = index + 1,
            selected = result.candidate.id == selectedId,
            flowMode = isFlow,
            isImporting = state.isImportingToGkd,
            onSelect = { onSelectCandidate(result.candidate.id) },
            onAddToTest = { onAddToTest(result.candidate.id) },
            onCopyJson5 = { onCopyJson5(result.candidate.id) },
            onImportToGkd = { onImportToGkd(result.candidate.id) },
        )
    }
    WorkspaceFeedbackSection(
        results = promptState.results,
        flowMode = isFlow,
        snapshotId = state.activeSnapshotId,
        actionLabel = "复制测试反馈提示词",
        actionEnabled = true,
        onAction = onCopyFeedback,
    )
}

@Composable
private fun WorkspacePromptEmptyGuide() {
    val tokens = GkdTheme.tokens
    WorkspaceBlock(
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "外部 AI 免配置流程",
            color = tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
        )
        Text(
            text = "1. 点击「复制求助提示词」，粘贴到任意外部 AI；\n" +
                "2. 把外部 AI 返回的 JSON5/代码块粘贴到上方输入框；\n" +
                "3. 点击「解析并校验候选」，本地会依次解析、修复、静态验证并重排；\n" +
                "4. 点选候选即可在上方画布高亮命中/支持节点，并加入测试、复制 JSON5 或写入 GKD。",
            color = tokens.muted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = tokens.fontFamily,
        )
    }
}

@Composable
internal fun WorkspaceAiCandidateCard(
    result: WorkspaceAiCandidateResult,
    rank: Int,
    selected: Boolean,
    flowMode: Boolean,
    isImporting: Boolean,
    onSelect: () -> Unit,
    onAddToTest: () -> Unit,
    onCopyJson5: () -> Unit,
    onImportToGkd: () -> Unit,
) {
    val candidate = result.candidate
    val verification = result.verification
    val statusLabel = when {
        verification == null -> "流程候选"
        verification.status == AiVerificationStatus.PASS && verification.allRulesPass -> "静态通过"
        verification.status == AiVerificationStatus.PASS -> "部分通过"
        verification.status == AiVerificationStatus.UNKNOWN -> "待真机"
        else -> "静态未通过"
    }
    val statusTone = when {
        verification == null -> GkdPillTone.PRIMARY
        verification.status == AiVerificationStatus.PASS && verification.allRulesPass -> GkdPillTone.SUCCESS
        verification.status == AiVerificationStatus.PASS -> GkdPillTone.WARN
        verification.status == AiVerificationStatus.UNKNOWN -> GkdPillTone.WARN
        else -> GkdPillTone.DANGER
    }
    val selectors = remember(candidate) { collectAiCandidateSelectors(candidate) }
    val swipeSummaries = remember(candidate) { collectCandidateSwipeSummaries(candidate) }
    val summaryLine = if (verification == null) {
        formatAiVerificationSummary(null)
    } else {
        "${formatAiVerificationSummary(verification)} · 命中 ${verification.matchedNodeIds.size} 个节点"
    }

    WorkspaceBlock(
        selected = selected,
        onClick = onSelect,
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        WorkspaceAiCandidateHeader(
            candidate = candidate,
            rank = rank,
            selected = selected,
            statusLabel = statusLabel,
            statusTone = statusTone,
        )
        WorkspaceAiCandidateDetails(
            candidate = candidate,
            verification = verification,
            summaryLine = summaryLine,
            repaired = result.repaired,
            repairChanges = result.repairChanges,
            selectors = selectors,
            swipeSummaries = swipeSummaries,
            selected = selected,
            flowMode = flowMode,
        )
        WorkspaceAiCandidateActions(
            isImporting = isImporting,
            onAddToTest = onAddToTest,
            onCopyJson5 = onCopyJson5,
            onImportToGkd = onImportToGkd,
        )
    }
}

@Composable
private fun WorkspaceAiCandidateHeader(
    candidate: AiRuleCandidate,
    rank: Int,
    selected: Boolean,
    statusLabel: String,
    statusTone: GkdPillTone,
) {
    val tokens = GkdTheme.tokens
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        GkdStatusPill(
            text = "#$rank",
            tone = if (selected) GkdPillTone.PRIMARY else GkdPillTone.NEUTRAL,
        )
        Text(
            text = candidate.title.ifBlank { "未命名候选" },
            color = if (selected) tokens.onPrimarySoft else tokens.text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        GkdStatusPill(text = statusLabel, tone = statusTone)
    }
}

@Composable
private fun WorkspaceAiCandidateDetails(
    candidate: AiRuleCandidate,
    verification: AiCandidateVerification?,
    summaryLine: String,
    repaired: Boolean,
    repairChanges: List<String>,
    selectors: List<String>,
    swipeSummaries: List<WorkspaceSwipeSummary>,
    selected: Boolean,
    flowMode: Boolean,
) {
    val tokens = GkdTheme.tokens
    if (candidate.summary.isNotBlank()) {
        Text(
            text = candidate.summary,
            color = tokens.text2,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
    }
    Text(
        text = summaryLine,
        color = if (verification?.status == AiVerificationStatus.FAIL) {
            tokens.danger
        } else {
            tokens.muted
        },
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        fontFamily = tokens.fontFamily,
    )
    WorkspaceAiCandidateDiagnostics(verification = verification)
    if (candidate.risk.isNotBlank()) {
        Text(
            text = "风险：${candidate.risk}",
            color = tokens.muted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontFamily = tokens.fontFamily,
        )
    }
    if (repaired && repairChanges.isNotEmpty()) {
        Surface(
            shape = tokens.controlShape,
            color = tokens.warnSoft,
            border = BorderStroke(1.dp, tokens.warn.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "自动纠偏：${repairChanges.joinToString("；")}",
                color = tokens.warn,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.padding(8.dp),
            )
        }
    }
    WorkspaceAiCandidateSelectorSummary(selectors = selectors)
    WorkspaceAiCandidateSwipeSummary(swipeSummaries = swipeSummaries)
    if (selected) {
        GkdStatusPill(
            text = if (verification == null && flowMode) {
                "已选中：流程候选请在真机逐步验证"
            } else {
                "已选中：画布已同步高亮命中/支持节点"
            },
            tone = GkdPillTone.PRIMARY,
        )
    }
}

@Composable
private fun WorkspaceAiCandidateDiagnostics(verification: AiCandidateVerification?) {
    val tokens = GkdTheme.tokens
    if (verification == null) return
    if (verification.failureCodes.isNotEmpty()) {
        Text(
            text = "失败码：" + verification.failureCodes.joinToString(" / ") { it.wire },
            color = tokens.danger,
            fontSize = 11.5.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        )
    }
    verification.diagnostics.take(2).forEach { diagnostic ->
        Text(
            text = "• $diagnostic",
            color = if (verification.status == AiVerificationStatus.PASS) {
                tokens.muted
            } else {
                tokens.danger
            },
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontFamily = tokens.fontFamily,
        )
    }
}

@Composable
private fun WorkspaceAiCandidateSelectorSummary(selectors: List<String>) {
    val tokens = GkdTheme.tokens
    if (selectors.isEmpty()) return
    Text(
        text = "选择器",
        color = tokens.text2,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = tokens.fontFamily,
    )
    selectors.take(4).forEach { selector ->
        WorkspaceCodeBlock(text = selector, maxLines = 2)
    }
    if (selectors.size > 4) {
        Text(
            text = "…另有 ${selectors.size - 4} 条选择器",
            color = tokens.muted,
            fontSize = 11.5.sp,
            fontFamily = tokens.fontFamily,
        )
    }
}

@Composable
private fun WorkspaceAiCandidateSwipeSummary(swipeSummaries: List<WorkspaceSwipeSummary>) {
    val tokens = GkdTheme.tokens
    if (swipeSummaries.isEmpty()) return
    swipeSummaries.take(2).forEach { swipe ->
        val extras = buildString {
            swipe.actionDelay?.let { append(" · delay=${it}ms") }
            swipe.actionCd?.let { append(" · cd=${it}ms") }
        }
        Surface(
            shape = tokens.controlShape,
            color = tokens.warnSoft,
            border = BorderStroke(1.dp, tokens.warn.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "滑动：action=${swipe.action} · swipeArg=${swipe.swipeArgJson}$extras",
                color = tokens.warn,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(8.dp),
            )
        }
    }
}

@Composable
private fun WorkspaceAiCandidateActions(
    isImporting: Boolean,
    onAddToTest: () -> Unit,
    onCopyJson5: () -> Unit,
    onImportToGkd: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        GkdTonalButton(
            text = "加入测试",
            icon = GkdLucideIcons.ListChecks,
            onClick = onAddToTest,
            enabled = !isImporting,
            compact = true,
            modifier = Modifier.weight(1f),
        )
        GkdTonalButton(
            text = "复制 JSON5",
            icon = GkdLucideIcons.Copy,
            onClick = onCopyJson5,
            enabled = !isImporting,
            compact = true,
            modifier = Modifier.weight(1f),
        )
    }
    GkdPrimaryButton(
        text = if (isImporting) "正在写入 GKD…" else "写入 GKD 本地规则",
        icon = GkdLucideIcons.Download,
        onClick = onImportToGkd,
        enabled = !isImporting,
        compact = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun WorkspaceFeedbackSection(
    results: List<WorkspaceAiCandidateResult>,
    flowMode: Boolean,
    snapshotId: Long?,
    actionLabel: String,
    actionEnabled: Boolean,
    onAction: (List<WorkspaceFeedbackItem>) -> Unit,
) {
    if (results.isEmpty()) return
    val tokens = GkdTheme.tokens
    val resultKey = results.joinToString("|") { it.candidate.id }
    var checkedIds by remember(resultKey) { mutableStateOf(emptySet<String>()) }
    var selectedOptions by remember(resultKey) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var notes by remember(resultKey) { mutableStateOf<Map<String, String>>(emptyMap()) }

    WorkspaceBlock(
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "批量测试反馈",
            color = tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
        )
        Text(
            text = "勾选真机测试过的候选，选择结果（有效 / 无效 / 误触 / 滑动偏短偏长方向错等）并可选填备注。",
            color = tokens.muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
        results.forEachIndexed { index, result ->
            val candidate = result.candidate
            WorkspaceFeedbackRow(
                candidate = candidate,
                index = index,
                checked = candidate.id in checkedIds,
                selectedValue = selectedOptions[candidate.id],
                note = notes[candidate.id].orEmpty(),
                onCheckedChange = { isChecked ->
                    checkedIds = if (isChecked) {
                        checkedIds + candidate.id
                    } else {
                        checkedIds - candidate.id
                    }
                },
                onSelectOption = { value ->
                    selectedOptions = selectedOptions + (candidate.id to value)
                },
                onNoteChange = { value ->
                    notes = notes + (candidate.id to value)
                },
            )
        }
        GkdPrimaryButton(
            text = "$actionLabel（已选 ${checkedIds.size} 条）",
            icon = GkdLucideIcons.ClipboardCopy,
            onClick = {
                val items = results
                    .filter { it.candidate.id in checkedIds }
                    .map { result ->
                        val candidate = result.candidate
                        val options = feedbackOptionsForCandidate(candidate)
                        val value = selectedOptions[candidate.id].orEmpty()
                        val option = options.firstOrNull { it.value == value }
                            ?: options.firstOrNull { it.value == "not-triggered" }
                            ?: options.first()
                        WorkspaceFeedbackItem(
                            candidate = candidate,
                            option = option,
                            note = notes[candidate.id].orEmpty().trim(),
                            flowMode = flowMode,
                            snapshotId = snapshotId,
                            staticValidation = result.verification?.status?.wire,
                        )
                    }
                onAction(items)
            },
            enabled = actionEnabled && checkedIds.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun WorkspaceFeedbackRow(
    candidate: AiRuleCandidate,
    index: Int,
    checked: Boolean,
    selectedValue: String?,
    note: String,
    onCheckedChange: (Boolean) -> Unit,
    onSelectOption: (String) -> Unit,
    onNoteChange: (String) -> Unit,
) {
    val tokens = GkdTheme.tokens
    val options = remember(candidate) { feedbackOptionsForCandidate(candidate) }
    val currentValue = selectedValue
        ?: options.firstOrNull { it.value == "not-triggered" }?.value
        ?: options.first().value
    val currentOption = options.firstOrNull { it.value == currentValue } ?: options.first()
    var menuExpanded by remember(candidate.id) { mutableStateOf(false) }

    Surface(
        shape = tokens.controlShape,
        color = tokens.surface,
        border = BorderStroke(1.dp, tokens.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                )
                Text(
                    text = "#${index + 1} ${candidate.title.ifBlank { "未命名候选" }}",
                    color = tokens.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                GkdStatusPill(
                    text = if (candidateHasSwipeRule(candidate)) "滑动" else "点击",
                    tone = if (candidateHasSwipeRule(candidate)) GkdPillTone.WARN else GkdPillTone.PRIMARY,
                )
            }
            if (checked) {
                WorkspaceFeedbackOptionPicker(
                    options = options,
                    currentOption = currentOption,
                    menuExpanded = menuExpanded,
                    onMenuExpandedChange = { menuExpanded = it },
                    onSelectOption = onSelectOption,
                )
                GkdFilledTextField(
                    value = note,
                    onValueChange = onNoteChange,
                    placeholder = "测试备注（可选，如停在哪一步/哪个页面）",
                    singleLine = true,
                )
            }
        }
    }
}

@Composable
private fun WorkspaceFeedbackOptionPicker(
    options: List<WorkspaceFeedbackOption>,
    currentOption: WorkspaceFeedbackOption,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onSelectOption: (String) -> Unit,
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        GkdTonalButton(
            text = currentOption.label,
            icon = GkdLucideIcons.ListChecks,
            onClick = { onMenuExpandedChange(true) },
            compact = true,
            modifier = Modifier.fillMaxWidth(),
        )
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { onMenuExpandedChange(false) },
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = {
                        onMenuExpandedChange(false)
                        onSelectOption(option.value)
                    },
                )
            }
        }
    }
}

private fun workspacePromptNodeLabel(node: NormalizedSnapshotNode): String {
    val text = node.attr.text?.trim()?.takeIf { it.isNotEmpty() }
        ?: node.attr.desc?.trim()?.takeIf { it.isNotEmpty() }
    return text ?: node.attr.name.substringAfterLast('.')
}
