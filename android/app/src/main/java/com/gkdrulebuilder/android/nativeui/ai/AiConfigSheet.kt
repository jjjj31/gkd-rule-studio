package com.gkdrulebuilder.android.nativeui.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.ai.AiConnectionState
import com.gkdrulebuilder.android.ai.AiConnectionStatus
import com.gkdrulebuilder.android.ai.AiErrorCategory
import com.gkdrulebuilder.android.ai.AiHttpService
import com.gkdrulebuilder.android.ai.AiModelProfile
import com.gkdrulebuilder.android.ai.AiModelProfileStore
import com.gkdrulebuilder.android.ai.AiProfileStore
import com.gkdrulebuilder.android.ai.categorizeAiErrorMessage
import com.gkdrulebuilder.android.ai.clearCurrentProfile
import com.gkdrulebuilder.android.ai.createEmptyAiModelConfig
import com.gkdrulebuilder.android.ai.deleteAiProfile
import com.gkdrulebuilder.android.ai.getActiveAiProfile
import com.gkdrulebuilder.android.ai.mergeSavedAiProfileConfig
import com.gkdrulebuilder.android.ai.redactSecrets
import com.gkdrulebuilder.android.ai.setActiveAiProfile
import com.gkdrulebuilder.android.ai.upsertAiProfile
import com.gkdrulebuilder.android.domain.ai.AiMaxTokensField
import com.gkdrulebuilder.android.domain.ai.AiModelConfig
import com.gkdrulebuilder.android.domain.ai.AiThinkingLevel
import com.gkdrulebuilder.android.domain.ai.DEFAULT_AI_MAX_TOKENS
import com.gkdrulebuilder.android.domain.ai.normalizeAiConfig
import com.gkdrulebuilder.android.nativeui.design.GkdBottomSheetShell
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdFilledTextField
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdModalDialogShell
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdSubCard
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class AiSheetNotice(
    val text: String,
    val isError: Boolean,
)

private fun newProfileDraft(): AiModelProfile = AiModelProfile(
    id = "ai-profile-new-${System.currentTimeMillis()}",
    name = "",
    config = createEmptyAiModelConfig(),
)

private val THINKING_LEVEL_OPTIONS: List<Pair<AiThinkingLevel, String>> = listOf(
    AiThinkingLevel.NONE to "跟随默认",
    AiThinkingLevel.OFF to "关闭",
    AiThinkingLevel.LOW to "低",
    AiThinkingLevel.MEDIUM to "中",
    AiThinkingLevel.HIGH to "高",
)

/**
 * 设置页「内置 AI 模型配置」面板。
 * 直接读写 `gkd_ui_prefs` 中与 WebView 共用的键，返回键先关闭模型选择器，再关闭本面板。
 */
@Composable
fun AiConfigSheet(
    store: AiProfileStore,
    initialStore: AiModelProfileStore,
    initialStatus: AiConnectionStatus,
    onStoreChanged: (AiModelProfileStore) -> Unit,
    onStatusChanged: (AiConnectionStatus) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    httpService: AiHttpService? = null,
) {
    val tokens = GkdTheme.tokens
    val service = remember(httpService) { httpService ?: AiHttpService() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var storeState by remember { mutableStateOf(initialStore) }
    var draft by remember {
        mutableStateOf(getActiveAiProfile(initialStore) ?: newProfileDraft())
    }
    var showKey by remember { mutableStateOf(false) }
    var fieldErrors by remember { mutableStateOf(AiConfigFieldErrors()) }
    var modelOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelPickerOpen by remember { mutableStateOf(false) }
    var modelSearchQuery by remember { mutableStateOf("") }
    var modelsLoading by remember { mutableStateOf(false) }
    var thinkingPickerOpen by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var connectionStatus by remember { mutableStateOf(initialStatus) }
    var notice by remember { mutableStateOf<AiSheetNotice?>(null) }
    var copied by remember { mutableStateOf(false) }
    var temperatureInput by remember { mutableStateOf(formatTemperature(draft.config.temperature)) }
    var timeoutInput by remember { mutableStateOf(draft.config.timeoutMs.toString()) }

    val baseUrlFocus = remember { FocusRequester() }
    val apiKeyFocus = remember { FocusRequester() }
    val modelFocus = remember { FocusRequester() }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    fun applyStore(next: AiModelProfileStore) {
        storeState = next
        onStoreChanged(next)
    }

    fun applyStatus(next: AiConnectionStatus) {
        connectionStatus = next
        onStatusChanged(next)
    }

    fun syncInputs(config: AiModelConfig) {
        temperatureInput = formatTemperature(config.temperature)
        timeoutInput = config.timeoutMs.toString()
    }

    fun resetDraftState(profile: AiModelProfile) {
        draft = profile
        syncInputs(profile.config)
        fieldErrors = AiConfigFieldErrors()
        modelOptions = emptyList()
        modelPickerOpen = false
        modelSearchQuery = ""
        thinkingPickerOpen = false
        notice = null
    }

    fun updateConfig(transform: (AiModelConfig) -> AiModelConfig) {
        val before = draft.config
        val transformed = transform(before)
        val targetChanged =
            transformed.baseURL != before.baseURL || transformed.model != before.model
        val thinkingChanged = transformed.thinkingLevel != before.thinkingLevel
        val next = when {
            targetChanged -> transformed.copy(
                maxTokens = DEFAULT_AI_MAX_TOKENS,
                maxTokensCeiling = 0,
                maxTokensField = AiMaxTokensField.AUTO,
                thinkingUnsupported = false,
            )
            thinkingChanged -> transformed.copy(thinkingUnsupported = false)
            else -> transformed
        }
        draft = draft.copy(config = next)
    }

    fun validate(
        fields: List<AiConfigField> = listOf(
            AiConfigField.BASE_URL,
            AiConfigField.API_KEY,
            AiConfigField.MODEL,
        ),
    ): Boolean {
        val errors = validateAiConfigFields(draft.config, fields)
        fieldErrors = errors
        val firstInvalid = firstInvalidAiConfigField(errors) ?: return true
        val requester = when (firstInvalid) {
            AiConfigField.BASE_URL -> baseUrlFocus
            AiConfigField.API_KEY -> apiKeyFocus
            AiConfigField.MODEL -> modelFocus
        }
        runCatching { requester.requestFocus() }
        return false
    }

    fun selectProfile(profile: AiModelProfile) {
        val latest = runCatching { store.loadStore() }.getOrDefault(storeState)
        val saved = runCatching {
            store.saveStore(setActiveAiProfile(latest, profile.id))
        }.getOrNull()
        if (saved == null) {
            notice = AiSheetNotice("切换模型配置失败，请检查设备存储空间后重试。", isError = true)
            return
        }
        applyStore(saved)
        resetDraftState(getActiveAiProfile(saved) ?: profile)
    }

    fun saveProfile() {
        if (!validate()) return
        val normalizedConfig = normalizeAiConfig(draft.config)
        val latest = runCatching { store.loadStore() }.getOrDefault(storeState)
        val existing = latest.profiles.firstOrNull { it.id == draft.id }
            ?: storeState.profiles.firstOrNull { it.id == draft.id }
        val candidate = draft.copy(
            name = draft.name.trim(),
            config = mergeSavedAiProfileConfig(existing?.config, normalizedConfig),
        )
        val saved = runCatching {
            store.saveStore(upsertAiProfile(latest, candidate, activate = true))
        }.getOrNull()
        if (saved == null) {
            notice = AiSheetNotice("保存模型配置失败，请检查设备存储空间后重试。", isError = true)
            return
        }
        applyStore(saved)
        val active = getActiveAiProfile(saved) ?: candidate
        draft = active
        syncInputs(active.config)
        fieldErrors = AiConfigFieldErrors()
        notice = AiSheetNotice("模型配置已保存：${active.name}", isError = false)
    }

    fun deleteCurrent() {
        val isNewDraft = storeState.profiles.none { it.id == draft.id }
        if (isNewDraft) {
            val active = getActiveAiProfile(storeState)
            if (active != null) resetDraftState(active) else resetDraftState(newProfileDraft())
            return
        }
        if (storeState.profiles.size <= 1) return
        val latest = runCatching { store.loadStore() }.getOrDefault(storeState)
        val saved = runCatching {
            store.saveStore(deleteAiProfile(latest, draft.id))
        }.getOrNull()
        if (saved == null) {
            notice = AiSheetNotice("删除模型配置失败，请检查设备存储空间后重试。", isError = true)
            return
        }
        applyStore(saved)
        getActiveAiProfile(saved)?.let { active -> resetDraftState(active) }
        notice = AiSheetNotice("模型配置已删除", isError = false)
    }

    fun clearCurrent() {
        val isExisting = storeState.profiles.any { it.id == draft.id }
        val clearedConfig = createEmptyAiModelConfig(draft.config)
        draft = draft.copy(config = clearedConfig)
        syncInputs(clearedConfig)
        fieldErrors = AiConfigFieldErrors()
        modelOptions = emptyList()
        modelPickerOpen = false
        modelSearchQuery = ""
        thinkingPickerOpen = false
        if (!isExisting) {
            notice = AiSheetNotice("当前模型配置已清空", isError = false)
            return
        }
        val latest = runCatching { store.loadStore() }.getOrDefault(storeState)
        val saved = runCatching {
            store.saveStore(clearCurrentProfile(latest, draft.id))
        }.getOrNull()
        if (saved == null) {
            notice = AiSheetNotice("清空模型配置失败，请检查设备存储空间后重试。", isError = true)
            return
        }
        applyStore(saved)
        getActiveAiProfile(saved)?.takeIf { it.id == draft.id }?.let { active ->
            draft = active
            syncInputs(active.config)
        }
        notice = AiSheetNotice("当前模型配置已清空", isError = false)
    }

    fun fetchModels() {
        if (!validate(listOf(AiConfigField.BASE_URL, AiConfigField.API_KEY))) return
        val config = normalizeAiConfig(draft.config)
        if (config.baseURL.isEmpty() || config.apiKey.isEmpty()) return
        modelsLoading = true
        notice = null
        scope.launch {
            try {
                val models = withContext(Dispatchers.IO) {
                    service.fetchModels(
                        baseUrl = config.baseURL,
                        apiKey = config.apiKey,
                        timeoutMs = minOf(config.timeoutMs, 30000),
                    )
                }
                modelOptions = models
                if (models.isEmpty()) {
                    notice = AiSheetNotice("服务商没有返回可用模型", isError = false)
                } else {
                    modelSearchQuery = ""
                    modelPickerOpen = true
                }
            } catch (cause: CancellationException) {
                throw cause
            } catch (cause: Exception) {
                notice = AiSheetNotice(formatAiError(cause, config.apiKey), isError = true)
            } finally {
                modelsLoading = false
            }
        }
    }

    fun testCurrentConnection() {
        if (!validate()) return
        val config = normalizeAiConfig(draft.config)
        testing = true
        notice = null
        applyStatus(
            AiConnectionStatus(
                status = AiConnectionState.TESTING,
                message = "",
                testedAt = System.currentTimeMillis(),
            ),
        )
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { service.testConnection(config) }
                val nextStatus = AiConnectionStatus(
                    status = if (result.ok) AiConnectionState.CONNECTED else AiConnectionState.FAILED,
                    message = result.message,
                    testedAt = System.currentTimeMillis(),
                )
                applyStatus(nextStatus)
                runCatching { store.saveConnectionStatus(nextStatus) }
                val diagnosis = result.diagnosis
                val noticeText = if (
                    !result.ok &&
                    diagnosis != null &&
                    diagnosis.category != AiErrorCategory.UNKNOWN
                ) {
                    "${result.message}\n${diagnosis.hint}"
                } else {
                    result.message
                }
                notice = AiSheetNotice(noticeText, isError = !result.ok)
            } catch (cause: CancellationException) {
                throw cause
            } catch (cause: Exception) {
                val message = formatAiError(cause, config.apiKey)
                val failedStatus = AiConnectionStatus(
                    status = AiConnectionState.FAILED,
                    message = message,
                    testedAt = System.currentTimeMillis(),
                )
                applyStatus(failedStatus)
                runCatching { store.saveConnectionStatus(failedStatus) }
                notice = AiSheetNotice(message, isError = true)
            } finally {
                testing = false
            }
        }
    }

    fun copyDiagnosticText(rawText: String) {
        val secrets = collectAiSecrets(storeState, listOf(draft.config.apiKey))
        val safeText = redactSecrets(rawText, secrets)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("GKD AI 诊断", safeText))
        copied = true
    }

    val isNewDraft = storeState.profiles.none { it.id == draft.id }
    val activeDiagnosis = if (
        connectionStatus.status == AiConnectionState.FAILED &&
        connectionStatus.message.isNotBlank()
    ) {
        categorizeAiErrorMessage(connectionStatus.message)
    } else {
        null
    }

    GkdModalDialogShell(
        title = "模型配置",
        onDismiss = onClose,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                storeState.profiles.forEach { profile ->
                    AiProfileChip(
                        name = profile.name,
                        model = profile.config.model,
                        selected = !isNewDraft && profile.id == draft.id,
                        onClick = { selectProfile(profile) },
                    )
                }
                AiProfileChip(
                    name = "新配置",
                    model = "添加",
                    selected = isNewDraft,
                    onClick = { resetDraftState(newProfileDraft()) },
                )
            }

            AiFieldLabel("名称")
            GkdFilledTextField(
                value = draft.name,
                onValueChange = { value -> draft = draft.copy(name = value) },
                placeholder = "留空时自动使用「模型 / 域名」",
                singleLine = true,
            )

            AiFieldLabel("Base URL（必填）")
            GkdFilledTextField(
                value = draft.config.baseURL,
                onValueChange = { value ->
                    fieldErrors = fieldErrors.copy(baseURL = null)
                    updateConfig { config -> config.copy(baseURL = value) }
                },
                modifier = Modifier.focusRequester(baseUrlFocus),
                placeholder = "https://api.openai.com/v1",
                errorText = fieldErrors.baseURL,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )

            AiFieldLabel("API Key（必填）")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GkdFilledTextField(
                    value = draft.config.apiKey,
                    onValueChange = { value ->
                        fieldErrors = fieldErrors.copy(apiKey = null)
                        updateConfig { config -> config.copy(apiKey = value) }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(apiKeyFocus),
                    placeholder = "sk-…",
                    errorText = fieldErrors.apiKey,
                    singleLine = true,
                    visualTransformation = if (showKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                GkdCircleIconButton(
                    icon = if (showKey) GkdLucideIcons.EyeOff else GkdLucideIcons.Eye,
                    contentDescription = if (showKey) "隐藏 API Key" else "显示 API Key",
                    onClick = { showKey = !showKey },
                    size = 44.dp,
                    iconSize = 18.dp,
                )
            }

            AiFieldLabel("Model（必填）")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GkdFilledTextField(
                    value = draft.config.model,
                    onValueChange = { value ->
                        fieldErrors = fieldErrors.copy(model = null)
                        updateConfig { config -> config.copy(model = value) }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(modelFocus),
                    placeholder = "gpt-4.1-mini",
                    errorText = fieldErrors.model,
                    singleLine = true,
                )
                GkdCircleIconButton(
                    icon = if (modelsLoading) GkdLucideIcons.Loader2 else GkdLucideIcons.ListChecks,
                    contentDescription = "拉取模型列表",
                    onClick = { fetchModels() },
                    enabled = !modelsLoading,
                    size = 44.dp,
                    iconSize = 18.dp,
                )
            }

            if (modelOptions.isNotEmpty()) {
                GkdTonalButton(
                    text = "选择已拉取模型（${modelOptions.size} 个）",
                    onClick = {
                        modelSearchQuery = ""
                        modelPickerOpen = true
                    },
                    icon = GkdLucideIcons.ListChecks,
                    compact = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    AiFieldLabel("Temperature")
                    GkdFilledTextField(
                        value = temperatureInput,
                        onValueChange = { value ->
                            temperatureInput = value
                            parseTemperature(value)?.let { parsed ->
                                updateConfig { config -> config.copy(temperature = parsed) }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    AiFieldLabel("Timeout(ms)")
                    GkdFilledTextField(
                        value = timeoutInput,
                        onValueChange = { value ->
                            timeoutInput = value
                            value.trim().toIntOrNull()?.takeIf { it > 0 }?.let { parsedMs ->
                                updateConfig { config -> config.copy(timeoutMs = parsedMs) }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            }

            AiFieldLabel("思考档位")
            Surface(
                shape = tokens.controlShape,
                color = tokens.inputBg,
                border = BorderStroke(
                    1.dp,
                    if (tokens.inputBorder != Color.Transparent) tokens.inputBorder else tokens.border,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(tokens.controlShape)
                    .clickable { thinkingPickerOpen = true },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (draft.config.thinkingLevel == AiThinkingLevel.NONE) {
                            "跟随默认（不发送）"
                        } else {
                            thinkingLevelLabel(draft.config.thinkingLevel)
                        },
                        color = tokens.text,
                        fontSize = 13.5.sp,
                        fontFamily = tokens.fontFamily,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = GkdLucideIcons.ChevronRight,
                        contentDescription = null,
                        tint = tokens.muted,
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(90f),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(tokens.controlShape)
                    .clickable {
                        updateConfig { config ->
                            config.copy(supportsMultimodal = !config.supportsMultimodal)
                        }
                    }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Checkbox(
                    checked = draft.config.supportsMultimodal,
                    onCheckedChange = { checked ->
                        updateConfig { config -> config.copy(supportsMultimodal = checked) }
                    },
                    colors = CheckboxDefaults.colors(
                        checkedColor = tokens.primary,
                        uncheckedColor = tokens.muted,
                        checkmarkColor = tokens.onPrimary,
                    ),
                )
                Text(
                    text = "支持多模态",
                    color = tokens.text,
                    fontSize = 13.5.sp,
                    fontFamily = tokens.fontFamily,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "连通状态",
                    color = tokens.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                )
                AiConnectionStatusCapsule(status = connectionStatus)
            }

            if (
                connectionStatus.status == AiConnectionState.CONNECTED &&
                connectionStatus.message.isNotBlank()
            ) {
                Text(
                    text = connectionStatus.message,
                    color = tokens.primary,
                    fontSize = 12.sp,
                    fontFamily = tokens.fontFamily,
                )
            }

            if (activeDiagnosis != null) {
                val diagnosticText = buildString {
                    append(connectionStatus.message)
                    if (activeDiagnosis.hint.isNotBlank()) {
                        append("\n")
                        append("修正建议：")
                        append(activeDiagnosis.hint)
                    }
                }
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.dangerSoft,
                    contentColor = tokens.danger,
                    border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "连接异常诊断",
                            color = tokens.danger,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                        )
                        Text(
                            text = connectionStatus.message,
                            color = tokens.danger,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontFamily = tokens.fontFamily,
                        )
                        if (activeDiagnosis.hint.isNotBlank()) {
                            Text(
                                text = "修正建议：${activeDiagnosis.hint}",
                                color = tokens.danger,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                fontFamily = tokens.fontFamily,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            GkdTonalButton(
                                text = if (copied) "已复制脱敏诊断" else "复制脱敏诊断",
                                onClick = { copyDiagnosticText(diagnosticText) },
                                icon = if (copied) GkdLucideIcons.Check else GkdLucideIcons.Copy,
                                compact = true,
                            )
                        }
                    }
                }
            }

            GkdPrimaryButton(
                text = "保存",
                onClick = { saveProfile() },
                icon = GkdLucideIcons.KeyRound,
                modifier = Modifier.fillMaxWidth(),
            )
            GkdTonalButton(
                text = if (testing) "测试中…" else "测试连接",
                onClick = { testCurrentConnection() },
                icon = if (testing) GkdLucideIcons.Loader2 else GkdLucideIcons.RefreshCw,
                enabled = !testing,
                modifier = Modifier.fillMaxWidth(),
            )
            GkdTonalButton(
                text = "删除当前",
                onClick = { deleteCurrent() },
                icon = GkdLucideIcons.Trash2,
                enabled = isNewDraft || storeState.profiles.size > 1,
                modifier = Modifier.fillMaxWidth(),
            )
            GkdTonalButton(
                text = "清空当前",
                onClick = { clearCurrent() },
                icon = GkdLucideIcons.Trash2,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        notice?.let { currentNotice ->
            AiNoticeRow(
                notice = currentNotice,
                copied = copied,
                onCopy = { copyDiagnosticText(currentNotice.text) },
                onDismiss = { notice = null },
            )
        }
    }

    if (thinkingPickerOpen) {
        GkdBottomSheetShell(
            title = "思考档位",
            subtitle = thinkingLevelHint(draft.config.thinkingLevel),
            onDismiss = { thinkingPickerOpen = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                THINKING_LEVEL_OPTIONS.forEach { (level, label) ->
                    val selected = draft.config.thinkingLevel == level
                    GkdSubCard(
                        selected = selected,
                        onClick = {
                            updateConfig { config -> config.copy(thinkingLevel = level) }
                            thinkingPickerOpen = false
                        },
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = label,
                                color = if (selected) tokens.onPrimarySoft else tokens.text,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = tokens.fontFamily,
                            )
                            Text(
                                text = thinkingLevelHint(level),
                                color = if (selected) tokens.onPrimarySoft.copy(alpha = 0.78f) else tokens.muted,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                fontFamily = tokens.fontFamily,
                            )
                        }
                        if (selected) {
                            Icon(
                                imageVector = GkdLucideIcons.Check,
                                contentDescription = "当前档位",
                                tint = tokens.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (modelPickerOpen && modelOptions.isNotEmpty()) {
        val filteredModels = filterAiModels(modelOptions, modelSearchQuery)
        GkdBottomSheetShell(
            title = "选择模型（${filteredModels.size}/${modelOptions.size}）",
            onDismiss = {
                modelPickerOpen = false
                modelSearchQuery = ""
            },
        ) {
            GkdFilledTextField(
                value = modelSearchQuery,
                onValueChange = { value -> modelSearchQuery = value },
                placeholder = "输入关键词筛选，如 deepseek / flash",
                leadingIcon = GkdLucideIcons.Search,
                singleLine = true,
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (filteredModels.isEmpty()) {
                    item {
                        Text(
                            text = "没有匹配「${modelSearchQuery.trim()}」的模型",
                            color = tokens.muted,
                            fontSize = 12.5.sp,
                            fontFamily = tokens.fontFamily,
                            modifier = Modifier.padding(vertical = 14.dp),
                        )
                    }
                } else {
                    items(filteredModels, key = { model -> model }) { model ->
                        val selected = draft.config.model == model
                        GkdSubCard(
                            selected = selected,
                            onClick = {
                                fieldErrors = fieldErrors.copy(model = null)
                                updateConfig { config -> config.copy(model = model) }
                                modelPickerOpen = false
                                modelSearchQuery = ""
                            },
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = GkdLucideIcons.Check,
                                    contentDescription = "当前模型",
                                    tint = tokens.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Text(
                                text = model,
                                color = if (selected) tokens.onPrimarySoft else tokens.text,
                                fontSize = 13.sp,
                                fontFamily = tokens.fontFamily,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = if (selected) 8.dp else 0.dp),
                            )
                            if (selected) {
                                Text(
                                    text = "当前",
                                    color = tokens.primary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = tokens.fontFamily,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiFieldLabel(text: String) {
    val tokens = GkdTheme.tokens
    Text(
        text = text,
        color = tokens.text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = tokens.fontFamily,
    )
}

@Composable
private fun AiNoticeRow(
    notice: AiSheetNotice,
    copied: Boolean,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val bg = if (notice.isError) tokens.dangerSoft else tokens.surface2
    val fg = if (notice.isError) tokens.danger else tokens.text
    val borderColor = if (notice.isError) tokens.danger.copy(alpha = 0.35f) else tokens.border
    Surface(
        shape = tokens.controlShape,
        color = bg,
        contentColor = fg,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = notice.text,
                color = fg,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(max = 120.dp)
                    .verticalScroll(rememberScrollState()),
            )
            if (notice.isError) {
                GkdTonalButton(
                    text = if (copied) "已复制" else "复制",
                    onClick = onCopy,
                    icon = if (copied) GkdLucideIcons.Check else GkdLucideIcons.Copy,
                    compact = true,
                )
            }
            GkdCircleIconButton(
                icon = GkdLucideIcons.X,
                contentDescription = "关闭提示",
                onClick = onDismiss,
                size = 30.dp,
                iconSize = 14.dp,
            )
        }
    }
}

@Composable
private fun AiProfileChip(
    name: String,
    model: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val shape = tokens.controlShape
    val bg = if (selected) tokens.primarySoft else tokens.surface2
    val border = if (selected) tokens.primary else tokens.border
    val titleColor = if (selected) tokens.onPrimarySoft else tokens.text
    val subColor = if (selected) tokens.onPrimarySoft.copy(alpha = 0.78f) else tokens.muted
    Surface(
        shape = shape,
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = modifier
            .widthIn(min = 132.dp, max = 210.dp)
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = name.ifBlank { "未命名配置" },
                color = titleColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = model.ifBlank { "未填写模型" },
                color = subColor,
                fontSize = 11.5.sp,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun AiConnectionStatusCapsule(
    status: AiConnectionStatus,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val presentation = presentAiConnectionStatus(status)
    if (presentation.tone == AiStatusTone.PROGRESS) {
        Surface(
            shape = tokens.chipShape,
            color = tokens.primarySoft,
            border = if (tokens.isCyberpunk) {
                BorderStroke(1.dp, tokens.primary.copy(alpha = 0.4f))
            } else {
                null
            },
            modifier = modifier,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp,
                    color = tokens.primary,
                )
                Text(
                    text = presentation.label,
                    color = tokens.onPrimarySoft,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                )
            }
        }
        return
    }
    val tone = when (presentation.tone) {
        AiStatusTone.SUCCESS -> GkdPillTone.SUCCESS
        AiStatusTone.ERROR -> GkdPillTone.DANGER
        else -> GkdPillTone.NEUTRAL
    }
    val dotColor = when (presentation.tone) {
        AiStatusTone.SUCCESS -> tokens.success
        AiStatusTone.ERROR -> tokens.danger
        else -> tokens.muted
    }
    GkdStatusPill(
        text = presentation.label,
        tone = tone,
        modifier = modifier,
        dotColor = dotColor,
    )
}
