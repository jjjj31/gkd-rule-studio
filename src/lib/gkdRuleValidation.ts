/**
 * GKD 应用规则的运行时结构校验。
 *
 * TypeScript 类型只在编译期生效；AI 返回的是 JSON5，必须在进入测试区或发送到
 * GKD 前再做一次真实值校验，尤其要区分 matchRoot 这类布尔字段和 selector 字符串。
 */
import type { AppRuleDraft } from "../types/ruleDraft";
import { validateGkdSelectorSyntax } from "./selectorAdapter";
import { validateGkdCoordinateExpression } from "./swipeExpression";

export type GkdRuleValidationCode =
  | "missing"
  | "type"
  | "value"
  | "selector-syntax"
  | "unknown-field";

export interface GkdRuleValidationIssue {
  path: string;
  message: string;
  code: GkdRuleValidationCode;
}

export interface GkdRuleValidationOptions {
  /** AI 输出使用严格模式：未知字段直接拒绝。导入外部订阅时允许保留未知字段。 */
  strict?: boolean;
  /** 是否调用本地 selector 解析器检查语法。 */
  validateSelectors?: boolean;
}

export interface GkdRuleValidationResult {
  valid: boolean;
  issues: GkdRuleValidationIssue[];
  /** 非 strict 模式下记录的兼容提示（如 GKD v1.13.2 会静默丢弃的规则组级 action/position/swipeArg）。 */
  warnings: GkdRuleValidationIssue[];
}

const APP_FIELDS = new Set(["id", "name", "groups"]);

const GROUP_FIELDS = new Set([
  "key",
  "name",
  "desc",
  "enable",
  "rules",
  "activityIds",
  "excludeActivityIds",
  "versionCode",
  "excludeVersionCodes",
  "versionCodes",
  "versionName",
  "excludeVersionNames",
  "versionNames",
  "actionCd",
  "cd",
  "actionDelay",
  "delay",
  "fastQuery",
  "matchRoot",
  "matchDelay",
  "matchTime",
  "actionMaximum",
  "resetMatch",
  "actionCdKey",
  "actionMaximumKey",
  "order",
  "forcedTime",
  "snapshotUrls",
  "excludeSnapshotUrls",
  "exampleUrls",
  "priorityTime",
  "priorityActionMaximum",
  "scopeKeys",
  "ignoreGlobalGroupMatch",
  "action",
  "position",
  "swipeArg",
]);

const RULE_FIELDS = new Set([
  "key",
  "name",
  "preKeys",
  "action",
  "matches",
  "anyMatches",
  "excludeMatches",
  "excludeAllMatches",
  "activityIds",
  "excludeActivityIds",
  "enable",
  "fastQuery",
  "matchRoot",
  "actionDelay",
  "matchDelay",
  "matchTime",
  "actionMaximum",
  "actionCd",
  "cd",
  "delay",
  "forcedTime",
  "resetMatch",
  "versionCode",
  "versionCodes",
  "excludeVersionCodes",
  "versionName",
  "versionNames",
  "excludeVersionNames",
  "snapshotUrls",
  "excludeSnapshotUrls",
  "exampleUrls",
  "actionCdKey",
  "actionMaximumKey",
  "order",
  "priorityTime",
  "priorityActionMaximum",
  "position",
  "swipeArg",
]);

const ACTION_NAMES = new Set([
  "click",
  "clickNode",
  "clickCenter",
  "longClick",
  "longClickNode",
  "longClickCenter",
  "back",
  "swipe",
  "none",
]);

const RESET_MATCH_VALUES = new Set(["app", "activity", "match"]);
const POSITION_ALLOWED_ACTIONS = new Set(["clickCenter", "longClickCenter"]);
const POSITION_SILENT_NODE_OVERRIDE_ACTIONS = new Set(["click", "longClick"]);
const POSITION_FIELDS = new Set(["left", "top", "right", "bottom", "x", "y"]);
const SWIPE_ARG_FIELDS = new Set(["start", "end", "duration"]);
const GROUP_RULE_ONLY_FIELDS = ["action", "position", "swipeArg"] as const;
const SELECTOR_FIELDS = [
  "matches",
  "anyMatches",
  "excludeMatches",
  "excludeAllMatches",
] as const;

export function validateAppRuleDraft(
  value: unknown,
  options: GkdRuleValidationOptions = {},
): GkdRuleValidationResult {
  const issues: GkdRuleValidationIssue[] = [];
  const warnings: GkdRuleValidationIssue[] = [];
  const strict = options.strict === true;
  const validateSelectors = options.validateSelectors !== false;

  if (!isRecord(value)) {
    return invalid("app", "必须是对象", "type", issues, warnings);
  }

  checkKnownFields(value, "app", APP_FIELDS, strict, issues);
  requireNonEmptyString(value.id, "app.id", issues);
  checkOptionalString(value.name, "app.name", issues);

  if (!Array.isArray(value.groups)) {
    issue("app.groups", "必须是数组", "type", issues);
    return result(issues, warnings);
  }
  if (value.groups.length === 0) {
    issue("app.groups", "至少需要一个规则组", "value", issues);
  }
  value.groups.forEach((group, groupIndex) => {
    validateGroup(
      group,
      `app.groups[${groupIndex}]`,
      { strict, validateSelectors, issues, warnings },
    );
  });

  return result(issues, warnings);
}

export function formatGkdRuleValidationIssues(
  validation: GkdRuleValidationResult,
): string {
  return validation.issues
    .slice(0, 6)
    .map((item) => `${item.path}: ${item.message}`)
    .join("；");
}

export function assertValidAppRuleDraft(
  value: unknown,
  label = "规则",
  options: GkdRuleValidationOptions = {},
): asserts value is AppRuleDraft {
  const validation = validateAppRuleDraft(value, options);
  if (!validation.valid) {
    throw new Error(`${label}不合法：${formatGkdRuleValidationIssues(validation)}`);
  }
}

interface ValidationContext {
  strict: boolean;
  validateSelectors: boolean;
  issues: GkdRuleValidationIssue[];
  warnings: GkdRuleValidationIssue[];
}

function validateGroup(
  value: unknown,
  path: string,
  context: ValidationContext,
): void {
  if (!isRecord(value)) {
    issue(path, "必须是对象", "type", context.issues);
    return;
  }

  checkKnownFields(value, path, GROUP_FIELDS, context.strict, context.issues);
  requireInteger(value.key, `${path}.key`, context.issues);
  requireNonEmptyString(value.name, `${path}.name`, context.issues);
  checkOptionalString(value.desc, `${path}.desc`, context.issues);
  checkOptionalBoolean(value.enable, `${path}.enable`, context.issues);
  checkActivityIds(value.activityIds, `${path}.activityIds`, context.issues);
  checkActivityIds(
    value.excludeActivityIds,
    `${path}.excludeActivityIds`,
    context.issues,
  );
  checkOptionalNonNegativeInteger(value.matchTime, `${path}.matchTime`, context.issues);
  checkOptionalPositiveInteger(
    value.actionMaximum,
    `${path}.actionMaximum`,
    context.issues,
  );
  checkOptionalNonNegativeInteger(value.actionCd, `${path}.actionCd`, context.issues);
  checkOptionalNonNegativeInteger(value.cd, `${path}.cd`, context.issues);
  checkOptionalNonNegativeInteger(
    value.actionDelay,
    `${path}.actionDelay`,
    context.issues,
  );
  checkOptionalNonNegativeInteger(value.delay, `${path}.delay`, context.issues);
  checkOptionalNumber(value.matchDelay, `${path}.matchDelay`, context.issues);
  checkOptionalNonNegativeInteger(
    value.forcedTime,
    `${path}.forcedTime`,
    context.issues,
  );
  checkOptionalBoolean(value.fastQuery, `${path}.fastQuery`, context.issues);
  checkOptionalBoolean(value.matchRoot, `${path}.matchRoot`, context.issues);
  checkOptionalBoolean(
    value.ignoreGlobalGroupMatch,
    `${path}.ignoreGlobalGroupMatch`,
    context.issues,
  );
  checkOptionalEnum(
    value.resetMatch,
    `${path}.resetMatch`,
    RESET_MATCH_VALUES,
    context.issues,
  );
  checkOptionalStringList(value.snapshotUrls, `${path}.snapshotUrls`, context.issues);
  checkOptionalStringList(
    value.excludeSnapshotUrls,
    `${path}.excludeSnapshotUrls`,
    context.issues,
  );
  checkOptionalStringList(value.exampleUrls, `${path}.exampleUrls`, context.issues);
  checkOptionalIntegerList(value.scopeKeys, `${path}.scopeKeys`, context.issues);
  checkOptionalVersionCode(value.versionCode, `${path}.versionCode`, context.issues);
  checkOptionalVersionCodes(value.versionCodes, `${path}.versionCodes`, context.issues);
  checkOptionalVersionCodes(
    value.excludeVersionCodes,
    `${path}.excludeVersionCodes`,
    context.issues,
  );
  checkOptionalVersionName(value.versionName, `${path}.versionName`, context.issues);
  checkOptionalVersionNames(value.versionNames, `${path}.versionNames`, context.issues);
  checkOptionalVersionNames(
    value.excludeVersionNames,
    `${path}.excludeVersionNames`,
    context.issues,
  );

  if (context.strict) {
    for (const field of GROUP_RULE_ONLY_FIELDS) {
      if (value[field] !== undefined && value[field] !== null) {
        issue(
          `${path}.${field}`,
          `GKD v1.13.2 仅支持规则级 ${field}，规则组级会被静默丢弃，请移至 rules[i]`,
          "value",
          context.issues,
        );
      } else if (
        field === "position" &&
        Object.prototype.hasOwnProperty.call(value, "position") &&
        value.position === null
      ) {
        issue(
          `${path}.position`,
          "position 不能显式为 null，未使用的字段必须省略",
          "value",
          context.issues,
        );
      }
    }
  } else {
    for (const field of GROUP_RULE_ONLY_FIELDS) {
      if (value[field] !== undefined && value[field] !== null) {
        issue(
          `${path}.${field}`,
          `GKD v1.13.2 仅支持规则级 ${field}，规则组级会被静默丢弃，建议迁移至 rules[i]`,
          "value",
          context.warnings,
        );
      }
    }
    checkOptionalEnum(value.action, `${path}.action`, ACTION_NAMES, context.issues);
    checkOptionalPosition(value.position, `${path}.position`, context.issues, false);
    checkOptionalSwipeArg(value.swipeArg, `${path}.swipeArg`, context.issues, false);
  }

  if (!Array.isArray(value.rules)) {
    issue(`${path}.rules`, "必须是数组", "type", context.issues);
    return;
  }
  if (value.rules.length === 0) {
    issue(`${path}.rules`, "至少需要一条规则", "value", context.issues);
  }
  value.rules.forEach((rule, ruleIndex) => {
    validateRule(rule, `${path}.rules[${ruleIndex}]`, context);
  });
}

function validateRule(
  value: unknown,
  path: string,
  context: ValidationContext,
): void {
  if (!isRecord(value)) {
    issue(path, "必须是对象", "type", context.issues);
    return;
  }

  checkKnownFields(value, path, RULE_FIELDS, context.strict, context.issues);
  checkOptionalInteger(value.key, `${path}.key`, context.issues);
  checkOptionalString(value.name, `${path}.name`, context.issues);
  checkOptionalIntegerList(value.preKeys, `${path}.preKeys`, context.issues);
  checkOptionalEnum(value.action, `${path}.action`, ACTION_NAMES, context.issues);
  checkActivityIds(value.activityIds, `${path}.activityIds`, context.issues);
  checkActivityIds(
    value.excludeActivityIds,
    `${path}.excludeActivityIds`,
    context.issues,
  );
  checkOptionalBoolean(value.enable, `${path}.enable`, context.issues);
  checkOptionalBoolean(value.fastQuery, `${path}.fastQuery`, context.issues);
  checkOptionalBoolean(value.matchRoot, `${path}.matchRoot`, context.issues);
  checkOptionalNonNegativeInteger(
    value.actionDelay,
    `${path}.actionDelay`,
    context.issues,
  );
  checkOptionalNumber(value.matchDelay, `${path}.matchDelay`, context.issues);
  checkOptionalNonNegativeInteger(value.matchTime, `${path}.matchTime`, context.issues);
  checkOptionalPositiveInteger(
    value.actionMaximum,
    `${path}.actionMaximum`,
    context.issues,
  );
  checkOptionalNonNegativeInteger(value.actionCd, `${path}.actionCd`, context.issues);
  checkOptionalNonNegativeInteger(value.cd, `${path}.cd`, context.issues);
  checkOptionalNonNegativeInteger(value.delay, `${path}.delay`, context.issues);
  checkOptionalNonNegativeInteger(
    value.forcedTime,
    `${path}.forcedTime`,
    context.issues,
  );
  checkOptionalEnum(
    value.resetMatch,
    `${path}.resetMatch`,
    RESET_MATCH_VALUES,
    context.issues,
  );
  checkOptionalVersionCode(value.versionCode, `${path}.versionCode`, context.issues);
  checkOptionalVersionCodes(value.versionCodes, `${path}.versionCodes`, context.issues);
  checkOptionalVersionCodes(
    value.excludeVersionCodes,
    `${path}.excludeVersionCodes`,
    context.issues,
  );
  checkOptionalVersionName(value.versionName, `${path}.versionName`, context.issues);
  checkOptionalVersionNames(value.versionNames, `${path}.versionNames`, context.issues);
  checkOptionalVersionNames(
    value.excludeVersionNames,
    `${path}.excludeVersionNames`,
    context.issues,
  );
  checkOptionalStringList(value.snapshotUrls, `${path}.snapshotUrls`, context.issues);
  checkOptionalStringList(
    value.excludeSnapshotUrls,
    `${path}.excludeSnapshotUrls`,
    context.issues,
  );
  checkOptionalStringList(value.exampleUrls, `${path}.exampleUrls`, context.issues);
  checkOptionalPosition(value.position, `${path}.position`, context.issues, context.strict);
  checkOptionalSwipeArg(value.swipeArg, `${path}.swipeArg`, context.issues, context.strict);

  let hasMatches = false;
  for (const field of SELECTOR_FIELDS) {
    const selectors = readStringList(value[field]);
    if (selectors === null) {
      if (value[field] !== undefined && value[field] !== null) {
        issue(
          `${path}.${field}`,
          "必须是选择器字符串或字符串数组",
          "type",
          context.issues,
        );
      }
      continue;
    }
    if (field === "matches" || field === "anyMatches") {
      hasMatches ||= selectors.length > 0;
    }
    selectors.forEach((selector, index) => {
      if (!selector.trim()) {
        issue(
          `${path}.${field}[${index}]`,
          "选择器不能为空字符串",
          "value",
          context.issues,
        );
        return;
      }
      if (!context.validateSelectors) return;
      const syntaxError = validateGkdSelectorSyntax(selector);
      if (syntaxError) {
        issue(
          `${path}.${field}[${index}]`,
          `选择器语法错误：${syntaxError}`,
          "selector-syntax",
          context.issues,
        );
      }
    });
  }
  if (!hasMatches) {
    issue(
      path,
      "至少需要 matches 或 anyMatches 中的一条非空选择器",
      "value",
      context.issues,
    );
  }

  if (context.strict) {
    validateActionCoordLinkage(value, path, context.issues);
  }
}

/**
 * strict 下的规则级动作/坐标联动（GKD v1.13.2 无组级继承）：
 * 1) action: "swipe" 必带 swipeArg 且不可携带 position；
 * 2) 携带 swipeArg 必须显式 action: "swipe"，且不可与 position 共存；
 * 3) 携带 position 时仅允许 action 为 "clickCenter"、"longClickCenter" 或省略，
 *    拦截 click/clickNode/longClick/longClickNode/back/none/swipe 等静默失效组合。
 */
function validateActionCoordLinkage(
  value: Record<string, unknown>,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  const ruleAction = typeof value.action === "string" ? value.action : undefined;
  const hasSwipeArg = value.swipeArg !== undefined && value.swipeArg !== null;
  const hasPosition = value.position !== undefined && value.position !== null;

  if (ruleAction === "swipe") {
    if (!hasSwipeArg) {
      issue(`${path}.swipeArg`, "滑动规则（action: swipe）必须提供 swipeArg", "missing", issues);
    }
    if (hasPosition) {
      issue(`${path}.position`, "滑动规则不能同时携带 position 坐标", "value", issues);
    }
    return;
  }

  if (hasSwipeArg) {
    issue(
      `${path}.action`,
      '规则携带 swipeArg 时必须显式声明 action: "swipe"',
      "value",
      issues,
    );
    if (hasPosition) {
      issue(`${path}.position`, "规则不能同时携带 position 和 swipeArg", "value", issues);
    }
    return;
  }

  if (
    hasPosition &&
    ruleAction !== undefined &&
    ACTION_NAMES.has(ruleAction) &&
    !POSITION_ALLOWED_ACTIONS.has(ruleAction)
  ) {
    if (POSITION_SILENT_NODE_OVERRIDE_ACTIONS.has(ruleAction)) {
      const recommended = ruleAction === "longClick" ? "longClickCenter" : "clickCenter";
      issue(
        `${path}.action`,
        `action: "${ruleAction}" 在目标节点可点击时会静默忽略 position，请改用 "${recommended}" 或省略 action`,
        "value",
        issues,
      );
    } else {
      issue(
        `${path}.action`,
        `action: "${ruleAction}" 不会使用 position（会静默忽略），携带 position 时仅允许 "clickCenter"、"longClickCenter" 或省略 action`,
        "value",
        issues,
      );
    }
  }
}

function checkKnownFields(
  value: Record<string, unknown>,
  path: string,
  fields: Set<string>,
  strict: boolean,
  issues: GkdRuleValidationIssue[],
): void {
  if (!strict) return;
  for (const key of Object.keys(value)) {
    if (!fields.has(key)) {
      issue(
        `${path}.${key}`,
        "不是当前支持的应用规则字段",
        "unknown-field",
        issues,
      );
    }
  }
}

function requireNonEmptyString(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) {
    issue(path, "必填字段缺失", "missing", issues);
  } else if (typeof value !== "string") {
    issue(path, "必须是字符串", "type", issues);
  } else if (!value.trim()) {
    issue(path, "不能是空字符串", "value", issues);
  }
}

function requireInteger(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) {
    issue(path, "必填字段缺失", "missing", issues);
  } else if (!Number.isSafeInteger(value)) {
    issue(path, "必须是整数", "type", issues);
  }
}

function checkOptionalString(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value !== undefined && value !== null && typeof value !== "string") {
    issue(path, "必须是字符串", "type", issues);
  }
}

function checkOptionalBoolean(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value !== undefined && value !== null && typeof value !== "boolean") {
    issue(path, "必须是布尔值 true/false，不能是选择器字符串", "type", issues);
  }
}

function checkOptionalInteger(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value !== undefined && value !== null && !Number.isSafeInteger(value)) {
    issue(path, "必须是整数", "type", issues);
  }
}

function checkOptionalNonNegativeInteger(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  if (!Number.isSafeInteger(value)) {
    issue(path, "必须是非负整数", "type", issues);
  } else if ((value as number) < 0) {
    issue(path, "必须大于等于 0", "value", issues);
  }
}

function checkOptionalPositiveInteger(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  if (!Number.isSafeInteger(value)) {
    issue(path, "必须是大于等于 1 的整数", "type", issues);
  } else if ((value as number) < 1) {
    issue(path, "必须大于等于 1", "value", issues);
  }
}

function checkOptionalNumber(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (
    value !== undefined &&
    value !== null &&
    (typeof value !== "number" || !Number.isFinite(value) || value < 0)
  ) {
    issue(path, "必须是大于等于 0 的数字", "type", issues);
  }
}

function checkActivityIds(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  const list = readStringList(value);
  if (list === null) {
    issue(path, "必须是字符串或字符串数组", "type", issues);
    return;
  }
  if (typeof value === "string") {
    if (!value.trim()) {
      issue(path, "activityIds 不能为空字符串", "value", issues);
    }
    return;
  }
  list.forEach((item, index) => {
    if (!item.trim()) {
      issue(`${path}[${index}]`, "activityIds 元素不能为空字符串", "value", issues);
    }
  });
}

function checkOptionalStringList(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  if (readStringList(value) === null) {
    issue(path, "必须是字符串或字符串数组", "type", issues);
  }
}

function checkOptionalIntegerList(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  const values = Array.isArray(value) ? value : [value];
  if (!values.every((item) => Number.isSafeInteger(item))) {
    issue(path, "必须是整数或整数数组", "type", issues);
  }
}

function checkOptionalEnum(
  value: unknown,
  path: string,
  allowed: Set<string>,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  if (typeof value !== "string") {
    issue(path, "必须是字符串", "type", issues);
    return;
  }
  if (!allowed.has(value)) {
    issue(path, `必须是以下值之一：${[...allowed].join(" / ")}`, "value", issues);
  }
}

function checkOptionalVersionCode(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  if (!isRecord(value)) {
    issue(path, "必须是版本匹配对象", "type", issues);
    return;
  }
  checkOptionalInteger(value.minimum, `${path}.minimum`, issues);
  checkOptionalInteger(value.maximum, `${path}.maximum`, issues);
  checkOptionalIntegerList(value.include, `${path}.include`, issues);
  checkOptionalIntegerList(value.exclude, `${path}.exclude`, issues);
}

function checkOptionalVersionCodes(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  checkOptionalIntegerList(value, path, issues);
}

function checkOptionalVersionName(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  if (!isRecord(value)) {
    issue(path, "必须是版本匹配对象", "type", issues);
    return;
  }
  checkOptionalString(value.pattern, `${path}.pattern`, issues);
  checkOptionalStringList(value.include, `${path}.include`, issues);
  checkOptionalStringList(value.exclude, `${path}.exclude`, issues);
}

function checkOptionalVersionNames(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
): void {
  if (value === undefined || value === null) return;
  checkOptionalStringList(value, path, issues);
}

function checkOptionalPosition(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
  strict: boolean,
): void {
  if (value === undefined) return;
  if (value === null) {
    if (strict) {
      issue(
        path,
        "position 不能显式为 null，未使用的字段必须省略",
        "value",
        issues,
      );
    }
    return;
  }
  if (!isRecord(value)) {
    issue(path, "必须是对象", "type", issues);
    return;
  }

  // strict 下拦截 AI 幻觉子键；非 strict（外部订阅）保留未知键以兼容既有合规规则。
  checkKnownFields(value, path, POSITION_FIELDS, strict, issues);

  // 无论 strict 真假，null 键一律拦截：GKD v1.13+ 解析器会把 null 当未知变量导致整组报废。
  POSITION_FIELDS.forEach((key) => {
    if (Object.prototype.hasOwnProperty.call(value, key) && value[key] === null) {
      issue(
        `${path}.${key}`,
        "坐标键不能显式为 null，未使用的键必须省略",
        "value",
        issues,
      );
    }
  });

  const isFilled = (key: string): boolean =>
    value[key] !== undefined && value[key] !== null;
  const hasHorizontal = ["left", "right", "x"].some(isFilled);
  const hasVertical = ["top", "bottom", "y"].some(isFilled);
  if (!hasHorizontal) {
    issue(path, "缺少水平坐标（left/right/x 至少填一个）", "missing", issues);
  }
  if (!hasVertical) {
    issue(path, "缺少垂直坐标（top/bottom/y 至少填一个）", "missing", issues);
  }

  // 所有已填键（含被同轴高优先级遮盖的键）都必须通过 v1.13+ 表达式编译校验。
  POSITION_FIELDS.forEach((key) => {
    const item = value[key];
    if (item === undefined || item === null) return;
    if (typeof item === "string") {
      if (!item.trim()) {
        issue(`${path}.${key}`, "坐标表达式不能为空字符串", "value", issues);
        return;
      }
    } else if (typeof item !== "number") {
      issue(`${path}.${key}`, "必须是字符串或数字", "type", issues);
      return;
    }
    const compiled = validateGkdCoordinateExpression(item as string | number);
    if (!compiled.ok) {
      issue(`${path}.${key}`, `坐标表达式不合法：${compiled.error}`, "value", issues);
    }
  });
}

function checkOptionalSwipeArg(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
  strict: boolean,
): void {
  if (value === undefined || value === null) return;
  if (!isRecord(value)) {
    issue(path, "必须是对象", "type", issues);
    return;
  }

  checkKnownFields(value, path, SWIPE_ARG_FIELDS, strict, issues);

  if (value.start === undefined || value.start === null) {
    issue(`${path}.start`, "必填字段缺失", "missing", issues);
  } else {
    checkOptionalPosition(value.start, `${path}.start`, issues, strict);
  }

  if (value.end === null) {
    // end: null 在 GKD RawSubscriptionParser 会抛 "Expected an object"，无论 strict 真假均拦截。
    issue(
      `${path}.end`,
      "end 不能为 null（GKD 会抛 Expected an object）；省略该键表示原地按压",
      "value",
      issues,
    );
  } else if (value.end === undefined) {
    if (strict) {
      issue(`${path}.end`, "必填字段缺失（本工具生成的滑动规则必须带终点）", "missing", issues);
    }
  } else {
    checkOptionalPosition(value.end, `${path}.end`, issues, strict);
  }

  checkSwipeDuration(value.duration, `${path}.duration`, issues, strict);
}

function checkSwipeDuration(
  value: unknown,
  path: string,
  issues: GkdRuleValidationIssue[],
  strict: boolean,
): void {
  if (value === undefined || value === null) {
    issue(path, "必填字段缺失：duration 必须是正整数", "missing", issues);
    return;
  }
  if (typeof value === "number") {
    if (!Number.isSafeInteger(value) || value <= 0) {
      issue(path, "必须是正整数（> 0）", "value", issues);
    }
    return;
  }
  if (typeof value === "string" && !strict) {
    // 非 strict 兼容外部订阅的纯正整数字符串（如 "300"）。
    if (!/^[0-9]+$/.test(value) || Number(value) <= 0) {
      issue(path, "必须是正整数或纯正整数字符串", "value", issues);
    }
    return;
  }
  issue(path, "必须是正整数（> 0）", "value", issues);
}

function readStringList(value: unknown): string[] | null {
  if (typeof value === "string") return [value];
  if (Array.isArray(value) && value.every((item) => typeof item === "string")) {
    return value;
  }
  return null;
}

function issue(
  path: string,
  message: string,
  code: GkdRuleValidationCode,
  issues: GkdRuleValidationIssue[],
): void {
  issues.push({ path, message, code });
}

function invalid(
  path: string,
  message: string,
  code: GkdRuleValidationCode,
  issues: GkdRuleValidationIssue[],
  warnings: GkdRuleValidationIssue[],
): GkdRuleValidationResult {
  issue(path, message, code, issues);
  return result(issues, warnings);
}

function result(
  issues: GkdRuleValidationIssue[],
  warnings: GkdRuleValidationIssue[],
): GkdRuleValidationResult {
  return { valid: issues.length === 0, issues, warnings };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
