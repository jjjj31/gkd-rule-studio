import { describe, expect, it } from "vitest";
import {
  formatGkdRuleValidationIssues,
  validateAppRuleDraft,
} from "./gkdRuleValidation";

describe("gkd rule runtime validation", () => {
  it("rejects the Issue #12 matchRoot-as-selector shape", () => {
    const validation = validateAppRuleDraft({
      id: "com.copymanga.app",
      name: "拷貝漫畫",
      groups: [{
        key: 0,
        name: "开屏广告",
        rules: [{
          key: 0,
          matches: ['[vid="ad_close"][desc^="关闭"][visibleToUser=true]'],
          matchRoot: "content_container",
        }],
      }],
    }, { strict: true });

    expect(validation.valid).toBe(false);
    expect(formatGkdRuleValidationIssues(validation)).toContain(
      "app.groups[0].rules[0].matchRoot",
    );
    expect(formatGkdRuleValidationIssues(validation)).toContain("布尔值");
  });

  it("rejects an unparsable selector before it reaches the test zone", () => {
    const validation = validateAppRuleDraft({
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "g",
        rules: [{ key: 0, matches: ["not a selector ???"] }],
      }],
    }, { strict: true, validateSelectors: true });

    expect(validation.valid).toBe(false);
    expect(validation.issues.some((item) => item.code === "selector-syntax")).toBe(true);
  });

  it("allows string shorthand when validating imported subscriptions", () => {
    const validation = validateAppRuleDraft({
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "g",
        rules: [{ matches: '[vid="skip"]', matchRoot: true }],
        customGroupField: true,
      }],
      customAppField: true,
    }, { strict: false, validateSelectors: false });

    expect(validation.valid).toBe(true);
  });

  it("rejects empty activityIds strings and arrays containing empty strings", () => {
    const emptyString = validateAppRuleDraft({
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "g",
        activityIds: "",
        rules: [{ key: 0, matches: ['[vid="skip"]'] }],
      }],
    }, { strict: true, validateSelectors: false });

    expect(emptyString.valid).toBe(false);
    expect(emptyString.issues.some((item) => item.path === "app.groups[0].activityIds" && item.code === "value")).toBe(true);

    const arrayWithEmpty = validateAppRuleDraft({
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "g",
        rules: [{ key: 0, matches: ['[vid="skip"]'], activityIds: ["com.demo.Main", "  "] }],
      }],
    }, { strict: true, validateSelectors: false });

    expect(arrayWithEmpty.valid).toBe(false);
    expect(arrayWithEmpty.issues.some((item) => item.path === "app.groups[0].rules[0].activityIds[1]" && item.code === "value")).toBe(true);

    const emptyArrayOverride = validateAppRuleDraft({
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "g",
        activityIds: ".Other",
        rules: [{ key: 0, matches: ['[vid="skip"]'], activityIds: [] }],
      }],
    }, { strict: true, validateSelectors: false });

    expect(emptyArrayOverride.valid).toBe(true);
  });

  it("validates non-negative integer timing fields and actionMaximum >= 1", () => {
    const badTiming = validateAppRuleDraft({
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "g",
        matchTime: -1,
        actionDelay: -10,
        delay: 1.5,
        actionCd: -5,
        cd: -2,
        forcedTime: -100,
        actionMaximum: 0,
        rules: [{
          key: 0,
          matches: ['[vid="skip"]'],
          matchTime: 100.5,
          actionDelay: -1,
          actionCd: -1,
          forcedTime: -1,
          actionMaximum: 0,
        }],
      }],
    }, { strict: true, validateSelectors: false });

    expect(badTiming.valid).toBe(false);
    const paths = badTiming.issues.map((item) => item.path);
    expect(paths).toContain("app.groups[0].matchTime");
    expect(paths).toContain("app.groups[0].actionDelay");
    expect(paths).toContain("app.groups[0].delay");
    expect(paths).toContain("app.groups[0].actionCd");
    expect(paths).toContain("app.groups[0].cd");
    expect(paths).toContain("app.groups[0].forcedTime");
    expect(paths).toContain("app.groups[0].actionMaximum");
    expect(paths).toContain("app.groups[0].rules[0].matchTime");
    expect(paths).toContain("app.groups[0].rules[0].actionDelay");
    expect(paths).toContain("app.groups[0].rules[0].actionCd");
    expect(paths).toContain("app.groups[0].rules[0].forcedTime");
    expect(paths).toContain("app.groups[0].rules[0].actionMaximum");

    const zeroAllowed = validateAppRuleDraft({
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "g",
        matchTime: 0,
        actionDelay: 0,
        actionCd: 0,
        forcedTime: 0,
        actionMaximum: 1,
        rules: [{ key: 0, matches: ['[vid="skip"]'] }],
      }],
    }, { strict: true, validateSelectors: false });

    expect(zeroAllowed.valid).toBe(true);
  });

  it("emits a single issue when action is not a string", () => {
    const validation = validateAppRuleDraft({
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "g",
        rules: [{ key: 0, matches: ['[vid="skip"]'], action: 123 }],
      }],
    }, { strict: true, validateSelectors: false });

    expect(validation.valid).toBe(false);
    const actionIssues = validation.issues.filter(
      (item) => item.path === "app.groups[0].rules[0].action",
    );
    expect(actionIssues).toHaveLength(1);
    expect(actionIssues[0].code).toBe("type");
  });
});

function buildApp(
  groupExtra: Record<string, unknown>,
  rules: Array<Record<string, unknown>>,
): Record<string, unknown> {
  return {
    id: "com.demo",
    name: "Demo",
    groups: [{ key: 0, name: "g", ...groupExtra, rules }],
  };
}

function strictValidate(app: Record<string, unknown>) {
  return validateAppRuleDraft(app, { strict: true, validateSelectors: false });
}

function looseValidate(app: Record<string, unknown>) {
  return validateAppRuleDraft(app, { strict: false, validateSelectors: false });
}

function hasIssue(
  validation: { issues: Array<{ path: string; code: string }> },
  path: string,
  code?: string,
): boolean {
  return validation.issues.some(
    (item) => item.path === path && (code === undefined || item.code === code),
  );
}

const validSwipeArg = {
  start: { x: "screenWidth * 0.5", y: "screenHeight * 0.72" },
  end: { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
  duration: 280,
};

describe("swipe rule strict validation", () => {
  it("accepts a complete swipe rule", () => {
    const validation = strictValidate(
      buildApp({}, [{ key: 0, action: "swipe", matches: ['[vid="skip"]'], swipeArg: validSwipeArg }]),
    );
    expect(validation.valid).toBe(true);
  });

  it("rejects a swipe rule without swipeArg", () => {
    const validation = strictValidate(
      buildApp({}, [{ key: 0, action: "swipe", matches: ['[vid="skip"]'] }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].swipeArg", "missing")).toBe(true);
  });

  it("rejects a swipe rule missing end", () => {
    const validation = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "100", y: "100" }, duration: 280 },
      }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].swipeArg.end", "missing")).toBe(true);
  });

  it("rejects end: null", () => {
    const validation = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "100", y: "100" }, end: null, duration: 280 },
      }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].swipeArg.end", "value")).toBe(true);
  });

  it("rejects a null coordinate key inside a Position", () => {
    const validation = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: {
          start: { left: null, top: "5" },
          end: { x: "1", y: "1" },
          duration: 280,
        },
      }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].swipeArg.start.left", "value")).toBe(true);
  });

  it("rejects missing, zero and negative duration", () => {
    const missing = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "1", y: "1" }, end: { x: "2", y: "2" } },
      }]),
    );
    expect(hasIssue(missing, "app.groups[0].rules[0].swipeArg.duration", "missing")).toBe(true);

    const zero = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "1", y: "1" }, end: { x: "2", y: "2" }, duration: 0 },
      }]),
    );
    expect(hasIssue(zero, "app.groups[0].rules[0].swipeArg.duration", "value")).toBe(true);

    const negative = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "1", y: "1" }, end: { x: "2", y: "2" }, duration: -100 },
      }]),
    );
    expect(hasIssue(negative, "app.groups[0].rules[0].swipeArg.duration", "value")).toBe(true);
  });

  it("rejects a Position missing a single axis", () => {
    const validation = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "100" }, end: { x: "1", y: "1" }, duration: 280 },
      }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].swipeArg.start", "missing")).toBe(true);
  });

  it("rejects a swipe rule that also carries position", () => {
    const validation = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: validSwipeArg,
        position: { x: "1", y: "1" },
      }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].position", "value")).toBe(true);
  });

  it("rejects swipeArg without an explicit action", () => {
    const validation = strictValidate(
      buildApp({}, [{ key: 0, matches: ['[vid="skip"]'], swipeArg: validSwipeArg }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].action", "value")).toBe(true);
  });

  it("rejects ^ and min() expressions in swipeArg coordinates", () => {
    const pow = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "100 ^ 2", y: "100" }, end: { x: "1", y: "1" }, duration: 280 },
      }]),
    );
    expect(hasIssue(pow, "app.groups[0].rules[0].swipeArg.start.x", "value")).toBe(true);

    const fn = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "min(1,2)", y: "100" }, end: { x: "1", y: "1" }, duration: 280 },
      }]),
    );
    expect(hasIssue(fn, "app.groups[0].rules[0].swipeArg.start.x", "value")).toBe(true);
  });

  it("rejects hallucinated swipeArg subkeys such as startX", () => {
    const validation = strictValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "1", y: "1" }, end: { x: "2", y: "2" }, duration: 100, startX: 5 },
      }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].swipeArg.startX", "unknown-field")).toBe(true);
  });
});

describe("swipe rule non-strict (external subscription) validation", () => {
  it("accepts group-level inherited swipeArg", () => {
    const validation = looseValidate(
      buildApp(
        {
          action: "swipe",
          swipeArg: {
            start: { x: "screenWidth * 0.5", y: "screenHeight * 0.72" },
            end: { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
            duration: 280,
          },
        },
        [{ key: 0, matches: ['[vid="skip"]'] }],
      ),
    );
    expect(validation.valid).toBe(true);
  });

  it("accepts an omitted end as a press-only rule", () => {
    const validation = looseValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "100", y: "200" }, duration: 100 },
      }]),
    );
    expect(validation.valid).toBe(true);
  });

  it("accepts swipeArg without an explicit action", () => {
    const validation = looseValidate(
      buildApp({}, [{ key: 0, matches: ['[vid="skip"]'], swipeArg: validSwipeArg }]),
    );
    expect(validation.valid).toBe(true);
  });

  it("still rejects null coordinate keys", () => {
    const validation = looseValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: {
          start: { left: null, top: "5" },
          end: { x: "1", y: "1" },
          duration: 100,
        },
      }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].swipeArg.start.left", "value")).toBe(true);
  });

  it("still rejects duration <= 0", () => {
    const validation = looseValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "1", y: "1" }, end: { x: "2", y: "2" }, duration: 0 },
      }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].swipeArg.duration", "value")).toBe(true);
  });

  it("still rejects ^ and min() expressions", () => {
    const pow = looseValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "100 ^ 2", y: "100" }, end: { x: "1", y: "1" }, duration: 100 },
      }]),
    );
    expect(hasIssue(pow, "app.groups[0].rules[0].swipeArg.start.x", "value")).toBe(true);

    const fn = looseValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "min(1,2)", y: "100" }, end: { x: "1", y: "1" }, duration: 100 },
      }]),
    );
    expect(hasIssue(fn, "app.groups[0].rules[0].swipeArg.start.x", "value")).toBe(true);
  });

  it("still rejects a Position missing a single axis", () => {
    const validation = looseValidate(
      buildApp({}, [{
        key: 0,
        action: "swipe",
        matches: ['[vid="skip"]'],
        swipeArg: { start: { x: "100" }, end: { x: "1", y: "1" }, duration: 100 },
      }]),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].rules[0].swipeArg.start", "missing")).toBe(true);
  });

  it("records compatibility warnings for legacy group-level action/position/swipeArg in non-strict mode", () => {
    const validation = looseValidate(
      buildApp(
        {
          action: "clickCenter",
          position: { right: "-width * 0.0557", top: "-height * 0.0569" },
          swipeArg: validSwipeArg,
        },
        [{ key: 0, matches: ['[vid="skip"]'] }],
      ),
    );
    expect(validation.valid).toBe(true);
    expect(validation.warnings.map((item) => item.path)).toEqual([
      "app.groups[0].action",
      "app.groups[0].position",
      "app.groups[0].swipeArg",
    ]);
    expect(validation.warnings.every((item) => item.message.includes("v1.13.2"))).toBe(true);
  });
});

const validClickPosition = {
  right: "-width * 0.0557",
  top: "-height * 0.0569",
};

describe("click position & group-level strict validation (ADR-0007)", () => {
  it("rejects group-level action, position, and swipeArg in strict mode", () => {
    const validation = strictValidate(
      buildApp(
        {
          action: "clickCenter",
          position: validClickPosition,
          swipeArg: validSwipeArg,
        },
        [{ key: 0, matches: ['[vid="skip"]'] }],
      ),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].action", "value")).toBe(true);
    expect(hasIssue(validation, "app.groups[0].position", "value")).toBe(true);
    expect(hasIssue(validation, "app.groups[0].swipeArg", "value")).toBe(true);
    expect(formatGkdRuleValidationIssues(validation)).toContain("静默丢弃");
  });

  it("does not treat group-level action: swipe as inherited by child rules in strict mode", () => {
    const validation = strictValidate(
      buildApp(
        { action: "swipe" },
        [{ key: 0, matches: ['[vid="skip"]'], swipeArg: validSwipeArg }],
      ),
    );
    expect(validation.valid).toBe(false);
    expect(hasIssue(validation, "app.groups[0].action", "value")).toBe(true);
    expect(hasIssue(validation, "app.groups[0].rules[0].action", "value")).toBe(true);
  });

  it("accepts rule-level position with clickCenter, longClickCenter, or omitted action", () => {
    for (const action of ["clickCenter", "longClickCenter", undefined]) {
      const rule: Record<string, unknown> = {
        key: 0,
        matches: ['[text="口令已复制"][visibleToUser=true]'],
        position: validClickPosition,
      };
      if (action !== undefined) rule.action = action;
      const validation = strictValidate(buildApp({}, [rule]));
      expect(validation.valid).toBe(true);
      expect(validation.issues).toEqual([]);
    }
  });

  it("rejects rule-level position paired with incompatible actions in strict mode", () => {
    for (const action of ["click", "clickNode", "longClick", "longClickNode", "back", "none"]) {
      const validation = strictValidate(
        buildApp({}, [{
          key: 0,
          matches: ['[text="口令已复制"][visibleToUser=true]'],
          action,
          position: validClickPosition,
        }]),
      );
      expect(validation.valid).toBe(false);
      expect(hasIssue(validation, "app.groups[0].rules[0].action", "value")).toBe(true);
    }

    const swipeWithPosition = strictValidate(
      buildApp({}, [{
        key: 0,
        matches: ['[text="口令已复制"][visibleToUser=true]'],
        action: "swipe",
        swipeArg: validSwipeArg,
        position: validClickPosition,
      }]),
    );
    expect(swipeWithPosition.valid).toBe(false);
    expect(hasIssue(swipeWithPosition, "app.groups[0].rules[0].position", "value")).toBe(true);
  });

  it("rejects position coexisting with swipeArg even when action is clickCenter or omitted", () => {
    for (const action of ["clickCenter", undefined]) {
      const rule: Record<string, unknown> = {
        key: 0,
        matches: ['[text="口令已复制"][visibleToUser=true]'],
        position: validClickPosition,
        swipeArg: validSwipeArg,
      };
      if (action !== undefined) rule.action = action;
      const validation = strictValidate(buildApp({}, [rule]));
      expect(validation.valid).toBe(false);
      expect(hasIssue(validation, "app.groups[0].rules[0].position", "value")).toBe(true);
      expect(hasIssue(validation, "app.groups[0].rules[0].action", "value")).toBe(true);
    }
  });
});
