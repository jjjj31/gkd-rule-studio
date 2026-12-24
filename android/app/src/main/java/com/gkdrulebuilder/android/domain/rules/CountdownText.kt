package com.gkdrulebuilder.android.domain.rules

private val SKIP_COUNTDOWN_REGEX = Regex(
    """^跳过[\s|｜·•:：\-/()（）]*\d+\s*(?:s|秒)?[)）]?$""",
    RegexOption.IGNORE_CASE,
)
private val COUNTDOWN_BEFORE_SKIP_REGEX = Regex(
    """^\(?（?\d+\s*(?:s|秒)?[)）]?[\s|｜·•:：\-/]*后?\s*跳过$""",
    RegexOption.IGNORE_CASE,
)
private val SKIP_PREFIX_COUNTDOWN_REGEX = Regex(
    """^skip[\s|｜·•:：\-/()（）]*\d+\s*(?:s|秒)?[)）]?$""",
    RegexOption.IGNORE_CASE,
)
private val COUNTDOWN_BEFORE_SKIP_WORD_REGEX = Regex(
    """^\(?（?\d+\s*(?:s|秒)?[)）]?[\s|｜·•:：\-/]*skip$""",
    RegexOption.IGNORE_CASE,
)
private val SKIP_WORD_PREFIX_REGEX = Regex("""^skip\b""", RegexOption.IGNORE_CASE)
private val DYNAMIC_ACTIVITY_NUMERIC_SUFFIX = Regex("""_\d{4,}$""")
private val DYNAMIC_ACTIVITY_INNER_SUFFIX = Regex("""\$\d+(?:\$[A-Za-z0-9_]+)*$""")
private val DYNAMIC_ACTIVITY_HASH_SUFFIX = Regex(
    """[_$](?:(?=[0-9a-f]{6,}$)[0-9a-f]*\d[0-9a-f]*|[0-9a-f]{8,})$""",
    RegexOption.IGNORE_CASE,
)

fun isDynamicCountdownText(text: String): Boolean {
    val normalized = text.trim()
    if (normalized.isEmpty()) return false
    return SKIP_COUNTDOWN_REGEX.matches(normalized) ||
        COUNTDOWN_BEFORE_SKIP_REGEX.matches(normalized) ||
        SKIP_PREFIX_COUNTDOWN_REGEX.matches(normalized) ||
        COUNTDOWN_BEFORE_SKIP_WORD_REGEX.matches(normalized)
}

fun isSkipLikeText(text: String): Boolean {
    val normalized = text.trim()
    return normalized == "跳过" ||
        isDynamicCountdownText(normalized) ||
        SKIP_WORD_PREFIX_REGEX.containsMatchIn(normalized)
}

fun isDynamicActivityId(activityId: String?): Boolean {
    val trimmed = activityId?.trim().orEmpty()
    if (trimmed.isEmpty()) return false
    return DYNAMIC_ACTIVITY_NUMERIC_SUFFIX.containsMatchIn(trimmed) ||
        DYNAMIC_ACTIVITY_INNER_SUFFIX.containsMatchIn(trimmed) ||
        DYNAMIC_ACTIVITY_HASH_SUFFIX.containsMatchIn(trimmed)
}
