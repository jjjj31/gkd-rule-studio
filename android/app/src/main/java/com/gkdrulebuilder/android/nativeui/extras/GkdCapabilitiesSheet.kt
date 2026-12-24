package com.gkdrulebuilder.android.nativeui.extras

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdSubCard
import com.gkdrulebuilder.android.nativeui.design.GkdTheme

@Composable
fun GkdCapabilitiesSheet(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens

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
                    contentDescription = "关闭支持能力速查",
                    onClick = onClose,
                    size = 38.dp,
                    iconSize = 18.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = "GKD 支持能力速查",
                        color = tokens.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = tokens.fontFamily,
                    )
                    Text(
                        text = "面向官方 GKD ${GKD_CAPABILITIES_META.gkdVersion} 与 " +
                            "@gkd-kit/selector ${GKD_CAPABILITIES_META.selectorVersion}",
                        color = tokens.muted,
                        fontSize = 11.5.sp,
                        fontFamily = tokens.fontFamily,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
            ) {
                CapabilitySection(
                    title = "动作（${GKD_ACTIONS.size} 种）",
                    subtitle = "rule.action 可用值",
                ) {
                    GKD_ACTIONS.forEach { item ->
                        CapabilityRow(
                            code = item.key,
                            label = item.label,
                            badge = null,
                            highlight = true,
                        )
                    }
                }

                CapabilitySection(
                    title = "选择器文本匹配（${GKD_TEXT_MATCH_FORMS.size} 种）",
                    subtitle = "text / desc 常用写法",
                ) {
                    GKD_TEXT_MATCH_FORMS.forEach { item ->
                        CapabilityRow(
                            code = item.operator,
                            label = item.label,
                            badge = if (item.fastQuerySupported) "支持 fastQuery" else "不支持 fastQuery",
                            highlight = item.fastQuerySupported,
                        )
                    }
                }

                CapabilitySection(
                    title = "属性操作符（${GKD_ATTRIBUTE_OPERATORS.size} 个）",
                    subtitle = "节点属性条件判断",
                ) {
                    GKD_ATTRIBUTE_OPERATORS.forEach { item ->
                        CapabilityRow(
                            code = item.operator,
                            label = item.label,
                            badge = null,
                            highlight = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CapabilitySection(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    val tokens = GkdTheme.tokens

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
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
            Text(
                text = subtitle,
                color = tokens.muted,
                fontSize = 11.5.sp,
                fontFamily = tokens.fontFamily,
            )
        }
        GkdCard(padding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun CapabilityRow(
    code: String,
    label: String,
    badge: String?,
    highlight: Boolean,
) {
    val tokens = GkdTheme.tokens

    GkdSubCard(padding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        Surface(
            shape = tokens.chipShape,
            color = tokens.codeBg,
            border = BorderStroke(1.dp, tokens.border),
        ) {
            Text(
                text = code,
                color = tokens.codeFg,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .widthIn(min = 72.dp)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = tokens.text,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.weight(1f),
        )
        if (badge != null) {
            Spacer(Modifier.width(6.dp))
            GkdStatusPill(
                text = badge,
                tone = if (highlight) GkdPillTone.SUCCESS else GkdPillTone.DANGER,
            )
        }
    }
}
