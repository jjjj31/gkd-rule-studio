package com.gkdrulebuilder.android.domain.core

import java.math.BigDecimal
import java.math.RoundingMode

private const val SAME_VISUAL_RECT_RATIO = 0.9
private const val MAX_VISUAL_TARGET_NODES = 64
private const val MAX_SAFE_ANCESTOR_DEPTH = 6
private const val DEFAULT_ANCESTOR_MAX_AREA_RATIO = 0.08
private const val DISMISS_ANCESTOR_MAX_AREA_RATIO = 0.15

private val OVERLAY_RESOURCE_SIGNALS = listOf(
    "shade",
    "mask",
    "hotarea",
    "hot_area",
    "click_area",
    "clickarea",
    "click_group",
    "ad_click",
    "splash_click",
)

private val DANGEROUS_CTA_WORDS = listOf(
    "下载",
    "安装",
    "打开",
    "查看详情",
    "浏览",
    "去看看",
    "去微信看看",
    "立即下载",
    "立即打开",
    "去逛逛",
    "了解更多",
    "跳转",
    "第三方应用",
    "软件商店",
    "福利",
    "领取",
    "购买",
    "会员",
    "开通",
    "广告热区",
    "hotarea",
    "splashhotarea",
    "ptgsplashhotarea",
    "nativead",
    "ksad_container",
    "ad_area",
    "下载",
    "安装",
    "打开",
    "立即打开",
    "查看详情",
    "了解更多",
    "跳转",
    "购买",
)

private val PUNCTUATION_ONLY_REGEX = Regex("""^[|｜·•:：/\-\s()（）]+$""")
private val COUNTDOWN_ONLY_REGEX = Regex(
    """^\(?（?\d+\s*(?:s|秒)?[)）]?$""",
    RegexOption.IGNORE_CASE,
)
private val SKIP_BEFORE_COUNTDOWN_REGEX = Regex(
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

data class VisualTargetInput(
    val snapshot: NormalizedSnapshot,
    val pickedNode: NormalizedSnapshotNode,
    val clickableAncestor: NormalizedSnapshotNode? = null,
)

data class SafeClickableAncestorDiagnostics(
    val safeAncestor: NormalizedSnapshotNode?,
    val unsafeClickableAncestor: NormalizedSnapshotNode?,
    val unsafeReason: String?,
)

fun getUnsafeClickableTargetReason(
    snapshot: NormalizedSnapshot,
    candidate: NormalizedSnapshotNode,
    pickedNode: NormalizedSnapshotNode,
): String? {
    if (!candidate.attr.clickable || !candidate.attr.visibleToUser) {
        return "节点不可点击或不可见"
    }
    val area = nodeRectArea(candidate)
    if (area <= 0.0) {
        return "节点面积为 0"
    }
    val screenArea = maxOf(
        1.0,
        snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble(),
    )
    return getClickableCandidateUnsafeReason(
        snapshot,
        candidate,
        pickedNode,
        screenArea,
        area,
    )
}

fun findSafeClickableAncestorWithDiagnostics(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): SafeClickableAncestorDiagnostics {
    val screenArea = maxOf(
        1.0,
        snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble(),
    )
    var pid = node.pid
    var depth = 0
    var unsafeClickableAncestor: NormalizedSnapshotNode? = null
    var unsafeReason: String? = null

    while (pid >= 0 && depth < MAX_SAFE_ANCESTOR_DEPTH) {
        val ancestor = snapshot.nodeById[pid] ?: break
        if (ancestor.attr.clickable && ancestor.attr.visibleToUser) {
            val area = nodeRectArea(ancestor)
            if (area > 0.0) {
                val reason = getClickableCandidateUnsafeReason(
                    snapshot,
                    ancestor,
                    node,
                    screenArea,
                    area,
                )
                if (reason == null) {
                    return SafeClickableAncestorDiagnostics(
                        safeAncestor = ancestor,
                        unsafeClickableAncestor = unsafeClickableAncestor,
                        unsafeReason = unsafeReason,
                    )
                }
                if (unsafeClickableAncestor == null) {
                    unsafeClickableAncestor = ancestor
                    unsafeReason = reason
                }
            }
        }
        pid = ancestor.pid
        depth += 1
    }

    return SafeClickableAncestorDiagnostics(
        safeAncestor = null,
        unsafeClickableAncestor = unsafeClickableAncestor,
        unsafeReason = unsafeReason,
    )
}

fun findSafeClickableAncestor(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): NormalizedSnapshotNode? = findSafeClickableAncestorWithDiagnostics(snapshot, node).safeAncestor

fun buildVisualTargetIds(input: VisualTargetInput): Set<Int> {
    val snapshot = input.snapshot
    val pickedNode = input.pickedNode
    val clickableAncestor = input.clickableAncestor

    val result = linkedSetOf(pickedNode.id)
    val queued = linkedSetOf<Int>()
    val queue = ArrayDeque<NormalizedSnapshotNode>()
    val anchorSeeds = mutableListOf<NormalizedSnapshotNode>()

    if (hasPositiveRect(pickedNode)) {
        anchorSeeds.add(pickedNode)
        queued.add(pickedNode.id)
        queue.addLast(pickedNode)
    }

    if (clickableAncestor != null && isUsableNode(clickableAncestor)) {
        anchorSeeds.add(clickableAncestor)
        if (clickableAncestor.id !in queued) {
            queued.add(clickableAncestor.id)
            queue.addLast(clickableAncestor)
        }
    }

    fun enqueueNeighbor(candidate: NormalizedSnapshotNode?) {
        if (candidate == null || candidate.id in queued) return
        if (!isUsableNode(candidate)) return
        if (anchorSeeds.none { seed -> isSimilarRect(seed, candidate) }) return
        queued.add(candidate.id)
        queue.addLast(candidate)
    }

    while (queue.isNotEmpty() && result.size < MAX_VISUAL_TARGET_NODES) {
        val node = queue.removeFirst()
        result.add(node.id)

        for (ancestor in similarAncestors(snapshot, node)) {
            enqueueNeighbor(ancestor)
        }
        for (sibling in similarSiblings(snapshot, node)) {
            enqueueNeighbor(sibling)
        }
        for (child in similarChildren(snapshot, node)) {
            enqueueNeighbor(child)
        }
    }

    return result
}

fun buildVisualTargetIds(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode,
    clickableAncestor: NormalizedSnapshotNode? = null,
): Set<Int> = buildVisualTargetIds(
    VisualTargetInput(
        snapshot = snapshot,
        pickedNode = pickedNode,
        clickableAncestor = clickableAncestor,
    ),
)

fun isClickWithinVisualTarget(
    clickedIds: List<Int>,
    visualTargetIds: Set<Int>,
): Boolean = clickedIds.isNotEmpty() && clickedIds.all { it in visualTargetIds }

fun isUniqueVisualTargetHit(
    clickedIds: List<Int>,
    visualTargetIds: Set<Int>,
): Boolean = clickedIds.size == 1 && clickedIds[0] in visualTargetIds

fun visualRectSimilarity(
    a: NormalizedSnapshotNode,
    b: NormalizedSnapshotNode,
): Double {
    val aRect = normalizedRect(a)
    val bRect = normalizedRect(b)
    val aArea = (aRect.right - aRect.left).toDouble() * (aRect.bottom - aRect.top).toDouble()
    val bArea = (bRect.right - bRect.left).toDouble() * (bRect.bottom - bRect.top).toDouble()
    val maxArea = maxOf(aArea, bArea)
    if (maxArea <= 0.0) return 0.0

    val width = maxOf(
        0.0,
        minOf(aRect.right, bRect.right).toDouble() - maxOf(aRect.left, bRect.left).toDouble(),
    )
    val height = maxOf(
        0.0,
        minOf(aRect.bottom, bRect.bottom).toDouble() - maxOf(aRect.top, bRect.top).toDouble(),
    )
    return (width * height) / maxArea
}

private fun similarAncestors(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): List<NormalizedSnapshotNode> {
    val result = mutableListOf<NormalizedSnapshotNode>()
    var current = node

    while (current.pid >= 0) {
        val parent = snapshot.nodeById[current.pid] ?: break
        if (!isSimilarRect(node, parent)) break
        result.add(parent)
        current = parent
    }

    return result
}

private fun similarSiblings(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): List<NormalizedSnapshotNode> {
    if (node.pid < 0) return emptyList()
    val parent = snapshot.nodeById[node.pid] ?: return emptyList()

    return parent.children.mapNotNull { childId ->
        snapshot.nodeById[childId]?.takeIf { candidate ->
            candidate.id != node.id &&
                isUsableNode(candidate) &&
                isSimilarRect(node, candidate)
        }
    }
}

private fun similarChildren(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): List<NormalizedSnapshotNode> = node.children.mapNotNull { childId ->
    snapshot.nodeById[childId]?.takeIf { candidate ->
        isUsableNode(candidate) && isSimilarRect(node, candidate)
    }
}

private fun isSimilarRect(
    a: NormalizedSnapshotNode,
    b: NormalizedSnapshotNode,
): Boolean = visualRectSimilarity(a, b) >= SAME_VISUAL_RECT_RATIO

private fun isUsableNode(node: NormalizedSnapshotNode): Boolean =
    node.attr.visibleToUser && hasPositiveRect(node)

private fun hasPositiveRect(node: NormalizedSnapshotNode): Boolean {
    val rect = normalizedRect(node)
    return rect.right > rect.left && rect.bottom > rect.top
}

private fun nodeRectArea(node: NormalizedSnapshotNode): Double {
    val rect = normalizedRect(node)
    val width = if (rect.right > rect.left) {
        rect.right - rect.left
    } else {
        maxOf(0, node.attr.width)
    }
    val height = if (rect.bottom > rect.top) {
        rect.bottom - rect.top
    } else {
        maxOf(0, node.attr.height)
    }
    return width.toDouble() * height.toDouble()
}

private fun hasExplicitDismissSignal(node: NormalizedSnapshotNode): Boolean {
    val value = listOfNotNull(node.attr.id, node.attr.vid, node.attr.text, node.attr.desc)
        .filter { it.isNotEmpty() }
        .joinToString(" ")
        .lowercase()
    return "skip" in value ||
        "close" in value ||
        "cancel" in value ||
        "跳过" in value ||
        "关闭" in value
}

private fun getClickableCandidateUnsafeReason(
    snapshot: NormalizedSnapshot,
    candidate: NormalizedSnapshotNode,
    pickedNode: NormalizedSnapshotNode,
    screenArea: Double,
    area: Double,
): String? {
    val areaRatio = area / screenArea
    val maxAreaRatio = if (hasExplicitDismissSignal(candidate)) {
        DISMISS_ANCESTOR_MAX_AREA_RATIO
    } else {
        DEFAULT_ANCESTOR_MAX_AREA_RATIO
    }
    if (areaRatio > maxAreaRatio) {
        return "面积占屏幕 ${jsToFixed1(areaRatio * 100.0)}% (>${Math.round(maxAreaRatio * 100.0)}%)"
    }

    val overlayOrCtaReason = getOverlayOrCtaUnsafeReason(candidate)
    if (overlayOrCtaReason != null) {
        return overlayOrCtaReason
    }

    if (containsMultipleActionControls(snapshot, candidate, pickedNode)) {
        return "包含多个动作控件或正向 CTA 按钮"
    }

    return null
}

private fun jsToFixed1(value: Double): String {
    if (!value.isFinite()) return value.toString()
    return BigDecimal(value).setScale(1, RoundingMode.HALF_UP).toPlainString()
}

private fun getOverlayOrCtaUnsafeReason(node: NormalizedSnapshotNode): String? {
    val value = listOfNotNull(node.attr.id, node.attr.vid, node.attr.text, node.attr.desc)
        .filter { it.isNotEmpty() }
        .joinToString(" ")
        .lowercase()
    if (value.isEmpty()) return null
    if (OVERLAY_RESOURCE_SIGNALS.any { signal -> signal in value }) {
        val label = firstNonEmpty(
            node.attr.vid,
            node.attr.id,
            node.attr.desc,
            node.attr.text,
        ).orEmpty()
        return "命中遮罩/广告热区关键字（$label）"
    }
    if (DANGEROUS_CTA_WORDS.any { word -> word.lowercase() in value }) {
        val label = firstNonEmpty(
            node.attr.text,
            node.attr.desc,
            node.attr.vid,
            node.attr.id,
        ).orEmpty()
        return "包含正向 CTA 文案（$label）"
    }
    return null
}

private fun hasDangerousCtaText(node: NormalizedSnapshotNode): Boolean {
    val value = listOfNotNull(node.attr.text, node.attr.desc)
        .filter { it.isNotEmpty() }
        .joinToString(" ")
        .lowercase()
    if (value.isEmpty()) return false
    return DANGEROUS_CTA_WORDS.any { word -> word.lowercase() in value }
}

private fun canonicalActionLabel(raw: String?): String? {
    val trimmed = (raw ?: "").trim()
    if (trimmed.isEmpty()) return null
    if (PUNCTUATION_ONLY_REGEX.matches(trimmed)) return null
    if (COUNTDOWN_ONLY_REGEX.matches(trimmed)) return null
    if (isSkipLikeText(trimmed)) return "__skip__"
    return trimmed.lowercase()
}

private fun isDynamicCountdownText(text: String): Boolean {
    val normalized = text.trim()
    if (normalized.isEmpty()) return false
    return SKIP_BEFORE_COUNTDOWN_REGEX.matches(normalized) ||
        COUNTDOWN_BEFORE_SKIP_REGEX.matches(normalized) ||
        SKIP_PREFIX_COUNTDOWN_REGEX.matches(normalized) ||
        COUNTDOWN_BEFORE_SKIP_WORD_REGEX.matches(normalized)
}

private fun isSkipLikeText(text: String): Boolean {
    val normalized = text.trim()
    return normalized == "跳过" ||
        isDynamicCountdownText(normalized) ||
        SKIP_WORD_PREFIX_REGEX.containsMatchIn(normalized)
}

private fun containsMultipleActionControls(
    snapshot: NormalizedSnapshot,
    ancestor: NormalizedSnapshotNode,
    pickedNode: NormalizedSnapshotNode,
): Boolean {
    val pickedHasDanger = hasDangerousCtaText(pickedNode)
    val distinctActions = linkedSetOf<String>()
    val clickableDescendants = mutableListOf<NormalizedSnapshotNode>()
    val queue = ArrayDeque<NormalizedSnapshotNode>()
    queue.addLast(ancestor)
    val visited = linkedSetOf(ancestor.id)
    var scanned = 0

    while (queue.isNotEmpty() && scanned < MAX_VISUAL_TARGET_NODES) {
        val current = queue.removeFirst()
        scanned += 1

        if (current.id != ancestor.id && !current.attr.visibleToUser) {
            continue
        }

        if (
            current.id != ancestor.id &&
            current.id != pickedNode.id &&
            !pickedHasDanger &&
            hasDangerousCtaText(current)
        ) {
            return true
        }

        for (raw in listOf(current.attr.text, current.attr.desc)) {
            val label = canonicalActionLabel(raw)
            if (label != null) {
                distinctActions.add(label)
                if (distinctActions.size >= 2) return true
            }
        }

        if (
            current.id != ancestor.id &&
            current.attr.clickable &&
            hasPositiveRect(current) &&
            clickableDescendants.none { other -> isSimilarRect(other, current) }
        ) {
            clickableDescendants.add(current)
            if (clickableDescendants.size >= 2) return true
        }

        for (childId in current.children) {
            if (childId in visited) continue
            val child = snapshot.nodeById[childId] ?: continue
            visited.add(childId)
            queue.addLast(child)
        }
    }

    return false
}

private data class Rect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

private fun normalizedRect(node: NormalizedSnapshotNode): Rect = Rect(
    left = minOf(node.attr.left, node.attr.right),
    top = minOf(node.attr.top, node.attr.bottom),
    right = maxOf(node.attr.left, node.attr.right),
    bottom = maxOf(node.attr.top, node.attr.bottom),
)

private fun firstNonEmpty(vararg values: String?): String? =
    values.firstOrNull { !it.isNullOrEmpty() }
