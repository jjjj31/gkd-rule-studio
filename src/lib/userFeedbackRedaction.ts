import type {
  ParsedGkdSnapshot,
  SnapshotNodeAttr,
} from "../types/gkdSnapshot";
import { redactSecrets } from "./secretRedaction";
import {
  MAX_ATTACHMENT_BYTES,
  type FeedbackRect,
} from "./userFeedbackTypes";

const REDACTED = "[REDACTED]";
const HIDDEN_PLACEHOLDER = "[已隐藏]";
const MAX_SCREENSHOT_PIXELS = 12_000_000;
const MAX_SCREENSHOT_DIMENSION = 8_192;
const IMAGE_LOAD_TIMEOUT_MS = 15_000;

export function sanitizeFeedbackText(
  text: string,
  secrets: string[] = [],
  sensitiveTexts: string[] = [],
): string {
  return redactSecrets(text, { secrets: [...secrets, ...sensitiveTexts] });
}

export function redactFeedbackNodes(
  snapshot: ParsedGkdSnapshot,
  rects: FeedbackRect[],
  hiddenNodeIds: number[],
  secrets: string[] = [],
  sensitiveTexts: string[] = [],
): { nodes: unknown[]; sensitiveTexts: string[] } {
  const hiddenIds = new Set(hiddenNodeIds.filter(Number.isFinite));
  const sensitive = uniqueTexts([...secrets, ...sensitiveTexts]);
  const sensitiveSet = new Set(sensitive);

  for (const node of snapshot.nodes) {
    if (
      hiddenIds.has(node.id) ||
      rects.some((rect) => intersectsNode(rect, node.attr))
    ) {
      for (const value of sensitiveNodeValues(node.attr)) {
        sensitiveSet.add(value);
      }
    }
  }

  const allSensitive = [...sensitiveSet];

  const nodes = snapshot.nodes.map((node) => {
    const hideNode =
      hiddenIds.has(node.id) ||
      rects.some((rect) => intersectsNode(rect, node.attr)) ||
      sensitiveNodeValues(node.attr).some((value) =>
        allSensitive.some((needle) => value.includes(needle)),
      );
    return {
      id: node.id,
      pid: node.pid,
      idQf: node.idQf,
      textQf: node.textQf,
      children: [...node.children],
      attr: sanitizeNodeAttr(node.attr, secrets, allSensitive, hideNode),
    };
  });

  return { nodes, sensitiveTexts: allSensitive };
}

export async function renderRedactedScreenshot(
  sourceUrl: string,
  rects: FeedbackRect[],
): Promise<string> {
  if (typeof Image === "undefined" || typeof document === "undefined") {
    throw new Error("当前环境无法处理截图。");
  }

  const image = await loadScreenshot(sourceUrl);
  const width = image.naturalWidth;
  const height = image.naturalHeight;
  if (
    !Number.isInteger(width) ||
    !Number.isInteger(height) ||
    width <= 0 ||
    height <= 0
  ) {
    throw new Error("截图尺寸无效。");
  }
  if (
    width > MAX_SCREENSHOT_DIMENSION ||
    height > MAX_SCREENSHOT_DIMENSION ||
    width * height > MAX_SCREENSHOT_PIXELS
  ) {
    throw new Error("截图像素尺寸过大，请缩小后重试。");
  }

  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const context = canvas.getContext("2d", { alpha: false });
  if (!context) {
    throw new Error("当前环境无法创建截图画布。");
  }

  context.globalAlpha = 1;
  context.globalCompositeOperation = "source-over";
  context.fillStyle = "#000000";
  context.drawImage(image, 0, 0, width, height);
  for (const rect of rects) {
    const clipped = clipRect(rect, width, height);
    if (clipped) {
      context.fillRect(
        clipped.left,
        clipped.top,
        clipped.right - clipped.left,
        clipped.bottom - clipped.top,
      );
    }
  }

  const blob = await canvasToBlob(canvas);
  if (blob.size > MAX_ATTACHMENT_BYTES) {
    throw new Error("处理后的截图超过 8 MiB，请缩小后重试。");
  }
  return bytesToBase64(new Uint8Array(await blob.arrayBuffer()));
}

function uniqueTexts(values: string[]): string[] {
  return [
    ...new Set(
      values
        .map((value) => value.trim())
        .filter(
          (value) =>
            Boolean(value) && value !== REDACTED && value !== HIDDEN_PLACEHOLDER,
        ),
    ),
  ];
}

function sensitiveNodeValues(attr: SnapshotNodeAttr): string[] {
  return uniqueTexts([
    attr.text ?? "",
    attr.desc ?? "",
    attr.id ?? "",
    attr.vid ?? "",
  ]);
}

function sanitizeNodeAttr(
  attr: SnapshotNodeAttr,
  secrets: string[],
  sensitiveTexts: string[],
  hideSensitiveFields: boolean,
): SnapshotNodeAttr {
  const sanitize = (value: string | null): string | null =>
    value === null ? null : sanitizeFeedbackText(value, secrets, sensitiveTexts);
  return {
    id: hideSensitiveFields ? null : sanitize(attr.id),
    vid: hideSensitiveFields ? null : sanitize(attr.vid),
    name: sanitizeFeedbackText(attr.name, secrets, sensitiveTexts),
    text: hideSensitiveFields ? null : sanitize(attr.text),
    desc: hideSensitiveFields ? null : sanitize(attr.desc),
    clickable: attr.clickable,
    focusable: attr.focusable,
    checkable: attr.checkable,
    checked: attr.checked,
    editable: attr.editable,
    longClickable: attr.longClickable,
    visibleToUser: attr.visibleToUser,
    left: attr.left,
    top: attr.top,
    right: attr.right,
    bottom: attr.bottom,
    width: attr.width,
    height: attr.height,
    childCount: attr.childCount,
    index: attr.index,
    depth: attr.depth,
  };
}

function intersectsNode(rect: FeedbackRect, attr: SnapshotNodeAttr): boolean {
  if (
    !Number.isFinite(rect.x) ||
    !Number.isFinite(rect.y) ||
    !Number.isFinite(rect.width) ||
    !Number.isFinite(rect.height)
  ) {
    return false;
  }
  const left = Math.min(rect.x, rect.x + rect.width);
  const right = Math.max(rect.x, rect.x + rect.width);
  const top = Math.min(rect.y, rect.y + rect.height);
  const bottom = Math.max(rect.y, rect.y + rect.height);
  return (
    attr.left <= right &&
    attr.right >= left &&
    attr.top <= bottom &&
    attr.bottom >= top
  );
}

async function loadScreenshot(sourceUrl: string): Promise<HTMLImageElement> {
  const image = new Image();
  return new Promise((resolve, reject) => {
    const timeout = globalThis.setTimeout(() => {
      image.onload = null;
      image.onerror = null;
      reject(new Error("截图加载超时，请重试。"));
    }, IMAGE_LOAD_TIMEOUT_MS);
    image.onload = () => {
      globalThis.clearTimeout(timeout);
      resolve(image);
    };
    image.onerror = () => {
      globalThis.clearTimeout(timeout);
      reject(new Error("截图加载失败，请重试。"));
    };
    image.src = sourceUrl;
  });
}

function clipRect(
  rect: FeedbackRect,
  width: number,
  height: number,
): { left: number; top: number; right: number; bottom: number } | null {
  if (
    !Number.isFinite(rect.x) ||
    !Number.isFinite(rect.y) ||
    !Number.isFinite(rect.width) ||
    !Number.isFinite(rect.height)
  ) {
    return null;
  }
  const left = Math.max(0, Math.floor(Math.min(rect.x, rect.x + rect.width)));
  const right = Math.min(
    width,
    Math.ceil(Math.max(rect.x, rect.x + rect.width)),
  );
  const top = Math.max(0, Math.floor(Math.min(rect.y, rect.y + rect.height)));
  const bottom = Math.min(
    height,
    Math.ceil(Math.max(rect.y, rect.y + rect.height)),
  );
  return right > left && bottom > top ? { left, top, right, bottom } : null;
}

function canvasToBlob(canvas: HTMLCanvasElement): Promise<Blob> {
  return new Promise((resolve, reject) => {
    canvas.toBlob((blob) => {
      if (!blob) {
        reject(new Error("截图转换失败，请重试。"));
        return;
      }
      resolve(blob);
    }, "image/png");
  });
}

function bytesToBase64(bytes: Uint8Array): string {
  if (typeof btoa !== "function") {
    throw new Error("当前环境无法编码截图。");
  }
  let binary = "";
  const chunkSize = 0x8000;
  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + chunkSize));
  }
  return btoa(binary);
}
