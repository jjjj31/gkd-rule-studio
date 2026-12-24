package com.gkdrulebuilder.android.domain.rules

data class TextTemplate(
    val prefix: String? = null,
    val suffix: String? = null,
    val middle: String? = null,
    val regex: String? = null,
    val hasVariable: Boolean,
    val variableCount: Int,
    val stableSegments: List<String>,
)

private val TEXT_VARIABLE_PATTERN = Regex(
    """\d+(?:[.,:：]\d+)*\s*(?:TB|GB|MB|KB|sec|ms|km|cm|mm|小时|分钟|毫秒|°C|秒|分|天|次|人|元|块|万|亿|T|G|M|K|B|s|S|m|%|％|℃|折)?""",
)
private val REGEX_META_CHARS = Regex("""[.*+?^${'$'}{}()|\[\]\\]""")
private val WHITESPACE_RUN = Regex("""\s+""")
private val TRAILING_WHITESPACE = Regex("""\s$""")
private val ASCII_LETTER = Regex("""[A-Za-z]""")
private val VARIABLE_PARTS = Regex("""^([\d.,:：]+)\s*(.*)$""")
private val COLON_SEPARATOR = Regex("""[:：]""")

fun escapeRegexSource(raw: String): String =
    REGEX_META_CHARS.replace(raw) { match -> "\\${match.value}" }

private fun variableToRegexSource(value: String): String {
    val match = VARIABLE_PARTS.matchEntire(value) ?: return escapeRegexSource(value)
    val numberPart = match.groupValues[1]
    val unit = match.groupValues[2].trim()
    val numberPattern = if (COLON_SEPARATOR.containsMatchIn(numberPart)) {
        """\d+(?:[:：]\d+)+"""
    } else {
        """\d+(?:[.,]\d+)*"""
    }
    val body = if (unit.isNotEmpty()) {
        "$numberPattern\\s*${escapeRegexSource(unit)}"
    } else {
        numberPattern
    }
    return if (TRAILING_WHITESPACE.containsMatchIn(value)) "$body\\s*" else body
}

fun analyzeTextTemplate(raw: String): TextTemplate {
    val text = raw.trim()
    val matches = TEXT_VARIABLE_PATTERN.findAll(text)
        .filter { it.value.isNotEmpty() }
        .toList()
    val stableSegments = mutableListOf<String>()

    if (matches.isEmpty()) {
        val escaped = if (text.isNotEmpty()) {
            val normalized = WHITESPACE_RUN.replace(escapeRegexSource(text)) { "\\s*" }
            "^$normalized$"
        } else {
            null
        }
        return TextTemplate(
            prefix = null,
            suffix = null,
            middle = if (text.length >= 2) text else null,
            regex = escaped,
            hasVariable = false,
            variableCount = 0,
            stableSegments = if (text.isNotEmpty()) listOf(text) else emptyList(),
        )
    }

    var cursor = 0
    for (match in matches) {
        val start = match.range.first
        val segment = text.substring(cursor, start).trim()
        if (segment.isNotEmpty()) stableSegments.add(segment)
        cursor = start + match.value.length
    }
    val tailText = text.substring(cursor).trim()
    if (tailText.isNotEmpty()) stableSegments.add(tailText)

    val first = matches.first()
    val last = matches.last()
    val firstStart = first.range.first
    val lastEnd = last.range.last + 1
    val prefix = text.substring(0, firstStart).trim()
    val suffix = text.substring(lastEnd).trim()
    val middle = stableSegments.sortedByDescending { it.length }.firstOrNull()

    val segments = mutableListOf<String>()
    var regexCursor = 0
    for (match in matches) {
        val index = match.range.first
        val stable = WHITESPACE_RUN.replace(
            escapeRegexSource(text.substring(regexCursor, index)),
        ) { "\\s*" }
        segments.add(stable)
        segments.add(variableToRegexSource(match.value))
        regexCursor = index + match.value.length
    }
    val regexTail = WHITESPACE_RUN.replace(
        escapeRegexSource(text.substring(regexCursor)),
    ) { "\\s*" }
    segments.add(regexTail)

    val casePrefix = if (ASCII_LETTER.containsMatchIn(text)) "(?i)" else ""
    val regexBody = segments.joinToString("")
    val regex = if (regexBody.isNotEmpty()) "$casePrefix^$regexBody$" else null

    return TextTemplate(
        prefix = prefix.takeIf { it.length >= 2 },
        suffix = suffix.takeIf { it.length >= 2 },
        middle = middle?.takeIf { it.length >= 2 },
        regex = regex,
        hasVariable = true,
        variableCount = matches.size,
        stableSegments = stableSegments,
    )
}

fun textToRegexSource(raw: String): String =
    analyzeTextTemplate(raw).regex ?: "^${escapeRegexSource(raw.trim())}$"
