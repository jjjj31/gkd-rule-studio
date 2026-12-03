/**
 * 面向官方 GKD 1.13+ 与 `@gkd-kit/selector 0.6.1` 的结构化支持能力速查数据。
 * 供「帮助与反馈 -> GKD 支持能力速查」抽屉渲染与单元测试校验。
 */

export const GKD_CAPABILITIES_META = {
  gkdVersion: "1.13+",
  selectorVersion: "0.6.1",
} as const;

export interface GkdActionCapability {
  key: string;
  label: string;
}

export interface GkdTextMatchCapability {
  operator: string;
  label: string;
  fastQuerySupported: boolean;
}

export interface GkdAttributeOperatorCapability {
  operator: string;
  label: string;
}

/** 官方 GKD 1.13+ 支持的 9 种规则动作 */
export const GKD_ACTIONS: readonly GkdActionCapability[] = [
  { key: "click", label: "点击" },
  { key: "clickNode", label: "点击节点" },
  { key: "clickCenter", label: "点击中心坐标" },
  { key: "longClick", label: "长按" },
  { key: "longClickNode", label: "长按节点" },
  { key: "longClickCenter", label: "长按中心坐标" },
  { key: "back", label: "返回" },
  { key: "swipe", label: "滑动" },
  { key: "none", label: "仅匹配（不动作）" },
] as const;

/** `@gkd-kit/selector 0.6.1` 选择器文本匹配形式（6 种） */
export const GKD_TEXT_MATCH_FORMS: readonly GkdTextMatchCapability[] = [
  { operator: "=", label: "完整", fastQuerySupported: true },
  { operator: "^=", label: "仅开头", fastQuerySupported: true },
  { operator: "$=", label: "仅结尾", fastQuerySupported: true },
  { operator: "^= + $=", label: "前后缀组合", fastQuerySupported: true },
  { operator: "*=", label: "包含", fastQuerySupported: true },
  { operator: "~=", label: "正则（不支持 fastQuery）", fastQuerySupported: false },
] as const;

/** `@gkd-kit/selector 0.6.1` 属性操作符（14 个） */
export const GKD_ATTRIBUTE_OPERATORS: readonly GkdAttributeOperatorCapability[] = [
  { operator: "=", label: "等于" },
  { operator: "!=", label: "不等于" },
  { operator: ">", label: "大于" },
  { operator: ">=", label: "大于等于" },
  { operator: "<", label: "小于" },
  { operator: "<=", label: "小于等于" },
  { operator: "^=", label: "以…开头" },
  { operator: "!^=", label: "不以…开头" },
  { operator: "*=", label: "包含…" },
  { operator: "!*=", label: "不包含…" },
  { operator: "$=", label: "以…结尾" },
  { operator: "!$=", label: "不以…结尾" },
  { operator: "~=", label: "正则匹配" },
  { operator: "!~=", label: "不匹配正则" },
] as const;
