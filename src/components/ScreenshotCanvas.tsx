/**
 * 截图画布组件。
 * 显示 gkd 快照的截图，支持两种交互模式：
 * - click（桌面版）：鼠标点一下 = 选中目标
 * - dragMagnifier（安卓版）：手指拖动一个 2.6 倍放大镜，松手 = 选中目标
 * 选中后绘制节点框（picked/hit/support 三种颜色）。
 */
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import type { MouseEvent, PointerEvent as ReactPointerEvent } from "react";
import {
  chooseDragStartLocalPoint,
  computeMagnifiedNodeRect,
  computeMagnifierStageCenter,
  computeRelativeDragLocalPoint,
  type DragLocalPoint,
} from "../lib/dragMagnifier";
import { buildCoordinateEnv } from "../lib/swipeGuardrails";
import {
  evaluateGkdSwipeArg,
  isSwipePointInSystemEdgeZone,
} from "../lib/swipeExpression";
import type {
  NodePickResult,
  NodePoint,
  NormalizedSnapshotNode,
  ParsedGkdSnapshot,
} from "../types/gkdSnapshot";
import type {
  GkdSwipeArg,
  SelectorCandidate,
  SelectorValidation,
} from "../types/ruleDraft";

export interface ScreenshotSwipeOverlay {
  swipeArg: GkdSwipeArg;
  triggerNode?: NormalizedSnapshotNode | null;
  editable?: boolean;
  onChangePixels?: (points: {
    startX: number;
    startY: number;
    endX: number;
    endY: number;
  }) => void;
}

interface ScreenshotCanvasProps {
  snapshot: ParsedGkdSnapshot;
  pickResult: NodePickResult | null;
  selectedCandidate: SelectorCandidate | null;
  aiValidation?: SelectorValidation | null;
  extraFeatureNodes?: NormalizedSnapshotNode[];
  interactionMode?: "click" | "dragMagnifier";
  magnifierPickDisabled?: boolean;
  /** 显式进入「重选节点 / + 加特征」模式时，清零 2 秒滚动冷却并确保下一指立刻呼出放大镜。 */
  magnifierForceReady?: boolean;
  swipeOverlay?: ScreenshotSwipeOverlay | null;
  onPointSelected: (point: NodePoint) => void;
}

export function ScreenshotCanvas({
  snapshot,
  pickResult,
  selectedCandidate,
  aiValidation,
  extraFeatureNodes,
  interactionMode = "click",
  magnifierPickDisabled = false,
  magnifierForceReady = false,
  swipeOverlay,
  onPointSelected,
}: ScreenshotCanvasProps) {
  const stageRef = useRef<HTMLDivElement | null>(null);
  const imgRef = useRef<HTMLImageElement | null>(null);
  const dragPointerIdRef = useRef<number | null>(null);
  const lastDragPointRef = useRef<NodePoint | null>(null);
  const dragStartRef = useRef<DragStartState | null>(null);
  const savedMagnifierLocalRef = useRef<DragLocalPoint | null>(null);
  const hideMagnifierTimerRef = useRef<number | null>(null);
  const dragWatchdogTimerRef = useRef<number | null>(
    null,
  );
  const [imageBox, setImageBox] = useState<ImageBox | null>(null);
  const [magnifier, setMagnifier] = useState<MagnifierState | null>(null);
  const idleTimerRef = useRef<number | null>(null);
  const nextTouchIsScrollRef = useRef(false);
  const [swipeDragHandle, setSwipeDragHandle] = useState<"start" | "end" | null>(
    null,
  );
  const [swipeDragPreview, setSwipeDragPreview] = useState<{
    startX: number;
    startY: number;
    endX: number;
    endY: number;
  } | null>(null);
  const swipeDragRef = useRef<SwipeHandleDragState | null>(null);
  const swipeWatchdogTimerRef = useRef<number | null>(null);
  const snapshotRef = useRef(snapshot);
  snapshotRef.current = snapshot;
  const imageBoxRef = useRef<ImageBox | null>(imageBox);
  imageBoxRef.current = imageBox;
  const swipeOverlayRef = useRef<ScreenshotSwipeOverlay | null | undefined>(
    swipeOverlay,
  );
  swipeOverlayRef.current = swipeOverlay;
  const swipeGeometry = swipeDragPreview && imageBox && swipeOverlay
    ? swipePointsToGeometry(swipeDragPreview, snapshot, imageBox)
    : buildSwipeGeometry(snapshot, imageBox, swipeOverlay);
  const swipeGeometryRef = useRef<SwipeGeometry | null>(swipeGeometry);
  swipeGeometryRef.current = swipeGeometry;

  useEffect(() => {
    if (magnifierPickDisabled) {
      clearHideMagnifierTimer();
      setMagnifier(null);
    }
  }, [magnifierPickDisabled]);

  useEffect(() => {
    if (magnifierForceReady) {
      clearIdleTimer();
      nextTouchIsScrollRef.current = false;
      if (stageRef.current) {
        stageRef.current.style.touchAction = "none";
      }
    }
  }, [magnifierForceReady]);

  useLayoutEffect(() => {
    const img = imgRef.current;
    if (!img) return;
    savedMagnifierLocalRef.current = null;
    clearHideMagnifierTimer();

    const updateImageBox = () => setImageBox(getContainedImageBox(img));
    updateImageBox();

    const observer = new ResizeObserver(updateImageBox);
    observer.observe(img);
    window.addEventListener("resize", updateImageBox);

    return () => {
      clearHideMagnifierTimer();
      observer.disconnect();
      window.removeEventListener("resize", updateImageBox);
    };
  }, [snapshot.screenshotUrl]);

  useEffect(() => {
    const release = () => releaseDragCapture(true);
    const releaseSwipeCommit = () => releaseSwipeHandleDrag(true);
    const releaseSwipeDiscard = () => releaseSwipeHandleDrag(false);
    const moveSwipe = (event: globalThis.PointerEvent) => {
      const drag = swipeDragRef.current;
      if (!drag || drag.pointerId !== event.pointerId) return;
      event.preventDefault();
      moveSwipeHandleToClient(event.clientX, event.clientY);
    };
    window.addEventListener("pointermove", moveSwipe);
    window.addEventListener("pointerup", release);
    window.addEventListener("pointerup", releaseSwipeCommit);
    window.addEventListener("pointercancel", release);
    window.addEventListener("pointercancel", releaseSwipeDiscard);
    window.addEventListener("touchend", release);
    window.addEventListener("touchend", releaseSwipeCommit);
    window.addEventListener("touchcancel", release);
    window.addEventListener("touchcancel", releaseSwipeDiscard);
    window.addEventListener("blur", release);
    window.addEventListener("blur", releaseSwipeDiscard);
    document.addEventListener("visibilitychange", release);
    document.addEventListener("visibilitychange", releaseSwipeDiscard);
    return () => {
      clearIdleTimer();
      clearSwipeWatchdogTimer();
      releaseSwipeHandleDrag(false);
      releaseDragCapture(true);
      window.removeEventListener("pointermove", moveSwipe);
      window.removeEventListener("pointerup", release);
      window.removeEventListener("pointerup", releaseSwipeCommit);
      window.removeEventListener("pointercancel", release);
      window.removeEventListener("pointercancel", releaseSwipeDiscard);
      window.removeEventListener("touchend", release);
      window.removeEventListener("touchend", releaseSwipeCommit);
      window.removeEventListener("touchcancel", release);
      window.removeEventListener("touchcancel", releaseSwipeDiscard);
      window.removeEventListener("blur", release);
      window.removeEventListener("blur", releaseSwipeDiscard);
      document.removeEventListener("visibilitychange", release);
      document.removeEventListener("visibilitychange", releaseSwipeDiscard);
    };
  }, []);

  function handleClick(event: MouseEvent<HTMLDivElement>): void {
    if (interactionMode === "dragMagnifier") return;
    const img = imgRef.current;
    if (!img) return;

    const box = getContainedImageBox(img);
    setImageBox(box);

    const point = toSnapshotPointFromClient(
      event.clientX,
      event.clientY,
      event.currentTarget,
      box,
      snapshot,
    );
    if (!point) return;

    onPointSelected(point);
  }

  function handleMouseMove(event: MouseEvent<HTMLDivElement>): void {
    if (interactionMode === "dragMagnifier") return;
    const img = imgRef.current;
    if (!img) return;

    const box = imageBox ?? getContainedImageBox(img);
    updateMagnifierFromClient(event.clientX, event.clientY, event.currentTarget, box);
  }

  function handlePointerDown(event: ReactPointerEvent<HTMLDivElement>): void {
    if (interactionMode !== "dragMagnifier") return;

    clearIdleTimer();

    if (magnifierPickDisabled) {
      event.currentTarget.style.touchAction = "pan-y";
      return;
    }

    if (!magnifierForceReady && nextTouchIsScrollRef.current) {
      nextTouchIsScrollRef.current = false;
      event.currentTarget.style.touchAction = "pan-y";
      return;
    }

    event.preventDefault();
    event.currentTarget.style.touchAction = "none";

    const img = imgRef.current;
    if (!img) return;

    const box = getContainedImageBox(img);
    setImageBox(box);
    clearHideMagnifierTimer();
    clearDragWatchdogTimer();
    dragPointerIdRef.current = event.pointerId;
    dragStartRef.current = {
      localPoint: getDragStartLocalPoint(
        box,
        magnifier,
        savedMagnifierLocalRef.current,
        pickResult,
        snapshot,
      ),
      pointer: {
        clientX: event.clientX,
        clientY: event.clientY,
      },
    };
    try {
      event.currentTarget.setPointerCapture(event.pointerId);
    } catch {
      // Android WebView may reject capture during interrupted touch sequences.
    }
    dragWatchdogTimerRef.current = window.setTimeout(() => {
      releaseDragCapture(false);
    }, 8000);
    lastDragPointRef.current = updateMagnifierFromLocalPoint(
      dragStartRef.current.localPoint,
      box,
    );
  }

  function handlePointerMove(event: ReactPointerEvent<HTMLDivElement>): void {
    if (
      interactionMode !== "dragMagnifier" ||
      dragPointerIdRef.current !== event.pointerId
    ) {
      return;
    }
    event.preventDefault();

    const img = imgRef.current;
    const dragStart = dragStartRef.current;
    if (!img || !dragStart) return;

    const box = imageBox ?? getContainedImageBox(img);
    lastDragPointRef.current = updateMagnifierFromLocalPoint(
      computeRelativeDragLocalPoint({
        startLocal: dragStart.localPoint,
        startPointer: dragStart.pointer,
        currentPointer: {
          clientX: event.clientX,
          clientY: event.clientY,
        },
        imageWidth: box.width,
        imageHeight: box.height,
      }),
      box,
    );
  }

  function handlePointerUp(event: ReactPointerEvent<HTMLDivElement>): void {
    if (interactionMode !== "dragMagnifier") return;

    // Cooldown scroll touch ended — reset touch-action
    if (dragPointerIdRef.current === null) {
      event.currentTarget.style.touchAction = "";
      return;
    }

    if (dragPointerIdRef.current !== event.pointerId) return;
    event.preventDefault();

    const img = imgRef.current;
    const dragStart = dragStartRef.current;
    const box = img ? imageBox ?? getContainedImageBox(img) : null;
    const nextPoint =
      box && dragStart
        ? updateMagnifierFromLocalPoint(
          computeRelativeDragLocalPoint({
            startLocal: dragStart.localPoint,
            startPointer: dragStart.pointer,
            currentPointer: {
              clientX: event.clientX,
              clientY: event.clientY,
            },
            imageWidth: box.width,
            imageHeight: box.height,
          }),
          box,
        )
      : lastDragPointRef.current;

    releaseDragCapture(false);
    if (nextPoint) {
      onPointSelected(nextPoint);
      scheduleHideMagnifier();
      startIdleCooldown();
    }
  }

  function handlePointerCancel(event: ReactPointerEvent<HTMLDivElement>): void {
    if (interactionMode !== "dragMagnifier") return;

    if (dragPointerIdRef.current === null) {
      event.currentTarget.style.touchAction = "";
      return;
    }

    if (dragPointerIdRef.current !== event.pointerId) return;
    releaseDragCapture(true);
  }

  function releaseDragCapture(hideMagnifier: boolean): void {
    const pointerId = dragPointerIdRef.current;
    const stage = stageRef.current;
    if (pointerId !== null && stage?.hasPointerCapture(pointerId)) {
      try {
        stage.releasePointerCapture(pointerId);
      } catch {
        // Capture may already be gone after WebView cancellation.
      }
    }
    clearDragWatchdogTimer();
    dragPointerIdRef.current = null;
    dragStartRef.current = null;
    lastDragPointRef.current = null;
    if (stage) {
      stage.style.touchAction = "";
    }
    if (hideMagnifier) setMagnifier(null);
    if (!hideMagnifier) startIdleCooldown();
  }

  function clearSwipeWatchdogTimer(): void {
    if (swipeWatchdogTimerRef.current === null) return;
    window.clearTimeout(swipeWatchdogTimerRef.current);
    swipeWatchdogTimerRef.current = null;
  }

  function releaseSwipeHandleDrag(commit = true): void {
    const drag = swipeDragRef.current;
    if (drag) {
      try {
        if (drag.element.hasPointerCapture(drag.pointerId)) {
          drag.element.releasePointerCapture(drag.pointerId);
        }
      } catch {
        // Android WebView 在触摸序列被系统打断后可能已自动释放 capture。
      }
      swipeDragRef.current = null;
      if (commit && drag.moved) {
        swipeOverlayRef.current?.onChangePixels?.({ ...drag.points });
      }
    }
    clearSwipeWatchdogTimer();
    setSwipeDragHandle(null);
    setSwipeDragPreview(null);
  }

  function moveSwipeHandleToClient(clientX: number, clientY: number): void {
    const drag = swipeDragRef.current;
    if (!drag) return;
    const overlay = swipeOverlayRef.current;
    const box = imageBoxRef.current;
    const currentSnapshot = snapshotRef.current;
    if (!overlay || !box || !currentSnapshot) return;
    const point = toClampedSnapshotPointFromClient(
      clientX,
      clientY,
      drag.stage,
      box,
      currentSnapshot,
    );
    if (drag.handle === "start") {
      drag.points.startX = point.x;
      drag.points.startY = point.y;
    } else {
      drag.points.endX = point.x;
      drag.points.endY = point.y;
    }
    drag.moved = true;
    // 拖动过程中仅在画布本地 60fps 预览轨迹，松手时再统一提交草稿，避免逐帧重渲染整页。
    setSwipeDragPreview({ ...drag.points });
  }

  function handleSwipeHandlePointerDown(
    handle: "start" | "end",
    event: ReactPointerEvent<HTMLButtonElement>,
  ): void {
    // 隔离画布外层选点/放大镜：手柄只操作自身轨迹，不触发 handlePointerDown。
    event.stopPropagation();
    event.preventDefault();
    const geometry = swipeGeometryRef.current;
    const overlay = swipeOverlayRef.current;
    const stage = stageRef.current;
    if (
      !geometry ||
      !overlay ||
      !stage ||
      overlay.editable === false ||
      geometry.isPressOnly
    ) {
      return;
    }
    clearSwipeWatchdogTimer();
    const element = event.currentTarget;
    swipeDragRef.current = {
      pointerId: event.pointerId,
      handle,
      element,
      stage,
      moved: false,
      points: {
        startX: geometry.startX,
        startY: geometry.startY,
        endX: geometry.endX,
        endY: geometry.endY,
      },
    };
    try {
      element.setPointerCapture(event.pointerId);
    } catch {
      // Android WebView 可能拒绝在中断的触摸序列中 capture，仍由 window 监听兜底。
    }
    setSwipeDragHandle(handle);
    setSwipeDragPreview({ ...swipeDragRef.current.points });
    swipeWatchdogTimerRef.current = window.setTimeout(() => {
      releaseSwipeHandleDrag(true);
    }, 8000);
  }

  function handleSwipeHandlePointerUp(
    event: ReactPointerEvent<HTMLButtonElement>,
  ): void {
    event.stopPropagation();
    const drag = swipeDragRef.current;
    if (!drag || drag.pointerId !== event.pointerId) return;
    event.preventDefault();
    releaseSwipeHandleDrag(true);
  }

  function handleSwipeHandlePointerCancel(
    event: ReactPointerEvent<HTMLButtonElement>,
  ): void {
    event.stopPropagation();
    const drag = swipeDragRef.current;
    if (!drag || drag.pointerId !== event.pointerId) return;
    releaseSwipeHandleDrag(false);
  }

  function clearDragWatchdogTimer(): void {
    if (dragWatchdogTimerRef.current === null) return;
    window.clearTimeout(dragWatchdogTimerRef.current);
    dragWatchdogTimerRef.current = null;
  }

  function clearHideMagnifierTimer(): void {
    if (hideMagnifierTimerRef.current === null) return;
    window.clearTimeout(hideMagnifierTimerRef.current);
    hideMagnifierTimerRef.current = null;
  }

  function scheduleHideMagnifier(): void {
    clearHideMagnifierTimer();
    hideMagnifierTimerRef.current = window.setTimeout(() => {
      setMagnifier(null);
      hideMagnifierTimerRef.current = null;
    }, 2000);
  }

  function clearIdleTimer(): void {
    if (idleTimerRef.current === null) return;
    window.clearTimeout(idleTimerRef.current);
    idleTimerRef.current = null;
  }

  function startIdleCooldown(): void {
    clearIdleTimer();
    idleTimerRef.current = window.setTimeout(() => {
      nextTouchIsScrollRef.current = true;
      idleTimerRef.current = null;
    }, 2000);
  }

  function updateMagnifierFromClient(
    clientX: number,
    clientY: number,
    stage: HTMLDivElement,
    box: ImageBox,
  ): NodePoint | null {
    const localPoint = toLocalImagePointFromClient(clientX, clientY, stage, box);
    if (!localPoint) {
      setMagnifier(null);
      return null;
    }

    const snapshotPoint = localPointToSnapshotPoint(localPoint, box, snapshot);
    const center = computeMagnifierStageCenter({
      imageOffsetLeft: box.offsetLeft,
      imageOffsetTop: box.offsetTop,
      localX: localPoint.localX,
      localY: localPoint.localY,
    });

    setMagnifier({
      localX: localPoint.localX,
      localY: localPoint.localY,
      stageX: center.stageX,
      stageY: center.stageY,
      snapshotX: snapshotPoint.x,
      snapshotY: snapshotPoint.y,
    });

    return snapshotPoint;
  }

  function updateMagnifierFromLocalPoint(
    localPoint: { localX: number; localY: number },
    box: ImageBox,
  ): NodePoint {
    savedMagnifierLocalRef.current = {
      localX: localPoint.localX,
      localY: localPoint.localY,
    };
    const snapshotPoint = localPointToSnapshotPoint(localPoint, box, snapshot);
    const center = computeMagnifierStageCenter({
      imageOffsetLeft: box.offsetLeft,
      imageOffsetTop: box.offsetTop,
      localX: localPoint.localX,
      localY: localPoint.localY,
    });

    setMagnifier({
      localX: localPoint.localX,
      localY: localPoint.localY,
      stageX: center.stageX,
      stageY: center.stageY,
      snapshotX: snapshotPoint.x,
      snapshotY: snapshotPoint.y,
    });

    return snapshotPoint;
  }

  return (
    <div className="screenshot-shell">
      <div
        ref={stageRef}
        className={`screenshot-stage ${
          interactionMode === "dragMagnifier" && !magnifierPickDisabled
            ? "screenshot-stage-drag"
            : ""
        } ${magnifier ? "screenshot-stage-magnifying" : ""}`}
        style={magnifierPickDisabled ? { touchAction: "pan-y" } : undefined}
        onClick={handleClick}
        onMouseLeave={() => {
          if (interactionMode !== "dragMagnifier") setMagnifier(null);
        }}
        onMouseMove={handleMouseMove}
        onPointerCancel={handlePointerCancel}
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={handlePointerUp}
      >
        <img
          ref={imgRef}
          alt="GKD snapshot"
          className="screenshot-image"
          src={snapshot.screenshotUrl}
          onLoad={() => {
            const img = imgRef.current;
            if (img) setImageBox(getContainedImageBox(img));
          }}
        />
        {imageBox &&
          (() => {
            const supportNodes = effectiveValidation(
              selectedCandidate,
              aiValidation,
            ).supportNodes;
            const seenIds = new Set(supportNodes.map((n) => n.id));
            const merged = supportNodes.slice();
            if (extraFeatureNodes) {
              for (let i = 0; i < extraFeatureNodes.length; i += 1) {
                const node = extraFeatureNodes[i];
                if (!seenIds.has(node.id)) {
                  seenIds.add(node.id);
                  merged.push(node);
                }
              }
            }
            return merged.map((node) => (
              <NodeRect
                key={`support-${node.id}`}
                box={imageBox}
                kind="support"
                node={node}
                snapshot={snapshot}
              />
            ));
          })()}
        {imageBox &&
          effectiveValidation(selectedCandidate, aiValidation).clickNodes.map((node) => (
            <NodeRect
              key={`hit-${node.id}`}
              box={imageBox}
              kind="hit"
              node={node}
              snapshot={snapshot}
            />
          ))}
        {imageBox && pickResult && (
          <NodeRect
            box={imageBox}
            kind="picked"
            node={pickResult.pickedNode}
            snapshot={snapshot}
          />
        )}
        {imageBox && swipeGeometry && swipeOverlay && (
          <SwipeOverlay
            box={imageBox}
            dragging={swipeDragHandle !== null}
            geometry={swipeGeometry}
            overlay={swipeOverlay}
            onStartPointerDown={(event) =>
              handleSwipeHandlePointerDown("start", event)}
            onStartPointerUp={handleSwipeHandlePointerUp}
            onStartPointerCancel={handleSwipeHandlePointerCancel}
            onEndPointerDown={(event) =>
              handleSwipeHandlePointerDown("end", event)}
            onEndPointerUp={handleSwipeHandlePointerUp}
            onEndPointerCancel={handleSwipeHandlePointerCancel}
          />
        )}
        {imageBox && magnifier && (
          <Magnifier
            box={imageBox}
            magnifier={magnifier}
            overlayNodes={buildMagnifierOverlayNodes(pickResult, selectedCandidate, aiValidation)}
            screenshotUrl={snapshot.screenshotUrl}
            snapshot={snapshot}
          />
        )}
      </div>
    </div>
  );
}

interface ImageBox {
  offsetLeft: number;
  offsetTop: number;
  width: number;
  height: number;
}

interface MagnifierState {
  localX: number;
  localY: number;
  stageX: number;
  stageY: number;
  snapshotX: number;
  snapshotY: number;
}

interface DragStartState {
  localPoint: DragLocalPoint;
  pointer: { clientX: number; clientY: number };
}

interface SwipeHandleDragState {
  pointerId: number;
  handle: "start" | "end";
  element: HTMLButtonElement;
  stage: HTMLDivElement;
  moved: boolean;
  points: { startX: number; startY: number; endX: number; endY: number };
}

interface SwipeGeometry {
  startX: number;
  startY: number;
  endX: number;
  endY: number;
  startLocalX: number;
  startLocalY: number;
  endLocalX: number;
  endLocalY: number;
  isPressOnly: boolean;
  startInEdgeZone: boolean;
  endInEdgeZone: boolean;
}

function buildSwipeGeometry(
  snapshot: ParsedGkdSnapshot,
  box: ImageBox | null,
  overlay: ScreenshotSwipeOverlay | null | undefined,
): SwipeGeometry | null {
  if (!box || !overlay) return null;
  const evaluation = evaluateGkdSwipeArg(
    overlay.swipeArg,
    buildCoordinateEnv(snapshot, overlay.triggerNode),
  );
  if (!evaluation.ok) return null;
  return swipeEvaluationToGeometry(evaluation, snapshot, box);
}

function swipePointsToGeometry(
  points: { startX: number; startY: number; endX: number; endY: number },
  snapshot: ParsedGkdSnapshot,
  box: ImageBox,
): SwipeGeometry {
  const toLocal = (value: number, total: number, size: number): number => {
    if (total <= 0) return 0;
    return clamp((value / total) * size, 0, size);
  };
  return {
    startX: points.startX,
    startY: points.startY,
    endX: points.endX,
    endY: points.endY,
    startLocalX: toLocal(points.startX, snapshot.screenWidth, box.width),
    startLocalY: toLocal(points.startY, snapshot.screenHeight, box.height),
    endLocalX: toLocal(points.endX, snapshot.screenWidth, box.width),
    endLocalY: toLocal(points.endY, snapshot.screenHeight, box.height),
    isPressOnly: false,
    startInEdgeZone: isSwipeStartInSystemEdgeZone(
      points.startX,
      points.startY,
      snapshot.screenWidth,
      snapshot.screenHeight,
    ),
    endInEdgeZone: isSwipePointInSystemEdgeZone(
      points.endX,
      points.endY,
      snapshot.screenWidth,
      snapshot.screenHeight,
    ),
  };
}

function swipeEvaluationToGeometry(
  evaluation: Extract<
    ReturnType<typeof evaluateGkdSwipeArg>,
    { ok: true }
  >,
  snapshot: ParsedGkdSnapshot,
  box: ImageBox,
): SwipeGeometry {
  const toLocal = (value: number, total: number, size: number): number => {
    if (total <= 0) return 0;
    return clamp((value / total) * size, 0, size);
  };
  return {
    startX: evaluation.startX,
    startY: evaluation.startY,
    endX: evaluation.endX,
    endY: evaluation.endY,
    startLocalX: toLocal(evaluation.startX, snapshot.screenWidth, box.width),
    startLocalY: toLocal(evaluation.startY, snapshot.screenHeight, box.height),
    endLocalX: toLocal(evaluation.endX, snapshot.screenWidth, box.width),
    endLocalY: toLocal(evaluation.endY, snapshot.screenHeight, box.height),
    isPressOnly: evaluation.isPressOnly,
    startInEdgeZone: isSwipeStartInSystemEdgeZone(
      evaluation.startX,
      evaluation.startY,
      snapshot.screenWidth,
      snapshot.screenHeight,
    ),
    endInEdgeZone: evaluation.isPressOnly
      ? false
      : isSwipePointInSystemEdgeZone(
          evaluation.endX,
          evaluation.endY,
          snapshot.screenWidth,
          snapshot.screenHeight,
        ),
  };
}

/** 起点是否落在系统边缘手势区（左右 10% / 顶底 8%）。 */
export function isSwipeStartInSystemEdgeZone(
  startX: number,
  startY: number,
  screenWidth: number,
  screenHeight: number,
): boolean {
  return isSwipePointInSystemEdgeZone(startX, startY, screenWidth, screenHeight);
}

function SwipeOverlay({
  box,
  geometry,
  overlay,
  dragging,
  onStartPointerDown,
  onStartPointerUp,
  onStartPointerCancel,
  onEndPointerDown,
  onEndPointerUp,
  onEndPointerCancel,
}: {
  box: ImageBox;
  geometry: SwipeGeometry;
  overlay: ScreenshotSwipeOverlay;
  dragging: boolean;
  onStartPointerDown: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onStartPointerUp: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onStartPointerCancel: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onEndPointerDown: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onEndPointerUp: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onEndPointerCancel: (event: ReactPointerEvent<HTMLButtonElement>) => void;
}) {
  const editable =
    overlay.editable !== false && !geometry.isPressOnly;
  const showEdgeBands =
    dragging || geometry.startInEdgeZone || geometry.endInEdgeZone;
  const linePoints = computeSwipeLinePoints(geometry);

  return (
    <div
      className="swipe-overlay"
      style={{
        left: `${box.offsetLeft}px`,
        top: `${box.offsetTop}px`,
        width: `${box.width}px`,
        height: `${box.height}px`,
      }}
    >
      {showEdgeBands && (
        <div className="swipe-edge-bands" aria-hidden="true">
          <span className="swipe-edge-band swipe-edge-band-left" />
          <span className="swipe-edge-band swipe-edge-band-right" />
          <span className="swipe-edge-band swipe-edge-band-top" />
          <span className="swipe-edge-band swipe-edge-band-bottom" />
        </div>
      )}
      <svg
        aria-hidden="true"
        className="swipe-overlay-svg"
        height={box.height}
        width={box.width}
      >
        <defs>
          <marker
            id="gkd-swipe-arrowhead"
            markerHeight="10"
            markerUnits="userSpaceOnUse"
            markerWidth="10"
            orient="auto"
            refX="8"
            refY="5"
          >
            <path d="M 0 0 L 10 5 L 0 10 z" fill="#f97316" />
          </marker>
        </defs>
        {geometry.isPressOnly ? (
          <>
            <circle
              className="swipe-overlay-press-ring"
              cx={geometry.startLocalX}
              cy={geometry.startLocalY}
              r="16"
            />
            <text
              className="swipe-overlay-label"
              textAnchor="middle"
              x={geometry.startLocalX}
              y={Math.max(14, geometry.startLocalY - 24)}
            >
              按压 {overlay.swipeArg.duration}ms（只读兼容）
            </text>
          </>
        ) : (
          <line
            className="swipe-overlay-line"
            markerEnd="url(#gkd-swipe-arrowhead)"
            x1={geometry.startLocalX}
            x2={linePoints.x2}
            y1={geometry.startLocalY}
            y2={linePoints.y2}
          />
        )}
      </svg>
      <SwipeHandleButton
        interactive={editable}
        kind="start"
        label="起"
        x={geometry.startLocalX}
        y={geometry.startLocalY}
        onPointerCancel={onStartPointerCancel}
        onPointerDown={onStartPointerDown}
        onPointerUp={onStartPointerUp}
      />
      {!geometry.isPressOnly && (
        <SwipeHandleButton
          interactive={editable}
          kind="end"
          label="终"
          x={geometry.endLocalX}
          y={geometry.endLocalY}
          onPointerCancel={onEndPointerCancel}
          onPointerDown={onEndPointerDown}
          onPointerUp={onEndPointerUp}
        />
      )}
    </div>
  );
}

function computeSwipeLinePoints(geometry: SwipeGeometry): {
  x2: number;
  y2: number;
} {
  const dx = geometry.endLocalX - geometry.startLocalX;
  const dy = geometry.endLocalY - geometry.startLocalY;
  const length = Math.sqrt(dx * dx + dy * dy);
  if (length < 28) {
    return { x2: geometry.endLocalX, y2: geometry.endLocalY };
  }
  const inset = 18;
  return {
    x2: geometry.endLocalX - (dx / length) * inset,
    y2: geometry.endLocalY - (dy / length) * inset,
  };
}

function SwipeHandleButton({
  kind,
  label,
  x,
  y,
  interactive,
  onPointerDown,
  onPointerUp,
  onPointerCancel,
}: {
  kind: "start" | "end";
  label: string;
  x: number;
  y: number;
  interactive: boolean;
  onPointerDown: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onPointerUp: (event: ReactPointerEvent<HTMLButtonElement>) => void;
  onPointerCancel: (event: ReactPointerEvent<HTMLButtonElement>) => void;
}) {
  return (
    <button
      type="button"
      aria-label={kind === "start" ? "拖动滑动起点" : "拖动滑动终点"}
      className={`swipe-handle swipe-handle-${kind}${
        interactive ? "" : " swipe-handle-readonly"
      }`}
      style={{
        left: `${x}px`,
        top: `${y}px`,
        touchAction: "none",
        pointerEvents: interactive ? "auto" : "none",
      }}
      tabIndex={interactive ? 0 : -1}
      onClick={(event) => {
        // 桌面 click 模式下手柄松手不冒泡到 stage，避免误触发重选点。
        event.stopPropagation();
      }}
      onPointerCancel={onPointerCancel}
      onPointerDown={onPointerDown}
      onPointerUp={onPointerUp}
    >
      <span className={`swipe-handle-dot swipe-handle-dot-${kind}`}>
        {label}
      </span>
    </button>
  );
}

function Magnifier({
  magnifier,
  screenshotUrl,
  snapshot,
  box,
  overlayNodes,
}: {
  magnifier: MagnifierState;
  screenshotUrl: string;
  snapshot: ParsedGkdSnapshot;
  box: ImageBox;
  overlayNodes: MagnifierOverlayNode[];
}) {
  const size = 154;
  const zoom = 2.6;

  return (
    <div
      className="screenshot-magnifier"
      style={{
        left: `${magnifier.stageX - size / 2}px`,
        top: `${magnifier.stageY - size / 2}px`,
        width: `${size}px`,
        height: `${size}px`,
        backgroundImage: `url("${screenshotUrl}")`,
        backgroundSize: `${box.width * zoom}px ${box.height * zoom}px`,
        backgroundPosition: `${size / 2 - magnifier.localX * zoom}px ${
          size / 2 - magnifier.localY * zoom
        }px`,
      }}
    >
      <span className="magnifier-coordinate">
        {magnifier.snapshotX}, {magnifier.snapshotY}
      </span>
      {overlayNodes.map(({ node, kind }) => (
        <MagnifierNodeRect
          key={`${kind}-${node.id}`}
          box={box}
          kind={kind}
          magnifier={magnifier}
          node={node}
          size={size}
          snapshot={snapshot}
          zoom={zoom}
        />
      ))}
    </div>
  );
}

interface MagnifierOverlayNode {
  node: NormalizedSnapshotNode;
  kind: "picked" | "hit" | "support";
}

function buildMagnifierOverlayNodes(
  pickResult: NodePickResult | null,
  selectedCandidate: SelectorCandidate | null,
  aiValidation?: SelectorValidation | null,
): MagnifierOverlayNode[] {
  const nodes: MagnifierOverlayNode[] = [];
  const validation = effectiveValidation(selectedCandidate, aiValidation);

  validation.supportNodes.forEach((node) => {
    nodes.push({ node, kind: "support" });
  });
  validation.clickNodes.forEach((node) => {
    nodes.push({ node, kind: "hit" });
  });
  if (pickResult) {
    nodes.push({ node: pickResult.pickedNode, kind: "picked" });
  }

  return nodes;
}

function effectiveValidation(
  selectedCandidate: SelectorCandidate | null,
  aiValidation?: SelectorValidation | null,
): SelectorValidation {
  return (
    selectedCandidate?.validation ??
    aiValidation ??
    { hitCount: 0, clickNodes: [], supportNodes: [] }
  );
}

function MagnifierNodeRect({
  node,
  snapshot,
  kind,
  box,
  magnifier,
  size,
  zoom,
}: {
  node: NormalizedSnapshotNode;
  snapshot: ParsedGkdSnapshot;
  kind: "picked" | "hit" | "support";
  box: ImageBox;
  magnifier: MagnifierState;
  size: number;
  zoom: number;
}) {
  const rect = computeMagnifiedNodeRect({
    nodeBounds: {
      left: node.attr.left,
      top: node.attr.top,
      right: node.attr.right,
      bottom: node.attr.bottom,
    },
    screenWidth: snapshot.screenWidth,
    screenHeight: snapshot.screenHeight,
    imageWidth: box.width,
    imageHeight: box.height,
    magnifierLocalX: magnifier.localX,
    magnifierLocalY: magnifier.localY,
    magnifierSize: size,
    zoom,
  });

  return (
    <span
      className={`magnifier-node-rect magnifier-node-rect-${kind}`}
      style={{
        left: `${rect.left}px`,
        top: `${rect.top}px`,
        width: `${rect.width}px`,
        height: `${rect.height}px`,
      }}
    />
  );
}

function NodeRect({
  node,
  snapshot,
  kind,
  box,
}: {
  node: NormalizedSnapshotNode;
  snapshot: ParsedGkdSnapshot;
  kind: "picked" | "hit" | "support";
  box: ImageBox;
}) {
  const left = Math.min(node.attr.left, node.attr.right);
  const right = Math.max(node.attr.left, node.attr.right);
  const top = Math.min(node.attr.top, node.attr.bottom);
  const bottom = Math.max(node.attr.top, node.attr.bottom);

  return (
    <div
      className={`node-rect node-rect-${kind}`}
      style={{
        left: `${box.offsetLeft + (left / snapshot.screenWidth) * box.width}px`,
        top: `${box.offsetTop + (top / snapshot.screenHeight) * box.height}px`,
        width: `${((right - left) / snapshot.screenWidth) * box.width}px`,
        height: `${((bottom - top) / snapshot.screenHeight) * box.height}px`,
      }}
    />
  );
}

function getContainedImageBox(img: HTMLImageElement): ImageBox {
  const rect = img.getBoundingClientRect();
  const naturalWidth = img.naturalWidth || rect.width || 1;
  const naturalHeight = img.naturalHeight || rect.height || 1;
  const containerRatio = rect.width / rect.height;
  const imageRatio = naturalWidth / naturalHeight;

  if (containerRatio > imageRatio) {
    const height = rect.height;
    const width = height * imageRatio;
    return {
      offsetLeft: (rect.width - width) / 2,
      offsetTop: 0,
      width,
      height,
    };
  }

  const width = rect.width;
  const height = width / imageRatio;
  return {
    offsetLeft: 0,
    offsetTop: (rect.height - height) / 2,
    width,
    height,
  };
}

function toSnapshotPointFromClient(
  clientX: number,
  clientY: number,
  stage: HTMLDivElement,
  box: ImageBox,
  snapshot: ParsedGkdSnapshot,
): NodePoint | null {
  const localPoint = toLocalImagePointFromClient(clientX, clientY, stage, box);
  if (!localPoint) return null;

  return localPointToSnapshotPoint(localPoint, box, snapshot);
}

function toClampedSnapshotPointFromClient(
  clientX: number,
  clientY: number,
  stage: HTMLDivElement,
  box: ImageBox,
  snapshot: ParsedGkdSnapshot,
): NodePoint {
  const rect = stage.getBoundingClientRect();
  const localX = clamp(clientX - rect.left - box.offsetLeft, 0, box.width);
  const localY = clamp(clientY - rect.top - box.offsetTop, 0, box.height);
  return {
    x: clamp(
      Math.round((localX / Math.max(box.width, 1)) * snapshot.screenWidth),
      0,
      snapshot.screenWidth,
    ),
    y: clamp(
      Math.round((localY / Math.max(box.height, 1)) * snapshot.screenHeight),
      0,
      snapshot.screenHeight,
    ),
  };
}

function localPointToSnapshotPoint(
  point: { localX: number; localY: number },
  box: ImageBox,
  snapshot: ParsedGkdSnapshot,
): NodePoint {
  return {
    x: Math.round((point.localX / box.width) * snapshot.screenWidth),
    y: Math.round((point.localY / box.height) * snapshot.screenHeight),
  };
}

function toLocalImagePointFromClient(
  clientX: number,
  clientY: number,
  stage: HTMLDivElement,
  box: ImageBox,
): { localX: number; localY: number } | null {
  const rect = stage.getBoundingClientRect();
  const localX = clientX - rect.left - box.offsetLeft;
  const localY = clientY - rect.top - box.offsetTop;

  if (localX < 0 || localY < 0 || localX > box.width || localY > box.height) {
    return null;
  }

  return { localX, localY };
}

function getDragStartLocalPoint(
  box: ImageBox,
  magnifier: MagnifierState | null,
  savedLocal: DragLocalPoint | null,
  pickResult: NodePickResult | null,
  snapshot: ParsedGkdSnapshot,
): DragLocalPoint {
  const visibleLocal = magnifier
    ? {
      localX: magnifier.localX,
      localY: magnifier.localY,
    }
    : null;

  let fallbackLocal: DragLocalPoint;
  if (!pickResult) {
    fallbackLocal = {
      localX: box.width / 2,
      localY: box.height / 2,
    };
  } else {
    const node = pickResult.pickedNode;
    const centerX = (Math.min(node.attr.left, node.attr.right) +
      Math.max(node.attr.left, node.attr.right)) / 2;
    const centerY = (Math.min(node.attr.top, node.attr.bottom) +
      Math.max(node.attr.top, node.attr.bottom)) / 2;

    fallbackLocal = {
      localX: clamp((centerX / snapshot.screenWidth) * box.width, 0, box.width),
      localY: clamp((centerY / snapshot.screenHeight) * box.height, 0, box.height),
    };
  }

  return chooseDragStartLocalPoint({
    visibleLocal,
    savedLocal,
    fallbackLocal,
  });
}

function clamp(value: number, min: number, max: number): number {
  if (max < min) return value;
  return Math.min(Math.max(value, min), max);
}
