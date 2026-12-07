import { describe, expect, it } from "vitest";
import {
  REDACTED_SECRET,
  redactSecretValue,
  redactSecrets,
} from "./secretRedaction";

describe("secretRedaction", () => {
  it("redacts known literal secrets longest-first without touching safe placeholders", () => {
    const text = [
      "primary=custom-relay-token-full-998877",
      "secondary=custom-relay-token",
      "already=[REDACTED]",
      "hidden=[已隐藏]",
      "masked=****",
    ].join("\n");

    const result = redactSecrets(text, {
      secrets: ["custom-relay-token", "custom-relay-token-full-998877", "[REDACTED]", ""],
    });

    expect(result).not.toContain("custom-relay-token");
    expect(result).toContain(`primary=${REDACTED_SECRET}`);
    expect(result).toContain(`secondary=${REDACTED_SECRET}`);
    expect(result).toContain("already=[REDACTED]");
    expect(result).toContain("hidden=[已隐藏]");
    expect(result).toContain("masked=****");
  });

  it("redacts standalone provider API keys, JWTs, and PEM private keys", () => {
    const glmKey = "0123456789abcdef0123456789abcdef.AbCdEf123456";
    const jwt =
      "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkdLRCJ9.dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    const pem = [
      "-----BEGIN RSA PRIVATE KEY-----",
      "MIIEowIBAAKCAQEAtokenline1",
      "tokenline2",
      "-----END RSA PRIVATE KEY-----",
    ].join("\n");

    const text = [
      "openai sk-proj-abc123def456ghi789",
      "anthropic sk-ant-api03-xyz9876543210",
      "openrouter sk-or-v1-1234567890abcdef",
      "legacy sk-secret-value",
      "gemini AIzaSyDemoKey12345678901234567890",
      "github ghp_1234567890abcdef1234567890abcdef",
      "ghpat github_pat_1234567890abcdef1234567890",
      "aws AKIAIOSFODNN7EXAMPLE",
      "hf hf_1234567890abcdefghij",
      "groq gsk_1234567890abcdefghij",
      "nv nvapi-1234567890abcdefghij",
      "xai xai-1234567890abcdefghij",
      "pplx pplx-1234567890abcdefghij",
      "slack xoxb-1234567890-abcdef",
      `glm ${glmKey}`,
      `jwt ${jwt}`,
      `pair sk-1234567890ab,sk-abcdef123456`,
      pem,
    ].join("\n");

    const result = redactSecrets(text);

    expect(result).not.toContain("sk-proj-abc123def456ghi789");
    expect(result).not.toContain("sk-ant-api03-xyz9876543210");
    expect(result).not.toContain("sk-or-v1-1234567890abcdef");
    expect(result).not.toContain("sk-secret-value");
    expect(result).not.toContain("AIzaSyDemoKey12345678901234567890");
    expect(result).not.toContain("ghp_1234567890abcdef1234567890abcdef");
    expect(result).not.toContain("github_pat_1234567890abcdef1234567890");
    expect(result).not.toContain("AKIAIOSFODNN7EXAMPLE");
    expect(result).not.toContain("hf_1234567890abcdefghij");
    expect(result).not.toContain("gsk_1234567890abcdefghij");
    expect(result).not.toContain("nvapi-1234567890abcdefghij");
    expect(result).not.toContain("xai-1234567890abcdefghij");
    expect(result).not.toContain("pplx-1234567890abcdefghij");
    expect(result).not.toContain("xoxb-1234567890-abcdef");
    expect(result).not.toContain(glmKey);
    expect(result).not.toContain(jwt);
    expect(result).not.toContain("MIIEowIBAAKCAQEAtokenline1");
    expect(result).toContain(`pair ${REDACTED_SECRET},${REDACTED_SECRET}`);
  });

  it("redacts HTTP auth headers, URL credentials/queries, and key-value secrets", () => {
    const text = [
      '{"Authorization":"Bearer sk-header-token-123","Proxy-Authorization":"Basic dXNlcjpwYXNz","status":401}',
      'x-goog-api-key: "goog-key-val"',
      "anthropic-api-key=ant-key-val",
      'password="two \\"quoted\\" words"',
      "https://alice:url-pass@example.com/v1/models?key=AIzaQuery123456789012345&token=query-secret&x=10&y=20",
      "https://example.com/@public-handle/profile?api-version=2024-06-01",
      "[token=bracket-secret]",
      '{"apiKey": null, "emptyKey": ""}',
    ].join("\n");

    const result = redactSecrets(text);
    const lines = result.split("\n");

    expect(JSON.parse(lines[0]!)).toEqual({
      Authorization: `Bearer ${REDACTED_SECRET}`,
      "Proxy-Authorization": `Basic ${REDACTED_SECRET}`,
      status: 401,
    });
    expect(lines[1]).toBe(`x-goog-api-key: "${REDACTED_SECRET}"`);
    expect(lines[2]).toBe(`anthropic-api-key=${REDACTED_SECRET}`);
    expect(lines[3]).toBe(`password="${REDACTED_SECRET}"`);
    expect(lines[4]).toBe(
      `https://${REDACTED_SECRET}@example.com/v1/models?key=${REDACTED_SECRET}&token=${REDACTED_SECRET}&x=10&y=20`,
    );
    expect(lines[5]).toBe("https://example.com/@public-handle/profile?api-version=2024-06-01");
    expect(lines[6]).toBe(`[token=${REDACTED_SECRET}]`);
    expect(JSON.parse(lines[7]!)).toEqual({ apiKey: null, emptyKey: "" });
  });

  it("does not false-positive on GKD selectors, token counters, coordinates, or masked keys", () => {
    const safeText = [
      "class=android-candidate-risk-list user-feedback-mask-editor task-0123456789ab",
      "apiKey=sk-d...cret masked=****",
      "tokenCount=4 prompt_tokens=120 completion_tokens=300 total_tokens=420 max_tokens=16384 maxTokens=8192 thinkingTokens=1024",
      'passwordHint="remember" keyCode=4 apiVersion=2',
      'point=(540,1200) left=10 top=20 right=30 bottom=40 id="com.demo:id/skip_btn" text="跳过 5s"',
      '{"key":0,"group":1,"rules":[{"key":2,"matches":["@TextView[text=\\"跳过\\"]"]}]}',
    ].join("\n");

    // 注意：仅保留未带 key= 赋值形式的安全片段做全等断言，同时单独检查 apiKey=sk-d...cret 不误伤前缀
    const pureSafe = safeText.replace("apiKey=sk-d...cret ", "");
    expect(redactSecrets(pureSafe)).toBe(pureSafe);
    expect(redactSecrets("masked=sk-d...cret")).toBe("masked=sk-d...cret");
  });

  it("is idempotent across repeated invocations", () => {
    const sample =
      'Authorization: Bearer sk-1234567890abcdef https://u:p@api.test/v1?key=AIza12345678901234567890 {"apiKey":"custom-secret"}';
    const once = redactSecrets(sample, { secrets: ["custom-secret"] });
    const twice = redactSecrets(once, { secrets: ["custom-secret"] });
    expect(twice).toBe(once);
    expect(twice).not.toContain("]]");
  });

  it("recursively redacts structured objects, arrays, Errors, URLs, Dates, and circular refs", () => {
    const circular: Record<string, unknown> = {
      apiKey: "plain-custom-secret",
      maxTokens: 16384,
      nested: ["sk-proj-1234567890abcdef"],
    };
    circular.self = circular;

    const err = new Error("Request failed with sk-err-1234567890");
    err.stack = "Error: Request failed with sk-err-1234567890\n  at run (app.ts:1)";

    const url = new URL("https://bob:pw@api.example.com/v1?key=AIzaUrl1234567890123456789");
    const createdAt = new Date("2026-12-06T06:00:00.000Z");

    const redacted = redactSecretValue(
      {
        circular,
        err,
        url,
        createdAt,
        headers: {
          Authorization: "Bearer raw-token-value",
          "X-Api-Key": "",
          "Content-Type": "application/json",
        },
      },
      { secrets: ["raw-token-value"] },
    ) as Record<string, unknown>;

    expect(redacted.circular).toMatchObject({
      apiKey: REDACTED_SECRET,
      maxTokens: 16384,
      nested: [REDACTED_SECRET],
      self: "[Circular]",
    });
    expect(redacted.err).toMatchObject({
      name: "Error",
      message: `Request failed with ${REDACTED_SECRET}`,
    });
    expect((redacted.err as { stack: string }).stack).not.toContain("sk-err-1234567890");
    expect(redacted.url).toBe(
      `https://${REDACTED_SECRET}@api.example.com/v1?key=${REDACTED_SECRET}`,
    );
    expect(redacted.createdAt).toBe("2026-12-06T06:00:00.000Z");
    expect(redacted.headers).toEqual({
      Authorization: REDACTED_SECRET,
      "X-Api-Key": "",
      "Content-Type": "application/json",
    });
  });
});
