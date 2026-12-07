/**
 * 文本中间变量识别与选择器模板推导。
 *
 * 针对「使用 37.82MB 流量下载」「距离活动结束 03:12:45 还有奖品」等文本中间带动态数值/时间的节点，
 * 拆出稳定的前缀、后缀与容错正则，并遵循上游约束：
 * - 优先推荐「稳定 vid/id + 前缀/后缀（^= / $=）」，保留 GKD fastQuery 加速；
 * - 正则（~=）作为兜底，显式标注是否支持 fastQuery；
 * - 内联忽略大小写标志固定写在开头（`(?i)^...$` 而非 `^(?i)...$`），确保在
 *   官方 `@gkd-kit/selector`（Kotlin/WASM）与旧版 Android WebView 回退 `regexFallback.ts` 双端均合法；
 * - 无数字分支同样转义正则元字符，避免括号/点号/加号导致失配。
 */

/** 文本中“变量段”的识别规则：数字、小数、时间/倒计时、百分比、带单位数值。 */
export const TEXT_VARIABLE_PATTERN =
  /\d+(?:[.,:：]\d+)*\s*(?:TB|GB|MB|KB|sec|ms|km|cm|mm|小时|分钟|毫秒|°C|秒|分|天|次|人|元|块|万|亿|T|G|M|K|B|s|S|m|%|％|℃|折)?/g;

export interface TextTemplate {
  /** 第一个变量之前的稳定前缀（>=2 字符）。 */
  prefix: string | null;
  /** 最后一个变量之后的稳定后缀（>=2 字符）。 */
  suffix: string | null;
  /** 最长的一段稳定非变量文本（>=2 字符）。 */
  middle: string | null;
  /** 兼容 Kotlin Regex 与 regexFallback.ts 的完整正则源码。 */
  regex: string | null;
  hasVariable: boolean;
  variableCount: number;
  /** 去掉变量后的稳定片段列表。 */
  stableSegments: string[];
}

/** 正则元字符转义（用于把稳定文本片段拼进 GKD 的 ~= 正则）。 */
export function escapeRegexSource(raw: string): string {
  return raw.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

/** 把一段动态数字/时间转换成容错正则：支持整数/小数、时间分隔符与可选空白。 */
function variableToRegexSource(value: string): string {
  const match = value.match(/^([\d.,:：]+)\s*(.*)$/);
  if (!match) return escapeRegexSource(value);
  const numberPart = match[1];
  const unit = (match[2] ?? "").trim();
  const numberPattern = /[:：]/.test(numberPart)
    ? "\\d+(?:[:：]\\d+)+"
    : "\\d+(?:[.,]\\d+)*";
  const body = unit
    ? `${numberPattern}\\s*${escapeRegexSource(unit)}`
    : numberPattern;
  return /\s$/.test(value) ? `${body}\\s*` : body;
}

/**
 * 分析文本中的动态数值/时间变量，给出前缀、后缀、稳定片段与容错正则。
 * 例：
 * - "使用 37.82MB 流量下载" → prefix="使用", suffix="流量下载",
 *   regex="(?i)^使用\\s*\\d+(?:\\.\\d+)?\\s*MB\\s*流量下载$"
 * - "距离活动结束 03:12:45 还有奖品" → prefix="距离活动结束", suffix="还有奖品",
 *   regex="^距离活动结束\\s*\\d+(?:[:：]\\d+)+\\s*还有奖品$"
 */
export function analyzeTextTemplate(raw: string): TextTemplate {
  const text = raw.trim();
  const variableRe = new RegExp(TEXT_VARIABLE_PATTERN.source, "g");
  const matches = Array.from(text.matchAll(variableRe)).filter(
    (match) => match.index !== undefined && match[0].length > 0,
  );
  const stableSegments: string[] = [];

  if (matches.length === 0) {
    const escaped = text
      ? `^${escapeRegexSource(text).replace(/\s+/g, "\\s*")}$`
      : null;
    return {
      prefix: null,
      suffix: null,
      middle: text.length >= 2 ? text : null,
      regex: escaped,
      hasVariable: false,
      variableCount: 0,
      stableSegments: text ? [text] : [],
    };
  }

  let cursor = 0;
  for (const match of matches) {
    const start = match.index ?? 0;
    const segment = text.slice(cursor, start).trim();
    if (segment) stableSegments.push(segment);
    cursor = start + match[0].length;
  }
  const tailText = text.slice(cursor).trim();
  if (tailText) stableSegments.push(tailText);

  const first = matches[0];
  const last = matches[matches.length - 1];
  const firstStart = first.index ?? 0;
  const lastEnd = (last.index ?? 0) + last[0].length;
  const prefix = text.slice(0, firstStart).trim();
  const suffix = text.slice(lastEnd).trim();
  const middle =
    [...stableSegments].sort((a, b) => b.length - a.length)[0] ?? null;

  const segments: string[] = [];
  let regexCursor = 0;
  for (const match of matches) {
    const index = match.index ?? 0;
    const stable = escapeRegexSource(text.slice(regexCursor, index)).replace(
      /\s+/g,
      "\\s*",
    );
    segments.push(stable);
    segments.push(variableToRegexSource(match[0]));
    regexCursor = index + match[0].length;
  }
  const regexTail = escapeRegexSource(text.slice(regexCursor)).replace(
    /\s+/g,
    "\\s*",
  );
  segments.push(regexTail);

  // 仅当文本包含 ASCII 字母（如 MB/KB/sec）时添加 (?i)，且必须放在 ^ 之前兼容 regexFallback.ts。
  const casePrefix = /[A-Za-z]/.test(text) ? "(?i)" : "";
  const regexBody = segments.join("");
  const regex = regexBody ? `${casePrefix}^${regexBody}$` : null;

  return {
    prefix: prefix.length >= 2 ? prefix : null,
    suffix: suffix.length >= 2 ? suffix : null,
    middle: middle && middle.length >= 2 ? middle : null,
    regex,
    hasVariable: true,
    variableCount: matches.length,
    stableSegments,
  };
}

/** 文本 → 完整正则源码（兼容 Kotlin Regex 与旧 WebView regexFallback.ts）。 */
export function textToRegexSource(raw: string): string {
  return (
    analyzeTextTemplate(raw).regex ?? `^${escapeRegexSource(raw.trim())}$`
  );
}
