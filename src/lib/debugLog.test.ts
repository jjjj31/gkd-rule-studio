import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  clearDebugLog,
  debugLog,
  exportDebugReport,
  flushToAdbHelper,
  getDebugEntries,
  loadPersistedEntries,
} from "./debugLog";

function createMemoryStorage(): Storage {
  const map = new Map<string, string>();
  return {
    get length() {
      return map.size;
    },
    clear: () => map.clear(),
    getItem: (key) => map.get(key) ?? null,
    key: (index) => [...map.keys()][index] ?? null,
    removeItem: (key) => {
      map.delete(key);
    },
    setItem: (key, value) => {
      map.set(key, String(value));
    },
  };
}

describe("debugLog secret redaction", () => {
  const originalLocalStorage = (globalThis as { localStorage?: Storage }).localStorage;
  const originalFetch = globalThis.fetch;

  beforeEach(() => {
    (globalThis as { localStorage?: Storage }).localStorage = createMemoryStorage();
    clearDebugLog();
  });

  afterEach(() => {
    clearDebugLog();
    vi.restoreAllMocks();
    globalThis.fetch = originalFetch;
    (globalThis as { localStorage?: Storage }).localStorage = originalLocalStorage;
  });

  it("redacts secrets on ingestion across memory, console.log, localStorage, and exported report", () => {
    const consoleSpy = vi.spyOn(console, "log").mockImplementation(() => {});

    debugLog(
      "error",
      "ai:generate:fail sk-action-1234567890",
      "401 https://user:pass@api.example.com/v1?key=AIzaDemoKey12345678901234567890",
      {
        headers: {
          Authorization: "Bearer sk-payload-1234567890abcdef",
        },
        maxTokens: 16384,
      },
    );

    const entries = getDebugEntries();
    expect(entries).toHaveLength(1);
    expect(entries[0]?.action).toBe("ai:generate:fail [REDACTED]");
    expect(entries[0]?.detail).toBe(
      "401 https://[REDACTED]@api.example.com/v1?key=[REDACTED]",
    );
    expect(entries[0]?.payload).toEqual({
      headers: { Authorization: "[REDACTED]" },
      maxTokens: 16384,
    });

    // console.log 不得输出未脱敏凭据
    const consoleText = consoleSpy.mock.calls.flat().map((v) => JSON.stringify(v)).join(" ");
    expect(consoleText).not.toContain("sk-action-1234567890");
    expect(consoleText).not.toContain("user:pass");
    expect(consoleText).not.toContain("AIzaDemoKey12345678901234567890");
    expect(consoleText).not.toContain("sk-payload-1234567890abcdef");

    // localStorage 持久化日志也不含明文密钥
    const persistedRaw = localStorage.getItem("gkd-rule-studio-debug-log") ?? "";
    expect(persistedRaw).not.toContain("sk-action-1234567890");
    expect(persistedRaw).not.toContain("sk-payload-1234567890abcdef");

    const report = exportDebugReport();
    expect(report).toContain("maxTokens");
    expect(report).not.toContain("sk-action-1234567890");
    expect(report).not.toContain("AIzaDemoKey12345678901234567890");
  });

  it("redacts configured non-standard AI keys from storage without mutating stored AI config", () => {
    const customGatewayKey = "custom-gateway-token-99887766";
    const profileKey = "profile-second-secret-445566";
    const rawConfig = JSON.stringify({
      baseURL: "https://relay.example.com/v1",
      apiKey: customGatewayKey,
      model: "deepseek-chat",
    });
    const rawProfiles = JSON.stringify({
      activeId: "p2",
      profiles: [
        {
          id: "p2",
          name: "备用",
          config: { apiKey: profileKey, model: "glm-4" },
        },
      ],
    });
    localStorage.setItem("gkd-rule-studio-ai-config", rawConfig);
    localStorage.setItem("gkd-rule-studio-ai-profiles", rawProfiles);

    debugLog(
      "error",
      "ai:test:fail",
      `rejected ${customGatewayKey} and ${profileKey}`,
      { note: `raw=${customGatewayKey}` },
    );

    const report = exportDebugReport();
    expect(report).not.toContain(customGatewayKey);
    expect(report).not.toContain(profileKey);
    expect(report).toContain("[REDACTED]");

    // 模型配置本地存储保持原值可用（ADR-0004）
    expect(localStorage.getItem("gkd-rule-studio-ai-config")).toBe(rawConfig);
    expect(localStorage.getItem("gkd-rule-studio-ai-profiles")).toBe(rawProfiles);
  });

  it("redacts legacy unredacted entries loaded from localStorage and avoids double truncation", () => {
    vi.spyOn(console, "log").mockImplementation(() => {});

    // 模拟旧版本遗留在 localStorage 中的未脱敏日志
    localStorage.setItem(
      "gkd-rule-studio-debug-log",
      JSON.stringify([
        {
          ts: "2026-12-06T00:00:00.000Z",
          category: "ai",
          action: "legacy:call",
          detail: "Authorization: Bearer sk-legacy-secret-1234567890",
          payload: { apiKey: "legacy-raw-key" },
        },
      ]),
    );

    const persisted = loadPersistedEntries();
    expect(persisted).toHaveLength(1);
    expect(persisted[0]?.detail).toBe("Authorization: Bearer [REDACTED]");
    expect(persisted[0]?.payload).toEqual({ apiKey: "[REDACTED]" });

    // 超长 payload（> 2000 字符）先脱敏再截断，且 getDebugEntries 不得二次包裹 __truncated
    const longPayload = {
      prefix: "a".repeat(1980),
      tailSecret: "sk-tail-secret-1234567890",
    };
    debugLog("network", "long:payload", "ok", longPayload);

    const entries = getDebugEntries();
    const longEntry = entries.find((e) => e.action === "long:payload");
    expect(longEntry?.payload).toMatchObject({
      __truncated: true,
    });
    const preview = (longEntry?.payload as { preview: string }).preview;
    expect(preview).not.toContain("sk-tail-secret-1234567890");
    expect(preview).not.toContain('\\"__truncated\\"');

    const report = exportDebugReport();
    expect(report).not.toContain("sk-legacy-secret-1234567890");
    expect(report).not.toContain("legacy-raw-key");
    expect(report).not.toContain("sk-tail-secret-1234567890");
  });

  it("redacts entries before flushing to ADB helper", async () => {
    vi.spyOn(console, "log").mockImplementation(() => {});
    const fetchMock = vi.fn().mockResolvedValue({ ok: true });
    globalThis.fetch = fetchMock as unknown as typeof fetch;

    debugLog("ai", "request", "token=adb-secret-token-123", {
      Authorization: "Bearer sk-adb-1234567890abcdef",
    });

    const ok = await flushToAdbHelper();
    expect(ok).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    const [, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    const bodyText = String(init.body ?? "");
    expect(bodyText).not.toContain("adb-secret-token-123");
    expect(bodyText).not.toContain("sk-adb-1234567890abcdef");
    expect(bodyText).toContain("[REDACTED]");
  });
});
