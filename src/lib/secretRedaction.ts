/**
 * 全局密钥与敏感凭据正则脱敏模块。
 *
 * 面向调试日志、错误详情、导出报告等所有文本/结构化输出出口，
 * 在不破坏 GKD 快照坐标、选择器与 token 计数字段的前提下，对常见密钥形态执行统一脱敏。
 */

export const REDACTED_SECRET = "[REDACTED]";

export interface RedactSecretsOptions {
  /** 已知明文密钥列表（如用户配置但无标准前缀的 API Key），会优先做字面量脱敏。 */
  secrets?: readonly string[];
  /** 脱敏替换占位符，默认 `"[REDACTED]"`。 */
  placeholder?: string;
}

const IGNORED_SAFE_VALUES = new Set(["[REDACTED]", "[已隐藏]", "****", "null", "undefined"]);
const AUTH_SCHEME_WORD_RE = /^(?:Bearer|Basic|Token|ApiKey)$/i;
const AUTH_PREFIX_RE = /\b(?:proxy[_-]?)?authorization\b/i;

const KV_SECRET_KEY =
  "(?:(?:x[_-](?:goog|auth|access|secret)[_-])?api[_-]?key|(?:x|anthropic|xi)[_-]api[_-]?key|(?:secret|private|access|signing|encryption)[_-]?key|apikey|access[_-]?token|refresh[_-]?token|id[_-]?token|auth[_-]?token|bearer[_-]?token|session[_-]?token|csrf[_-]?token|token|client[_-]?secret|app[_-]?secret|secret|password|passwd|pwd|(?:proxy[_-]?)?authorization)";

const QUERY_SECRET_KEY =
  "(?:(?:x[_-]?)?api[_-]?key|apikey|key|access[_-]?token|refresh[_-]?token|id[_-]?token|auth[_-]?token|token|client[_-]?secret|app[_-]?secret|secret|password|passwd|pwd|signature|sig)";

const PEM_PRIVATE_KEY_RE =
  /-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----[\s\S]*?-----END (?:[A-Z0-9 ]+ )?PRIVATE KEY-----/g;

const URL_USERINFO_RE =
  /\b([a-z][a-z0-9+.-]*:\/\/)(?:[^\s/:@"'`]+)(?::[^\s/@"'`]*)?@/gi;

const URL_QUERY_SECRET_RE = new RegExp(
  `([?&]${QUERY_SECRET_KEY}=)([^&#\\s"']+)`,
  "gi",
);

const AUTH_HEADER_SCHEME_RE =
  /(\b(?:proxy-)?authorization["']?\s*[:=]\s*["']?(?:Bearer|Basic|Token|ApiKey)\s+)([^\s"',;}]+)/gi;

const BEARER_TOKEN_RE = /(\bBearer\s+)([A-Za-z0-9._~+/=-]{6,})/gi;

const KV_QUOTED_SECRET_RE = new RegExp(
  `((?:["']?\\b${KV_SECRET_KEY}\\b["']?)\\s*[:=]\\s*)(["'])((?:\\\\.|(?!\\2)[^\\\\\\r\\n])+)\\2`,
  "gi",
);

const KV_UNQUOTED_SECRET_RE = new RegExp(
  `(\\b${KV_SECRET_KEY}\\b\\s*["']?\\s*[:=]\\s*)(?!["'])([^\\s,;&}"']+)`,
  "gi",
);

const KV_SECRET_KEY_EXACT_RE = new RegExp(`^${KV_SECRET_KEY}$`, "i");

const STANDALONE_SECRET_PATTERNS: readonly RegExp[] = [
  // OpenAI / Anthropic / OpenRouter / DeepSeek / Qwen / Moonshot / SiliconFlow 等 sk- 前缀密钥
  /(^|[^A-Za-z0-9_-])(sk-(?:proj-|svcacct-|ant-|or-v1-)?[A-Za-z0-9_-]{10,})/g,
  // Google / Gemini API Key
  /(^|[^A-Za-z0-9_-])(AIza[0-9A-Za-z_-]{20,})/g,
  // GitHub Personal Access Token / Fine-grained PAT
  /(^|[^A-Za-z0-9_-])((?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{16,}|github_pat_[A-Za-z0-9_]{20,})/g,
  // AWS Access Key ID
  /(^|[^A-Za-z0-9_-])((?:AKIA|ASIA)[0-9A-Z]{16})(?![0-9A-Za-z_-])/g,
  // HuggingFace / Groq / NVIDIA / xAI / Perplexity / Slack
  /(^|[^A-Za-z0-9_-])((?:hf_[A-Za-z0-9]{16,}|gsk_[A-Za-z0-9_-]{16,}|nvapi-[A-Za-z0-9_-]{16,}|xai-[A-Za-z0-9_-]{16,}|pplx-[A-Za-z0-9_-]{16,}|xox[baprs]-[0-9A-Za-z-]{10,}))/g,
  // 智谱 GLM 密钥（32 位十六进制 + 点 + 字母数字后缀）
  /(^|[^A-Za-z0-9_.-])([0-9a-f]{32}\.[A-Za-z0-9]{10,})(?![A-Za-z0-9_.-])/g,
  // JWT（三段式，前两段均为 eyJ...）
  /(^|[^A-Za-z0-9_-])(eyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,})/g,
];

function isAlreadySafeValue(value: string, placeholder: string): boolean {
  const trimmed = value.trim();
  if (!trimmed) return true;
  if (trimmed === placeholder) return true;
  if (IGNORED_SAFE_VALUES.has(trimmed)) return true;
  const spaceIdx = trimmed.search(/\s+/);
  if (spaceIdx > 0) {
    const scheme = trimmed.slice(0, spaceIdx);
    const rest = trimmed.slice(spaceIdx).trim();
    if (AUTH_SCHEME_WORD_RE.test(scheme) && (rest === placeholder || IGNORED_SAFE_VALUES.has(rest))) {
      return true;
    }
  }
  return false;
}

function replaceLiteralSecrets(
  text: string,
  secrets: readonly string[] | undefined,
  placeholder: string,
): string {
  if (!secrets || secrets.length === 0) return text;
  const unique = new Set<string>();
  for (const raw of secrets) {
    if (typeof raw !== "string") continue;
    const trimmed = raw.trim();
    if (!trimmed || isAlreadySafeValue(trimmed, placeholder)) continue;
    unique.add(trimmed);
  }
  if (unique.size === 0) return text;

  const sorted = [...unique].sort((a, b) => b.length - a.length);
  let result = text;
  for (const secret of sorted) {
    if (result.includes(secret)) {
      result = result.split(secret).join(placeholder);
    }
  }
  return result;
}

/** 对文本中的各类密钥、认证头、URL 凭据与已知明文密钥做全局脱敏。 */
export function redactSecrets(
  text: string,
  options: RedactSecretsOptions = {},
): string {
  if (!text) return text;
  const placeholder = options.placeholder ?? REDACTED_SECRET;
  const secrets = options.secrets;

  let sanitized = replaceLiteralSecrets(text, secrets, placeholder);

  sanitized = sanitized.replace(PEM_PRIVATE_KEY_RE, placeholder);
  sanitized = sanitized.replace(URL_USERINFO_RE, `$1${placeholder}@`);
  sanitized = sanitized.replace(
    URL_QUERY_SECRET_RE,
    (match, prefix: string, value: string) =>
      isAlreadySafeValue(value, placeholder) ? match : `${prefix}${placeholder}`,
  );
  sanitized = sanitized.replace(
    AUTH_HEADER_SCHEME_RE,
    (match, prefix: string, value: string) =>
      isAlreadySafeValue(value, placeholder) ? match : `${prefix}${placeholder}`,
  );
  sanitized = sanitized.replace(
    BEARER_TOKEN_RE,
    (match, prefix: string, value: string) =>
      isAlreadySafeValue(value, placeholder) ? match : `${prefix}${placeholder}`,
  );
  sanitized = sanitized.replace(
    KV_QUOTED_SECRET_RE,
    (match, prefix: string, quote: string, value: string) =>
      isAlreadySafeValue(value, placeholder)
        ? match
        : `${prefix}${quote}${placeholder}${quote}`,
  );
  sanitized = sanitized.replace(
    KV_UNQUOTED_SECRET_RE,
    (match, prefix: string, value: string, offset: number, fullText: string) => {
      if (isAlreadySafeValue(value, placeholder)) return match;
      // GKD 规则的 key/坐标/计数常是纯数字，不能当成密钥吞掉。
      if (/^(?:true|false|null|-?\d+(?:\.\d+)?)$/i.test(value)) return match;
      if (
        AUTH_PREFIX_RE.test(prefix) &&
        AUTH_SCHEME_WORD_RE.test(value) &&
        /^\s/.test(fullText.slice(offset + match.length))
      ) {
        return match;
      }
      // 保留带括号闭合时的外层方括号（例如 "[REDACTED]" 已在上面跳过，"[token=abc]" 不吞掉末尾 "]"）
      if (value.endsWith("]") && !value.includes("[")) {
        return `${prefix}${placeholder}]`;
      }
      return `${prefix}${placeholder}`;
    },
  );

  for (const pattern of STANDALONE_SECRET_PATTERNS) {
    sanitized = sanitized.replace(
      pattern,
      (_match, leading: string) => `${leading}${placeholder}`,
    );
  }

  return replaceLiteralSecrets(sanitized, secrets, placeholder);
}

/** 递归脱敏任意结构化值（字符串、数组、纯对象、Error），安全处理循环引用。 */
export function redactSecretValue(
  value: unknown,
  options: RedactSecretsOptions = {},
): unknown {
  return redactValueInternal(value, options, new WeakSet<object>());
}

function redactValueInternal(
  value: unknown,
  options: RedactSecretsOptions,
  seen: WeakSet<object>,
): unknown {
  const placeholder = options.placeholder ?? REDACTED_SECRET;

  if (typeof value === "string") {
    return redactSecrets(value, options);
  }
  if (
    value === null ||
    value === undefined ||
    typeof value === "number" ||
    typeof value === "boolean"
  ) {
    return value;
  }
  if (typeof value === "bigint") {
    return String(value);
  }
  if (typeof value !== "object") {
    return undefined;
  }
  if (value instanceof Date) {
    return value.toISOString();
  }
  if (seen.has(value)) {
    return "[Circular]";
  }
  seen.add(value);

  try {
    const maybeToJson = (value as { toJSON?: unknown }).toJSON;
    if (typeof maybeToJson === "function") {
      try {
        const jsonValue = (maybeToJson as () => unknown).call(value);
        if (jsonValue !== value) {
          return redactValueInternal(jsonValue, options, seen);
        }
      } catch {
        return redactSecrets(String(value), options);
      }
    }

    if (value instanceof Error) {
      const result: Record<string, unknown> = {
        name: redactSecrets(value.name, options),
        message: redactSecrets(value.message, options),
      };
      if (value.stack) {
        result.stack = redactSecrets(value.stack, options);
      }
      return result;
    }

    if (Array.isArray(value)) {
      return value.map((item) => redactValueInternal(item, options, seen));
    }

    const out: Record<string, unknown> = {};
    for (const [key, item] of Object.entries(value)) {
      if (KV_SECRET_KEY_EXACT_RE.test(key) && typeof item === "string") {
        out[key] = isAlreadySafeValue(item, placeholder) ? item : placeholder;
        continue;
      }
      const redactedItem = redactValueInternal(item, options, seen);
      if (redactedItem !== undefined) {
        out[key] = redactedItem;
      }
    }
    return out;
  } finally {
    seen.delete(value);
  }
}
