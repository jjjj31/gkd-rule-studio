/**
 * 显式 Android SharedPreferences 配置镜像层。
 *
 * 复用 v0.2.7 原生桥已预留的显式接口：
 *   - `GkdAndroidBridge.getNativeUiPref(key)`
 *   - `GkdAndroidBridge.setNativeUiPref(key, value)`
 *   - `GkdAndroidBridge.removeNativeUiPref(key)`
 *
 * 约束：
 * - 不 monkey-patch 全局 `Storage.prototype`（避免误拦 `sessionStorage` 或漏掉删除操作）。
 * - 写入/删除都显式双写，确保删除 AI 密钥等配置后不会在下次冷启动被原生镜像“复活”。
 * - 非 Android 或旧版原生桥静默降级为纯 localStorage。
 */

export const MIRRORED_APP_PREF_KEYS = [
  "gkd-rule-studio-ai-config",
  "gkd-rule-studio-ai-profiles",
  "gkd-rule-builder-device-url",
  "gkd-rule-studio-snapshot-names",
  "gkd-rule-studio-custom-scenarios",
  "gkd-rule-studio-inline-testing",
] as const;

export type MirroredAppPrefKey = (typeof MIRRORED_APP_PREF_KEYS)[number];

function getBridge() {
  if (typeof window === "undefined") return undefined;
  return window.GkdAndroidBridge;
}

function safeLocalStorage(): Storage | undefined {
  try {
    if (typeof localStorage === "undefined") return undefined;
    return localStorage;
  } catch {
    return undefined;
  }
}

function readNativePref(key: string): string | null {
  const bridge = getBridge();
  if (typeof bridge?.getNativeUiPref !== "function") return null;
  try {
    // 必须以 bridge 为接收者直接调用方法，避免 WebView 注入对象丢失 this。
    const raw = bridge.getNativeUiPref(key);
    return typeof raw === "string" && raw.length > 0 ? raw : null;
  } catch {
    return null;
  }
}

function writeNativePref(key: string, value: string): void {
  const bridge = getBridge();
  if (typeof bridge?.setNativeUiPref !== "function") return;
  try {
    bridge.setNativeUiPref(key, value);
  } catch {
    // 原生不可用时静默降级，不阻断 Web 端继续保存。
  }
}

function deleteNativePref(key: string): void {
  const bridge = getBridge();
  if (typeof bridge?.removeNativeUiPref !== "function") return;
  try {
    bridge.removeNativeUiPref(key);
  } catch {
    // 原生不可用时静默降级。
  }
}

/**
 * 显式读取镜像配置：优先读 localStorage；缺失时从原生 SharedPreferences 恢复并回写 localStorage。
 */
export function readMirroredPref(key: string): string | null {
  const store = safeLocalStorage();
  if (store) {
    try {
      const local = store.getItem(key);
      if (local !== null) return local;
    } catch {
      // 受限存储环境回退原生桥。
    }
  }

  const nativeVal = readNativePref(key);
  if (nativeVal !== null) {
    if (store) {
      try {
        store.setItem(key, nativeVal);
      } catch {
        // 回写失败不影响返回已恢复的配置。
      }
    }
    return nativeVal;
  }
  return null;
}

/**
 * 显式写入镜像配置：同时写入 localStorage 与 Android SharedPreferences。
 * 原生镜像失败时静默降级；主 localStorage 写入失败时仍会尝试镜像，随后抛出原始存储异常供上层回滚。
 */
export function writeMirroredPref(key: string, value: string): void {
  const store = safeLocalStorage();
  let localError: unknown = null;
  if (store) {
    try {
      store.setItem(key, value);
    } catch (cause) {
      // localStorage 满或禁用时仍尝试写入原生镜像，最后把主存储异常透传给调用方。
      localError = cause;
    }
  }
  writeNativePref(key, value);
  if (localError !== null) {
    throw localError;
  }
}

/**
 * 显式删除镜像配置：同时移除 localStorage 与 Android SharedPreferences，防止重启复活。
 */
export function removeMirroredPref(key: string): void {
  const store = safeLocalStorage();
  if (store) {
    try {
      store.removeItem(key);
    } catch {
      // 忽略受限存储异常。
    }
  }
  deleteNativePref(key);
}

/**
 * 启动期一次性同步：
 * - localStorage 缺失而原生镜像存在 → 恢复回 localStorage；
 * - localStorage 已有而原生镜像为空 → 回填到原生镜像（老版本升级平滑迁移）。
 */
export function hydrateMirroredPrefs(
  keys: readonly string[] = MIRRORED_APP_PREF_KEYS,
): void {
  const store = safeLocalStorage();
  if (!store) return;
  for (const key of keys) {
    try {
      const local = store.getItem(key);
      const nativeVal = readNativePref(key);
      if (local === null) {
        if (nativeVal !== null) {
          store.setItem(key, nativeVal);
        }
      } else if (nativeVal === null && local.length > 0) {
        writeNativePref(key, local);
      }
    } catch {
      // 单个 key 失败不影响其余配置恢复。
    }
  }
}
