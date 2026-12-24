package com.gkdrulebuilder.android.nativeui.workspace

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

private const val WORKSPACE_AI_IMAGE_MAX_WIDTH = 720
private const val WORKSPACE_AI_IMAGE_MAX_HEIGHT = 1280
private const val WORKSPACE_AI_IMAGE_JPEG_QUALITY = 84

/**
 * 将当前快照截图缩放（≤720×1280）并标注用户选中的目标节点外框，
 * 压缩为 Base64 JPEG data URL，供多模态 OpenAI 兼容接口作为 `image_url` 附带。
 */
object AndroidWorkspaceAiImageEncoder : WorkspaceAiImageEncoder {
    override fun encode(
        snapshot: NormalizedSnapshot,
        highlightNode: NormalizedSnapshotNode?,
        screenshotBytes: ByteArray,
        mimeType: String,
    ): String? {
        if (screenshotBytes.isEmpty()) return null
        val compressed = runCatching {
            encodeAsJpeg(snapshot, highlightNode, screenshotBytes)
        }.getOrNull()
        if (!compressed.isNullOrBlank()) return compressed
        val normalizedMime = mimeType.trim().lowercase()
        if (normalizedMime == "image/png" || normalizedMime == "image/jpeg") {
            val encoded = Base64.encodeToString(screenshotBytes, Base64.NO_WRAP)
            return "data:$normalizedMime;base64,$encoded"
        }
        return null
    }

    private fun encodeAsJpeg(
        snapshot: NormalizedSnapshot,
        highlightNode: NormalizedSnapshotNode?,
        screenshotBytes: ByteArray,
    ): String? {
        val source = BitmapFactory.decodeByteArray(screenshotBytes, 0, screenshotBytes.size)
            ?: return null
        val ratio = minOf(
            WORKSPACE_AI_IMAGE_MAX_WIDTH.toFloat() / source.width,
            WORKSPACE_AI_IMAGE_MAX_HEIGHT.toFloat() / source.height,
            1f,
        )
        val width = max(1, (source.width * ratio).roundToInt())
        val height = max(1, (source.height * ratio).roundToInt())
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, null, Rect(0, 0, width, height), bitmapPaint)
        if (highlightNode != null && snapshot.screenWidth > 0 && snapshot.screenHeight > 0) {
            val scaleX = width.toFloat() / snapshot.screenWidth
            val scaleY = height.toFloat() / snapshot.screenHeight
            val left = highlightNode.attr.left * scaleX
            val top = highlightNode.attr.top * scaleY
            val rawWidth = if (highlightNode.attr.right > highlightNode.attr.left) {
                highlightNode.attr.right - highlightNode.attr.left
            } else {
                highlightNode.attr.width
            }
            val rawHeight = if (highlightNode.attr.bottom > highlightNode.attr.top) {
                highlightNode.attr.bottom - highlightNode.attr.top
            } else {
                highlightNode.attr.height
            }
            val rectWidth = max(4f, rawWidth * scaleX)
            val rectHeight = max(4f, rawHeight * scaleY)
            val strokePaint = Paint().apply {
                style = Paint.Style.STROKE
                color = Color.parseColor("#FF3B30")
                strokeWidth = max(2f, 3f * ratio)
                isAntiAlias = true
            }
            canvas.drawRect(left, top, left + rectWidth, top + rectHeight, strokePaint)
        }
        val stream = ByteArrayOutputStream()
        if (!output.compress(Bitmap.CompressFormat.JPEG, WORKSPACE_AI_IMAGE_JPEG_QUALITY, stream)) {
            return null
        }
        val base64 = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        return "data:image/jpeg;base64,$base64"
    }
}
