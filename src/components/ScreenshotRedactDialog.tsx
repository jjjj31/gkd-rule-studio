/**
 * 截图打码/导出弹窗。
 * 用 canvas 显示快照截图原图（画布尺寸 = 图片 natural 尺寸，CSS 等比缩小显示），
 * 拖拽框选后把区域填黑；导出只生成本地 PNG，绝不回写 GKD 里的快照。
 */
import { useEffect, useState } from "react";
import { ChevronLeft, Download, RotateCcw, Undo2, X } from "lucide-react";
import type { ParsedGkdSnapshot } from "../types/gkdSnapshot";
import {
  lockRedactDocumentScroll,
  rectFromPoints,
  useRedactionCanvas,
  type RedactionRect,
  type RedactScrollLockTarget,
} from "./useRedactionCanvas";
import "./ScreenshotRedactDialog.css";

export interface ScreenshotRedactDialogProps {
  snapshot: ParsedGkdSnapshot;
  onClose: () => void;
}

/** 画布坐标系（截图原始像素）下的一个打码矩形。 */
export type RedactRect = RedactionRect;
export { lockRedactDocumentScroll, rectFromPoints };
export type { RedactScrollLockTarget };

/** 小于这个尺寸的框选视为误触（画布原始像素）。 */
const MIN_REDACT_SIZE = 4;
export const REDACT_EXPORT_SUBMITTED_MESSAGE =
  "已提交本地导出，请留意系统保存提示";

export function RedactStatusToast({
  status,
  tone,
  onDismiss,
}: {
  status: string;
  tone: "ok" | "error";
  onDismiss: () => void;
}) {
  return (
    <div
      className={`redact-toast${tone === "error" ? " redact-toast-error" : ""}`}
    >
      <p
        className={
          tone === "error"
            ? "redact-status redact-status-error"
            : "redact-status"
        }
        role="status"
      >
        {status}
      </p>
      <button
        type="button"
        className="redact-toast-close"
        aria-label="关闭提示"
        onClick={onDismiss}
      >
        <X size={14} aria-hidden="true" />
      </button>
    </div>
  );
}

export function ScreenshotRedactDialog({
  snapshot,
  onClose,
}: ScreenshotRedactDialogProps) {
  const [status, setStatus] = useState("");
  const [statusTone, setStatusTone] = useState<"ok" | "error">("ok");

  const {
    canvasRef,
    imageReady,
    loadError,
    rects,
    undo: handleUndo,
    reset: handleReset,
    pointerHandlers,
  } = useRedactionCanvas({
    sourceUrl: snapshot.screenshotUrl,
    minCanvasSize: MIN_REDACT_SIZE,
    onSelectionTooSmall: () => {
      setStatusTone("error");
      setStatus("框选区域太小，已忽略");
    },
    onInteraction: () => setStatus(""),
    onEscape: onClose,
    lockScroll: true,
  });

  useEffect(() => {
    setStatus("");
    setStatusTone("ok");
  }, [snapshot.screenshotUrl]);

  function handleExport() {
    const canvas = canvasRef.current;
    if (!canvas || !imageReady || rects.length === 0) return;
    let dataUrl = "";
    try {
      dataUrl = canvas.toDataURL("image/png");
    } catch {
      setStatusTone("error");
      setStatus("导出失败：无法生成 PNG");
      return;
    }

    const fileName = `snapshot-${snapshot.id}-redacted.png`;
    try {
      saveRedactedPngDataUrl(fileName, dataUrl);
      setStatusTone("ok");
      setStatus(REDACT_EXPORT_SUBMITTED_MESSAGE);
    } catch (cause) {
      setStatusTone("error");
      setStatus(cause instanceof Error ? `导出失败：${cause.message}` : "导出失败");
    }
  }

  return (
    <div className="redact-backdrop">
      <div
        className="redact-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="redact-dialog-title"
      >
        <header className="redact-head">
          <button
            type="button"
            className="redact-icon-btn redact-back"
            aria-label="返回"
            onClick={onClose}
          >
            <ChevronLeft size={19} aria-hidden="true" />
          </button>
          <div className="redact-head-text">
            <h2 id="redact-dialog-title" className="redact-title">
              编辑截图
            </h2>
            <p className="redact-note">仅本地导出，不会修改 GKD 内的快照</p>
          </div>
          <button
            type="button"
            className="redact-icon-btn redact-close"
            aria-label="关闭截图编辑"
            onClick={onClose}
          >
            <X size={18} aria-hidden="true" />
          </button>
        </header>

        <div className="redact-stage">
          <canvas
            ref={canvasRef}
            className="redact-canvas"
            hidden={Boolean(loadError)}
            aria-label="快照截图，拖拽框选需要打码的区域"
            {...pointerHandlers}
          />
          {!imageReady && !loadError ? (
            <p className="redact-empty">截图加载中…</p>
          ) : null}
          {loadError ? <p className="redact-empty">{loadError}</p> : null}
        </div>

        <p className="redact-hint">
          在截图上拖拽框选敏感区域，松手后填充黑色。已打码 {rects.length} 块。
        </p>
        {status ? (
          <RedactStatusToast
            status={status}
            tone={statusTone}
            onDismiss={() => setStatus("")}
          />
        ) : null}

        <footer className="redact-actions">
          <button
            type="button"
            className="redact-btn"
            disabled={!imageReady || rects.length === 0}
            onClick={handleUndo}
          >
            <Undo2 size={16} aria-hidden="true" />
            <span>撤销上一块</span>
          </button>
          <button
            type="button"
            className="redact-btn"
            disabled={!imageReady || rects.length === 0}
            onClick={handleReset}
          >
            <RotateCcw size={16} aria-hidden="true" />
            <span>重置</span>
          </button>
          <button
            type="button"
            className="redact-btn redact-btn-primary"
            disabled={!imageReady || rects.length === 0}
            onClick={handleExport}
          >
            <Download size={16} aria-hidden="true" />
            <span>导出</span>
          </button>
        </footer>
      </div>
    </div>
  );
}

export function saveRedactedPngDataUrl(fileName: string, dataUrl: string): void {
  const comma = dataUrl.indexOf(",");
  if (comma < 0) {
    throw new Error("无效的图片数据");
  }
  const base64 = dataUrl.slice(comma + 1);
  const bridge = typeof window !== "undefined" ? window.GkdAndroidBridge : undefined;
  if (bridge?.saveFile) {
    // 必须以 bridge.saveFile(...) 形式调用：单独取出函数引用会丢失注入对象的 this。
    bridge.saveFile(fileName, "image/png", base64);
    return;
  }
  const anchor = document.createElement("a");
  anchor.href = dataUrl;
  anchor.download = fileName;
  anchor.rel = "noopener";
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
}

export default ScreenshotRedactDialog;
