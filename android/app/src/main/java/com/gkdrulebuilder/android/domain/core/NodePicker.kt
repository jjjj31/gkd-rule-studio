package com.gkdrulebuilder.android.domain.core

import kotlin.math.hypot

fun nodeArea(attr: SnapshotNodeAttr): Double =
    maxOf(0, attr.width).toDouble() * maxOf(0, attr.height).toDouble()

fun nodeArea(node: NormalizedSnapshotNode): Double = nodeArea(node.attr)

fun nodeLabel(node: SnapshotNode): String = nodeLabel(node.attr)

fun nodeLabel(node: NormalizedSnapshotNode): String = nodeLabel(node.attr)

private fun nodeLabel(attr: SnapshotNodeAttr): String = firstNonEmptyOrEmpty(
    attr.text,
    attr.desc,
    attr.vid,
    attr.id,
    attr.name,
)

fun getNodeSelectionOptions(
    snapshot: NormalizedSnapshot,
    pickResult: NodePickResult,
    includeFullscreenContainers: Boolean = false,
): List<SelectionOption> = buildNodeSelectionOptions(
    snapshot = snapshot,
    pickResult = pickResult,
    includeFullscreenContainers = includeFullscreenContainers,
)

fun buildNodeSelectionOptions(
    snapshot: NormalizedSnapshot,
    pickResult: NodePickResult,
    includeFullscreenContainers: Boolean = false,
): List<SelectionOption> {
    val nodes = mutableListOf<Pair<NormalizedSnapshotNode, SelectionRole>>()
    nodes.add(pickResult.pickedNode to SelectionRole.PICKED)

    val clickableAncestor = pickResult.clickableAncestor
    if (clickableAncestor != null && clickableAncestor.id != pickResult.pickedNode.id) {
        nodes.add(clickableAncestor to SelectionRole.CLICKABLE_ANCESTOR)
    }

    val seen = nodes.mapTo(linkedSetOf()) { (node, _) -> node.id }
    val overlappingNodes = snapshot.nodes
        .filter { node ->
            node.id !in seen &&
                isVisibleNode(node) &&
                containsPoint(node, pickResult.point) &&
                hasUsefulSignal(node)
        }
        .sortedWith(
            compareByDescending<NormalizedSnapshotNode> { it.attr.clickable }
                .thenByDescending { it.attr.depth },
        )

    for (node in overlappingNodes) {
        seen.add(node.id)
        nodes.add(node to SelectionRole.OVERLAP)
    }

    if (includeFullscreenContainers) {
        for (ancestor in pickResult.ancestors) {
            if (ancestor.id !in seen && isVisibleNode(ancestor)) {
                seen.add(ancestor.id)
                nodes.add(ancestor to SelectionRole.OVERLAP)
            }
        }
    }

    return nodes
        .filter { (node, _) -> includeFullscreenContainers || !isWholeScreenNode(snapshot, node) }
        .map { (node, role) ->
            SelectionOption(
                node = node,
                label = selectionLabel(node),
                typeLabel = node.attr.name.substringAfterLast(".").takeIf { it.isNotEmpty() }
                    ?: node.attr.name,
                role = role,
                clickable = node.attr.clickable,
                boundsLabel = formatNodeBounds(node),
            )
        }
}

fun pickNodeAtPoint(
    snapshot: NormalizedSnapshot,
    point: NodePoint,
): NodePickResult? {
    val containingNodes = findNodesByPoint(snapshot, point)
    val pickedNode = containingNodes.firstOrNull() ?: return null

    val ancestors = getAncestors(snapshot, pickedNode)
    val siblings = getSiblings(snapshot, pickedNode)
    val clickableAncestor = findClickableAncestor(ancestors)
    val nearbyTextNodes = findNearbyTextNodes(snapshot, point, pickedNode.id)

    return NodePickResult(
        point = point,
        pickedNode = pickedNode,
        containingNodes = containingNodes,
        ancestors = ancestors,
        siblings = siblings,
        clickableAncestor = clickableAncestor,
        nearbyTextNodes = nearbyTextNodes,
    )
}

fun pickExistingNode(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode,
): NodePickResult {
    val point = NodePoint(
        x = Math.round((pickedNode.attr.left.toDouble() + pickedNode.attr.right.toDouble()) / 2.0)
            .toInt(),
        y = Math.round((pickedNode.attr.top.toDouble() + pickedNode.attr.bottom.toDouble()) / 2.0)
            .toInt(),
    )
    val ancestors = getAncestors(snapshot, pickedNode)

    return NodePickResult(
        point = point,
        pickedNode = pickedNode,
        containingNodes = listOf(pickedNode),
        ancestors = ancestors,
        siblings = getSiblings(snapshot, pickedNode),
        clickableAncestor = findClickableAncestor(ancestors),
        nearbyTextNodes = findNearbyTextNodes(snapshot, point, pickedNode.id),
    )
}

fun getAncestors(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): List<NormalizedSnapshotNode> {
    val ancestors = mutableListOf<NormalizedSnapshotNode>()
    var current = node

    while (current.pid >= 0) {
        val parent = snapshot.nodeById[current.pid] ?: break
        ancestors.add(parent)
        current = parent
    }

    return ancestors
}

fun getSiblings(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): List<NormalizedSnapshotNode> {
    if (node.pid < 0) return emptyList()
    val parent = snapshot.nodeById[node.pid] ?: return emptyList()

    return parent.children
        .mapNotNull { childId ->
            snapshot.nodeById[childId]?.takeIf { candidate -> candidate.id != node.id }
        }
        .sortedBy { it.attr.index }
}

fun containsPoint(
    node: NormalizedSnapshotNode,
    point: NodePoint,
): Boolean =
    node.attr.left <= point.x &&
        point.x <= node.attr.right &&
        node.attr.top <= point.y &&
        point.y <= node.attr.bottom

fun isVisibleNode(node: NormalizedSnapshotNode): Boolean {
    val size = normalizedSize(node)
    return node.attr.visibleToUser && size.width > 0 && size.height > 0
}

private fun findClickableAncestor(
    ancestors: List<NormalizedSnapshotNode>,
): NormalizedSnapshotNode? = ancestors
    .take(4)
    .firstOrNull { node -> node.attr.clickable && isVisibleNode(node) }

private fun findNodesByPoint(
    snapshot: NormalizedSnapshot,
    point: NodePoint,
): List<NormalizedSnapshotNode> {
    var results = snapshot.nodes.filter { node ->
        isVisibleNode(node) && containsPoint(node, point)
    }
    if (results.size <= 1) return results

    val beforeAncestorFilter = results
    results = beforeAncestorFilter.filter { node ->
        beforeAncestorFilter.none { other ->
            isAncestor(snapshot, node, other) && includesRectNode(node, other)
        }
    }
    if (results.size <= 1) return results

    val beforeSiblingFilter = results
    results = beforeSiblingFilter.filter { node ->
        val parent = if (node.pid >= 0) snapshot.nodeById[node.pid] else null
        beforeSiblingFilter.none { other ->
            node.id != other.id &&
                (
                    isAncestor(snapshot, node, other) ||
                        (parent != null && isAncestor(snapshot, parent, other))
                    ) &&
                includesRectNode(node, other) &&
                !equalRectNode(node, other)
        }
    }

    return results.sortedWith(
        compareBy<NormalizedSnapshotNode> { nodeArea(it.attr) }
            .thenByDescending { it.attr.depth },
    )
}

private fun isAncestor(
    snapshot: NormalizedSnapshot,
    parent: NormalizedSnapshotNode?,
    child: NormalizedSnapshotNode,
): Boolean {
    if (parent == null || parent.children.isEmpty()) return false

    var current: NormalizedSnapshotNode? = child
    while (current != null && current.pid >= 0) {
        current = snapshot.nodeById[current.pid]
        if (current?.id == parent.id) return true
    }

    return false
}

private fun includesRectNode(
    outer: NormalizedSnapshotNode,
    inner: NormalizedSnapshotNode,
): Boolean =
    outer.attr.left <= inner.attr.left &&
        outer.attr.top <= inner.attr.top &&
        outer.attr.right >= inner.attr.right &&
        outer.attr.bottom >= inner.attr.bottom

private fun equalRectNode(
    a: NormalizedSnapshotNode,
    b: NormalizedSnapshotNode,
): Boolean =
    a.attr.left == b.attr.left &&
        a.attr.top == b.attr.top &&
        a.attr.right == b.attr.right &&
        a.attr.bottom == b.attr.bottom

private fun findNearbyTextNodes(
    snapshot: NormalizedSnapshot,
    point: NodePoint,
    pickedNodeId: Int,
): List<NormalizedSnapshotNode> = snapshot.nodes
    .filter { node ->
        if (node.id == pickedNodeId || !isVisibleNode(node)) return@filter false
        !node.attr.text.isNullOrEmpty() || !node.attr.desc.isNullOrEmpty()
    }
    .sortedBy { node -> distanceToCenter(node, point) }
    .take(12)

private fun distanceToCenter(
    node: NormalizedSnapshotNode,
    point: NodePoint,
): Double {
    val bounds = normalizedBounds(node)
    val centerX = (bounds.left.toDouble() + bounds.right.toDouble()) / 2.0
    val centerY = (bounds.top.toDouble() + bounds.bottom.toDouble()) / 2.0
    return hypot(centerX - point.x.toDouble(), centerY - point.y.toDouble())
}

private data class Bounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

private fun normalizedBounds(node: NormalizedSnapshotNode): Bounds = Bounds(
    left = minOf(node.attr.left, node.attr.right),
    right = maxOf(node.attr.left, node.attr.right),
    top = minOf(node.attr.top, node.attr.bottom),
    bottom = maxOf(node.attr.top, node.attr.bottom),
)

private data class Size(
    val width: Int,
    val height: Int,
)

private fun normalizedSize(node: NormalizedSnapshotNode): Size {
    val bounds = normalizedBounds(node)
    return Size(
        width = bounds.right - bounds.left,
        height = bounds.bottom - bounds.top,
    )
}

private fun selectionLabel(node: NormalizedSnapshotNode): String {
    firstNonEmpty(node.attr.text, node.attr.desc, node.attr.vid)?.let { return it }

    val id = node.attr.id
    if (!id.isNullOrEmpty()) {
        val idTail = id.substringAfterLast("/")
        if (idTail.isNotEmpty()) return idTail
    }

    val typeNameTail = node.attr.name.substringAfterLast(".")
    if (typeNameTail.isNotEmpty()) return typeNameTail
    return node.attr.name
}

private fun formatNodeBounds(node: NormalizedSnapshotNode): String {
    val bounds = normalizedBounds(node)
    return "${bounds.left},${bounds.top} · ${bounds.right - bounds.left}×${bounds.bottom - bounds.top}"
}

private fun isWholeScreenNode(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean {
    val bounds = normalizedBounds(node)
    val area = (bounds.right - bounds.left).toDouble() * (bounds.bottom - bounds.top).toDouble()
    val screenArea = snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble() * 0.95
    return area >= screenArea
}

private fun hasUsefulSignal(node: NormalizedSnapshotNode): Boolean =
    !node.attr.id.isNullOrEmpty() ||
        !node.attr.vid.isNullOrEmpty() ||
        !node.attr.text.isNullOrEmpty() ||
        !node.attr.desc.isNullOrEmpty() ||
        node.attr.clickable

private fun firstNonEmpty(vararg values: String?): String? =
    values.firstOrNull { !it.isNullOrEmpty() }

private fun firstNonEmptyOrEmpty(vararg values: String?): String =
    firstNonEmpty(*values).orEmpty()
