import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  APPEARANCE_STORAGE_KEYS,
  DEFAULT_APPEARANCE_STATE,
  DYNAMIC_COLOR_CSS_VARS,
  THEME_PRESETS,
  initAppearance,
  parseDynamicColorsJson,
  setColorMode,
  setFontScale,
  setThemePreset,
  subscribeAppearance,
  type NativeThemeChangedPayload,
} from "./appearance";

function createMemoryStorage(): Storage {
  const map = new Map<string, string>();
  return {
    get length() {
      return map.size;
    },
    clear() {
      map.clear();
    },
    getItem(key: string) {
      return map.has(key) ? map.get(key)! : null;
    },
    key(index: number) {
      return Array.from(map.keys())[index] ?? null;
    },
    removeItem(key: string) {
      map.delete(key);
    },
    setItem(key: string, value: string) {
      map.set(key, String(value));
    },
  };
}

function createFakeDocument() {
  const inlineProps = new Map<string, string>();
  let colorScheme = "";
  const dataset: Record<string, string> = {};
  const style = {
    get colorScheme() {
      return colorScheme;
    },
    set colorScheme(value: string) {
      colorScheme = value;
    },
    setProperty(name: string, value: string) {
      inlineProps.set(name, value);
    },
    removeProperty(name: string) {
      const prev = inlineProps.get(name) ?? "";
      inlineProps.delete(name);
      return prev;
    },
    getPropertyValue(name: string) {
      return inlineProps.get(name) ?? "";
    },
  };
  return {
    documentElement: {
      dataset,
      style,
    },
    inlineProps,
  };
}

interface StrictBridgeOptions {
  systemDark?: boolean;
  dynamicColorsRaw?: string | null;
  nativePrefs?: Record<string, string>;
}

/**
 * 严格还原真机 Android WebView `addJavascriptInterface` 注入对象约束：
 * 所有方法必须以 `bridge` 本身为 `this` 调用，一旦解构调用立即抛异常。
 */
function createStrictAndroidBridge(options: StrictBridgeOptions = {}) {
  let systemDark = options.systemDark ?? false;
  let dynamicColorsRaw = options.dynamicColorsRaw ?? "";
  const nativePrefs = new Map<string, string>(Object.entries(options.nativePrefs ?? {}));
  const systemBarCalls: Array<{
    surfaceBgHex: string;
    navBarBgHex: string;
    lightStatusIcons: boolean;
    lightNavIcons: boolean;
  }> = [];

  const bridge: Record<string, unknown> = {};

  function assertInjected(this: unknown, name: string): void {
    if (this !== bridge) {
      throw new Error(
        `Error invoking ${name}: Java bridge method can't be invoked on a non-injected object`,
      );
    }
  }

  bridge.isSystemDarkMode = function (this: unknown): boolean {
    assertInjected.call(this, "isSystemDarkMode");
    return systemDark;
  };

  bridge.getDynamicColors = function (this: unknown): string | null {
    assertInjected.call(this, "getDynamicColors");
    return dynamicColorsRaw;
  };

  bridge.setSystemBarAppearance = function (
    this: unknown,
    surfaceBgHex: string,
    navBarBgHex: string,
    lightStatusIcons: boolean,
    lightNavIcons: boolean,
  ): void {
    assertInjected.call(this, "setSystemBarAppearance");
    systemBarCalls.push({
      surfaceBgHex,
      navBarBgHex,
      lightStatusIcons,
      lightNavIcons,
    });
  };

  bridge.getNativeUiPref = function (this: unknown, key: string): string {
    assertInjected.call(this, "getNativeUiPref");
    return nativePrefs.get(key) ?? "";
  };

  bridge.setNativeUiPref = function (this: unknown, key: string, value: string): void {
    assertInjected.call(this, "setNativeUiPref");
    nativePrefs.set(key, String(value));
  };

  bridge.removeNativeUiPref = function (this: unknown, key: string): void {
    assertInjected.call(this, "removeNativeUiPref");
    nativePrefs.delete(key);
  };

  return {
    bridge,
    nativePrefs,
    systemBarCalls,
    setSystemDark(value: boolean) {
      systemDark = value;
    },
    setDynamicColorsRaw(value: string | null) {
      dynamicColorsRaw = value ?? "";
    },
  };
}

let cleanupFn: (() => void) | null = null;
let fakeDoc: ReturnType<typeof createFakeDocument>;
let storage: Storage;

beforeEach(() => {
  fakeDoc = createFakeDocument();
  storage = createMemoryStorage();
  vi.stubGlobal("document", fakeDoc);
  vi.stubGlobal("window", {
    localStorage: storage,
  });
});

afterEach(() => {
  cleanupFn?.();
  cleanupFn = null;
  vi.unstubAllGlobals();
});

describe("THEME_PRESETS 与默认外观", () => {
  it("暴露 5 套预设元数据且默认启用 m3-sky / system / standard", () => {
    expect(THEME_PRESETS.map((p) => p.id)).toEqual([
      "m3-sky",
      "workspace",
      "ai-studio",
      "material-you",
      "cyberpunk",
    ]);
    expect(THEME_PRESETS.find((p) => p.id === "cyberpunk")?.darkOnly).toBe(true);
    expect(THEME_PRESETS.filter((p) => !p.darkOnly)).toHaveLength(4);
    expect(DEFAULT_APPEARANCE_STATE).toEqual({
      preset: "m3-sky",
      colorMode: "system",
      fontScale: "standard",
    });

    cleanupFn = initAppearance();
    expect(fakeDoc.documentElement.dataset).toEqual({
      preset: "m3-sky",
      mode: "light",
      font: "standard",
    });
    expect(fakeDoc.documentElement.style.colorScheme).toBe("light");
  });

  it("支持 5 套预设切换及两档字号切换", () => {
    cleanupFn = initAppearance();

    setThemePreset("workspace");
    expect(fakeDoc.documentElement.dataset.preset).toBe("workspace");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.surfaceBg)).toBe("#f8f9fa");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.navBg)).toBe("#ffffff");

    setThemePreset("ai-studio");
    setColorMode("dark");
    expect(fakeDoc.documentElement.dataset.preset).toBe("ai-studio");
    expect(fakeDoc.documentElement.dataset.mode).toBe("dark");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.surfaceBg)).toBe("#131314");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.navBg)).toBe("#17181a");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.lightIcons)).toBe("0");

    setFontScale("large");
    expect(fakeDoc.documentElement.dataset.font).toBe("large");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.font)).toBe("large");
  });
});

describe("经典赛博锁定深色且保留原明暗偏好", () => {
  it("切到 cyberpunk 锁深色，切回 Google 预设后立即恢复原偏好", () => {
    const strict = createStrictAndroidBridge({ systemDark: false });
    vi.stubGlobal("window", {
      localStorage: storage,
      GkdAndroidBridge: strict.bridge,
    });

    cleanupFn = initAppearance();
    setColorMode("light");
    expect(fakeDoc.documentElement.dataset.mode).toBe("light");

    const cyberResolved = setThemePreset("cyberpunk");
    expect(cyberResolved.resolvedMode).toBe("dark");
    expect(cyberResolved.state.colorMode).toBe("light");
    expect(fakeDoc.documentElement.dataset.preset).toBe("cyberpunk");
    expect(fakeDoc.documentElement.dataset.mode).toBe("dark");
    expect(fakeDoc.documentElement.style.colorScheme).toBe("dark");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.mode)).toBe("light");
    expect(strict.nativePrefs.get(APPEARANCE_STORAGE_KEYS.mode)).toBe("light");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.lightIcons)).toBe("0");
    expect(strict.systemBarCalls.at(-1)).toEqual({
      surfaceBgHex: "#070a10",
      navBarBgHex: "#0a0f17",
      lightStatusIcons: false,
      lightNavIcons: false,
    });

    const backResolved = setThemePreset("m3-sky");
    expect(backResolved.resolvedMode).toBe("light");
    expect(fakeDoc.documentElement.dataset.mode).toBe("light");
    expect(strict.systemBarCalls.at(-1)).toEqual({
      surfaceBgHex: "#f7f9fc",
      navBarBgHex: "#f0f4f9",
      lightStatusIcons: true,
      lightNavIcons: true,
    });
  });

  it("赛博期间调用 setColorMode(dark) 被忽略，切回后仍恢复 light", () => {
    const strict = createStrictAndroidBridge({ systemDark: false });
    vi.stubGlobal("window", {
      localStorage: storage,
      GkdAndroidBridge: strict.bridge,
    });

    cleanupFn = initAppearance();
    setColorMode("light");
    setThemePreset("cyberpunk");
    const ignored = setColorMode("dark");
    expect(ignored.state.colorMode).toBe("light");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.mode)).toBe("light");
    expect(strict.nativePrefs.get(APPEARANCE_STORAGE_KEYS.mode)).toBe("light");

    const back = setThemePreset("m3-sky");
    expect(back.state.colorMode).toBe("light");
    expect(back.resolvedMode).toBe("light");
    expect(fakeDoc.documentElement.dataset.mode).toBe("light");
  });
});

describe("系统暗色检测与运行期 uiMode 推送", () => {
  it("优先使用 GkdAndroidBridge.isSystemDarkMode() 且严格以 bridge 为 this 接收者", () => {
    const strict = createStrictAndroidBridge({ systemDark: true });
    vi.stubGlobal("window", {
      localStorage: storage,
      GkdAndroidBridge: strict.bridge,
      matchMedia: () => ({ matches: false }),
    });

    cleanupFn = initAppearance();
    expect(fakeDoc.documentElement.dataset.mode).toBe("dark");
    expect(strict.systemBarCalls.at(-1)).toEqual({
      surfaceBgHex: "#111318",
      navBarBgHex: "#181b21",
      lightStatusIcons: false,
      lightNavIcons: false,
    });
  });

  it("收到 window.__GkdNativeThemeChanged 推送后即时刷新根属性与系统栏，并支持清理", () => {
    const strict = createStrictAndroidBridge({ systemDark: false });
    const win: {
      localStorage: Storage;
      GkdAndroidBridge: Record<string, unknown>;
      __GkdNativeThemeChanged?: (payload?: NativeThemeChangedPayload | null) => void;
    } = {
      localStorage: storage,
      GkdAndroidBridge: strict.bridge,
    };
    vi.stubGlobal("window", win);

    const seenModes: string[] = [];
    cleanupFn = initAppearance();
    const unsubListener = subscribeAppearance((r) => seenModes.push(r.resolvedMode));

    expect(fakeDoc.documentElement.dataset.mode).toBe("light");
    expect(typeof win.__GkdNativeThemeChanged).toBe("function");

    win.__GkdNativeThemeChanged?.({ isSystemDark: true });
    expect(fakeDoc.documentElement.dataset.mode).toBe("dark");
    expect(seenModes).toEqual(["dark"]);
    expect(strict.systemBarCalls.at(-1)).toEqual({
      surfaceBgHex: "#111318",
      navBarBgHex: "#181b21",
      lightStatusIcons: false,
      lightNavIcons: false,
    });
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.mode)).toBe("system");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.lightIcons)).toBe("0");

    unsubListener();
    cleanupFn();
    cleanupFn = null;
    expect(win.__GkdNativeThemeChanged).toBeUndefined();
  });

  it("无原生桥时回退 matchMedia 并监听 change 事件", () => {
    let matches = false;
    const mediaState: { listener: (() => void) | null } = { listener: null };
    const removeEventListener = vi.fn(() => {
      mediaState.listener = null;
    });
    vi.stubGlobal("window", {
      localStorage: storage,
      matchMedia: () => ({
        get matches() {
          return matches;
        },
        addEventListener: (_event: string, fn: () => void) => {
          mediaState.listener = fn;
        },
        removeEventListener,
      }),
    });

    cleanupFn = initAppearance();
    expect(fakeDoc.documentElement.dataset.mode).toBe("light");

    matches = true;
    mediaState.listener?.();
    expect(fakeDoc.documentElement.dataset.mode).toBe("dark");

    cleanupFn();
    cleanupFn = null;
    expect(removeEventListener).toHaveBeenCalledTimes(1);
  });
});

describe("Material You 动态壁纸色与安全回落", () => {
  const sampleDynamicJson = JSON.stringify({
    supported: true,
    accent1_100: "#f9d8ff",
    accent1_200: "#eab2ff",
    accent1_600: "#7e4896",
    accent1_700: "#63307c",
    accent1_800: "#491a62",
    accent1_900: "#31024a",
    neutral1_10: "#fffbff",
    neutral1_50: "#f7f2fa",
    neutral1_100: "#ece6ee",
    neutral1_800: "#322f35",
    neutral1_900: "#1d1b20",
  });

  it("Android 12+ 返回有效动态色板时注入 --gkd-my-* 并切走时清理", () => {
    const strict = createStrictAndroidBridge({
      systemDark: false,
      dynamicColorsRaw: sampleDynamicJson,
    });
    vi.stubGlobal("window", {
      localStorage: storage,
      GkdAndroidBridge: strict.bridge,
    });

    cleanupFn = initAppearance();
    setThemePreset("material-you");

    expect(fakeDoc.inlineProps.get("--gkd-my-bg")).toBe("#f7f2fa");
    expect(fakeDoc.inlineProps.get("--gkd-my-primary")).toBe("#7e4896");
    expect(fakeDoc.inlineProps.get("--gkd-my-primary-soft")).toBe("#f9d8ff");
    expect(strict.systemBarCalls.at(-1)?.surfaceBgHex).toBe("#f7f2fa");
    expect(strict.systemBarCalls.at(-1)?.lightStatusIcons).toBe(true);

    setColorMode("dark");
    expect(fakeDoc.inlineProps.get("--gkd-my-bg")).toBe("#1d1b20");
    expect(fakeDoc.inlineProps.get("--gkd-my-primary")).toBe("#eab2ff");
    expect(strict.systemBarCalls.at(-1)?.surfaceBgHex).toBe("#1d1b20");
    expect(strict.systemBarCalls.at(-1)?.lightStatusIcons).toBe(false);

    setThemePreset("m3-sky");
    for (const prop of DYNAMIC_COLOR_CSS_VARS) {
      expect(fakeDoc.inlineProps.has(prop)).toBe(false);
    }
  });

  it("API < 31（空串/unsupported）或无桥浏览器自动回落鼠尾草绿且不报错", () => {
    const strict = createStrictAndroidBridge({
      systemDark: false,
      dynamicColorsRaw: "",
    });
    vi.stubGlobal("window", {
      localStorage: storage,
      GkdAndroidBridge: strict.bridge,
    });

    cleanupFn = initAppearance();
    const resLight = setThemePreset("material-you");
    expect(resLight.dynamicColors).toBeNull();
    expect(fakeDoc.inlineProps.size).toBe(0);
    expect(resLight.systemBar).toEqual({
      surfaceBgHex: "#f4faf6",
      navBarBgHex: "#edf6f0",
      lightStatusIcons: true,
      lightNavIcons: true,
    });

    strict.setDynamicColorsRaw(JSON.stringify({ supported: false }));
    const resDark = setColorMode("dark");
    expect(resDark.dynamicColors).toBeNull();
    expect(resDark.systemBar).toEqual({
      surfaceBgHex: "#0f1512",
      navBarBgHex: "#151c19",
      lightStatusIcons: false,
      lightNavIcons: false,
    });

    expect(parseDynamicColorsJson("{bad-json")).toBeNull();
  });
});

describe("显式原生键值存储恢复与镜像", () => {
  it("localStorage 缺失时从 GkdAndroidBridge.getNativeUiPref 恢复并同步回写", () => {
    const strict = createStrictAndroidBridge({
      systemDark: false,
      nativePrefs: {
        [APPEARANCE_STORAGE_KEYS.preset]: "workspace",
        [APPEARANCE_STORAGE_KEYS.mode]: "dark",
        [APPEARANCE_STORAGE_KEYS.font]: "large",
      },
    });
    vi.stubGlobal("window", {
      localStorage: storage,
      GkdAndroidBridge: strict.bridge,
    });

    cleanupFn = initAppearance();
    expect(fakeDoc.documentElement.dataset).toEqual({
      preset: "workspace",
      mode: "dark",
      font: "large",
    });
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.preset)).toBe("workspace");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.mode)).toBe("dark");
    expect(storage.getItem(APPEARANCE_STORAGE_KEYS.font)).toBe("large");
    expect(strict.nativePrefs.get(APPEARANCE_STORAGE_KEYS.surfaceBg)).toBe("#17181a");
    expect(strict.nativePrefs.get(APPEARANCE_STORAGE_KEYS.navBg)).toBe("#202124");
    expect(strict.nativePrefs.get(APPEARANCE_STORAGE_KEYS.lightIcons)).toBe("0");
  });
});
