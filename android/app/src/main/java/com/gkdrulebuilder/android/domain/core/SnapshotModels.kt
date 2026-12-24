package com.gkdrulebuilder.android.domain.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
data class SnapshotAppInfo(
    val id: String,
    val name: String? = null,
    val versionCode: Int? = null,
    val versionName: String? = null,
    val isSystem: Boolean? = null,
)

@Serializable
data class SnapshotDeviceInfo(
    val device: String? = null,
    val model: String? = null,
    val manufacturer: String? = null,
    val brand: String? = null,
    val sdkInt: Int? = null,
    val release: String? = null,
)

@Serializable
data class SnapshotNodeAttr(
    val name: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val width: Int,
    val height: Int,
    val childCount: Int,
    val index: Int,
    val depth: Int,
    val id: String? = null,
    val vid: String? = null,
    val text: String? = null,
    val desc: String? = null,
    val clickable: Boolean = false,
    val focusable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val editable: Boolean = false,
    val longClickable: Boolean = false,
    val visibleToUser: Boolean = false,
)

@Serializable
data class SnapshotNode(
    val id: Int,
    val pid: Int,
    val attr: SnapshotNodeAttr,
    val idQf: Boolean? = null,
    val textQf: Boolean? = null,
)

@Serializable
data class NormalizedSnapshotNode(
    val id: Int,
    val pid: Int,
    val attr: SnapshotNodeAttr,
    val idQf: Boolean? = null,
    val textQf: Boolean? = null,
    val children: List<Int> = emptyList(),
)

@Serializable
data class RawGkdSnapshot(
    val id: Long,
    val appId: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val isLandscape: Boolean,
    val nodes: List<SnapshotNode>,
    val activityId: String? = null,
    val appInfo: SnapshotAppInfo? = null,
    val device: SnapshotDeviceInfo? = null,
    val gkdAppInfo: SnapshotAppInfo? = null,
)

@Serializable
data class NormalizedSnapshot(
    val id: Long,
    val appId: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val isLandscape: Boolean,
    val nodes: List<NormalizedSnapshotNode>,
    val sourceName: String,
    val activityId: String? = null,
    val appInfo: SnapshotAppInfo? = null,
    val device: SnapshotDeviceInfo? = null,
    val gkdAppInfo: SnapshotAppInfo? = null,
    @Transient val nodeById: Map<Int, NormalizedSnapshotNode> = emptyMap(),
)

@Serializable
data class NodePoint(
    val x: Int,
    val y: Int,
)

@Serializable
data class NodePickResult(
    val point: NodePoint,
    val pickedNode: NormalizedSnapshotNode,
    val containingNodes: List<NormalizedSnapshotNode>,
    val ancestors: List<NormalizedSnapshotNode>,
    val siblings: List<NormalizedSnapshotNode>,
    val clickableAncestor: NormalizedSnapshotNode?,
    val nearbyTextNodes: List<NormalizedSnapshotNode>,
)

@Serializable
enum class SelectionRole {
    @SerialName("picked")
    PICKED,

    @SerialName("clickable-ancestor")
    CLICKABLE_ANCESTOR,

    @SerialName("overlap")
    OVERLAP,
}

@Serializable
data class SelectionOption(
    val node: NormalizedSnapshotNode,
    val label: String,
    val typeLabel: String,
    val role: SelectionRole,
    val clickable: Boolean,
    val boundsLabel: String,
)

@Serializable
data class MatchResult(
    val clickIds: List<Int>,
    val supportIds: List<Int>,
    val unparsed: Boolean,
    val unparsedReason: String? = null,
    val canFastQuery: Boolean = false,
)
