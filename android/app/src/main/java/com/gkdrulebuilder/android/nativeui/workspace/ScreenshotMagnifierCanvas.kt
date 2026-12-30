package com.gkdrulebuilder.android.nativeui.workspace

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.domain.core.NodePickResult
import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.rules.PositionPixelPoint
import com.gkdrulebuilder.android.domain.swipe.SwipeDraftConfig
import com.gkdrulebuilder.android.domain.swipe.SwipePixelPoints
import com.gkdrulebuilder.android.nativeui.CanvasPickIntent
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val MAGNIFIER_ZOOM = 2.6f

private val PickedColor = Color(0xFF2563EB)
private val PickedFill = Color(0x242563EB)
private val HitColor = Color(0xFF16A34A)
private val HitFill = Color(0x2616A34A)
private val SupportColor = Color(0xFFF59E0B)
private val SupportFill = Color(0x1AF59E0B)
private val ExtraFeatureColor = Color(0xFF7C3AED)
private val ExtraFeatureFill = Color(0x267C3AED)
private val SwipeStartColor = Color(0xFF38BDF8)
private val SwipeEndColor = Color(0xFFFB923C)
private val LensPickedColor = Color(0xFF3B82F6)
private val LensHitColor = Color(0xFF22C55E)
private val LensSupportColor = Color(0xFFF59E0B)
private val LensExtraFeatureColor = Color(0xFFA78BFA)
private val CrosshairColor = Color(0xEB60A5FA)
private val CrosshairShadow = Color(0xB80F172A)
private val OffsetAnchorColor = Color(0xFF22C55E)
private val OffsetAnchorFill = Color(0x2422C55E)
private val OffsetCrosshairCoral = Color(0xFFFB7185)
private val OffsetCrosshairCore = Color(0xFFF43F5E)
private val OffsetCrosshairHalo = Color(0x3DF43F5E)
private val OffsetOobWarning = Color(0xFFEF4444)
private val OffsetOobCore = Color(0xFFDC2626)
private val OffsetOobHalo = Color(0x52EF4444)
private val OffsetRingColor = Color(0xFFE11D48)

private sealed interface ScreenshotDecodeState {
    data object Loading : ScreenshotDecodeState

    data class Ready(val image: ImageBitmap) : ScreenshotDecodeState

    data class Failed(val message: String) : ScreenshotDecodeState
}

private data class MagnifierState(
    val localPoint: DragLocalPoint,
    val stageCenter: ScreenPoint,
    val aimSnapshotX: Float,
    val aimSnapshotY: Float,
    val finger: Offset,
    val snapshotPoint: NodePoint,
    val placement: MagnifierPlacement,
    val displayCoordinate: String? = null,
)

private class SavedDragLocalHolder {
    var value: DragLocalPoint? = null
}

private enum class SwipeHandleKind {
    START,
    END,
}

private data class SwipeHandleDrag(
    val kind: SwipeHandleKind,
    val points: SwipePixelPoints,
)

/**
 * 原生截图选点与滑动轨迹画布：
 * - 后台解码 PNG/WebP 截图，以 ContentScale.Fit 绘制；
 * - 叠加「选点（蓝）/ 命中（绿）/ 支持（琥珀虚线）/ 补充特征（紫）」节点高亮；
 * - 点击或按住拖动时实时渲染 2.6× 放大镜，松手回调 [onPointSelected]。
 * - 滑动模式下绘制起点/终点圆点与方向箭头，支持直接拖拽手柄回调 [onSwipePixelsChanged]；
 *   [magnifierEnabled] 为 false 时不会触发选点覆盖，避免误改已选触发节点。
 */
@Composable
fun ScreenshotMagnifierCanvas(
    snapshot: NormalizedSnapshot,
    screenshotBytes: ByteArray,
    pickResult: NodePickResult?,
    hitNodes: List<NormalizedSnapshotNode>,
    supportNodes: List<NormalizedSnapshotNode>,
    onPointSelected: (NodePoint) -> Unit,
    modifier: Modifier = Modifier,
    extraFeatureNodes: List<NormalizedSnapshotNode> = emptyList(),
    swipeDraft: SwipeDraftConfig? = null,
    magnifierEnabled: Boolean = true,
    onSwipePixelsChanged: ((SwipePixelPoints, Boolean) -> Unit)? = null,
    clickPositionOverlay: ClickPositionCanvasOverlay? = null,
    isClickPositionMode: Boolean = false,
    pickIntent: CanvasPickIntent = CanvasPickIntent.NORMAL,
    onOffsetPointChanged: ((PositionPixelPoint, Boolean) -> Unit)? = null,
    onOffsetDragCancelled: (() -> Unit)? = null,
    onSelectCanvasIntent: ((CanvasPickIntent) -> Unit)? = null,
) {
    val tokens = GkdTheme.tokens
    val stageShape = if (tokens.isCyberpunk) tokens.controlShape else RoundedCornerShape(16.dp)
    val stageBg = tokens.stageBg
    val stageBorder = tokens.stageBorder
    val density = LocalDensity.current
    val lensSizePx = with(density) { 132.dp.toPx() }
    val coordPaint = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = with(density) { 11.sp.toPx() }
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }
    var decodeRetryToken by remember(screenshotBytes) { mutableStateOf(0) }
    var decodeState by remember(screenshotBytes) {
        mutableStateOf<ScreenshotDecodeState>(ScreenshotDecodeState.Loading)
    }
    var magnifier by remember(snapshot.id) { mutableStateOf<MagnifierState?>(null) }
    val savedMagnifierLocal = remember(snapshot.id) { SavedDragLocalHolder() }
    var activeSwipeDrag by remember(snapshot.id) { mutableStateOf<SwipeHandleDrag?>(null) }
    var activeOffsetDrag by remember(snapshot.id) { mutableStateOf<PositionPixelPoint?>(null) }
    val currentOnPointSelected = rememberUpdatedState(onPointSelected)
    val currentOnSwipePixelsChanged = rememberUpdatedState(onSwipePixelsChanged)
    val currentSwipeDraft = rememberUpdatedState(swipeDraft)
    val currentPickResult = rememberUpdatedState(pickResult)
    val currentMagnifierEnabled = rememberUpdatedState(magnifierEnabled)
    val currentIsClickPositionMode = rememberUpdatedState(isClickPositionMode)
    val currentPickIntent = rememberUpdatedState(pickIntent)
    val currentOnOffsetPointChanged = rememberUpdatedState(onOffsetPointChanged)
    val currentOnOffsetDragCancelled = rememberUpdatedState(onOffsetDragCancelled)

    val resolvedSwipePixels = remember(swipeDraft, snapshot, pickResult?.pickedNode) {
        if (swipeDraft == null) {
            null
        } else {
            resolveSwipePixels(
                draft = swipeDraft,
                snapshot = snapshot,
                triggerNode = pickResult?.pickedNode,
            )
        }
    }
    val displayedSwipePixels = activeSwipeDrag?.points ?: resolvedSwipePixels
    val displayedOffsetOverlay = remember(clickPositionOverlay, activeOffsetDrag, snapshot.screenWidth, snapshot.screenHeight) {
        val base = clickPositionOverlay ?: return@remember null
        val dragged = activeOffsetDrag ?: return@remember base
        base.copy(
            targetPixel = dragged,
            isOutOfBounds = dragged.x < 0.0 ||
                dragged.x > snapshot.screenWidth.toDouble() ||
                dragged.y < 0.0 ||
                dragged.y > snapshot.screenHeight.toDouble(),
        )
    }
    val currentDisplayedOffsetOverlay = rememberUpdatedState(displayedOffsetOverlay)
    val currentMagnifierState = rememberUpdatedState(magnifier)
    val magnifierVisualMode = resolveMagnifierVisualMode(
        isClickPositionMode = isClickPositionMode,
        pickIntent = pickIntent,
    )

    LaunchedEffect(screenshotBytes, decodeRetryToken) {
        decodeState = ScreenshotDecodeState.Loading
        decodeState = withContext(Dispatchers.IO) {
            decodeScreenshot(screenshotBytes)
        }
    }
    LaunchedEffect(magnifierEnabled) {
        if (!magnifierEnabled) {
            magnifier = null
        }
    }
    LaunchedEffect(isClickPositionMode, pickIntent) {
        if (!shouldAdjustOffsetOnCanvasGesture(isClickPositionMode, pickIntent)) {
            activeOffsetDrag = null
        }
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(stageShape)
                .background(stageBg)
                .border(1.dp, stageBorder, stageShape)
                .systemGestureExclusion(),
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .systemGestureExclusion()
                    .pointerInput(
                        snapshot.id,
                        snapshot.screenWidth,
                        snapshot.screenHeight,
                        lensSizePx,
                        magnifierEnabled,
                    ) {
                        fun viewportAt(): CanvasViewportMetrics = computeCanvasViewportMetrics(
                            containerWidth = size.width.toFloat(),
                            containerHeight = size.height.toFloat(),
                            snapshotWidth = snapshot.screenWidth,
                            snapshotHeight = snapshot.screenHeight,
                        )

                        fun swipeHandleAt(position: Offset): SwipeHandleKind? {
                            val draft = currentSwipeDraft.value ?: return null
                            val triggerNode = currentPickResult.value?.pickedNode
                            val points = resolveSwipePixels(
                                draft = draft,
                                snapshot = snapshot,
                                triggerNode = triggerNode,
                            ) ?: return null
                            val viewport = viewportAt()
                            if (viewport.scale <= 0f) return null
                            val startOffset = snapshotPointToScreenOffset(
                                x = points.startX,
                                y = points.startY,
                                viewport = viewport,
                            )
                            val endOffset = snapshotPointToScreenOffset(
                                x = points.endX,
                                y = points.endY,
                                viewport = viewport,
                            )
                            val hitRadius = 28.dp.toPx()
                            val startDistance = (position - startOffset).getDistance()
                            val endDistance = (position - endOffset).getDistance()
                            return when {
                                startDistance <= hitRadius && startDistance <= endDistance ->
                                    SwipeHandleKind.START

                                endDistance <= hitRadius -> SwipeHandleKind.END
                                else -> null
                            }
                        }

                        fun nodeCenterLocalOrImageCenter(
                            node: NormalizedSnapshotNode?,
                            viewport: CanvasViewportMetrics,
                        ): DragLocalPoint {
                            if (
                                node == null ||
                                viewport.imageWidth <= 0f ||
                                viewport.imageHeight <= 0f ||
                                snapshot.screenWidth <= 0 ||
                                snapshot.screenHeight <= 0
                            ) {
                                return DragLocalPoint(
                                    localX = viewport.imageWidth / 2f,
                                    localY = viewport.imageHeight / 2f,
                                )
                            }
                            val centerX = (
                                minOf(node.attr.left, node.attr.right) +
                                    maxOf(node.attr.left, node.attr.right)
                                ) / 2f
                            val centerY = (
                                minOf(node.attr.top, node.attr.bottom) +
                                    maxOf(node.attr.top, node.attr.bottom)
                                ) / 2f
                            return DragLocalPoint(
                                localX = ((centerX / snapshot.screenWidth.toFloat()) * viewport.imageWidth)
                                    .coerceIn(0f, viewport.imageWidth),
                                localY = ((centerY / snapshot.screenHeight.toFloat()) * viewport.imageHeight)
                                    .coerceIn(0f, viewport.imageHeight),
                            )
                        }

                        fun pickDragStartLocal(viewport: CanvasViewportMetrics): DragLocalPoint {
                            val fallbackLocal = nodeCenterLocalOrImageCenter(
                                node = currentPickResult.value?.pickedNode,
                                viewport = viewport,
                            )
                            return chooseDragStartLocalPoint(
                                visibleLocal = currentMagnifierState.value?.localPoint,
                                savedLocal = savedMagnifierLocal.value,
                                fallbackLocal = fallbackLocal,
                            )
                        }

                        fun offsetDragStartLocal(viewport: CanvasViewportMetrics): DragLocalPoint {
                            val overlay = currentDisplayedOffsetOverlay.value
                            val target = overlay?.targetPixel
                            if (
                                target != null &&
                                viewport.scale > 0f &&
                                target.x.isFinite() &&
                                target.y.isFinite()
                            ) {
                                return DragLocalPoint(
                                    localX = (target.x.toFloat() * viewport.scale)
                                        .coerceIn(0f, viewport.imageWidth),
                                    localY = (target.y.toFloat() * viewport.scale)
                                        .coerceIn(0f, viewport.imageHeight),
                                )
                            }
                            return nodeCenterLocalOrImageCenter(
                                node = overlay?.anchorNode ?: currentPickResult.value?.pickedNode,
                                viewport = viewport,
                            )
                        }

                        fun localPointToOffsetPixel(
                            localPoint: DragLocalPoint,
                            viewport: CanvasViewportMetrics,
                        ): PositionPixelPoint {
                            if (viewport.scale <= 0f) return PositionPixelPoint(0.0, 0.0)
                            val clamped = clampPixelToSnapshotBounds(
                                x = (localPoint.localX / viewport.scale).toDouble(),
                                y = (localPoint.localY / viewport.scale).toDouble(),
                                snapshotWidth = snapshot.screenWidth,
                                snapshotHeight = snapshot.screenHeight,
                            )
                            return PositionPixelPoint(
                                x = clamped.x.roundToInt().toDouble(),
                                y = clamped.y.roundToInt().toDouble(),
                            )
                        }

                        fun magnifierAtLocal(
                            localPoint: DragLocalPoint,
                            fingerPosition: Offset,
                            viewport: CanvasViewportMetrics,
                            displayCoordinate: String? = null,
                        ): MagnifierState? {
                            if (size.width <= 0 || size.height <= 0 || viewport.scale <= 0f) return null
                            val stageCenter = computeMagnifierStageCenter(
                                viewport = viewport,
                                localPoint = localPoint,
                            )
                            val snapshotPoint = screenToSnapshotPoint(
                                screenX = stageCenter.x,
                                screenY = stageCenter.y,
                                viewport = viewport,
                                snapshotWidth = snapshot.screenWidth,
                                snapshotHeight = snapshot.screenHeight,
                            )
                            val aimSnapshotX = ((stageCenter.x - viewport.imageLeft) / viewport.scale)
                                .coerceIn(0f, snapshot.screenWidth.coerceAtLeast(1).toFloat())
                            val aimSnapshotY = ((stageCenter.y - viewport.imageTop) / viewport.scale)
                                .coerceIn(0f, snapshot.screenHeight.coerceAtLeast(1).toFloat())
                            return MagnifierState(
                                localPoint = localPoint,
                                stageCenter = stageCenter,
                                aimSnapshotX = aimSnapshotX,
                                aimSnapshotY = aimSnapshotY,
                                finger = fingerPosition,
                                snapshotPoint = snapshotPoint,
                                placement = computeCenteredMagnifierPlacement(
                                    stageCenterX = stageCenter.x,
                                    stageCenterY = stageCenter.y,
                                    canvasWidth = size.width.toFloat(),
                                    canvasHeight = size.height.toFloat(),
                                    lensSizePx = lensSizePx,
                                ),
                                displayCoordinate = displayCoordinate,
                            )
                        }

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            val handleKind = swipeHandleAt(down.position)
                            if (handleKind != null) {
                                down.consume()
                                val draft = currentSwipeDraft.value
                                val triggerNode = currentPickResult.value?.pickedNode
                                val basePoints = draft?.let {
                                    resolveSwipePixels(
                                        draft = it,
                                        snapshot = snapshot,
                                        triggerNode = triggerNode,
                                    )
                                }
                                if (basePoints != null) {
                                    var latestPoints = basePoints
                                    var committed = false
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes
                                                .firstOrNull { it.id == down.id } ?: break
                                            val viewport = viewportAt()
                                            val snapshotPoint = screenToSnapshotPoint(
                                                screenX = change.position.x,
                                                screenY = change.position.y,
                                                viewport = viewport,
                                                snapshotWidth = snapshot.screenWidth,
                                                snapshotHeight = snapshot.screenHeight,
                                            )
                                            latestPoints = when (handleKind) {
                                                SwipeHandleKind.START -> basePoints.copy(
                                                    startX = snapshotPoint.x.toDouble(),
                                                    startY = snapshotPoint.y.toDouble(),
                                                )

                                                SwipeHandleKind.END -> basePoints.copy(
                                                    endX = snapshotPoint.x.toDouble(),
                                                    endY = snapshotPoint.y.toDouble(),
                                                )
                                            }
                                            activeSwipeDrag = SwipeHandleDrag(
                                                kind = handleKind,
                                                points = latestPoints,
                                            )
                                            currentOnSwipePixelsChanged.value?.invoke(
                                                latestPoints,
                                                false,
                                            )
                                            event.changes.forEach { it.consume() }
                                            if (!change.pressed) {
                                                committed = event.type == PointerEventType.Release
                                                break
                                            }
                                        }
                                    } finally {
                                        activeSwipeDrag = null
                                        if (committed) {
                                            currentOnSwipePixelsChanged.value?.invoke(
                                                latestPoints,
                                                true,
                                            )
                                        }
                                    }
                                }
                                return@awaitEachGesture
                            }

                            if (!currentMagnifierEnabled.value) {
                                return@awaitEachGesture
                            }

                            val adjustingOffset = shouldAdjustOffsetOnCanvasGesture(
                                isClickPositionMode = currentIsClickPositionMode.value,
                                pickIntent = currentPickIntent.value,
                            ) && currentOnOffsetPointChanged.value != null

                            if (adjustingOffset) {
                                val startViewport = viewportAt()
                                val startLocal = offsetDragStartLocal(startViewport)
                                val startPointer = down.position
                                var latestPoint = localPointToOffsetPixel(startLocal, startViewport)
                                var committed = false
                                try {
                                    down.consume()
                                    magnifier = magnifierAtLocal(
                                        localPoint = startLocal,
                                        fingerPosition = startPointer,
                                        viewport = startViewport,
                                        displayCoordinate = "${latestPoint.x.roundToInt()}, ${latestPoint.y.roundToInt()}",
                                    )
                                    activeOffsetDrag = latestPoint
                                    currentOnOffsetPointChanged.value?.invoke(latestPoint, false)
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        val viewport = viewportAt()
                                        val nextLocal = computeRelativeDragLocalPoint(
                                            startLocal = startLocal,
                                            startPointerX = startPointer.x,
                                            startPointerY = startPointer.y,
                                            currentPointerX = change.position.x,
                                            currentPointerY = change.position.y,
                                            imageWidth = viewport.imageWidth,
                                            imageHeight = viewport.imageHeight,
                                        )
                                        latestPoint = localPointToOffsetPixel(nextLocal, viewport)
                                        magnifier = magnifierAtLocal(
                                            localPoint = nextLocal,
                                            fingerPosition = change.position,
                                            viewport = viewport,
                                            displayCoordinate = "${latestPoint.x.roundToInt()}, ${latestPoint.y.roundToInt()}",
                                        )
                                        activeOffsetDrag = latestPoint
                                        currentOnOffsetPointChanged.value?.invoke(latestPoint, false)
                                        event.changes.forEach { it.consume() }
                                        if (!change.pressed) {
                                            committed = event.type == PointerEventType.Release
                                            break
                                        }
                                    }
                                } finally {
                                    magnifier = null
                                    activeOffsetDrag = null
                                    if (committed) {
                                        currentOnOffsetPointChanged.value?.invoke(latestPoint, true)
                                    } else {
                                        currentOnOffsetDragCancelled.value?.invoke()
                                    }
                                }
                                return@awaitEachGesture
                            }

                            val startViewport = viewportAt()
                            val previousSavedLocal = savedMagnifierLocal.value
                            val startLocal = pickDragStartLocal(startViewport)
                            val startPointer = down.position
                            var latestLocal = startLocal
                            var committed = false
                            try {
                                down.consume()
                                savedMagnifierLocal.value = latestLocal
                                magnifier = magnifierAtLocal(
                                    localPoint = latestLocal,
                                    fingerPosition = startPointer,
                                    viewport = startViewport,
                                )
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    val viewport = viewportAt()
                                    latestLocal = computeRelativeDragLocalPoint(
                                        startLocal = startLocal,
                                        startPointerX = startPointer.x,
                                        startPointerY = startPointer.y,
                                        currentPointerX = change.position.x,
                                        currentPointerY = change.position.y,
                                        imageWidth = viewport.imageWidth,
                                        imageHeight = viewport.imageHeight,
                                    )
                                    savedMagnifierLocal.value = latestLocal
                                    magnifier = magnifierAtLocal(
                                        localPoint = latestLocal,
                                        fingerPosition = change.position,
                                        viewport = viewport,
                                    )
                                    event.changes.forEach { it.consume() }
                                    if (!change.pressed) {
                                        committed = event.type == PointerEventType.Release
                                        break
                                    }
                                }
                                if (committed) {
                                    val finalViewport = viewportAt()
                                    val finalStageCenter = computeMagnifierStageCenter(
                                        viewport = finalViewport,
                                        localPoint = latestLocal,
                                    )
                                    val selected = screenToSnapshotPoint(
                                        screenX = finalStageCenter.x,
                                        screenY = finalStageCenter.y,
                                        viewport = finalViewport,
                                        snapshotWidth = snapshot.screenWidth,
                                        snapshotHeight = snapshot.screenHeight,
                                    )
                                    currentOnPointSelected.value(selected)
                                }
                            } finally {
                                if (!committed) {
                                    savedMagnifierLocal.value = previousSavedLocal
                                }
                                magnifier = null
                            }
                        }
                    },
            ) {
                val viewport = computeCanvasViewportMetrics(
                    containerWidth = size.width,
                    containerHeight = size.height,
                    snapshotWidth = snapshot.screenWidth,
                    snapshotHeight = snapshot.screenHeight,
                )
                drawRect(color = stageBg)
                val decoded = decodeState
                if (decoded is ScreenshotDecodeState.Ready && viewport.imageWidth > 0f && viewport.imageHeight > 0f) {
                    drawImage(
                        image = decoded.image,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(decoded.image.width, decoded.image.height),
                        dstOffset = IntOffset(
                            viewport.imageLeft.roundToInt(),
                            viewport.imageTop.roundToInt(),
                        ),
                        dstSize = IntSize(
                            viewport.imageWidth.roundToInt().coerceAtLeast(1),
                            viewport.imageHeight.roundToInt().coerceAtLeast(1),
                        ),
                        filterQuality = FilterQuality.Medium,
                    )
                    clipRect(
                        left = viewport.imageLeft,
                        top = viewport.imageTop,
                        right = viewport.imageLeft + viewport.imageWidth,
                        bottom = viewport.imageTop + viewport.imageHeight,
                    ) {
                        supportNodes.forEach { node ->
                            drawNodeHighlight(
                                node = node,
                                viewport = viewport,
                                color = SupportColor,
                                fill = SupportFill,
                                dashed = true,
                                strokeWidth = 2.dp.toPx(),
                            )
                        }
                        hitNodes.forEach { node ->
                            drawNodeHighlight(
                                node = node,
                                viewport = viewport,
                                color = HitColor,
                                fill = HitFill,
                                dashed = false,
                                strokeWidth = 2.dp.toPx(),
                            )
                        }
                        extraFeatureNodes.forEach { node ->
                            drawNodeHighlight(
                                node = node,
                                viewport = viewport,
                                color = ExtraFeatureColor,
                                fill = ExtraFeatureFill,
                                dashed = false,
                                strokeWidth = 2.5.dp.toPx(),
                            )
                        }
                        if (displayedOffsetOverlay != null) {
                            val anchorForDraw = displayedOffsetOverlay.anchorNode ?: pickResult?.pickedNode
                            anchorForDraw?.let { anchor ->
                                drawNodeHighlight(
                                    node = anchor,
                                    viewport = viewport,
                                    color = OffsetAnchorColor,
                                    fill = OffsetAnchorFill,
                                    dashed = false,
                                    strokeWidth = 2.5.dp.toPx(),
                                )
                            }
                            drawClickPositionOverlay(
                                overlay = displayedOffsetOverlay,
                                fallbackAnchorNode = pickResult?.pickedNode,
                                snapshot = snapshot,
                                viewport = viewport,
                            )
                        } else {
                            pickResult?.pickedNode?.let { picked ->
                                drawNodeHighlight(
                                    node = picked,
                                    viewport = viewport,
                                    color = PickedColor,
                                    fill = PickedFill,
                                    dashed = false,
                                    strokeWidth = 2.5.dp.toPx(),
                                )
                            }
                        }
                        displayedSwipePixels?.let { points ->
                            drawSwipeArrow(
                                points = points,
                                viewport = viewport,
                            )
                        }
                    }
                    displayedSwipePixels?.let { points ->
                        drawSwipeHandles(
                            points = points,
                            viewport = viewport,
                        )
                    }
                    magnifier?.let { currentMagnifier ->
                        drawMagnifier(
                            magnifier = currentMagnifier,
                            image = decoded.image,
                            snapshot = snapshot,
                            viewport = viewport,
                            pickResult = pickResult,
                            hitNodes = hitNodes,
                            supportNodes = supportNodes,
                            extraFeatureNodes = extraFeatureNodes,
                            coordPaint = coordPaint,
                            visualMode = magnifierVisualMode,
                            pickIntent = pickIntent,
                            clickPositionOverlay = displayedOffsetOverlay,
                        )
                    }
                }
            }

            when (val decoded = decodeState) {
                ScreenshotDecodeState.Loading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 3.dp,
                            color = Color.White,
                        )
                        Text(
                            text = "正在解码截图…",
                            color = Color.White.copy(alpha = 0.86f),
                            fontSize = 12.sp,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                }

                is ScreenshotDecodeState.Failed -> {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(20.dp),
                        shape = tokens.cardShape,
                        color = tokens.dangerSoft,
                        contentColor = tokens.danger,
                        border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.4f)),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = GkdLucideIcons.AlertTriangle,
                                contentDescription = null,
                                tint = tokens.danger,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = "截图解码失败",
                                color = tokens.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = tokens.fontFamily,
                            )
                            Text(
                                text = decoded.message,
                                color = tokens.text2,
                                fontSize = 12.sp,
                                fontFamily = tokens.fontFamily,
                                textAlign = TextAlign.Center,
                            )
                            GkdPrimaryButton(
                                text = "重新解码",
                                icon = GkdLucideIcons.RefreshCw,
                                onClick = { decodeRetryToken += 1 },
                                compact = true,
                            )
                        }
                    }
                }

                is ScreenshotDecodeState.Ready -> {
                    val hintText = canvasHintText(
                        pickResult = pickResult,
                        magnifierEnabled = magnifierEnabled,
                        hasSwipeOverlay = displayedSwipePixels != null,
                        isClickPositionMode = isClickPositionMode,
                        pickIntent = pickIntent,
                    )
                    if (hintText != null) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp)
                                .padding(horizontal = 16.dp),
                            shape = CircleShape,
                            color = Color(0xCC111418),
                            border = BorderStroke(1.dp, Color(0x29FFFFFF)),
                        ) {
                            Text(
                                text = hintText,
                                color = Color(0xFFF1F5F9),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = tokens.fontFamily,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            val isOffsetOverlay = isClickPositionMode || displayedOffsetOverlay != null
            if (shouldShowStageLegend(isOffsetOverlay)) {
                StageLegend(
                    hitCount = hitNodes.size,
                    supportCount = supportNodes.size,
                    extraFeatureCount = extraFeatureNodes.size,
                    swipeDurationText = if (
                        displayedSwipePixels != null &&
                        decodeState is ScreenshotDecodeState.Ready
                    ) {
                        swipeDurationText(swipeDraft)?.ifBlank { "—" } ?: "—"
                    } else {
                        null
                    },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 10.dp, bottom = 10.dp),
                )
            }

            if (
                isClickPositionMode &&
                onSelectCanvasIntent != null &&
                decodeState is ScreenshotDecodeState.Ready
            ) {
                ClickPositionFloatingCapsule(
                    pickIntent = pickIntent,
                    onSelectIntent = onSelectCanvasIntent,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 10.dp, bottom = 10.dp),
                )
            }
        }
    }
}

private suspend fun decodeScreenshot(bytes: ByteArray): ScreenshotDecodeState = try {
    if (bytes.isEmpty()) {
        ScreenshotDecodeState.Failed("截图数据为空，GKD 没有返回有效图片。")
    } else {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) {
            ScreenshotDecodeState.Failed("无法识别截图图片数据（可能是损坏的 PNG/WebP），请重试加载该快照。")
        } else {
            ScreenshotDecodeState.Ready(bitmap.asImageBitmap())
        }
    }
} catch (e: Throwable) {
    ScreenshotDecodeState.Failed(
        e.message?.takeIf { it.isNotBlank() } ?: "解码截图时发生未知错误，请重试。",
    )
}

private fun DrawScope.drawNodeHighlight(
    node: NormalizedSnapshotNode,
    viewport: CanvasViewportMetrics,
    color: Color,
    fill: Color,
    dashed: Boolean,
    strokeWidth: Float,
) {
    val rect = snapshotRectToScreenRect(
        node.attr.left,
        node.attr.top,
        node.attr.right,
        node.attr.bottom,
        viewport,
    )
    if (rect.width <= 0f || rect.height <= 0f) return
    val topLeft = Offset(rect.left, rect.top)
    val size = Size(rect.width, rect.height)
    val cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
    drawRoundRect(
        color = fill,
        topLeft = topLeft,
        size = size,
        cornerRadius = cornerRadius,
    )
    // 外层柔和主色光晕，保证白底广告截图上的边缘也清晰可辨。
    drawRoundRect(
        color = color.copy(alpha = 0.28f),
        topLeft = topLeft,
        size = size,
        cornerRadius = cornerRadius,
        style = Stroke(width = strokeWidth + 4.dp.toPx()),
    )
    // 高对比亮白外描边。
    drawRoundRect(
        color = Color(0xF2FFFFFF),
        topLeft = topLeft,
        size = size,
        cornerRadius = cornerRadius,
        style = Stroke(width = strokeWidth + 1.8.dp.toPx()),
    )
    // 内层主色框（支持节点为虚线）。
    drawRoundRect(
        color = color,
        topLeft = topLeft,
        size = size,
        cornerRadius = cornerRadius,
        style = Stroke(
            width = strokeWidth,
            pathEffect = if (dashed) {
                PathEffect.dashPathEffect(
                    floatArrayOf(7.dp.toPx(), 5.dp.toPx()),
                    0f,
                )
            } else {
                null
            },
        ),
    )
    // 内侧暗线，提升浅色截图上的层次。
    val inset = 1.4.dp.toPx()
    drawRoundRect(
        color = Color(0x6B0F172A),
        topLeft = Offset(rect.left + inset, rect.top + inset),
        size = Size((rect.width - inset * 2f).coerceAtLeast(0f), (rect.height - inset * 2f).coerceAtLeast(0f)),
        cornerRadius = CornerRadius(
            (6.dp.toPx() - inset).coerceAtLeast(0f),
            (6.dp.toPx() - inset).coerceAtLeast(0f),
        ),
        style = Stroke(width = 1.dp.toPx()),
    )
}

private fun snapshotPointToScreenOffset(
    x: Double,
    y: Double,
    viewport: CanvasViewportMetrics,
): Offset = Offset(
    x = viewport.imageLeft + x.toFloat() * viewport.scale,
    y = viewport.imageTop + y.toFloat() * viewport.scale,
)

private fun DrawScope.drawSwipeArrow(
    points: SwipePixelPoints,
    viewport: CanvasViewportMetrics,
) {
    if (viewport.scale <= 0f) return
    val start = snapshotPointToScreenOffset(points.startX, points.startY, viewport)
    val end = snapshotPointToScreenOffset(points.endX, points.endY, viewport)
    val direction = end - start
    val distance = direction.getDistance()
    if (distance < 2.dp.toPx()) return

    drawLine(
        color = Color(0xCC0B0F17),
        start = start,
        end = end,
        strokeWidth = 6.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = Color.White,
        start = start,
        end = end,
        strokeWidth = 2.5.dp.toPx(),
        cap = StrokeCap.Round,
    )

    val unit = direction / distance
    val normal = Offset(-unit.y, unit.x)
    val arrowLength = minOf(18.dp.toPx(), distance * 0.42f)
    val arrowHalfWidth = minOf(9.dp.toPx(), distance * 0.26f)
    val baseCenter = end - unit * arrowLength
    val leftWing = baseCenter + normal * arrowHalfWidth
    val rightWing = baseCenter - normal * arrowHalfWidth
    val arrowPath = Path().apply {
        moveTo(end.x, end.y)
        lineTo(leftWing.x, leftWing.y)
        lineTo(rightWing.x, rightWing.y)
        close()
    }
    drawPath(
        path = arrowPath,
        color = Color(0xCC0B0F17),
        style = Stroke(width = 4.dp.toPx(), join = StrokeJoin.Round),
    )
    drawPath(
        path = arrowPath,
        color = Color.White,
    )
}

private fun DrawScope.drawSwipeHandles(
    points: SwipePixelPoints,
    viewport: CanvasViewportMetrics,
) {
    if (viewport.scale <= 0f) return
    val start = snapshotPointToScreenOffset(points.startX, points.startY, viewport)
    val end = snapshotPointToScreenOffset(points.endX, points.endY, viewport)
    drawSwipeHandleDot(center = start, color = SwipeStartColor)
    drawSwipeHandleDot(center = end, color = SwipeEndColor)
}

private fun DrawScope.drawSwipeHandleDot(
    center: Offset,
    color: Color,
) {
    drawCircle(
        color = Color(0xCC0B0F17),
        radius = 13.dp.toPx(),
        center = center,
    )
    drawCircle(
        color = color,
        radius = 10.dp.toPx(),
        center = center,
    )
    drawCircle(
        color = Color.White,
        radius = 4.dp.toPx(),
        center = center,
    )
    drawCircle(
        color = Color.White,
        radius = 10.dp.toPx(),
        center = center,
        style = Stroke(width = 1.5.dp.toPx()),
    )
}

private fun canvasHintText(
    pickResult: NodePickResult?,
    magnifierEnabled: Boolean,
    hasSwipeOverlay: Boolean,
    isClickPositionMode: Boolean,
    pickIntent: CanvasPickIntent,
): String? {
    if (!shouldShowCanvasTopHint(isClickPositionMode, pickIntent)) return null
    return when {
        pickIntent == CanvasPickIntent.ADD_FEATURE -> "拖动放大镜选择补充特征节点，松手确认"
        magnifierEnabled && pickResult == null -> "按住并拖动 2.6× 放大镜选点，松手确认"
        magnifierEnabled && pickResult != null -> "拖动 2.6× 放大镜选择节点，松手确认"
        hasSwipeOverlay -> "拖动起点 / 终点圆点微调轨迹；要换目标请点「重选触发节点」"
        else -> null
    }
}

private fun DrawScope.drawClickPositionOverlay(
    overlay: ClickPositionCanvasOverlay,
    fallbackAnchorNode: NormalizedSnapshotNode?,
    snapshot: NormalizedSnapshot,
    viewport: CanvasViewportMetrics,
) {
    if (viewport.scale <= 0f) return
    val anchorNode = overlay.anchorNode ?: fallbackAnchorNode
    val anchorBounds = anchorNode?.let { node ->
        NodeBounds(
            left = minOf(node.attr.left, node.attr.right).toFloat(),
            top = minOf(node.attr.top, node.attr.bottom).toFloat(),
            right = maxOf(node.attr.left, node.attr.right).toFloat(),
            bottom = maxOf(node.attr.top, node.attr.bottom).toFloat(),
        )
    }
    val geometry = computeOffsetConnectorGeometry(
        anchorBounds = anchorBounds,
        targetPixel = overlay.targetPixel,
        snapshotWidth = snapshot.screenWidth,
        snapshotHeight = snapshot.screenHeight,
        viewport = viewport,
    )
    val anchorCenter = Offset(geometry.anchorCenter.x, geometry.anchorCenter.y)
    val target = Offset(geometry.clampedTargetPoint.x, geometry.clampedTargetPoint.y)
    val isOob = overlay.isOutOfBounds || geometry.isOutOfBounds
    val lineColor = if (isOob) OffsetOobWarning else OffsetCrosshairCoral
    val haloColor = if (isOob) OffsetOobHalo else OffsetCrosshairHalo
    val ringColor = if (isOob) OffsetOobWarning else OffsetCrosshairCoral
    val coreColor = if (isOob) OffsetOobCore else OffsetCrosshairCore

    if (anchorNode != null) {
        drawLine(
            color = Color(0x880F172A),
            start = anchorCenter,
            end = target,
            strokeWidth = 3.2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()), 0f),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = lineColor,
            start = anchorCenter,
            end = target,
            strokeWidth = 1.8.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()), 0f),
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = Color.White,
            radius = 5.5.dp.toPx(),
            center = anchorCenter,
        )
        drawCircle(
            color = OffsetAnchorColor,
            radius = 4.dp.toPx(),
            center = anchorCenter,
        )
    }

    val arm = 13.dp.toPx()
    drawCircle(
        color = haloColor,
        radius = 15.dp.toPx(),
        center = target,
    )
    drawCircle(
        color = ringColor,
        radius = 9.5.dp.toPx(),
        center = target,
        style = Stroke(width = 2.dp.toPx()),
    )
    drawLine(
        color = CrosshairShadow,
        start = Offset(target.x - arm, target.y),
        end = Offset(target.x + arm, target.y),
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = CrosshairShadow,
        start = Offset(target.x, target.y - arm),
        end = Offset(target.x, target.y + arm),
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = Color.White,
        start = Offset(target.x - arm, target.y),
        end = Offset(target.x + arm, target.y),
        strokeWidth = 1.6.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = Color.White,
        start = Offset(target.x, target.y - arm),
        end = Offset(target.x, target.y + arm),
        strokeWidth = 1.6.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawCircle(
        color = coreColor,
        radius = 3.dp.toPx(),
        center = target,
    )
}

private fun DrawScope.drawMagnifier(
    magnifier: MagnifierState,
    image: ImageBitmap,
    snapshot: NormalizedSnapshot,
    viewport: CanvasViewportMetrics,
    pickResult: NodePickResult?,
    hitNodes: List<NormalizedSnapshotNode>,
    supportNodes: List<NormalizedSnapshotNode>,
    extraFeatureNodes: List<NormalizedSnapshotNode>,
    coordPaint: Paint,
    visualMode: MagnifierVisualMode,
    pickIntent: CanvasPickIntent,
    clickPositionOverlay: ClickPositionCanvasOverlay?,
) {
    val placement = magnifier.placement
    val lensSize = placement.size
    if (lensSize <= 0f || viewport.scale <= 0f) return

    val lensRadius = lensSize / 2f
    val center = Offset(placement.centerX, placement.centerY)
    val lensRect = Rect(
        left = placement.left,
        top = placement.top,
        right = placement.right,
        bottom = placement.bottom,
    )

    // 窗口阴影：多层向下偏移，形成与网页端一致的悬浮感。
    drawCircle(
        color = Color(0x40000000),
        radius = lensRadius,
        center = center + Offset(0f, 10.dp.toPx()),
    )
    drawCircle(
        color = Color(0x52000000),
        radius = lensRadius,
        center = center + Offset(0f, 5.dp.toPx()),
    )

    val fingerSnapshotX = magnifier.aimSnapshotX
    val fingerSnapshotY = magnifier.aimSnapshotY
    val zoomedScale = viewport.scale * MAGNIFIER_ZOOM

    val lensClipPath = Path().apply {
        addOval(lensRect)
    }
    clipPath(lensClipPath) {
        val dstWidth = snapshot.screenWidth.coerceAtLeast(1).toFloat() * zoomedScale
        val dstHeight = snapshot.screenHeight.coerceAtLeast(1).toFloat() * zoomedScale
        val dstLeft = placement.centerX - fingerSnapshotX * zoomedScale
        val dstTop = placement.centerY - fingerSnapshotY * zoomedScale
        drawImage(
            image = image,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(image.width, image.height),
            dstOffset = IntOffset(dstLeft.roundToInt(), dstTop.roundToInt()),
            dstSize = IntSize(
                dstWidth.roundToInt().coerceAtLeast(1),
                dstHeight.roundToInt().coerceAtLeast(1),
            ),
            filterQuality = FilterQuality.Medium,
        )

        supportNodes.forEach { node ->
            drawMagnifiedNodeHighlight(
                node = node,
                placement = placement,
                fingerSnapshotX = fingerSnapshotX,
                fingerSnapshotY = fingerSnapshotY,
                zoomedScale = zoomedScale,
                color = LensSupportColor,
                fill = Color(0x1FF59E0B),
                dashed = true,
                strokeWidth = 2.dp.toPx(),
            )
        }
        hitNodes.forEach { node ->
            drawMagnifiedNodeHighlight(
                node = node,
                placement = placement,
                fingerSnapshotX = fingerSnapshotX,
                fingerSnapshotY = fingerSnapshotY,
                zoomedScale = zoomedScale,
                color = LensHitColor,
                fill = Color(0x2B22C55E),
                dashed = false,
                strokeWidth = 2.dp.toPx(),
            )
        }
        extraFeatureNodes.forEach { node ->
            drawMagnifiedNodeHighlight(
                node = node,
                placement = placement,
                fingerSnapshotX = fingerSnapshotX,
                fingerSnapshotY = fingerSnapshotY,
                zoomedScale = zoomedScale,
                color = LensExtraFeatureColor,
                fill = Color(0x33A78BFA),
                dashed = false,
                strokeWidth = 2.dp.toPx(),
            )
        }
        val isOffsetLens = visualMode == MagnifierVisualMode.OFFSET_RED
        val lensCrosshairColor = if (isOffsetLens) OffsetCrosshairCoral else CrosshairColor

        if (clickPositionOverlay != null) {
            val anchorForLens = clickPositionOverlay.anchorNode ?: pickResult?.pickedNode
            anchorForLens?.let { anchor ->
                drawMagnifiedNodeHighlight(
                    node = anchor,
                    placement = placement,
                    fingerSnapshotX = fingerSnapshotX,
                    fingerSnapshotY = fingerSnapshotY,
                    zoomedScale = zoomedScale,
                    color = LensHitColor,
                    fill = Color(0x2922C55E),
                    dashed = false,
                    strokeWidth = 2.dp.toPx(),
                )
            }
        } else {
            pickResult?.pickedNode?.let { picked ->
                drawMagnifiedNodeHighlight(
                    node = picked,
                    placement = placement,
                    fingerSnapshotX = fingerSnapshotX,
                    fingerSnapshotY = fingerSnapshotY,
                    zoomedScale = zoomedScale,
                    color = LensPickedColor,
                    fill = Color(0x293B82F6),
                    dashed = false,
                    strokeWidth = 2.dp.toPx(),
                )
            }
        }

        val crosshairInset = lensSize * 0.18f
        val horizontalStart = Offset(placement.centerX - crosshairInset, placement.centerY)
        val horizontalEnd = Offset(placement.centerX + crosshairInset, placement.centerY)
        val verticalStart = Offset(placement.centerX, placement.centerY - crosshairInset)
        val verticalEnd = Offset(placement.centerX, placement.centerY + crosshairInset)
        drawLine(
            color = CrosshairShadow,
            start = horizontalStart,
            end = horizontalEnd,
            strokeWidth = 2.5.dp.toPx(),
        )
        drawLine(
            color = CrosshairShadow,
            start = verticalStart,
            end = verticalEnd,
            strokeWidth = 2.5.dp.toPx(),
        )
        drawLine(
            color = lensCrosshairColor,
            start = horizontalStart,
            end = horizontalEnd,
            strokeWidth = 1.6.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = lensCrosshairColor,
            start = verticalStart,
            end = verticalEnd,
            strokeWidth = 1.6.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = Color.White,
            radius = 2.2.dp.toPx(),
            center = center,
        )
    }

    val isOffsetLens = visualMode == MagnifierVisualMode.OFFSET_RED
    val ringAccentColor = if (isOffsetLens) OffsetRingColor else PickedColor

    // 双层外环：红环（定偏移点）vs 蓝环（改锚点/普通选点）+ 内圈亮白描边。
    drawCircle(
        color = ringAccentColor,
        radius = lensRadius + 1.5.dp.toPx(),
        center = center,
        style = Stroke(width = 3.dp.toPx()),
    )
    drawCircle(
        color = Color.White,
        radius = lensRadius - 1.25.dp.toPx(),
        center = center,
        style = Stroke(width = 2.dp.toPx()),
    )

    val coordPrefix = when {
        isOffsetLens -> "落点 "
        pickIntent == CanvasPickIntent.REPICK_ANCHOR -> "锚点 "
        else -> ""
    }
    val rawCoordinate = magnifier.displayCoordinate
        ?: "${magnifier.snapshotPoint.x}, ${magnifier.snapshotPoint.y}"
    val coordinateText = "$coordPrefix$rawCoordinate"
    val labelPaddingX = 8.dp.toPx()
    val labelPaddingY = 4.dp.toPx()
    val labelWidth = coordPaint.measureText(coordinateText) + labelPaddingX * 2f
    val fontMetrics = coordPaint.fontMetrics
    val labelHeight = (fontMetrics.descent - fontMetrics.ascent) + labelPaddingY * 2f
    val labelLeft = placement.centerX - labelWidth / 2f
    val labelTop = placement.bottom - labelHeight - 10.dp.toPx()
    val labelRadius = CornerRadius(labelHeight / 2f, labelHeight / 2f)
    drawRoundRect(
        color = Color(0xDB11141A),
        topLeft = Offset(labelLeft, labelTop),
        size = Size(labelWidth, labelHeight),
        cornerRadius = labelRadius,
    )
    drawRoundRect(
        color = Color(0x38FFFFFF),
        topLeft = Offset(labelLeft, labelTop),
        size = Size(labelWidth, labelHeight),
        cornerRadius = labelRadius,
        style = Stroke(width = 1.dp.toPx()),
    )
    val baseline = labelTop + labelHeight / 2f - (fontMetrics.ascent + fontMetrics.descent) / 2f
    drawContext.canvas.nativeCanvas.drawText(
        coordinateText,
        placement.centerX,
        baseline,
        coordPaint,
    )

    // 瞄准点因贴边被温和钳制在画布内时，在真实瞄准坐标补画一个小圆点，提示边缘像素位置。
    val stageTarget = Offset(magnifier.stageCenter.x, magnifier.stageCenter.y)
    if ((stageTarget - center).getDistance() > 2.dp.toPx()) {
        drawCircle(
            color = Color(0xCCFFFFFF),
            radius = 5.dp.toPx(),
            center = stageTarget,
            style = Stroke(width = 2.dp.toPx()),
        )
        drawCircle(
            color = ringAccentColor,
            radius = 2.5.dp.toPx(),
            center = stageTarget,
        )
    }

    // 相对拖拽虚拟触控点提示环：手指留在画布中央时仍可直观感知拖动来源。
    if (
        magnifier.finger.x in 0f..viewport.containerWidth &&
        magnifier.finger.y in 0f..viewport.containerHeight &&
        (magnifier.finger - center).getDistance() > 14.dp.toPx()
    ) {
        drawCircle(
            color = Color(0x88FFFFFF),
            radius = 6.dp.toPx(),
            center = magnifier.finger,
            style = Stroke(width = 1.5.dp.toPx()),
        )
        drawCircle(
            color = ringAccentColor.copy(alpha = 0.72f),
            radius = 2.2.dp.toPx(),
            center = magnifier.finger,
        )
    }
}

private fun DrawScope.drawMagnifiedNodeHighlight(
    node: NormalizedSnapshotNode,
    placement: MagnifierPlacement,
    fingerSnapshotX: Float,
    fingerSnapshotY: Float,
    zoomedScale: Float,
    color: Color,
    fill: Color,
    dashed: Boolean,
    strokeWidth: Float,
) {
    val left = minOf(node.attr.left, node.attr.right).toFloat()
    val right = maxOf(node.attr.left, node.attr.right).toFloat()
    val top = minOf(node.attr.top, node.attr.bottom).toFloat()
    val bottom = maxOf(node.attr.top, node.attr.bottom).toFloat()
    if (right <= left || bottom <= top) return
    val lensLeft = placement.centerX + (left - fingerSnapshotX) * zoomedScale
    val lensTop = placement.centerY + (top - fingerSnapshotY) * zoomedScale
    val lensWidth = (right - left) * zoomedScale
    val lensHeight = (bottom - top) * zoomedScale
    if (lensWidth <= 0f || lensHeight <= 0f) return
    val topLeft = Offset(lensLeft, lensTop)
    val size = Size(lensWidth, lensHeight)
    val cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
    drawRoundRect(
        color = fill,
        topLeft = topLeft,
        size = size,
        cornerRadius = cornerRadius,
    )
    drawRoundRect(
        color = color,
        topLeft = topLeft,
        size = size,
        cornerRadius = cornerRadius,
        style = Stroke(
            width = strokeWidth,
            pathEffect = if (dashed) {
                PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()), 0f)
            } else {
                null
            },
        ),
    )
}

@Composable
private fun ClickPositionFloatingCapsule(
    pickIntent: CanvasPickIntent,
    onSelectIntent: (CanvasPickIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val isRepickAnchor = pickIntent == CanvasPickIntent.REPICK_ANCHOR
    val isAdjustOffset = !isRepickAnchor && pickIntent != CanvasPickIntent.ADD_FEATURE
    Surface(
        shape = CircleShape,
        color = Color(0xEB0F172A),
        border = BorderStroke(1.dp, Color(0x5C94A3B8)),
        shadowElevation = 4.dp,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = if (isRepickAnchor) Color(0xFF2563EB) else Color.Transparent,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onSelectIntent(CanvasPickIntent.REPICK_ANCHOR) },
            ) {
                Text(
                    text = "◎ 改锚点",
                    color = if (isRepickAnchor) Color.White else Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
            Surface(
                shape = CircleShape,
                color = if (isAdjustOffset) OffsetRingColor else Color.Transparent,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onSelectIntent(CanvasPickIntent.ADJUST_OFFSET) },
            ) {
                Text(
                    text = "⊕ 定偏移点",
                    color = if (isAdjustOffset) Color.White else Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/**
 * 舞台左下角半透明胶囊图例（普通点击/滑动模式显示：`● 选点 / ● 命中 / ● 支持`；
 * 点击偏移模式由 [shouldShowStageLegend] 收起，避免与右下角悬浮胶囊重叠）。
 */
@Composable
private fun StageLegend(
    hitCount: Int,
    supportCount: Int,
    extraFeatureCount: Int,
    swipeDurationText: String?,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        StageLegendPill(
            label = "选点",
            color = Color(0xFF3B82F6),
            shape = tokens.chipShape,
        )
        StageLegendPill(
            label = if (hitCount > 0) "命中 $hitCount" else "命中",
            color = Color(0xFF22C55E),
            shape = tokens.chipShape,
        )
        StageLegendPill(
            label = if (supportCount > 0) "支持 $supportCount" else "支持",
            color = Color(0xFFF59E0B),
            shape = tokens.chipShape,
        )
        if (extraFeatureCount > 0) {
            StageLegendPill(
                label = "特征 $extraFeatureCount",
                color = Color(0xFFA78BFA),
                shape = tokens.chipShape,
            )
        }
        if (swipeDurationText != null) {
            StageLegendPill(
                label = "起点",
                color = SwipeStartColor,
                shape = tokens.chipShape,
            )
            StageLegendPill(
                label = "终点 $swipeDurationText ms",
                color = SwipeEndColor,
                shape = tokens.chipShape,
            )
        }
    }
}

@Composable
private fun StageLegendPill(
    label: String,
    color: Color,
    shape: androidx.compose.ui.graphics.Shape,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = shape,
        color = Color(0xC8111418),
        border = BorderStroke(1.dp, Color(0x29FFFFFF)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Text(
                text = label,
                color = Color(0xFFF1F5F9),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
            )
        }
    }
}
