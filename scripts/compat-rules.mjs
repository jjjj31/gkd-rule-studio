/**
 * Chromium 74 兼容基线共享规则与静态校验辅助（ADR-0003）。
 *
 * 作为源码护栏（check-ui-guardrails.mjs）与产物校验（check-bundle-compat.mjs）的
 * 单一权威规则源，避免两处各自维护高于 Chromium 74 的 CSS/JS 特性表。
 */

/**
 * 高于 Chromium 74 且构建器无法自动降级的 CSS 特性表（ADR-0003）。
 * 命中项必须位于 `@supports (...) { ... }` 块内，或在同行/上一行显式声明白名单注释：
 *   `/* gkd-compat-allow: <id> *\/`
 *
 * 说明：`inset`（87）、flex `gap`（84）、`min()/max()/clamp()`（79）等 Chrome 75–87
 * CSS 特性未列入此表——它们在 74–86 上只会被单条声明丢弃并优雅降级，不会阻断启动；
 * 若整体列入会让全站布局无法通过护栏，故按渐进增强保留。
 */
export const CSS_ABOVE_CHROME_74 = [
  { id: ":has", minChrome: 105, re: /:has\s*\(/i, desc: ":has() 选择器" },
  { id: "@container", minChrome: 105, re: /@container\b/i, desc: "@container 容器查询" },
  { id: "dvh", minChrome: 108, re: /\b\d+(?:\.\d+)?[dsl]v[wh]\b/i, desc: "动态视口单位 (dvh/svh/lvh)" },
  { id: "text-wrap", minChrome: 114, re: /\btext-wrap\s*:/i, desc: "text-wrap 属性" },
  { id: "@starting-style", minChrome: 117, re: /@starting-style\b/i, desc: "@starting-style 规则" },
  { id: "overflow-clip", minChrome: 90, re: /(?:^|[\s{;])overflow(?:-[xy])?\s*:\s*clip\b/i, desc: "overflow: clip" },
  { id: "aspect-ratio", minChrome: 88, re: /\baspect-ratio\s*:/i, desc: "aspect-ratio 属性" },
  { id: "@layer", minChrome: 99, re: /@layer\b/i, desc: "@layer 级联层" },
  { id: "oklch", minChrome: 111, re: /\b(?:oklch|oklab|lab|lch)\s*\(/i, desc: "现代色彩空间函数 (oklch/oklab/lab/lch)" },
  { id: ":is", minChrome: 88, re: /:(?:is|where)\s*\(/i, desc: ":is() / :where() 选择器" },
  { id: "subgrid", minChrome: 117, re: /\bsubgrid\b/i, desc: "CSS subgrid" },
];

/**
 * 高于 Chromium 74 的运行期 JS API 表（构建降级不会 polyfill，ADR-0003）。
 * 同时用于源码扫描与 AST 产物扫描。
 */
export const JS_API_ABOVE_CHROME_74 = [
  {
    id: "array-at",
    minChrome: 92,
    sourceRe: /\.at\s*\(/,
    instanceMethods: ["at"],
    desc: "Array/String/TypedArray.prototype.at()",
  },
  {
    id: "object-has-own",
    minChrome: 93,
    sourceRe: /\bObject\.hasOwn\s*\(/,
    staticCalls: ["Object.hasOwn"],
    desc: "Object.hasOwn()",
  },
  {
    id: "structured-clone",
    minChrome: 98,
    sourceRe: /\bstructuredClone\s*\(/,
    globalCalls: ["structuredClone"],
    desc: "structuredClone()",
  },
  {
    id: "find-last",
    minChrome: 97,
    sourceRe: /\.findLast(?:Index)?\s*\(/,
    instanceMethods: ["findLast", "findLastIndex"],
    desc: "Array.prototype.findLast/findLastIndex()",
  },
  {
    id: "change-array-by-copy",
    minChrome: 110,
    sourceRe: /\.(?:toSorted|toReversed|toSpliced)\s*\(/,
    instanceMethods: ["toSorted", "toReversed", "toSpliced"],
    desc: "Array.prototype.toSorted/toReversed/toSpliced()",
  },
  {
    id: "group-by",
    minChrome: 117,
    sourceRe: /\b(?:Object|Map)\.groupBy\s*\(/,
    staticCalls: ["Object.groupBy", "Map.groupBy"],
    desc: "Object/Map.groupBy()",
  },
  {
    id: "promise-with-resolvers",
    minChrome: 119,
    sourceRe: /\bPromise\.withResolvers\s*\(/,
    staticCalls: ["Promise.withResolvers"],
    desc: "Promise.withResolvers()",
  },
  {
    id: "array-from-async",
    minChrome: 121,
    sourceRe: /\bArray\.fromAsync\s*\(/,
    staticCalls: ["Array.fromAsync"],
    desc: "Array.fromAsync()",
  },
  {
    id: "abort-signal-timeout",
    minChrome: 103,
    sourceRe: /\bAbortSignal\.timeout\s*\(/,
    staticCalls: ["AbortSignal.timeout"],
    desc: "AbortSignal.timeout()",
  },
  {
    id: "abort-signal-any",
    minChrome: 116,
    sourceRe: /\bAbortSignal\.any\s*\(/,
    staticCalls: ["AbortSignal.any"],
    desc: "AbortSignal.any()",
  },
  {
    id: "promise-all-settled",
    minChrome: 76,
    sourceRe: /\bPromise\.allSettled\s*\(/,
    staticCalls: ["Promise.allSettled"],
    desc: "Promise.allSettled()",
  },
  {
    id: "replace-all",
    minChrome: 85,
    sourceRe: /\.replaceAll\s*\(/,
    instanceMethods: ["replaceAll"],
    desc: "String.prototype.replaceAll()",
  },
];

/** 保留换行数地剥离 CSS 块注释，保证报错行号与字符偏移对齐。 */
export function stripCssComments(source) {
  return source.replace(/\/\*[\s\S]*?\*\//g, (match) =>
    match.replace(/[^\n]/g, " "),
  );
}

/**
 * 扫描已去注释的 CSS，返回所有 `@supports (...) { ... }` 块的字符区间 `[start, end)`。
 * 同时兼容多行源码 CSS 与单行压缩产物 CSS。
 */
export function findCssSupportsRanges(cleanCss) {
  const ranges = [];
  const len = cleanCss.length;
  let quote = "";
  let escaped = false;
  let braceDepth = 0;
  let pendingSupportsStart = -1;
  const activeSupports = [];

  for (let i = 0; i < len; i += 1) {
    const ch = cleanCss[i];
    if (quote) {
      if (escaped) {
        escaped = false;
      } else if (ch === "\\") {
        escaped = true;
      } else if (ch === quote) {
        quote = "";
      }
      continue;
    }
    if (ch === "'" || ch === '"') {
      quote = ch;
      continue;
    }
    if (
      ch === "@" &&
      cleanCss.slice(i, i + 9).toLowerCase() === "@supports" &&
      (i + 9 === len || /[\s(]/.test(cleanCss[i + 9]))
    ) {
      pendingSupportsStart = i;
      continue;
    }
    if (ch === "{") {
      braceDepth += 1;
      if (pendingSupportsStart >= 0) {
        activeSupports.push({ depth: braceDepth, start: pendingSupportsStart });
        pendingSupportsStart = -1;
      }
    } else if (ch === "}") {
      if (activeSupports.length > 0 && activeSupports[activeSupports.length - 1].depth === braceDepth) {
        const opened = activeSupports.pop();
        ranges.push([opened.start, i + 1]);
      }
      braceDepth = Math.max(0, braceDepth - 1);
    } else if (ch === ";" && pendingSupportsStart >= 0) {
      pendingSupportsStart = -1;
    }
  }
  while (activeSupports.length > 0) {
    const unclosed = activeSupports.pop();
    ranges.push([unclosed.start, len]);
  }
  return ranges;
}

export function isOffsetInRanges(offset, ranges) {
  for (let i = 0; i < ranges.length; i += 1) {
    const [start, end] = ranges[i];
    if (offset >= start && offset < end) return true;
  }
  return false;
}

export function lineOfIndex(text, index) {
  let line = 1;
  for (let i = 0; i < index; i += 1) {
    if (text.charCodeAt(i) === 10) line += 1;
  }
  return line;
}

export function hasCompatWhitelistComment(rawLines, lineIdx, featureId) {
  const escaped = featureId.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const re = new RegExp(
    `gkd-compat-allow\\s*:\\s*(?:[^*\\n]*[\\s,])?${escaped}(?=[\\s,;*]|$)`,
    "i",
  );
  return re.test(rawLines[lineIdx] || "") || (lineIdx > 0 && re.test(rawLines[lineIdx - 1] || ""));
}

/** 提取 index.html 中的非 module、可执行 JS 内联 `<script>` 块。 */
export function extractHtmlInlineScripts(html) {
  const scripts = [];
  const re = /<script\b([^>]*)>([\s\S]*?)<\/script>/gi;
  let match;
  while ((match = re.exec(html)) !== null) {
    const attrs = match[1] || "";
    if (/\bsrc\s*=/i.test(attrs)) continue;
    const typeMatch = /\btype\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/i.exec(attrs);
    const scriptType = typeMatch ? (typeMatch[1] ?? typeMatch[2] ?? typeMatch[3] ?? "").trim().toLowerCase() : "";
    if (
      scriptType &&
      scriptType !== "text/javascript" &&
      scriptType !== "application/javascript"
    ) {
      continue;
    }
    const body = match[2];
    if (!body || !body.trim()) continue;
    const tagOpenEnd = match.index + match[0].indexOf(">") + 1;
    const startLine = lineOfIndex(html, tagOpenEnd);
    scripts.push({ code: body, startLine });
  }
  return scripts;
}

/**
 * 校验 index.html 兜底/冷启动内联脚本仅使用 ES5 语法，避免在低于 Chromium 74 的旧 WebView 中提前 SyntaxError。
 */
export function findNonEs5IssuesInScript(ts, code, startLine = 1) {
  const issues = [];
  const sf = ts.createSourceFile("inline.js", code, ts.ScriptTarget.ES5, true, ts.ScriptKind.JS);

  if (sf.parseDiagnostics && sf.parseDiagnostics.length > 0) {
    for (const diag of sf.parseDiagnostics.slice(0, 5)) {
      const pos = diag.start ?? 0;
      const line = startLine + sf.getLineAndCharacterOfPosition(pos).line;
      issues.push({
        line,
        detail: `内联脚本语法错误：${ts.flattenDiagnosticMessageText(diag.messageText, " ")}`,
        snippet: code.slice(Math.max(0, pos - 16), pos + 64).replace(/\s+/g, " ").trim(),
      });
    }
    return issues;
  }

  function record(node, detail) {
    const start = node.getStart(sf);
    const line = startLine + sf.getLineAndCharacterOfPosition(start).line;
    issues.push({
      line,
      detail,
      snippet: node.getText(sf).replace(/\s+/g, " ").slice(0, 96),
    });
  }

  function visit(node) {
    if (ts.isVariableDeclarationList(node)) {
      const flags = node.flags & ts.NodeFlags.BlockScoped;
      if (flags === ts.NodeFlags.Const || flags === ts.NodeFlags.Let) {
        record(node, "index.html 兜底内联脚本禁止使用 const/let（请改用 var）");
      } else if (flags === ts.NodeFlags.Using || flags === ts.NodeFlags.AwaitUsing) {
        record(node, "index.html 兜底内联脚本禁止使用 using/await using");
      }
    } else if (ts.isArrowFunction(node)) {
      record(node, "index.html 兜底内联脚本禁止使用箭头函数 =>（请改用 function）");
    } else if (ts.isTemplateExpression(node) || ts.isNoSubstitutionTemplateLiteral(node)) {
      record(node, "index.html 兜底内联脚本禁止使用模板字符串（请改用引号拼接）");
    } else if (
      (ts.isPropertyAccessExpression(node) ||
        ts.isElementAccessExpression(node) ||
        ts.isCallExpression(node)) &&
      node.questionDotToken
    ) {
      record(node, "index.html 兜底内联脚本禁止使用可选链 ?.");
    } else if (
      ts.isBinaryExpression(node) &&
      (node.operatorToken.kind === ts.SyntaxKind.QuestionQuestionToken ||
        node.operatorToken.kind === ts.SyntaxKind.QuestionQuestionEqualsToken ||
        node.operatorToken.kind === ts.SyntaxKind.BarBarEqualsToken ||
        node.operatorToken.kind === ts.SyntaxKind.AmpersandAmpersandEqualsToken ||
        node.operatorToken.kind === ts.SyntaxKind.AsteriskAsteriskToken)
    ) {
      record(node, `index.html 兜底内联脚本禁止使用 ES2016+ 运算符 ${node.operatorToken.getText(sf)}`);
    } else if (ts.isClassDeclaration(node) || ts.isClassExpression(node)) {
      record(node, "index.html 兜底内联脚本禁止使用 class 语法");
    } else if (ts.isForOfStatement(node)) {
      record(node, "index.html 兜底内联脚本禁止使用 for...of");
    } else if (ts.isSpreadElement(node) || ts.isSpreadAssignment(node)) {
      record(node, "index.html 兜底内联脚本禁止使用展开运算符 ...");
    } else if (ts.isObjectBindingPattern(node) || ts.isArrayBindingPattern(node)) {
      record(node, "index.html 兜底内联脚本禁止使用解构赋值");
    } else if (
      ts.isShorthandPropertyAssignment(node) ||
      ts.isComputedPropertyName(node) ||
      ts.isMethodDeclaration(node)
    ) {
      record(node, "index.html 兜底内联脚本禁止使用 ES6 对象简写/计算属性");
    } else if (
      ts.isParameter(node) &&
      (node.initializer || node.dotDotDotToken)
    ) {
      record(node, "index.html 兜底内联脚本禁止使用默认参数或剩余参数");
    } else if (ts.isAwaitExpression(node) || ts.isYieldExpression(node)) {
      record(node, "index.html 兜底内联脚本禁止使用 await / yield");
    } else if (
      ts.canHaveModifiers(node) &&
      ts.getModifiers(node)?.some((m) => m.kind === ts.SyntaxKind.AsyncKeyword)
    ) {
      record(node, "index.html 兜底内联脚本禁止使用 async 函数");
    }
    ts.forEachChild(node, visit);
  }

  visit(sf);
  return issues;
}
