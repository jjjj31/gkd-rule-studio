import envContract from "../../server/feedback/app/context_env_contract.json";
import { sanitizeFeedbackText } from "./userFeedbackRedaction";
import type {
  CollectFeedbackEnvOptions,
  FeedbackEnvAppearance,
  FeedbackEnvCssSupports,
  FeedbackEnvDiagnostics,
  FeedbackLayoutAuditItem,
  NativeFeedbackDiagnostics,
} from "./userFeedbackTypes";

const ENV_LIMITS = envContract.limits;
const MAX_ENV_JSON_BYTES = envContract.maxEnvJsonBytes;
const MAX_RECENT_ERRORS = envContract.maxRecentErrors;
const MAX_RECENT_ERROR_LENGTH = envContract.maxRecentErrorLength;
const MAX_LAYOUT_AUDIT_ITEMS = envContract.maxLayoutAuditItems;
const ENV_APPEARANCE_MAX_TEXT_LENGTH = envContract.appearanceMaxTextLength;
const ENV_ALLOWED_KEYS = new Set<string>(envContract.allowedKeys);
const ENV_APPEARANCE_KEYS = new Set<string>(envContract.appearanceKeys);
const ENV_CSS_SUPPORTS_KEYS = new Set<string>(envContract.cssSupportsKeys);
const ENV_LAYOUT_AUDIT_KEYS = new Set<string>(envContract.layoutAuditKeys);

export function parseUaChromeMajor(userAgent: string): number | undefined {
  if (typeof userAgent !== "string" || !userAgent) return undefined;
  const match = /(?:Chrome|Chromium)\/(\d{1,4})/i.exec(userAgent);
  if (!match) return undefined;
  const major = Number.parseInt(match[1], 10);
  return Number.isInteger(major) && major > 0 && major <= 10_000 ? major : undefined;
}

export function mergeFeedbackSystemVersion(
  initialUserAgent: string,
  nativeDiagnostics: NativeFeedbackDiagnostics | null | undefined,
): string {
  const safeUa = (initialUserAgent || "").trim().slice(0, 500);
  const nativeSystem = (nativeDiagnostics?.systemVersion || "").trim();
  if (!nativeSystem) {
    return safeUa;
  }
  const webViewVersion = (nativeDiagnostics?.webViewVersion || "").trim();
  if (webViewVersion) {
    return `${nativeSystem} · WebView ${webViewVersion}`.slice(0, 500);
  }
  const nativeMajor = nativeDiagnostics?.webViewMajor;
  if (
    typeof nativeMajor === "number" &&
    Number.isInteger(nativeMajor) &&
    nativeMajor > 0
  ) {
    return `${nativeSystem} · Chrome/${nativeMajor}`.slice(0, 500);
  }
  const uaMajor = parseUaChromeMajor(safeUa);
  if (uaMajor !== undefined) {
    return `${nativeSystem} · Chrome/${uaMajor}`.slice(0, 500);
  }
  return nativeSystem.slice(0, 500);
}

export function detectCssSupports(): FeedbackEnvCssSupports {
  if (typeof CSS === "undefined" || typeof CSS.supports !== "function") {
    return {};
  }
  const safeCheck = (fn: () => boolean): boolean => {
    try {
      return Boolean(fn());
    } catch {
      return false;
    }
  };
  return {
    flexGap: safeCheck(
      () => CSS.supports("display", "flex") && CSS.supports("gap", "1px"),
    ),
    inset: safeCheck(() => CSS.supports("inset", "0")),
    has: safeCheck(() => CSS.supports("selector(:has(*))")),
    dvh: safeCheck(() => CSS.supports("height", "100dvh")),
    overflowClip: safeCheck(() => CSS.supports("overflow-x", "clip")),
  };
}

/**
 * 扫描当前页面的零宽/省略号截断元素，仅记录标签名、类名与像素尺寸，绝不读取或返回任何文本内容。
 */
export function collectDomLayoutAudit(
  doc?: Document | null,
): FeedbackLayoutAuditItem[] {
  if (!doc || typeof doc.querySelectorAll !== "function") return [];
  const win = doc.defaultView;
  if (!win || typeof win.getComputedStyle !== "function") return [];

  const isRendered = (el: Element): boolean => {
    let cur: Element | null = el;
    while (cur) {
      const style = win.getComputedStyle(cur);
      if (style.display === "none" || style.visibility === "hidden") return false;
      cur = cur.parentElement;
    }
    return true;
  };

  const items: FeedbackLayoutAuditItem[] = [];
  const all = doc.querySelectorAll("*");
  for (let i = 0; i < all.length && items.length < MAX_LAYOUT_AUDIT_ITEMS; i += 1) {
    const el = all[i];
    if (!el || el.closest?.(".user-feedback-backdrop")) continue;
    const tag = el.tagName ? el.tagName.toLowerCase() : "";
    if (
      !tag ||
      tag === "html" ||
      tag === "head" ||
      tag === "body" ||
      tag === "script" ||
      tag === "style" ||
      tag === "meta" ||
      tag === "link" ||
      tag === "title" ||
      tag === "svg" ||
      tag === "path"
    ) {
      continue;
    }
    // 仅检测是否包含可见文本节点，绝不保存或上报任何文本内容。
    let hasOwnText = false;
    const children = el.childNodes;
    for (let c = 0; c < children.length; c += 1) {
      const child = children[c];
      if (
        child.nodeType === 3 &&
        child.nodeValue &&
        child.nodeValue.trim().length > 0
      ) {
        hasOwnText = true;
        break;
      }
    }
    if (!hasOwnText) continue;
    if (!isRendered(el)) continue;

    const style = win.getComputedStyle(el);
    const rect = el.getBoundingClientRect();
    const zeroSize = rect.width <= 0.5 || rect.height <= 0.5;
    const ellipsisTruncated =
      style.textOverflow === "ellipsis" &&
      (style.overflowX === "hidden" || style.overflowX === "clip") &&
      el.scrollWidth > el.clientWidth + 1;
    if (!zeroSize && !ellipsisTruncated) continue;

    const rawClass =
      typeof el.className === "string"
        ? el.className.trim().replace(/\s+/g, " ")
        : "";
    items.push({
      tag: tag.slice(0, 40),
      className: rawClass.slice(0, 120),
      width: Math.max(0, Math.round(rect.width)),
      height: Math.max(0, Math.round(rect.height)),
      scrollWidth: Math.max(0, Math.round(el.scrollWidth)),
      clientWidth: Math.max(0, Math.round(el.clientWidth)),
    });
  }
  return items;
}

export function collectFeedbackEnvDiagnostics(
  options: CollectFeedbackEnvOptions,
): FeedbackEnvDiagnostics {
  const env: FeedbackEnvDiagnostics = {};
  const native = options.nativeDiagnostics;
  const secrets = options.secrets ?? [];
  const sensitiveTexts = options.sensitiveTexts ?? [];

  if (native?.webViewPackage && native.webViewPackage.trim()) {
    env.webViewPackage = native.webViewPackage
      .trim()
      .slice(0, ENV_LIMITS.webViewPackageMaxLength);
  }
  if (native?.webViewVersion && native.webViewVersion.trim()) {
    env.webViewVersion = native.webViewVersion
      .trim()
      .slice(0, ENV_LIMITS.webViewVersionMaxLength);
  }
  if (
    typeof native?.webViewMajor === "number" &&
    Number.isInteger(native.webViewMajor) &&
    native.webViewMajor >= ENV_LIMITS.webViewMajorMin &&
    native.webViewMajor <= ENV_LIMITS.webViewMajorMax
  ) {
    env.webViewMajor = native.webViewMajor;
  }
  const uaChromeMajor = parseUaChromeMajor(options.userAgent ?? "");
  if (uaChromeMajor !== undefined) {
    env.uaChromeMajor = uaChromeMajor;
  }
  if (
    isFiniteInRange(
      options.viewportWidth,
      ENV_LIMITS.viewportMin,
      ENV_LIMITS.viewportMax,
    )
  ) {
    env.viewportWidth = Math.round(options.viewportWidth);
  }
  if (
    isFiniteInRange(
      options.viewportHeight,
      ENV_LIMITS.viewportMin,
      ENV_LIMITS.viewportMax,
    )
  ) {
    env.viewportHeight = Math.round(options.viewportHeight);
  }
  if (
    isFiniteInRange(
      options.devicePixelRatio,
      ENV_LIMITS.devicePixelRatioMin,
      ENV_LIMITS.devicePixelRatioMax,
    )
  ) {
    env.devicePixelRatio = Math.round(options.devicePixelRatio * 100) / 100;
  }
  if (
    isFiniteInRange(
      native?.fontScale,
      ENV_LIMITS.fontScaleMin,
      ENV_LIMITS.fontScaleMax,
    ) &&
    native!.fontScale! > 0
  ) {
    env.fontScale = Math.round(native!.fontScale! * 1000) / 1000;
  }
  if (
    typeof native?.densityDpi === "number" &&
    Number.isInteger(native.densityDpi) &&
    native.densityDpi > ENV_LIMITS.densityDpiMin &&
    native.densityDpi <= ENV_LIMITS.densityDpiMax
  ) {
    env.densityDpi = native.densityDpi;
  }
  if (
    typeof native?.smallestScreenWidthDp === "number" &&
    Number.isInteger(native.smallestScreenWidthDp) &&
    native.smallestScreenWidthDp > ENV_LIMITS.smallestScreenWidthDpMin &&
    native.smallestScreenWidthDp <= ENV_LIMITS.smallestScreenWidthDpMax
  ) {
    env.smallestScreenWidthDp = native.smallestScreenWidthDp;
  }

  if (options.appearance) {
    const app: FeedbackEnvAppearance = {};
    if (
      typeof options.appearance.preset === "string" &&
      options.appearance.preset.trim()
    ) {
      app.preset = options.appearance.preset
        .trim()
        .slice(0, ENV_APPEARANCE_MAX_TEXT_LENGTH);
    }
    if (
      typeof options.appearance.colorMode === "string" &&
      options.appearance.colorMode.trim()
    ) {
      app.colorMode = options.appearance.colorMode
        .trim()
        .slice(0, ENV_APPEARANCE_MAX_TEXT_LENGTH);
    }
    if (
      typeof options.appearance.resolvedMode === "string" &&
      options.appearance.resolvedMode.trim()
    ) {
      app.resolvedMode = options.appearance.resolvedMode
        .trim()
        .slice(0, ENV_APPEARANCE_MAX_TEXT_LENGTH);
    }
    if (
      typeof options.appearance.font === "string" &&
      options.appearance.font.trim()
    ) {
      app.font = options.appearance.font
        .trim()
        .slice(0, ENV_APPEARANCE_MAX_TEXT_LENGTH);
    }
    if (Object.keys(app).length > 0) {
      env.appearance = app;
    }
  }

  if (options.cssSupports) {
    const supports: FeedbackEnvCssSupports = {};
    for (const key of envContract.cssSupportsKeys as Array<
      keyof FeedbackEnvCssSupports
    >) {
      if (typeof options.cssSupports[key] === "boolean") {
        supports[key] = options.cssSupports[key];
      }
    }
    if (Object.keys(supports).length > 0) {
      env.cssSupports = supports;
    }
  }

  if (Array.isArray(options.recentErrors) && options.recentErrors.length > 0) {
    const cleaned = options.recentErrors
      .filter(
        (item): item is string =>
          typeof item === "string" && item.trim().length > 0,
      )
      .slice(-MAX_RECENT_ERRORS)
      .map((item) =>
        sanitizeFeedbackText(
          item.trim().replace(/\s+/g, " "),
          secrets,
          sensitiveTexts,
        ).slice(0, MAX_RECENT_ERROR_LENGTH),
      );
    if (cleaned.length > 0) {
      env.recentErrors = cleaned;
    }
  }

  if (Array.isArray(options.layoutAudit) && options.layoutAudit.length > 0) {
    const cleanedAudit: FeedbackLayoutAuditItem[] = [];
    const dimMin = ENV_LIMITS.layoutAuditDimensionMin;
    const dimMax = ENV_LIMITS.layoutAuditDimensionMax;
    for (const item of options.layoutAudit.slice(0, MAX_LAYOUT_AUDIT_ITEMS)) {
      if (!item || typeof item.tag !== "string") continue;
      cleanedAudit.push({
        tag: item.tag
          .trim()
          .toLowerCase()
          .slice(0, ENV_LIMITS.layoutAuditTagMaxLength),
        className: sanitizeFeedbackText(
          (item.className || "").trim().replace(/\s+/g, " "),
          secrets,
          sensitiveTexts,
        ).slice(0, ENV_LIMITS.layoutAuditClassNameMaxLength),
        width: clampNumber(item.width, dimMin, dimMax),
        height: clampNumber(item.height, dimMin, dimMax),
        scrollWidth: clampNumber(item.scrollWidth, dimMin, dimMax),
        clientWidth: clampNumber(item.clientWidth, dimMin, dimMax),
      });
    }
    if (cleanedAudit.length > 0) {
      env.layoutAudit = cleanedAudit;
    }
  }

  // 保底确保 env JSON 序列化后不超过 4096 字节。
  while (utf8ByteLength(JSON.stringify(env)) > MAX_ENV_JSON_BYTES) {
    if (env.layoutAudit && env.layoutAudit.length > 0) {
      env.layoutAudit = env.layoutAudit.slice(0, -1);
      if (env.layoutAudit.length === 0) delete env.layoutAudit;
      continue;
    }
    if (env.recentErrors && env.recentErrors.length > 0) {
      env.recentErrors = env.recentErrors.slice(1);
      if (env.recentErrors.length === 0) delete env.recentErrors;
      continue;
    }
    break;
  }

  return env;
}

export function isValidFeedbackEnv(
  value: unknown,
): value is FeedbackEnvDiagnostics {
  if (!isRecord(value)) return false;
  for (const key of Object.keys(value)) {
    if (!ENV_ALLOWED_KEYS.has(key)) return false;
  }
  if (
    value.webViewPackage !== undefined &&
    (typeof value.webViewPackage !== "string" ||
      value.webViewPackage.length > ENV_LIMITS.webViewPackageMaxLength)
  ) {
    return false;
  }
  if (
    value.webViewVersion !== undefined &&
    (typeof value.webViewVersion !== "string" ||
      value.webViewVersion.length > ENV_LIMITS.webViewVersionMaxLength)
  ) {
    return false;
  }
  if (
    value.webViewMajor !== undefined &&
    !isIntInRange(
      value.webViewMajor,
      ENV_LIMITS.webViewMajorMin,
      ENV_LIMITS.webViewMajorMax,
    )
  ) {
    return false;
  }
  if (
    value.uaChromeMajor !== undefined &&
    !isIntInRange(
      value.uaChromeMajor,
      ENV_LIMITS.uaChromeMajorMin,
      ENV_LIMITS.uaChromeMajorMax,
    )
  ) {
    return false;
  }
  if (
    value.viewportWidth !== undefined &&
    !isFiniteInRange(
      value.viewportWidth,
      ENV_LIMITS.viewportMin,
      ENV_LIMITS.viewportMax,
    )
  ) {
    return false;
  }
  if (
    value.viewportHeight !== undefined &&
    !isFiniteInRange(
      value.viewportHeight,
      ENV_LIMITS.viewportMin,
      ENV_LIMITS.viewportMax,
    )
  ) {
    return false;
  }
  if (
    value.devicePixelRatio !== undefined &&
    !isFiniteInRange(
      value.devicePixelRatio,
      ENV_LIMITS.devicePixelRatioMin,
      ENV_LIMITS.devicePixelRatioMax,
    )
  ) {
    return false;
  }
  if (
    value.fontScale !== undefined &&
    !isFiniteInRange(
      value.fontScale,
      ENV_LIMITS.fontScaleMin,
      ENV_LIMITS.fontScaleMax,
    )
  ) {
    return false;
  }
  if (
    value.densityDpi !== undefined &&
    !isIntInRange(
      value.densityDpi,
      ENV_LIMITS.densityDpiMin,
      ENV_LIMITS.densityDpiMax,
    )
  ) {
    return false;
  }
  if (
    value.smallestScreenWidthDp !== undefined &&
    !isIntInRange(
      value.smallestScreenWidthDp,
      ENV_LIMITS.smallestScreenWidthDpMin,
      ENV_LIMITS.smallestScreenWidthDpMax,
    )
  ) {
    return false;
  }
  if (value.appearance !== undefined) {
    if (!isRecord(value.appearance)) return false;
    for (const [key, item] of Object.entries(value.appearance)) {
      if (!ENV_APPEARANCE_KEYS.has(key)) return false;
      if (
        typeof item !== "string" ||
        item.length > ENV_APPEARANCE_MAX_TEXT_LENGTH
      ) {
        return false;
      }
    }
  }
  if (value.cssSupports !== undefined) {
    if (!isRecord(value.cssSupports)) return false;
    for (const [key, item] of Object.entries(value.cssSupports)) {
      if (!ENV_CSS_SUPPORTS_KEYS.has(key)) return false;
      if (typeof item !== "boolean") return false;
    }
  }
  if (value.recentErrors !== undefined) {
    if (
      !Array.isArray(value.recentErrors) ||
      value.recentErrors.length > MAX_RECENT_ERRORS
    ) {
      return false;
    }
    for (const item of value.recentErrors) {
      if (typeof item !== "string" || item.length > MAX_RECENT_ERROR_LENGTH) {
        return false;
      }
    }
  }
  if (value.layoutAudit !== undefined) {
    if (
      !Array.isArray(value.layoutAudit) ||
      value.layoutAudit.length > MAX_LAYOUT_AUDIT_ITEMS
    ) {
      return false;
    }
    for (const item of value.layoutAudit) {
      if (!isRecord(item)) return false;
      const keys = Object.keys(item);
      if (keys.length !== ENV_LAYOUT_AUDIT_KEYS.size) return false;
      for (const key of keys) {
        if (!ENV_LAYOUT_AUDIT_KEYS.has(key)) return false;
      }
      if (
        typeof item.tag !== "string" ||
        item.tag.length > ENV_LIMITS.layoutAuditTagMaxLength
      ) {
        return false;
      }
      if (
        typeof item.className !== "string" ||
        item.className.length > ENV_LIMITS.layoutAuditClassNameMaxLength
      ) {
        return false;
      }
      if (
        !isFiniteInRange(
          item.width,
          ENV_LIMITS.layoutAuditDimensionMin,
          ENV_LIMITS.layoutAuditDimensionMax,
        ) ||
        !isFiniteInRange(
          item.height,
          ENV_LIMITS.layoutAuditDimensionMin,
          ENV_LIMITS.layoutAuditDimensionMax,
        ) ||
        !isFiniteInRange(
          item.scrollWidth,
          ENV_LIMITS.layoutAuditDimensionMin,
          ENV_LIMITS.layoutAuditDimensionMax,
        ) ||
        !isFiniteInRange(
          item.clientWidth,
          ENV_LIMITS.layoutAuditDimensionMin,
          ENV_LIMITS.layoutAuditDimensionMax,
        )
      ) {
        return false;
      }
    }
  }
  try {
    return utf8ByteLength(JSON.stringify(value)) <= MAX_ENV_JSON_BYTES;
  } catch {
    return false;
  }
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

function isFiniteInRange(
  value: unknown,
  min: number,
  max: number,
): value is number {
  return (
    typeof value === "number" &&
    Number.isFinite(value) &&
    value >= min &&
    value <= max
  );
}

function isIntInRange(
  value: unknown,
  min: number,
  max: number,
): value is number {
  return (
    typeof value === "number" &&
    Number.isInteger(value) &&
    value >= min &&
    value <= max
  );
}

function clampNumber(value: unknown, min: number, max: number): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return min;
  return Math.min(max, Math.max(min, Math.round(value)));
}

function utf8ByteLength(value: string): number {
  if (typeof TextEncoder !== "undefined") {
    return new TextEncoder().encode(value).length;
  }
  return value.length * 3;
}
