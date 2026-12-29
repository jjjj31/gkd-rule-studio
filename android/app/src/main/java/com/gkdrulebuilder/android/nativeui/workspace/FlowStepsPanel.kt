package com.gkdrulebuilder.android.nativeui.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.flow.FlowStepActionKind
import com.gkdrulebuilder.android.domain.flow.collectFlowStepTransitionHints
import com.gkdrulebuilder.android.domain.flow.formatFlowStepActionBadge
import com.gkdrulebuilder.android.domain.rules.RuleSettingsPreset
import com.gkdrulebuilder.android.domain.rules.formatPositionSummary
import com.gkdrulebuilder.android.nativeui.design.GkdFilledTextField
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import com.gkdrulebuilder.android.nativeui.shortActivityLabel

@Composable
fun FlowStepRail(
    steps: List<FlowWorkspaceStep>,
    activeStepId: String?,
    isLoading: Boolean,
    canAddStep: Boolean,
    onSelectStep: (String) -> Unit,
    onAddStep: () -> Unit,
    onRemoveStep: (String) -> Unit,
    onMoveStepUp: (String) -> Unit,
    onMoveStepDown: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val transitionHints = remember(steps) {
        collectFlowStepTransitionHints(steps.map { it.toFlowStepInput() })
    }
    Surface(
        shape = tokens.controlShape,
        color = tokens.surface2,
        border = BorderStroke(1.dp, tokens.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (steps.isEmpty()) {
                    Text(
                        text = if (isLoading) "正在载入流程步骤…" else "还没有步骤，点右侧 + 在当前快照上添加",
                        color = tokens.muted,
                        fontSize = 11.5.sp,
                        fontFamily = tokens.fontFamily,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        steps.forEachIndexed { index, step ->
                            FlowStepChip(
                                step = step,
                                index = index,
                                selected = step.id == activeStepId,
                                canMoveUp = index > 0,
                                canMoveDown = index < steps.lastIndex,
                                onSelect = { onSelectStep(step.id) },
                                onMoveUp = { onMoveStepUp(step.id) },
                                onMoveDown = { onMoveStepDown(step.id) },
                                onRemove = { onRemoveStep(step.id) },
                            )
                        }
                    }
                }
                GkdTonalButton(
                    text = "加步",
                    icon = GkdLucideIcons.Plus,
                    onClick = onAddStep,
                    enabled = canAddStep,
                    compact = true,
                    emphasized = true,
                )
            }
            if (transitionHints.isNotEmpty()) {
                Text(
                    text = transitionHints.first().message,
                    color = tokens.muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun FlowStepChip(
    step: FlowWorkspaceStep,
    index: Int,
    selected: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onSelect: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.controlShape
    val candidate = step.selectedCandidate
    Surface(
        shape = shape,
        color = if (selected) tokens.primarySoft else tokens.surface,
        contentColor = if (selected) tokens.onPrimarySoft else tokens.text,
        border = BorderStroke(1.dp, if (selected) tokens.primary else tokens.border),
        modifier = Modifier.widthIn(min = 190.dp, max = 250.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(tokens.controlShape)
                    .clickable(onClick = onSelect),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (selected) tokens.primary else tokens.surface3,
                    contentColor = if (selected) tokens.onPrimary else tokens.text2,
                ) {
                    Text(
                        text = "${index + 1}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = flowStepDisplayTitle(step, index),
                        color = if (selected) tokens.onPrimarySoft else tokens.text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val badge = formatFlowStepActionBadge(step.toFlowStepInput())
                    Text(
                        text = buildString {
                            append(badge.label)
                            append(" · ")
                            append(if (candidate != null) "已选 ${candidate.risk.finalScore}" else "待选")
                            append(" · 快照 #${step.snapshotId}")
                        },
                        color = if (selected) tokens.onPrimarySoft.copy(alpha = 0.82f) else tokens.muted,
                        fontSize = 10.5.sp,
                        fontFamily = tokens.fontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowMiniButton(label = "上移", enabled = canMoveUp, onClick = onMoveUp)
                FlowMiniButton(label = "下移", enabled = canMoveDown, onClick = onMoveDown)
                FlowMiniButton(label = "删除", enabled = true, danger = true, onClick = onRemove)
            }
        }
    }
}

@Composable
private fun FlowMiniButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    danger: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.chipShape
    val contentColor = when {
        !enabled -> tokens.muted.copy(alpha = 0.55f)
        danger -> tokens.danger
        else -> tokens.text2
    }
    Surface(
        shape = shape,
        color = if (danger && enabled) tokens.dangerSoft else tokens.surface,
        border = BorderStroke(
            1.dp,
            when {
                !enabled -> tokens.border.copy(alpha = 0.5f)
                danger -> tokens.danger.copy(alpha = 0.4f)
                else -> tokens.border
            },
        ),
        modifier = modifier
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Text(
            text = label,
            color = contentColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun FlowStepsTabContent(
    state: WorkspaceUiState,
    onFlowNameChange: (String) -> Unit,
    onFlowDescChange: (String) -> Unit,
    onSelectStep: (String) -> Unit,
    onUpdateStepTitle: (String, String) -> Unit,
    onUpdateStepNote: (String, String) -> Unit,
    onStepScenarioChange: (String, RuleSettingsPreset) -> Unit,
    onRemoveStep: (String) -> Unit,
    onMoveStepUp: (String) -> Unit,
    onMoveStepDown: (String) -> Unit,
    onAddFlowToTest: () -> Unit,
    onCopyFlowJson5: () -> Unit,
    onImportFlowToGkd: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val exportGate = state.flowExportValidation
    val selectedCount = state.steps.count { it.selectedCandidate != null }
    val missingIndices = state.steps.mapIndexedNotNull { index, step ->
        if (step.selectedCandidate == null) index + 1 else null
    }

    WorkspacePanelHeading(
        title = "流程步骤",
        subtitle = "先选步骤，再在对应快照画布里选控件；每步会保存自己的候选 selector，流程按当前步骤顺序生成 preKeys 依赖链。",
    )

    GkdFilledTextField(
        value = state.flowName,
        onValueChange = onFlowNameChange,
        label = "流程名称 *",
        singleLine = true,
        errorText = if (state.flowName.isBlank()) {
            "请填写流程名称；为空时预览会显示为「未命名流程」且无法复制/写入。"
        } else {
            null
        },
    )
    GkdFilledTextField(
        value = state.flowDesc,
        onValueChange = onFlowDescChange,
        label = "流程说明（可选）",
        singleLine = false,
        minLines = 2,
        maxLines = 4,
    )

    WorkspaceBlock(
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "步骤进度：$selectedCount / ${state.steps.size} 已选择候选",
            color = tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
        )
        Text(
            text = when {
                state.steps.isEmpty() -> "尚未添加步骤，请点顶部步骤轨的「+ 加步」在当前快照上添加步骤。"
                missingIndices.isEmpty() -> "全部步骤已选择候选规则，可复制流程 JSON5 或写入 GKD。"
                else -> "未选候选：步骤 ${missingIndices.joinToString("、")}；预览与写入时会跳过这些步骤。"
            },
            color = tokens.muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
    }

    if (!exportGate.canExport && (state.flowDraft != null || exportGate.blockedStepId != null)) {
        Surface(
            shape = tokens.controlShape,
            color = tokens.dangerSoft,
            border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "${exportGate.message ?: "流程尚未准备完成"}。点击下方操作将自动定位到首个待修正字段，修正后即可复制、测试或写入 GKD。",
                color = tokens.danger,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.padding(10.dp),
            )
        }
    }

    val transitionHintsByStepId = remember(state.steps) {
        collectFlowStepTransitionHints(state.steps.map { it.toFlowStepInput() })
            .associateBy { it.stepId }
    }

    state.steps.forEachIndexed { index, step ->
        val candidate = step.selectedCandidate
        val active = step.id == state.activeStepId
        val blocked = exportGate.blockedStepId == step.id
        val actionBadge = formatFlowStepActionBadge(step.toFlowStepInput())
        val transitionHint = transitionHintsByStepId[step.id]
        WorkspaceBlock(
            selected = active && !blocked,
            onClick = { onSelectStep(step.id) },
            padding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "${index + 1}. ${flowStepDisplayTitle(step, index)}",
                    color = tokens.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                GkdStatusPill(
                    text = actionBadge.label,
                    tone = when (actionBadge.kind) {
                        FlowStepActionKind.SWIPE -> GkdPillTone.WARN
                        FlowStepActionKind.POSITION -> GkdPillTone.SUCCESS
                        FlowStepActionKind.CLICK -> GkdPillTone.PRIMARY
                    },
                )
                GkdStatusPill(
                    text = candidate?.let { "score ${it.risk.finalScore}" } ?: "待选",
                    tone = when {
                        blocked -> GkdPillTone.DANGER
                        candidate != null -> GkdPillTone.SUCCESS
                        else -> GkdPillTone.DANGER
                    },
                )
            }
            Text(
                text = "快照 #${step.snapshotId} · ${flowSnapshotLabel(step.snapshot, step.snapshotId)}",
                color = tokens.muted,
                fontSize = 11.5.sp,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            WorkspaceCodeBlock(
                text = candidate?.rule?.matches?.joinToString(" && ") ?: "未选择 selector",
                maxLines = 2,
            )
            if (transitionHint != null) {
                Text(
                    text = "过渡提示：${transitionHint.message}",
                    color = tokens.warn,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
            if (blocked) {
                val blockedKindLabel = when (exportGate.blockedStepKind) {
                    FlowStepActionKind.POSITION -> "点击偏移坐标"
                    FlowStepActionKind.SWIPE -> "滑动轨迹"
                    else -> "动作配置"
                }
                Text(
                    text = "该步骤${blockedKindLabel}存在硬错误，需修正后才能复制、测试或写入。",
                    color = tokens.danger,
                    fontSize = 11.5.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
            if (active) {
                Text(
                    text = "当前编辑步骤",
                    color = tokens.primary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                )
            }
        }
    }

    val activeStep = state.activeFlowStep
    if (activeStep != null) {
        val activeIndex = state.steps.indexOfFirst { it.id == activeStep.id }
        val stepPresets = presetsForActionMode(activeStep.actionMode)
        val currentPreset = stepPresets.firstOrNull { it.id == activeStep.scenarioId }
        var scenarioMenuExpanded by remember(activeStep.id, activeStep.actionMode) {
            mutableStateOf(false)
        }
        WorkspaceBlock(
            padding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "正在编辑：${flowStepDisplayTitle(activeStep, activeIndex)}",
                    color = tokens.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowMiniButton(
                    label = "上移",
                    enabled = activeIndex > 0,
                    onClick = { onMoveStepUp(activeStep.id) },
                )
                FlowMiniButton(
                    label = "下移",
                    enabled = activeIndex >= 0 && activeIndex < state.steps.lastIndex,
                    onClick = { onMoveStepDown(activeStep.id) },
                )
                FlowMiniButton(
                    label = "删除",
                    enabled = true,
                    danger = true,
                    onClick = { onRemoveStep(activeStep.id) },
                )
            }
            GkdFilledTextField(
                value = activeStep.title,
                onValueChange = { onUpdateStepTitle(activeStep.id, it) },
                label = "步骤名称（可选，默认显示「步骤 N」）",
                singleLine = true,
            )
            GkdFilledTextField(
                value = activeStep.note,
                onValueChange = { onUpdateStepNote(activeStep.id, it) },
                label = "步骤说明（可选）",
                singleLine = false,
                minLines = 2,
                maxLines = 3,
            )
            Text(
                text = "单步场景覆盖 *",
                color = tokens.muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                GkdTonalButton(
                    text = currentPreset?.label ?: activeStep.scenarioId,
                    icon = GkdLucideIcons.SlidersHorizontal,
                    onClick = { scenarioMenuExpanded = true },
                    compact = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                DropdownMenu(
                    expanded = scenarioMenuExpanded,
                    onDismissRequest = { scenarioMenuExpanded = false },
                ) {
                    stepPresets.forEach { preset ->
                        DropdownMenuItem(
                            text = { Text(preset.label) },
                            onClick = {
                                scenarioMenuExpanded = false
                                onStepScenarioChange(activeStep.id, preset)
                            },
                        )
                    }
                }
            }
            Text(
                text = "该步骤动作：${if (activeStep.actionMode == ACTION_MODE_SWIPE) "滑动" else "点击"}；可在顶部「点击 / 滑动」切换当前步骤动作后选择对应场景。",
                color = tokens.muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontFamily = tokens.fontFamily,
            )
            val settings = activeStep.ruleSettings
            Text(
                text = "规则组：${settings.groupName.ifBlank { "未设置" }} · action=${settings.action ?: "clickCenter"} · " +
                    "matchTime=${formatFlowOptional(settings.matchTime, "ms")} · " +
                    "actionMaximum=${settings.actionMaximum?.toString() ?: "不限"} · " +
                    "actionCd=${formatFlowOptional(settings.actionCd, "ms")}",
                color = tokens.muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontFamily = tokens.fontFamily,
            )
            Text(
                text = if (activeIndex <= 0) {
                    "前置依赖：第 1 步无前置依赖。"
                } else {
                    "前置依赖：默认依赖前面所有步骤，装配时自动生成 preKeys 链（第 ${activeIndex + 1} 步为 [${(1..activeIndex).joinToString(", ")}]）。"
                },
                color = tokens.muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontFamily = tokens.fontFamily,
            )
            if (activeStep.actionMode == ACTION_MODE_SWIPE) {
                val draft = activeStep.swipeDraft
                    ?: activeStep.ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)
                val durationLabel = draft?.let(::swipeDurationText)?.ifBlank { "?" } ?: "?"
                Text(
                    text = "滑动轨迹：${draft?.anchor?.wire ?: "screen"} · ${draft?.direction?.wire ?: "custom"} · ${durationLabel}ms；可切回画布下方微调。",
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = tokens.fontFamily,
                )
            } else if (activeStep.isPositionMode) {
                val posDraft = activeStep.ruleSettings.positionDraft
                val posSummary = posDraft?.let {
                    formatPositionSummary(it.position, activeStep.snapshot, activeStep.pickResult?.pickedNode)
                } ?: "未配置坐标"
                Text(
                    text = "点击偏移：$posSummary；可在画布拖动红环放大镜或用下方控制栏微调。",
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }
    }

    WorkspaceBlock(
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "流程预览（JSON5）",
                color = tokens.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
            state.flowDraft?.groups?.firstOrNull()?.rules?.size?.let { count ->
                GkdStatusPill(text = "$count 条规则", tone = GkdPillTone.PRIMARY)
            }
        }
        if (state.flowPreview.isNotBlank()) {
            WorkspaceCodeBlock(text = state.flowPreview)
        } else {
            Text(
                text = "尚未选择步骤规则。请为至少一个步骤在画布上选点并选择候选规则。",
                color = tokens.muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontFamily = tokens.fontFamily,
            )
        }
        GkdPrimaryButton(
            text = if (state.isImportingToGkd) "正在写入 GKD…" else "写入 GKD 本地规则",
            icon = GkdLucideIcons.Download,
            onClick = onImportFlowToGkd,
            enabled = state.canImportFlowToGkd,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            GkdTonalButton(
                text = "加入测试",
                icon = GkdLucideIcons.ListChecks,
                onClick = onAddFlowToTest,
                enabled = state.canCopyFlowJson5 && !state.isImportingToGkd,
                compact = true,
                modifier = Modifier.weight(1f),
            )
            GkdTonalButton(
                text = "复制流程 JSON5",
                icon = GkdLucideIcons.Copy,
                onClick = onCopyFlowJson5,
                enabled = state.canCopyFlowJson5,
                compact = true,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = "「加入测试」会把整条流程实时同步到 GKD 测试集合；写入时会自动检测重名规则组并顺延命名，流程步骤按当前顺序生成 preKeys 依赖链。",
            color = tokens.muted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontFamily = tokens.fontFamily,
        )
    }
}

private fun flowStepDisplayTitle(
    step: FlowWorkspaceStep,
    index: Int,
): String = step.title.trim().ifEmpty { "步骤 ${index + 1}" }

private fun flowSnapshotLabel(
    snapshot: NormalizedSnapshot?,
    snapshotId: Long,
): String {
    if (snapshot == null) return "快照 #$snapshotId"
    val appName = snapshot.appInfo?.name?.trim().orEmpty()
    val activity = snapshot.activityId?.let(::shortActivityLabel).orEmpty()
    return listOf(appName, activity)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
        .ifBlank { snapshot.sourceName.ifBlank { "快照 #$snapshotId" } }
}

private fun formatFlowOptional(
    value: Int?,
    unit: String = "",
): String = value?.let { "$it$unit" } ?: "不限"
