import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, describe, expect, it } from "vitest";
import type { ParsedGkdSnapshot } from "../types/gkdSnapshot";
import {
  REDACT_EXPORT_SUBMITTED_MESSAGE,
  RedactStatusToast,
  ScreenshotRedactDialog,
  lockRedactDocumentScroll,
  rectFromPoints,
  saveRedactedPngDataUrl,
} from "./ScreenshotRedactDialog";

function makeSnapshot(screenshotUrl = "blob:test-screenshot"): ParsedGkdSnapshot {
  return {
    id: 1786809355977,
    sourceName: "test-snapshot",
    appId: "com.example.app",
    activityId: "com.example.app.MainActivity",
    screenWidth: 1080,
    screenHeight: 2400,
    isLandscape: false,
    appInfo: { id: "com.example.app", name: "示例应用", versionName: "1.0" },
    nodes: [],
    nodeById: new Map(),
    screenshotUrl,
  };
}

describe("ScreenshotRedactDialog", () => {
  const originalWindow = (globalThis as { window?: unknown }).window;

  afterEach(() => {
    (globalThis as { window?: unknown }).window = originalWindow;
  });

  it("renders accessible dialog shell with undo, reset, and export actions", () => {
    const html = renderToStaticMarkup(
      createElement(ScreenshotRedactDialog, {
        snapshot: makeSnapshot(),
        onClose: () => {},
      }),
    );
    expect(html).toContain('role="dialog"');
    expect(html).toContain("编辑截图");
    expect(html).toContain("仅本地导出，不会修改 GKD 内的快照");
    expect(html).toContain("撤销上一块");
    expect(html).toContain("重置");
    expect(html).toContain("导出");
    expect(html).not.toContain("redact-status");
  });

  it("keeps export disabled until an image is ready and at least one redaction exists", () => {
    const html = renderToStaticMarkup(
      createElement(ScreenshotRedactDialog, {
        snapshot: makeSnapshot(),
        onClose: () => {},
      }),
    );
    const exportStart = html.indexOf("redact-btn-primary");
    expect(exportStart).toBeGreaterThan(-1);
    const exportButton = html.slice(
      html.lastIndexOf("<button", exportStart),
      html.indexOf("</button>", exportStart),
    );
    expect(exportButton).toContain("disabled");
  });

  it("renders the status as a closable floating toast outside document flow", () => {
    const html = renderToStaticMarkup(
      createElement(RedactStatusToast, {
        status: REDACT_EXPORT_SUBMITTED_MESSAGE,
        tone: "ok",
        onDismiss: () => {},
      }),
    );
    expect(html).toContain('class="redact-toast"');
    expect(html).toContain('role="status"');
    expect(html).toContain('aria-label="关闭提示"');
    expect(html).toContain(REDACT_EXPORT_SUBMITTED_MESSAGE);
  });

  it("locks html and body scrolling and restores their exact inline styles", () => {
    const html = {
      style: { overflow: "auto", overscrollBehavior: "contain" },
    };
    const body = {
      style: { overflow: "scroll", overscrollBehavior: "auto" },
    };
    const unlock = lockRedactDocumentScroll({ documentElement: html, body });

    expect(html.style).toEqual({
      overflow: "hidden",
      overscrollBehavior: "none",
    });
    expect(body.style).toEqual({
      overflow: "hidden",
      overscrollBehavior: "none",
    });

    unlock();
    expect(html.style).toEqual({
      overflow: "auto",
      overscrollBehavior: "contain",
    });
    expect(body.style).toEqual({
      overflow: "scroll",
      overscrollBehavior: "auto",
    });
  });

  it("normalizes drag coordinates regardless of drag direction", () => {
    expect(rectFromPoints(120, 300, 20, 50)).toEqual({
      x: 20,
      y: 50,
      width: 100,
      height: 250,
    });
  });

  it("exports redacted PNG via GkdAndroidBridge.saveFile with receiver binding intact", () => {
    let receiverOk = false;
    let saved: [string, string, string] | null = null;
    const bridge: NonNullable<Window["GkdAndroidBridge"]> = {
      saveFile(this: unknown, fileName: string, mimeType: string, base64: string) {
        receiverOk = this === bridge;
        saved = [fileName, mimeType, base64];
      },
    };
    (globalThis as { window?: unknown }).window = { GkdAndroidBridge: bridge };

    saveRedactedPngDataUrl(
      "snapshot-1786809355977-redacted.png",
      "data:image/png;base64,ZmFrZS1wbmc=",
    );

    expect(receiverOk).toBe(true);
    expect(saved).toEqual([
      "snapshot-1786809355977-redacted.png",
      "image/png",
      "ZmFrZS1wbmc=",
    ]);
  });

  it("throws on malformed dataUrl before touching the bridge", () => {
    expect(() =>
      saveRedactedPngDataUrl("snapshot-1-redacted.png", "not-a-data-url"),
    ).toThrow("无效的图片数据");
  });
});
