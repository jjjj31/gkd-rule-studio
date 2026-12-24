package com.gkdrulebuilder.android.nativeui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

const val MIN_REDACT_SIZE_PX = 4f

data class RedactRect(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

data class RedactPoint(
    val x: Float,
    val y: Float,
)

data class RedactPixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

data class RedactHistoryState(
    val rects: List<RedactRect> = emptyList(),
    val past: List<List<RedactRect>> = emptyList(),
)

fun normalizeRedactRect(
    startX: Float,
    startY: Float,
    endX: Float,
    endY: Float,
): RedactRect = RedactRect(
    x = minOf(startX, endX),
    y = minOf(startY, endY),
    width = abs(endX - startX),
    height = abs(endY - startY),
)

fun filterRedactRect(
    rect: RedactRect,
    minSize: Float = MIN_REDACT_SIZE_PX,
): RedactRect? = if (rect.width < minSize || rect.height < minSize) null else rect

fun fitRedactImageBounds(
    canvasWidth: Float,
    canvasHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
): RedactRect? {
    if (canvasWidth <= 0f || canvasHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
        return null
    }
    val scale = minOf(canvasWidth / imageWidth, canvasHeight / imageHeight)
    val width = imageWidth * scale
    val height = imageHeight * scale
    return RedactRect(
        x = (canvasWidth - width) / 2f,
        y = (canvasHeight - height) / 2f,
        width = width,
        height = height,
    )
}

fun canvasPointToImagePoint(
    canvasX: Float,
    canvasY: Float,
    canvasWidth: Float,
    canvasHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
): RedactPoint? {
    val bounds = fitRedactImageBounds(canvasWidth, canvasHeight, imageWidth, imageHeight) ?: return null
    if (bounds.width <= 0f || bounds.height <= 0f) return null
    val x = ((canvasX - bounds.x) * imageWidth / bounds.width).coerceIn(0f, imageWidth)
    val y = ((canvasY - bounds.y) * imageHeight / bounds.height).coerceIn(0f, imageHeight)
    return RedactPoint(x = x, y = y)
}

fun imageRectToCanvasRect(
    rect: RedactRect,
    canvasWidth: Float,
    canvasHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
): RedactRect? {
    val bounds = fitRedactImageBounds(canvasWidth, canvasHeight, imageWidth, imageHeight) ?: return null
    if (imageWidth <= 0f || imageHeight <= 0f) return null
    val scaleX = bounds.width / imageWidth
    val scaleY = bounds.height / imageHeight
    val left = (bounds.x + rect.x * scaleX).coerceIn(bounds.x, bounds.x + bounds.width)
    val top = (bounds.y + rect.y * scaleY).coerceIn(bounds.y, bounds.y + bounds.height)
    val right = (bounds.x + (rect.x + rect.width) * scaleX)
        .coerceIn(bounds.x, bounds.x + bounds.width)
    val bottom = (bounds.y + (rect.y + rect.height) * scaleY)
        .coerceIn(bounds.y, bounds.y + bounds.height)
    return RedactRect(
        x = left,
        y = top,
        width = (right - left).coerceAtLeast(0f),
        height = (bottom - top).coerceAtLeast(0f),
    )
}

fun redactRectToPixelBounds(
    rect: RedactRect,
    imageWidth: Int,
    imageHeight: Int,
): RedactPixelRect? {
    if (imageWidth <= 0 || imageHeight <= 0) return null
    val left = floor(rect.x).toInt().coerceIn(0, imageWidth)
    val top = floor(rect.y).toInt().coerceIn(0, imageHeight)
    val right = ceil(rect.x + rect.width).toInt().coerceIn(0, imageWidth)
    val bottom = ceil(rect.y + rect.height).toInt().coerceIn(0, imageHeight)
    if (right <= left || bottom <= top) return null
    return RedactPixelRect(left = left, top = top, right = right, bottom = bottom)
}

fun RedactHistoryState.commit(rect: RedactRect): RedactHistoryState =
    copy(rects = rects + rect, past = past + listOf(rects))

fun RedactHistoryState.undo(): RedactHistoryState {
    val previous = past.lastOrNull() ?: return this
    return RedactHistoryState(rects = previous, past = past.dropLast(1))
}

fun resetRedactHistory(): RedactHistoryState = RedactHistoryState()

@Composable
fun ScreenshotRedactSheet(
    controller: StudioAppController,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val snapshotId = controller.redactSnapshotId ?: return
    val bundle = controller.redactBundle
    val isLoading = controller.isLoadingRedact
    val scope = rememberCoroutineScope()

    val historyState = remember(snapshotId) { mutableStateOf(RedactHistoryState()) }
    val draftState = remember(snapshotId) { mutableStateOf<RedactRect?>(null) }
    val statusMessageState = remember(snapshotId) { mutableStateOf<String?>(null) }
    val canvasSizeState = remember(snapshotId) { mutableStateOf(IntSize.Zero) }
    val exportingState = remember(snapshotId) { mutableStateOf(false) }

    val bitmap = remember(bundle) {
        bundle?.screenshotBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        }
    }
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    val canUndo = historyState.value.rects.isNotEmpty()
    val canExport = bitmap != null && canUndo && !exportingState.value

    fun exportRedacted() {
        val sourceBitmap = bitmap ?: return
        val rects = historyState.value.rects
        if (rects.isEmpty() || exportingState.value) return
        exportingState.value = true
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.Default) {
                    renderRedactedPng(sourceBitmap, rects)
                }
                if (bytes != null) {
                    controller.exportRedactedPngToDownloads(snapshotId, bytes)
                } else {
                    controller.showMessage("导出失败：无法生成 PNG", StudioMessageTone.ERROR)
                }
            } finally {
                exportingState.value = false
            }
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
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
                    contentDescription = "关闭截图编辑",
                    onClick = { controller.closeRedactSnapshot() },
                    size = 38.dp,
                    iconSize = 18.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = "编辑截图",
                        color = tokens.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = tokens.fontFamily,
                    )
                    Text(
                        text = "仅本地导出，不会修改 GKD 内的快照",
                        color = tokens.muted,
                        fontSize = 11.5.sp,
                        fontFamily = tokens.fontFamily,
                    )
                }
                if (imageBitmap != null) {
                    GkdStatusPill(
                        text = "已打码 ${historyState.value.rects.size} 块",
                        tone = if (canUndo) GkdPillTone.PRIMARY else GkdPillTone.NEUTRAL,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(tokens.cardShape)
                    .background(tokens.stageBg)
                    .border(1.dp, tokens.stageBorder, tokens.cardShape)
                    .onSizeChanged { canvasSizeState.value = it },
            ) {
                if (imageBitmap != null) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(snapshotId, imageBitmap) {
                                awaitEachGesture {
                                    val canvasSize = canvasSizeState.value
                                    if (canvasSize.width <= 0 || canvasSize.height <= 0) {
                                        return@awaitEachGesture
                                    }
                                    val canvasWidth = canvasSize.width.toFloat()
                                    val canvasHeight = canvasSize.height.toFloat()
                                    val imageWidth = imageBitmap.width.toFloat()
                                    val imageHeight = imageBitmap.height.toFloat()
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val start = canvasPointToImagePoint(
                                        down.position.x,
                                        down.position.y,
                                        canvasWidth,
                                        canvasHeight,
                                        imageWidth,
                                        imageHeight,
                                    ) ?: return@awaitEachGesture
                                    down.consume()
                                    statusMessageState.value = null
                                    var last = start
                                    var completed = false
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            val point = canvasPointToImagePoint(
                                                change.position.x,
                                                change.position.y,
                                                canvasWidth,
                                                canvasHeight,
                                                imageWidth,
                                                imageHeight,
                                            ) ?: last
                                            last = point
                                            draftState.value = normalizeRedactRect(
                                                startX = start.x,
                                                startY = start.y,
                                                endX = point.x,
                                                endY = point.y,
                                            )
                                            change.consume()
                                            if (!change.pressed) {
                                                completed = true
                                                break
                                            }
                                        }
                                    } finally {
                                        draftState.value = null
                                        val candidate = normalizeRedactRect(
                                            startX = start.x,
                                            startY = start.y,
                                            endX = last.x,
                                            endY = last.y,
                                        )
                                        val accepted = filterRedactRect(candidate)
                                        if (accepted != null) {
                                            historyState.value = historyState.value.commit(accepted)
                                        } else if (completed) {
                                            statusMessageState.value = "框选区域太小，已忽略"
                                        }
                                    }
                                }
                            },
                    ) {
                        val imageWidth = imageBitmap.width.toFloat()
                        val imageHeight = imageBitmap.height.toFloat()
                        val bounds = fitRedactImageBounds(
                            canvasWidth = size.width,
                            canvasHeight = size.height,
                            imageWidth = imageWidth,
                            imageHeight = imageHeight,
                        ) ?: return@Canvas
                        drawImage(
                            image = imageBitmap,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(imageBitmap.width, imageBitmap.height),
                            dstOffset = IntOffset(
                                bounds.x.roundToInt(),
                                bounds.y.roundToInt(),
                            ),
                            dstSize = IntSize(
                                bounds.width.roundToInt().coerceAtLeast(1),
                                bounds.height.roundToInt().coerceAtLeast(1),
                            ),
                            filterQuality = FilterQuality.Medium,
                        )
                        historyState.value.rects.forEach { rect ->
                            val mapped = imageRectToCanvasRect(
                                rect = rect,
                                canvasWidth = size.width,
                                canvasHeight = size.height,
                                imageWidth = imageWidth,
                                imageHeight = imageHeight,
                            ) ?: return@forEach
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset(mapped.x, mapped.y),
                                size = Size(mapped.width, mapped.height),
                            )
                        }
                        draftState.value?.let { draft ->
                            val mapped = imageRectToCanvasRect(
                                rect = draft,
                                canvasWidth = size.width,
                                canvasHeight = size.height,
                                imageWidth = imageWidth,
                                imageHeight = imageHeight,
                            )
                            if (mapped != null) {
                                drawRect(
                                    color = Color.Black.copy(alpha = 0.55f),
                                    topLeft = Offset(mapped.x, mapped.y),
                                    size = Size(mapped.width, mapped.height),
                                )
                            }
                        }
                    }
                } else if (isLoading) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(color = Color(0xFF9EC5FF))
                        Text(
                            text = "截图加载中…",
                            color = Color(0xFFCBD5E1),
                            fontSize = 13.sp,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                } else {
                    Text(
                        text = "截图加载失败，无法打码",
                        color = Color(0xFFFFB4AB),
                        fontSize = 13.sp,
                        fontFamily = tokens.fontFamily,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }

            Surface(
                shape = tokens.cardShape,
                color = tokens.surface,
                border = BorderStroke(1.dp, tokens.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val statusMessage = statusMessageState.value
                    if (statusMessage != null) {
                        Surface(
                            shape = tokens.controlShape,
                            color = tokens.dangerSoft,
                            contentColor = tokens.danger,
                            border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = GkdLucideIcons.AlertTriangle,
                                    contentDescription = null,
                                    tint = tokens.danger,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = statusMessage,
                                    color = tokens.danger,
                                    fontSize = 12.sp,
                                    fontFamily = tokens.fontFamily,
                                    modifier = Modifier.weight(1f),
                                )
                                GkdCircleIconButton(
                                    icon = GkdLucideIcons.X,
                                    contentDescription = "关闭提示",
                                    onClick = { statusMessageState.value = null },
                                    size = 28.dp,
                                    iconSize = 13.dp,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "在截图上拖拽框选敏感区域，松手后填充黑色。已打码 " +
                                "${historyState.value.rects.size} 块。",
                            color = tokens.muted,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GkdCircleIconButton(
                            icon = GkdLucideIcons.Undo2,
                            contentDescription = "撤销上一步打码",
                            onClick = { historyState.value = historyState.value.undo() },
                            enabled = canUndo,
                            highlighted = canUndo,
                            size = 44.dp,
                            iconSize = 18.dp,
                        )
                        GkdCircleIconButton(
                            icon = GkdLucideIcons.RotateCcw,
                            contentDescription = "重置全部打码",
                            onClick = {
                                historyState.value = resetRedactHistory()
                                draftState.value = null
                                statusMessageState.value = null
                            },
                            enabled = canUndo,
                            size = 44.dp,
                            iconSize = 18.dp,
                        )
                        Spacer(Modifier.width(2.dp))
                        GkdPrimaryButton(
                            text = if (exportingState.value) "导出中…" else "导出打码 PNG",
                            onClick = { exportRedacted() },
                            icon = if (exportingState.value) GkdLucideIcons.Loader2 else GkdLucideIcons.Download,
                            enabled = canExport,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

private fun renderRedactedPng(
    source: Bitmap,
    rects: List<RedactRect>,
): ByteArray? {
    val width = source.width
    val height = source.height
    if (width <= 0 || height <= 0) return null
    return try {
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = AndroidCanvas(output)
            canvas.drawBitmap(source, 0f, 0f, null)
            val paint = Paint().apply {
                color = android.graphics.Color.BLACK
                style = Paint.Style.FILL
            }
            rects.forEach { rect ->
                val pixels = redactRectToPixelBounds(rect, width, height)
                if (pixels != null) {
                    canvas.drawRect(
                        pixels.left.toFloat(),
                        pixels.top.toFloat(),
                        pixels.right.toFloat(),
                        pixels.bottom.toFloat(),
                        paint,
                    )
                }
            }
            val out = ByteArrayOutputStream()
            val compressed = output.compress(Bitmap.CompressFormat.PNG, 100, out)
            if (compressed) out.toByteArray() else null
        } finally {
            output.recycle()
        }
    } catch (_: Throwable) {
        null
    }
}
