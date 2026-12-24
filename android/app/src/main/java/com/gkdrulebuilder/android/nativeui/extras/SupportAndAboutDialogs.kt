package com.gkdrulebuilder.android.nativeui.extras

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.nativeui.design.GkdBrandMark
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdLeadingIconBadge
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdModalDialogShell
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton

const val SUPPORT_GITHUB_URL = "https://github.com/jjjj31/gkd-rule-studio"
const val SUPPORT_DOUYIN_ID = "ooo35194"
const val SUPPORT_DOUYIN_PACKAGE = "com.ss.android.ugc.aweme"
const val SUPPORT_DOUYIN_SEARCH_URI = "snssdk1128://search?keyword=ooo35194"

const val ABOUT_APP_NAME = "GKD Rule Studio"
const val ABOUT_DESCRIPTION = "Android 版可视化 GKD 规则制作与验证工作台"
const val ABOUT_PACKAGE_ID = "com.gkdrulebuilder.android"
const val ABOUT_LICENSE = "SATA-2.0"

/**
 * 尝试拉起抖音搜索；失败（未安装/被拦截）时自动降级复制抖音号并提示用户。
 */
fun launchDouyinOrFallback(
    tryOpenDouyin: () -> Boolean,
    copyDouyinId: () -> Unit,
    onFallbackMessage: (String) -> Unit = {},
): Boolean {
    val opened = runCatching { tryOpenDouyin() }.getOrDefault(false)
    if (!opened) {
        runCatching { copyDouyinId() }
        onFallbackMessage("未找到抖音，抖音号 $SUPPORT_DOUYIN_ID 已复制")
    }
    return opened
}

private fun copyTextToClipboard(context: Context, label: String, text: String): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    return true
}

private fun tryOpenExternalUrl(context: Context, url: String): Boolean = try {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    true
} catch (_: Exception) {
    false
}

private fun tryOpenDouyinSearch(context: Context): Boolean = try {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_DOUYIN_SEARCH_URI)).apply {
        setPackage(SUPPORT_DOUYIN_PACKAGE)
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    true
} catch (_: Exception) {
    false
}

/**
 * 「支持作者」弹窗：GitHub 外链与抖音关注入口；抖音拉起失败自动降级复制抖音号。
 */
@Composable
fun SupportAuthorDialog(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenGithub: ((String) -> Unit)? = null,
    onOpenDouyin: (() -> Boolean)? = null,
    onCopyDouyinId: (() -> Unit)? = null,
    onMessage: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val tokens = GkdTheme.tokens

    fun notifyUser(message: String) {
        if (onMessage != null) {
            onMessage(message)
        } else {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    fun copyDouyinId() {
        if (onCopyDouyinId != null) {
            onCopyDouyinId()
        } else if (copyTextToClipboard(context, "抖音号", SUPPORT_DOUYIN_ID)) {
            notifyUser("抖音号已复制")
        } else {
            notifyUser("复制失败，请手动搜索抖音号 $SUPPORT_DOUYIN_ID")
        }
    }

    GkdModalDialogShell(
        title = "支持作者",
        onDismiss = onClose,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GkdLeadingIconBadge(
                icon = GkdLucideIcons.Star,
                size = 38.dp,
                iconSize = 18.dp,
            )
            Text(
                text = "如果这个工具帮到了你，欢迎在 GitHub 点个 Star，或在抖音关注我：$SUPPORT_DOUYIN_ID。",
                color = tokens.text2,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
        }

        GkdCard(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "GitHub 仓库",
                    color = tokens.text2,
                    fontSize = 12.5.sp,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = SUPPORT_GITHUB_URL.removePrefix("https://"),
                    color = tokens.codeFg,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "抖音号",
                    color = tokens.text2,
                    fontSize = 12.5.sp,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = tokens.chipShape,
                    color = tokens.codeBg,
                    border = BorderStroke(1.dp, tokens.border),
                ) {
                    Text(
                        text = SUPPORT_DOUYIN_ID,
                        color = tokens.codeFg,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }

        GkdPrimaryButton(
            text = "GitHub 仓库",
            onClick = {
                if (onOpenGithub != null) {
                    onOpenGithub(SUPPORT_GITHUB_URL)
                } else if (!tryOpenExternalUrl(context, SUPPORT_GITHUB_URL)) {
                    notifyUser("无法打开链接，请手动访问 $SUPPORT_GITHUB_URL")
                }
                onClose()
            },
            icon = GkdLucideIcons.Star,
            modifier = Modifier.fillMaxWidth(),
        )
        GkdTonalButton(
            text = "打开抖音",
            onClick = {
                launchDouyinOrFallback(
                    tryOpenDouyin = {
                        onOpenDouyin?.invoke() ?: tryOpenDouyinSearch(context)
                    },
                    copyDouyinId = { copyDouyinId() },
                    onFallbackMessage = { message -> notifyUser(message) },
                )
                onClose()
            },
            icon = GkdLucideIcons.ArrowUpRight,
            modifier = Modifier.fillMaxWidth(),
        )
        GkdTonalButton(
            text = "复制抖音号 $SUPPORT_DOUYIN_ID",
            onClick = {
                copyDouyinId()
                onClose()
            },
            icon = GkdLucideIcons.Copy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 「关于」信息卡片：集中展示包名与开源协议常量，供设置页直接挂载。 */
@Composable
fun AboutInfoCard(
    appVersion: String = "",
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens

    GkdCard(
        modifier = modifier,
        padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GkdBrandMark(size = 38.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = ABOUT_APP_NAME,
                    color = tokens.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                )
                Text(
                    text = ABOUT_DESCRIPTION,
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
            if (appVersion.isNotBlank()) {
                GkdStatusPill(
                    text = "v${appVersion.trim().removePrefix("v")}",
                    tone = GkdPillTone.SUCCESS,
                )
            }
        }
        AboutInfoDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "官方包名",
                color = tokens.text2,
                fontSize = 12.5.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = ABOUT_PACKAGE_ID,
                color = tokens.text,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AboutInfoDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "开源协议",
                color = tokens.text2,
                fontSize = 12.5.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
            GkdStatusPill(text = ABOUT_LICENSE, tone = GkdPillTone.NEUTRAL)
        }
    }
}

@Composable
private fun AboutInfoDivider() {
    val tokens = GkdTheme.tokens
    HorizontalDivider(thickness = 1.dp, color = tokens.border)
}
