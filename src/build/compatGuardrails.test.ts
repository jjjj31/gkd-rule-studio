import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";

const REPO_ROOT = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const UI_GUARDRAILS_SCRIPT = join(REPO_ROOT, "scripts", "check-ui-guardrails.mjs");
const BUNDLE_COMPAT_SCRIPT = join(REPO_ROOT, "scripts", "check-bundle-compat.mjs");

function runNodeScript(scriptPath: string, args: string[]): {
  status: number;
  stdout: string;
  stderr: string;
} {
  try {
    const stdout = execFileSync(process.execPath, [scriptPath, ...args], {
      cwd: REPO_ROOT,
      encoding: "utf8",
      stdio: ["ignore", "pipe", "pipe"],
    });
    return { status: 0, stdout, stderr: "" };
  } catch (error) {
    const err = error as { status?: number; stdout?: string; stderr?: string };
    return {
      status: err.status ?? 1,
      stdout: String(err.stdout ?? ""),
      stderr: String(err.stderr ?? ""),
    };
  }
}

describe("check-bundle-compat.mjs", () => {
  it("passes on Chromium 74 compatible JS/CSS and does not confuse const/let with using", () => {
    const dir = mkdtempSync(join(tmpdir(), "gkd-bundle-ok-"));
    try {
      writeFileSync(join(dir, "index.html"), "<html></html>", "utf8");
      writeFileSync(
        join(dir, "app.js"),
        "var a = 1; var b = 2; if (!a) { a = 3; } if (!b) { b = 4; } var c = a && b; export default c;",
        "utf8",
      );
      writeFileSync(join(dir, "app.css"), ".box { display: flex; gap: 8px; inset: 0; }", "utf8");

      const res = runNodeScript(BUNDLE_COMPAT_SCRIPT, ["--dir", dir]);
      expect(res.status).toBe(0);
      expect(res.stdout).toContain("0 违规");
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });

  it("flags Chrome 75–87 parse-time syntax and runtime APIs above Chromium 74", () => {
    const dir = mkdtempSync(join(tmpdir(), "gkd-bundle-chrome74-bad-"));
    try {
      writeFileSync(join(dir, "index.html"), "<html></html>", "utf8");
      writeFileSync(
        join(dir, "bad.js"),
        [
          "const chained = window?.foo;",
          "const merged = chained ?? 1;",
          "let assigned = merged;",
          "assigned ??= 2;",
          "assigned ||= 3;",
          "assigned &&= 4;",
          "const grouped = 1_000;",
          "const replaced = 'x'.replaceAll('x', 'y');",
          "const settled = Promise.allSettled([assigned, grouped, replaced]);",
          "export default settled;",
        ].join("\n"),
        "utf8",
      );
      writeFileSync(join(dir, "app.css"), ".box { display: flex; }", "utf8");

      const res = runNodeScript(BUNDLE_COMPAT_SCRIPT, ["--dir", dir]);
      expect(res.status).toBe(1);
      expect(res.stderr).toContain("可选链 ?. 需要 Chromium 80+");
      expect(res.stderr).toContain("空值合并 ?? 需要 Chromium 80+");
      expect(res.stderr).toContain("逻辑赋值 ??=/||=/&&= 需要 Chromium 85+");
      expect(res.stderr).toContain("数字分隔符 1_000 需要 Chromium 75+");
      expect(res.stderr).toContain("String.prototype.replaceAll() 需要 Chromium 85+");
      expect(res.stderr).toContain("Promise.allSettled() 需要 Chromium 76+");
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });

  it("flags syntax and runtime APIs above Chromium 87 without false positives", () => {
    const dir = mkdtempSync(join(tmpdir(), "gkd-bundle-bad-"));
    try {
      writeFileSync(join(dir, "index.html"), "<html></html>", "utf8");
      writeFileSync(
        join(dir, "bad.js"),
        [
          "const last = [1, 2].at(-1);",
          "const has = Object.hasOwn({}, 'k');",
          "const copy = structuredClone({ last, has });",
          "class Demo { static { void copy; } }",
        ].join("\n"),
        "utf8",
      );
      writeFileSync(
        join(dir, "bad.css"),
        ".bad { color: color-mix(in srgb, red 50%, blue); }",
        "utf8",
      );

      const res = runNodeScript(BUNDLE_COMPAT_SCRIPT, ["--dir", dir]);
      expect(res.status).toBe(1);
      expect(res.stderr).toContain("Array/String/TypedArray.prototype.at()");
      expect(res.stderr).toContain("Object.hasOwn()");
      expect(res.stderr).toContain("structuredClone()");
      expect(res.stderr).toContain("Class static initialization block");
      expect(res.stderr).toContain("color-mix()");
      expect(res.stderr).not.toContain("using / await using");
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });

  it("checks minified CSS features beyond color-mix and validates index.html inline ES5 scripts", () => {
    const okDir = mkdtempSync(join(tmpdir(), "gkd-bundle-css-ok-"));
    const badDir = mkdtempSync(join(tmpdir(), "gkd-bundle-css-bad-"));
    try {
      writeFileSync(
        join(okDir, "index.html"),
        '<html><body><script>var x=1;function ok(){return x;}</script><script type="module" src="./app.js"></script></body></html>',
        "utf8",
      );
      writeFileSync(join(okDir, "app.js"), "var a = 1; export default a;", "utf8");
      writeFileSync(
        join(okDir, "app.css"),
        ".a{text-overflow:clip}@supports(overflow-x:clip){.a{overflow-x:clip}}@supports selector(:has(*)){.a:has(b){color:red}}",
        "utf8",
      );
      const okRes = runNodeScript(BUNDLE_COMPAT_SCRIPT, ["--dir", okDir]);
      expect(okRes.status).toBe(0);

      writeFileSync(
        join(badDir, "index.html"),
        "<html><body><script>const x = () => window?.foo;</script></body></html>",
        "utf8",
      );
      writeFileSync(join(badDir, "app.js"), "var a = 1; export default a;", "utf8");
      writeFileSync(
        join(badDir, "app.css"),
        ".a{height:100dvh;color:oklch(0.7 0.1 200);overflow-x:clip}",
        "utf8",
      );
      const badRes = runNodeScript(BUNDLE_COMPAT_SCRIPT, ["--dir", badDir]);
      expect(badRes.status).toBe(1);
      expect(badRes.stderr).toContain("bundle-html-inline-es5");
      expect(badRes.stderr).toContain("bundle-css-above-chrome74");
      expect(badRes.stderr).toContain("动态视口单位");
      expect(badRes.stderr).toContain("oklch");
      expect(badRes.stderr).toContain("overflow: clip");
    } finally {
      rmSync(okDir, { recursive: true, force: true });
      rmSync(badDir, { recursive: true, force: true });
    }
  });
});

describe("check-ui-guardrails.mjs", () => {
  it("allows text-overflow: clip and @supports-guarded CSS while catching unguarded >87 features", () => {
    const root = mkdtempSync(join(tmpdir(), "gkd-ui-guard-"));
    try {
      mkdirSync(join(root, "src", "styles"), { recursive: true });
      mkdirSync(join(root, "src", "lib"), { recursive: true });

      writeFileSync(
        join(root, "src", "styles", "ok.css"),
        [
          ".safe { text-overflow: clip; overflow-x: hidden; }",
          "@supports (overflow-x: clip) { .safe { overflow-x: clip; } }",
          "@supports selector(:has(*)) { .row:has(input:checked) { opacity: 1; } }",
        ].join("\n"),
        "utf8",
      );
      writeFileSync(
        join(root, "src", "lib", "ok.ts"),
        "export const tail = (s: string) => s.slice(s.lastIndexOf('.') + 1);\n",
        "utf8",
      );
      writeFileSync(
        join(root, "src", "main.tsx"),
        'import "./styles/tokens.css";\nimport "./styles/google-shell.css";\nimport App from "./App";\nexport default App;\n',
        "utf8",
      );
      writeFileSync(
        join(root, "index.html"),
        '<!doctype html><html><body><script>var ok=1;</script><script type="module" src="/src/main.tsx"></script></body></html>',
        "utf8",
      );
      const okRes = runNodeScript(UI_GUARDRAILS_SCRIPT, ["--root", root]);
      expect(okRes.status).toBe(0);

      writeFileSync(
        join(root, "src", "styles", "bad.css"),
        [
          ".bad-clip { overflow-x: clip; }",
          ".bad-has:has(input) { color: red; }",
        ].join("\n"),
        "utf8",
      );
      writeFileSync(
        join(root, "src", "lib", "bad.ts"),
        "export const last = (arr: number[]) => arr.at(-1);\n",
        "utf8",
      );
      writeFileSync(
        join(root, "src", "lib", "bad-api.ts"),
        [
          "export const redact = (text: string, key: string) => text.replaceAll(key, '***');",
          "export const settle = () => Promise.allSettled([Promise.resolve(1)]);",
        ].join("\n"),
        "utf8",
      );
      writeFileSync(
        join(root, "src", "main.tsx"),
        'import App from "./App";\nimport "./styles/google-shell.css";\nexport default App;\n',
        "utf8",
      );
      writeFileSync(
        join(root, "index.html"),
        '<!doctype html><html><body><script>const bad = () => 1;</script></body></html>',
        "utf8",
      );

      const badRes = runNodeScript(UI_GUARDRAILS_SCRIPT, ["--root", root]);
      expect(badRes.status).toBe(1);
      expect(badRes.stderr).toContain("[css-above-chrome74] src/styles/bad.css:1");
      expect(badRes.stderr).toContain("[css-above-chrome74] src/styles/bad.css:2");
      expect(badRes.stderr).toContain("[js-api-above-chrome74] src/lib/bad.ts:1");
      expect(badRes.stderr).toContain("[js-api-above-chrome74] src/lib/bad-api.ts:1");
      expect(badRes.stderr).toContain("[js-api-above-chrome74] src/lib/bad-api.ts:2");
      expect(badRes.stderr).toContain("[main-css-import-order] src/main.tsx:2");
      expect(badRes.stderr).toContain("[index-inline-es5] index.html:1");
    } finally {
      rmSync(root, { recursive: true, force: true });
    }
  });
});
