package com.gkdrulebuilder.android.nativeui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.ThemeBridgeHelper
import com.gkdrulebuilder.android.nativeui.design.GkdBottomSheetShell
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentOption
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentedControl
import com.gkdrulebuilder.android.nativeui.design.GkdTheme

/**
 * 1:1 复刻 WebView `AppearanceSheet`：底部抽屉展示全部 5 套视觉预设胶囊网格与明暗模式分段开关。
 */
@Composable
fun AppearanceBottomSheet(
    controller: StudioAppController,
    onDismiss: () -> Unit,
) {
    GkdBottomSheetShell(
        title = "主题外观",
        onDismiss = onDismiss,
    ) {
        AppearanceSheetContent(controller = controller)
    }
}

/** 兼容旧设置页引用的公开入口；内容与底部抽屉保持一致。 */
@Composable
fun AppearanceControls(
    controller: StudioAppController,
    modifier: Modifier = Modifier,
) {
    AppearanceSheetContent(controller = controller, modifier = modifier)
}

@Composable
private fun AppearanceSheetContent(
    controller: StudioAppController,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val appearance = controller.appearance
    val modeLocked = appearance.preset == ThemeBridgeHelper.PRESET_CYBERPUNK

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GKD_THEME_PRESETS.chunked(2).forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rowPresets.forEach { preset ->
                        PresetTile(
                            name = preset.name,
                            swatchArgb = preset.swatchArgb,
                            selected = appearance.preset == preset.id,
                            onClick = { controller.selectPreset(preset.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowPresets.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = tokens.border)

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "明暗模式",
                    color = tokens.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                )
                if (modeLocked) {
                    Text(
                        text = "固定深色",
                        color = tokens.muted,
                        fontSize = 11.5.sp,
                        fontFamily = tokens.fontFamily,
                    )
                }
            }

            GkdSegmentedControl(
                options = listOf(
                    GkdSegmentOption(
                        value = ThemeBridgeHelper.MODE_LIGHT,
                        label = "浅色",
                        icon = GkdLucideIcons.Sun,
                    ),
                    GkdSegmentOption(
                        value = ThemeBridgeHelper.MODE_DARK,
                        label = "深色",
                        icon = GkdLucideIcons.Moon,
                    ),
                    GkdSegmentOption(
                        value = ThemeBridgeHelper.MODE_SYSTEM,
                        label = "跟随系统",
                        icon = GkdLucideIcons.Monitor,
                    ),
                ),
                selected = if (modeLocked) ThemeBridgeHelper.MODE_DARK else appearance.colorMode,
                onSelect = { mode -> controller.selectColorMode(mode) },
                enabled = !modeLocked,
                fillWidth = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (modeLocked) {
                Text(
                    text = "经典赛博固定深色，切换其他预设后恢复你保存的明暗偏好。",
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }
    }
}

@Composable
private fun PresetTile(
    name: String,
    swatchArgb: Long,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.controlShape
    val swatchShape = CircleShape
    val container = if (selected) tokens.primarySoft else tokens.surface2
    val borderColor = if (selected) tokens.primary else tokens.border
    val contentColor = if (selected) tokens.onPrimarySoft else tokens.text

    Surface(
        shape = shape,
        color = container,
        contentColor = contentColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(swatchShape)
                    .background(Color(swatchArgb))
                    .border(2.dp, Color.White.copy(alpha = 0.72f), swatchShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = GkdLucideIcons.Check,
                        contentDescription = "当前预设",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            Text(
                text = name,
                color = contentColor,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
