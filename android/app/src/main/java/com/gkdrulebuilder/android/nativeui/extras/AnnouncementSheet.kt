package com.gkdrulebuilder.android.nativeui.extras

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import com.gkdrulebuilder.android.nativeui.design.GkdLeadingIconBadge
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdModalDialogShell
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton

/**
 * 公告弹窗：支持普通通知与 `forced` 强提醒，更新型公告通过 [onOpenUpdate] 交给宿主跳转更新流程。
 */
@Composable
fun AnnouncementSheet(
    announcement: Announcement,
    onClose: () -> Unit,
    onMarkRead: (Announcement) -> Unit = {},
    onOpenUpdate: ((Announcement) -> Unit)? = null,
    onOpenLink: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens

    fun markReadAndClose() {
        onMarkRead(announcement)
        onClose()
    }

    GkdModalDialogShell(
        title = announcement.title.ifBlank { "公告" },
        onDismiss = {
            if (!announcement.forced) {
                markReadAndClose()
            }
        },
        modifier = modifier,
        dismissOnClickOutside = !announcement.forced,
        dismissOnBackPress = !announcement.forced,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GkdLeadingIconBadge(
                icon = if (announcement.isUpdate) {
                    GkdLucideIcons.Star
                } else {
                    GkdLucideIcons.Megaphone
                },
                size = 36.dp,
                iconSize = 17.dp,
                containerColor = if (announcement.isUpdate) tokens.primarySoft else tokens.successSoft,
                iconTint = if (announcement.isUpdate) tokens.primary else tokens.success,
            )
            AnnouncementBadges(announcement = announcement)
        }

        Surface(
            shape = tokens.controlShape,
            color = tokens.surface2,
            border = BorderStroke(1.dp, tokens.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = announcement.content.ifBlank { "（无正文内容）" },
                    color = tokens.text,
                    fontSize = 13.5.sp,
                    lineHeight = 22.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }

        val links = parseTextWithLinks(announcement.content)
            .mapNotNull { it.url }
            .distinct()
        if (links.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "相关链接",
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                )
                links.forEach { url ->
                    Surface(
                        shape = tokens.controlShape,
                        color = tokens.codeBg,
                        border = BorderStroke(1.dp, tokens.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = url,
                            color = tokens.codeFg,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                    GkdTonalButton(
                        text = "打开链接",
                        onClick = { onOpenLink(url) },
                        icon = GkdLucideIcons.ArrowUpRight,
                        compact = true,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!announcement.forced) {
                GkdTonalButton(
                    text = "稍后再说",
                    onClick = { markReadAndClose() },
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
            }
            if (announcement.actionUrl?.isNotBlank() == true) {
                GkdTonalButton(
                    text = announcement.actionText?.takeIf { it.isNotBlank() } ?: "查看详情",
                    onClick = { onOpenLink(announcement.actionUrl.orEmpty()) },
                    icon = GkdLucideIcons.ArrowUpRight,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
            }
            if (announcement.isUpdate && onOpenUpdate != null) {
                GkdPrimaryButton(
                    text = "立即更新",
                    onClick = {
                        onMarkRead(announcement)
                        onOpenUpdate(announcement)
                        onClose()
                    },
                    icon = GkdLucideIcons.Download,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
            } else {
                GkdPrimaryButton(
                    text = if (announcement.forced) "我知道了" else "知道了",
                    onClick = { markReadAndClose() },
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun AnnouncementBadges(announcement: Announcement) {
    val badges = buildList {
        if (announcement.isUpdate && !announcement.versionName.isNullOrBlank()) {
            add("v${announcement.versionName}" to GkdPillTone.PRIMARY)
        }
        if (announcement.forced) add("重要通知" to GkdPillTone.DANGER)
        if (!announcement.updatedAt.isNullOrBlank()) {
            add(announcement.updatedAt.orEmpty() to GkdPillTone.NEUTRAL)
        }
    }
    if (badges.isEmpty()) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        badges.forEach { (badge, tone) ->
            GkdStatusPill(text = badge, tone = tone)
        }
    }
}
