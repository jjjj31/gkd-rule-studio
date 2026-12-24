package com.gkdrulebuilder.android.ai

/**
 * 密钥脱敏工具：移植自 `src/lib/secretRedaction.ts` 与 `src/lib/aiModel.ts` 的 `maskApiKey`。
 * 所有错误日志、诊断文本与剪贴板复制出口统一走这里，避免泄露明文 API Key。
 */

const val REDACTED_SECRET = "[REDACTED]"

private val IGNORED_SAFE_VALUES = setOf("[REDACTED]", "[已隐藏]", "****", "null", "undefined")

private val AUTH_SCHEME_WORD_RE = Regex("""^(?:Bearer|Basic|Token|ApiKey)$""", RegexOption.IGNORE_CASE)

private val AUTH_PREFIX_RE = Regex("""\b(?:proxy[_-]?)?authorization\b""", RegexOption.IGNORE_CASE)

private const val KV_SECRET_KEY =
    "(?:(?:x[_-](?:goog|auth|access|secret)[_-])?api[_-]?key|(?:x|anthropic|xi)[_-]api[_-]?key|" +
        "(?:secret|private|access|signing|encryption)[_-]?key|apikey|access[_-]?token|" +
        "refresh[_-]?token|id[_-]?token|auth[_-]?token|bearer[_-]?token|session[_-]?token|" +
        "csrf[_-]?token|token|client[_-]?secret|app[_-]?secret|secret|password|passwd|pwd|" +
        "(?:proxy[_-]?)?authorization)"

private const val QUERY_SECRET_KEY =
    "(?:(?:x[_-]?)?api[_-]?key|apikey|key|access[_-]?token|refresh[_-]?token|id[_-]?token|" +
        "auth[_-]?token|token|client[_-]?secret|app[_-]?secret|secret|password|passwd|pwd|" +
        "signature|sig)"

private val PEM_PRIVATE_KEY_RE = Regex(
    """-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----[\s\S]*?-----END (?:[A-Z0-9 ]+ )?PRIVATE KEY-----""",
)

private val URL_USERINFO_RE = Regex(
    """\b([a-z][a-z0-9+.-]*:\/\/)(?:[^\s/:@"'`]+)(?::[^\s/@"'`]*)?@""",
    RegexOption.IGNORE_CASE,
)

private val URL_QUERY_SECRET_RE = Regex(
    """([?&]${QUERY_SECRET_KEY}=)([^&#\s"']+)""",
    RegexOption.IGNORE_CASE,
)

private val AUTH_HEADER_SCHEME_RE = Regex(
    """(\b(?:proxy-)?authorization["']?\s*[:=]\s*["']?(?:Bearer|Basic|Token|ApiKey)\s+)([^\s"',;}]+)""",
    RegexOption.IGNORE_CASE,
)

private val BEARER_TOKEN_RE = Regex(
    """(\bBearer\s+)([A-Za-z0-9._~+/=-]{6,})""",
    RegexOption.IGNORE_CASE,
)

private val KV_QUOTED_SECRET_RE = Regex(
    """((?:["']?\b${KV_SECRET_KEY}\b["']?)\s*[:=]\s*)(["'])((?:\\.|(?!\2)[^\\\r\n])+)\2""",
    RegexOption.IGNORE_CASE,
)

private val KV_UNQUOTED_SECRET_RE = Regex(
    """(\b${KV_SECRET_KEY}\b\s*["']?\s*[:=]\s*)(?!["'])([^\s,;&}"']+)""",
    RegexOption.IGNORE_CASE,
)

private val FOLLOWING_WHITESPACE_RE = Regex("""^\s""")

private val NUMERIC_LITERAL_RE = Regex("""^(?:true|false|null|-?\d+(?:\.\d+)?)$""", RegexOption.IGNORE_CASE)

private val STANDALONE_SECRET_PATTERNS: List<Regex> = listOf(
    Regex("""(^|[^A-Za-z0-9_-])(sk-(?:proj-|svcacct-|ant-|or-v1-)?[A-Za-z0-9_-]{10,})"""),
    Regex("""(^|[^A-Za-z0-9_-])(AIza[0-9A-Za-z_-]{20,})"""),
    Regex(
        """(^|[^A-Za-z0-9_-])((?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{16,}|github_pat_[A-Za-z0-9_]{20,})""",
    ),
    Regex("""(^|[^A-Za-z0-9_-])((?:AKIA|ASIA)[0-9A-Z]{16})(?![0-9A-Za-z_-])"""),
    Regex(
        """(^|[^A-Za-z0-9_-])((?:hf_[A-Za-z0-9]{16,}|gsk_[A-Za-z0-9_-]{16,}|nvapi-[A-Za-z0-9_-]{16,}|xai-[A-Za-z0-9_-]{16,}|pplx-[A-Za-z0-9_-]{16,}|xox[baprs]-[0-9A-Za-z-]{10,}))""",
    ),
    Regex("""(^|[^A-Za-z0-9_.-])([0-9a-f]{32}\.[A-Za-z0-9]{10,})(?![A-Za-z0-9_.-])"""),
    Regex("""(^|[^A-Za-z0-9_-])(eyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,})"""),
)

private fun isAlreadySafeValue(value: String, placeholder: String): Boolean {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return true
    if (trimmed == placeholder) return true
    if (trimmed in IGNORED_SAFE_VALUES) return true
    val spaceIndex = trimmed.indexOfFirst { it.isWhitespace() }
    if (spaceIndex > 0) {
        val scheme = trimmed.substring(0, spaceIndex)
        val rest = trimmed.substring(spaceIndex).trim()
        if (AUTH_SCHEME_WORD_RE.matches(scheme) && (rest == placeholder || rest in IGNORED_SAFE_VALUES)) {
            return true
        }
    }
    return false
}

private fun replaceLiteralSecrets(
    text: String,
    secrets: List<String>,
    placeholder: String,
): String {
    if (secrets.isEmpty()) return text
    val unique = LinkedHashSet<String>()
    for (raw in secrets) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || isAlreadySafeValue(trimmed, placeholder)) continue
        unique.add(trimmed)
    }
    if (unique.isEmpty()) return text

    val sorted = unique.sortedByDescending { it.length }
    var result = text
    for (secret in sorted) {
        if (result.contains(secret)) {
            result = result.replace(secret, placeholder)
        }
    }
    return result
}

/** 对文本中的各类密钥、认证头、URL 凭据与已知明文密钥做全局脱敏。 */
fun redactSecrets(
    text: String,
    secrets: List<String> = emptyList(),
    placeholder: String = REDACTED_SECRET,
): String {
    if (text.isEmpty()) return text

    var sanitized = replaceLiteralSecrets(text, secrets, placeholder)

    sanitized = PEM_PRIVATE_KEY_RE.replace(sanitized) { placeholder }
    sanitized = URL_USERINFO_RE.replace(sanitized) { match ->
        match.groupValues[1] + placeholder + "@"
    }
    sanitized = URL_QUERY_SECRET_RE.replace(sanitized) { match ->
        val value = match.groupValues[2]
        if (isAlreadySafeValue(value, placeholder)) match.value else match.groupValues[1] + placeholder
    }
    sanitized = AUTH_HEADER_SCHEME_RE.replace(sanitized) { match ->
        val value = match.groupValues[2]
        if (isAlreadySafeValue(value, placeholder)) match.value else match.groupValues[1] + placeholder
    }
    sanitized = BEARER_TOKEN_RE.replace(sanitized) { match ->
        val value = match.groupValues[2]
        if (isAlreadySafeValue(value, placeholder)) match.value else match.groupValues[1] + placeholder
    }
    sanitized = KV_QUOTED_SECRET_RE.replace(sanitized) { match ->
        val prefix = match.groupValues[1]
        val quote = match.groupValues[2]
        val value = match.groupValues[3]
        if (isAlreadySafeValue(value, placeholder)) match.value else "$prefix$quote$placeholder$quote"
    }
    sanitized = KV_UNQUOTED_SECRET_RE.replace(sanitized) { match ->
        val prefix = match.groupValues[1]
        val value = match.groupValues[2]
        when {
            isAlreadySafeValue(value, placeholder) -> match.value
            NUMERIC_LITERAL_RE.matches(value) -> match.value
            AUTH_PREFIX_RE.containsMatchIn(prefix) &&
                AUTH_SCHEME_WORD_RE.matches(value) &&
                FOLLOWING_WHITESPACE_RE.containsMatchIn(sanitized.substring(match.range.last + 1)) -> match.value
            value.endsWith("]") && !value.contains("[") -> prefix + placeholder + "]"
            else -> prefix + placeholder
        }
    }

    for (pattern in STANDALONE_SECRET_PATTERNS) {
        sanitized = pattern.replace(sanitized) { match ->
            match.groupValues[1] + placeholder
        }
    }

    return replaceLiteralSecrets(sanitized, secrets, placeholder)
}

fun maskApiKey(apiKey: String): String {
    val value = apiKey.trim()
    if (value.isEmpty()) return ""
    if (value.length <= 8) return "****"
    return "${value.take(4)}...${value.takeLast(4)}"
}
