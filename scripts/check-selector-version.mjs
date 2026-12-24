#!/usr/bin/env node
/**
 * 校验网页端与 Android 端锁定的 GKD 选择器版本是否一致。
 *
 * 对比来源：
 *   - 仓库根目录 package.json 的 dependencies["@gkd-kit/selector"]
 *   - android/gkd-selector/VERSION
 *
 * 版本号允许带 ^ / ~ 前缀，比对时会去掉前缀后严格逐字符比较。
 *
 * 用法（运行目录：仓库根目录；Shell：PowerShell）：
 *   node scripts/check-selector-version.mjs
 *
 * 退出码: 0 = 版本一致; 1 = 读取失败或版本不一致。
 */

import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const packageJsonPath = resolve(repoRoot, "package.json");
const versionFilePath = resolve(repoRoot, "android", "gkd-selector", "VERSION");

function fail(message) {
  console.error(`✗ ${message}`);
  process.exit(1);
}

function normalizeVersion(value) {
  return value.trim().replace(/^[\^~]\s*/, "").trim();
}

let packageJson;
try {
  packageJson = JSON.parse(readFileSync(packageJsonPath, "utf8"));
} catch (cause) {
  fail(`无法读取根目录 package.json: ${cause.message}`);
}

const declared = packageJson?.dependencies?.["@gkd-kit/selector"];
if (typeof declared !== "string" || !declared.trim()) {
  fail('package.json 的 dependencies 缺少 "@gkd-kit/selector" 版本声明。');
}
const expected = normalizeVersion(declared);
if (!expected) {
  fail('package.json 的 dependencies["@gkd-kit/selector"] 版本号为空。');
}

let lockedRaw;
try {
  lockedRaw = readFileSync(versionFilePath, "utf8");
} catch (cause) {
  fail(`无法读取 android/gkd-selector/VERSION: ${cause.message}`);
}
const locked = normalizeVersion(lockedRaw);
if (!locked) {
  fail("android/gkd-selector/VERSION 为空，应填写与网页端一致的版本号。");
}

if (locked !== expected) {
  console.error("✗ 选择器版本不一致：");
  console.error(
    `  package.json dependencies["@gkd-kit/selector"] = ${JSON.stringify(declared)}（比对值 "${expected}"）`,
  );
  console.error(`  android/gkd-selector/VERSION = ${JSON.stringify(lockedRaw.trim())}（比对值 "${locked}"）`);
  console.error("修复提示：升级 @gkd-kit/selector 时两端必须同步。");
  console.error(`  1. 将 android/gkd-selector/VERSION 改为 ${expected}`);
  console.error(
    "  2. 用同版本 node_modules/@gkd-kit/selector/src/commonMain/kotlin/ 覆盖 android/gkd-selector/src/main/kotlin/li/gkd/（保留 RegexCompiler.kt 的 JVM 适配，见 NOTICE.md）",
  );
  console.error("  3. 同步 android/gkd-selector/LICENSE，并运行 :gkd-selector:test 与 node scripts/check-selector-version.mjs");
  process.exit(1);
}

console.log(`✓ 选择器版本一致: @gkd-kit/selector ${expected}`);
