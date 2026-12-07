import { describe, expect, it } from "vitest";
import { formatAiError } from "./AndroidAiShared";

describe("formatAiError", () => {
  it("masks literal custom api keys and redacts embedded credentials", () => {
    const customKey = "relay-custom-secret-abcdef123456";
    const error = new Error(
      `模型请求失败 401: invalid key ${customKey} on https://alice:pass@proxy.example.com/v1 and Authorization: Bearer tok_secret_12345`,
    );

    const formatted = formatAiError(error, customKey);

    expect(formatted).not.toContain(customKey);
    expect(formatted).not.toContain("alice:pass");
    expect(formatted).not.toContain("tok_secret_12345");
    expect(formatted).toContain("rela...3456");
    expect(formatted).toContain("[REDACTED]");
    expect(formatted).toContain("API Key");
  });

  it("redacts standalone provider keys and appends diagnosis hint only for known categories", () => {
    const bare = new Error("upstream rejected sk-proj-abcd1234efgh5678ijkl90 (404 not found)");
    const known = formatAiError(bare, "");
    expect(known).not.toContain("sk-proj-abcd1234efgh5678ijkl90");
    expect(known).toContain("[REDACTED]");
    expect(known.split("\n")).toHaveLength(2);

    const unknown = formatAiError(new Error("completely generic failure"), "");
    expect(unknown).toBe("completely generic failure");
  });

  it("falls back safely when cause is not an Error instance", () => {
    expect(formatAiError("unexpected string", "relay-custom-secret-abcdef123456")).toBe(
      "模型请求失败",
    );
  });
});
