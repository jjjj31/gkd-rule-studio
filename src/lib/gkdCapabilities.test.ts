import { describe, expect, it } from "vitest";
import { RULE_ACTION_NAMES } from "../data/ruleSettings";
import {
  GKD_ACTIONS,
  GKD_ATTRIBUTE_OPERATORS,
  GKD_CAPABILITIES_META,
  GKD_TEXT_MATCH_FORMS,
} from "./gkdCapabilities";

describe("gkdCapabilities 数据完整性", () => {
  it("标注官方 GKD 1.13+ 与 @gkd-kit/selector 0.6.1 版本基线", () => {
    expect(GKD_CAPABILITIES_META.gkdVersion).toBe("1.13+");
    expect(GKD_CAPABILITIES_META.selectorVersion).toBe("0.6.1");
  });

  it("完整包含 9 种官方动作且与 RULE_ACTION_NAMES 对齐无重复", () => {
    expect(GKD_ACTIONS).toHaveLength(9);
    const keys = GKD_ACTIONS.map((item) => item.key);
    expect(new Set(keys).size).toBe(9);
    expect(keys).toEqual([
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
    expect(keys).toEqual(Object.keys(RULE_ACTION_NAMES));
    for (const item of GKD_ACTIONS) {
      expect(item.label.trim().length).toBeGreaterThan(0);
    }
  });

  it("完整包含 6 种选择器文本匹配形式且无重复", () => {
    expect(GKD_TEXT_MATCH_FORMS).toHaveLength(6);
    const operators = GKD_TEXT_MATCH_FORMS.map((item) => item.operator);
    expect(new Set(operators).size).toBe(6);
    expect(operators).toEqual(["=", "^=", "$=", "^= + $=", "*=", "~="]);

    const regexForm = GKD_TEXT_MATCH_FORMS.find((item) => item.operator === "~=");
    expect(regexForm?.fastQuerySupported).toBe(false);
    expect(regexForm?.label).toContain("不支持 fastQuery");
    expect(
      GKD_TEXT_MATCH_FORMS.filter((item) => item.fastQuerySupported),
    ).toHaveLength(5);
  });

  it("完整包含 14 个属性操作符且无重复", () => {
    expect(GKD_ATTRIBUTE_OPERATORS).toHaveLength(14);
    const operators = GKD_ATTRIBUTE_OPERATORS.map((item) => item.operator);
    expect(new Set(operators).size).toBe(14);
    expect(operators).toEqual([
      "=",
      "!=",
      ">",
      ">=",
      "<",
      "<=",
      "^=",
      "!^=",
      "*=",
      "!*=",
      "$=",
      "!$=",
      "~=",
      "!~=",
    ]);
    for (const item of GKD_ATTRIBUTE_OPERATORS) {
      expect(item.label.trim().length).toBeGreaterThan(0);
    }
  });
});
