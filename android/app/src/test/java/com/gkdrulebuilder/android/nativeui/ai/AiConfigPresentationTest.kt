package com.gkdrulebuilder.android.nativeui.ai

import com.gkdrulebuilder.android.ai.AiConnectionDiagnosis
import com.gkdrulebuilder.android.ai.AiConnectionState
import com.gkdrulebuilder.android.ai.AiConnectionStatus
import com.gkdrulebuilder.android.ai.AiErrorCategory
import com.gkdrulebuilder.android.ai.AiModelProfile
import com.gkdrulebuilder.android.ai.AiModelProfileStore
import com.gkdrulebuilder.android.ai.AiServiceException
import com.gkdrulebuilder.android.ai.createAiProfile
import com.gkdrulebuilder.android.domain.ai.AiModelConfig
import com.gkdrulebuilder.android.domain.ai.AiThinkingLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiConfigPresentationTest {

    @Test
    fun validateRequiredFieldsReportsErrorsInVisualOrder() {
        val empty = AiModelConfig(baseURL = " ", apiKey = "", model = "\t")
        val errors = validateAiConfigFields(empty)
        assertEquals(AI_BASE_URL_REQUIRED_MESSAGE, errors.baseURL)
        assertEquals(AI_API_KEY_REQUIRED_MESSAGE, errors.apiKey)
        assertEquals(AI_MODEL_REQUIRED_MESSAGE, errors.model)
        assertTrue(errors.hasErrors)
        assertEquals(AiConfigField.BASE_URL, firstInvalidAiConfigField(errors))

        val missingKey = AiModelConfig(baseURL = "https://api.example.com/v1", apiKey = " ", model = "m")
        val keyErrors = validateAiConfigFields(missingKey)
        assertNull(keyErrors.baseURL)
        assertEquals(AI_API_KEY_REQUIRED_MESSAGE, keyErrors.apiKey)
        assertNull(keyErrors.model)
        assertEquals(AiConfigField.API_KEY, firstInvalidAiConfigField(keyErrors))

        val missingModel = AiModelConfig(baseURL = "https://api.example.com/v1", apiKey = "sk-key", model = "")
        val modelErrors = validateAiConfigFields(missingModel)
        assertNull(modelErrors.baseURL)
        assertNull(modelErrors.apiKey)
        assertEquals(AI_MODEL_REQUIRED_MESSAGE, modelErrors.model)
        assertEquals(AiConfigField.MODEL, firstInvalidAiConfigField(modelErrors))

        val subsetErrors = validateAiConfigFields(
            config = AiModelConfig(baseURL = "", apiKey = "", model = ""),
            fields = listOf(AiConfigField.BASE_URL, AiConfigField.API_KEY),
        )
        assertEquals(AI_BASE_URL_REQUIRED_MESSAGE, subsetErrors.baseURL)
        assertEquals(AI_API_KEY_REQUIRED_MESSAGE, subsetErrors.apiKey)
        assertNull(subsetErrors.model)

        val valid = validateAiConfigFields(
            AiModelConfig(baseURL = "https://api.example.com/v1", apiKey = "sk-key", model = "m"),
        )
        assertFalse(valid.hasErrors)
        assertNull(firstInvalidAiConfigField(valid))
    }

    @Test
    fun filterAiModelsMatchesKeywordIgnoringCaseAndSpaces() {
        val models = listOf("gpt-4.1-mini", "deepseek-chat", "Gemini-2.5-Flash", "glm-4.6")
        assertEquals(models, filterAiModels(models, ""))
        assertEquals(models, filterAiModels(models, "   "))
        assertEquals(listOf("deepseek-chat"), filterAiModels(models, "DEEP"))
        assertEquals(listOf("Gemini-2.5-Flash"), filterAiModels(models, " flash "))
        assertEquals(emptyList<String>(), filterAiModels(models, "not-found"))
    }

    @Test
    fun temperatureAndTimeoutFormattingRoundTrip() {
        assertEquals("0.2", formatTemperature(0.2))
        assertEquals("1", formatTemperature(1.0))
        assertEquals(0.7, parseTemperature("0.7")!!, 0.0001)
        assertNull(parseTemperature("abc"))
        assertNull(parseTemperature("NaN"))
        assertNull(parseTemperature(""))

        assertEquals("120", formatTimeoutSeconds(120000))
        assertEquals("45", formatTimeoutSeconds(45000))
        assertEquals("1.5", formatTimeoutSeconds(1500))
        assertEquals(120000, parseTimeoutSecondsToMs("120"))
        assertEquals(12500, parseTimeoutSecondsToMs("12.5"))
        assertNull(parseTimeoutSecondsToMs("0"))
        assertNull(parseTimeoutSecondsToMs("-1"))
        assertNull(parseTimeoutSecondsToMs("abc"))
    }

    @Test
    fun connectionStatusPresentationCoversAllFourStates() {
        assertEquals(
            AiConnectionStatusPresentation("未测试", AiStatusTone.NEUTRAL),
            presentAiConnectionStatus(AiConnectionStatus()),
        )
        assertEquals(
            AiConnectionStatusPresentation("测试中", AiStatusTone.PROGRESS),
            presentAiConnectionStatus(
                AiConnectionStatus(status = AiConnectionState.TESTING, testedAt = 1L),
            ),
        )
        assertEquals(
            AiConnectionStatusPresentation("已连通", AiStatusTone.SUCCESS),
            presentAiConnectionStatus(
                AiConnectionStatus(
                    status = AiConnectionState.CONNECTED,
                    message = "连接成功",
                    testedAt = 2L,
                ),
            ),
        )
        assertEquals(
            AiConnectionStatusPresentation("连接异常", AiStatusTone.ERROR),
            presentAiConnectionStatus(
                AiConnectionStatus(
                    status = AiConnectionState.FAILED,
                    message = "模型请求失败 401",
                    testedAt = 3L,
                ),
            ),
        )
    }

    @Test
    fun profileSummaryReadsActiveNameCountAndModel() {
        val first = createAiProfile(
            config = AiModelConfig(
                baseURL = "https://api.one.example/v1",
                apiKey = "sk-one",
                model = "gpt-5",
            ),
            name = "主模型",
            id = "p1",
        )
        val second = createAiProfile(
            config = AiModelConfig(
                baseURL = "https://api.two.example/v1",
                apiKey = "sk-two",
                model = "deepseek-chat",
            ),
            name = "备用模型",
            id = "p2",
        )
        val summary = summarizeAiProfileStore(
            AiModelProfileStore(activeId = "p1", profiles = listOf(first, second)),
        )
        assertEquals("主模型", summary.activeName)
        assertEquals(2, summary.profileCount)
        assertEquals("gpt-5", summary.model)

        val blank = AiModelProfile(
            id = "p3",
            name = "  ",
            config = AiModelConfig(baseURL = "", apiKey = "", model = ""),
        )
        val blankSummary = summarizeAiProfileStore(
            AiModelProfileStore(activeId = "p3", profiles = listOf(blank)),
        )
        assertEquals("未配置", blankSummary.activeName)
        assertEquals(1, blankSummary.profileCount)
        assertEquals("", blankSummary.model)
    }

    @Test
    fun thinkingLevelsExposeLabelsAndHints() {
        assertEquals(
            listOf("跟随默认", "关闭", "低", "中", "高"),
            AiThinkingLevel.entries.map(::thinkingLevelLabel),
        )
        for (level in AiThinkingLevel.entries) {
            assertTrue(thinkingLevelHint(level).isNotBlank())
        }
    }

    @Test
    fun formatAiErrorRedactsApiKeyAndAppendsDiagnosisHint() {
        val error = AiServiceException("模型请求失败 401: invalid api key sk-demo-secret")
        val formatted = formatAiError(error, "sk-demo-secret")
        assertFalse(formatted.contains("sk-demo-secret"))
        assertTrue(formatted.contains("sk-d...cret"))
        assertTrue(formatted.contains("API Key"))
        assertTrue(formatted.contains("不可") || formatted.contains("无效"))

        val unknown = formatAiError(
            AiServiceException("totally unexpected failure"),
            "sk-demo-secret",
        )
        assertEquals("totally unexpected failure", unknown)

        val relayKey = "customrelaytokenxyz123"
        val relayError = AiServiceException("模型请求失败 400: rejected $relayKey")
        val relayFormatted = formatAiError(relayError, relayKey)
        assertFalse(relayFormatted.contains(relayKey))
        assertTrue(relayFormatted.contains("cust...z123"))
        assertTrue(relayFormatted.contains("HTTP 400"))
    }

    @Test
    fun diagnosticTextAndSecretCollectionRedactAllKnownKeys() {
        val diagnostic = AiConnectionDiagnosis(
            category = AiErrorCategory.AUTH,
            message = "模型请求失败 401: invalid api key sk-demo-secret",
            hint = "请检查 API Key 是否正确",
        )
        val text = buildRedactedDiagnosticText(
            message = "模型请求失败 401: invalid api key sk-demo-secret",
            diagnosis = diagnostic,
            secrets = listOf("sk-demo-secret"),
        )
        assertFalse(text.contains("sk-demo-secret"))
        assertTrue(text.contains("请检查 API Key 是否正确"))

        val noDiagnosis = buildRedactedDiagnosticText(
            message = "  plain failure  ",
            diagnosis = null,
            secrets = emptyList(),
        )
        assertEquals("plain failure", noDiagnosis)

        val store = AiModelProfileStore(
            activeId = "p1",
            profiles = listOf(
                createAiProfile(
                    config = AiModelConfig(apiKey = "sk-1234567890"),
                    name = "A",
                    id = "p1",
                ),
                createAiProfile(
                    config = AiModelConfig(apiKey = "sk-1234567890"),
                    name = "B",
                    id = "p2",
                ),
                createAiProfile(
                    config = AiModelConfig(apiKey = "abc"),
                    name = "C",
                    id = "p3",
                ),
                createAiProfile(
                    config = AiModelConfig(apiKey = "   "),
                    name = "D",
                    id = "p4",
                ),
            ),
        )
        val secrets = collectAiSecrets(store, listOf("extra-key-1234", "abc"))
        assertEquals(listOf("sk-1234567890", "extra-key-1234"), secrets)
    }
}
