export type FeedbackCategory = "tool" | "rule" | "feature";

export interface FeedbackRect {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface FeedbackAttachment {
  name: string;
  mimeType: "image/png" | "text/plain" | "application/json" | "application/zip";
  data: string;
}

export interface FeedbackEnvAppearance {
  preset?: string;
  colorMode?: string;
  resolvedMode?: string;
  /** 字号缩放档位（取自 `gkd_appearance_font`，值为 `"standard"` 或 `"large"`；保留 `font` 键名以兼容既有协议）。 */
  font?: string;
}

export interface FeedbackEnvCssSupports {
  flexGap?: boolean;
  inset?: boolean;
  has?: boolean;
  dvh?: boolean;
  overflowClip?: boolean;
}

export interface FeedbackLayoutAuditItem {
  tag: string;
  className: string;
  width: number;
  height: number;
  scrollWidth: number;
  clientWidth: number;
}

export interface FeedbackEnvDiagnostics {
  webViewPackage?: string;
  webViewVersion?: string;
  /** 原生 WebView 主版本号；无法识别时为 `-1`（未知版本）。 */
  webViewMajor?: number;
  /** User-Agent 中的 Chromium 主版本号；无法识别时为 `-1`（未知版本）。 */
  uaChromeMajor?: number;
  viewportWidth?: number;
  viewportHeight?: number;
  devicePixelRatio?: number;
  fontScale?: number;
  densityDpi?: number;
  smallestScreenWidthDp?: number;
  appearance?: FeedbackEnvAppearance;
  cssSupports?: FeedbackEnvCssSupports;
  recentErrors?: string[];
  layoutAudit?: FeedbackLayoutAuditItem[];
}

export interface NativeFeedbackDiagnostics {
  systemVersion?: string;
  lastCrash?: string;
  webViewPackage?: string;
  webViewVersion?: string;
  webViewMajor?: number;
  fontScale?: number;
  densityDpi?: number;
  smallestScreenWidthDp?: number;
}

export interface FeedbackPayload {
  version: 1;
  clientId: string;
  category: FeedbackCategory;
  description: string;
  contact: string;
  context: {
    appVersion: string;
    systemVersion: string;
    gkdVersion: string;
    gkdChannel: string;
    page: string;
    error: string;
    env?: FeedbackEnvDiagnostics;
  };
  attachments: FeedbackAttachment[];
}

export interface FeedbackDraft {
  payload: FeedbackPayload;
  savedAt: number;
}

export interface CollectFeedbackEnvOptions {
  nativeDiagnostics?: NativeFeedbackDiagnostics | null;
  userAgent?: string;
  viewportWidth?: number;
  viewportHeight?: number;
  devicePixelRatio?: number;
  appearance?: FeedbackEnvAppearance;
  cssSupports?: FeedbackEnvCssSupports;
  recentErrors?: string[];
  layoutAudit?: FeedbackLayoutAuditItem[];
  secrets?: string[];
  sensitiveTexts?: string[];
}

export const MAX_ATTACHMENTS = 4;
export const MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024;
