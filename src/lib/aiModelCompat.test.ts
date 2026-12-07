import { afterEach, describe, expect, it, vi } from "vitest";
import {
  applyAiProfileAutoTune,
  buildAiModelsUrl,
  buildAiRequestPayload,
  buildAiThinkingParams,
  buildChatCompletionsUrl,
  categorizeAiError,
  detectAiThinkingFamily,
  extractAiErrorMessageFromBody,
  fetchAiModels,
  mergeSavedAiProfileConfig,
  normalizeAiBaseUrl,
  normalizeAiConfig,
  parseAiModelsResponse,
  requestAiCandidatesDetailed,
  resolveAiMaxTokensField,
  testAiConnection,
  upsertAiProfile,
  withAiProfileModelChange,
  type AiModelConfig,
  type AiModelProfileStore,
} from "./aiModel";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

function successResponse(content = "{ candidates: [] }", finishReason = "stop") {
  return JSON.stringify({
    choices: [
      {
        message: { content },
        finish_reason: finishReason,
      },
    ],
  });
}

function stubFetch(
  responses: Array<{ status: number; body: string }>,
): { calls: Array<{ url: string; init: RequestInit }>; mock: ReturnType<typeof vi.fn> } {
  const calls: Array<{ url: string; init: RequestInit }> = [];
  const mock = vi.fn(async (url: RequestInfo | URL, init?: RequestInit) => {
    calls.push({ url: String(url), init: init ?? {} });
    const next = responses.shift();
    if (!next) throw new Error("测试没有准备更多响应");
    return new Response(next.body, {
      status: next.status,
      headers: { "Content-Type": "application/json" },
    });
  });
  vi.stubGlobal("fetch", mock);
  return { calls, mock };
}

function stubAndroidBridge(handlers: {
  postJson?: (
    requestId: string,
    url: string,
    headersJson: string,
    bodyJson: string,
    timeoutMs: number,
  ) => void;
  getJson?: (
    requestId: string,
    url: string,
    headersJson: string,
    timeoutMs: number,
  ) => void;
}): {
  __GkdAndroidBridgeResult?: (id: string, result: unknown) => void;
  GkdAndroidBridge: typeof handlers;
} {
  const win: {
    __GkdAndroidBridgeResult?: (id: string, result: unknown) => void;
    GkdAndroidBridge: typeof handlers;
    setTimeout: typeof setTimeout;
    clearTimeout: typeof clearTimeout;
  } = {
    __GkdAndroidBridgeResult: undefined,
    GkdAndroidBridge: handlers,
    setTimeout: globalThis.setTimeout,
    clearTimeout: globalThis.clearTimeout,
  };
  vi.stubGlobal("window", win);
  return win;
}

const baseConfig = (patch: Partial<AiModelConfig> = {}): AiModelConfig =>
  normalizeAiConfig({
    baseURL: "https://api.example.com/v1",
    apiKey: "demo-key",
    model: "gpt-4.1-mini",
    ...patch,
  });

describe("OpenAI-compatible base URL normalization", () => {
  it("cleans full-width, zero-width and duplicate version segments", () => {
    expect(
      normalizeAiBaseUrl(
        " ｈｔｔｐｓ：／／ａｐｉ．ｅｘａｍｐｌｅ．ｃｏｍ／ｖ１／ｖ１\u200B ",
      ),
    ).toBe("https://api.example.com/v1");
    expect(
      buildChatCompletionsUrl("https://api.example.com/v1/v1/"),
    ).toBe("https://api.example.com/v1/chat/completions");
    expect(
      buildChatCompletionsUrl("https://api.example.com//v1//v1"),
    ).toBe("https://api.example.com/v1/chat/completions");
  });

  it("fills common vendor base paths", () => {
    expect(buildChatCompletionsUrl("https://api.openai.com")).toBe(
      "https://api.openai.com/v1/chat/completions",
    );
    expect(buildChatCompletionsUrl("https://open.bigmodel.cn")).toBe(
      "https://open.bigmodel.cn/api/paas/v4/chat/completions",
    );
    expect(buildChatCompletionsUrl("https://ark.cn-beijing.volces.com")).toBe(
      "https://ark.cn-beijing.volces.com/api/v3/chat/completions",
    );
    expect(buildChatCompletionsUrl("https://dashscope.aliyuncs.com")).toBe(
      "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
    );
    expect(
      buildChatCompletionsUrl("https://generativelanguage.googleapis.com"),
    ).toBe(
      "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    );
    expect(buildChatCompletionsUrl("https://openrouter.ai")).toBe(
      "https://openrouter.ai/api/v1/chat/completions",
    );
    expect(buildChatCompletionsUrl("https://api.deepseek.com/beta")).toBe(
      "https://api.deepseek.com/beta/chat/completions",
    );
  });

  it("builds the models endpoint from the same normalized base", () => {
    expect(buildAiModelsUrl("https://api.openai.com/v1/chat/completions")).toBe(
      "https://api.openai.com/v1/models",
    );
    expect(buildAiModelsUrl("https://open.bigmodel.cn")).toBe(
      "https://open.bigmodel.cn/api/paas/v4/models",
    );
  });

  it("rejects Anthropic-native and Responses endpoints with actionable hints", () => {
    expect(() => buildChatCompletionsUrl("https://api.anthropic.com/v1")).toThrow(
      /Anthropic 原生接口/,
    );
    expect(() =>
      buildChatCompletionsUrl("https://api.example.com/v1/messages"),
    ).toThrow(/Anthropic 原生接口/);
    expect(() =>
      buildChatCompletionsUrl("https://api.example.com/v1/responses"),
    ).toThrow(/Responses 端点/);
    expect(() =>
      buildChatCompletionsUrl("https://proxy.example/anthropic"),
    ).toThrow(/Anthropic 原生接口/);
    expect(() =>
      buildChatCompletionsUrl("https://open.bigmodel.cn/api/anthropic"),
    ).toThrow(/Anthropic 原生接口/);
    expect(() => normalizeAiBaseUrl("ftp://api.example.com")).toThrow(
      /http\(s\)/,
    );
  });
});

describe("thinking level translation", () => {
  it("detects high-confidence model families", () => {
    expect(detectAiThinkingFamily("gpt-5-mini")).toBe("openai-reasoning");
    expect(detectAiThinkingFamily("o3-mini")).toBe("openai-reasoning");
    expect(detectAiThinkingFamily("gemini-2.5-pro")).toBe("gemini");
    expect(detectAiThinkingFamily("qwen3-235b-a22b")).toBe("qwen");
    expect(detectAiThinkingFamily("glm-4.6")).toBe("glm");
    expect(detectAiThinkingFamily("deepseek-chat")).toBe("unknown");
  });

  it("maps levels to provider fields and stays silent for unknown models", () => {
    expect(buildAiThinkingParams("gpt-5-mini", "medium")).toEqual({
      reasoning_effort: "medium",
    });
    expect(buildAiThinkingParams("o3-mini", "off")).toEqual({
      reasoning_effort: "minimal",
    });
    expect(buildAiThinkingParams("gemini-2.5-pro", "low")).toEqual({
      reasoning_effort: "low",
    });
    expect(buildAiThinkingParams("gemini-2.5-pro", "off")).toEqual({
      reasoning_effort: "none",
    });
    expect(buildAiThinkingParams("qwen3-235b-a22b", "high")).toEqual({
      enable_thinking: true,
      thinking_budget: 8192,
    });
    expect(buildAiThinkingParams("glm-4.6", "low")).toEqual({
      thinking: { type: "enabled" },
    });
    expect(buildAiThinkingParams("glm-4.6", "off")).toEqual({
      thinking: { type: "disabled" },
    });
    expect(buildAiThinkingParams("deepseek-chat", "high")).toEqual({});
    expect(buildAiThinkingParams("gpt-5-mini", "none")).toEqual({});
  });

  it("uses max_completion_tokens for OpenAI reasoning models by default", () => {
    expect(
      resolveAiMaxTokensField(baseConfig({ model: "gpt-5-mini" })),
    ).toBe("max_completion_tokens");
    expect(resolveAiMaxTokensField(baseConfig({ model: "gpt-4.1-mini" }))).toBe(
      "max_tokens",
    );
  });

  it("clears learned limits when the base URL or model changes", () => {
    const previous = baseConfig({
      maxTokens: 32768,
      maxTokensCeiling: 32768,
      maxTokensField: "max_completion_tokens",
      thinkingUnsupported: true,
    });
    expect(
      withAiProfileModelChange(previous, {
        ...previous,
        temperature: 0.5,
      }),
    ).toMatchObject({
      maxTokensCeiling: 32768,
      maxTokensField: "max_completion_tokens",
      thinkingUnsupported: true,
    });
    expect(
      withAiProfileModelChange(previous, {
        ...previous,
        model: "gpt-5-mini",
      }),
    ).toMatchObject({
      maxTokens: 16384,
      maxTokensCeiling: 0,
      maxTokensField: "auto",
      thinkingUnsupported: false,
    });
  });
});

describe("max tokens and thinking self-healing", () => {
  it("caps the initial request at a previously learned ceiling", async () => {
    const { calls } = stubFetch([{ status: 200, body: successResponse() }]);

    await requestAiCandidatesDetailed({
      config: baseConfig({ maxTokens: 32768, maxTokensCeiling: 16384 }),
      messages: [{ role: "user", content: "生成规则" }],
    });

    expect(JSON.parse(String(calls[0]!.init.body))).toMatchObject({
      max_tokens: 16384,
    });
  });

  it("raises the output budget after a length truncation and persists it", async () => {
    const { calls } = stubFetch([
      {
        status: 200,
        body: successResponse("{ candidates: [", "length"),
      },
      {
        status: 200,
        body: successResponse(),
      },
    ]);
    const adjustments: Array<Partial<AiModelConfig>> = [];

    const result = await requestAiCandidatesDetailed({
      config: baseConfig({ maxTokens: 16384 }),
      messages: [{ role: "user", content: "生成规则" }],
      onConfigAdjusted: (patch) => adjustments.push(patch),
    });

    expect(result.candidates).toEqual([]);
    expect(calls).toHaveLength(2);
    expect(JSON.parse(String(calls[0]!.init.body))).toMatchObject({
      max_tokens: 16384,
    });
    expect(JSON.parse(String(calls[1]!.init.body))).toMatchObject({
      max_tokens: 32768,
    });
    expect(adjustments).toContainEqual({ maxTokens: 32768 });
  });

  it("falls back to the server maximum when max_tokens is rejected", async () => {
    const { calls } = stubFetch([
      {
        status: 400,
        body: JSON.stringify({
          error: { message: "max_tokens is too large: maximum is 8192" },
        }),
      },
      { status: 200, body: successResponse() },
    ]);
    const adjustments: Array<Partial<AiModelConfig>> = [];

    await requestAiCandidatesDetailed({
      config: baseConfig({ maxTokens: 16384 }),
      messages: [{ role: "user", content: "生成规则" }],
      onConfigAdjusted: (patch) => adjustments.push(patch),
    });

    expect(JSON.parse(String(calls[1]!.init.body))).toMatchObject({
      max_tokens: 8192,
    });
    expect(adjustments).toContainEqual({
      maxTokens: 8192,
      maxTokensCeiling: 8192,
    });
  });

  it("falls back to 8192 and remembers 8192 without a parsed maximum", async () => {
    const { calls } = stubFetch([
      {
        status: 400,
        body: JSON.stringify({
          error: { message: "max_tokens is not supported for this model" },
        }),
      },
      { status: 200, body: successResponse() },
    ]);
    const adjustments: Array<Partial<AiModelConfig>> = [];

    await requestAiCandidatesDetailed({
      config: baseConfig({ maxTokens: 16384 }),
      messages: [{ role: "user", content: "生成规则" }],
      onConfigAdjusted: (patch) => adjustments.push(patch),
    });

    expect(JSON.parse(String(calls[1]!.init.body))).toMatchObject({
      max_tokens: 8192,
    });
    expect(adjustments).toContainEqual({
      maxTokens: 8192,
      maxTokensCeiling: 8192,
    });
  });

  it("never resends a rejected max_tokens value after an unparsed fallback", async () => {
    const { calls } = stubFetch([
      {
        status: 400,
        body: JSON.stringify({
          error: { message: "max_tokens is not supported for this model" },
        }),
      },
      { status: 200, body: successResponse("{ candidates: [] }", "length") },
    ]);
    const adjustments: Array<Partial<AiModelConfig>> = [];

    const result = await requestAiCandidatesDetailed({
      config: baseConfig({ maxTokens: 16384 }),
      messages: [{ role: "user", content: "生成规则" }],
      onConfigAdjusted: (patch) => adjustments.push(patch),
    });

    expect(result.candidates).toEqual([]);
    expect(calls).toHaveLength(2);
    expect(JSON.parse(String(calls[0]!.init.body))).toMatchObject({
      max_tokens: 16384,
    });
    expect(JSON.parse(String(calls[1]!.init.body))).toMatchObject({
      max_tokens: 8192,
    });
    expect(adjustments).toContainEqual({
      maxTokens: 8192,
      maxTokensCeiling: 8192,
    });
  });

  it("drops Gemini reasoning_effort none when the provider rejects it", async () => {
    const { calls } = stubFetch([
      {
        status: 400,
        body: JSON.stringify({
          error: { message: "Unknown parameter: reasoning_effort" },
        }),
      },
      { status: 200, body: successResponse() },
    ]);
    const adjustments: Array<Partial<AiModelConfig>> = [];

    await requestAiCandidatesDetailed({
      config: baseConfig({
        model: "gemini-2.5-flash",
        thinkingLevel: "off",
      }),
      messages: [{ role: "user", content: "生成规则" }],
      onConfigAdjusted: (patch) => adjustments.push(patch),
    });

    expect(JSON.parse(String(calls[0]!.init.body))).toMatchObject({
      reasoning_effort: "none",
    });
    expect(JSON.parse(String(calls[1]!.init.body))).not.toHaveProperty(
      "reasoning_effort",
    );
    expect(adjustments).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ thinkingUnsupported: true }),
      ]),
    );
  });

  it("retries without thinking fields when the provider rejects them", async () => {
    const { calls } = stubFetch([
      {
        status: 400,
        body: JSON.stringify({
          error: { message: "Unknown parameter: reasoning_effort" },
        }),
      },
      { status: 200, body: successResponse() },
    ]);
    const adjustments: Array<Partial<AiModelConfig>> = [];

    await requestAiCandidatesDetailed({
      config: baseConfig({
        model: "gpt-5-mini",
        thinkingLevel: "medium",
      }),
      messages: [{ role: "user", content: "生成规则" }],
      onConfigAdjusted: (patch) => adjustments.push(patch),
    });

    expect(JSON.parse(String(calls[0]!.init.body))).toMatchObject({
      reasoning_effort: "medium",
    });
    expect(JSON.parse(String(calls[1]!.init.body))).not.toHaveProperty(
      "reasoning_effort",
    );
    expect(adjustments).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ thinkingUnsupported: true }),
      ]),
    );
  });

  it("switches max_tokens to max_completion_tokens when the provider asks", async () => {
    const { calls } = stubFetch([
      {
        status: 400,
        body: JSON.stringify({
          error: {
            message:
              "Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead.",
          },
        }),
      },
      { status: 200, body: successResponse() },
    ]);
    const adjustments: Array<Partial<AiModelConfig>> = [];

    await requestAiCandidatesDetailed({
      config: baseConfig({
        model: "o3-mini",
        maxTokensField: "max_tokens",
      }),
      messages: [{ role: "user", content: "生成规则" }],
      onConfigAdjusted: (patch) => adjustments.push(patch),
    });

    const retryBody = JSON.parse(String(calls[1]!.init.body));
    expect(retryBody).toMatchObject({ max_completion_tokens: 16384 });
    expect(retryBody).not.toHaveProperty("max_tokens");
    expect(adjustments).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          maxTokensField: "max_completion_tokens",
        }),
      ]),
    );
  });

  it("passes 4xx response bodies through to the caller", async () => {
    stubFetch([
      {
        status: 400,
        body: JSON.stringify({ error: { message: "模型不存在" } }),
      },
    ]);

    await expect(
      requestAiCandidatesDetailed({
        config: baseConfig(),
        messages: [{ role: "user", content: "生成规则" }],
      }),
    ).rejects.toThrow(/模型不存在/);
  });

  it("redacts the configured API key from 4xx response bodies", async () => {
    stubFetch([
      {
        status: 400,
        body: JSON.stringify({
          error: { message: "invalid api key: demo-key" },
        }),
      },
    ]);

    const error = (await requestAiCandidatesDetailed({
      config: baseConfig(),
      messages: [{ role: "user", content: "生成规则" }],
    }).catch((cause: unknown) => cause)) as Error;

    expect(error.message).toContain("[REDACTED]");
    expect(error.message).not.toContain("demo-key");
  });

  it("passes Android bridge 4xx bodies through and self-heals thinking", async () => {
    const bodies: string[] = [];
    let call = 0;
    const win = stubAndroidBridge({
      postJson: (requestId, _url, _headers, bodyJson) => {
        bodies.push(bodyJson);
        call += 1;
        const result =
          call === 1
            ? {
                ok: false,
                status: 400,
                body: JSON.stringify({
                  error: { message: "Unknown parameter: reasoning_effort" },
                }),
                error: "HTTP 400",
              }
            : { ok: true, status: 200, body: successResponse() };
        win.__GkdAndroidBridgeResult?.(requestId, result);
      },
    });

    await requestAiCandidatesDetailed({
      config: baseConfig({
        model: "gpt-5-mini",
        thinkingLevel: "low",
      }),
      messages: [{ role: "user", content: "生成规则" }],
    });

    expect(bodies).toHaveLength(2);
    expect(JSON.parse(bodies[0]!)).toMatchObject({
      reasoning_effort: "low",
    });
    expect(JSON.parse(bodies[1]!)).not.toHaveProperty("reasoning_effort");
  });
});

describe("lightweight connection test", () => {
  it("accepts any 2xx response without requiring rule JSON5", async () => {
    const { calls } = stubFetch([{ status: 200, body: "OK" }]);

    await expect(testAiConnection(baseConfig())).resolves.toContain(
      "连接成功（HTTP 200",
    );
    expect(JSON.parse(String(calls[0]!.init.body))).toMatchObject({
      model: "gpt-4.1-mini",
      max_tokens: 1,
    });
  });

  it("surfaces the 4xx body when the connection test fails", async () => {
    stubFetch([
      {
        status: 400,
        body: JSON.stringify({
          error: { message: "invalid model: no-such-model" },
        }),
      },
    ]);

    await expect(
      testAiConnection(baseConfig({ model: "no-such-model" })),
    ).rejects.toThrow(/invalid model: no-such-model/);
  });

  it("retries with 16 tokens when the provider rejects max_tokens: 1 as too small", async () => {
    const { calls } = stubFetch([
      {
        status: 400,
        body: JSON.stringify({
          error: { message: "max_tokens must be greater than or equal to 16" },
        }),
      },
      { status: 200, body: "OK" },
    ]);

    await expect(testAiConnection(baseConfig())).resolves.toContain(
      "连接成功（HTTP 200",
    );
    expect(calls).toHaveLength(2);
    expect(JSON.parse(String(calls[0]!.init.body))).toMatchObject({
      max_tokens: 1,
    });
    expect(JSON.parse(String(calls[1]!.init.body))).toMatchObject({
      max_tokens: 16,
    });
  });
});

describe("error diagnosis", () => {
  it("explains truncation, rejected limits and rejected thinking fields", () => {
    expect(
      categorizeAiError(
        new Error(
          "模型输出被截断（finish_reason=length），当前输出上限 8192 tokens",
        ),
      ),
    ).toMatchObject({
      category: "server",
      hint: expect.stringContaining("输出上限"),
    });
    expect(
      categorizeAiError(
        new Error("模型请求失败 400: max_tokens is too large: maximum is 8192"),
      ),
    ).toMatchObject({
      category: "http",
      hint: expect.stringContaining("输出上限"),
    });
    expect(
      categorizeAiError(
        new Error("模型请求失败 400: Unknown parameter: reasoning_effort"),
      ),
    ).toMatchObject({
      category: "http",
      hint: expect.stringContaining("思考参数"),
    });
    expect(
      categorizeAiError(new Error("模型请求失败 400: invalid model")),
    ).toMatchObject({
      category: "http",
      hint: expect.stringContaining("响应体原文"),
    });
  });
});

describe("model list", () => {
  it("parses data/models/array shapes and de-duplicates ids", () => {
    expect(
      parseAiModelsResponse(
        JSON.stringify({
          data: [{ id: "gpt-4.1-mini" }, { id: "gpt-5" }, { id: "gpt-5" }],
        }),
      ),
    ).toEqual(["gpt-4.1-mini", "gpt-5"]);
    expect(
      parseAiModelsResponse(
        JSON.stringify({ models: [{ name: "glm-4.6" }, "glm-4.5"] }),
      ),
    ).toEqual(["glm-4.5", "glm-4.6"]);
    expect(parseAiModelsResponse(JSON.stringify(["b", "a"]))).toEqual([
      "a",
      "b",
    ]);
  });

  it("fetches /models over the web channel", async () => {
    const { calls } = stubFetch([
      {
        status: 200,
        body: JSON.stringify({
          data: [{ id: "gpt-5" }, { id: "gpt-4.1-mini" }],
        }),
      },
    ]);

    await expect(fetchAiModels(baseConfig())).resolves.toEqual([
      "gpt-4.1-mini",
      "gpt-5",
    ]);
    expect(calls[0]!.url).toBe("https://api.example.com/v1/models");
    expect(calls[0]!.init.method).toBe("GET");
    expect(calls[0]!.init.headers).toMatchObject({
      Authorization: "Bearer demo-key",
    });
  });

  it("uses the Android getJson bridge and surfaces 4xx bodies", async () => {
    const calls: Array<{ url: string; headers: string }> = [];
    const win = stubAndroidBridge({
      getJson: (requestId, url, headersJson) => {
        calls.push({ url, headers: headersJson });
        win.__GkdAndroidBridgeResult?.(requestId, {
          ok: false,
          status: 401,
          body: JSON.stringify({ error: { message: "invalid api key" } }),
          error: "HTTP 401",
        });
      },
    });

    await expect(fetchAiModels(baseConfig())).rejects.toThrow(/invalid api key/);
    expect(calls[0]!.url).toBe("https://api.example.com/v1/models");
    expect(JSON.parse(calls[0]!.headers)).toMatchObject({
      Authorization: "Bearer demo-key",
    });
  });

  it("builds a request payload with the configured thinking level", async () => {
    const payload = await buildAiRequestPayload({
      config: baseConfig({
        model: "gpt-5-mini",
        thinkingLevel: "high",
      }),
      messages: [{ role: "user", content: "hi" }],
    });
    expect(JSON.parse(payload.body)).toMatchObject({
      max_completion_tokens: 16384,
      reasoning_effort: "high",
    });
  });
});

describe("profile auto-tune persistence and secret redaction", () => {
  it("preserves current activeId when background auto-tune updates another profile", () => {
    const profileA = {
      id: "profile-a",
      name: "A",
      config: baseConfig({ model: "gpt-4.1-mini" }),
    };
    const profileB = {
      id: "profile-b",
      name: "B",
      config: baseConfig({ model: "deepseek-chat" }),
    };
    const store: AiModelProfileStore = {
      activeId: "profile-b",
      profiles: [profileA, profileB],
    };

    const result = applyAiProfileAutoTune(
      store,
      "profile-a",
      profileA.config,
      { maxTokensCeiling: 8192, maxTokensField: "max_tokens", thinkingUnsupported: true },
    );

    expect(result.store.activeId).toBe("profile-b");
    expect(result.store.profiles.find((p) => p.id === "profile-a")?.config).toMatchObject({
      maxTokensCeiling: 8192,
      maxTokensField: "max_tokens",
      thinkingUnsupported: true,
    });
    expect(upsertAiProfile(store, profileA, { activate: false }).activeId).toBe("profile-b");

    const skipped = applyAiProfileAutoTune(
      store,
      "profile-a",
      baseConfig({ model: "other-model" }),
      { maxTokensCeiling: 8192 },
    );
    expect(skipped.updatedProfile).toBeNull();
    expect(skipped.skippedReason).toBe("target-changed");
  });

  it("keeps disk-learned auto-tune fields when saving an older dialog draft for the same target", () => {
    const diskConfig = baseConfig({
      maxTokens: 32768,
      maxTokensCeiling: 16384,
      maxTokensField: "max_completion_tokens",
      thinkingUnsupported: true,
      thinkingLevel: "low",
    });
    const staleDraft = baseConfig({
      temperature: 0.4,
      maxTokens: 16384,
      maxTokensCeiling: 0,
      maxTokensField: "auto",
      thinkingUnsupported: false,
      thinkingLevel: "low",
    });

    expect(mergeSavedAiProfileConfig(diskConfig, staleDraft)).toMatchObject({
      temperature: 0.4,
      maxTokens: 32768,
      maxTokensCeiling: 16384,
      maxTokensField: "max_completion_tokens",
      thinkingUnsupported: true,
    });

    expect(
      mergeSavedAiProfileConfig(diskConfig, { ...staleDraft, thinkingLevel: "high" }),
    ).toMatchObject({
      thinkingLevel: "high",
      thinkingUnsupported: false,
      maxTokensCeiling: 16384,
    });

    expect(
      mergeSavedAiProfileConfig(diskConfig, { ...staleDraft, model: "gpt-5-mini" }),
    ).toMatchObject({
      model: "gpt-5-mini",
      maxTokens: 16384,
      maxTokensCeiling: 0,
      maxTokensField: "auto",
      thinkingUnsupported: false,
    });
  });

  it("detects string and code-only 2xx error bodies in testAiConnection", async () => {
    stubFetch([
      {
        status: 200,
        body: JSON.stringify({ error: "rate limit for relay-custom-token-999" }),
      },
      {
        status: 200,
        body: JSON.stringify({ error: { code: "quota_exceeded" } }),
      },
    ]);

    await expect(
      testAiConnection(baseConfig({ apiKey: "relay-custom-token-999" })),
    ).rejects.toThrow(/rate limit/);
    await expect(testAiConnection(baseConfig())).rejects.toThrow(/quota_exceeded/);
    expect(
      extractAiErrorMessageFromBody(
        JSON.stringify({ error: "bad secret=relay-custom-token-999" }),
        "relay-custom-token-999",
      ),
    ).not.toContain("relay-custom-token-999");
  });

  it("redacts non-standard apiKey literals inside Android bridge logs and fallback errors", async () => {
    const customKey = "customrelaytokenxyz123";
    const logs: string[] = [];
    const win = stubAndroidBridge({
      postJson: (requestId) => {
        win.__GkdAndroidBridgeResult?.(requestId, {
          ok: false,
          status: 0,
          body: "",
          error: `socket failed with ${customKey}`,
        });
      },
    });

    await expect(
      testAiConnection(baseConfig({ apiKey: customKey }), (line) => logs.push(line)),
    ).rejects.toThrow(/\[REDACTED\]/);
    expect(logs.join("\n")).not.toContain(customKey);
    expect(logs.join("\n")).toContain("[REDACTED]");
  });

  it("redacts non-standard apiKey literals inside thinking-unsupported self-heal logs", async () => {
    const customKey = "relayplainsecret4242";
    const logs: string[] = [];
    let attempt = 0;
    vi.stubGlobal("fetch", async () => {
      attempt += 1;
      if (attempt === 1) {
        throw new Error(`Unknown parameter: reasoning_effort for ${customKey}`);
      }
      return {
        ok: true,
        status: 200,
        text: async () => successResponse(),
      };
    });

    await requestAiCandidatesDetailed({
      config: baseConfig({
        model: "gemini-2.5-flash",
        apiKey: customKey,
        thinkingLevel: "high",
      }),
      messages: [{ role: "user", content: "生成规则" }],
      onDebugLog: (line) => logs.push(line),
    });

    const selfHealLog = logs.find((line) =>
      line.includes("self-heal:thinking-unsupported"),
    );
    expect(selfHealLog).toBeDefined();
    expect(selfHealLog).not.toContain(customKey);
    expect(selfHealLog).toContain("[REDACTED]");
  });
});
