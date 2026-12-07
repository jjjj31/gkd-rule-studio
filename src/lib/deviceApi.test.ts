import { afterEach, describe, expect, it, vi } from "vitest";
import {
  DeviceApiRpcError,
  appendLocalRulesWithUniqueNames,
  createDeviceApiClient,
  deduplicateAppGroupNames,
  isRuleNameDuplicateError,
} from "./deviceApi";
import type { DeviceServerInfo } from "../types/gkdSnapshot";
import type { RawSubscriptionDraft } from "./testSubscription";
import type { AppRuleDraft } from "../types/ruleDraft";
import type { SubscriptionApp } from "../types/subscriptionLibrary";

describe("device api", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  const app: AppRuleDraft = { id: "com.demo", name: "Demo", groups: [{
    key: 7, name: "关闭广告", rules: [{ key: 10, matches: ['[text="关闭"]'] }],
  }] };
  const stable113Info: DeviceServerInfo = {
    device: {},
    gkdAppInfo: { id: "li.songe.gkd", name: "GKD", versionName: "1.13.2" },
  };
  const beta113Info: DeviceServerInfo = {
    device: {},
    gkdAppInfo: { id: "li.songe.gkd", name: "GKD", versionName: "1.13.0-beta-2" },
  };

  it("posts a full subscription to GKD updateSubscription", async () => {
    const calls: Array<{ url: string; init: RequestInit | undefined }> = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      calls.push({ url: String(input), init });
      if (String(input).endsWith("/api/getServerInfo")) {
        return jsonResponse(stable113Info);
      }
      if (String(input).endsWith("/api/updateSubscription")) {
        return jsonResponse({ message: "ok" });
      }
      return jsonResponse({});
    });

    const client = await createDeviceApiClient("http://127.0.0.1:8888");
    const subscription: RawSubscriptionDraft = {
      id: 0,
      name: "GKD Rule Studio 测试订阅",
      version: 1,
      author: "local",
      apps: [],
    };
    await client.updateSubscription(subscription);

    const updateCall = calls.find((call) =>
      call.url.endsWith("/api/updateSubscription"),
    );
    expect(updateCall?.init?.method).toBe("POST");
    expect(updateCall?.init?.headers).toEqual({ "Content-Type": "application/json" });
    expect(updateCall?.init?.body).toBe(JSON.stringify(subscription));
  });

  it("rejects boolean field type errors before syncing a subscription", async () => {
    const calls: string[] = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      calls.push(String(input));
      if (String(input).endsWith("/api/getServerInfo")) {
        return jsonResponse(stable113Info);
      }
      return jsonResponse({ message: "ok" });
    });

    const client = await createDeviceApiClient("http://127.0.0.1:8888");
    await expect(client.updateSubscription({
      id: 0,
      name: "test",
      version: 1,
      author: "local",
      apps: [{
        id: "com.demo",
        name: "Demo",
        groups: [{
          key: 0,
          name: "g",
          rules: [{
            key: 0,
            matches: ['[vid="skip"]'],
            matchRoot: "content_container",
          }],
        }],
      }],
    } as unknown as RawSubscriptionDraft)).rejects.toThrow("rules[0].matchRoot");
    expect(calls.some((url) => url.endsWith("/api/updateSubscription"))).toBe(false);
  });

  it.each([
    ["stable 1.13.2", stable113Info],
    ["beta 1.13.0-beta-2", beta113Info],
  ])("appends local rules directly on official GKD %s and validates the returned groups", async (_label, serverInfo) => {
    const calls: Array<{ url: string; body: unknown }> = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      calls.push({ url: String(input), body: JSON.parse(String(init?.body)) });
      return jsonResponse(String(input).endsWith("getServerInfo") ? serverInfo : app.groups);
    });
    const client = await createDeviceApiClient("http://127.0.0.1:8888");
    expect(await client.appendLocalRules(app)).toEqual({ ok: true, action: "append", appId: "com.demo",
      appName: "Demo", addedGroups: 1, addedRules: 1, skippedDuplicates: 0 });
    expect(calls[1]).toEqual({ url: "http://127.0.0.1:8888/api/appendRules",
      body: { subsId: -2, groupType: 2, appId: "com.demo", source: JSON.stringify(app.groups[0]) } });
  });

  it("keeps external references, default switches and unknown fields intact", async () => {
    const external: SubscriptionApp = { id: "com.demo", name: "Demo", groups: [{
      key: 9, name: "流程", enable: false, actionCdKey: 10, custom: { keep: true },
      rules: [{ key: 10, anyMatches: "A" }, { key: 30, preKeys: [10], matches: "A" }],
    }] };
    let body: Record<string, unknown> = {};
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      if (String(input).endsWith("getServerInfo")) return jsonResponse(stable113Info);
      body = JSON.parse(String(init?.body));
      return jsonResponse(external.groups);
    });
    const client = await createDeviceApiClient("http://127.0.0.1:8888");
    await client.appendLocalRules(external);
    expect(JSON.parse(String(body.source))).toEqual(external.groups[0]);
    expect(body).not.toHaveProperty("dedupe");
  });

  it("rejects a missing root app id before writing", async () => {
    const fetch = vi.spyOn(globalThis, "fetch").mockImplementation(async () => jsonResponse(stable113Info));
    const client = await createDeviceApiClient("http://device:8888");
    await expect(client.appendLocalRules({ ...app, id: "" })).rejects.toThrow("应用包名 id");
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it("keeps a complete app source when appending multiple groups", async () => {
    const multiGroup: AppRuleDraft = { ...app, groups: [
      app.groups[0],
      { key: 8, name: "弹窗广告", rules: [{ key: 11, matches: ['[text="跳过"]'] }] },
    ] };
    let body: Record<string, unknown> = {};
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      if (String(input).endsWith("getServerInfo")) return jsonResponse(stable113Info);
      body = JSON.parse(String(init?.body));
      return jsonResponse(multiGroup.groups);
    });
    const client = await createDeviceApiClient("http://device:8888");
    await client.appendLocalRules(multiGroup);
    expect(JSON.parse(String(body.source))).toEqual(multiGroup);
  });

  it("rejects GKD versions older than 1.13 and unofficial forks on connect", async () => {
    const fetch = vi.spyOn(globalThis, "fetch").mockResolvedValue(jsonResponse({
      device: {}, gkdAppInfo: { id: "li.songe.gkd", versionName: "1.12.1" },
    }));
    await expect(createDeviceApiClient("http://device:8888")).rejects.toThrow("1.13.0");
    expect(fetch).toHaveBeenCalledTimes(1);
    fetch.mockResolvedValue(jsonResponse({
      device: {}, gkdAppInfo: { id: "li.songe.gkd.debug", versionName: "1.13.2" },
    }));
    await expect(createDeviceApiClient("http://device:8888")).rejects.toThrow("li.songe.gkd");
    expect(fetch).toHaveBeenCalledTimes(2);
  });

  it.each([{}, [{ key: 7 }], [], [{ key: 7, rules: [] }]])("does not claim success on an incomplete write response %j", async result => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async input => jsonResponse(
      String(input).endsWith("getServerInfo") ? stable113Info : result));
    const client = await createDeviceApiClient("http://device:8888");
    await expect(client.appendLocalRules(app)).rejects.toThrow("核对");
  });

  it("recognizes the official HTTP-200 business error envelope", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async input => jsonResponse(
      String(input).endsWith("getServerInfo") ? stable113Info : { code: "parse-error", message: "规则内容错误" }));
    const client = await createDeviceApiClient("http://device:8888");
    await expect(client.appendLocalRules(app)).rejects.toThrow("规则内容错误");
  });

  it("does not replay append after losing the response", async () => {
    const fetch = vi.spyOn(globalThis, "fetch").mockImplementation(async input => {
      if (String(input).endsWith("getServerInfo")) return jsonResponse(stable113Info);
      throw new TypeError("response lost");
    });
    const client = await createDeviceApiClient("http://device:8888");
    await expect(client.appendLocalRules(app)).rejects.toThrow("response lost");
    expect(fetch).toHaveBeenCalledTimes(2);
  });

  it("deletes a snapshot through GKD deleteSnapshot", async () => {
    const calls: Array<{ url: string; init: RequestInit | undefined }> = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      calls.push({ url: String(input), init });
      if (String(input).endsWith("/api/getServerInfo")) return jsonResponse(stable113Info);
      if (String(input).endsWith("/api/deleteSnapshot")) {
        return jsonResponse({ message: "success" });
      }
      return jsonResponse({});
    });

    const client = await createDeviceApiClient("http://127.0.0.1:8888");
    await expect(client.deleteSnapshot(1786809355977)).resolves.toBeUndefined();

    const deleteCall = calls.find((call) => call.url.endsWith("/api/deleteSnapshot"));
    expect(deleteCall?.url).toBe("http://127.0.0.1:8888/api/deleteSnapshot");
    expect(deleteCall?.init?.method).toBe("POST");
    expect(deleteCall?.init?.headers).toEqual({ "Content-Type": "application/json" });
    expect(deleteCall?.init?.body).toBe(JSON.stringify({ id: 1786809355977 }));
  });

  it("treats SnapshotMissingOrDeleted as an already deleted snapshot", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) =>
      String(input).endsWith("/api/getServerInfo")
        ? jsonResponse(stable113Info)
        : jsonResponse({ code: "SNAPSHOT_NOT_FOUND", message: "快照不存在或已删除" }),
    );
    const client = await createDeviceApiClient("http://device:8888");
    await expect(client.deleteSnapshot(42)).resolves.toBeUndefined();
  });

  it("does not swallow unrelated deleteSnapshot business errors", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) =>
      String(input).endsWith("/api/getServerInfo")
        ? jsonResponse(stable113Info)
        : jsonResponse({ code: "INTERNAL_ERROR", message: "内部错误" }),
    );
    const client = await createDeviceApiClient("http://device:8888");
    await expect(client.deleteSnapshot(42)).rejects.toThrow("内部错误");
  });

  it("does not treat a generic missing-resource error as a deleted snapshot", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) =>
      String(input).endsWith("/api/getServerInfo")
        ? jsonResponse(stable113Info)
        : jsonResponse({ code: "INTERNAL_ERROR", message: "目标资源不存在" }),
    );
    const client = await createDeviceApiClient("http://device:8888");
    await expect(client.deleteSnapshot(42)).rejects.toThrow("目标资源不存在");
  });

  it("throws when deleting a snapshot fails at the network layer", async () => {
    const fetch = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      if (String(input).endsWith("/api/getServerInfo")) return jsonResponse(stable113Info);
      throw new TypeError("network down");
    });
    const client = await createDeviceApiClient("http://device:8888");
    await expect(client.deleteSnapshot(42)).rejects.toThrow("network down");
    expect(fetch).toHaveBeenCalledTimes(2);
  });

  it("deduplicates duplicate group names against existing GKD groups and within the same import", () => {
    const draft: AppRuleDraft = {
      id: "com.demo",
      name: "Demo",
      groups: [
        { key: 0, name: "开屏广告", rules: [{ key: 0, matches: ['[text="跳过"]'] }] },
        { key: 1, name: "开屏广告", rules: [{ key: 0, matches: ['[vid="skip"]'] }] },
      ],
    };
    const resolved = deduplicateAppGroupNames(draft, ["开屏广告", "开屏广告 (2)"]);
    expect(resolved.app.groups.map((g) => g.name)).toEqual([
      "开屏广告 (3)",
      "开屏广告 (4)",
    ]);
    expect(resolved.renamedGroups).toEqual([
      { from: "开屏广告", to: "开屏广告 (3)" },
      { from: "开屏广告", to: "开屏广告 (4)" },
    ]);
  });

  it("queries existing group names via getRules and avoids duplicate name error on import", async () => {
    const calls: Array<{ url: string; body: unknown }> = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      const body = JSON.parse(String(init?.body));
      calls.push({ url, body });
      if (url.endsWith("/api/getServerInfo")) return jsonResponse(stable113Info);
      if (url.endsWith("/api/getRules")) {
        return jsonResponse({
          subscription: {
            apps: [{ id: "com.demo", groups: [{ key: 0, name: "开屏广告" }] }],
          },
        });
      }
      const source = JSON.parse(String(body.source));
      return jsonResponse([{ key: 1, name: source.name, rules: source.rules }]);
    });

    const client = await createDeviceApiClient("http://127.0.0.1:8888");
    const splashApp: AppRuleDraft = {
      id: "com.demo",
      name: "Demo",
      groups: [{ key: 0, name: "开屏广告", rules: [{ key: 0, matches: ['[vid="skip"]'] }] }],
    };

    const out = await appendLocalRulesWithUniqueNames(client, splashApp);
    expect(out.renamedGroups).toEqual([{ from: "开屏广告", to: "开屏广告 (2)" }]);
    expect(out.app.groups[0].name).toBe("开屏广告 (2)");
    expect(calls.map((c) => c.url)).toEqual([
      "http://127.0.0.1:8888/api/getServerInfo",
      "http://127.0.0.1:8888/api/getRules",
      "http://127.0.0.1:8888/api/appendRules",
    ]);
  });

  it("retries with incremented suffix when appendRules rejects with duplicate group name", async () => {
    const submittedNames: string[] = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.endsWith("/api/getServerInfo")) return jsonResponse(stable113Info);
      if (url.endsWith("/api/getRules")) {
        return new Response("not found", { status: 404 });
      }
      const body = JSON.parse(String(init?.body));
      const source = JSON.parse(String(body.source));
      submittedNames.push(source.name);
      if (source.name === "开屏广告") {
        return jsonResponse({ code: "RULE_NAME_DUPLICATE", message: "已存在同名「开屏广告」规则" });
      }
      return jsonResponse([{ key: 1, name: source.name, rules: source.rules }]);
    });

    const client = await createDeviceApiClient("http://127.0.0.1:8888");
    const splashApp: AppRuleDraft = {
      id: "com.demo",
      name: "Demo",
      groups: [{ key: 0, name: "开屏广告", rules: [{ key: 0, matches: ['[vid="skip"]'] }] }],
    };

    const out = await appendLocalRulesWithUniqueNames(client, splashApp);
    expect(submittedNames).toEqual(["开屏广告", "开屏广告 (2)"]);
    expect(out.renamedGroups).toEqual([{ from: "开屏广告", to: "开屏广告 (2)" }]);
    expect(isRuleNameDuplicateError(new DeviceApiRpcError("已存在同名「开屏广告」规则", "RULE_NAME_DUPLICATE"))).toBe(true);
    expect(isRuleNameDuplicateError(new DeviceApiRpcError("规则内容错误", "PARSE_ERROR"))).toBe(false);
  });

  it("only advances the group named by the duplicate error, not its healthy sibling", async () => {
    const submittedNames: string[][] = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.endsWith("/api/getServerInfo")) return jsonResponse(stable113Info);
      if (url.endsWith("/api/getRules")) {
        return new Response("not found", { status: 404 });
      }
      const body = JSON.parse(String(init?.body));
      const source = JSON.parse(String(body.source));
      const groups = Array.isArray(source) ? source : source.groups;
      const names = groups.map((group: { name: string }) => group.name);
      submittedNames.push(names);
      if (names.includes("开屏广告")) {
        return jsonResponse({
          code: "RULE_NAME_DUPLICATE",
          message: "已存在同名「开屏广告」规则",
        });
      }
      return jsonResponse(
        groups.map((group: { key: number; name: string; rules: unknown[] }) => ({
          key: group.key,
          name: group.name,
          rules: group.rules,
        })),
      );
    });

    const client = await createDeviceApiClient("http://127.0.0.1:8888");
    const multiGroup: AppRuleDraft = {
      id: "com.demo",
      name: "Demo",
      groups: [
        { key: 7, name: "开屏广告", rules: [{ key: 10, matches: ['[vid="skip"]'] }] },
        { key: 8, name: "弹窗广告", rules: [{ key: 11, matches: ['[text="关闭"]'] }] },
      ],
    };

    const out = await appendLocalRulesWithUniqueNames(client, multiGroup);
    expect(submittedNames).toEqual([
      ["开屏广告", "弹窗广告"],
      ["开屏广告 (2)", "弹窗广告"],
    ]);
    expect(out.app.groups.map((group) => group.name)).toEqual([
      "开屏广告 (2)",
      "弹窗广告",
    ]);
    expect(out.renamedGroups).toEqual([{ from: "开屏广告", to: "开屏广告 (2)" }]);
  });
});

function jsonResponse(value: unknown): Response {
  return new Response(JSON.stringify(value), {
    status: 200,
    headers: {
      "Content-Type": "application/json",
    },
  });
}
