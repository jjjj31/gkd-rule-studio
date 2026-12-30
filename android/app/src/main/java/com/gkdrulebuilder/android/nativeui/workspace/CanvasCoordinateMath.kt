package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.rules.PositionPixelPoint
import com.gkdrulebuilder.android.nativeui.CanvasPickIntent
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

/**
 * 快照像素坐标系下的节点包围盒（区别于画布屏幕坐标 [ScreenRect]，避免二次缩放）。
 */
data class NodeBounds(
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
    CENTERED,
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

/**
 * 截图局部坐标系下的放大镜瞄准点（单位：画布像素，原点为截图左上角，范围 `[0, imageWidth] × [0, imageHeight]`）。
 * 1:1 对应 WebView `src/lib/dragMagnifier.ts` 的 `DragLocalPoint`。
 */
data class DragLocalPoint(
    val localX: Float,
    val localY: Float,
)

/**
 * 相对拖拽起步优先级：当前可见放大镜位置 → 本快照上次松手记住的位置 → 默认回退位置（节点中心或图中心）。
 * 1:1 对应 WebView `src/lib/dragMagnifier.ts` 的 `chooseDragStartLocalPoint`。
 */
fun chooseDragStartLocalPoint(
    visibleLocal: DragLocalPoint?,
    savedLocal: DragLocalPoint?,
    fallbackLocal: DragLocalPoint,
): DragLocalPoint = visibleLocal ?: savedLocal ?: fallbackLocal

/**
 * 按手指相对位移推进放大镜瞄准点，并钳制到图片合法边界 `[0f, imageWidth] × [0f, imageHeight]`。
 * 1:1 对应 WebView `src/lib/dragMagnifier.ts` 的 `computeRelativeDragLocalPoint`。
 */
fun computeRelativeDragLocalPoint(
    startLocal: DragLocalPoint,
    startPointerX: Float,
    startPointerY: Float,
    currentPointerX: Float,
    currentPointerY: Float,
    imageWidth: Float,
    imageHeight: Float,
): DragLocalPoint {
    val dx = if (currentPointerX.isFinite() && startPointerX.isFinite()) {
        currentPointerX - startPointerX
    } else {
        0f
    }
    val dy = if (currentPointerY.isFinite() && startPointerY.isFinite()) {
        currentPointerY - startPointerY
    } else {
        0f
    }
    val baseX = if (startLocal.localX.isFinite()) startLocal.localX else 0f
    val baseY = if (startLocal.localY.isFinite()) startLocal.localY else 0f
    return DragLocalPoint(
        localX = clampDragRange(baseX + dx, 0f, imageWidth),
        localY = clampDragRange(baseY + dy, 0f, imageHeight),
    )
}

/**
 * 把截图局部瞄准点换算为画布舞台坐标。
 * 1:1 对应 WebView `src/lib/dragMagnifier.ts` 的 `computeMagnifierStageCenter`。
 */
fun computeMagnifierStageCenter(
    viewport: CanvasViewportMetrics,
    localPoint: DragLocalPoint,
): ScreenPoint = ScreenPoint(
    x = viewport.imageLeft + localPoint.localX,
    y = viewport.imageTop + localPoint.localY,
)

/**
 * 围绕相对拖拽的瞄准点（`stageCenter`）居中放置放大镜窗口，靠近画布边缘时温和钳制在画布内，
 * 不因手指靠近边缘而在上下左右之间突然翻转跳动。
 */
fun computeCenteredMagnifierPlacement(
    stageCenterX: Float,
    stageCenterY: Float,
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
            anchor = MagnifierAnchor.CENTERED,
        )
    }
    val size = minOf(safeLensSize, safeCanvasWidth, safeCanvasHeight)
    val maxLeft = (safeCanvasWidth - size).coerceAtLeast(0f)
    val maxTop = (safeCanvasHeight - size).coerceAtLeast(0f)
    val safeCenterX = if (stageCenterX.isFinite()) stageCenterX else safeCanvasWidth / 2f
    val safeCenterY = if (stageCenterY.isFinite()) stageCenterY else safeCanvasHeight / 2f
    return MagnifierPlacement(
        left = (safeCenterX - size / 2f).coerceIn(0f, maxLeft),
        top = (safeCenterY - size / 2f).coerceIn(0f, maxTop),
        size = size,
        anchor = MagnifierAnchor.CENTERED,
    )
}

private fun clampDragRange(value: Float, min: Float, max: Float): Float {
    if (!max.isFinite() || max < min) return value
    if (!value.isFinite()) return min
    return value.coerceIn(min, max)
}

private fun sanitizeNonNegative(value: Float): Float =
    if (value.isFinite()) value.coerceAtLeast(0f) else 0f

data class ScreenPoint(
    val x: Float,
    val y: Float,
)

enum class MagnifierVisualMode {
    ANCHOR_BLUE,
    OFFSET_RED,
}

data class ClickPositionCanvasOverlay(
    val anchorNode: NormalizedSnapshotNode?,
    val targetPixel: PositionPixelPoint,
    val isOutOfBounds: Boolean,
    val label: String? = null,
)

data class OffsetConnectorGeometry(
    val anchorCenter: ScreenPoint,
    val targetPoint: ScreenPoint,
    val clampedTargetPoint: ScreenPoint,
    val isOutOfBounds: Boolean,
)

fun resolveMagnifierVisualMode(
    isClickPositionMode: Boolean,
    pickIntent: CanvasPickIntent,
): MagnifierVisualMode = if (
    shouldAdjustOffsetOnCanvasGesture(isClickPositionMode, pickIntent)
) {
    MagnifierVisualMode.OFFSET_RED
} else {
    MagnifierVisualMode.ANCHOR_BLUE
}

fun shouldAdjustOffsetOnCanvasGesture(
    isClickPositionMode: Boolean,
    pickIntent: CanvasPickIntent,
): Boolean = isClickPositionMode &&
    pickIntent != CanvasPickIntent.REPICK_ANCHOR &&
    pickIntent != CanvasPickIntent.ADD_FEATURE &&
    pickIntent != CanvasPickIntent.REPICK

fun snapshotPointToScreenPoint(
    x: Double,
    y: Double,
    viewport: CanvasViewportMetrics,
): ScreenPoint = ScreenPoint(
    x = viewport.imageLeft + x.toFloat() * viewport.scale,
    y = viewport.imageTop + y.toFloat() * viewport.scale,
)

fun clampPixelToSnapshotBounds(
    x: Double,
    y: Double,
    snapshotWidth: Int,
    snapshotHeight: Int,
): PositionPixelPoint {
    val maxX = snapshotWidth.coerceAtLeast(0).toDouble()
    val maxY = snapshotHeight.coerceAtLeast(0).toDouble()
    val safeX = if (x.isFinite()) x.coerceIn(0.0, maxX) else 0.0
    val safeY = if (y.isFinite()) y.coerceIn(0.0, maxY) else 0.0
    return PositionPixelPoint(x = safeX, y = safeY)
}

fun computeOffsetConnectorGeometry(
    anchorBounds: NodeBounds?,
    targetPixel: PositionPixelPoint,
    snapshotWidth: Int,
    snapshotHeight: Int,
    viewport: CanvasViewportMetrics,
): OffsetConnectorGeometry {
    val safeWidth = snapshotWidth.coerceAtLeast(0).toDouble()
    val safeHeight = snapshotHeight.coerceAtLeast(0).toDouble()
    val rawX = if (targetPixel.x.isFinite()) targetPixel.x else 0.0
    val rawY = if (targetPixel.y.isFinite()) targetPixel.y else 0.0
    val isOutOfBounds = !targetPixel.x.isFinite() ||
        !targetPixel.y.isFinite() ||
        rawX < 0.0 ||
        rawX > safeWidth ||
        rawY < 0.0 ||
        rawY > safeHeight
    val clamped = clampPixelToSnapshotBounds(rawX, rawY, snapshotWidth, snapshotHeight)
    val targetScreen = snapshotPointToScreenPoint(rawX, rawY, viewport)
    val clampedScreen = snapshotPointToScreenPoint(clamped.x, clamped.y, viewport)
    val anchorCenter = if (anchorBounds != null) {
        snapshotPointToScreenPoint(
            x = anchorBounds.centerX.toDouble(),
            y = anchorBounds.centerY.toDouble(),
            viewport = viewport,
        )
    } else {
        ScreenPoint(
            x = viewport.imageLeft + viewport.imageWidth / 2f,
            y = viewport.imageTop + viewport.imageHeight / 2f,
        )
    }
    return OffsetConnectorGeometry(
        anchorCenter = anchorCenter,
        targetPoint = targetScreen,
        clampedTargetPoint = clampedScreen,
        isOutOfBounds = isOutOfBounds,
    )
}

const val MIN_CANVAS_STAGE_HEIGHT_DP = 390f
const val MAX_CANVAS_STAGE_HEIGHT_DP = 640f
const val CANVAS_STAGE_HEIGHT_RATIO = 0.58f

/**
 * 计算工作区截图舞台高度（dp），对齐 WebView `min(58vh, 690px); min-height: 390px`，
 * 并钳制在 `[minHeightDp, maxHeightDp]` 区间，避免窄屏或分屏把画布压成窄缝。
 */
fun computeCanvasStageHeightDp(
    viewportHeightDp: Float,
    minHeightDp: Float = MIN_CANVAS_STAGE_HEIGHT_DP,
    maxHeightDp: Float = MAX_CANVAS_STAGE_HEIGHT_DP,
    heightRatio: Float = CANVAS_STAGE_HEIGHT_RATIO,
): Float {
    val safeMin = sanitizeNonNegative(minHeightDp)
    val safeMax = maxOf(safeMin, sanitizeNonNegative(maxHeightDp))
    if (!viewportHeightDp.isFinite() || viewportHeightDp <= 0f) {
        return safeMin
    }
    val safeRatio = if (heightRatio.isFinite()) heightRatio.coerceAtLeast(0f) else CANVAS_STAGE_HEIGHT_RATIO
    return (viewportHeightDp * safeRatio).coerceIn(safeMin, safeMax)
}

/**
 * 偏移模式下收起左下角图例，避免在 360dp 窄屏与右下角「改锚点 | 定偏移点」胶囊重叠。
 */
fun shouldShowStageLegend(isOffsetOverlay: Boolean): Boolean = !isOffsetOverlay

/**
 * 偏移模式下不再显示画布顶部黑色多行提示框，避免遮挡截图上半区域。
 */
fun shouldShowCanvasTopHint(
    isClickPositionMode: Boolean,
    pickIntent: CanvasPickIntent,
): Boolean = !isClickPositionMode &&
    pickIntent != CanvasPickIntent.REPICK_ANCHOR &&
    pickIntent != CanvasPickIntent.ADJUST_OFFSET

