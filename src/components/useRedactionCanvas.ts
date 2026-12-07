/**
 * 共享截图打码画布深度模块。
 * 统一封装 ScreenshotRedactDialog 与 UserFeedbackPanel(MaskEditor) 的：
 * - 画布坐标映射与矩形推导
 * - 不可变撤销栈（commit / undo / reset）
 * - 原图加载、像素上限校验与 canvas 重绘
 * - Pointer 拖拽框选（含 capture / cancel / lostcapture 与防误触阈值）
 * - Escape 关闭监听与文档滚动锁定
 */
import { useEffect, useRef, useState } from "react";
import type { PointerEvent as ReactPointerEvent } from "react";

/** 画布坐标系（截图原始像素）下的一个打码矩形。 */
export interface RedactionRect {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface RedactionHistoryState {
  rects: RedactionRect[];
  past: RedactionRect[][];
}

export interface RedactScrollLockTarget {
  style: {
    overflow: string;
    overscrollBehavior: string;
  };
}

interface PointerDragState {
  pointerId: number;
  screenX: number;
  screenY: number;
  imageX: number;
  imageY: number;
}

export interface UseRedactionCanvasOptions {
  sourceUrl: string;
  initialRects?: readonly RedactionRect[];
  fixedRects?: readonly RedactionRect[];
  /** 允许加载的最大像素数（width * height），超限则报错拒绝。 */
  maxPixels?: number;
  /** 屏幕像素最小拖拽距离（用于过滤轻触抖动，如 MaskEditor）。 */
  minScreenDragPx?: number;
  /** 画布原始像素最小宽高（用于过滤极小误触，如 ScreenshotRedactDialog）。 */
  minCanvasSize?: number;
  emptySourceMessage?: string;
  loadErrorMessage?: string;
  oversizeErrorMessage?: string;
  /** 当框选小于 minCanvasSize 时的回调。 */
  onSelectionTooSmall?: () => void;
  /** 当用户开始拖拽或撤销/重置时触发（可用于清除临时提示）。 */
  onInteraction?: () => void;
  /** 按下 Escape 时的关闭回调。 */
  onEscape?: () => void;
  escapeCapture?: boolean;
  /** 是否在挂载期间锁定 html/body 滚动。 */
  lockScroll?: boolean;
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), max);
}

export function rectFromPoints(
  startX: number,
  startY: number,
  endX: number,
  endY: number,
): RedactionRect {
  return {
    x: Math.min(startX, endX),
    y: Math.min(startY, endY),
    width: Math.abs(endX - startX),
    height: Math.abs(endY - startY),
  };
}

export function clientPointToCanvasPoint(
  clientX: number,
  clientY: number,
  bounds: Pick<DOMRect, "left" | "top" | "width" | "height">,
  canvasWidth: number,
  canvasHeight: number,
): { x: number; y: number } {
  const scaleX = bounds.width > 0 ? canvasWidth / bounds.width : 1;
  const scaleY = bounds.height > 0 ? canvasHeight / bounds.height : 1;
  return {
    x: clamp((clientX - bounds.left) * scaleX, 0, canvasWidth),
    y: clamp((clientY - bounds.top) * scaleY, 0, canvasHeight),
  };
}

export function createRedactionHistory(
  initialRects: readonly RedactionRect[] = [],
): RedactionHistoryState {
  const copied = [...initialRects];
  return {
    rects: copied,
    past: copied.map((_, index) => copied.slice(0, index)),
  };
}

export function commitRedactionRects(
  state: RedactionHistoryState,
  nextRects: RedactionRect[],
): RedactionHistoryState {
  return {
    rects: nextRects,
    past: [...state.past, state.rects],
  };
}

export function undoRedactionRects(
  state: RedactionHistoryState,
): RedactionHistoryState {
  if (state.past.length === 0) return state;
  return {
    rects: state.past[state.past.length - 1],
    past: state.past.slice(0, -1),
  };
}

export function resetRedactionRects(): RedactionHistoryState {
  return { rects: [], past: [] };
}

export function drawRedactionCanvas(
  canvas: HTMLCanvasElement,
  image: HTMLImageElement,
  rects: readonly RedactionRect[],
  fillColor = "#000000",
): void {
  const width = image.naturalWidth || image.width;
  const height = image.naturalHeight || image.height;
  if (canvas.width !== width) canvas.width = width;
  if (canvas.height !== height) canvas.height = height;
  const context = canvas.getContext("2d");
  if (!context) return;
  context.clearRect(0, 0, canvas.width, canvas.height);
  context.drawImage(image, 0, 0, canvas.width, canvas.height);
  context.fillStyle = fillColor;
  for (const rect of rects) {
    const left = Math.floor(rect.x);
    const top = Math.floor(rect.y);
    const right = Math.ceil(rect.x + rect.width);
    const bottom = Math.ceil(rect.y + rect.height);
    context.fillRect(left, top, Math.max(0, right - left), Math.max(0, bottom - top));
  }
}

/** 锁定 html/body 滚动，返回精确还原调用前内联样式的清理函数。 */
export function lockRedactDocumentScroll(doc: {
  documentElement: RedactScrollLockTarget;
  body: RedactScrollLockTarget;
}): () => void {
  const html = doc.documentElement;
  const body = doc.body;
  const previous = {
    htmlOverflow: html.style.overflow,
    htmlOverscroll: html.style.overscrollBehavior,
    bodyOverflow: body.style.overflow,
    bodyOverscroll: body.style.overscrollBehavior,
  };

  html.style.overflow = "hidden";
  html.style.overscrollBehavior = "none";
  body.style.overflow = "hidden";
  body.style.overscrollBehavior = "none";

  return () => {
    html.style.overflow = previous.htmlOverflow;
    html.style.overscrollBehavior = previous.htmlOverscroll;
    body.style.overflow = previous.bodyOverflow;
    body.style.overscrollBehavior = previous.bodyOverscroll;
  };
}

export function attachEscapeDismissListener(
  target: Pick<Window, "addEventListener" | "removeEventListener">,
  onDismiss: () => void,
  options?: { capture?: boolean },
): () => void {
  const capture = Boolean(options?.capture);
  const handleKeyDown = (event: KeyboardEvent) => {
    if (event.key !== "Escape") return;
    event.preventDefault();
    event.stopPropagation();
    onDismiss();
  };
  target.addEventListener("keydown", handleKeyDown as EventListener, capture);
  return () => {
    target.removeEventListener("keydown", handleKeyDown as EventListener, capture);
  };
}

const EMPTY_RECTS: readonly RedactionRect[] = [];

export function useRedactionCanvas({
  sourceUrl,
  initialRects = EMPTY_RECTS,
  fixedRects = EMPTY_RECTS,
  maxPixels,
  minScreenDragPx = 0,
  minCanvasSize = 0,
  emptySourceMessage = "当前快照没有可用截图",
  loadErrorMessage = "截图加载失败",
  oversizeErrorMessage = "截图尺寸过大，无法安全编辑。",
  onSelectionTooSmall,
  onInteraction,
  onEscape,
  escapeCapture = false,
  lockScroll = false,
}: UseRedactionCanvasOptions) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const imageRef = useRef<HTMLImageElement | null>(null);
  const dragRef = useRef<PointerDragState | null>(null);
  const initialRectsRef = useRef(initialRects);
  initialRectsRef.current = initialRects;
  const onEscapeRef = useRef(onEscape);
  onEscapeRef.current = onEscape;
  const hasOnEscape = Boolean(onEscape);

  const [imageReady, setImageReady] = useState(false);
  const [loadError, setLoadError] = useState("");
  const [history, setHistory] = useState<RedactionHistoryState>(() =>
    createRedactionHistory(initialRects),
  );
  const [draft, setDraft] = useState<RedactionRect | null>(null);

  useEffect(() => {
    setImageReady(false);
    setLoadError("");
    setHistory(createRedactionHistory(initialRectsRef.current));
    setDraft(null);
    dragRef.current = null;
    imageRef.current = null;

    if (!sourceUrl) {
      setLoadError(emptySourceMessage);
      return;
    }

    let active = true;
    const image = new Image();
    image.onload = () => {
      if (!active) return;
      const width = image.naturalWidth || image.width;
      const height = image.naturalHeight || image.height;
      if (!width || !height || (maxPixels && width * height > maxPixels)) {
        setLoadError(oversizeErrorMessage);
        return;
      }
      imageRef.current = image;
      const canvas = canvasRef.current;
      if (canvas) {
        canvas.width = width;
        canvas.height = height;
      }
      setImageReady(true);
    };
    image.onerror = () => {
      if (active) setLoadError(loadErrorMessage);
    };
    image.src = sourceUrl;

    return () => {
      active = false;
      image.onload = null;
      image.onerror = null;
      imageRef.current = null;
    };
  }, [sourceUrl, maxPixels, emptySourceMessage, loadErrorMessage, oversizeErrorMessage]);

  useEffect(() => {
    const canvas = canvasRef.current;
    const image = imageRef.current;
    if (!imageReady || !canvas || !image) return;
    const visibleRects = [
      ...history.rects,
      ...fixedRects,
      ...(draft ? [draft] : []),
    ];
    drawRedactionCanvas(canvas, image, visibleRects);
  }, [history.rects, fixedRects, draft, imageReady]);

  useEffect(() => {
    if (!hasOnEscape) return;
    return attachEscapeDismissListener(window, () => onEscapeRef.current?.(), {
      capture: escapeCapture,
    });
  }, [hasOnEscape, escapeCapture]);

  useEffect(() => {
    if (!lockScroll) return;
    return lockRedactDocumentScroll(document);
  }, [lockScroll]);

  function resolveRect(
    event: ReactPointerEvent<HTMLCanvasElement>,
    drag: PointerDragState,
  ): RedactionRect | null {
    if (
      minScreenDragPx > 0 &&
      (Math.abs(event.clientX - drag.screenX) < minScreenDragPx ||
        Math.abs(event.clientY - drag.screenY) < minScreenDragPx)
    ) {
      return null;
    }
    const canvas = event.currentTarget;
    const point = clientPointToCanvasPoint(
      event.clientX,
      event.clientY,
      canvas.getBoundingClientRect(),
      canvas.width,
      canvas.height,
    );
    return rectFromPoints(drag.imageX, drag.imageY, point.x, point.y);
  }

  function handlePointerDown(event: ReactPointerEvent<HTMLCanvasElement>): void {
    if (!imageReady || loadError) return;
    if (event.isPrimary === false) return;
    if (event.pointerType === "mouse" && event.button !== 0) return;
    if (dragRef.current) return;
    event.preventDefault();
    const canvas = event.currentTarget;
    const point = clientPointToCanvasPoint(
      event.clientX,
      event.clientY,
      canvas.getBoundingClientRect(),
      canvas.width,
      canvas.height,
    );
    dragRef.current = {
      pointerId: event.pointerId,
      screenX: event.clientX,
      screenY: event.clientY,
      imageX: point.x,
      imageY: point.y,
    };
    try {
      canvas.setPointerCapture?.(event.pointerId);
    } catch {
      /* 合成事件或指针已释放时忽略 */
    }
    setDraft(minScreenDragPx > 0 ? null : { x: point.x, y: point.y, width: 0, height: 0 });
    onInteraction?.();
  }

  function handlePointerMove(event: ReactPointerEvent<HTMLCanvasElement>): void {
    const drag = dragRef.current;
    if (!drag || drag.pointerId !== event.pointerId) return;
    event.preventDefault();
    setDraft(resolveRect(event, drag));
  }

  function handlePointerUp(event: ReactPointerEvent<HTMLCanvasElement>): void {
    const drag = dragRef.current;
    const canvas = event.currentTarget;
    if (!drag || drag.pointerId !== event.pointerId) return;
    event.preventDefault();
    dragRef.current = null;
    if (canvas.hasPointerCapture?.(event.pointerId)) {
      canvas.releasePointerCapture(event.pointerId);
    }
    const rect = resolveRect(event, drag);
    setDraft(null);
    if (!rect || rect.width <= 0 || rect.height <= 0) {
      if (minCanvasSize > 0) onSelectionTooSmall?.();
      return;
    }
    if (
      minCanvasSize > 0 &&
      (rect.width < minCanvasSize || rect.height < minCanvasSize)
    ) {
      onSelectionTooSmall?.();
      return;
    }
    setHistory((state) => commitRedactionRects(state, [...state.rects, rect]));
    onInteraction?.();
  }

  function cancelDrag(event: ReactPointerEvent<HTMLCanvasElement>): void {
    if (dragRef.current?.pointerId !== event.pointerId) return;
    dragRef.current = null;
    setDraft(null);
  }

  function commitRects(nextRects: RedactionRect[]): void {
    setHistory((state) => commitRedactionRects(state, nextRects));
    onInteraction?.();
  }

  function undo(): void {
    setHistory((state) => undoRedactionRects(state));
    onInteraction?.();
  }

  function reset(): void {
    setHistory(resetRedactionRects());
    setDraft(null);
    onInteraction?.();
  }

  return {
    canvasRef,
    imageRef,
    imageReady,
    loadError,
    rects: history.rects,
    canUndo: history.past.length > 0,
    draft,
    commitRects,
    undo,
    reset,
    pointerHandlers: {
      onPointerDown: handlePointerDown,
      onPointerMove: handlePointerMove,
      onPointerUp: handlePointerUp,
      onPointerCancel: cancelDrag,
      onLostPointerCapture: cancelDrag,
    },
  };
}
