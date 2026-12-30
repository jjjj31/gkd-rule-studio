package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.core.NodePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasCoordinateMathTest {

    private val epsilon = 0.001f
    private val portraitViewport = computeCanvasViewportMetrics(
        containerWidth = 360f,
        containerHeight = 640f,
        snapshotWidth = 1080,
        snapshotHeight = 2400,
    )
    private val landscapeViewport = computeCanvasViewportMetrics(
        containerWidth = 640f,
        containerHeight = 360f,
        snapshotWidth = 2400,
        snapshotHeight = 1080,
    )

    @Test
    fun portraitFitCentersImageHorizontally() {
        assertFloatEquals(360f, portraitViewport.containerWidth)
        assertFloatEquals(640f, portraitViewport.containerHeight)
        assertFloatEquals(36f, portraitViewport.imageLeft)
        assertFloatEquals(0f, portraitViewport.imageTop)
        assertFloatEquals(288f, portraitViewport.imageWidth)
        assertFloatEquals(640f, portraitViewport.imageHeight)
        assertFloatEquals(288f / 1080f, portraitViewport.scale)
    }

    @Test
    fun landscapeFitCentersImageVertically() {
        assertFloatEquals(0f, landscapeViewport.imageLeft)
        assertFloatEquals(36f, landscapeViewport.imageTop)
        assertFloatEquals(640f, landscapeViewport.imageWidth)
        assertFloatEquals(288f, landscapeViewport.imageHeight)
        assertFloatEquals(640f / 2400f, landscapeViewport.scale)
    }

    @Test
    fun zeroOrInvalidDimensionsFallBackToEmptyViewport() {
        val zeroContainer = computeCanvasViewportMetrics(0f, 640f, 1080, 2400)
        assertEquals(0f, zeroContainer.imageWidth, epsilon)
        assertEquals(0f, zeroContainer.imageHeight, epsilon)
        assertEquals(0f, zeroContainer.scale, epsilon)

        val zeroSnapshot = computeCanvasViewportMetrics(360f, 640f, 0, 2400)
        assertEquals(0f, zeroSnapshot.imageWidth, epsilon)
        assertEquals(0f, zeroSnapshot.imageHeight, epsilon)
        assertEquals(0f, zeroSnapshot.scale, epsilon)

        val invalidContainer = computeCanvasViewportMetrics(Float.NaN, -10f, 1080, 2400)
        assertEquals(0f, invalidContainer.containerWidth, epsilon)
        assertEquals(0f, invalidContainer.containerHeight, epsilon)
        assertEquals(0f, invalidContainer.scale, epsilon)

        assertEquals(NodePoint(0, 0), screenToSnapshotPoint(100f, 100f, zeroSnapshot, 1080, 2400))
        assertEquals(NodePoint(0, 0), screenToSnapshotPoint(100f, 100f, portraitViewport, 0, 0))
    }

    @Test
    fun screenToSnapshotPointMapsImageCenterAndCorner() {
        val center = screenToSnapshotPoint(180f, 320f, portraitViewport, 1080, 2400)
        assertEquals(NodePoint(540, 1200), center)

        val topLeft = screenToSnapshotPoint(36f, 0f, portraitViewport, 1080, 2400)
        assertEquals(NodePoint(0, 0), topLeft)

        val landscapeCenter = screenToSnapshotPoint(320f, 180f, landscapeViewport, 2400, 1080)
        assertEquals(NodePoint(1200, 540), landscapeCenter)
    }

    @Test
    fun screenToSnapshotPointClampsLetterboxAndOutsideCoordinates() {
        assertEquals(
            NodePoint(0, 0),
            screenToSnapshotPoint(-100f, -50f, portraitViewport, 1080, 2400),
        )
        assertEquals(
            NodePoint(0, 1200),
            screenToSnapshotPoint(10f, 320f, portraitViewport, 1080, 2400),
        )
        assertEquals(
            NodePoint(1079, 1200),
            screenToSnapshotPoint(350f, 320f, portraitViewport, 1080, 2400),
        )
    }

    @Test
    fun screenToSnapshotPointClampsRightAndBottomEdgeToLastPixel() {
        val rightBottom = screenToSnapshotPoint(324f, 640f, portraitViewport, 1080, 2400)
        assertEquals(NodePoint(1079, 2399), rightBottom)

        val farOutside = screenToSnapshotPoint(9999f, 9999f, portraitViewport, 1080, 2400)
        assertEquals(NodePoint(1079, 2399), farOutside)
    }

    @Test
    fun snapshotRectMapsIntoLetterboxedImage() {
        val nodeRect = snapshotRectToScreenRect(270f, 600f, 810f, 1800f, portraitViewport)
        assertFloatEquals(108f, nodeRect.left)
        assertFloatEquals(160f, nodeRect.top)
        assertFloatEquals(252f, nodeRect.right)
        assertFloatEquals(480f, nodeRect.bottom)
        assertFloatEquals(144f, nodeRect.width)
        assertFloatEquals(320f, nodeRect.height)

        val fullRect = snapshotRectToScreenRect(0, 0, 1080, 2400, portraitViewport)
        assertFloatEquals(36f, fullRect.left)
        assertFloatEquals(0f, fullRect.top)
        assertFloatEquals(324f, fullRect.right)
        assertFloatEquals(640f, fullRect.bottom)
    }

    @Test
    fun snapshotRectNormalizesReversedBounds() {
        val normal = snapshotRectToScreenRect(270f, 600f, 810f, 1800f, portraitViewport)
        val reversed = snapshotRectToScreenRect(810f, 1800f, 270f, 600f, portraitViewport)
        assertEquals(normal, reversed)
        assertTrue(reversed.width > 0f)
        assertTrue(reversed.height > 0f)
    }

    @Test
    fun magnifierDefaultsAboveFingerWhenSpaceAllows() {
        val placement = computeMagnifierPlacement(
            fingerX = 180f,
            fingerY = 400f,
            canvasWidth = 360f,
            canvasHeight = 640f,
            lensSizePx = 132f,
        )
        assertEquals(MagnifierAnchor.ABOVE, placement.anchor)
        assertFloatEquals(114f, placement.left)
        assertFloatEquals(400f - 132f * 0.18f - 132f, placement.top)
        assertTrue(placement.bottom <= 400f)
        assertInsideCanvas(placement, 360f, 640f)
    }

    @Test
    fun magnifierMovesBelowFingerNearTopEdge() {
        val placement = computeMagnifierPlacement(
            fingerX = 180f,
            fingerY = 40f,
            canvasWidth = 360f,
            canvasHeight = 640f,
            lensSizePx = 132f,
        )
        assertEquals(MagnifierAnchor.BELOW, placement.anchor)
        assertTrue(placement.top >= 0f)
        assertTrue(placement.centerY > 40f)
        assertInsideCanvas(placement, 360f, 640f)
    }

    @Test
    fun magnifierStaysInsideCanvasNearCorners() {
        val topRight = computeMagnifierPlacement(
            fingerX = 350f,
            fingerY = 10f,
            canvasWidth = 360f,
            canvasHeight = 640f,
            lensSizePx = 132f,
        )
        assertInsideCanvas(topRight, 360f, 640f)
        assertFloatEquals(228f, topRight.left)
        assertEquals(MagnifierAnchor.BELOW, topRight.anchor)

        val bottomLeft = computeMagnifierPlacement(
            fingerX = 5f,
            fingerY = 635f,
            canvasWidth = 360f,
            canvasHeight = 640f,
            lensSizePx = 132f,
        )
        assertInsideCanvas(bottomLeft, 360f, 640f)
        assertFloatEquals(0f, bottomLeft.left)
        assertEquals(MagnifierAnchor.ABOVE, bottomLeft.anchor)
    }

    @Test
    fun magnifierUsesSidePlacementWhenNeitherAboveNorBelowFits() {
        val sideRight = computeMagnifierPlacement(
            fingerX = 200f,
            fingerY = 110f,
            canvasWidth = 400f,
            canvasHeight = 220f,
            lensSizePx = 132f,
        )
        assertEquals(MagnifierAnchor.SIDE_RIGHT, sideRight.anchor)
        assertInsideCanvas(sideRight, 400f, 220f)
        assertTrue(sideRight.centerX > 200f)

        val sideLeft = computeMagnifierPlacement(
            fingerX = 200f,
            fingerY = 110f,
            canvasWidth = 260f,
            canvasHeight = 220f,
            lensSizePx = 132f,
        )
        assertEquals(MagnifierAnchor.SIDE_LEFT, sideLeft.anchor)
        assertInsideCanvas(sideLeft, 260f, 220f)
        assertTrue(sideLeft.centerX < 200f)
    }

    @Test
    fun magnifierClampsSizeOnTinyCanvas() {
        val placement = computeMagnifierPlacement(
            fingerX = 40f,
            fingerY = 30f,
            canvasWidth = 80f,
            canvasHeight = 60f,
            lensSizePx = 132f,
        )
        assertEquals(60f, placement.size, epsilon)
        assertInsideCanvas(placement, 80f, 60f)
        assertEquals(MagnifierAnchor.SIDE_RIGHT, placement.anchor)
    }

    @Test
    fun magnifierNeverLeavesCanvasAcrossFingerPositions() {
        val canvases = listOf(
            320f to 480f,
            640f to 360f,
            200f to 200f,
            360f to 640f,
        )
        for ((canvasWidth, canvasHeight) in canvases) {
            var fingerY = -40f
            while (fingerY <= canvasHeight + 40f) {
                var fingerX = -40f
                while (fingerX <= canvasWidth + 40f) {
                    val placement = computeMagnifierPlacement(
                        fingerX = fingerX,
                        fingerY = fingerY,
                        canvasWidth = canvasWidth,
                        canvasHeight = canvasHeight,
                        lensSizePx = 132f,
                    )
                    assertTrue(
                        "size must be positive for ${canvasWidth}x$canvasHeight",
                        placement.size > 0f,
                    )
                    assertInsideCanvas(placement, canvasWidth, canvasHeight)
                    fingerX += 40f
                }
                fingerY += 40f
            }
        }
    }

    private fun assertInsideCanvas(
        placement: MagnifierPlacement,
        canvasWidth: Float,
        canvasHeight: Float,
    ) {
        assertTrue("left=${placement.left} should be >= 0", placement.left >= -epsilon)
        assertTrue("top=${placement.top} should be >= 0", placement.top >= -epsilon)
        assertTrue(
            "right=${placement.right} should be <= $canvasWidth",
            placement.right <= canvasWidth + epsilon,
        )
        assertTrue(
            "bottom=${placement.bottom} should be <= $canvasHeight",
            placement.bottom <= canvasHeight + epsilon,
        )
    }

    private fun assertFloatEquals(expected: Float, actual: Float) {
        assertEquals(expected.toDouble(), actual.toDouble(), epsilon.toDouble())
    }

    @Test
    fun magnifierModeAndGestureIsolationSeparateOffsetFromAnchorRepick() {
        assertEquals(
            MagnifierVisualMode.OFFSET_RED,
            resolveMagnifierVisualMode(
                isClickPositionMode = true,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.ADJUST_OFFSET,
            ),
        )
        assertTrue(
            shouldAdjustOffsetOnCanvasGesture(
                isClickPositionMode = true,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.ADJUST_OFFSET,
            ),
        )

        assertEquals(
            MagnifierVisualMode.ANCHOR_BLUE,
            resolveMagnifierVisualMode(
                isClickPositionMode = true,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.REPICK_ANCHOR,
            ),
        )
        assertEquals(
            false,
            shouldAdjustOffsetOnCanvasGesture(
                isClickPositionMode = true,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.REPICK_ANCHOR,
            ),
        )

        assertEquals(
            MagnifierVisualMode.ANCHOR_BLUE,
            resolveMagnifierVisualMode(
                isClickPositionMode = true,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.ADD_FEATURE,
            ),
        )
        assertEquals(
            false,
            shouldAdjustOffsetOnCanvasGesture(
                isClickPositionMode = true,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.ADD_FEATURE,
            ),
        )

        assertEquals(
            MagnifierVisualMode.ANCHOR_BLUE,
            resolveMagnifierVisualMode(
                isClickPositionMode = false,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.NORMAL,
            ),
        )
        assertEquals(
            false,
            shouldAdjustOffsetOnCanvasGesture(
                isClickPositionMode = false,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.NORMAL,
            ),
        )
    }

    @Test
    fun offsetConnectorGeometryMapsInBoundsOutsideNodeAndOutOfBoundsTarget() {
        val anchorBounds = NodeBounds(left = 150f, top = 770f, right = 930f, bottom = 1620f)
        val inBoundsOutsideNode = computeOffsetConnectorGeometry(
            anchorBounds = anchorBounds,
            targetPixel = com.gkdrulebuilder.android.domain.rules.PositionPixelPoint(966.0, 716.0),
            snapshotWidth = 1080,
            snapshotHeight = 2400,
            viewport = portraitViewport,
        )
        assertEquals(false, inBoundsOutsideNode.isOutOfBounds)
        assertFloatEquals(
            portraitViewport.imageLeft + 540f * portraitViewport.scale,
            inBoundsOutsideNode.anchorCenter.x,
        )
        assertFloatEquals(
            portraitViewport.imageLeft + 966f * portraitViewport.scale,
            inBoundsOutsideNode.targetPoint.x,
        )
        assertEquals(inBoundsOutsideNode.targetPoint, inBoundsOutsideNode.clampedTargetPoint)

        val outOfBounds = computeOffsetConnectorGeometry(
            anchorBounds = anchorBounds,
            targetPixel = com.gkdrulebuilder.android.domain.rules.PositionPixelPoint(1300.0, -40.0),
            snapshotWidth = 1080,
            snapshotHeight = 2400,
            viewport = portraitViewport,
        )
        assertTrue(outOfBounds.isOutOfBounds)
        assertFloatEquals(
            portraitViewport.imageLeft + 1080f * portraitViewport.scale,
            outOfBounds.clampedTargetPoint.x,
        )
        assertFloatEquals(
            portraitViewport.imageTop,
            outOfBounds.clampedTargetPoint.y,
        )
    }

    @Test
    fun clampPixelToSnapshotBoundsClampsToPhysicalScreenRange() {
        val clampedLow = clampPixelToSnapshotBounds(-5.0, -10.0, 1080, 2400)
        assertEquals(0.0, clampedLow.x, 0.001)
        assertEquals(0.0, clampedLow.y, 0.001)

        val clampedHigh = clampPixelToSnapshotBounds(1200.0, 2500.0, 1080, 2400)
        assertEquals(1080.0, clampedHigh.x, 0.001)
        assertEquals(2400.0, clampedHigh.y, 0.001)
    }

    @Test
    fun canvasStageHeightClampsToWebViewParityRange() {
        // 典型 880dp 逻辑屏高 -> 58% ≈ 510.4dp
        assertFloatEquals(880f * 0.58f, computeCanvasStageHeightDp(880f))
        // 矮屏/分屏 -> 强保底 390dp
        assertFloatEquals(MIN_CANVAS_STAGE_HEIGHT_DP, computeCanvasStageHeightDp(600f))
        assertFloatEquals(MIN_CANVAS_STAGE_HEIGHT_DP, computeCanvasStageHeightDp(0f))
        assertFloatEquals(MIN_CANVAS_STAGE_HEIGHT_DP, computeCanvasStageHeightDp(Float.NaN))
        // 超高屏/平板 -> 上限钳制 640dp
        assertFloatEquals(MAX_CANVAS_STAGE_HEIGHT_DP, computeCanvasStageHeightDp(1400f))
    }

    @Test
    fun offsetModeHidesTopHintAndBottomLeftLegendToPreventOverlap() {
        // 偏移模式下收起左下角图例与顶部大黑提示框
        assertEquals(false, shouldShowStageLegend(isOffsetOverlay = true))
        assertEquals(true, shouldShowStageLegend(isOffsetOverlay = false))

        assertEquals(
            false,
            shouldShowCanvasTopHint(
                isClickPositionMode = true,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.ADJUST_OFFSET,
            ),
        )
        assertEquals(
            false,
            shouldShowCanvasTopHint(
                isClickPositionMode = true,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.REPICK_ANCHOR,
            ),
        )
        assertEquals(
            false,
            shouldShowCanvasTopHint(
                isClickPositionMode = true,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.NORMAL,
            ),
        )
        assertEquals(
            false,
            shouldShowCanvasTopHint(
                isClickPositionMode = false,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.NORMAL,
            ),
        )
        assertEquals(
            false,
            shouldShowCanvasTopHint(
                isClickPositionMode = false,
                pickIntent = com.gkdrulebuilder.android.nativeui.CanvasPickIntent.ADD_FEATURE,
            ),
        )
    }

    @Test
    fun chooseDragStartLocalPointFollowsVisibleSavedFallbackPrecedence() {
        val visible = DragLocalPoint(localX = 40f, localY = 50f)
        val saved = DragLocalPoint(localX = 120f, localY = 180f)
        val fallback = DragLocalPoint(localX = 144f, localY = 320f)

        assertEquals(
            visible,
            chooseDragStartLocalPoint(
                visibleLocal = visible,
                savedLocal = saved,
                fallbackLocal = fallback,
            ),
        )
        assertEquals(
            saved,
            chooseDragStartLocalPoint(
                visibleLocal = null,
                savedLocal = saved,
                fallbackLocal = fallback,
            ),
        )
        assertEquals(
            fallback,
            chooseDragStartLocalPoint(
                visibleLocal = null,
                savedLocal = null,
                fallbackLocal = fallback,
            ),
        )
    }

    @Test
    fun relativeDragReachesAllFourExtremeCornersFromCanvasCenterWithoutTouchingEdges() {
        val w = portraitViewport.imageWidth
        val h = portraitViewport.imageHeight
        val snapshotW = 1080
        val snapshotH = 2400

        // 第 1 指：从画布中央起手，向左上方只拖半幅距离即可推到 (0, 0)
        val start = DragLocalPoint(localX = w / 2f, localY = h / 2f)
        val topLeft = computeRelativeDragLocalPoint(
            startLocal = start,
            startPointerX = 180f,
            startPointerY = 320f,
            currentPointerX = 180f - w / 2f,
            currentPointerY = 320f - h / 2f,
            imageWidth = w,
            imageHeight = h,
        )
        assertFloatEquals(0f, topLeft.localX)
        assertFloatEquals(0f, topLeft.localY)
        val topLeftStage = computeMagnifierStageCenter(portraitViewport, topLeft)
        assertEquals(
            NodePoint(0, 0),
            screenToSnapshotPoint(topLeftStage.x, topLeftStage.y, portraitViewport, snapshotW, snapshotH),
        )

        // 右上角 (w-1, 0)
        val topRight = computeRelativeDragLocalPoint(
            startLocal = start,
            startPointerX = 180f,
            startPointerY = 320f,
            currentPointerX = 180f + w / 2f,
            currentPointerY = 320f - h / 2f,
            imageWidth = w,
            imageHeight = h,
        )
        assertFloatEquals(w, topRight.localX)
        assertFloatEquals(0f, topRight.localY)
        val topRightStage = computeMagnifierStageCenter(portraitViewport, topRight)
        assertEquals(
            NodePoint(snapshotW - 1, 0),
            screenToSnapshotPoint(topRightStage.x, topRightStage.y, portraitViewport, snapshotW, snapshotH),
        )

        // 左下角 (0, h-1)
        val bottomLeft = computeRelativeDragLocalPoint(
            startLocal = start,
            startPointerX = 180f,
            startPointerY = 320f,
            currentPointerX = 180f - w / 2f,
            currentPointerY = 320f + h / 2f,
            imageWidth = w,
            imageHeight = h,
        )
        assertFloatEquals(0f, bottomLeft.localX)
        assertFloatEquals(h, bottomLeft.localY)
        val bottomLeftStage = computeMagnifierStageCenter(portraitViewport, bottomLeft)
        assertEquals(
            NodePoint(0, snapshotH - 1),
            screenToSnapshotPoint(bottomLeftStage.x, bottomLeftStage.y, portraitViewport, snapshotW, snapshotH),
        )

        // 右下角 (w-1, h-1)
        val bottomRight = computeRelativeDragLocalPoint(
            startLocal = start,
            startPointerX = 180f,
            startPointerY = 320f,
            currentPointerX = 180f + w / 2f,
            currentPointerY = 320f + h / 2f,
            imageWidth = w,
            imageHeight = h,
        )
        assertFloatEquals(w, bottomRight.localX)
        assertFloatEquals(h, bottomRight.localY)
        val bottomRightStage = computeMagnifierStageCenter(portraitViewport, bottomRight)
        assertEquals(
            NodePoint(snapshotW - 1, snapshotH - 1),
            screenToSnapshotPoint(bottomRightStage.x, bottomRightStage.y, portraitViewport, snapshotW, snapshotH),
        )
    }

    @Test
    fun relativeDragRelaysAcrossTwoCentralTouchesUsingSavedLocalPoint() {
        val w = portraitViewport.imageWidth
        val h = portraitViewport.imageHeight
        val initial = DragLocalPoint(localX = w / 2f, localY = h / 2f)

        // 第一指从画布中央向右小幅移动 80px，松手记住 savedLocal
        val savedAfterFirst = computeRelativeDragLocalPoint(
            startLocal = initial,
            startPointerX = 180f,
            startPointerY = 320f,
            currentPointerX = 260f,
            currentPointerY = 200f,
            imageWidth = w,
            imageHeight = h,
        )
        assertFloatEquals(w / 2f + 80f, savedAfterFirst.localX)
        assertFloatEquals(h / 2f - 120f, savedAfterFirst.localY)

        // 第二指再次在画布中央起手（不跳回手指位置！），继续向右上推到极端角落
        val relayStart = chooseDragStartLocalPoint(
            visibleLocal = null,
            savedLocal = savedAfterFirst,
            fallbackLocal = initial,
        )
        assertEquals(savedAfterFirst, relayStart)

        val afterSecond = computeRelativeDragLocalPoint(
            startLocal = relayStart,
            startPointerX = 180f,
            startPointerY = 320f,
            currentPointerX = 250f,
            currentPointerY = 110f,
            imageWidth = w,
            imageHeight = h,
        )
        assertFloatEquals(w, afterSecond.localX)
        assertFloatEquals(0f, afterSecond.localY)
        val stageCenter = computeMagnifierStageCenter(portraitViewport, afterSecond)
        assertEquals(
            NodePoint(1079, 0),
            screenToSnapshotPoint(stageCenter.x, stageCenter.y, portraitViewport, 1080, 2400),
        )
    }

    @Test
    fun relativeDragClampsBeyondEdgesWithoutBouncingBackOrJumping() {
        val w = portraitViewport.imageWidth
        val h = portraitViewport.imageHeight
        val nearEdge = DragLocalPoint(localX = w - 10f, localY = 12f)

        // 持续大幅拖出右上边界时稳稳钳制在 (w, 0)，绝不回弹或跳变
        val firstPush = computeRelativeDragLocalPoint(
            startLocal = nearEdge,
            startPointerX = 180f,
            startPointerY = 320f,
            currentPointerX = 500f,
            currentPointerY = -200f,
            imageWidth = w,
            imageHeight = h,
        )
        val furtherPush = computeRelativeDragLocalPoint(
            startLocal = nearEdge,
            startPointerX = 180f,
            startPointerY = 320f,
            currentPointerX = 9999f,
            currentPointerY = -9999f,
            imageWidth = w,
            imageHeight = h,
        )
        assertEquals(DragLocalPoint(w, 0f), firstPush)
        assertEquals(firstPush, furtherPush)

        // 负边界同样稳稳钳制到 (0, h)
        val bottomLeftPush = computeRelativeDragLocalPoint(
            startLocal = nearEdge,
            startPointerX = 180f,
            startPointerY = 320f,
            currentPointerX = -9999f,
            currentPointerY = 9999f,
            imageWidth = w,
            imageHeight = h,
        )
        assertEquals(DragLocalPoint(0f, h), bottomLeftPush)
    }

    @Test
    fun centeredMagnifierPlacementTracksStageCenterAndClampsGentlyWithoutFlipping() {
        val inside = computeCenteredMagnifierPlacement(
            stageCenterX = 180f,
            stageCenterY = 320f,
            canvasWidth = 360f,
            canvasHeight = 640f,
            lensSizePx = 132f,
        )
        assertEquals(MagnifierAnchor.CENTERED, inside.anchor)
        assertFloatEquals(180f, inside.centerX)
        assertFloatEquals(320f, inside.centerY)
        assertInsideCanvas(inside, 360f, 640f)

        val topLeft = computeCenteredMagnifierPlacement(
            stageCenterX = 0f,
            stageCenterY = 0f,
            canvasWidth = 360f,
            canvasHeight = 640f,
            lensSizePx = 132f,
        )
        assertEquals(MagnifierAnchor.CENTERED, topLeft.anchor)
        assertFloatEquals(0f, topLeft.left)
        assertFloatEquals(0f, topLeft.top)
        assertInsideCanvas(topLeft, 360f, 640f)

        val bottomRight = computeCenteredMagnifierPlacement(
            stageCenterX = 360f,
            stageCenterY = 640f,
            canvasWidth = 360f,
            canvasHeight = 640f,
            lensSizePx = 132f,
        )
        assertEquals(MagnifierAnchor.CENTERED, bottomRight.anchor)
        assertFloatEquals(360f, bottomRight.right)
        assertFloatEquals(640f, bottomRight.bottom)
        assertInsideCanvas(bottomRight, 360f, 640f)

        val tiny = computeCenteredMagnifierPlacement(
            stageCenterX = 10f,
            stageCenterY = 10f,
            canvasWidth = 80f,
            canvasHeight = 60f,
            lensSizePx = 132f,
        )
        assertFloatEquals(60f, tiny.size)
        assertInsideCanvas(tiny, 80f, 60f)
    }
}
