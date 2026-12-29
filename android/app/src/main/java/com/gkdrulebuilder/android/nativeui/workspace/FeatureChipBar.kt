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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton

@Composable
fun FeatureChipBar(
    primaryLabel: String,
    extraFeatures: List<ExtraFeatureChipItem>,
    addFeatureArmed: Boolean,
    canAddFeature: Boolean,
    onToggleAddFeature: () -> Unit,
    onRemoveExtraFeature: (Int) -> Unit,
    modifier: Modifier = Modifier,
    showClickPositionToggle: Boolean = false,
    clickPositionEnabled: Boolean = false,
    onToggleClickPosition: (() -> Unit)? = null,
) {
    val tokens = GkdTheme.tokens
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
                    text = if (addFeatureArmed) {
                        "添加补充特征：在截图上拖动放大镜选另一个特征节点"
                    } else {
                        "主目标：$primaryLabel"
                    },
                    color = if (addFeatureArmed) tokens.primary else tokens.text2,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    fontWeight = if (addFeatureArmed) FontWeight.SemiBold else FontWeight.Medium,
                    fontFamily = tokens.fontFamily,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (showClickPositionToggle && onToggleClickPosition != null) {
                    GkdTonalButton(
                        text = if (clickPositionEnabled) "⊕ 偏移已开" else "⊕ 点击偏移",
                        onClick = onToggleClickPosition,
                        compact = true,
                        emphasized = clickPositionEnabled,
                    )
                }
                FeatureAddToggle(
                    armed = addFeatureArmed,
                    enabled = addFeatureArmed || canAddFeature,
                    onClick = onToggleAddFeature,
                )
            }
            if (extraFeatures.isNotEmpty()) {
                FeatureChipsRow(
                    extraFeatures = extraFeatures,
                    onRemoveExtraFeature = onRemoveExtraFeature,
                )
            }
        }
    }
}

@Composable
fun FeatureAddToggle(
    armed: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GkdTonalButton(
        text = if (armed) "取消加特征" else "加特征",
        icon = if (armed) GkdLucideIcons.X else GkdLucideIcons.Plus,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        compact = true,
        emphasized = armed,
    )
}

@Composable
fun FeatureChipsRow(
    extraFeatures: List<ExtraFeatureChipItem>,
    onRemoveExtraFeature: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (extraFeatures.isEmpty()) return
    val tokens = GkdTheme.tokens
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        extraFeatures.forEachIndexed { index, item ->
            Surface(
                shape = tokens.chipShape,
                color = tokens.warnSoft,
                border = BorderStroke(1.dp, tokens.warn.copy(alpha = 0.55f)),
            ) {
                Row(
                    modifier = Modifier.padding(start = 9.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "特征 ${index + 2}：${item.label}",
                        color = tokens.text,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp),
                    )
                    Spacer(Modifier.size(3.dp))
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .clickable { onRemoveExtraFeature(item.id) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = GkdLucideIcons.X,
                            contentDescription = "移除特征 ${item.label}",
                            tint = tokens.text2,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }
    }
}
