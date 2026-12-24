package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.core.NodePoint
import kotlin.math.roundToInt

/**
 * 画布中截图以 `ContentScale.Fit` 绘制后的几何信息（单位：画布像素）。
 *
 * [scale] 表示 1 个快照像素对应多少画布像素，节点边界与放大镜都基于它换算。
 */
data class CanvasViewportMetrics(
    val containerWidth: Float,
    val containerHeight: Float,
    val imageLeft: Float,
    val imageTop: Float,
    val imageWidth: Float,
    val imageHeight: Float,
    val scale: Float,
) {
    companion object {
        fun fit(
            containerWidth: Float,
            containerHeight: Float,
            snapshotWidth: Int,
            snapshotHeight: Int,
        ): CanvasViewportMetrics {
            val safeContainerWidth = sanitizeNonNegative(containerWidth)
            val safeContainerHeight = sanitizeNonNegative(containerHeight)
            val safeSnapshotWidth = snapshotWidth.coerceAtLeast(0).toFloat()
            val safeSnapshotHeight = snapshotHeight.coerceAtLeast(0).toFloat()
            if (
                safeContainerWidth <= 0f ||
                safeContainerHeight <= 0f ||
                safeSnapshotWidth <= 0f ||
                safeSnapshotHeight <= 0f
            ) {
                return CanvasViewportMetrics(
                    containerWidth = safeContainerWidth,
                    containerHeight = safeContainerHeight,
                    imageLeft = 0f,
                    imageTop = 0f,
                    imageWidth = 0f,
                    imageHeight = 0f,
                    scale = 0f,
                )
            }
            val scale = minOf(
                safeContainerWidth / safeSnapshotWidth,
                safeContainerHeight / safeSnapshotHeight,
            )
            val imageWidth = safeSnapshotWidth * scale
            val imageHeight = safeSnapshotHeight * scale
            return CanvasViewportMetrics(
                containerWidth = safeContainerWidth,
                containerHeight = safeContainerHeight,
                imageLeft = (safeContainerWidth - imageWidth) / 2f,
                imageTop = (safeContainerHeight - imageHeight) / 2f,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                scale = scale,
            )
        }
    }
}

fun computeCanvasViewportMetrics(
    containerWidth: Float,
    containerHeight: Float,
    snapshotWidth: Int,
    snapshotHeight: Int,
): CanvasViewportMetrics = CanvasViewportMetrics.fit(
    containerWidth = containerWidth,
    containerHeight = containerHeight,
    snapshotWidth = snapshotWidth,
    snapshotHeight = snapshotHeight,
)

/**
 * 把画布上的手指坐标换算为快照像素坐标。
 * 超出图片区域（含黑边/留白或手指拖出画布）时钳制到 `[0, width-1]` / `[0, height-1]`。
 */
fun screenToSnapshotPoint(
    screenX: Float,
    screenY: Float,
    viewport: CanvasViewportMetrics,
    snapshotWidth: Int,
    snapshotHeight: Int,
): NodePoint {
    if (snapshotWidth <= 0 || snapshotHeight <= 0) return NodePoint(0, 0)
    val normalizedX = if (viewport.imageWidth <= 0f) {
        0f
    } else {
        ((screenX - viewport.imageLeft) / viewport.imageWidth).coerceIn(0f, 1f)
    }
    val normalizedY = if (viewport.imageHeight <= 0f) {
        0f
    } else {
        ((screenY - viewport.imageTop) / viewport.imageHeight).coerceIn(0f, 1f)
    }
    val maxX = (snapshotWidth - 1).coerceAtLeast(0)
    val maxY = (snapshotHeight - 1).coerceAtLeast(0)
    val x = (normalizedX * snapshotWidth.toFloat()).roundToInt().coerceIn(0, maxX)
    val y = (normalizedY * snapshotHeight.toFloat()).roundToInt().coerceIn(0, maxY)
    return NodePoint(x = x, y = y)
}

data class ScreenRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left

    val height: Float get() = bottom - top

    val centerX: Float get() = (left + right) / 2f

    val centerY: Float get() = (top + bottom) / 2f
}

/** 把快照节点边界映射到画布像素矩形；左右/上下反向时自动归一化。 */
fun snapshotRectToScreenRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    viewport: CanvasViewportMetrics,
): ScreenRect {
    val snapshotLeft = minOf(left, right)
    val snapshotRight = maxOf(left, right)
    val snapshotTop = minOf(top, bottom)
    val snapshotBottom = maxOf(top, bottom)
    return ScreenRect(
        left = viewport.imageLeft + snapshotLeft * viewport.scale,
        top = viewport.imageTop + snapshotTop * viewport.scale,
        right = viewport.imageLeft + snapshotRight * viewport.scale,
        bottom = viewport.imageTop + snapshotBottom * viewport.scale,
    )
}

fun snapshotRectToScreenRect(
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    viewport: CanvasViewportMetrics,
): ScreenRect = snapshotRectToScreenRect(
    left = left.toFloat(),
    top = top.toFloat(),
    right = right.toFloat(),
    bottom = bottom.toFloat(),
    viewport = viewport,
)

enum class MagnifierAnchor {
    ABOVE,
    BELOW,
    SIDE_RIGHT,
    SIDE_LEFT,
}

data class MagnifierPlacement(
    val left: Float,
    val top: Float,
    val size: Float,
    val anchor: MagnifierAnchor,
) {
    val right: Float get() = left + size

    val bottom: Float get() = top + size

    val centerX: Float get() = left + size / 2f

    val centerY: Float get() = top + size / 2f
}

/**
 * 计算放大镜窗口位置：默认悬在手指上方避免遮挡，靠近画布顶部时自动落到下方或侧边，
 * 并在任何画布尺寸下都保证窗口完整位于画布内。返回值单位为画布像素。
 */
fun computeMagnifierPlacement(
    fingerX: Float,
    fingerY: Float,
    canvasWidth: Float,
    canvasHeight: Float,
    lensSizePx: Float,
): MagnifierPlacement {
    val safeCanvasWidth = sanitizeNonNegative(canvasWidth)
    val safeCanvasHeight = sanitizeNonNegative(canvasHeight)
    val safeLensSize = sanitizeNonNegative(lensSizePx)
    if (safeCanvasWidth <= 0f || safeCanvasHeight <= 0f || safeLensSize <= 0f) {
        return MagnifierPlacement(
            left = 0f,
            top = 0f,
            size = 0f,
            anchor = MagnifierAnchor.ABOVE,
        )
    }

    val size = minOf(safeLensSize, safeCanvasWidth, safeCanvasHeight)
    val gap = maxOf(size * FINGER_GAP_RATIO, MIN_FINGER_GAP_PX)
    val safeFingerX = fingerX.coerceIn(0f, safeCanvasWidth)
    val safeFingerY = fingerY.coerceIn(0f, safeCanvasHeight)
    val maxLeft = (safeCanvasWidth - size).coerceAtLeast(0f)
    val maxTop = (safeCanvasHeight - size).coerceAtLeast(0f)

    fun clampLeft(value: Float): Float = value.coerceIn(0f, maxLeft)
    fun clampTop(value: Float): Float = value.coerceIn(0f, maxTop)

    val centeredLeft = clampLeft(safeFingerX - size / 2f)
    val aboveTop = safeFingerY - gap - size
    if (aboveTop >= 0f) {
        return MagnifierPlacement(
            left = centeredLeft,
            top = clampTop(aboveTop),
            size = size,
            anchor = MagnifierAnchor.ABOVE,
        )
    }

    val belowTop = safeFingerY + gap
    if (belowTop + size <= safeCanvasHeight) {
        return MagnifierPlacement(
            left = centeredLeft,
            top = clampTop(belowTop),
            size = size,
            anchor = MagnifierAnchor.BELOW,
        )
    }

    val centeredTop = clampTop(safeFingerY - size / 2f)
    val rightLeft = safeFingerX + gap
    if (rightLeft + size <= safeCanvasWidth) {
        return MagnifierPlacement(
            left = clampLeft(rightLeft),
            top = centeredTop,
            size = size,
            anchor = MagnifierAnchor.SIDE_RIGHT,
        )
    }

    val leftLeft = safeFingerX - gap - size
    if (leftLeft >= 0f) {
        return MagnifierPlacement(
            left = clampLeft(leftLeft),
            top = centeredTop,
            size = size,
            anchor = MagnifierAnchor.SIDE_LEFT,
        )
    }

    // 画布极小、上下左右都放不下时，优先选择手指对侧空间更大的一边，并强钳制在画布内。
    val anchor = if (safeFingerX <= safeCanvasWidth / 2f) {
        MagnifierAnchor.SIDE_RIGHT
    } else {
        MagnifierAnchor.SIDE_LEFT
    }
    val fallbackLeft = if (anchor == MagnifierAnchor.SIDE_RIGHT) {
        safeFingerX + gap
    } else {
        safeFingerX - gap - size
    }
    return MagnifierPlacement(
        left = clampLeft(fallbackLeft),
        top = centeredTop,
        size = size,
        anchor = anchor,
    )
}

private const val FINGER_GAP_RATIO = 0.18f
private const val MIN_FINGER_GAP_PX = 12f

private fun sanitizeNonNegative(value: Float): Float =
    if (value.isFinite()) value.coerceAtLeast(0f) else 0f
