package com.gkdrulebuilder.android.domain.core

import li.gkd.selector.MatchOptions
import li.gkd.selector.NodeAdapter
import li.gkd.selector.Selector
import li.gkd.selector.SelectorCompileResult
import li.gkd.selector.SelectorTypeResult
import li.gkd.selector.createDefaultSelectorTypeModel

private val defaultSelectorTypeModel by lazy {
    createDefaultSelectorTypeModel(true)
}

fun validateGkdSelectorSyntax(expression: String): String? =
    try {
        compileValidSelector(expression)
        null
    } catch (cause: Exception) {
        cause.message ?: cause.toString()
    }

fun canSelectorFastQuery(selectorSource: String): Boolean {
    if (selectorSource.trim().isEmpty()) return false
    return try {
        val selector = compileValidSelector(selectorSource)
        selector.fastQueryList.isNotEmpty()
    } catch (_: Exception) {
        false
    }
}

fun matchGkdSelectorString(
    snapshot: NormalizedSnapshot,
    expr: String,
): MatchResult {
    return try {
        val selector = compileValidSelector(expr)
        val canFastQuery = selector.fastQueryList.isNotEmpty()
        val root = snapshot.nodes.firstOrNull { it.pid < 0 } ?: snapshot.nodes.firstOrNull()
        if (root == null) {
            return MatchResult(
                clickIds = emptyList(),
                supportIds = emptyList(),
                unparsed = true,
                unparsedReason = "empty-snapshot",
                canFastQuery = canFastQuery,
            )
        }

        val results = SnapshotNodeAdapter(snapshot).querySelectorAllWithTrace(
            root,
            selector,
            MatchOptions(false),
        )
        val clickIds = linkedSetOf<Int>()
        val supportIds = linkedSetOf<Int>()
        for (result in results) {
            clickIds.add(result.target.id)
            for (unit in result.units) {
                supportIds.add(unit.queryNode.id)
                supportIds.add(unit.target.id)
                for (step in unit.steps) {
                    supportIds.add(step.source.id)
                    supportIds.add(step.target.id)
                }
            }
        }
        supportIds.removeAll(clickIds)

        MatchResult(
            clickIds = clickIds.sorted(),
            supportIds = supportIds.sorted(),
            unparsed = false,
            unparsedReason = null,
            canFastQuery = canFastQuery,
        )
    } catch (error: Exception) {
        MatchResult(
            clickIds = emptyList(),
            supportIds = emptyList(),
            unparsed = true,
            unparsedReason = error.message ?: error.toString(),
            canFastQuery = false,
        )
    }
}

private fun compileValidSelector(source: String): Selector {
    val selector = when (val compiled = Selector.compile(source)) {
        is SelectorCompileResult.Success -> compiled.value
        is SelectorCompileResult.Failure -> throw compiled.error
    }
    when (val typed = selector.validateType(defaultSelectorTypeModel)) {
        is SelectorTypeResult.Success -> Unit
        is SelectorTypeResult.Failure -> throw typed.error
    }
    return selector
}

private class SnapshotNodeAdapter(
    private val snapshot: NormalizedSnapshot,
) : NodeAdapter<NormalizedSnapshotNode>() {
    override fun getAttr(target: Any, name: String): Any? {
        val node = target as? NormalizedSnapshotNode ?: return null
        return when (name) {
            "_id" -> node.id
            "_pid" -> node.pid
            "parent" -> getParent(node)
            "id" -> node.attr.id
            "vid" -> node.attr.vid
            "name" -> node.attr.name
            "text" -> node.attr.text
            "desc" -> node.attr.desc
            "clickable" -> node.attr.clickable
            "focusable" -> node.attr.focusable
            "checkable" -> node.attr.checkable
            "checked" -> node.attr.checked
            "editable" -> node.attr.editable
            "longClickable" -> node.attr.longClickable
            "visibleToUser" -> node.attr.visibleToUser
            "left" -> node.attr.left
            "top" -> node.attr.top
            "right" -> node.attr.right
            "bottom" -> node.attr.bottom
            "width" -> node.attr.width
            "height" -> node.attr.height
            "childCount" -> node.attr.childCount
            "index" -> node.attr.index
            "depth" -> node.attr.depth
            else -> null
        }
    }

    override fun getInvoke(target: Any, name: String, args: List<Any>): Any? {
        if (name != "getChild") return null
        val node = target as? NormalizedSnapshotNode ?: return null
        val rawIndex = args.firstOrNull() as? Int ?: return null
        val resolvedIndex = if (rawIndex < 0) node.children.size + rawIndex else rawIndex
        if (resolvedIndex < 0 || resolvedIndex >= node.children.size) {
            return null
        }
        return getChild(node, resolvedIndex)
    }

    override fun getName(node: NormalizedSnapshotNode): String? = node.attr.name

    override fun getChildCount(node: NormalizedSnapshotNode): Int = node.children.size

    override fun getChild(
        node: NormalizedSnapshotNode,
        index: Int,
    ): NormalizedSnapshotNode? {
        val resolvedIndex = if (index < 0) node.children.size + index else index
        if (resolvedIndex < 0 || resolvedIndex >= node.children.size) {
            return null
        }
        val childId = node.children[resolvedIndex]
        return snapshot.nodeById[childId]
    }

    override fun getParent(node: NormalizedSnapshotNode): NormalizedSnapshotNode? =
        snapshot.nodeById[node.pid]

    override fun getNodeKey(node: NormalizedSnapshotNode): Any = node.id
}
