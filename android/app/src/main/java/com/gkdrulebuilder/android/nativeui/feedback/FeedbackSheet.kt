package com.gkdrulebuilder.android.nativeui.feedback

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.FeedbackDiagnostics
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdDangerButton
import com.gkdrulebuilder.android.nativeui.design.GkdFilledTextField
import com.gkdrulebuilder.android.nativeui.design.GkdFloatingToast
import com.gkdrulebuilder.android.nativeui.design.GkdLeadingIconBadge
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentOption
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentedControl
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_RULE_TEXT_LENGTH = 200_000
private const val MAX_ERROR_TEXT_LENGTH = 4000

/**
 * 原生「意见反馈」完整页面。
 *
 * 流程：编辑 → 保存/恢复本机草稿 → 预览将要发送的内容 → 勾选确认 → 提交 → 展示回执编号。
 * 所有文本提交前先经 [sanitizeFeedbackText] 脱敏，并自动附带
 * [FeedbackDiagnostics.getDiagnosticsJson] 采集的系统与崩溃诊断。
 */
@Composable
fun FeedbackSheet(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    initialRuleText: String = "",
    initialErrorText: String = "",
    gkdVersion: String = "",
    gkdChannel: String = "",
    page: String = "设置 · 意见反馈",
    secrets: List<String> = emptyList(),
    draftStore: FeedbackDraftStore? = null,
    httpService: FeedbackHttpService? = null,
) {
    val tokens = GkdTheme.tokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context, draftStore) {
        draftStore ?: FeedbackDraftStore.fromContext(context)
    }
    val service = remember(httpService) { httpService ?: FeedbackHttpService() }

    val appVersionLabel = remember(context) { readAppVersionLabel(context) }
    val diagnosticsJson = remember(context) {
        runCatching { FeedbackDiagnostics.getDiagnosticsJson(context) }.getOrNull().orEmpty()
    }
    val diagnosticsObject = remember(diagnosticsJson) {
        runCatching {
            FeedbackJson.parseToJsonElement(diagnosticsJson) as? JsonObject
        }.getOrNull()
    }
    val diagnosticsSystemVersion = (diagnosticsObject?.get("systemVersion") as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        .orEmpty()
    val diagnosticsLastCrash = (diagnosticsObject?.get("lastCrash") as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        .orEmpty()

    var category by remember {
        mutableStateOf(
            if (initialRuleText.isNotBlank()) FeedbackCategory.RULE else FeedbackCategory.TOOL,
        )
    }
    var description by remember { mutableStateOf("") }
    var descriptionChecked by remember { mutableStateOf(false) }
    var contact by remember { mutableStateOf("") }
    var ruleText by remember { mutableStateOf(initialRuleText) }
    var errorText by remember(initialErrorText, diagnosticsLastCrash) {
        mutableStateOf(composeInitialError(initialErrorText, diagnosticsLastCrash))
    }
    var sensitiveWords by remember { mutableStateOf("") }
    var savedDraft by remember { mutableStateOf<FeedbackDraft?>(null) }
    var preview by remember { mutableStateOf<FeedbackPayload?>(null) }
    var receiptId by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    val descriptionFocus = remember { FocusRequester() }
    val descriptionInvalid = descriptionChecked && description.trim().isEmpty()

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { store.load() }.getOrNull()
        }
        savedDraft = loaded
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    fun buildCurrentPayload(): FeedbackPayload {
        val sanitize: (String) -> String = { value ->
            sanitizeFeedbackText(value, sensitiveWords, secrets)
        }
        val sanitizedDiagnostics = sanitizeFeedbackDiagnostics(
            diagnosticsJson = diagnosticsJson,
            sensitiveWords = sensitiveWords,
            secrets = secrets,
        )
        val systemVersion = (sanitizedDiagnostics?.get("systemVersion") as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotBlank() }
            ?: sanitize(diagnosticsSystemVersion)
        val attachments = mutableListOf<FeedbackAttachment>()
        if (ruleText.isNotBlank()) {
            attachments += FeedbackAttachment(
                name = "rules.txt",
                mimeType = "text/plain",
                data = encodeBase64Utf8(sanitize(ruleText)),
            )
        }
        var payload = createFeedbackPayload(
            clientId = createFeedbackId(),
            category = category,
            description = sanitize(description.trim()),
            contact = sanitize(contact.trim()),
            context = FeedbackContext(
                appVersion = sanitize(appVersionLabel),
                systemVersion = systemVersion,
                gkdVersion = sanitize(gkdVersion.trim()),
                gkdChannel = sanitize(gkdChannelLabel(gkdChannel)),
                page = sanitize(page),
                error = sanitize(errorText.trim()),
                env = sanitizedDiagnostics,
            ),
            attachments = attachments,
        )
        val existingDraft = savedDraft
        if (
            existingDraft != null &&
            payloadContentKey(existingDraft.payload) == payloadContentKey(payload)
        ) {
            payload = payload.copy(clientId = existingDraft.payload.clientId)
        }
        return payload
    }

    fun saveDraftOnly() {
        if (busy) return
        val payload = buildCurrentPayload()
        busy = true
        notice = null
        scope.launch {
            try {
                val draft = FeedbackDraft(payload, System.currentTimeMillis())
                withContext(Dispatchers.IO) { store.save(draft) }
                savedDraft = draft
                notice = "草稿已保存到本机，下次打开可继续编辑。"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cause: Exception) {
                notice = cause.message?.takeIf { it.isNotBlank() }
                    ?: "反馈草稿保存失败，请检查设备存储后重试。"
            } finally {
                busy = false
            }
        }
    }

    fun preparePreview() {
        if (busy) return
        val payload = buildCurrentPayload()
        val validation = validateFeedbackPayload(payload)
        if (!validation.isValid) {
            if (validation.descriptionError != null) {
                descriptionChecked = true
                runCatching { descriptionFocus.requestFocus() }
            }
            notice = validation.firstError()?.message ?: "请检查反馈内容。"
            return
        }
        busy = true
        notice = null
        scope.launch {
            try {
                val draft = FeedbackDraft(payload, System.currentTimeMillis())
                withContext(Dispatchers.IO) { store.save(draft) }
                savedDraft = draft
                preview = payload
                confirmed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cause: Exception) {
                notice = cause.message?.takeIf { it.isNotBlank() }
                    ?: "整理反馈内容失败，请稍后重试。"
            } finally {
                busy = false
            }
        }
    }

    fun resumeDraft(draft: FeedbackDraft) {
        val payload = draft.payload
        category = payload.category
        description = payload.description
        contact = payload.contact
        errorText = payload.context.error
        ruleText = payload.attachments
            .firstOrNull { it.mimeType == "text/plain" || it.name.endsWith(".txt") }
            ?.let { attachment -> decodeBase64Utf8(attachment.data) }
            .orEmpty()
        descriptionChecked = false
        preview = null
        confirmed = false
        notice = "已恢复本机草稿，可修改后重新预览。"
    }

    fun deleteSavedDraft() {
        if (busy) return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.clear() }
                savedDraft = null
                notice = "本地草稿已删除。"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "草稿删除失败，请检查设备存储后重试。"
            }
        }
    }

    fun send() {
        val current = preview ?: return
        if (!confirmed || busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                val draftToKeep = FeedbackDraft(current, System.currentTimeMillis())
                try {
                    withContext(Dispatchers.IO) { store.save(draftToKeep) }
                    savedDraft = draftToKeep
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (cause: Exception) {
                    notice = "保存草稿失败：${cause.message?.takeIf { it.isNotBlank() } ?: "未知错误"}。" +
                        "本次未发送，请检查设备存储后重试。"
                    return@launch
                }
                try {
                    val receipt = withContext(Dispatchers.IO) {
                        service.submitFeedback(current)
                    }
                    receiptId = receipt
                    preview = null
                    confirmed = false
                    savedDraft = null
                    runCatching {
                        withContext(Dispatchers.IO) { store.clear() }
                    }.onFailure {
                        notice = "反馈已提交，但本地草稿未能清除。再次发送同一草稿不会重复生成反馈。"
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (cause: Exception) {
                    notice = "${cause.message?.takeIf { it.isNotBlank() } ?: "发送失败"} " +
                        "已保留脱敏草稿，可稍后手动重试。"
                }
            } finally {
                busy = false
            }
        }
    }

    fun copyReceipt() {
        val id = receiptId ?: return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            notice = "复制失败：当前设备没有剪贴板服务。"
            return
        }
        runCatching {
            clipboard.setPrimaryClip(ClipData.newPlainText("反馈回执编号", id))
        }.onSuccess {
            copied = true
        }.onFailure {
            notice = "复制回执编号失败，请长按编号手动复制。"
        }
    }

    BackHandler {
        if (busy) return@BackHandler
        when {
            receiptId != null -> onClose()
            preview != null -> {
                preview = null
                confirmed = false
            }
            else -> onClose()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = tokens.bg,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GkdCircleIconButton(
                        icon = GkdLucideIcons.X,
                        contentDescription = "关闭意见反馈",
                        onClick = onClose,
                        enabled = !busy,
                        size = 38.dp,
                        iconSize = 18.dp,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = when {
                                receiptId != null -> "反馈已收到"
                                preview != null -> "预览反馈"
                                else -> "意见反馈"
                            },
                            color = tokens.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = tokens.fontFamily,
                        )
                        Text(
                            text = when {
                                receiptId != null -> "请保存反馈编号，便于后续查询"
                                preview != null -> "确认脱敏后的内容无误后再提交"
                                else -> "发送前自动脱敏，并可保存本机草稿"
                            },
                            color = tokens.muted,
                            fontSize = 11.5.sp,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
                ) {
                    val currentReceipt = receiptId
                    val currentPreview = preview
                    when {
                        currentReceipt != null -> {
                            GkdCard {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    GkdLeadingIconBadge(
                                        icon = GkdLucideIcons.Check,
                                        size = 56.dp,
                                        iconSize = 26.dp,
                                        containerColor = tokens.successSoft,
                                        iconTint = tokens.success,
                                    )
                                    Text(
                                        text = "反馈已收到",
                                        color = tokens.text,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = tokens.fontFamily,
                                    )
                                    Text(
                                        text = "反馈编号",
                                        color = tokens.muted,
                                        fontSize = 12.sp,
                                        fontFamily = tokens.fontFamily,
                                    )
                                    Surface(
                                        shape = tokens.controlShape,
                                        color = tokens.codeBg,
                                        border = BorderStroke(1.dp, tokens.border),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = currentReceipt,
                                            color = tokens.codeFg,
                                            fontSize = 15.sp,
                                            fontFamily = FontFamily.Monospace,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(14.dp),
                                        )
                                    }
                                    GkdPrimaryButton(
                                        text = if (copied) "已复制回执编号" else "复制回执编号",
                                        onClick = { copyReceipt() },
                                        icon = if (copied) GkdLucideIcons.Check else GkdLucideIcons.Copy,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    GkdTonalButton(
                                        text = "完成",
                                        onClick = onClose,
                                        enabled = !busy,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }

                        currentPreview != null -> {
                            Text(
                                text = "请核对以下将发送的内容",
                                color = tokens.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = tokens.fontFamily,
                            )
                            SectionCard(title = "基本信息") {
                                InfoRow("问题类型", currentPreview.category.label)
                                InfoRow("问题描述", currentPreview.description)
                                if (currentPreview.contact.isNotBlank()) {
                                    InfoRow("联系方式", currentPreview.contact)
                                }
                            }
                            SectionCard(title = "设备与版本") {
                                if (currentPreview.context.appVersion.isNotBlank()) {
                                    InfoRow("工具版本", currentPreview.context.appVersion)
                                }
                                InfoRow(
                                    "系统",
                                    currentPreview.context.systemVersion.ifBlank { "未获取到" },
                                )
                                if (currentPreview.context.gkdVersion.isNotBlank()) {
                                    val gkdLabel = listOf(
                                        currentPreview.context.gkdChannel,
                                        currentPreview.context.gkdVersion,
                                    ).filter { it.isNotBlank() }.joinToString(" · ")
                                    InfoRow("GKD 版本", gkdLabel)
                                }
                                InfoRow(
                                    "来源",
                                    currentPreview.context.page.ifBlank { "原生意见反馈" },
                                )
                            }
                            if (currentPreview.context.error.isNotBlank()) {
                                SectionCard(title = "错误信息") {
                                    Text(
                                        text = currentPreview.context.error,
                                        color = tokens.text2,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                            val env = currentPreview.context.env
                            if (env != null && env.isNotEmpty()) {
                                SectionCard(title = "自动附加的系统诊断") {
                                    Text(
                                        text = env.toString(),
                                        color = tokens.codeFg,
                                        fontSize = 11.5.sp,
                                        lineHeight = 17.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 160.dp)
                                            .verticalScroll(rememberScrollState()),
                                    )
                                }
                            }
                            SectionCard(title = "附带材料") {
                                if (currentPreview.attachments.isEmpty()) {
                                    Text(
                                        text = "未附带材料",
                                        color = tokens.muted,
                                        fontSize = 12.5.sp,
                                        fontFamily = tokens.fontFamily,
                                    )
                                } else {
                                    currentPreview.attachments.forEach { attachment ->
                                        Text(
                                            text = "${attachment.name} · ${attachment.mimeType}",
                                            color = tokens.text,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = tokens.fontFamily,
                                        )
                                        if (attachment.mimeType == "text/plain") {
                                            Text(
                                                text = decodeBase64Utf8(attachment.data)
                                                    ?: "[无法预览文本内容]",
                                                color = tokens.text2,
                                                fontSize = 12.sp,
                                                fontFamily = FontFamily.Monospace,
                                            )
                                        } else {
                                            Text(
                                                text = "二进制内容 " +
                                                    "${base64DecodedLength(attachment.data) ?: 0L} 字节",
                                                color = tokens.muted,
                                                fontSize = 12.sp,
                                                fontFamily = tokens.fontFamily,
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = "发送与隐私：反馈将发送到作者的私有后台，保留期限为 90 天。",
                                color = tokens.muted,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                fontFamily = tokens.fontFamily,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(tokens.controlShape)
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Checkbox(
                                    checked = confirmed,
                                    onCheckedChange = { confirmed = it },
                                    enabled = !busy,
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = tokens.primary,
                                        uncheckedColor = tokens.muted,
                                        checkmarkColor = tokens.onPrimary,
                                    ),
                                )
                                Text(
                                    text = "我已检查，同意发送上述内容",
                                    color = tokens.text,
                                    fontSize = 13.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                            }
                            GkdPrimaryButton(
                                text = if (busy) "正在提交…" else "提交反馈",
                                onClick = { send() },
                                icon = if (busy) GkdLucideIcons.Loader2 else GkdLucideIcons.Check,
                                enabled = confirmed && !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GkdTonalButton(
                                text = "返回修改",
                                onClick = {
                                    if (!busy) {
                                        preview = null
                                        confirmed = false
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GkdTonalButton(
                                text = "稍后再发",
                                onClick = onClose,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        else -> {
                            savedDraft?.let { draft ->
                                SectionCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        GkdLeadingIconBadge(
                                            icon = GkdLucideIcons.Pencil,
                                            size = 36.dp,
                                            iconSize = 17.dp,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = "有一份已脱敏草稿",
                                                color = tokens.text,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = tokens.fontFamily,
                                            )
                                            Text(
                                                text = formatDraftTime(draft.savedAt),
                                                color = tokens.muted,
                                                fontSize = 11.5.sp,
                                                fontFamily = tokens.fontFamily,
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        GkdTonalButton(
                                            text = "继续草稿",
                                            onClick = { resumeDraft(draft) },
                                            icon = GkdLucideIcons.Check,
                                            enabled = !busy,
                                            compact = true,
                                            modifier = Modifier.weight(1f),
                                        )
                                        GkdDangerButton(
                                            text = "删除草稿",
                                            onClick = { deleteSavedDraft() },
                                            icon = GkdLucideIcons.Trash2,
                                            enabled = !busy,
                                            compact = true,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }

                            Text(
                                text = "问题类型",
                                color = tokens.text,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = tokens.fontFamily,
                            )
                            GkdSegmentedControl(
                                options = FeedbackCategory.entries.map { item ->
                                    GkdSegmentOption(value = item, label = item.label)
                                },
                                selected = category,
                                onSelect = { category = it },
                                enabled = !busy,
                                fillWidth = true,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            GkdFilledTextField(
                                value = description,
                                onValueChange = { value ->
                                    if (value.length <= FEEDBACK_MAX_DESCRIPTION_LENGTH) {
                                        description = value
                                        if (value.isNotBlank()) descriptionChecked = false
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(descriptionFocus),
                                placeholder = "请描述遇到的问题、复现步骤或希望增加的功能",
                                label = "问题描述（必填）",
                                errorText = if (descriptionInvalid) {
                                    FEEDBACK_DESCRIPTION_REQUIRED_MESSAGE
                                } else {
                                    null
                                },
                                enabled = !busy,
                                singleLine = false,
                                maxLines = 6,
                            )

                            GkdFilledTextField(
                                value = contact,
                                onValueChange = { value ->
                                    if (value.length <= FEEDBACK_MAX_CONTACT_LENGTH) {
                                        contact = value
                                    }
                                },
                                placeholder = "邮箱、QQ 或其他可联系到你的方式",
                                label = "联系方式（选填）",
                                enabled = !busy,
                                singleLine = true,
                            )

                            SectionCard(title = "附带材料（选填）") {
                                GkdFilledTextField(
                                    value = ruleText,
                                    onValueChange = { value ->
                                        if (value.length <= MAX_RULE_TEXT_LENGTH) {
                                            ruleText = value
                                        }
                                    },
                                    label = "附带规则文本",
                                    enabled = !busy,
                                    singleLine = false,
                                    maxLines = 6,
                                )
                                Text(
                                    text = "非空时作为 rules.txt 附件发送，发送前会脱敏",
                                    color = tokens.muted,
                                    fontSize = 11.5.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                                GkdFilledTextField(
                                    value = errorText,
                                    onValueChange = { value ->
                                        if (value.length <= MAX_ERROR_TEXT_LENGTH) {
                                            errorText = value
                                        }
                                    },
                                    label = "错误信息",
                                    enabled = !busy,
                                    singleLine = false,
                                    maxLines = 5,
                                )
                                Text(
                                    text = "会写入反馈上下文，自动附加最近崩溃诊断",
                                    color = tokens.muted,
                                    fontSize = 11.5.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                                GkdFilledTextField(
                                    value = sensitiveWords,
                                    onValueChange = { value ->
                                        if (value.length <= MAX_ERROR_TEXT_LENGTH) {
                                            sensitiveWords = value
                                        }
                                    },
                                    label = "敏感词脱敏（选填）",
                                    enabled = !busy,
                                    singleLine = false,
                                    maxLines = 4,
                                )
                                Text(
                                    text = "多个词用逗号或换行分隔，发送前替换为 [REDACTED]",
                                    color = tokens.muted,
                                    fontSize = 11.5.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                            }

                            SectionCard(title = "自动附加的系统诊断") {
                                Text(
                                    text = "将自动附带系统版本、WebView 版本、显示参数与最近一次崩溃信息；" +
                                        "诊断内容同样会先按敏感词与密钥规则脱敏。",
                                    color = tokens.text2,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    fontFamily = tokens.fontFamily,
                                )
                                if (diagnosticsSystemVersion.isNotBlank()) {
                                    Text(
                                        text = "系统：$diagnosticsSystemVersion",
                                        color = tokens.muted,
                                        fontSize = 12.sp,
                                        fontFamily = tokens.fontFamily,
                                    )
                                }
                                if (diagnosticsLastCrash.isNotBlank()) {
                                    Text(
                                        text = "检测到最近一次崩溃记录，已自动填入「错误信息」。",
                                        color = tokens.muted,
                                        fontSize = 12.sp,
                                        fontFamily = tokens.fontFamily,
                                    )
                                }
                            }

                            GkdPrimaryButton(
                                text = if (busy) "正在整理…" else "预览将要发送的内容",
                                onClick = { preparePreview() },
                                icon = if (busy) GkdLucideIcons.Loader2 else GkdLucideIcons.FileText,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            GkdTonalButton(
                                text = "保存草稿",
                                onClick = { saveDraftOnly() },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        notice?.let { message ->
            GkdFloatingToast(
                text = message,
                tone = GkdPillTone.SUCCESS,
                onDismiss = { notice = null },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = GkdTheme.tokens
    GkdCard(
        modifier = modifier,
        padding = PaddingValues(tokens.cardPad),
    ) {
        if (title != null) {
            Text(
                text = title,
                color = tokens.text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
            Spacer(Modifier.size(10.dp))
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val tokens = GkdTheme.tokens
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            color = tokens.muted,
            fontSize = 11.5.sp,
            fontFamily = tokens.fontFamily,
        )
        Text(
            text = value,
            color = tokens.text,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontFamily = tokens.fontFamily,
        )
    }
}

private fun readAppVersionLabel(context: Context): String = runCatching {
    @Suppress("DEPRECATION")
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val versionName = info.versionName?.takeIf { it.isNotBlank() } ?: "0.0.0"
    val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.longVersionCode
    } else {
        info.versionCode.toLong()
    }
    "$versionName ($versionCode)"
}.getOrDefault("")

private fun composeInitialError(initialError: String, lastCrash: String): String {
    val base = initialError.trim().takeLast(900)
    val crash = lastCrash.trim().take(3000)
    if (crash.isEmpty()) return initialError.trim().take(MAX_ERROR_TEXT_LENGTH)
    return buildString {
        if (base.isNotEmpty()) {
            append(base)
            append('\n')
        }
        append("最近一次应用异常：\n")
        append(crash)
    }.take(MAX_ERROR_TEXT_LENGTH)
}

private fun payloadContentKey(payload: FeedbackPayload): String {
    val obj = feedbackPayloadToJsonObject(payload)
    return JsonObject(obj.filterKeys { it != "clientId" }).toString()
}

private fun gkdChannelLabel(channel: String): String = when (
    channel.trim().lowercase(Locale.ROOT)
) {
    "beta" -> "测试版"
    "stable" -> "正式版"
    else -> channel.trim()
}

private fun formatDraftTime(savedAt: Long): String = runCatching {
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(savedAt))
}.getOrDefault("")

private fun encodeBase64Utf8(value: String): String =
    Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

private fun decodeBase64Utf8(data: String): String? = runCatching {
    String(Base64.decode(data, Base64.DEFAULT), Charsets.UTF_8)
}.getOrNull()
