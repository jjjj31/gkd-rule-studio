package com.gkdrulebuilder.android.nativeui.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.nodeLabel
import com.gkdrulebuilder.android.domain.rules.ClickPositionAnchor
import com.gkdrulebuilder.android.domain.rules.ClickPositionDraftConfig
import com.gkdrulebuilder.android.domain.rules.GkdPositionEvaluation
import com.gkdrulebuilder.android.domain.rules.PositionSoftWarning
import com.gkdrulebuilder.android.domain.rules.formatPositionSummary
import com.gkdrulebuilder.android.nativeui.design.GkdDangerButton
import com.gkdrulebuilder.android.nativeui.design.GkdFilledTextField
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentOption
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentedControl
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import kotlin.math.roundToInt

private val HORIZONTAL_AXIS_KEYS = listOf("left", "right", "x")
private val VERTICAL_AXIS_KEYS = listOf("top", "bottom", "y")

/**
 * 定稿 D 的 3 行紧凑点击偏移控制栏：
 * - 第 1 行：锚点摘要标签 + `+ 加特征` + `关闭偏移`（仅停用开关，保留草稿）
 * - 第 2 行：人类可读坐标摘要 + `按节点 | 按屏幕` 基准切换（锁落点像素不跳变）
 * - 第 3 行：`← ↑ ↓ →`（±2px 微调键）+ 实时 `(x, y)` 读数 + 折叠式「高级表达式」编辑区
 */
@Composable
fun ClickPositionBar(
    snapshot: NormalizedSnapshot,
    anchorNode: NormalizedSnapshotNode?,
    draft: ClickPositionDraftConfig,
    evaluation: GkdPositionEvaluation?,
    fieldErrors: Map<String, String>,
    hardErrors: List<String>,
    softWarnings: List<PositionSoftWarning>,
    focusErrorTrigger: Int,
    repickAnchorArmed: Boolean,
    addFeatureArmed: Boolean,
    extraFeatures: List<ExtraFeatureChipItem>,
    preservesLongClickAction: Boolean,
    onToggleAddFeature: () -> Unit,
    onRemoveExtraFeature: (Int) -> Unit,
    onDisableOffset: () -> Unit,
    onSwitchAnchor: (ClickPositionAnchor) -> Unit,
    onNudge: (Int, Int) -> Unit,
    onExpressionChange: (axis: String, key: String, value: String) -> Unit,
    onSwitchAxisKey: (axis: String, newKey: String) -> Unit,
    modifier: Modifier = Modifier,
    allowAddFeature: Boolean = true,
    showDisableButton: Boolean = true,
    disableLabel: String = "关闭偏移",
    isDisableActionDestructive: Boolean = true,
) {
    val tokens = GkdTheme.tokens
    val axisKeys = resolveClickPositionAxisKeys(draft)
    val summary = remember(draft.position, snapshot.id, anchorNode?.id) {
        formatPositionSummary(draft.position, snapshot, anchorNode)
    }
    val usesRandom = remember(draft.position) { positionExpressionUsesRandom(draft.position) }
    val isLegacyCustom = remember(draft.position, draft.anchor) {
        draft.anchor == ClickPositionAnchor.CUSTOM || isLegacyCustomOrRandomPosition(draft.position)
    }
    var advancedExpanded by remember(snapshot.id) { mutableStateOf(false) }
    var pendingFocusKey by remember(snapshot.id) { mutableStateOf<String?>(null) }
    val horizontalFocus = remember { FocusRequester() }
    val verticalFocus = remember { FocusRequester() }

    LaunchedEffect(focusErrorTrigger) {
        if (focusErrorTrigger <= 0) return@LaunchedEffect
        val targetKey = when {
            fieldErrors["horizontal"] != null -> "horizontal"
            fieldErrors["vertical"] != null -> "vertical"
            hardErrors.isNotEmpty() -> "horizontal"
            else -> null
        } ?: return@LaunchedEffect
        advancedExpanded = true
        pendingFocusKey = targetKey
    }

    LaunchedEffect(pendingFocusKey, advancedExpanded) {
        val targetKey = pendingFocusKey ?: return@LaunchedEffect
        if (!advancedExpanded) return@LaunchedEffect
        val requester = if (targetKey == "vertical") verticalFocus else horizontalFocus
        runCatching { requester.requestFocus() }
        pendingFocusKey = null
    }

    val anchorLabel = anchorNode?.let { node ->
        nodeLabel(node).ifBlank { "节点 #${node.id}" }
    } ?: "未选锚点"

    val pixelLabel = when {
        evaluation != null && evaluation.inBounds ->
            "(${evaluation.x.roundToInt()}, ${evaluation.y.roundToInt()})"

        evaluation != null && !evaluation.inBounds ->
            "越界 (${evaluation.x.roundToInt()}, ${evaluation.y.roundToInt()})"

        else -> "待修正"
    }

    Surface(
        shape = tokens.controlShape,
        color = tokens.surface,
        border = BorderStroke(1.dp, tokens.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 第 1 行：锚点名独占整行，保证 360dp 窄屏完整展示不截断
            Text(
                text = when {
                    addFeatureArmed -> "添加补充特征：拖动蓝环放大镜选特征节点"
                    repickAnchorArmed -> "改锚点：拖动蓝环放大镜重选稳定容器/文字（落点已锁）"
                    else -> "锚点：$anchorLabel"
                },
                color = when {
                    repickAnchorArmed || addFeatureArmed -> tokens.primary
                    else -> tokens.text
                },
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )

            // 操作行：+ 加特征 与 关闭偏移 / 恢复 AI 原坐标
            if (allowAddFeature || showDisableButton) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (allowAddFeature) {
                        FeatureAddToggle(
                            armed = addFeatureArmed,
                            enabled = addFeatureArmed || extraFeatures.size < MAX_EXTRA_FEATURE_NODES,
                            onClick = onToggleAddFeature,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (showDisableButton) {
                        if (isDisableActionDestructive) {
                            GkdDangerButton(
                                text = disableLabel,
                                onClick = onDisableOffset,
                                compact = true,
                            )
                        } else {
                            GkdTonalButton(
                                text = disableLabel,
                                onClick = onDisableOffset,
                                compact = true,
                                emphasized = true,
                            )
                        }
                    }
                }
            }

            // 额外特征芯片（若已添加）
            FeatureChipsRow(
                extraFeatures = extraFeatures,
                onRemoveExtraFeature = onRemoveExtraFeature,
            )

            // 第 2 块：人话坐标摘要独占一行 + 下方实时像素 (x, y) 与 按节点 | 按屏幕
            Surface(
                shape = tokens.controlShape,
                color = tokens.surface2,
                border = BorderStroke(1.dp, tokens.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = summary,
                        color = tokens.text,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = tokens.fontFamily,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = pixelLabel,
                            color = if (evaluation == null || !evaluation.inBounds) tokens.danger else tokens.text2,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        GkdSegmentedControl(
                            options = listOf(
                                GkdSegmentOption(ClickPositionAnchor.NODE, "按节点"),
                                GkdSegmentOption(ClickPositionAnchor.SCREEN, "按屏幕"),
                            ),
                            selected = draft.anchor,
                            onSelect = onSwitchAnchor,
                            compact = true,
                        )
                    }
                }
            }

            // 历史 custom / random / longClickCenter 预览提示
            if (isLegacyCustom || preservesLongClickAction) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (usesRandom) {
                        GkdStatusPill(
                            text = "含 random（按 0.5 预览，拖动准星将转为标准公式）",
                            tone = GkdPillTone.WARN,
                        )
                    } else if (isLegacyCustom) {
                        GkdStatusPill(
                            text = "自定义表达式（拖动准星将转为标准公式）",
                            tone = GkdPillTone.NEUTRAL,
                        )
                    }
                    if (preservesLongClickAction) {
                        GkdStatusPill(
                            text = "保留 longClickCenter 动作",
                            tone = GkdPillTone.PRIMARY,
                        )
                    }
                }
            }

            // 第 3 行：±2px 微调键 + 高级表达式折叠开关
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    NudgeKeyButton(label = "←", onClick = { onNudge(-2, 0) })
                    NudgeKeyButton(label = "↑", onClick = { onNudge(0, -2) })
                    NudgeKeyButton(label = "↓", onClick = { onNudge(0, 2) })
                    NudgeKeyButton(label = "→", onClick = { onNudge(2, 0) })
                }
                GkdTonalButton(
                    text = if (advancedExpanded) "收起表达式 ▲" else "高级表达式 ▼",
                    onClick = { advancedExpanded = !advancedExpanded },
                    compact = true,
                    emphasized = advancedExpanded || fieldErrors.isNotEmpty(),
                )
            }

            // 硬错误拦截条
            if (hardErrors.isNotEmpty()) {
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.dangerSoft,
                    border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "需要修正（修正前无法复制、测试或写入 GKD）",
                            color = tokens.danger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                        )
                        hardErrors.take(3).forEach { error ->
                            Text(
                                text = "• $error",
                                color = tokens.danger,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                fontFamily = tokens.fontFamily,
                            )
                        }
                    }
                }
            }

            // 软警示提示（紧凑展示前 2 条 + GKD 轨迹提示）
            if (softWarnings.isNotEmpty() && hardErrors.isEmpty()) {
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.warnSoft,
                    border = BorderStroke(1.dp, tokens.warn.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        softWarnings.take(2).forEach { warning ->
                            Text(
                                text = "• ${warning.label}：${warning.reason}",
                                color = tokens.text2,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                fontFamily = tokens.fontFamily,
                            )
                        }
                    }
                }
            }

            // 折叠式高级坐标表达式编辑区（支持直接编辑 left/right/x 与 top/bottom/y）
            if (advancedExpanded) {
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.surface2,
                    border = BorderStroke(1.dp, tokens.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AxisKeySelectorRow(
                            title = "水平轴键 *",
                            keys = HORIZONTAL_AXIS_KEYS,
                            selectedKey = axisKeys.horizontalKey,
                            onSelectKey = { key -> onSwitchAxisKey("horizontal", key) },
                        )
                        GkdFilledTextField(
                            value = clickPositionCoordText(draft.position.value(axisKeys.horizontalKey)),
                            onValueChange = { value ->
                                onExpressionChange("horizontal", axisKeys.horizontalKey, value)
                            },
                            label = "水平坐标（${axisKeys.horizontalKey}）*",
                            placeholder = if (axisKeys.horizontalKey == "x") "screenWidth * 0.5" else "width * 0.5",
                            errorText = fieldErrors["horizontal"],
                            singleLine = true,
                            monospace = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(horizontalFocus),
                        )

                        AxisKeySelectorRow(
                            title = "垂直轴键 *",
                            keys = VERTICAL_AXIS_KEYS,
                            selectedKey = axisKeys.verticalKey,
                            onSelectKey = { key -> onSwitchAxisKey("vertical", key) },
                        )
                        GkdFilledTextField(
                            value = clickPositionCoordText(draft.position.value(axisKeys.verticalKey)),
                            onValueChange = { value ->
                                onExpressionChange("vertical", axisKeys.verticalKey, value)
                            },
                            label = "垂直坐标（${axisKeys.verticalKey}）*",
                            placeholder = if (axisKeys.verticalKey == "y") "screenHeight * 0.5" else "height * 0.5",
                            errorText = fieldErrors["vertical"],
                            singleLine = true,
                            monospace = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(verticalFocus),
                        )

                        Text(
                            text = "可用变量：left / top / right / bottom / width / height / screenWidth / screenHeight / random，仅支持 + - * / % 四则运算与括号。",
                            color = tokens.muted,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NudgeKeyButton(
    label: String,
    onClick: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.controlShape
    Surface(
        shape = shape,
        color = tokens.surface2,
        border = BorderStroke(1.dp, tokens.border),
        modifier = Modifier
            .size(width = 30.dp, height = 28.dp)
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = tokens.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = tokens.fontFamily,
            )
        }
    }
}

@Composable
private fun AxisKeySelectorRow(
    title: String,
    keys: List<String>,
    selectedKey: String,
    onSelectKey: (String) -> Unit,
) {
    val tokens = GkdTheme.tokens
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = title,
            color = tokens.muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
        )
        keys.forEach { key ->
            val selected = key == selectedKey
            val shape = tokens.chipShape
            Surface(
                shape = shape,
                color = if (selected) tokens.primarySoft else tokens.surface,
                border = BorderStroke(1.dp, if (selected) tokens.primary else tokens.border),
                modifier = Modifier
                    .clip(shape)
                    .clickable { onSelectKey(key) },
            ) {
                Text(
                    text = key,
                    color = if (selected) tokens.onPrimarySoft else tokens.text2,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}
