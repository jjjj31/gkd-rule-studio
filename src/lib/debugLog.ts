/**
 * Structured debug log for GKD Rule Studio.
 *
 * Two export paths:
 * 1. "Copy report" button → clipboard (always works, no setup)
 * 2. ADB helper endpoint via `adb reverse tcp:18741 tcp:18741` → Claude
 *    can `curl http://127.0.0.1:18741/api/adb/debug-report` to retrieve.
 */

import { redactSecretValue, redactSecrets } from "./secretRedaction";

export type DebugLogCategory =
  | "snapshot"
  | "pick"
  | "candidate"
  | "ai"
  | "sync"
  | "error"
  | "lifecycle"
  | "network";

export interface DebugLogEntry {
  ts: string; // ISO timestamp
  category: DebugLogCategory;
  action: string;
  detail?: string;
  payload?: unknown;
}

const MAX_ENTRIES = 500;
const STORAGE_KEY = "gkd-rule-studio-debug-log";
const ADB_HELPER_DEBUG_URL = "http://127.0.0.1:18741/api/adb/debug-log";
const AI_CONFIG_STORAGE_KEY = "gkd-rule-studio-ai-config";
const AI_PROFILES_STORAGE_KEY = "gkd-rule-studio-ai-profiles";
const MIN_LITERAL_SECRET_LENGTH = 8;

let entries: DebugLogEntry[] = [];
let flushSeq = 0;
let flushTimer: ReturnType<typeof setTimeout> | null = null;

function readApiKeyCandidate(value: unknown, acc: string[]): void {
  if (typeof value !== "string") return;
  const trimmed = value.trim();
  if (trimmed.length >= MIN_LITERAL_SECRET_LENGTH) {
    acc.push(trimmed);
  }
}

export function collectConfiguredSecrets(): string[] {
  const secrets: string[] = [];
  if (typeof localStorage === "undefined") return secrets;

  try {
    const rawConfig = localStorage.getItem(AI_CONFIG_STORAGE_KEY);
    if (rawConfig) {
      const parsed = JSON.parse(rawConfig) as { apiKey?: unknown } | null;
      readApiKeyCandidate(parsed?.apiKey, secrets);
    }
  } catch {
    /* ignore malformed storage */
  }

  try {
    const rawProfiles = localStorage.getItem(AI_PROFILES_STORAGE_KEY);
    if (rawProfiles) {
      const parsed = JSON.parse(rawProfiles) as {
        profiles?: Array<{ config?: { apiKey?: unknown } }>;
      } | null;
      if (Array.isArray(parsed?.profiles)) {
        for (const profile of parsed.profiles) {
          readApiKeyCandidate(profile?.config?.apiKey, secrets);
        }
      }
    }
  } catch {
    /* ignore malformed storage */
  }

  return secrets;
}

function redactDebugEntry(
  entry: DebugLogEntry,
  secrets: readonly string[],
): DebugLogEntry {
  return {
    ts: entry.ts,
    category: entry.category,
    action: redactSecrets(String(entry.action ?? ""), { secrets }),
    detail:
      entry.detail !== undefined
        ? redactSecrets(String(entry.detail), { secrets })
        : undefined,
    payload:
      entry.payload !== undefined
        ? redactSecretValue(entry.payload, { secrets })
        : undefined,
  };
}

/** Append a debug log entry. Also writes to console for DevTools/logcat. */
export function debugLog(
  category: DebugLogCategory,
  action: string,
  detail?: string,
  payload?: unknown,
): void {
  const secrets = collectConfiguredSecrets();
  const entry: DebugLogEntry = {
    ts: new Date().toISOString(),
    category,
    action: redactSecrets(action, { secrets }),
    detail: detail !== undefined ? redactSecrets(detail, { secrets }) : undefined,
    payload: payload !== undefined ? safePayload(payload, secrets) : undefined,
  };
  entries.push(entry);
  if (entries.length > MAX_ENTRIES) {
    entries = entries.slice(-MAX_ENTRIES);
  }

  // Also emit to console so adb logcat / DevTools can see it live
  const tag = `[GKD-DEBUG][${category}]`;
  console.log(tag, entry.action, entry.detail ?? "", entry.payload ?? "");

  persistEntries();
  scheduleFlush();
}

function safePayload(value: unknown, secrets: readonly string[]): unknown {
  try {
    const redacted = redactSecretValue(value, { secrets });
    const json = JSON.stringify(redacted);
    if (json === undefined) {
      return redactSecrets(String(value), { secrets });
    }
    if (json.length > 2000) {
      return {
        __truncated: true,
        preview: redactSecrets(json.slice(0, 2000), { secrets }),
        originalLength: json.length,
      };
    }
    return JSON.parse(json); // deep-clone
  } catch {
    return redactSecrets(String(value), { secrets });
  }
}

function persistEntries(): void {
  try {
    localStorage.setItem(
      STORAGE_KEY,
      JSON.stringify(entries.slice(-200)),
    );
  } catch {
    /* localStorage full or unavailable */
  }
}

/** Load entries persisted in localStorage from previous sessions. */
export function loadPersistedEntries(): DebugLogEntry[] {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    if (Array.isArray(parsed)) {
      const secrets = collectConfiguredSecrets();
      return parsed
        .filter((item): item is DebugLogEntry => Boolean(item) && typeof item === "object")
        .map((entry) => redactDebugEntry(entry, secrets));
    }
  } catch {
    /* ignore */
  }
  return [];
}

/** Merge persisted entries with in-memory entries, dedupe by ts+action. */
export function getDebugEntries(): DebugLogEntry[] {
  const secrets = collectConfiguredSecrets();
  const persisted = loadPersistedEntries();
  const current = entries.map((entry) => redactDebugEntry(entry, secrets));
  const seen = new Set<string>();
  for (const e of current) {
    seen.add(`${e.ts}|${e.category}|${e.action}`);
  }
  const merged = [
    ...persisted.filter((e) => !seen.has(`${e.ts}|${e.category}|${e.action}`)),
    ...current,
  ];
  return merged.slice(-MAX_ENTRIES);
}

/** Export a human-readable markdown debug report. */
export function exportDebugReport(): string {
  const secrets = collectConfiguredSecrets();
  const all = getDebugEntries();
  const byCategory: Record<string, DebugLogEntry[]> = {};
  for (const e of all) {
    (byCategory[e.category] ??= []).push(e);
  }

  let md = "# GKD Rule Studio Debug Report\n\n";
  md += `Generated: ${new Date().toISOString()}\n`;
  md += `Total entries: ${all.length}\n\n`;

  const CATEGORY_LABELS: Record<string, string> = {
    snapshot: "快照加载",
    pick: "节点选择",
    candidate: "候选生成",
    ai: "AI 请求",
    sync: "GKD 同步",
    error: "错误",
    lifecycle: "生命周期",
    network: "网络",
  };

  for (const [cat, catEntries] of Object.entries(byCategory)) {
    const label = CATEGORY_LABELS[cat] ?? cat;
    md += `## ${label} — ${catEntries.length} 条\n\n`;
    const recent = catEntries.slice(-80);
    for (const e of recent) {
      const time = e.ts.replace("T", " ").slice(0, 19);
      md += `- **${time}** | ${e.action}`;
      if (e.detail) md += ` — ${e.detail}`;
      if (e.payload !== undefined) {
        const payloadJson = JSON.stringify(e.payload, null, 2);
        if (payloadJson.length < 600) {
          md += `\n  \`\`\`json\n${payloadJson}\n  \`\`\``;
        } else {
          md += `\n  \`\`\`json\n${payloadJson.slice(0, 500)}\n  ... (${payloadJson.length} chars total)\n  \`\`\``;
        }
      }
      md += "\n";
    }
    md += "\n";
  }

  return redactSecrets(md, { secrets });
}

/** Clear all in-memory and persisted log entries. */
export function clearDebugLog(): void {
  entries = [];
  flushSeq = 0;
  if (flushTimer !== null) {
    clearTimeout(flushTimer);
    flushTimer = null;
  }
  try {
    localStorage.removeItem(STORAGE_KEY);
  } catch {
    /* ignore */
  }
}

// ── ADB helper flush ────────────────────────────────────────────────

/** Schedule a debounced flush to the ADB helper. */
function scheduleFlush(): void {
  if (flushTimer !== null) return;
  flushTimer = setTimeout(() => {
    flushTimer = null;
    void flushToAdbHelper();
  }, 3000);
}

/** POST new entries to the ADB helper (phone→PC via adb reverse).
 *  Fails silently if the helper is not reachable. */
export async function flushToAdbHelper(): Promise<boolean> {
  if (entries.length <= flushSeq) return true;

  const secrets = collectConfiguredSecrets();
  const newEntries = entries
    .slice(flushSeq)
    .map((entry) => redactDebugEntry(entry, secrets));
  const body = redactSecrets(JSON.stringify({ entries: newEntries }), { secrets });

  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 3000);
  try {
    const response = await fetch(ADB_HELPER_DEBUG_URL, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body,
      signal: controller.signal,
    });
    if (response.ok) {
      flushSeq = entries.length;
      return true;
    }
  } catch {
    /* ADB helper not reachable — logs stay in memory + localStorage */
  } finally {
    clearTimeout(timeout);
  }
  return false;
}
