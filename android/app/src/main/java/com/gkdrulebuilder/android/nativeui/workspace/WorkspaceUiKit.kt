package com.gkdrulebuilder.android.nativeui.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.nativeui.design.GkdSubCard
import com.gkdrulebuilder.android.nativeui.design.GkdTheme

/** 工作台内统一的等宽代码预览块（tokens.codeBg + tokens.codeFg + Monospace）。 */
@Composable
internal fun WorkspaceCodeBlock(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.codeBg,
        border = BorderStroke(1.dp, tokens.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            color = tokens.codeFg,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
        )
    }
}

/** 工作台各标签页顶部的统一标题行（标题 + 副标题 + 可选右侧操作）。 */
@Composable
internal fun WorkspacePanelHeading(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val tokens = GkdTheme.tokens
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = tokens.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = tokens.fontFamily,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = tokens.muted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}

/** 工作台子区块：统一复用 [GkdSubCard] 的次表面/选中主色浅底样式，纵向排布内容。 */
@Composable
internal fun WorkspaceBlock(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(6.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    GkdSubCard(
        modifier = modifier,
        selected = selected,
        onClick = onClick,
        padding = padding,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}
