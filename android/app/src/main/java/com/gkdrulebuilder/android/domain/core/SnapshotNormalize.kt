package com.gkdrulebuilder.android.domain.core

fun normalizeSnapshot(
    raw: RawGkdSnapshot,
    sourceName: String,
): NormalizedSnapshot {
    val normalizedNodes = raw.nodes.map(::normalizeNode)
    val childrenById = LinkedHashMap<Int, MutableList<Int>>()
    for (node in normalizedNodes) {
        childrenById[node.id] = mutableListOf()
    }

    for (node in normalizedNodes) {
        if (node.pid >= 0) {
            childrenById[node.pid]?.add(node.id)
        }
    }

    val nodes = normalizedNodes.map { node ->
        node.copy(children = childrenById[node.id].orEmpty().toList())
    }
    val nodeById = nodes.associateBy { it.id }

    return NormalizedSnapshot(
        id = raw.id,
        appId = raw.appId,
        activityId = raw.activityId,
        screenWidth = raw.screenWidth,
        screenHeight = raw.screenHeight,
        isLandscape = raw.isLandscape,
        appInfo = raw.appInfo,
        device = raw.device,
        gkdAppInfo = raw.gkdAppInfo,
        nodes = nodes,
        nodeById = nodeById,
        sourceName = sourceName,
    )
}

private fun normalizeNode(node: SnapshotNode): NormalizedSnapshotNode {
    val attr = node.attr
    return NormalizedSnapshotNode(
        id = node.id,
        pid = node.pid,
        idQf = node.idQf,
        textQf = node.textQf,
        attr = attr.copy(
            id = attr.id,
            vid = attr.vid,
            text = attr.text,
            desc = attr.desc,
            clickable = attr.clickable,
            focusable = attr.focusable,
            checkable = attr.checkable,
            checked = attr.checked,
            editable = attr.editable,
            longClickable = attr.longClickable,
            visibleToUser = attr.visibleToUser,
        ),
        children = emptyList(),
    )
}
