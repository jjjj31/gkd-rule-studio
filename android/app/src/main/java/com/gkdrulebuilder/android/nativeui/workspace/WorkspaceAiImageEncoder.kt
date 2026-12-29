package com.gkdrulebuilder.android.nativeui.workspace

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.rules.PositionPixelPoint
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

private const val WORKSPACE_AI_IMAGE_MAX_WIDTH = 720
private const val WORKSPACE_AI_IMAGE_MAX_HEIGHT = 1280
private const val WORKSPACE_AI_IMAGE_JPEG_QUALITY = 84

data class AiImageAnchorRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

data class AiImageOffsetTarget(
    val x: Float,
    val y: Float,
    val clampedX: Float,
    val clampedY: Float,
    val isOutOfBounds: Boolean,
)

data class AiImageOverlayGeometry(
    val anchorRect: AiImageAnchorRect?,
    val offsetTarget: AiImageOffsetTarget?,
)

fun computeAiImageOverlayGeometry(
    snapshot: NormalizedSnapshot,
    highlightNode: NormalizedSnapshotNode?,
    offsetPoint: PositionPixelPoint?,
    outputWidth: Int,
    outputHeight: Int,
): AiImageOverlayGeometry {
    if (outputWidth <= 0 || outputHeight <= 0 || snapshot.screenWidth <= 0 || snapshot.screenHeight <= 0) {
        return AiImageOverlayGeometry(anchorRect = null, offsetTarget = null)
    }
    val scaleX = outputWidth.toFloat() / snapshot.screenWidth.toFloat()
    val scaleY = outputHeight.toFloat() / snapshot.screenHeight.toFloat()

    val anchorRect = highlightNode?.let { node ->
        val rawLeft = minOf(node.attr.left, node.attr.right)
        val rawRight = maxOf(node.attr.left, node.attr.right)
        val rawTop = minOf(node.attr.top, node.attr.bottom)
        val rawBottom = maxOf(node.attr.top, node.attr.bottom)
        val rawW = if (rawRight > rawLeft) rawRight - rawLeft else max(0, node.attr.width)
        val rawH = if (rawBottom > rawTop) rawBottom - rawTop else max(0, node.attr.height)
        val left = (rawLeft * scaleX).coerceIn(0f, outputWidth.toFloat())
        val top = (rawTop * scaleY).coerceIn(0f, outputHeight.toFloat())
        val rectW = max(4f, rawW * scaleX)
        val rectH = max(4f, rawH * scaleY)
        AiImageAnchorRect(
            left = left,
            top = top,
            right = (left + rectW).coerceAtMost(outputWidth.toFloat()),
            bottom = (top + rectH).coerceAtMost(outputHeight.toFloat()),
        )
    }

    val offsetTarget = offsetPoint
        ?.takeIf { it.x.isFinite() && it.y.isFinite() }
        ?.let { point ->
            val rawX = (point.x * scaleX.toDouble()).toFloat()
            val rawY = (point.y * scaleY.toDouble()).toFloat()
            val isOutOfBounds = point.x < 0.0 ||
                point.x > snapshot.screenWidth.toDouble() ||
                point.y < 0.0 ||
                point.y > snapshot.screenHeight.toDouble()
            AiImageOffsetTarget(
                x = rawX,
                y = rawY,
                clampedX = rawX.coerceIn(0f, outputWidth.toFloat()),
                clampedY = rawY.coerceIn(0f, outputHeight.toFloat()),
                isOutOfBounds = isOutOfBounds,
            )
        }

    return AiImageOverlayGeometry(
        anchorRect = anchorRect,
        offsetTarget = offsetTarget,
    )
}

/**
 * 将当前快照截图缩放（≤720×1280）并标注用户选中的目标节点外框，
 * 偏移模式下绘制绿色锚点框 + 珊瑚红/白双层十字准星 + 虚线连接线，
 * 压缩为 Base64 JPEG data URL，供多模态 OpenAI 兼容接口作为 `image_url` 附带。
 */
object AndroidWorkspaceAiImageEncoder : WorkspaceAiImageEncoder {
    override fun encode(
        snapshot: NormalizedSnapshot,
        highlightNode: NormalizedSnapshotNode?,
        screenshotBytes: ByteArray,
        mimeType: String,
    ): String? = encodeWithOffset(
        snapshot = snapshot,
        highlightNode = highlightNode,
        offsetPoint = null,
        screenshotBytes = screenshotBytes,
        mimeType = mimeType,
    )

    override fun encodeWithOffset(
        snapshot: NormalizedSnapshot,
        highlightNode: NormalizedSnapshotNode?,
        offsetPoint: PositionPixelPoint?,
        screenshotBytes: ByteArray,
        mimeType: String,
    ): String? {
        if (screenshotBytes.isEmpty()) return null
        val compressed = runCatching {
            encodeAsJpeg(snapshot, highlightNode, offsetPoint, screenshotBytes)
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
        offsetPoint: PositionPixelPoint?,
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

        val geometry = computeAiImageOverlayGeometry(
            snapshot = snapshot,
            highlightNode = highlightNode,
            offsetPoint = offsetPoint,
            outputWidth = width,
            outputHeight = height,
        )
        val strokeBase = max(2f, 3f * ratio)
        val target = geometry.offsetTarget
        val anchor = geometry.anchorRect

        if (target != null) {
            // 偏移模式：绿色锚点框 + 绿中心点 + 虚线连接 + 珊瑚红/白双层十字准星（越界用告警红）
            if (anchor != null) {
                val anchorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.argb(38, 34, 197, 94)
                }
                val anchorStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.parseColor("#22C55E")
                    strokeWidth = strokeBase
                }
                canvas.drawRect(anchor.left, anchor.top, anchor.right, anchor.bottom, anchorFill)
                canvas.drawRect(anchor.left, anchor.top, anchor.right, anchor.bottom, anchorStroke)

                val lineColor = if (target.isOutOfBounds) {
                    Color.parseColor("#EF4444")
                } else {
                    Color.parseColor("#FB7185")
                }
                val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = lineColor
                    strokeWidth = max(1.8f, 2.2f * ratio)
                    pathEffect = DashPathEffect(floatArrayOf(8f * max(1f, ratio), 6f * max(1f, ratio)), 0f)
                }
                canvas.drawLine(
                    anchor.centerX,
                    anchor.centerY,
                    target.clampedX,
                    target.clampedY,
                    dashPaint,
                )

                val centerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.parseColor("#22C55E")
                }
                canvas.drawCircle(anchor.centerX, anchor.centerY, max(4f, 5f * ratio), centerDotPaint)
            }

            val cx = target.clampedX
            val cy = target.clampedY
            val accentColor = if (target.isOutOfBounds) {
                Color.parseColor("#DC2626")
            } else {
                Color.parseColor("#F43F5E")
            }
            val ringColor = if (target.isOutOfBounds) {
                Color.parseColor("#EF4444")
            } else {
                Color.parseColor("#FB7185")
            }
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = if (target.isOutOfBounds) {
                    Color.argb(72, 239, 68, 68)
                } else {
                    Color.argb(64, 244, 63, 94)
                }
            }
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = ringColor
                strokeWidth = max(2f, 2.5f * ratio)
            }
            val crossShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = Color.argb(180, 15, 23, 42)
                strokeWidth = max(3.5f, 4.2f * ratio)
                strokeCap = Paint.Cap.ROUND
            }
            val crossWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = Color.WHITE
                strokeWidth = max(1.8f, 2.2f * ratio)
                strokeCap = Paint.Cap.ROUND
            }
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = accentColor
            }
            val arm = max(14f, 18f * ratio)
            canvas.drawCircle(cx, cy, max(14f, 18f * ratio), haloPaint)
            canvas.drawCircle(cx, cy, max(9f, 12f * ratio), ringPaint)
            canvas.drawLine(cx - arm, cy, cx + arm, cy, crossShadow)
            canvas.drawLine(cx, cy - arm, cx, cy + arm, crossShadow)
            canvas.drawLine(cx - arm, cy, cx + arm, cy, crossWhite)
            canvas.drawLine(cx, cy - arm, cx, cy + arm, crossWhite)
            canvas.drawCircle(cx, cy, max(3f, 4f * ratio), dotPaint)
        } else if (anchor != null) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = Color.parseColor("#FF3B30")
                strokeWidth = strokeBase
            }
            canvas.drawRect(anchor.left, anchor.top, anchor.right, anchor.bottom, strokePaint)
        }

        val stream = ByteArrayOutputStream()
        if (!output.compress(Bitmap.CompressFormat.JPEG, WORKSPACE_AI_IMAGE_JPEG_QUALITY, stream)) {
            return null
        }
        val base64 = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        return "data:image/jpeg;base64,$base64"
    }
}
