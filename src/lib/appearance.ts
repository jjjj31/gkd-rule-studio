/**
 * 外观控制器与 Android 原生主题桥接适配层。
 * 管理 5 套视觉预设、3 档明暗模式、2 档字号、Material You 动态壁纸色注入、
 * 系统栏着色同步与显式本地/原生键值持久化（禁止打 Storage.prototype 补丁）。
 */

export type ThemePresetId =
  | "m3-sky"
  | "workspace"
  | "ai-studio"
  | "material-you"
  | "cyberpunk";

export type ColorModePreference = "system" | "light" | "dark";
export type ResolvedColorMode = "light" | "dark";
export type FontScale = "standard" | "large";

export interface AppearanceState {
  preset: ThemePresetId;
  colorMode: ColorModePreference;
  fontScale: FontScale;
}

export interface DynamicColorPalette {
  supported?: boolean;
  accent1_100?: string;
  accent1_200?: string;
  accent1_600?: string;
  accent1_700?: string;
  accent1_800?: string;
  accent1_900?: string;
  neutral1_10?: string;
  neutral1_50?: string;
  neutral1_100?: string;
  neutral1_800?: string;
  neutral1_900?: string;
}

export interface ThemePresetMeta {
  id: ThemePresetId;
  name: string;
  subtitle: string;
  swatch: string;
  darkOnly: boolean;
}

export interface SystemBarAppearance {
  surfaceBgHex: string;
  navBarBgHex: string;
  lightStatusIcons: boolean;
  lightNavIcons: boolean;
}

export interface NativeThemeChangedPayload {
  isSystemDark?: boolean;
  dynamicColors?: DynamicColorPalette | string | null;
}

export interface ResolvedAppearance {
  state: AppearanceState;
  resolvedMode: ResolvedColorMode;
  dynamicColors: DynamicColorPalette | null;
  systemBar: SystemBarAppearance;
}

export interface GkdThemeAndroidBridge {
  isSystemDarkMode?: () => boolean;
  getDynamicColors?: () => string | null;
  setSystemBarAppearance?: (
    surfaceBgHex: string,
    navBarBgHex: string,
    lightStatusIcons: boolean,
    lightNavIcons: boolean,
  ) => void;
  getNativeUiPref?: (key: string) => string | null;
  setNativeUiPref?: (key: string, value: string) => void;
  removeNativeUiPref?: (key: string) => void;
}

declare global {
  interface Window {
    __GkdNativeThemeChanged?: (payload?: NativeThemeChangedPayload | null) => void;
  }
}

export const APPEARANCE_STORAGE_KEYS = {
  preset: "gkd_appearance_preset",
  mode: "gkd_appearance_mode",
  font: "gkd_appearance_font",
  surfaceBg: "gkd_appearance_surface_bg",
  navBg: "gkd_appearance_nav_bg",
  lightIcons: "gkd_appearance_light_icons",
} as const;

export const DEFAULT_APPEARANCE_STATE: AppearanceState = {
  preset: "m3-sky",
  colorMode: "system",
  fontScale: "standard",
};

export const THEME_PRESETS: readonly ThemePresetMeta[] = [
  {
    id: "m3-sky",
    name: "Material 3 晴空",
    subtitle: "Pixel / Gemini 柔和色阶",
    swatch: "#0B57D0",
    darkOnly: false,
  },
  {
    id: "workspace",
    name: "Google Workspace",
    subtitle: "1px 细描边 · 高密度工具",
    swatch: "#1A73E8",
    darkOnly: false,
  },
  {
    id: "ai-studio",
    name: "Google AI Studio",
    subtitle: "极简中性灰 · 代码优先",
    swatch: "#2C2F35",
    darkOnly: false,
  },
  {
    id: "material-you",
    name: "Material You 动态色",
    subtitle: "Android 12+ 壁纸随动",
    swatch: "#256A4D",
    darkOnly: false,
  },
  {
    id: "cyberpunk",
    name: "经典赛博",
    subtitle: "原版青光斜切角 · 固定深色",
    swatch: "#00F0FF",
    darkOnly: true,
  },
] as const;

export const DYNAMIC_COLOR_CSS_VARS = [
  "--gkd-my-bg",
  "--gkd-my-surface",
  "--gkd-my-surface-2",
  "--gkd-my-surface-3",
  "--gkd-my-nav-bg",
  "--gkd-my-nav-indicator",
  "--gkd-my-nav-indicator-fg",
  "--gkd-my-border",
  "--gkd-my-border-strong",
  "--gkd-my-primary",
  "--gkd-my-on-primary",
  "--gkd-my-primary-soft",
  "--gkd-my-on-primary-soft",
  "--gkd-my-code-bg",
  "--gkd-my-code-fg",
  "--gkd-my-input-bg",
  "--gkd-my-brand-bg",
  "--gkd-my-brand-fg",
] as const;

const PRESET_BAR_COLORS: Record<
  ThemePresetId,
  Record<ResolvedColorMode, { surfaceBgHex: string; navBarBgHex: string }>
> = {
  "m3-sky": {
    light: { surfaceBgHex: "#f7f9fc", navBarBgHex: "#f0f4f9" },
    dark: { surfaceBgHex: "#111318", navBarBgHex: "#181b21" },
  },
  workspace: {
    light: { surfaceBgHex: "#f8f9fa", navBarBgHex: "#ffffff" },
    dark: { surfaceBgHex: "#17181a", navBarBgHex: "#202124" },
  },
  "ai-studio": {
    light: { surfaceBgHex: "#fafafa", navBarBgHex: "#ffffff" },
    dark: { surfaceBgHex: "#131314", navBarBgHex: "#17181a" },
  },
  "material-you": {
    light: { surfaceBgHex: "#f4faf6", navBarBgHex: "#edf6f0" },
    dark: { surfaceBgHex: "#0f1512", navBarBgHex: "#151c19" },
  },
  cyberpunk: {
    light: { surfaceBgHex: "#070a10", navBarBgHex: "#0a0f17" },
    dark: { surfaceBgHex: "#070a10", navBarBgHex: "#0a0f17" },
  },
};

const SAGE_DYNAMIC_FALLBACK = {
  accent1_100: "#c5f0d8",
  accent1_200: "#8cd6b4",
  accent1_600: "#256a4d",
  accent1_700: "#104f37",
  accent1_800: "#003824",
  accent1_900: "#052115",
  neutral1_10: "#fbfefc",
  neutral1_50: "#f4faf6",
  neutral1_100: "#e8f3ec",
  neutral1_800: "#202a25",
  neutral1_900: "#0f1512",
} as const;

type AppearanceListener = (resolved: ResolvedAppearance) => void;

const VALID_PRESETS = new Set<ThemePresetId>([
  "m3-sky",
  "workspace",
  "ai-studio",
  "material-you",
  "cyberpunk",
]);
const VALID_MODES = new Set<ColorModePreference>(["system", "light", "dark"]);
const VALID_FONTS = new Set<FontScale>(["standard", "large"]);

let currentState: AppearanceState = { ...DEFAULT_APPEARANCE_STATE };
let lastResolvedAppearance: ResolvedAppearance | null = null;
let lastBridgeSystemDark: boolean | null = null;
let pushedSystemDark: boolean | null = null;
let pushedDynamicColors: DynamicColorPalette | null | undefined = undefined;
let activeCleanup: (() => void) | null = null;
const listeners = new Set<AppearanceListener>();

export function isThemePresetId(value: unknown): value is ThemePresetId {
  return typeof value === "string" && VALID_PRESETS.has(value as ThemePresetId);
}

export function isColorModePreference(value: unknown): value is ColorModePreference {
  return typeof value === "string" && VALID_MODES.has(value as ColorModePreference);
}

export function isFontScale(value: unknown): value is FontScale {
  return typeof value === "string" && VALID_FONTS.has(value as FontScale);
}

function getThemeBridge(): GkdThemeAndroidBridge | undefined {
  if (typeof window === "undefined") return undefined;
  return window.GkdAndroidBridge as GkdThemeAndroidBridge | undefined;
}

function getSafeLocalStorage(): Storage | undefined {
  if (typeof window === "undefined") return undefined;
  try {
    return window.localStorage;
  } catch {
    return undefined;
  }
}

function normalizeHexColor(value: unknown): string | null {
  if (typeof value !== "string") return null;
  const trimmed = value.trim();
  if (/^#[0-9a-fA-F]{6}$/.test(trimmed)) {
    return trimmed.toLowerCase();
  }
  if (/^#[0-9a-fA-F]{8}$/.test(trimmed)) {
    return `#${trimmed.slice(3).toLowerCase()}`;
  }
  return null;
}

function hexToRgb(hex: string): [number, number, number] {
  const normalized = normalizeHexColor(hex) ?? "#000000";
  const intVal = Number.parseInt(normalized.slice(1), 16);
  return [(intVal >> 16) & 255, (intVal >> 8) & 255, intVal & 255];
}

function mixHex(hexA: string, hexB: string, weightB: number): string {
  const [r1, g1, b1] = hexToRgb(hexA);
  const [r2, g2, b2] = hexToRgb(hexB);
  const w = Math.max(0, Math.min(1, weightB));
  const r = Math.round(r1 * (1 - w) + r2 * w);
  const g = Math.round(g1 * (1 - w) + g2 * w);
  const b = Math.round(b1 * (1 - w) + b2 * w);
  return `#${((1 << 24) + (r << 16) + (g << 8) + b).toString(16).slice(1)}`;
}

function hexToRgba(hex: string, alpha: number): string {
  const [r, g, b] = hexToRgb(hex);
  return `rgba(${r}, ${g}, ${b}, ${alpha})`;
}

/**
 * 解析 Android 12+ 动态壁纸色 JSON 或对象。
 * 仅在 supported === true 且至少包含有效色值时返回规范化对象，否则返回 null。
 */
export function parseDynamicColorsJson(
  raw: string | DynamicColorPalette | null | undefined,
): DynamicColorPalette | null {
  if (!raw) return null;
  let parsed: unknown = raw;
  if (typeof raw === "string") {
    const trimmed = raw.trim();
    if (!trimmed) return null;
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      return null;
    }
  }
  if (typeof parsed !== "object" || parsed === null) return null;
  const obj = parsed as Record<string, unknown>;
  if (obj.supported !== true) return null;

  const keys = [
    "accent1_100",
    "accent1_200",
    "accent1_600",
    "accent1_700",
    "accent1_800",
    "accent1_900",
    "neutral1_10",
    "neutral1_50",
    "neutral1_100",
    "neutral1_800",
    "neutral1_900",
  ] as const;

  const result: DynamicColorPalette = { supported: true };
  let validCount = 0;
  for (const key of keys) {
    const hex = normalizeHexColor(obj[key]);
    if (hex) {
      result[key] = hex;
      validCount += 1;
    }
  }
  if (validCount === 0) return null;
  return result;
}

/**
 * 构建 Material You 动态壁纸色的 `--gkd-my-*` CSS 变量映射。
 */
export function buildMaterialYouCssVars(
  resolvedMode: ResolvedColorMode,
  dynamicColors: DynamicColorPalette | null,
): Record<(typeof DYNAMIC_COLOR_CSS_VARS)[number], string> | null {
  if (!dynamicColors || dynamicColors.supported !== true) return null;

  const p = {
    accent1_100: dynamicColors.accent1_100 ?? SAGE_DYNAMIC_FALLBACK.accent1_100,
    accent1_200: dynamicColors.accent1_200 ?? SAGE_DYNAMIC_FALLBACK.accent1_200,
    accent1_600: dynamicColors.accent1_600 ?? SAGE_DYNAMIC_FALLBACK.accent1_600,
    accent1_700: dynamicColors.accent1_700 ?? SAGE_DYNAMIC_FALLBACK.accent1_700,
    accent1_800: dynamicColors.accent1_800 ?? SAGE_DYNAMIC_FALLBACK.accent1_800,
    accent1_900: dynamicColors.accent1_900 ?? SAGE_DYNAMIC_FALLBACK.accent1_900,
    neutral1_10: dynamicColors.neutral1_10 ?? SAGE_DYNAMIC_FALLBACK.neutral1_10,
    neutral1_50: dynamicColors.neutral1_50 ?? SAGE_DYNAMIC_FALLBACK.neutral1_50,
    neutral1_100: dynamicColors.neutral1_100 ?? SAGE_DYNAMIC_FALLBACK.neutral1_100,
    neutral1_800: dynamicColors.neutral1_800 ?? SAGE_DYNAMIC_FALLBACK.neutral1_800,
    neutral1_900: dynamicColors.neutral1_900 ?? SAGE_DYNAMIC_FALLBACK.neutral1_900,
  };

  if (resolvedMode === "light") {
    return {
      "--gkd-my-bg": p.neutral1_50,
      "--gkd-my-surface": p.neutral1_10,
      "--gkd-my-surface-2": p.neutral1_100,
      "--gkd-my-surface-3": mixHex(p.neutral1_100, p.neutral1_800, 0.08),
      "--gkd-my-nav-bg": mixHex(p.neutral1_50, p.neutral1_10, 0.35),
      "--gkd-my-nav-indicator": p.accent1_100,
      "--gkd-my-nav-indicator-fg": p.accent1_900,
      "--gkd-my-border": hexToRgba(p.accent1_700, 0.14),
      "--gkd-my-border-strong": hexToRgba(p.accent1_700, 0.28),
      "--gkd-my-primary": p.accent1_600,
      "--gkd-my-on-primary": "#ffffff",
      "--gkd-my-primary-soft": p.accent1_100,
      "--gkd-my-on-primary-soft": p.accent1_900,
      "--gkd-my-code-bg": p.neutral1_100,
      "--gkd-my-code-fg": p.accent1_900,
      "--gkd-my-input-bg": p.neutral1_100,
      "--gkd-my-brand-bg": p.accent1_100,
      "--gkd-my-brand-fg": p.accent1_900,
    };
  }

  return {
    "--gkd-my-bg": p.neutral1_900,
    "--gkd-my-surface": mixHex(p.neutral1_900, p.neutral1_800, 0.55),
    "--gkd-my-surface-2": p.neutral1_800,
    "--gkd-my-surface-3": mixHex(p.neutral1_800, p.neutral1_100, 0.12),
    "--gkd-my-nav-bg": mixHex(p.neutral1_900, p.neutral1_800, 0.35),
    "--gkd-my-nav-indicator": p.accent1_700,
    "--gkd-my-nav-indicator-fg": p.accent1_100,
    "--gkd-my-border": hexToRgba(p.accent1_200, 0.14),
    "--gkd-my-border-strong": hexToRgba(p.accent1_200, 0.28),
    "--gkd-my-primary": p.accent1_200,
    "--gkd-my-on-primary": p.accent1_800,
    "--gkd-my-primary-soft": p.accent1_700,
    "--gkd-my-on-primary-soft": p.accent1_100,
    "--gkd-my-code-bg": p.neutral1_900,
    "--gkd-my-code-fg": p.accent1_200,
    "--gkd-my-input-bg": p.neutral1_800,
    "--gkd-my-brand-bg": p.accent1_700,
    "--gkd-my-brand-fg": p.accent1_100,
  };
}

/**
 * 显式读取外观键值：优先读取 localStorage；缺失时从原生桥恢复并回写 localStorage。
 */
export function readNativeBackedUiPref(key: string): string | null {
  const storage = getSafeLocalStorage();
  if (storage) {
    try {
      const localVal = storage.getItem(key);
      if (typeof localVal === "string" && localVal.length > 0) {
        return localVal;
      }
    } catch {
      // 忽略受限存储异常，继续回退原生桥
    }
  }

  const bridge = getThemeBridge();
  if (typeof bridge?.getNativeUiPref === "function") {
    try {
      // 必须以 bridge 为接收者直接调用方法
      const nativeVal = bridge.getNativeUiPref(key);
      if (typeof nativeVal === "string" && nativeVal.length > 0) {
        if (storage) {
          try {
            storage.setItem(key, nativeVal);
          } catch {
            // 忽略回写失败
          }
        }
        return nativeVal;
      }
    } catch {
      // 忽略旧版或异常原生桥
    }
  }
  return null;
}

/**
 * 显式写入外观键值：同时写入 localStorage 与可选原生桥。
 */
export function writeNativeBackedUiPref(key: string, value: string): void {
  const storage = getSafeLocalStorage();
  if (storage) {
    try {
      storage.setItem(key, value);
    } catch {
      // 忽略受限存储异常
    }
  }

  const bridge = getThemeBridge();
  if (typeof bridge?.setNativeUiPref === "function") {
    try {
      // 必须以 bridge 为接收者直接调用方法
      bridge.setNativeUiPref(key, value);
    } catch {
      // 忽略异常原生桥
    }
  }
}

/**
 * 检测系统是否处于暗色模式：优先调用原生桥 `bridge.isSystemDarkMode()`，
 * 无原生桥时回退 `window.matchMedia("(prefers-color-scheme: dark)")`。
 */
export function isSystemDarkMode(): boolean {
  const bridge = getThemeBridge();
  if (typeof bridge?.isSystemDarkMode === "function") {
    try {
      // 必须以 bridge 为接收者直接调用方法
      const bridgeDark = Boolean(bridge.isSystemDarkMode());
      if (lastBridgeSystemDark !== null && bridgeDark !== lastBridgeSystemDark) {
        lastBridgeSystemDark = bridgeDark;
        pushedSystemDark = null;
        return bridgeDark;
      }
      lastBridgeSystemDark = bridgeDark;
      if (pushedSystemDark !== null) {
        return pushedSystemDark;
      }
      return bridgeDark;
    } catch {
      // 原生调用异常时继续回退
    }
  }

  if (pushedSystemDark !== null) {
    return pushedSystemDark;
  }

  if (typeof window !== "undefined" && typeof window.matchMedia === "function") {
    try {
      return Boolean(window.matchMedia("(prefers-color-scheme: dark)")?.matches);
    } catch {
      return false;
    }
  }
  return false;
}

/**
 * 计算实际生效的明暗模式。`cyberpunk` 始终锁定 `"dark"`。
 */
export function resolveColorMode(
  preset: ThemePresetId,
  colorMode: ColorModePreference,
  systemDark: boolean,
): ResolvedColorMode {
  if (preset === "cyberpunk") return "dark";
  if (colorMode === "light" || colorMode === "dark") return colorMode;
  return systemDark ? "dark" : "light";
}

/**
 * 计算当前预设与明暗模式对应的 Android 系统栏底色与图标明暗标志。
 */
export function resolveSystemBarAppearance(
  preset: ThemePresetId,
  resolvedMode: ResolvedColorMode,
  dynamicColors: DynamicColorPalette | null = null,
): SystemBarAppearance {
  if (preset === "cyberpunk") {
    return {
      surfaceBgHex: PRESET_BAR_COLORS.cyberpunk.dark.surfaceBgHex,
      navBarBgHex: PRESET_BAR_COLORS.cyberpunk.dark.navBarBgHex,
      lightStatusIcons: false,
      lightNavIcons: false,
    };
  }

  const lightIcons = resolvedMode === "light";
  if (preset === "material-you" && dynamicColors?.supported) {
    const vars = buildMaterialYouCssVars(resolvedMode, dynamicColors);
    if (vars) {
      return {
        surfaceBgHex: vars["--gkd-my-bg"],
        navBarBgHex: vars["--gkd-my-nav-bg"],
        lightStatusIcons: lightIcons,
        lightNavIcons: lightIcons,
      };
    }
  }

  const presetColors = PRESET_BAR_COLORS[preset][resolvedMode];
  return {
    surfaceBgHex: presetColors.surfaceBgHex,
    navBarBgHex: presetColors.navBarBgHex,
    lightStatusIcons: lightIcons,
    lightNavIcons: lightIcons,
  };
}

function readDynamicColorsFromBridge(): DynamicColorPalette | null {
  if (pushedDynamicColors !== undefined) {
    return pushedDynamicColors;
  }
  const bridge = getThemeBridge();
  if (typeof bridge?.getDynamicColors !== "function") return null;
  try {
    // 必须以 bridge 为接收者直接调用方法
    return parseDynamicColorsJson(bridge.getDynamicColors());
  } catch {
    return null;
  }
}

export function loadAppearanceState(): AppearanceState {
  const rawPreset = readNativeBackedUiPref(APPEARANCE_STORAGE_KEYS.preset);
  const rawMode = readNativeBackedUiPref(APPEARANCE_STORAGE_KEYS.mode);
  const rawFont = readNativeBackedUiPref(APPEARANCE_STORAGE_KEYS.font);

  return {
    preset: isThemePresetId(rawPreset) ? rawPreset : DEFAULT_APPEARANCE_STATE.preset,
    colorMode: isColorModePreference(rawMode) ? rawMode : DEFAULT_APPEARANCE_STATE.colorMode,
    fontScale: isFontScale(rawFont) ? rawFont : DEFAULT_APPEARANCE_STATE.fontScale,
  };
}

export function saveAppearanceState(
  state: AppearanceState,
  systemBar: SystemBarAppearance,
): void {
  writeNativeBackedUiPref(APPEARANCE_STORAGE_KEYS.preset, state.preset);
  // 切到经典赛博时不得覆写用户保存的 colorMode 偏好
  writeNativeBackedUiPref(APPEARANCE_STORAGE_KEYS.mode, state.colorMode);
  writeNativeBackedUiPref(APPEARANCE_STORAGE_KEYS.font, state.fontScale);
  writeNativeBackedUiPref(APPEARANCE_STORAGE_KEYS.surfaceBg, systemBar.surfaceBgHex);
  writeNativeBackedUiPref(APPEARANCE_STORAGE_KEYS.navBg, systemBar.navBarBgHex);
  writeNativeBackedUiPref(
    APPEARANCE_STORAGE_KEYS.lightIcons,
    systemBar.lightStatusIcons ? "1" : "0",
  );
}

function syncDocumentRoot(
  state: AppearanceState,
  resolvedMode: ResolvedColorMode,
  dynamicVars: Record<(typeof DYNAMIC_COLOR_CSS_VARS)[number], string> | null,
  surfaceBgHex: string,
): void {
  if (typeof document === "undefined" || !document.documentElement) return;
  const root = document.documentElement;
  if (root.dataset) {
    root.dataset.preset = state.preset;
    root.dataset.mode = resolvedMode;
    root.dataset.font = state.fontScale;
  }
  if (root.style) {
    root.style.colorScheme = resolvedMode;
    root.style.background = surfaceBgHex;
    if (dynamicVars) {
      for (const prop of DYNAMIC_COLOR_CSS_VARS) {
        root.style.setProperty(prop, dynamicVars[prop]);
      }
    } else {
      for (const prop of DYNAMIC_COLOR_CSS_VARS) {
        root.style.removeProperty(prop);
      }
    }
  }
}

function syncNativeSystemBar(systemBar: SystemBarAppearance): void {
  const bridge = getThemeBridge();
  if (typeof bridge?.setSystemBarAppearance !== "function") return;
  try {
    // 必须以 bridge 为接收者直接调用方法
    bridge.setSystemBarAppearance(
      systemBar.surfaceBgHex,
      systemBar.navBarBgHex,
      systemBar.lightStatusIcons,
      systemBar.lightNavIcons,
    );
  } catch {
    // 忽略异常原生桥
  }
}

function notifyListeners(resolved: ResolvedAppearance): void {
  for (const listener of listeners) {
    try {
      listener(resolved);
    } catch {
      // 单个监听者报错不影响其余监听者
    }
  }
}

export interface ApplyAppearanceOptions {
  persist?: boolean;
  syncSystemBar?: boolean;
}

/**
 * 将外观配置应用到文档根属性、Material You 动态色变量、原生系统栏与持久化存储。
 */
export function applyAppearance(
  patch?: Partial<AppearanceState>,
  options: ApplyAppearanceOptions = {},
): ResolvedAppearance {
  const nextState: AppearanceState = {
    preset: isThemePresetId(patch?.preset) ? patch.preset : currentState.preset,
    colorMode: isColorModePreference(patch?.colorMode) ? patch.colorMode : currentState.colorMode,
    fontScale: isFontScale(patch?.fontScale) ? patch.fontScale : currentState.fontScale,
  };
  currentState = nextState;

  const systemDark = isSystemDarkMode();
  const resolvedMode = resolveColorMode(nextState.preset, nextState.colorMode, systemDark);
  const dynamicColors =
    nextState.preset === "material-you" ? readDynamicColorsFromBridge() : null;
  const dynamicVars =
    nextState.preset === "material-you"
      ? buildMaterialYouCssVars(resolvedMode, dynamicColors)
      : null;
  const systemBar = resolveSystemBarAppearance(nextState.preset, resolvedMode, dynamicColors);

  syncDocumentRoot(nextState, resolvedMode, dynamicVars, systemBar.surfaceBgHex);

  if (options.syncSystemBar !== false) {
    syncNativeSystemBar(systemBar);
  }

  if (options.persist !== false) {
    saveAppearanceState(nextState, systemBar);
  }

  const resolved: ResolvedAppearance = {
    state: { ...nextState },
    resolvedMode,
    dynamicColors,
    systemBar,
  };
  lastResolvedAppearance = resolved;
  notifyListeners(resolved);
  return resolved;
}

export function getAppearanceState(): AppearanceState {
  return { ...currentState };
}

export function getResolvedAppearance(): ResolvedAppearance {
  if (lastResolvedAppearance) return lastResolvedAppearance;
  return applyAppearance(currentState, { persist: false, syncSystemBar: false });
}

export function setThemePreset(preset: ThemePresetId): ResolvedAppearance {
  return applyAppearance({ preset });
}

export function setColorMode(colorMode: ColorModePreference): ResolvedAppearance {
  // 经典赛博锁定深色：忽略明暗切换，保护用户已保存的 colorMode 偏好
  if (currentState.preset === "cyberpunk") return getResolvedAppearance();
  return applyAppearance({ colorMode });
}

export function setFontScale(fontScale: FontScale): ResolvedAppearance {
  return applyAppearance({ fontScale });
}

export function subscribeAppearance(listener: AppearanceListener): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/**
 * 在挂载前同步初始化外观控制器，并订阅原生 `uiMode` 推送与浏览器 `matchMedia` 变更。
 * 返回清理函数用于解除订阅。
 */
export function initAppearance(): () => void {
  if (activeCleanup) {
    activeCleanup();
    activeCleanup = null;
  }

  lastBridgeSystemDark = null;
  pushedSystemDark = null;
  pushedDynamicColors = undefined;

  const loaded = loadAppearanceState();
  currentState = loaded;
  applyAppearance(loaded, { persist: true, syncSystemBar: true });

  const cleanups: Array<() => void> = [];

  if (typeof window !== "undefined") {
    const previousNativeHandler = window.__GkdNativeThemeChanged;
    const nativeHandler = (payload?: NativeThemeChangedPayload | null): void => {
      if (payload && typeof payload.isSystemDark === "boolean") {
        pushedSystemDark = payload.isSystemDark;
      }
      if (payload && "dynamicColors" in payload) {
        pushedDynamicColors =
          payload.dynamicColors === null
            ? null
            : parseDynamicColorsJson(payload.dynamicColors);
      }
      applyAppearance(currentState, { persist: true, syncSystemBar: true });
      previousNativeHandler?.(payload);
    };
    window.__GkdNativeThemeChanged = nativeHandler;
    cleanups.push(() => {
      if (window.__GkdNativeThemeChanged === nativeHandler) {
        window.__GkdNativeThemeChanged = previousNativeHandler;
      }
    });

    const hasNativeDarkBridge = typeof getThemeBridge()?.isSystemDarkMode === "function";
    if (!hasNativeDarkBridge && typeof window.matchMedia === "function") {
      try {
        const mql = window.matchMedia("(prefers-color-scheme: dark)");
        if (mql) {
          const onMediaChange = (): void => {
            pushedSystemDark = null;
            applyAppearance(currentState, { persist: true, syncSystemBar: true });
          };
          if (typeof mql.addEventListener === "function") {
            mql.addEventListener("change", onMediaChange);
            cleanups.push(() => mql.removeEventListener("change", onMediaChange));
          } else if (typeof mql.addListener === "function") {
            mql.addListener(onMediaChange);
            cleanups.push(() => mql.removeListener(onMediaChange));
          }
        }
      } catch {
        // 忽略受限环境的 matchMedia 异常
      }
    }
  }

  const cleanup = (): void => {
    for (const fn of cleanups.splice(0)) {
      fn();
    }
    if (activeCleanup === cleanup) {
      activeCleanup = null;
    }
  };
  activeCleanup = cleanup;
  return cleanup;
}
