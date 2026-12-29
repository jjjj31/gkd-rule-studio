package com.gkdrulebuilder.android.nativeui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 1:1 复刻 WebView `google-shell.css` 的赛博扫描线底层装饰；仅 `data-preset="cyberpunk"` 生效。
 */
@Composable
fun GkdCyberScanlineOverlay(modifier: Modifier = Modifier) {
    val tokens = GkdTheme.tokens
    if (!tokens.isCyberpunk || tokens.scanlineOpacity <= 0f) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val step = 4.dp.toPx().coerceAtLeast(3f)
        val lineColor = Color(0xFF00F0FF).copy(alpha = 0.032f * tokens.scanlineOpacity)
        var y = 0f
        while (y < size.height) {
            drawLine(
                color = lineColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1f,
            )
            y += step
        }
    }
}

/** 1:1 复刻 WebView Top App Bar 左侧品牌 `G` 图标块（晴空蓝渐变 / Workspace 四色框 / 赛博发光切角）。 */
@Composable
fun GkdBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
) {
    val tokens = GkdTheme.tokens
    val shape = if (tokens.isCyberpunk) tokens.buttonShape else RoundedCornerShape(tokens.brandRadius)
    if (tokens.isWorkspace) {
        val ringBrush = Brush.sweepGradient(
            colors = listOf(
                Color(0xFF4285F4),
                Color(0xFF34A853),
                Color(0xFFFBBC05),
                Color(0xFFEA4335),
                Color(0xFF4285F4),
            ),
        )
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(tokens.surface)
                .border(1.5.dp, ringBrush, shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "G",
                color = tokens.primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = tokens.fontFamily,
            )
        }
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(Brush.linearGradient(tokens.brandBgColors))
                .then(
                    if (tokens.isCyberpunk) {
                        Modifier.border(1.dp, tokens.primary.copy(alpha = 0.7f), shape)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "G",
                color = tokens.brandFg,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = tokens.fontFamily,
            )
        }
    }
}

/**
 * 1:1 复刻 WebView `google-shell.css` 的统一 Top App Bar（4 个一级页面共用，54dp 最小高，零双重留白）：
 * 品牌标 + 页面标题 + 右侧连接状态胶囊（`● Wifi GKD x.y.z`）+ 圆形公告小喇叭图标按钮（可带未读红点）。
 */
@Composable
fun GkdTopAppBar(
    title: String,
    connected: Boolean,
    statusText: String,
    onStatusClick: () -> Unit,
    onAnnouncementClick: () -> Unit,
    hasUnreadAnnouncement: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.bg)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GkdBrandMark(size = 30.dp)
                Text(
                    text = title,
                    color = tokens.text,
                    fontSize = 15.5.sp,
                    letterSpacing = (-0.25).sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                val pillBg = if (connected) tokens.successSoft else tokens.surface2
                val pillFg = if (connected) tokens.success else tokens.muted
                val pillShape = tokens.chipShape
                Surface(
                    shape = pillShape,
                    color = pillBg,
                    border = if (tokens.isCyberpunk) {
                        BorderStroke(1.dp, pillFg.copy(alpha = 0.45f))
                    } else {
                        null
                    },
                    modifier = Modifier
                        .widthIn(max = 114.dp)
                        .clip(pillShape)
                        .clickable(onClick = onStatusClick),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(pillFg),
                        )
                        Icon(
                            imageVector = if (connected) GkdLucideIcons.Wifi else GkdLucideIcons.WifiOff,
                            contentDescription = null,
                            tint = pillFg,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = statusText,
                            color = pillFg,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Box(contentAlignment = Alignment.TopEnd) {
                    GkdCircleIconButton(
                        icon = GkdLucideIcons.Megaphone,
                        contentDescription = "软件公告",
                        onClick = onAnnouncementClick,
                        size = 34.dp,
                        iconSize = 16.dp,
                    )
                    if (hasUnreadAnnouncement) {
                        Box(
                            modifier = Modifier
                                .padding(top = 4.dp, end = 4.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(tokens.danger),
                        )
                    }
                }
            }
        }
        if (tokens.topbarBorder != Color.Transparent) {
            HorizontalDivider(thickness = 1.dp, color = tokens.topbarBorder)
        }
    }
}

data class GkdNavTabItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
)

/**
 * 1:1 复刻 WebView `google-shell.css` 4 项底部导航栏（64×32dp 胶囊/切角指示器 + Lucide 线性图标）。
 */
@Composable
fun GkdBottomNavBar(
    items: List<GkdNavTabItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.navBg)
            .navigationBarsPadding(),
    ) {
        if (tokens.navBorder != Color.Transparent) {
            HorizontalDivider(thickness = 1.dp, color = tokens.navBorder)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val selected = item.id == selectedId
                val interaction = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onSelect(item.id) },
                        )
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(tokens.navIndW)
                            .height(tokens.navIndH)
                            .clip(tokens.navIndicatorShape)
                            .background(if (selected) tokens.navIndicator else Color.Transparent)
                            .then(
                                if (selected && tokens.isCyberpunk) {
                                    Modifier.border(
                                        1.dp,
                                        tokens.primary.copy(alpha = 0.5f),
                                        tokens.navIndicatorShape,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.label,
                                tint = if (selected) tokens.navIndicatorFg else tokens.text2,
                                modifier = Modifier.size(20.dp),
                            )
                            if (item.badgeCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clip(CircleShape)
                                        .background(tokens.primary),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (item.badgeCount > 9) "9+" else item.badgeCount.toString(),
                                        color = tokens.onPrimary,
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = item.label,
                        color = if (selected) tokens.navIndicatorFg else tokens.text2,
                        fontSize = 11.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontFamily = tokens.fontFamily,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 1:1 复刻 WebView `.android-card`：干净主表面 + 1dp 淡边框 + 微阴影；
 * 赛博预设自动启用右上斜切角 + 顶边青色短光条（`--gkd-top-stripe`）。
 */
@Composable
fun GkdCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues? = null,
    showCyberTopStripe: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = GkdTheme.tokens
    val resolvedPadding = padding ?: PaddingValues(tokens.cardPad)
    val shape = tokens.cardShape
    Surface(
        shape = shape,
        color = tokens.surface,
        contentColor = tokens.text,
        border = BorderStroke(1.dp, tokens.border),
        shadowElevation = tokens.cardElevation,
        modifier = modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier.drawWithContent {
                drawContent()
                if (tokens.hasTopStripe && showCyberTopStripe) {
                    val stripeW = (size.width * 0.16f).coerceIn(28.dp.toPx(), 64.dp.toPx())
                    drawLine(
                        color = tokens.primary,
                        start = Offset(12.dp.toPx(), 1.5.dp.toPx()),
                        end = Offset(12.dp.toPx() + stripeW, 1.5.dp.toPx()),
                        strokeWidth = 3.dp.toPx(),
                    )
                }
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(resolvedPadding),
                content = content,
            )
        }
    }
}

/** 1:1 复刻 WebView 卡片内子项/列表项（柔和 `--gkd-surface-2` 次表面，选中态亮起主色浅底+细边）。 */
@Composable
fun GkdSubCard(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.controlShape
    val bg = if (selected) tokens.primarySoft else tokens.surface2
    val borderColor = when {
        selected -> tokens.primary
        tokens.isCyberpunk || tokens.isWorkspace -> tokens.border
        else -> tokens.border.copy(alpha = 0.65f)
    }
    Surface(
        shape = shape,
        color = bg,
        contentColor = if (selected) tokens.onPrimarySoft else tokens.text,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** 1:1 复刻 WebView 虚线空状态柔和框（规则库/测试管理空态）。 */
@Composable
fun GkdDashedEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val tokens = GkdTheme.tokens
    val radius = tokens.radiusCard
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(radius))
            .background(tokens.surface2.copy(alpha = 0.72f))
            .drawWithContent {
                drawContent()
                val stroke = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
                )
                drawRoundRect(
                    color = tokens.borderStrong,
                    cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
                    style = stroke,
                )
            }
            .padding(horizontal = 24.dp, vertical = 34.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tokens.muted,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = title,
                color = tokens.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = tokens.fontFamily,
                textAlign = TextAlign.Center,
            )
            Text(
                text = subtitle,
                color = tokens.muted,
                fontSize = 12.5.sp,
                fontFamily = tokens.fontFamily,
                textAlign = TextAlign.Center,
                lineHeight = 18.sp,
            )
            if (action != null) {
                Spacer(Modifier.height(4.dp))
                action()
            }
        }
    }
}

/** 主色实心按钮（胶囊/方圆/赛博切角自适应 `--gkd-radius-btn`）。 */
@Composable
fun GkdPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.buttonShape
    val bg = if (enabled) tokens.primary else tokens.surface3
    val fg = if (enabled) tokens.onPrimary else tokens.muted
    Surface(
        shape = shape,
        color = bg,
        contentColor = fg,
        modifier = modifier
            .defaultMinSize(minHeight = if (compact) 34.dp else 42.dp)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 12.dp else 18.dp,
                vertical = if (compact) 6.dp else 10.dp,
            ),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(if (compact) 15.dp else 17.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = fg,
                fontSize = if (compact) 12.5.sp else 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 次级柔和按钮（复刻 WebView `重连/切换`、`刷新`、`重命名`、`打码`、`测试连接` 胶囊按钮）。 */
@Composable
fun GkdTonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
    emphasized: Boolean = false,
    horizontalPadding: Dp? = null,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.buttonShape
    val bg = when {
        !enabled -> tokens.surface2.copy(alpha = 0.6f)
        emphasized -> tokens.primarySoft
        else -> tokens.surface2
    }
    val fg = when {
        !enabled -> tokens.muted
        emphasized -> tokens.onPrimarySoft
        else -> tokens.text
    }
    val border = if (emphasized) tokens.primary.copy(alpha = 0.45f) else tokens.border
    Surface(
        shape = shape,
        color = bg,
        contentColor = fg,
        border = BorderStroke(1.dp, border),
        modifier = modifier
            .defaultMinSize(minHeight = if (compact) 34.dp else 42.dp)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = horizontalPadding ?: if (compact) 12.dp else 16.dp,
                vertical = if (compact) 6.dp else 10.dp,
            ),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(if (compact) 14.dp else 16.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = fg,
                fontSize = if (compact) 12.5.sp else 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 危险操作柔和红按钮（复刻 WebView `删除` 胶囊按钮）。 */
@Composable
fun GkdDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
    solid: Boolean = false,
    horizontalPadding: Dp? = null,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.buttonShape
    val bg = when {
        !enabled -> tokens.surface2
        solid -> tokens.danger
        else -> tokens.dangerSoft
    }
    val fg = when {
        !enabled -> tokens.muted
        solid -> Color.White
        else -> tokens.danger
    }
    Surface(
        shape = shape,
        color = bg,
        contentColor = fg,
        border = if (solid) null else BorderStroke(1.dp, tokens.danger.copy(alpha = 0.35f)),
        modifier = modifier
            .defaultMinSize(minHeight = if (compact) 34.dp else 42.dp)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = horizontalPadding ?: if (compact) 12.dp else 16.dp,
                vertical = if (compact) 6.dp else 10.dp,
            ),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(if (compact) 14.dp else 16.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = fg,
                fontSize = if (compact) 12.5.sp else 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 圆形/切角柔和图标按钮（复刻 WebView 顶栏喇叭、列表项铅笔/下载、弹窗关闭 `×`、工作台返回 `<`）。 */
@Composable
fun GkdCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    iconSize: Dp = 17.dp,
    enabled: Boolean = true,
    highlighted: Boolean = false,
) {
    val tokens = GkdTheme.tokens
    val shape = if (tokens.isCyberpunk) tokens.buttonShape else CircleShape
    val bg = when {
        highlighted -> tokens.primarySoft
        else -> tokens.surface2
    }
    val tint = when {
        !enabled -> tokens.muted
        highlighted -> tokens.primary
        else -> tokens.text2
    }
    Surface(
        shape = shape,
        color = bg,
        border = BorderStroke(1.dp, if (highlighted) tokens.primary.copy(alpha = 0.45f) else tokens.border),
        modifier = modifier
            .size(size)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** 圆形浅主色装饰图标徽章（复刻 WebView 首页手机图标、设置页各行左侧圆形图标）。 */
@Composable
fun GkdLeadingIconBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    iconSize: Dp = 18.dp,
    containerColor: Color? = null,
    iconTint: Color? = null,
) {
    val tokens = GkdTheme.tokens
    val shape = if (tokens.isCyberpunk) tokens.buttonShape else CircleShape
    Surface(
        shape = shape,
        color = containerColor ?: tokens.primarySoft,
        border = if (tokens.isCyberpunk) BorderStroke(1.dp, tokens.primary.copy(alpha = 0.4f)) else null,
        modifier = modifier.size(size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint ?: tokens.primary,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * 1:1 复刻 WebView 无粗框柔和填充输入框（`--gkd-input-bg: #edf2fa`），
 * 取代土味高边框 `OutlinedTextField`，支持前置图标、字段旁错误提示与清晰聚焦描边。
 */
@Composable
fun GkdFilledTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    label: String? = null,
    errorText: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    monospace: Boolean = false,
) {
    val tokens = GkdTheme.tokens
    var focused by remember { mutableStateOf(false) }
    val shape = tokens.controlShape
    val borderColor = when {
        !errorText.isNullOrBlank() -> tokens.danger
        focused -> tokens.primary
        tokens.inputBorder != Color.Transparent -> tokens.inputBorder
        else -> Color.Transparent
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                color = tokens.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
        }
        Surface(
            shape = shape,
            color = tokens.inputBg,
            border = if (borderColor != Color.Transparent) {
                BorderStroke(if (focused || !errorText.isNullOrBlank()) 1.5.dp else 1.dp, borderColor)
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .padding(horizontal = 13.dp, vertical = 10.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = if (focused) tokens.primary else tokens.muted,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            text = placeholder,
                            color = tokens.muted,
                            fontSize = 13.5.sp,
                            fontFamily = if (monospace || tokens.isCyberpunk) {
                                androidx.compose.ui.text.font.FontFamily.Monospace
                            } else {
                                tokens.fontFamily
                            },
                            maxLines = if (singleLine) 1 else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        enabled = enabled,
                        singleLine = singleLine,
                        minLines = minLines,
                        maxLines = maxLines,
                        textStyle = TextStyle(
                            color = if (enabled) tokens.text else tokens.muted,
                            fontSize = 13.5.sp,
                            fontFamily = if (monospace || tokens.isCyberpunk) {
                                androidx.compose.ui.text.font.FontFamily.Monospace
                            } else {
                                tokens.fontFamily
                            },
                            lineHeight = 20.sp,
                        ),
                        cursorBrush = SolidColor(tokens.primary),
                        visualTransformation = visualTransformation,
                        keyboardOptions = keyboardOptions,
                        keyboardActions = keyboardActions,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused },
                    )
                }
                if (trailing != null) {
                    trailing()
                }
            }
        }
        if (!errorText.isNullOrBlank()) {
            Text(
                text = errorText,
                color = tokens.danger,
                fontSize = 12.sp,
                fontFamily = tokens.fontFamily,
            )
        }
    }
}

data class GkdSegmentOption<T>(
    val value: T,
    val label: String,
    val icon: ImageVector? = null,
)

/**
 * 1:1 复刻 WebView 胶囊分段器（设置页「标准 / 大号」、外观抽屉「浅色 / 深色 / 跟随系统」、
 * 工作台「单步 / 多步」与「点击 / 滑动」）。
 */
@Composable
fun <T> GkdSegmentedControl(
    options: List<GkdSegmentOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    fillWidth: Boolean = false,
) {
    val tokens = GkdTheme.tokens
    val outerShape = tokens.buttonShape
    Surface(
        shape = outerShape,
        color = tokens.surface2,
        border = BorderStroke(1.dp, tokens.border),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { option ->
                val isSelected = option.value == selected
                val itemModifier = if (fillWidth) Modifier.weight(1f) else Modifier
                Surface(
                    shape = outerShape,
                    color = if (isSelected) tokens.surface else Color.Transparent,
                    shadowElevation = if (isSelected && !tokens.isCyberpunk) 1.dp else 0.dp,
                    border = if (isSelected && tokens.isCyberpunk) {
                        BorderStroke(1.dp, tokens.primary.copy(alpha = 0.65f))
                    } else {
                        null
                    },
                    modifier = itemModifier
                        .defaultMinSize(minHeight = if (compact) 28.dp else 34.dp)
                        .clip(outerShape)
                        .clickable(enabled = enabled) { onSelect(option.value) },
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = if (compact) 11.dp else 13.dp,
                            vertical = if (compact) 4.dp else 6.dp,
                        ),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val contentColor = when {
                            !enabled -> tokens.muted.copy(alpha = 0.55f)
                            isSelected -> tokens.primary
                            else -> tokens.text2
                        }
                        if (option.icon != null) {
                            Icon(
                                imageVector = option.icon,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(if (compact) 13.dp else 15.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(
                            text = option.label,
                            color = contentColor,
                            fontSize = if (compact) 12.sp else 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

enum class GkdPillTone {
    NEUTRAL,
    PRIMARY,
    SUCCESS,
    WARN,
    DANGER,
}

/** 轻量状态胶囊（已连接 / 未测试 / 风险分 / 计数）。 */
@Composable
fun GkdStatusPill(
    text: String,
    tone: GkdPillTone = GkdPillTone.NEUTRAL,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
) {
    val tokens = GkdTheme.tokens
    val (bg, fg) = when (tone) {
        GkdPillTone.NEUTRAL -> tokens.surface2 to tokens.text2
        GkdPillTone.PRIMARY -> tokens.primarySoft to tokens.onPrimarySoft
        GkdPillTone.SUCCESS -> tokens.successSoft to tokens.success
        GkdPillTone.WARN -> tokens.warnSoft to tokens.warn
        GkdPillTone.DANGER -> tokens.dangerSoft to tokens.danger
    }
    Surface(
        shape = tokens.chipShape,
        color = bg,
        border = if (tokens.isCyberpunk) BorderStroke(1.dp, fg.copy(alpha = 0.4f)) else null,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
            Text(
                text = text,
                color = fg,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
            )
        }
    }
}

/** 1:1 复刻 WebView `.android-main-toast` 浮动气泡（纯白大圆角卡片 + 柔和阴影 + 右侧 `×`，不占布局空间）。 */
@Composable
fun GkdFloatingToast(
    text: String,
    tone: GkdPillTone,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val bg = when (tone) {
        GkdPillTone.DANGER -> tokens.dangerSoft
        else -> tokens.surface
    }
    val fg = when (tone) {
        GkdPillTone.DANGER -> tokens.danger
        GkdPillTone.SUCCESS -> tokens.text
        else -> tokens.text
    }
    val borderColor = when (tone) {
        GkdPillTone.DANGER -> tokens.danger.copy(alpha = 0.4f)
        GkdPillTone.SUCCESS -> if (tokens.isCyberpunk) tokens.success.copy(alpha = 0.5f) else tokens.border
        else -> tokens.border
    }
    Surface(
        shape = tokens.cardShape,
        color = bg,
        contentColor = fg,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 8.dp,
        modifier = modifier
            .padding(horizontal = 14.dp)
            .fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = text,
                color = fg,
                fontSize = 13.5.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GkdLucideIcons.X,
                    contentDescription = "关闭提示",
                    tint = tokens.muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** 1:1 复刻 WebView 底部抽屉外壳（顶部小抓手 + 标题 + 右上圆形 `×` + 大圆角纯白卡片）。 */
@Composable
fun GkdBottomSheetShell(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = GkdTheme.tokens
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.36f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                shape = tokens.sheetShape,
                color = tokens.surface,
                contentColor = tokens.text,
                border = if (tokens.isCyberpunk) BorderStroke(1.dp, tokens.borderStrong) else null,
                shadowElevation = 12.dp,
                modifier = modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp)
                        .padding(top = 10.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(tokens.borderStrong),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                color = tokens.text,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = tokens.fontFamily,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    color = tokens.muted,
                                    fontSize = 12.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                            }
                        }
                        GkdCircleIconButton(
                            icon = GkdLucideIcons.X,
                            contentDescription = "关闭",
                            onClick = onDismiss,
                            size = 34.dp,
                            iconSize = 16.dp,
                        )
                    }
                    content()
                }
            }
        }
    }
}

/** 1:1 复刻 WebView 居中大圆角模态弹窗外壳（AI 模型配置、删除确认、重命名、支持作者等）。 */
@Composable
fun GkdModalDialogShell(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    dismissOnClickOutside: Boolean = true,
    dismissOnBackPress: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = GkdTheme.tokens
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnClickOutside,
            dismissOnBackPress = dismissOnBackPress,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .clickable(
                    enabled = dismissOnClickOutside,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = tokens.dialogShape,
                color = tokens.surface,
                contentColor = tokens.text,
                border = BorderStroke(1.dp, tokens.border),
                shadowElevation = 14.dp,
                modifier = modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                color = tokens.text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = tokens.fontFamily,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    color = tokens.muted,
                                    fontSize = 12.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                            }
                        }
                        GkdCircleIconButton(
                            icon = GkdLucideIcons.X,
                            contentDescription = "关闭",
                            onClick = onDismiss,
                            size = 34.dp,
                            iconSize = 16.dp,
                        )
                    }
                    CompositionLocalProvider(LocalContentColor provides tokens.text) {
                        content()
                    }
                }
            }
        }
    }
}
