package com.gkdrulebuilder.android.nativeui.feedback

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException

/**
 * 原生意见反馈提交服务。
 * 地址、幂等请求头、20 秒超时与 409/429/413 文案均与网页端 `userFeedback.ts` 对齐；
 * 构造时可注入本机 Mock 地址，方便纯 JVM 单测覆盖真实 HTTP 往返。
 */
class FeedbackHttpService(
    private val endpoint: String = FEEDBACK_ENDPOINT,
    private val timeoutMs: Int = FEEDBACK_REQUEST_TIMEOUT_MS,
) {
    fun submitFeedback(payload: FeedbackPayload): String {
        val validation = validateFeedbackPayload(payload)
        if (!validation.isValid) {
            throw FeedbackException(
                validation.firstError()?.message ?: "反馈内容格式无效，未提交。",
            )
        }
        val target = normalizeFeedbackEndpoint(endpoint)
        val body = feedbackPayloadToJsonObject(payload)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val connection = try {
            target.openConnection() as HttpURLConnection
        } catch (_: Exception) {
            throw FeedbackException("反馈提交失败，请检查网络后重试。")
        }

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.doOutput = true
            connection.useCaches = false
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Idempotency-Key", payload.clientId)
            connection.setFixedLengthStreamingMode(body.size)

            try {
                connection.outputStream.use { stream ->
                    stream.write(body)
                    stream.flush()
                }
            } catch (_: SocketTimeoutException) {
                throw FeedbackException("反馈提交超时，请稍后重试。")
            } catch (_: IOException) {
                throw FeedbackException("反馈提交失败，请检查网络后重试。")
            }

            val status = try {
                connection.responseCode
            } catch (_: SocketTimeoutException) {
                throw FeedbackException("反馈提交超时，请稍后重试。")
            } catch (_: IOException) {
                throw FeedbackException("反馈提交失败，请检查网络后重试。")
            }

            if (status !in 200..299) {
                runCatching { connection.errorStream?.use { it.readBytes() } }
                throw FeedbackException(feedbackErrorMessageForStatus(status), status)
            }

            val responseText = try {
                connection.inputStream
                    .bufferedReader(Charsets.UTF_8)
                    .use { reader -> reader.readText() }
            } catch (_: SocketTimeoutException) {
                throw FeedbackException("反馈提交超时，请稍后重试。")
            } catch (_: IOException) {
                throw FeedbackException("反馈提交失败，请检查网络后重试。")
            }

            val root = try {
                FeedbackJson.parseToJsonElement(responseText)
            } catch (_: Exception) {
                null
            }
            val obj = root as? JsonObject
                ?: throw FeedbackException("反馈服务返回了无效结果，请稍后重试。")
            val receiptId = (obj["id"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?.trim()
                .orEmpty()
            if (receiptId.isEmpty()) {
                throw FeedbackException("反馈服务未确认提交，请稍后重试。")
            }
            return receiptId
        } finally {
            connection.disconnect()
        }
    }
}
