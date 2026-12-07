#!/usr/bin/env node
/**
 * 构建产物 Chromium 74 兼容性校验（ADR-0003）。
 *
 * 使用仓库已有 devDependency `typescript` 将构建后的 JS 产物解析为完整 AST，
 * 在无额外依赖的前提下同时检查：
 *   1. JS 解析期语法是否高于 Chromium 74（可选链 `?.`、空值合并 `??`、逻辑赋值
 *      `??=/||=/&&=`、数字分隔符 `1_000`，以及 class static blocks、#x in obj、
 *      顶层 await、RegExp d/v 标志、using 声明、import attributes）；
 *   2. JS 运行期 API 表（包含第三方依赖打进产物的代码）：禁止 `.at(`、`Object.hasOwn`、
 *      `structuredClone`、`.findLast`、`.toSorted/toReversed/toSpliced`、`.replaceAll(`、
 *      `Promise.allSettled` 等高于 Chrome 74 的调用；
 *   3. CSS 产物中不得出现未隔离的 `color-mix(` 等不可降级现代特性。
 *
 * 用法：
 *   node scripts/check-bundle-compat.mjs
 *   node scripts/check-bundle-compat.mjs --dir dist
 */
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { extname, join, relative, resolve } from "node:path";
import ts from "typescript";
import {
  CSS_ABOVE_CHROME_74,
  JS_API_ABOVE_CHROME_74,
  extractHtmlInlineScripts,
  findCssSupportsRanges,
  findNonEs5IssuesInScript,
  isOffsetInRanges,
  stripCssComments,
} from "./compat-rules.mjs";

const REPO_ROOT = resolve(process.cwd());

const FORBIDDEN_INSTANCE_METHODS = new Map();
const FORBIDDEN_STATIC_CALLS = new Map();
const FORBIDDEN_GLOBAL_CALLS = new Map();
for (const api of JS_API_ABOVE_CHROME_74) {
  const info = { minChrome: api.minChrome, desc: api.desc };
  for (const name of api.instanceMethods ?? []) FORBIDDEN_INSTANCE_METHODS.set(name, info);
  for (const name of api.staticCalls ?? []) FORBIDDEN_STATIC_CALLS.set(name, info);
  for (const name of api.globalCalls ?? []) FORBIDDEN_GLOBAL_CALLS.set(name, info);
}

function resolveTargetDir() {
  const dirFlagIdx = process.argv.indexOf("--dir");
  if (dirFlagIdx !== -1 && process.argv[dirFlagIdx + 1]) {
    const explicit = resolve(REPO_ROOT, process.argv[dirFlagIdx + 1]);
    if (!existsSync(explicit)) {
      throw new Error(`指定的构建目录不存在: ${explicit}`);
    }
    return explicit;
  }
  for (const candidate of [
    join(REPO_ROOT, "android", "app", "src", "main", "assets"),
    join(REPO_ROOT, "dist"),
  ]) {
    if (existsSync(join(candidate, "index.html"))) {
      return candidate;
    }
  }
  throw new Error("未找到构建产物，请先运行 pnpm run build 或 pnpm run build:android-assets");
}

function walkFiles(dirPath, predicate, acc = []) {
  if (!existsSync(dirPath)) return acc;
  for (const entry of readdirSync(dirPath)) {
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

function snippetAt(sourceText, pos) {
  const start = Math.max(0, pos - 24);
  const end = Math.min(sourceText.length, pos + 72);
  return sourceText.slice(start, end).replace(/\s+/g, " ").trim();
}

function checkJsBundle(filePath, violations) {
  const code = readFileSync(filePath, "utf8");
  const rel = relative(REPO_ROOT, filePath).replaceAll("\\", "/");
  const sf = ts.createSourceFile(filePath, code, ts.ScriptTarget.Latest, true, ts.ScriptKind.JS);

  if (sf.parseDiagnostics && sf.parseDiagnostics.length > 0) {
    for (const diag of sf.parseDiagnostics.slice(0, 5)) {
      violations.push({
        rule: "bundle-js-parse",
        file: rel,
        detail: ts.flattenDiagnosticMessageText(diag.messageText, " "),
        snippet: snippetAt(code, diag.start ?? 0),
      });
    }
    return;
  }

  function isInsideFunctionLike(node) {
    let cur = node.parent;
    while (cur) {
      if (ts.isFunctionLike(cur)) return true;
      cur = cur.parent;
    }
    return false;
  }

  function visit(node) {
    // 1. 解析期语法检查（高于 Chromium 74）
    if (
      (ts.isPropertyAccessExpression(node) ||
        ts.isElementAccessExpression(node) ||
        ts.isCallExpression(node)) &&
      node.questionDotToken
    ) {
      violations.push({
        rule: "bundle-syntax-above-chrome74",
        file: rel,
        detail: "可选链 ?. 需要 Chromium 80+",
        snippet: snippetAt(code, node.getStart(sf)),
      });
    } else if (
      ts.isBinaryExpression(node) &&
      node.operatorToken.kind === ts.SyntaxKind.QuestionQuestionToken
    ) {
      violations.push({
        rule: "bundle-syntax-above-chrome74",
        file: rel,
        detail: "空值合并 ?? 需要 Chromium 80+",
        snippet: snippetAt(code, node.getStart(sf)),
      });
    } else if (
      ts.isBinaryExpression(node) &&
      (node.operatorToken.kind === ts.SyntaxKind.QuestionQuestionEqualsToken ||
        node.operatorToken.kind === ts.SyntaxKind.BarBarEqualsToken ||
        node.operatorToken.kind === ts.SyntaxKind.AmpersandAmpersandEqualsToken)
    ) {
      violations.push({
        rule: "bundle-syntax-above-chrome74",
        file: rel,
        detail: "逻辑赋值 ??=/||=/&&= 需要 Chromium 85+",
        snippet: snippetAt(code, node.getStart(sf)),
      });
    } else if (ts.isNumericLiteral(node) && node.getText(sf).includes("_")) {
      violations.push({
        rule: "bundle-syntax-above-chrome74",
        file: rel,
        detail: "数字分隔符 1_000 需要 Chromium 75+",
        snippet: snippetAt(code, node.getStart(sf)),
      });
    } else if (ts.isClassStaticBlockDeclaration(node)) {
      violations.push({
        rule: "bundle-syntax-above-chrome74",
        file: rel,
        detail: "Class static initialization block 需要 Chromium 94+",
        snippet: snippetAt(code, node.getStart(sf)),
      });
    } else if (
      ts.isBinaryExpression(node) &&
      node.operatorToken.kind === ts.SyntaxKind.InKeyword &&
      ts.isPrivateIdentifier(node.left)
    ) {
      violations.push({
        rule: "bundle-syntax-above-chrome74",
        file: rel,
        detail: "私有字段 brand check (#x in obj) 需要 Chromium 91+",
        snippet: snippetAt(code, node.getStart(sf)),
      });
    } else if (ts.isAwaitExpression(node) && !isInsideFunctionLike(node)) {
      violations.push({
        rule: "bundle-syntax-above-chrome74",
        file: rel,
        detail: "顶层 await 需要 Chromium 89+",
        snippet: snippetAt(code, node.getStart(sf)),
      });
    } else if (ts.isRegularExpressionLiteral(node)) {
      const text = node.getText(sf);
      const lastSlash = text.lastIndexOf("/");
      const flags = lastSlash >= 0 ? text.slice(lastSlash + 1) : "";
      if (flags.includes("d")) {
        violations.push({
          rule: "bundle-syntax-above-chrome74",
          file: rel,
          detail: "RegExp /d (hasIndices) 标志需要 Chromium 90+",
          snippet: snippetAt(code, node.getStart(sf)),
        });
      }
      if (flags.includes("v")) {
        violations.push({
          rule: "bundle-syntax-above-chrome74",
          file: rel,
          detail: "RegExp /v (unicodeSets) 标志需要 Chromium 112+",
          snippet: snippetAt(code, node.getStart(sf)),
        });
      }
    } else if (ts.isVariableDeclarationList(node)) {
      const scopeFlags = node.flags & ts.NodeFlags.BlockScoped;
      if (scopeFlags === ts.NodeFlags.Using || scopeFlags === ts.NodeFlags.AwaitUsing) {
        violations.push({
          rule: "bundle-syntax-above-chrome74",
          file: rel,
          detail: "using / await using 声明高于 Chromium 74",
          snippet: snippetAt(code, node.getStart(sf)),
        });
      }
    } else if (ts.isImportDeclaration(node) && node.attributes) {
      violations.push({
        rule: "bundle-syntax-above-chrome74",
        file: rel,
        detail: "import attributes 需要 Chromium 123+",
        snippet: snippetAt(code, node.getStart(sf)),
      });
    }

    // 2. 运行期 API 检查（高于 Chromium 74）
    if (ts.isCallExpression(node)) {
      const expr = node.expression;
      if (ts.isPropertyAccessExpression(expr)) {
        const propName = expr.name.text;
        const instanceRule = FORBIDDEN_INSTANCE_METHODS.get(propName);
        if (instanceRule) {
          violations.push({
            rule: "bundle-api-above-chrome74",
            file: rel,
            detail: `${instanceRule.desc} 需要 Chromium ${instanceRule.minChrome}+`,
            snippet: snippetAt(code, node.getStart(sf)),
          });
        }
        if (ts.isIdentifier(expr.expression)) {
          const fullName = `${expr.expression.text}.${propName}`;
          const staticRule = FORBIDDEN_STATIC_CALLS.get(fullName);
          if (staticRule) {
            violations.push({
              rule: "bundle-api-above-chrome74",
              file: rel,
              detail: `${staticRule.desc} 需要 Chromium ${staticRule.minChrome}+`,
              snippet: snippetAt(code, node.getStart(sf)),
            });
          }
        }
      } else if (ts.isIdentifier(expr)) {
        const globalRule = FORBIDDEN_GLOBAL_CALLS.get(expr.text);
        if (globalRule) {
          violations.push({
            rule: "bundle-api-above-chrome74",
            file: rel,
            detail: `${globalRule.desc} 需要 Chromium ${globalRule.minChrome}+`,
            snippet: snippetAt(code, node.getStart(sf)),
          });
        }
      }
    }

    ts.forEachChild(node, visit);
  }

  visit(sf);
}

function checkCssBundle(filePath, violations) {
  const css = readFileSync(filePath, "utf8");
  const rel = relative(REPO_ROOT, filePath).replaceAll("\\", "/");
  const cleanCss = stripCssComments(css);
  const supportsRanges = findCssSupportsRanges(cleanCss);

  const colorMix = cleanCss.match(/color-mix\s*\(/i);
  if (colorMix) {
    violations.push({
      rule: "bundle-css-color-mix",
      file: rel,
      detail: "构建产物 CSS 含 color-mix()，需 Chromium 111+",
      snippet: snippetAt(cleanCss, colorMix.index ?? 0),
    });
  }

  for (const feature of CSS_ABOVE_CHROME_74) {
    const re = new RegExp(feature.re.source, "gi");
    let match;
    while ((match = re.exec(cleanCss)) !== null) {
      if (isOffsetInRanges(match.index, supportsRanges)) continue;
      violations.push({
        rule: "bundle-css-above-chrome74",
        file: rel,
        detail: `${feature.desc} 需 Chromium ${feature.minChrome}+，且未在 @supports 块中隔离`,
        snippet: snippetAt(cleanCss, match.index),
      });
      break;
    }
  }
}

function checkHtmlBundle(indexPath, violations) {
  if (!existsSync(indexPath)) return;
  const html = readFileSync(indexPath, "utf8");
  const rel = relative(REPO_ROOT, indexPath).replaceAll("\\", "/");
  for (const block of extractHtmlInlineScripts(html)) {
    for (const issue of findNonEs5IssuesInScript(ts, block.code, block.startLine)) {
      violations.push({
        rule: "bundle-html-inline-es5",
        file: `${rel}:${issue.line}`,
        detail: issue.detail,
        snippet: issue.snippet,
      });
    }
  }
}

const targetDir = resolveTargetDir();
const jsFiles = walkFiles(targetDir, (p) => extname(p) === ".js" || extname(p) === ".mjs");
const cssFiles = walkFiles(targetDir, (p) => extname(p) === ".css");

if (jsFiles.length === 0) {
  console.error(`✗ 构建目录中未找到 JS 产物: ${relative(REPO_ROOT, targetDir)}`);
  process.exit(1);
}

const violations = [];
checkHtmlBundle(join(targetDir, "index.html"), violations);
for (const file of jsFiles) checkJsBundle(file, violations);
for (const file of cssFiles) checkCssBundle(file, violations);

if (violations.length > 0) {
  console.error(`✗ 产物 Chromium 74 兼容性检查发现 ${violations.length} 处违规：\n`);
  for (const v of violations.slice(0, 20)) {
    console.error(`  [${v.rule}] ${v.file}`);
    console.error(`    原因: ${v.detail}`);
    console.error(`    片段: ${v.snippet}\n`);
  }
  process.exit(1);
}

console.log(
  `✓ 产物 Chromium 74 兼容性检查通过（目录：${relative(REPO_ROOT, targetDir).replaceAll("\\", "/")}，检查 ${jsFiles.length} 个 JS 文件与 ${cssFiles.length} 个 CSS 文件，0 违规）`,
);
