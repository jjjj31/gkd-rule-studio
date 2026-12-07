import { isValidFeedbackEnv } from "./userFeedbackDiagnostics";
import {
  deleteFeedbackDraftRecord,
  getFeedbackDraftRecord,
  putFeedbackDraftRecord,
} from "./userFeedbackDraftStore";
import {
  MAX_ATTACHMENT_BYTES,
  MAX_ATTACHMENTS,
  type FeedbackAttachment,
  type FeedbackDraft,
  type FeedbackPayload,
} from "./userFeedbackTypes";

export type {
  CollectFeedbackEnvOptions,
  FeedbackAttachment,
  FeedbackCategory,
  FeedbackDraft,
  FeedbackEnvAppearance,
  FeedbackEnvCssSupports,
  FeedbackEnvDiagnostics,
  FeedbackLayoutAuditItem,
  FeedbackPayload,
  FeedbackRect,
  NativeFeedbackDiagnostics,
} from "./userFeedbackTypes";
export {
  redactFeedbackNodes,
  renderRedactedScreenshot,
  sanitizeFeedbackText,
} from "./userFeedbackRedaction";
export {
  collectDomLayoutAudit,
  collectFeedbackEnvDiagnostics,
  detectCssSupports,
  mergeFeedbackSystemVersion,
  parseUaChromeMajor,
} from "./userFeedbackDiagnostics";

const CONFIRMED_FEEDBACK_ENDPOINT =
  "https://120.25.221.144/gkd-feedback/api/feedback";
const DEFAULT_FEEDBACK_ENDPOINT =
  import.meta.env.VITE_USER_FEEDBACK_URL?.trim() || CONFIRMED_FEEDBACK_ENDPOINT;
const REQUEST_TIMEOUT_MS = 20_000;

export async function submitUserFeedback(
  payload: FeedbackPayload,
  endpoint: string = DEFAULT_FEEDBACK_ENDPOINT,
): Promise<{ id: string }> {
  validateFeedbackPayload(payload);
  const target = normalizeEndpoint(endpoint);
  const controller = new AbortController();
  const timeout = globalThis.setTimeout(
    () => controller.abort(),
    REQUEST_TIMEOUT_MS,
  );

  try {
    let response: Response;
    try {
      response = await fetch(target, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Accept: "application/json",
          "Idempotency-Key": payload.clientId,
        },
        body: JSON.stringify(payload),
        signal: controller.signal,
      });
    } catch {
      if (controller.signal.aborted) {
        throw new Error("反馈提交超时，请稍后重试。");
      }
      throw new Error("反馈提交失败，请检查网络后重试。");
    }

    if (!response.ok) {
      if (response.status === 409) {
        throw new Error("该反馈已经提交，请勿重复发送。");
      }
      if (response.status === 429) {
        throw new Error("反馈提交过于频繁，请稍后再试。");
      }
      if (response.status === 413) {
        throw new Error("反馈附件过大，请减小后重试。");
      }
      throw new Error(
        "反馈提交失败（HTTP " + response.status + "），请稍后重试。",
      );
    }

    let result: unknown;
    try {
      result = await response.json();
    } catch {
      if (controller.signal.aborted) {
        throw new Error("反馈提交超时，请稍后重试。");
      }
      throw new Error("反馈服务返回了无效结果，请稍后重试。");
    }
    if (
      !result ||
      typeof result !== "object" ||
      typeof (result as { id?: unknown }).id !== "string" ||
      !(result as { id: string }).id.trim()
    ) {
      throw new Error("反馈服务未确认提交，请稍后重试。");
    }
    return { id: (result as { id: string }).id.trim() };
  } finally {
    globalThis.clearTimeout(timeout);
  }
}

export async function saveFeedbackDraft(draft: FeedbackDraft): Promise<void> {
  validateFeedbackDraft(draft);
  await putFeedbackDraftRecord(draft, {
    unavailable: "当前环境不支持 IndexedDB，无法保存反馈草稿。",
    quota: "IndexedDB 配额不足，反馈草稿未保存。",
    blocked: "浏览器拒绝访问反馈草稿存储，草稿未保存。",
    failed: "反馈草稿保存失败。",
  });
}

export async function loadFeedbackDraft(): Promise<FeedbackDraft | null> {
  const result = await getFeedbackDraftRecord({
    unavailable: "当前环境不支持 IndexedDB，无法读取反馈草稿。",
    quota: "IndexedDB 无法读取反馈草稿。",
    blocked: "浏览器拒绝访问反馈草稿存储，无法读取草稿。",
    failed: "反馈草稿读取失败。",
  });
  if (result == null) {
    return null;
  }
  try {
    validateFeedbackDraft(result as FeedbackDraft);
  } catch {
    throw new Error("反馈草稿已损坏，无法读取；可删除后重试。");
  }
  return result as FeedbackDraft;
}

export async function deleteFeedbackDraft(): Promise<void> {
  await deleteFeedbackDraftRecord({
    unavailable: "当前环境不支持 IndexedDB，无法删除反馈草稿。",
    quota: "IndexedDB 无法删除反馈草稿。",
    blocked: "浏览器拒绝访问反馈草稿存储，无法删除草稿。",
    failed: "反馈草稿删除失败。",
  });
}

export function createFeedbackId(): string {
  const cryptoApi = globalThis.crypto;
  if (typeof cryptoApi?.randomUUID === "function") {
    return cryptoApi.randomUUID();
  }
  if (typeof cryptoApi?.getRandomValues === "function") {
    const bytes = cryptoApi.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6]! & 0x0f) | 0x40;
    bytes[8] = (bytes[8]! & 0x3f) | 0x80;
    const hex = [...bytes]
      .map((value) => value.toString(16).padStart(2, "0"))
      .join("");
    return (
      hex.slice(0, 8) +
      "-" +
      hex.slice(8, 12) +
      "-" +
      hex.slice(12, 16) +
      "-" +
      hex.slice(16, 20) +
      "-" +
      hex.slice(20)
    );
  }
  const random = Math.random().toString(36).slice(2).padEnd(12, "0");
  return "feedback-" + Date.now().toString(36) + "-" + random;
}

function validateFeedbackDraft(draft: FeedbackDraft): void {
  if (
    !isRecord(draft) ||
    !Number.isFinite(draft.savedAt) ||
    draft.savedAt < 0
  ) {
    throw new Error("反馈草稿格式无效，未保存。");
  }
  validateFeedbackPayload(draft.payload, "反馈草稿");
}

function validateFeedbackPayload(
  payload: unknown,
  label = "反馈",
): asserts payload is FeedbackPayload {
  if (!isRecord(payload)) {
    throw new Error(label + "格式无效，未提交。");
  }
  if (!isNonEmptyString(payload.clientId)) {
    throw new Error("反馈缺少唯一提交标识，无法安全重试。");
  }
  if (
    payload.version !== 1 ||
    (payload.category !== "tool" &&
      payload.category !== "rule" &&
      payload.category !== "feature") ||
    typeof payload.description !== "string" ||
    typeof payload.contact !== "string"
  ) {
    throw new Error(label + "格式无效，未提交。");
  }
  if (
    !isRecord(payload.context) ||
    typeof payload.context.appVersion !== "string" ||
    typeof payload.context.systemVersion !== "string" ||
    typeof payload.context.page !== "string" ||
    typeof payload.context.error !== "string" ||
    (payload.context.gkdVersion !== undefined &&
      typeof payload.context.gkdVersion !== "string") ||
    (payload.context.gkdChannel !== undefined &&
      typeof payload.context.gkdChannel !== "string") ||
    (payload.context.env !== undefined &&
      !isValidFeedbackEnv(payload.context.env))
  ) {
    throw new Error(label + "上下文格式无效，未提交。");
  }
  if (!Array.isArray(payload.attachments)) {
    throw new Error(label + "附件格式无效，未提交。");
  }
  if (payload.attachments.length > MAX_ATTACHMENTS) {
    throw new Error("反馈附件不能超过 4 个。");
  }
  let totalBytes = 0;
  for (const attachment of payload.attachments) {
    if (
      !isRecord(attachment) ||
      !isNonEmptyString(attachment.name) ||
      !["image/png", "text/plain", "application/json", "application/zip"].includes(
        String(attachment.mimeType),
      ) ||
      typeof attachment.data !== "string"
    ) {
      throw new Error("反馈附件类型不受支持。");
    }
    totalBytes += attachmentByteLength(
      attachment as unknown as FeedbackAttachment,
    );
    if (totalBytes > MAX_ATTACHMENT_BYTES) {
      throw new Error("反馈附件总大小不能超过 8 MiB。");
    }
  }
}

function attachmentByteLength(attachment: FeedbackAttachment): number {
  const data = attachment.data.replace(/^data:[^,]*,/, "");
  const decodedLength = base64DecodedLength(data);
  if (decodedLength === null) {
    throw new Error("反馈附件必须是有效 base64 数据。");
  }
  return decodedLength;
}

function base64DecodedLength(value: string): number | null {
  if (value.length % 4 !== 0 || !/^[A-Za-z0-9+/]*={0,2}$/.test(value)) {
    return null;
  }
  const padding = value.endsWith("==") ? 2 : value.endsWith("=") ? 1 : 0;
  return (value.length * 3) / 4 - padding;
}

function normalizeEndpoint(endpoint: string): string {
  const target = endpoint.trim() || DEFAULT_FEEDBACK_ENDPOINT;
  let url: URL;
  try {
    url = new URL(target);
  } catch {
    throw new Error("反馈提交地址无效。");
  }
  if (url.protocol !== "https:" && url.protocol !== "http:") {
    throw new Error("反馈提交地址必须使用 HTTP 或 HTTPS。");
  }
  if (url.protocol === "http:" && !isLocalHttpHost(url.hostname)) {
    throw new Error("生产反馈地址必须使用 HTTPS；HTTP 仅允许本机测试。");
  }
  return url.toString();
}

function isLocalHttpHost(hostname: string): boolean {
  const host = hostname.toLowerCase();
  return (
    host === "localhost" ||
    host.endsWith(".localhost") ||
    host === "127.0.0.1" ||
    host === "::1" ||
    host === "[::1]"
  );
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

function isNonEmptyString(value: unknown): value is string {
  return typeof value === "string" && Boolean(value.trim());
}
