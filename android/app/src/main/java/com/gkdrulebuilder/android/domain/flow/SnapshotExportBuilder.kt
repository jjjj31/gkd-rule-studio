package com.gkdrulebuilder.android.domain.flow

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

data class SnapshotExportFiles(
    val markdownName: String,
    val markdownContent: String,
    val screenshotName: String,
)

private const val SNAPSHOT_MIN_TIMESTAMP_MS = 946_684_800_000L
private val SNAPSHOT_INVALID_FILE_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001f]""")
private val WHITESPACE_RUN = Regex("""\s+""")
private val TRAILING_DOTS_OR_SPACES = Regex("""[. ]+$""")
private val UNSAFE_APP_ID_CHARS = Regex("""[^a-zA-Z0-9._-]+""")
private val SCREENSHOT_EXTENSION = Regex("""\.(?:png|webp)$""", RegexOption.IGNORE_CASE)

/**
 * 导出文件名清洗：去掉 Windows/Android 文件系统非法字符与控制字符，
 * 折叠空白，最长 60 字符，去掉结尾的点/空格。结果为空表示应回退自动命名。
 */
fun sanitizeSnapshotFileName(name: String): String = name
    .replace(SNAPSHOT_INVALID_FILE_CHARS, " ")
    .replace(WHITESPACE_RUN, " ")
    .trim()
    .take(60)
    .replace(TRAILING_DOTS_OR_SPACES, "")

/**
 * 生成导出文件名主干。有自定义快照名时直接用它（清洗后），
 * 否则用 gkd-snapshot-20260815-221033-com.example.app。
 */
fun snapshotExportFileStem(
    snapshot: NormalizedSnapshot,
    customName: String? = null,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String = snapshotExportFileStem(
    snapshotId = snapshot.id,
    appId = snapshot.appId,
    customName = customName,
    zoneId = zoneId,
)

fun snapshotExportFileStem(
    snapshotId: Long,
    appId: String,
    customName: String? = null,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val safeName = sanitizeSnapshotFileName(customName.orEmpty())
    if (safeName.isNotEmpty()) return safeName

    val stamp = snapshotTimestampStamp(snapshotId, zoneId)
    val safeAppId = appId.replace(UNSAFE_APP_ID_CHARS, "_").ifEmpty { "unknown" }
    return "gkd-snapshot-$stamp-$safeAppId"
}

/**
 * 组装导出文件：Markdown 文档内容 + 配套截图文件名。
 * nowMs 由调用方注入固定导出时间，zoneId 由调用方注入固定时区，保证跨端确定性。
 */
fun buildSnapshotExport(
    snapshot: NormalizedSnapshot,
    nowMs: Long,
    customName: String? = null,
    screenshotType: String = "image/png",
    zoneId: ZoneId = ZoneId.systemDefault(),
): SnapshotExportFiles {
    val stem = snapshotExportFileStem(snapshot, customName, zoneId)
    val extension = if (screenshotType == "image/webp") "webp" else "png"
    val screenshotName = "$stem.$extension"
    return SnapshotExportFiles(
        markdownName = "$stem.md",
        markdownContent = buildSnapshotMarkdown(snapshot, screenshotName, nowMs, zoneId),
        screenshotName = screenshotName,
    )
}

fun buildSnapshotExport(
    snapshot: NormalizedSnapshot,
    nowIso: String,
    customName: String? = null,
    screenshotType: String = "image/png",
    zoneId: ZoneId = ZoneId.systemDefault(),
): SnapshotExportFiles = buildSnapshotExport(
    snapshot = snapshot,
    nowMs = parseExportIsoMillis(nowIso, zoneId),
    customName = customName,
    screenshotType = screenshotType,
    zoneId = zoneId,
)

fun parseExportIsoMillis(nowIso: String, zoneId: ZoneId = ZoneId.systemDefault()): Long {
    val trimmed = nowIso.trim()
    try {
        return Instant.parse(trimmed).toEpochMilli()
    } catch (_: DateTimeParseException) {
        // 继续尝试带偏移或本地时间格式。
    }
    try {
        return OffsetDateTime.parse(trimmed).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        // 继续尝试无时区本地时间格式。
    }
    return LocalDateTime.parse(trimmed).atZone(zoneId).toInstant().toEpochMilli()
}

fun buildSnapshotMarkdown(
    snapshot: NormalizedSnapshot,
    screenshotFileName: String,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val appName = snapshot.appInfo?.name ?: snapshot.appId
    val lines = mutableListOf<String>()

    lines.add("# GKD 快照导出 — $appName")
    lines.add("")
    lines.add("> 由 GKD Rule Studio 导出于 ${formatDateTime(nowMs, zoneId)}")
    lines.add("")
    lines.add("## 基本信息")
    lines.add("")
    lines.add("| 属性 | 值 |")
    lines.add("| --- | --- |")
    lines.add("| 应用名称 | ${mdCell(appName)} |")
    lines.add("| 包名 | ${mdCell(snapshot.appId)} |")
    val appInfo = snapshot.appInfo
    val versionName = appInfo?.versionName
    val versionCode = appInfo?.versionCode
    if (!versionName.isNullOrEmpty() || (versionCode != null && versionCode != 0)) {
        val versionParts = buildList {
            if (!versionName.isNullOrEmpty()) add(versionName)
            if (versionCode != null) add("($versionCode)")
        }
        lines.add("| 应用版本 | ${mdCell(versionParts.joinToString(" "))} |")
    }
    lines.add("| Activity | ${mdCell(snapshot.activityId)} |")
    lines.add(
        "| 分辨率 | ${snapshot.screenWidth} × ${snapshot.screenHeight}（" +
            "${if (snapshot.isLandscape) "横屏" else "竖屏"}） |",
    )
    lines.add("| 快照时间 | ${formatDateTime(snapshot.id, zoneId)} |")
    val deviceLabel = formatDeviceLabel(snapshot)
    if (deviceLabel.isNotEmpty()) {
        lines.add("| 设备 | ${mdCell(deviceLabel)} |")
    }
    lines.add("| 节点数 | ${snapshot.nodes.size} |")
    lines.add("")
    lines.add("## 截图")
    lines.add("")
    lines.add("![截图](./${encodeUriSegment(screenshotFileName)})")
    lines.add("")
    lines.add("## 节点树")
    lines.add("")
    lines.add("缩进表示父子层级；方括号坐标为 `[left,top][right,bottom]`（快照分辨率下的像素）。")
    lines.add("")
    appendNodeTreeLines(snapshot, lines)
    lines.add("")
    return lines.joinToString("\n")
}

private fun snapshotTimestampStamp(snapshotId: Long, zoneId: ZoneId): String {
    if (snapshotId < SNAPSHOT_MIN_TIMESTAMP_MS) return snapshotId.toString()
    val dateTime = try {
        LocalDateTime.ofInstant(Instant.ofEpochMilli(snapshotId), zoneId)
    } catch (_: DateTimeException) {
        return snapshotId.toString()
    }
    return buildString {
        append(pad4(dateTime.year))
        append(pad2(dateTime.monthValue))
        append(pad2(dateTime.dayOfMonth))
        append('-')
        append(pad2(dateTime.hour))
        append(pad2(dateTime.minute))
        append(pad2(dateTime.second))
    }
}

private fun appendNodeTreeLines(snapshot: NormalizedSnapshot, lines: MutableList<String>) {
    val nodeById = snapshot.nodeById.ifEmpty { snapshot.nodes.associateBy { it.id } }
    val roots = snapshot.nodes.filter { it.pid < 0 }
    val visited = HashSet<Int>()

    fun walk(node: NormalizedSnapshotNode, depth: Int) {
        if (!visited.add(node.id)) return
        lines.add("${"  ".repeat(depth)}- ${formatNodeTreeLine(node)}")
        for (childId in node.children) {
            val child = nodeById[childId] ?: continue
            walk(child, depth + 1)
        }
    }

    for (root in roots) {
        walk(root, 0)
    }

    for (node in snapshot.nodes) {
        if (node.id !in visited) {
            lines.add("- ${formatNodeTreeLine(node)} _(未挂载节点)_")
        }
    }
}

private fun formatNodeTreeLine(node: NormalizedSnapshotNode): String {
    val attr = node.attr
    val parts = mutableListOf<String>()
    parts.add("`${attr.name}`")
    if (!attr.id.isNullOrEmpty()) parts.add("id=`${attr.id}`")
    if (!attr.vid.isNullOrEmpty()) parts.add("vid=`${attr.vid}`")
    if (!attr.text.isNullOrEmpty()) parts.add("text=`${mdCode(attr.text)}`")
    if (!attr.desc.isNullOrEmpty()) parts.add("desc=`${mdCode(attr.desc)}`")
    val flags = mutableListOf<String>()
    if (attr.clickable) flags.add("可点击")
    if (attr.longClickable) flags.add("可长按")
    if (attr.checked) flags.add("已勾选")
    if (attr.editable) flags.add("可输入")
    if (!attr.visibleToUser) flags.add("不可见")
    if (flags.isNotEmpty()) parts.add("[${flags.joinToString(" ")}]")
    parts.add("`[${attr.left},${attr.top}][${attr.right},${attr.bottom}]`")
    return parts.joinToString(" ")
}

private fun formatDeviceLabel(snapshot: NormalizedSnapshot): String {
    val device = snapshot.device ?: return ""
    val parts = mutableListOf<String>()
    val modelLabel = listOfNotNull(
        device.manufacturer?.takeIf { it.isNotEmpty() },
        device.model?.takeIf { it.isNotEmpty() },
    ).joinToString(" ")
    if (modelLabel.isNotEmpty()) parts.add(modelLabel)
    if (!device.release.isNullOrEmpty()) parts.add("Android ${device.release}")
    device.sdkInt?.let { parts.add("SDK $it") }
    return parts.joinToString(" · ")
}

private fun mdCode(value: String): String = value
    .replace('`', '\'')
    .replace(WHITESPACE_RUN, " ")
    .trim()

private fun mdCell(value: String?): String = value.orEmpty()
    .replace("|", "\\|")
    .replace(WHITESPACE_RUN, " ")
    .trim()

private fun encodeUriSegment(fileName: String): String {
    val bytes = fileName.toByteArray(Charsets.UTF_8)
    val result = StringBuilder(bytes.size * 3)
    for (byte in bytes) {
        val code = byte.toInt() and 0xFF
        val char = code.toChar()
        if (
            char in 'A'..'Z' ||
            char in 'a'..'z' ||
            char in '0'..'9' ||
            char in "-_.!~*'()"
        ) {
            result.append(char)
        } else {
            result.append('%')
            result.append(code.toString(16).uppercase(Locale.ROOT).padStart(2, '0'))
        }
    }
    return result.toString().replace("%2E", ".").replace("%2e", ".")
}

private fun formatDateTime(epochMillis: Long, zoneId: ZoneId): String {
    val dateTime = try {
        LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), zoneId)
    } catch (_: DateTimeException) {
        return "未知时间"
    }
    return "${dateTime.year}-${pad2(dateTime.monthValue)}-${pad2(dateTime.dayOfMonth)} " +
        "${pad2(dateTime.hour)}:${pad2(dateTime.minute)}:${pad2(dateTime.second)}"
}

private fun pad2(value: Int): String = value.toString().padStart(2, '0')

private fun pad4(value: Int): String = value.toString().padStart(4, '0')
