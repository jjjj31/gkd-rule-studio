#!/usr/bin/env node
/**
 * UI 与发布静态护栏检查（零外部依赖，确定性机械规则）。
 *
 * 拦截以下已发生过的回归：
 * 1. no-color-mix            — 旧版 Android WebView (API 23–30) 不支持 CSS color-mix()
 * 2. no-top-safe-area-inset  — 单源顶部 Insets 由 MainActivity.java 承担，新增样式/组件 CSS 不得叠加 env(safe-area-inset-top)
 * 3. no-grouped-has-selector — :has() 与普通选择器逗号合写会导致 Chrome < 105 整条规则失效
 * 4. no-external-font-cdn    — 禁止依赖外链字体 CDN（ADR-0001：纯本机离线字体栈）
 * 5. no-local-user-path      — 禁止在源码/核心文档/已暂存 Markdown 中混入本机绝对用户路径
 * 6. no-legacy-cp-token      — 已淘汰的 --cp-* 变量统一改用 --gkd-* 语义 Token
 * 7. css-above-chrome74      — 高于 Chromium 74 且不可转换的 CSS 特性必须放在 @supports 块或白名单注释内（ADR-0003）
 * 8. js-api-above-chrome74   — 生产源码禁止直接调用高于 Chromium 74 的运行期 JS API（ADR-0003）
 *
 * TSX 内的行内 style 与模板字符串同样会进入 WebView，因此 1/2/6 三条规则也扫描 src/**\/*.tsx，
 * 并跳过纯注释行（//、/*、*、{/* 等），避免注释示例误报。
 *
 * 用法：
 *   node scripts/check-ui-guardrails.mjs           # 检查全仓目标文件
 *   node scripts/check-ui-guardrails.mjs --staged  # 额外检查当前 git 暂存区中的 docs/*.md
 */
import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { extname, join, relative, resolve } from "node:path";
import {
  CSS_ABOVE_CHROME_74,
  JS_API_ABOVE_CHROME_74,
  extractHtmlInlineScripts,
  findCssSupportsRanges,
  findNonEs5IssuesInScript,
  hasCompatWhitelistComment,
  isOffsetInRanges,
  lineOfIndex,
  stripCssComments,
} from "./compat-rules.mjs";

function resolveRepoRoot() {
  const idx = process.argv.indexOf("--root");
  if (idx !== -1 && process.argv[idx + 1]) {
    return resolve(process.argv[idx + 1]);
  }
  return resolve(process.cwd());
}

const REPO_ROOT = resolveRepoRoot();
const CHECK_STAGED = process.argv.includes("--staged");

const violations = [];

function addViolation(rule, filePath, line, snippet, fix) {
  violations.push({
    rule,
    file: relative(REPO_ROOT, filePath).replaceAll("\\", "/"),
    line,
    snippet: snippet.trim().slice(0, 120),
    fix,
  });
}

function walkFiles(dirPath, predicate, acc = []) {
  if (!existsSync(dirPath)) return acc;
  for (const entry of readdirSync(dirPath)) {
    if (entry === "node_modules" || entry === "dist" || entry === ".git") continue;
    const full = join(dirPath, entry);
    const st = statSync(full);
    if (st.isDirectory()) {
      walkFiles(full, predicate, acc);
    } else if (predicate(full)) {
      acc.push(full);
    }
  }
  return acc;
}

function collectGoogleOverrideClasses(stylesDir) {
  const classes = new Set();
  if (!existsSync(stylesDir)) return classes;
  for (const entry of readdirSync(stylesDir)) {
    if (!entry.endsWith("-google.css") && entry !== "google-shell.css") continue;
    const clean = stripCssComments(readFileSync(join(stylesDir, entry), "utf8"));
    const blockRe = /([^{}@;]+)\{([^{}]*)\}/g;
    let match;
    while ((match = blockRe.exec(clean)) !== null) {
      const sel = match[1].trim();
      if (/html\[data-preset=["']cyberpunk["']\]/i.test(sel)) continue;
      for (const cls of sel.matchAll(/\.([a-zA-Z0-9_-]+)/g)) {
        classes.add(cls[1]);
      }
    }
  }
  return classes;
}

const GOOGLE_OVERRIDE_CLASSES = collectGoogleOverrideClasses(join(REPO_ROOT, "src", "styles"));

function checkCssFile(filePath, { forbidTopSafeArea, isLegacyBase }) {
  const raw = readFileSync(filePath, "utf8");
  const rawLines = raw.split(/\r?\n/);
  const clean = stripCssComments(raw);
  const supportsRanges = findCssSupportsRanges(clean);
  const lines = clean.split(/\r?\n/);
  let lineStartOffset = 0;

  lines.forEach((lineText, idx) => {
    const lineNo = idx + 1;
    if (/color-mix\s*\(/i.test(lineText)) {
      addViolation(
        "no-color-mix",
        filePath,
        lineNo,
        lineText,
        "改用语义 Token（var(--gkd-*)）或静态 rgba(...)，兼容 Android API 23–30 WebView。",
      );
    }
    if (forbidTopSafeArea && /env\(\s*safe-area-inset-top\b/i.test(lineText)) {
      addViolation(
        "no-top-safe-area-inset",
        filePath,
        lineNo,
        lineText,
        "顶部状态栏安全区已由 MainActivity.rootContainer 单源承担（ADR-0002），移除 CSS env(safe-area-inset-top)。",
      );
    }
    if (/fonts\.googleapis\.com|fonts\.gstatic\.com/i.test(lineText)) {
      addViolation(
        "no-external-font-cdn",
        filePath,
        lineNo,
        lineText,
        "移除外链字体，统一消费 tokens.css 中的本机离线字体栈（ADR-0001）。",
      );
    }
    for (const feature of CSS_ABOVE_CHROME_74) {
      const m = feature.re.exec(lineText);
      if (!m) continue;
      if (isOffsetInRanges(lineStartOffset + m.index, supportsRanges) || hasCompatWhitelistComment(rawLines, idx, feature.id)) {
        continue;
      }
      addViolation(
        "css-above-chrome74",
        filePath,
        lineNo,
        lineText,
        `${feature.desc} 需 Chromium ${feature.minChrome}+（高于基线 74，ADR-0003）；请改用兼容写法，或放入 @supports (...) { ... } 块内 / 标注 /* gkd-compat-allow: ${feature.id} */。`,
      );
    }
    lineStartOffset += lineText.length + (clean[lineStartOffset + lineText.length] === "\r" ? 2 : 1);
  });

  // 检查 :has(...) 是否与逗号同处一条选择器列表（旧版 Chrome/WebView 会整条规则丢弃）
  const selectorBlockRe = /([^{}@;]+)\{/g;
  let match;
  while ((match = selectorBlockRe.exec(clean)) !== null) {
    const selectorList = match[1];
    if (!/:has\s*\(/i.test(selectorList)) continue;
    // 去掉括号内部内容后看外层是否存在逗号
    const outsideParens = selectorList.replace(/\([^()]*\)/g, "()");
    if (outsideParens.includes(",")) {
      const lineNo = lineOfIndex(clean, match.index);
      addViolation(
        "no-grouped-has-selector",
        filePath,
        lineNo,
        selectorList.replace(/\s+/g, " "),
        "将含 :has(...) 的渐进增强规则拆成独立 CSS 规则块，避免旧版 WebView 连带丢弃普通类名高亮。",
      );
    }
  }

  // 检查 --cp-* Token 是否未加 html[data-preset="cyberpunk"] 作用域（防赛博样式漏到浅色主题）
  const cpVarsMarkerIdx = isLegacyBase ? raw.indexOf("/* ---- Cyberpunk CSS Variables") : -1;
  const cpVarsCleanOffset =
    isLegacyBase && cpVarsMarkerIdx !== -1
      ? clean.split(/\r?\n/).slice(0, lineOfIndex(raw, cpVarsMarkerIdx) - 1).join("\n").length
      : -1;
  const ruleBlockRe = /([^{}@;]+)\{([^{}]*)\}/g;
  let ruleMatch;
  while ((ruleMatch = ruleBlockRe.exec(clean)) !== null) {
    const selector = ruleMatch[1].trim();
    const body = ruleMatch[2];
    if (!/var\(\s*--cp-/.test(body)) continue;
    if (/html\[data-preset=["']cyberpunk["']\]/i.test(selector)) continue;
    const lineNo = lineOfIndex(clean, ruleMatch.index);

    if (!isLegacyBase || (cpVarsCleanOffset !== -1 && ruleMatch.index < cpVarsCleanOffset)) {
      addViolation(
        "no-unscoped-cp-token",
        filePath,
        lineNo,
        selector.replace(/\s+/g, " "),
        '新增样式禁止裸引用 var(--cp-*)；请改用 --gkd-* 语义 Token，或显式限定在 html[data-preset="cyberpunk"] 作用域内。',
      );
      continue;
    }

    // src/styles.css 传统赛博基底中，含 !important 且引用 --cp-* 的规则必须同时在 *-google.css 覆写或加 cyberpunk 作用域
    if (/!important\b/.test(body)) {
      const classNames = [...selector.matchAll(/\.([a-zA-Z0-9_-]+)/g)].map((m) => m[1]);
      const uncovered = classNames.filter((cls) => !GOOGLE_OVERRIDE_CLASSES.has(cls));
      if (uncovered.length > 0) {
        addViolation(
          "no-unscoped-cp-token",
          filePath,
          lineNo,
          selector.replace(/\s+/g, " "),
          `赛博 !important 规则中的类（${uncovered.join(", ")}）未在 *-google.css 覆写；请加 html[data-preset="cyberpunk"] 作用域或在 google-shell.css 补齐覆写。`,
        );
      }
    }
  }
}

function checkPersonalPaths(filePath) {
  const raw = readFileSync(filePath, "utf8");
  const lines = raw.split(/\r?\n/);
  const re = /(?:[A-Za-z]:[\\/]+Users[\\/]+[^\s`"'<>]+|\/Users\/[A-Za-z0-9._-]+\/)/;
  lines.forEach((lineText, idx) => {
    if (re.test(lineText)) {
      addViolation(
        "no-local-user-path",
        filePath,
        idx + 1,
        lineText,
        "替换为相对路径或“仓库根目录”，避免将本机用户名与绝对路径提交到公开仓库。",
      );
    }
  });
}

/** 纯注释行不参与 TSX 样式扫描（行内代码后的尾注释仍会扫描）。 */
function isCommentOnlyLine(lineText) {
  const text = lineText.trim();
  return (
    text.startsWith("//") ||
    text.startsWith("/*") ||
    text.startsWith("*") ||
    text.startsWith("*/") ||
    text.startsWith("{/*") ||
    text.startsWith("<!--")
  );
}

/**
 * TSX 内联样式 / 模板字符串扫描：
 * JSX style={{...}}、styled 模板字符串或普通字符串里的 CSS 最终都会进入 WebView，
 * 与 CSS 文件适用同样的兼容性约束。
 */
function checkTsxInlineStyles(filePath) {
  const raw = readFileSync(filePath, "utf8");
  const lines = raw.split(/\r?\n/);

  lines.forEach((lineText, idx) => {
    if (isCommentOnlyLine(lineText)) return;
    const lineNo = idx + 1;
    if (/color-mix\s*\(/i.test(lineText)) {
      addViolation(
        "no-color-mix",
        filePath,
        lineNo,
        lineText,
        "TSX 内联样式/模板字符串中的 color-mix() 在 Android API 23–30 WebView 不可用；改用 var(--gkd-*) 语义 Token 或静态 rgba(...)。",
      );
    }
    if (/env\(\s*safe-area-inset-top\b/i.test(lineText)) {
      addViolation(
        "no-top-safe-area-inset",
        filePath,
        lineNo,
        lineText,
        "顶部状态栏安全区已由 MainActivity.rootContainer 单源承担（ADR-0002），移除 TSX 内联样式里的 env(safe-area-inset-top)。",
      );
    }
    if (/var\(\s*--cp-/.test(lineText)) {
      addViolation(
        "no-legacy-cp-token",
        filePath,
        lineNo,
        lineText,
        "已淘汰的 --cp-* 变量请替换为 --gkd-* 语义 Token（统一由 google-shell.css / tokens 提供）。",
      );
    }
    for (const feature of CSS_ABOVE_CHROME_74) {
      if (!feature.re.test(lineText)) continue;
      if (hasCompatWhitelistComment(lines, idx, feature.id)) continue;
      addViolation(
        "css-above-chrome74",
        filePath,
        lineNo,
        lineText,
        `TSX 内联样式或选择器中的 ${feature.desc} 需 Chromium ${feature.minChrome}+（高于基线 74，ADR-0003）；请改用兼容写法或标注 /* gkd-compat-allow: ${feature.id} */。`,
      );
    }
  });
}

/**
 * 生产源码 JS 运行期 API 扫描（跳过测试文件与纯注释行）：
 * Vite build.target 仅降级语法，不会转换 ES2022+ 运行期 API（ADR-0003）。
 */
function checkJsApisAboveChrome74(filePath) {
  const raw = readFileSync(filePath, "utf8");
  const lines = raw.split(/\r?\n/);
  lines.forEach((lineText, idx) => {
    if (isCommentOnlyLine(lineText)) return;
    const codePart = lineText.replace(/\/\/.*$/, "");
    for (const api of JS_API_ABOVE_CHROME_74) {
      if (!api.sourceRe.test(codePart)) continue;
      if (hasCompatWhitelistComment(lines, idx, api.id)) continue;
      addViolation(
        "js-api-above-chrome74",
        filePath,
        idx + 1,
        lineText,
        `${api.desc} 需 Chromium ${api.minChrome}+（高于基线 74，ADR-0003）；请改用 Chromium 74 兼容实现（如 slice/lastIndexOf、Object.prototype.hasOwnProperty.call 或 split/join）。`,
      );
    }
  });
}

function checkMainTsxCssImportOrder(filePath) {
  if (!existsSync(filePath)) return;
  const raw = readFileSync(filePath, "utf8");
  const importRe = /^\s*import\b[\s\S]*?["']([^"']+)["']\s*;/gm;
  const imports = [];
  let match;
  while ((match = importRe.exec(raw)) !== null) {
    imports.push({
      specifier: match[1],
      index: match.index,
      line: lineOfIndex(raw, match.index),
      snippet: match[0],
    });
  }
  const appImport = imports.find((item) => item.specifier === "./App" || item.specifier === "./App.tsx");
  if (!appImport) return;
  const shellCss = new Set([
    "./styles/tokens.css",
    "./styles.css",
    "./styles/google-shell.css",
    "./styles/submodules-google.css",
  ]);
  for (const item of imports) {
    if (shellCss.has(item.specifier) && item.index > appImport.index) {
      addViolation(
        "main-css-import-order",
        filePath,
        item.line,
        item.snippet,
        `全局与主壳样式 ${item.specifier} 必须在 ./App（第 ${appImport.line} 行）之前导入，防止同特异性主壳样式静默覆盖组件样式。`,
      );
    }
  }
}

// 1. CSS 静态护栏
const allSrcCss = walkFiles(join(REPO_ROOT, "src"), (p) => extname(p) === ".css");
for (const cssFile of allSrcCss) {
  const rel = relative(REPO_ROOT, cssFile).replaceAll("\\", "/");
  // 旧版 src/styles.css 保留兼容基底（由 google-shell.css 覆写），其余 styles/* 与 components/* 严禁 env(safe-area-inset-top)
  const isLegacyBase = rel === "src/styles.css";
  const forbidTopSafeArea = !isLegacyBase;
  checkCssFile(cssFile, { forbidTopSafeArea, isLegacyBase });
}

// 2. TSX 内联样式 / 模板字符串静态护栏
const allSrcTsx = walkFiles(join(REPO_ROOT, "src"), (p) => extname(p) === ".tsx");
for (const tsxFile of allSrcTsx) {
  checkTsxInlineStyles(tsxFile);
}

// 2.5 生产源码运行期 JS API 兼容护栏（排除单测与构建插件脚本）
const allProdJsTs = walkFiles(
  join(REPO_ROOT, "src"),
  (p) =>
    /\.(ts|tsx)$/.test(p) &&
    !/\.(test|spec)\.(ts|tsx)$/.test(p) &&
    !relative(REPO_ROOT, p).replaceAll("\\", "/").startsWith("src/build/"),
);
for (const tsFile of allProdJsTs) {
  checkJsApisAboveChrome74(tsFile);
}

// 3. index.html 外链字体与 ES5 内联兜底脚本检查
const indexHtml = join(REPO_ROOT, "index.html");
if (existsSync(indexHtml)) {
  const htmlRaw = readFileSync(indexHtml, "utf8");
  const htmlLines = htmlRaw.split(/\r?\n/);
  htmlLines.forEach((lineText, idx) => {
    if (/fonts\.googleapis\.com|fonts\.gstatic\.com/i.test(lineText)) {
      addViolation(
        "no-external-font-cdn",
        indexHtml,
        idx + 1,
        lineText,
        "移除 index.html 中的外链字体标签（ADR-0001）。",
      );
    }
  });
  const tsMod = await import("typescript").catch(() => null);
  const ts = tsMod?.default ?? tsMod;
  for (const block of extractHtmlInlineScripts(htmlRaw)) {
    if (ts) {
      for (const issue of findNonEs5IssuesInScript(ts, block.code, block.startLine)) {
        addViolation(
          "index-inline-es5",
          indexHtml,
          issue.line,
          issue.snippet,
          issue.detail,
        );
      }
    } else {
      const blockLines = block.code.split(/\r?\n/);
      blockLines.forEach((lineText, offset) => {
        if (isCommentOnlyLine(lineText)) return;
        if (/\b(?:const|let)\b|=>|\?\.|\?\?/.test(lineText)) {
          addViolation(
            "index-inline-es5",
            indexHtml,
            block.startLine + offset,
            lineText,
            "index.html 兜底内联脚本必须仅使用 ES5 语法（禁 const/let/=>/?./??）。",
          );
        }
      });
    }
  }
}

// 3.5 src/main.tsx CSS 导入顺序检查
checkMainTsxCssImportOrder(join(REPO_ROOT, "src", "main.tsx"));

// 4. 源码与核心公开文档的个人绝对路径扫描
const pathScanTargets = [
  ...walkFiles(join(REPO_ROOT, "src"), (p) => /\.(ts|tsx|css|js|mjs)$/.test(p)),
  ...walkFiles(join(REPO_ROOT, "android", "app", "src"), (p) => /\.(java|kt|xml)$/.test(p)),
  ...walkFiles(join(REPO_ROOT, "docs", "adr"), (p) => extname(p) === ".md"),
  join(REPO_ROOT, "README.md"),
  join(REPO_ROOT, "CONTEXT.md"),
].filter((p) => existsSync(p));

if (CHECK_STAGED) {
  try {
    const out = execFileSync("git", ["diff", "--cached", "--name-only", "--diff-filter=ACM"], {
      cwd: REPO_ROOT,
      encoding: "utf8",
    });
    for (const rel of out.split(/\r?\n/).map((s) => s.trim()).filter(Boolean)) {
      if (rel.startsWith("docs/") && rel.endsWith(".md")) {
        const full = join(REPO_ROOT, rel);
        if (existsSync(full) && !pathScanTargets.includes(full)) {
          pathScanTargets.push(full);
        }
      }
    }
  } catch {
    // 非 git 场景忽略 --staged
  }
}

for (const target of pathScanTargets) {
  checkPersonalPaths(target);
}

if (violations.length > 0) {
  console.error(`✗ UI 静态护栏检查发现 ${violations.length} 处违规：\n`);
  for (const v of violations) {
    console.error(`  [${v.rule}] ${v.file}:${v.line}`);
    console.error(`    命中: ${v.snippet}`);
    console.error(`    修复: ${v.fix}\n`);
  }
  process.exit(1);
}

console.log(
  `✓ UI 静态护栏通过（检查 ${allSrcCss.length} 个 CSS 文件、${allSrcTsx.length} 个 TSX 文件、index.html 与 ${pathScanTargets.length} 个源码/文档文件，0 违规）`,
);

if (!CHECK_STAGED && existsSync(join(REPO_ROOT, ".git"))) {
  try {
    const hooksPath = execFileSync("git", ["config", "--get", "core.hooksPath"], {
      cwd: REPO_ROOT,
      encoding: "utf8",
    }).trim();
    if (hooksPath !== ".githooks") {
      console.warn(
        "⚠ 提示：当前 git core.hooksPath 未设为 .githooks（提交前不会自动跑 --staged 护栏与图谱更新），可执行 pnpm run hooks:install",
      );
    }
  } catch {
    console.warn(
      "⚠ 提示：当前 git core.hooksPath 未配置（提交前不会自动跑 --staged 护栏与图谱更新），可执行 pnpm run hooks:install",
    );
  }
}
