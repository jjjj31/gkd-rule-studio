package com.gkdrulebuilder.android.nativeui.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.nodeLabel
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateAnchor
import com.gkdrulebuilder.android.domain.swipe.SwipeDirectionPreset
import com.gkdrulebuilder.android.domain.swipe.SwipeDraftConfig
import com.gkdrulebuilder.android.domain.swipe.SwipeSoftWarning
import com.gkdrulebuilder.android.nativeui.design.GkdFilledTextField
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentOption
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentedControl
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton

private val SWIPE_DIRECTION_BUTTONS = listOf(
    SwipeDirectionPreset.UP to "↑ 上滑",
    SwipeDirectionPreset.DOWN to "↓ 下滑",
    SwipeDirectionPreset.LEFT to "← 左滑",
    SwipeDirectionPreset.RIGHT to "→ 右滑",
)

@Composable
fun SwipeTrajectoryBar(
    snapshot: NormalizedSnapshot,
    triggerNode: NormalizedSnapshotNode?,
    draft: SwipeDraftConfig,
    fieldErrors: Map<String, String>,
    hardErrors: List<String>,
    softWarnings: List<SwipeSoftWarning>,
    focusErrorTrigger: Int,
    repickArmed: Boolean,
    addFeatureArmed: Boolean,
    extraFeatures: List<ExtraFeatureChipItem>,
    onToggleRepick: () -> Unit,
    onToggleAddFeature: () -> Unit,
    onRemoveExtraFeature: (Int) -> Unit,
    onDraftChange: (SwipeDraftConfig) -> Unit,
    onApplyDirection: (SwipeDirectionPreset) -> Unit,
    onSwitchAnchor: (SwipeCoordinateAnchor) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    if (triggerNode == null) {
        Surface(
            shape = tokens.controlShape,
            color = tokens.surface,
            border = BorderStroke(1.dp, tokens.border),
            modifier = modifier.fillMaxWidth(),
        ) {
            Text(
                text = "第 1 步：请先在截图上点选需要识别的触发节点（如「广告」标签），选完后自动展开滑动方向与轨迹微调。",
                color = tokens.text2,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.padding(12.dp),
            )
        }
        return
    }

    val axisKeys = resolveSwipeAxisKeys(draft)
    val activeDirection = resolveSwipeDraftDirection(draft, snapshot, triggerNode)
    val preserveOtherKeys = draft.anchor == SwipeCoordinateAnchor.CUSTOM
    var advancedExpanded by remember(snapshot.id) { mutableStateOf(false) }
    var pendingFocusKey by remember(snapshot.id) { mutableStateOf<String?>(null) }
    var anchorSwitchNotice by remember(snapshot.id) { mutableStateOf<String?>(null) }
    val durationFocus = remember { FocusRequester() }
    val startHorizontalFocus = remember { FocusRequester() }
    val startVerticalFocus = remember { FocusRequester() }
    val endHorizontalFocus = remember { FocusRequester() }
    val endVerticalFocus = remember { FocusRequester() }

    LaunchedEffect(focusErrorTrigger) {
        if (focusErrorTrigger <= 0) return@LaunchedEffect
        val targetKey = when {
            fieldErrors["duration"] != null -> "duration"
            fieldErrors["startHorizontal"] != null -> "startHorizontal"
            fieldErrors["startVertical"] != null -> "startVertical"
            fieldErrors["endHorizontal"] != null -> "endHorizontal"
            fieldErrors["endVertical"] != null -> "endVertical"
            hardErrors.isNotEmpty() -> "startHorizontal"
            else -> null
        } ?: return@LaunchedEffect
        if (targetKey != "duration") {
            advancedExpanded = true
        }
        pendingFocusKey = targetKey
    }

    LaunchedEffect(pendingFocusKey, advancedExpanded) {
        val targetKey = pendingFocusKey ?: return@LaunchedEffect
        if (targetKey != "duration" && !advancedExpanded) return@LaunchedEffect
        val requester = when (targetKey) {
            "duration" -> durationFocus
            "startHorizontal" -> startHorizontalFocus
            "startVertical" -> startVerticalFocus
            "endHorizontal" -> endHorizontalFocus
            "endVertical" -> endVerticalFocus
            else -> durationFocus
        }
        runCatching { requester.requestFocus() }
        pendingFocusKey = null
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = when {
                        addFeatureArmed -> "添加补充特征：在截图上拖动放大镜选另一个特征节点"
                        repickArmed -> "重选触发节点：在截图上拖动放大镜瞄准新节点"
                        else -> "触发节点：${nodeLabel(triggerNode).ifBlank { "节点 #${triggerNode.id}" }}"
                    },
                    color = if (repickArmed || addFeatureArmed) tokens.primary else tokens.text2,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                GkdTonalButton(
                    text = if (repickArmed) "取消重选" else "重选触发节点",
                    icon = if (repickArmed) GkdLucideIcons.X else GkdLucideIcons.RefreshCw,
                    onClick = onToggleRepick,
                    compact = true,
                    emphasized = repickArmed,
                )
                FeatureAddToggle(
                    armed = addFeatureArmed,
                    enabled = addFeatureArmed || extraFeatures.size < MAX_EXTRA_FEATURE_NODES,
                    onClick = onToggleAddFeature,
                )
            }

            FeatureChipsRow(
                extraFeatures = extraFeatures,
                onRemoveExtraFeature = onRemoveExtraFeature,
            )

            Text(
                text = "方向预设 *",
                color = tokens.muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SWIPE_DIRECTION_BUTTONS.forEach { (direction, label) ->
                    SwipeChoiceChip(
                        label = label,
                        selected = activeDirection == direction,
                        onClick = {
                            anchorSwitchNotice = null
                            onApplyDirection(direction)
                        },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                GkdFilledTextField(
                    value = swipeDurationText(draft),
                    onValueChange = { value ->
                        anchorSwitchNotice = null
                        onDraftChange(draft.copy(duration = GkdCoordValue.Text(value)))
                    },
                    label = "持续时长（ms）*",
                    errorText = fieldErrors["duration"],
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    monospace = true,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(durationFocus),
                )
                Column(
                    modifier = Modifier.weight(1.2f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = "坐标基准 *",
                        color = tokens.text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                    )
                    GkdSegmentedControl(
                        options = listOf(
                            GkdSegmentOption(SwipeCoordinateAnchor.SCREEN, "按屏幕"),
                            GkdSegmentOption(SwipeCoordinateAnchor.NODE, "按节点"),
                        ),
                        selected = draft.anchor,
                        onSelect = { anchor ->
                            if (anchor == SwipeCoordinateAnchor.NODE) {
                                val outside = isSwipeOutsideTriggerNode(draft, snapshot, triggerNode)
                                anchorSwitchNotice = if (outside) {
                                    "当前起终点部分落在触发节点边界外，已按节点比例反算；可拖动圆点微调或点击方向预设重置到节点内。"
                                } else {
                                    null
                                }
                            } else {
                                anchorSwitchNotice = null
                            }
                            onSwitchAnchor(anchor)
                        },
                        compact = true,
                        fillWidth = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (draft.anchor == SwipeCoordinateAnchor.CUSTOM) {
                        Surface(
                            shape = tokens.chipShape,
                            color = tokens.surface2,
                            border = BorderStroke(1.dp, tokens.border),
                        ) {
                            Text(
                                text = "自定义",
                                color = tokens.muted,
                                fontSize = 11.sp,
                                fontFamily = tokens.fontFamily,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }

            anchorSwitchNotice?.let { notice ->
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.primarySoft,
                    contentColor = tokens.onPrimarySoft,
                    border = BorderStroke(1.dp, tokens.primary.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = notice,
                            color = tokens.onPrimarySoft,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            fontFamily = tokens.fontFamily,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { anchorSwitchNotice = null },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = GkdLucideIcons.X,
                                contentDescription = "关闭坐标切换提示",
                                tint = tokens.onPrimarySoft,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }

            if (hardErrors.isNotEmpty()) {
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.dangerSoft,
                    contentColor = tokens.danger,
                    border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "需要修正（修正前无法复制或写入 GKD）",
                            color = tokens.danger,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                        )
                        hardErrors.take(4).forEach { error ->
                            Text(
                                text = "• $error",
                                color = tokens.danger,
                                fontSize = 11.5.sp,
                                fontFamily = tokens.fontFamily,
                            )
                        }
                        if (hardErrors.size > 4) {
                            Text(
                                text = "还有 ${hardErrors.size - 4} 项错误",
                                color = tokens.danger,
                                fontSize = 11.5.sp,
                                fontFamily = tokens.fontFamily,
                            )
                        }
                    }
                }
            }

            if (softWarnings.isNotEmpty()) {
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.warnSoft,
                    border = BorderStroke(1.dp, tokens.warn.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "软提示（可继续，但建议检查）",
                            color = tokens.warn,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                        )
                        softWarnings.take(3).forEach { warning ->
                            Text(
                                text = "• ${warning.label}：${warning.reason}",
                                color = tokens.text2,
                                fontSize = 11.5.sp,
                                fontFamily = tokens.fontFamily,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(tokens.controlShape)
                    .clickable { advancedExpanded = !advancedExpanded }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "高级设置：坐标表达式",
                    color = tokens.text2,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (advancedExpanded) "收起" else "展开",
                    color = tokens.primary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                )
            }

            if (advancedExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SwipeExpressionField(
                        label = "起点水平（${axisKeys.horizontalKey}）*",
                        value = swipeCoordText(draft.start.value(axisKeys.horizontalKey)),
                        error = fieldErrors["startHorizontal"],
                        focusRequester = startHorizontalFocus,
                        onChange = { value ->
                            anchorSwitchNotice = null
                            onDraftChange(
                                setSwipePositionAxis(
                                    draft = draft,
                                    which = "start",
                                    axis = "horizontal",
                                    value = value,
                                    preserveOtherKeys = preserveOtherKeys,
                                ),
                            )
                        },
                    )
                    SwipeExpressionField(
                        label = "起点垂直（${axisKeys.verticalKey}）*",
                        value = swipeCoordText(draft.start.value(axisKeys.verticalKey)),
                        error = fieldErrors["startVertical"],
                        focusRequester = startVerticalFocus,
                        onChange = { value ->
                            anchorSwitchNotice = null
                            onDraftChange(
                                setSwipePositionAxis(
                                    draft = draft,
                                    which = "start",
                                    axis = "vertical",
                                    value = value,
                                    preserveOtherKeys = preserveOtherKeys,
                                ),
                            )
                        },
                    )
                    SwipeExpressionField(
                        label = "终点水平（${axisKeys.horizontalKey}）*",
                        value = swipeCoordText(draft.end.value(axisKeys.horizontalKey)),
                        error = fieldErrors["endHorizontal"],
                        focusRequester = endHorizontalFocus,
                        onChange = { value ->
                            anchorSwitchNotice = null
                            onDraftChange(
                                setSwipePositionAxis(
                                    draft = draft,
                                    which = "end",
                                    axis = "horizontal",
                                    value = value,
                                    preserveOtherKeys = preserveOtherKeys,
                                ),
                            )
                        },
                    )
                    SwipeExpressionField(
                        label = "终点垂直（${axisKeys.verticalKey}）*",
                        value = swipeCoordText(draft.end.value(axisKeys.verticalKey)),
                        error = fieldErrors["endVertical"],
                        focusRequester = endVerticalFocus,
                        onChange = { value ->
                            anchorSwitchNotice = null
                            onDraftChange(
                                setSwipePositionAxis(
                                    draft = draft,
                                    which = "end",
                                    axis = "vertical",
                                    value = value,
                                    preserveOtherKeys = preserveOtherKeys,
                                ),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SwipeChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.chipShape
    Surface(
        shape = shape,
        color = if (selected) tokens.primarySoft else tokens.surface2,
        contentColor = if (selected) tokens.onPrimarySoft else tokens.text2,
        border = BorderStroke(
            1.dp,
            if (selected) tokens.primary else tokens.border,
        ),
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (selected) tokens.onPrimarySoft else tokens.text2,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun SwipeExpressionField(
    label: String,
    value: String,
    error: String?,
    focusRequester: FocusRequester,
    onChange: (String) -> Unit,
) {
    GkdFilledTextField(
        value = value,
        onValueChange = onChange,
        label = label,
        errorText = error,
        singleLine = true,
        monospace = true,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
    )
}
