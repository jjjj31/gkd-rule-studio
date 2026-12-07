/**
 * GKD HTTP 服务的 API 客户端。
 * 负责：连接设备、获取快照列表、加载快照数据、导入规则到 GKD 内存订阅或本地规则。
 * 所有方法返回的 / 接受的快照类型有多个层级：原始 → 摘要 → 解析后。
 */
import type {
  DeviceServerInfo,
  DeviceSnapshotSummary,
  ParsedGkdSnapshot,
  RawGkdSnapshot,
} from "../types/gkdSnapshot";
import type { AppRuleDraft } from "../types/ruleDraft";
import type { RawSubscriptionDraft } from "./testSubscription";
import type { LibraryTestSubscription, SubscriptionApp } from "../types/subscriptionLibrary";
import { enhancedFetch, extensionFetch, hasNetworkExtension, fetchWithTimeout } from "./networkExtension";
import { normalizeSnapshot } from "./snapshotNormalize";
import { describeUnsupportedGkdApp, isSupportedGkdApp } from "./gkdTarget";
import { screenshotMimeType } from "./screenshotFormat";
import {
  formatGkdRuleValidationIssues,
  validateAppRuleDraft,
} from "./gkdRuleValidation";

interface RpcError {
  message: string;
  code: string | number;
  __error?: true;
}

export type DeviceDiagnosticStatus = "pass" | "warn" | "fail" | "skip";

export interface DeviceDiagnosticStep {
  id: string;
  name: string;
  status: DeviceDiagnosticStatus;
  detail: string;
  durationMs?: number;
}

export interface DeviceAddressProbe {
  origin: string;
  status: "pass" | "fail";
  detail: string;
  durationMs: number;
  channel?: "fetch" | "gm";
}

export interface LocalRulesAppendResponse {
  ok: boolean;
  action: "append";
  appId: string;
  appName?: string | null;
  addedGroups: number;
  addedRules: number;
  skippedDuplicates: number;
}

export interface DeviceApiClient {
  origin: string;
  serverInfo: DeviceServerInfo;
  getSnapshots: () => Promise<DeviceSnapshotSummary[]>;
  getSnapshot: (id: number) => Promise<RawGkdSnapshot>;
  deleteSnapshot: (id: number) => Promise<void>;
  getScreenshot: (id: number) => Promise<ArrayBuffer>;
  captureSnapshot: () => Promise<RawGkdSnapshot>;
  loadSnapshot: (id: number) => Promise<ParsedGkdSnapshot>;
  updateSubscription: (subscription: RawSubscriptionDraft | LibraryTestSubscription) => Promise<void>;
  getLocalGroupNames?: (appId: string) => Promise<string[]>;
  appendLocalRules: (app: AppRuleDraft | SubscriptionApp) => Promise<LocalRulesAppendResponse>;
}

export interface RenamedRuleGroup {
  from: string;
  to: string;
}

export interface AppendLocalRulesUniqueResult<
  T extends AppRuleDraft | SubscriptionApp = AppRuleDraft | SubscriptionApp,
> {
  result: LocalRulesAppendResponse;
  app: T;
  renamedGroups: RenamedRuleGroup[];
}

/**
 * 建立与 GKD HTTP 服务的连接。
 * 先发 getServerInfo 确认版本和包名，再封装 getSnapshots / loadSnapshot / updateSubscription 等方法。
 * input 可以是 "192.168.1.5:8888" 或 "http://192.168.1.5:8888" 等形式。
 * 返回的 DeviceApiClient.origin 是规范化后的完整 URL。
 */
export async function createDeviceApiClient(input: string): Promise<DeviceApiClient> {
  const origin = normalizeDeviceOrigin(input);
  const serverInfo = await postJson<DeviceServerInfo>(origin, "getServerInfo");
  if (!isSupportedGkdApp(serverInfo.gkdAppInfo)) {
    throw new Error(describeUnsupportedGkdApp(serverInfo.gkdAppInfo));
  }

  const client: DeviceApiClient = {
    origin,
    serverInfo,
    getSnapshots: async () => {
      const data: unknown = await postJson<unknown>(origin, "getSnapshots");
      if (!Array.isArray(data)) {
        throw new Error("设备返回的快照列表格式不正确");
      }
      // 过滤掉结构残缺的条目，避免后续渲染读字段时空指针
      const snapshots = (data as DeviceSnapshotSummary[]).filter(
        (item): item is DeviceSnapshotSummary =>
          Boolean(item) && typeof item === "object" && typeof item.id === "number",
      );
      return [...snapshots].sort(
        (a: DeviceSnapshotSummary, b: DeviceSnapshotSummary) => b.id - a.id,
      );
    },
    getSnapshot: async (id) => {
      return postJson<RawGkdSnapshot>(origin, "getSnapshot", { id });
    },
    deleteSnapshot: async (id) => {
      const response = await post(origin, "deleteSnapshot", { id });
      try {
        await assertJsonRpcOk(response, "deleteSnapshot");
      } catch (cause) {
        // GKD 对不存在的快照抛 SnapshotMissingOrDeleted（errorCode=SNAPSHOT_NOT_FOUND）。
        // 删除的目标状态已经达成，按成功处理，避免批量删除时把「已删过」当成失败。
        if (isSnapshotMissingOrDeleted(cause)) return;
        throw cause;
      }
    },
    getScreenshot: async (id) => {
      return postBuffer(origin, "getScreenshot", { id });
    },
    captureSnapshot: async () => {
      return postJson<RawGkdSnapshot>(origin, "captureSnapshot");
    },
    updateSubscription: async (subscription) => {
      for (const app of subscription.apps) {
        const validation = validateAppRuleDraft(app, {
          strict: false,
          // 订阅同步会同时覆盖测试规则；先拦截字段类型错误。
          validateSelectors: false,
        });
        if (!validation.valid) {
          throw new Error(
            `本地规则校验失败（${app.id || "未知应用"}）：${formatGkdRuleValidationIssues(validation)}`,
          );
        }
      }
      await postJson(origin, "updateSubscription", subscription);
    },
    getLocalGroupNames: async (appId) => {
      const trimmedId = typeof appId === "string" ? appId.trim() : "";
      if (!trimmedId) return [];
      const data: unknown = await postJson<unknown>(origin, "getRules", { subsId: -2 });
      if (!data || typeof data !== "object") return [];
      const subscription = (data as { subscription?: { apps?: unknown } }).subscription;
      const apps = Array.isArray(subscription?.apps) ? subscription.apps : [];
      const targetApp = apps.find(
        (item): item is { id?: unknown; groups?: unknown } =>
          Boolean(item) && typeof item === "object" && (item as { id?: unknown }).id === trimmedId,
      );
      if (!targetApp || !Array.isArray(targetApp.groups)) return [];
      return targetApp.groups
        .map((group) =>
          group &&
          typeof group === "object" &&
          typeof (group as { name?: unknown }).name === "string"
            ? (group as { name: string }).name.trim()
            : "",
        )
        .filter(Boolean);
    },
    appendLocalRules: async (app) => {
      if (!isSupportedGkdApp(serverInfo.gkdAppInfo)) {
        throw new Error(describeUnsupportedGkdApp(serverInfo.gkdAppInfo));
      }
      const appId = typeof app?.id === "string" ? app.id.trim() : "";
      if (!appId) {
        throw new Error("规则缺少有效的应用包名 id，请删除旧测试记录后重新生成");
      }
      if (!Array.isArray(app.groups) || app.groups.length === 0) {
        throw new Error("没有可导入的规则组");
      }
      const validation = validateAppRuleDraft(app, {
        strict: false,
        // selector 的实际解析依赖目标版本；这里先拦截字段值类型错误。
        validateSelectors: false,
      });
      if (!validation.valid) {
        throw new Error(
          `本地规则校验失败：${formatGkdRuleValidationIssues(validation)}`,
        );
      }
      // GKD accepts a single group and takes the app ID from the route, so avoid
      // requiring a redundant root id in the serialized source.
      const appendSource = app.groups.length === 1 ? app.groups[0] : app;
      // Append is not idempotent: choose one transport and never retry after a lost response.
      const response = await (hasNetworkExtension() ? postWithExtension : postWithFetch)(origin, "appendRules", {
        subsId: -2, groupType: 2, appId, source: JSON.stringify(appendSource),
      });
      await assertJsonRpcOk(response, "appendRules");
      const result: unknown = await response.json();
      if (!Array.isArray(result) || result.length !== app.groups.length || result.some((group, index) =>
        !group || !Number.isSafeInteger(group.key) || !Array.isArray(group.rules)
        || group.rules.length !== app.groups[index].rules.length)) {
        throw new Error("GKD 返回的导入结果不完整，请在 GKD 核对是否已写入后再重试");
      }
      return { ok: true, action: "append", appId, appName: app.name,
        addedGroups: result.length, addedRules: result.reduce((count, group) => count + group.rules.length, 0),
        skippedDuplicates: 0 };
    },
    loadSnapshot: async (id) => {
      const [snapshot, screenshot] = await Promise.all([
        client.getSnapshot(id),
        client.getScreenshot(id),
      ]);
      const screenshotUrl = URL.createObjectURL(
        new Blob([screenshot], { type: screenshotMimeType(new Uint8Array(screenshot)) }),
      );
      return normalizeSnapshot(
        snapshot,
        screenshotUrl,
        `设备快照 ${formatSnapshotTime(snapshot.id)}`,
      );
    },
  };

  return client;
}

export async function runDeviceDiagnostics(
  input: string,
): Promise<DeviceDiagnosticStep[]> {
  const steps: DeviceDiagnosticStep[] = [];
  let origin = "";

  try {
    origin = normalizeDeviceOrigin(input);
    steps.push({
      id: "url",
      name: "地址解析",
      status: "pass",
      detail: origin,
    });
  } catch (cause) {
    steps.push({
      id: "url",
      name: "地址解析",
      status: "fail",
      detail: cause instanceof Error ? cause.message : "地址无效",
    });
    return steps;
  }

  steps.push({
    id: "extension",
    name: "油猴网络扩展",
    status: hasNetworkExtension() ? "pass" : "warn",
    detail: hasNetworkExtension()
      ? "已检测到 window.__NetworkExtension__.GM_xmlhttpRequest"
      : "未检测到扩展注入。若浏览器直连失败，请在油猴菜单启用“注入GM_XHR到当前网站”后刷新页面。",
  });

  const directServer = await timeStep("浏览器直连 getServerInfo", async () => {
    const response = await postWithFetch(origin, "getServerInfo");
    await assertJsonRpcOk(response, "getServerInfo");
    const serverInfo = (await response.json()) as DeviceServerInfo;
    return formatServerTitle(serverInfo);
  });
  steps.push({ id: "fetch-server", ...directServer });

  if (hasNetworkExtension()) {
    const extensionServer = await timeStep("扩展通道 getServerInfo", async () => {
      const response = await postWithExtension(origin, "getServerInfo");
      await assertJsonRpcOk(response, "getServerInfo");
      const serverInfo = (await response.json()) as DeviceServerInfo;
      return formatServerTitle(serverInfo);
    });
    steps.push({ id: "gm-server", ...extensionServer });
  } else {
    steps.push({
      id: "gm-server",
      name: "扩展通道 getServerInfo",
      status: "skip",
      detail: "未注入油猴网络扩展，跳过。",
    });
  }

  const snapshotsStep = await timeStep("获取快照列表", async () => {
    const client = await createDeviceApiClient(origin);
    const snapshots = await client.getSnapshots();
    return `成功获取 ${snapshots.length} 条快照`;
  });
  steps.push({ id: "snapshots", ...snapshotsStep });

  if (snapshotsStep.status === "pass") {
    const latestSnapshot = await latestSnapshotProbe(origin);
    steps.push(...latestSnapshot);
  } else {
    steps.push({
      id: "latest-snapshot",
      name: "读取最新快照",
      status: "skip",
      detail: "快照列表获取失败，跳过读取快照详情。",
    });
  }

  return steps;
}

export function extractDeviceOrigins(input: string): string[] {
  const tokens = input
    .split(/[\s,，;；]+/)
    .map((token) => token.trim().replace(/^["'(<]+|[>"')]+$/g, ""))
    .filter(Boolean);
  const candidates = tokens.length > 0 ? tokens : [input];
  const origins = new Set<string>();

  for (const candidate of candidates) {
    try {
      origins.add(normalizeDeviceOrigin(candidate));
    } catch {
      // Ignore non-url fragments from copied device text.
    }
  }

  return [...origins];
}

export async function probeDeviceOrigin(input: string): Promise<DeviceAddressProbe> {
  const origin = normalizeDeviceOrigin(input);
  const start = performance.now();

  try {
    const response = await postWithFetch(origin, "getServerInfo", {}, 3000);
    await assertJsonRpcOk(response, "getServerInfo");
    const serverInfo = (await response.json()) as DeviceServerInfo;
    return {
      origin,
      status: "pass",
      channel: "fetch",
      detail: formatServerTitle(serverInfo),
      durationMs: Math.round(performance.now() - start),
    };
  } catch (fetchCause) {
    if (!hasNetworkExtension()) {
      return {
        origin,
        status: "fail",
        detail: `浏览器直连失败，且未注入油猴网络扩展：${formatError(fetchCause)}`,
        durationMs: Math.round(performance.now() - start),
      };
    }

    try {
      const response = await postWithExtension(origin, "getServerInfo", {}, undefined, 5000);
      await assertJsonRpcOk(response, "getServerInfo");
      const serverInfo = (await response.json()) as DeviceServerInfo;
      return {
        origin,
        status: "pass",
        channel: "gm",
        detail: formatServerTitle(serverInfo),
        durationMs: Math.round(performance.now() - start),
      };
    } catch (extensionCause) {
      return {
        origin,
        status: "fail",
        detail: `直连失败：${formatError(fetchCause)}；扩展失败：${formatError(
          extensionCause,
        )}`,
        durationMs: Math.round(performance.now() - start),
      };
    }
  }
}

export function formatSnapshotOption(snapshot: DeviceSnapshotSummary): string {
  const appName = snapshot.appInfo?.name ?? snapshot.appName ?? snapshot.appId;
  return `${formatSnapshotTime(snapshot.id)} · ${appName}`;
}

export function formatServerTitle(serverInfo: DeviceServerInfo): string {
  const device = serverInfo.device ?? {};
  const gkd = serverInfo.gkdAppInfo ?? {};
  const phone = [device.manufacturer, device.model].filter(Boolean).join(" ");
  return `${phone || "Android 设备"} · Android ${device.release ?? "?"} · GKD ${
    gkd.versionName ?? "?"
  }`;
}

export function normalizeDeviceOrigin(input: string): string {
  const trimmed = input.trim();
  if (!trimmed) {
    throw new Error("请输入设备地址");
  }

  const url = new URL(
    /^https?:\/\//i.test(trimmed) ? trimmed : `http://${trimmed}`,
  );
  return url.origin;
}

async function postJson<T>(
  origin: string,
  name: string,
  data: object = {},
): Promise<T> {
  const response = await post(origin, name, data);
  await assertJsonRpcOk(response, name);
  return response.json() as Promise<T>;
}

async function postBuffer(
  origin: string,
  name: string,
  data: object = {},
): Promise<ArrayBuffer> {
  const response = await post(origin, name, data, { responseType: "arraybuffer" });
  await assertOk(response, name);
  return response.arrayBuffer();
}

async function post(
  origin: string,
  name: string,
  data: object,
  options: { responseType?: "arraybuffer" } = {},
): Promise<Response> {
  return enhancedFetch(new URL(`/api/${name}`, origin), {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    body: JSON.stringify(data),
  }, {
    responseType: options.responseType,
    timeout: 8000,
  });
}

async function postWithFetch(
  origin: string,
  name: string,
  data: object = {},
  timeoutMs = 5000,
): Promise<Response> {
  return fetchWithTimeout(
    new URL(`/api/${name}`, origin),
    {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
      },
      body: JSON.stringify(data),
    },
    timeoutMs,
  );
}

async function postWithExtension(
  origin: string,
  name: string,
  data: object = {},
  responseType?: "arraybuffer",
  timeoutMs = 8000,
): Promise<Response> {
  return extensionFetch(
    new URL(`/api/${name}`, origin),
    {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
      },
      body: JSON.stringify(data),
    },
    {
      responseType,
      timeout: timeoutMs,
    },
  );
}

async function timeStep(
  name: string,
  action: () => Promise<string>,
): Promise<Omit<DeviceDiagnosticStep, "id">> {
  const start = performance.now();
  try {
    const detail = await action();
    return {
      name,
      status: "pass",
      detail,
      durationMs: Math.round(performance.now() - start),
    };
  } catch (cause) {
    return {
      name,
      status: "fail",
      detail: formatError(cause),
      durationMs: Math.round(performance.now() - start),
    };
  }
}

async function latestSnapshotProbe(origin: string): Promise<DeviceDiagnosticStep[]> {
  const client = await createDeviceApiClient(origin).catch(() => null);
  if (!client) {
    return [
      {
        id: "latest-snapshot",
        name: "读取最新快照",
        status: "skip",
        detail: "设备客户端无法建立，跳过。",
      },
    ];
  }

  const snapshots = await client.getSnapshots().catch(() => []);
  const latest = snapshots[0];
  if (!latest) {
    return [
      {
        id: "latest-snapshot",
        name: "读取最新快照",
        status: "skip",
        detail: "快照列表为空，跳过。",
      },
    ];
  }

  const snapshotStep = await timeStep("读取最新快照 JSON", async () => {
    const snapshot = await client.getSnapshot(latest.id);
    return `${snapshot.appId} / ${shortActivity(snapshot.activityId)} / ${
      snapshot.nodes.length
    } nodes`;
  });

  const screenshotStep = await timeStep("读取最新快照截图", async () => {
    const screenshot = await client.getScreenshot(latest.id);
    return `${Math.round(screenshot.byteLength / 1024)} KB`;
  });

  return [
    { id: "latest-snapshot", ...snapshotStep },
    { id: "latest-screenshot", ...screenshotStep },
  ];
}

function formatError(cause: unknown): string {
  if (cause instanceof DOMException && cause.name === "AbortError") {
    return "请求超时或被取消";
  }
  if (cause instanceof Error) return cause.message;
  return String(cause);
}

/**
 * 设备 JSON-RPC 业务错误。GKD 用 HTTP 200 + { code, message } 表示业务失败，
 * 这里保留 errorCode，让调用方（如 deleteSnapshot）能按错误码分支处理。
 */
export class DeviceApiRpcError extends Error {
  readonly code: string;

  constructor(message: string, code: string) {
    super(message);
    this.name = "DeviceApiRpcError";
    this.code = code;
  }
}

/**
 * 删除快照时「快照已不存在」的判定。
 * GKD 源码里 deleteSnapshot 对缺失快照抛 SnapshotMissingOrDeleted，其 errorCode 是
 * SNAPSHOT_NOT_FOUND，文案由本地化资源提供；两路都检查，避免依赖单一语言。
 */
function isSnapshotMissingOrDeleted(cause: unknown): boolean {
  if (!(cause instanceof Error)) return false;
  const code = cause instanceof DeviceApiRpcError ? cause.code.trim().toUpperCase() : "";
  const message = cause.message;
  const text = `${code} ${message}`.toUpperCase();
  return (
    code === "SNAPSHOT_NOT_FOUND" ||
    text.includes("SNAPSHOT_NOT_FOUND") ||
    text.includes("SNAPSHOT_MISSING_OR_DELETED") ||
    text.includes("SNAPSHOTMISSINGORDELETED") ||
    (message.includes("快照") &&
      (message.includes("不存在") || message.includes("已删除")))
  );
}

/**
 * 判定是否为 GKD `appendRules` 返回的「同应用下规则组重名」业务拒绝错误。
 */
export function isRuleNameDuplicateError(cause: unknown): boolean {
  if (!(cause instanceof Error)) return false;
  const code = cause instanceof DeviceApiRpcError ? cause.code.trim().toUpperCase() : "";
  const message = cause.message;
  const text = `${code} ${message}`.toUpperCase();
  return (
    code === "RULE_NAME_DUPLICATE" ||
    text.includes("RULE_NAME_DUPLICATE") ||
    text.includes("RULENAMEDUPLICATE") ||
    message.includes("已存在同名") ||
    /already exists/i.test(message)
  );
}

function extractDuplicateGroupNames(message: string): string[] {
  const names = new Set<string>();
  const patterns = [/「([^」]+)」/g, /[“"]([^”"]+)[”"]/g];
  for (const pattern of patterns) {
    for (const match of message.matchAll(pattern)) {
      const name = match[1]?.trim();
      if (name) names.add(name);
    }
  }
  return [...names];
}

async function refreshKnownGroupNames(
  client: Pick<DeviceApiClient, "getLocalGroupNames">,
  appId: string,
  knownNames: Set<string>,
): Promise<string[] | null> {
  if (typeof client.getLocalGroupNames !== "function") return null;
  try {
    const existing = await client.getLocalGroupNames(appId);
    const names: string[] = [];
    for (const name of existing) {
      const trimmed = name.trim();
      if (trimmed) {
        knownNames.add(trimmed);
        names.push(trimmed);
      }
    }
    return names;
  } catch {
    return null;
  }
}

/**
 * 针对同一应用下的规则组名称去重：若目标名称已存在，自动顺延为 `名称 (2)`、`名称 (3)`。
 */
export function deduplicateAppGroupNames<T extends AppRuleDraft | SubscriptionApp>(
  app: T,
  existingNames: Iterable<string>,
): { app: T; renamedGroups: RenamedRuleGroup[] } {
  const used = new Set<string>();
  for (const name of existingNames) {
    const trimmed = name.trim();
    if (trimmed) used.add(trimmed);
  }

  const renamedGroups: RenamedRuleGroup[] = [];
  const nextGroups = app.groups.map((group) => {
    const originalName = typeof group.name === "string" ? group.name.trim() : "";
    const baseName = originalName || "自动生成规则";
    let candidate = baseName;

    if (used.has(candidate)) {
      const stem = baseName.replace(/\s*\(\d+\)$/, "").trim() || baseName;
      let seq = 2;
      while (used.has(`${stem} (${seq})`)) {
        seq += 1;
      }
      candidate = `${stem} (${seq})`;
      renamedGroups.push({ from: originalName || baseName, to: candidate });
    }

    used.add(candidate);
    return candidate === group.name ? group : { ...group, name: candidate };
  });

  return {
    app: { ...app, groups: nextGroups } as T,
    renamedGroups,
  };
}

/**
 * 导入 GKD 本地规则前先查询已有规则组名并自动消歧重名；若遇到竞态重名拒绝则顺延序号重试。
 */
export async function appendLocalRulesWithUniqueNames<
  T extends AppRuleDraft | SubscriptionApp,
>(
  client: Pick<DeviceApiClient, "appendLocalRules" | "getLocalGroupNames">,
  app: T,
): Promise<AppendLocalRulesUniqueResult<T>> {
  const knownNames = new Set<string>();
  // 旧版或测试桩未实现 getRules 时直接跳过预检，走下方重名兜底。
  await refreshKnownGroupNames(client, app.id, knownNames);

  let prepared = deduplicateAppGroupNames(app, knownNames);
  const maxAttempts = 5;

  for (let attempt = 0; attempt < maxAttempts; attempt += 1) {
    try {
      const result = await client.appendLocalRules(prepared.app);
      return {
        result,
        app: prepared.app,
        renamedGroups: prepared.renamedGroups,
      };
    } catch (cause) {
      if (!isRuleNameDuplicateError(cause) || attempt === maxAttempts - 1) {
        throw cause;
      }
      const refreshed = await refreshKnownGroupNames(client, app.id, knownNames);
      const conflicts = extractDuplicateGroupNames(
        cause instanceof Error ? cause.message : String(cause),
      );
      if (conflicts.length > 0) {
        // 只把错误消息点名的冲突组加入 knownNames，避免同批未冲突组被顺延。
        for (const name of conflicts) knownNames.add(name);
      } else if (!refreshed || refreshed.length === 0) {
        // 无法定位冲突组时保守回退，至少保证下一次尝试不会提交完全相同的一组名称。
        for (const group of prepared.app.groups) {
          const trimmed = typeof group.name === "string" ? group.name.trim() : "";
          if (trimmed) knownNames.add(trimmed);
        }
      }
      prepared = deduplicateAppGroupNames(app, knownNames);
    }
  }

  throw new Error("导入本地规则失败：规则组名称冲突");
}

async function assertJsonRpcOk(response: Response, name: string): Promise<void> {
  await assertOk(response, name);

  if (!response.headers.get("Content-Type")?.includes("application/json")) {
    return;
  }

  const clone = response.clone();
  const value = (await clone.json().catch(() => null)) as RpcError | null;
  if (value?.__error || (value && "code" in value && "message" in value)) {
    throw new DeviceApiRpcError(
      value.message || `设备接口错误: ${name}`,
      value.code === undefined || value.code === null ? "" : String(value.code),
    );
  }
}

async function assertOk(response: Response, name: string): Promise<void> {
  if (!response.ok) {
    throw new Error(`设备接口错误: ${name} ${response.status}`);
  }
}

function formatSnapshotTime(id: number): string {
  const date = new Date(id);
  if (Number.isNaN(date.getTime())) return String(id);
  return date.toLocaleString("zh-CN", {
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  });
}

/** 取 Activity 路径最后两段用于短展示；桌面/系统界面快照的 activityId 可能为 null。 */
function shortActivity(activityId: string | null | undefined): string {
  return activityId?.split(".").slice(-2).join(".") ?? "未知页面";
}
