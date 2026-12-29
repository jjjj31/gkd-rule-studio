package com.gkdrulebuilder.android.domain.ai

import com.gkdrulebuilder.android.domain.core.NodePickResult
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.isDynamicCountdownText
import com.gkdrulebuilder.android.domain.swipe.round6
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.sqrt

const val DEFAULT_FEW_SHOT_RESOURCE = "/gkd/distilledFewShot.json"
const val CLICK_POSITION_FEW_SHOT_KIND = "click_position"

val ANCHOR_WORDS: List<String> = listOf(
    "广告", "跳过", "关闭", "取消", "跳过广告", "跳过此广告", "关闭广告",
    "下次", "暂不", "以后再说", "稍后", "忽略", "残忍拒绝", "不感兴趣",
    "权限", "通知", "定位", "更新", "升级", "公告", "提示", "评分", "评价",
    "推荐", "反馈", "领取", "打开", "下载", "安装",
)

private val SYSTEM_GENERIC_ID_PREFIX = Regex("^android:id/", RegexOption.IGNORE_CASE)
private val BARE_SINGLE_TEXT_OR_DESC_RE = Regex(
    """^\[(?:text|desc)\s*=\s*"[^"]+"\]$""",
)
private val RESOURCE_ID_SELECTOR_RE = Regex(
    """\[(?:vid|id)\s*(?:=|\^=|${'$'}=|\*=)""",
)
private val CONTEXT_RELATION_SELECTOR_RE = Regex(
    """\s(?:>|<|\+|-)\d*|\s(?:<<|>>)\d*""",
)

private val OBFUSCATED_VID_SET = setOf(
    "obfuscated",
    "0_resource_name_obfuscated",
    "arg",
    "pdd",
    "unused_res_a",
)
private val UNUSED_RES_PREFIX_RE = Regex("^unused_res_", RegexOption.IGNORE_CASE)
private val SHORT_VID_RE = Regex("^[a-z0-9]{1,3}$")
private val DIGIT_RE = Regex("\\d")
private val DISTILLED_JSON = Json { ignoreUnknownKeys = true }

private val defaultDistilledLibrary: List<FewShotRecord> by lazy {
    parseDistilledFewShotJson(readResourceText(DEFAULT_FEW_SHOT_RESOURCE))
}

private fun bucket(value: Int?, cuts: List<Pair<Int, String>>): String {
    if (value == null) return "na"
    for ((edge, label) in cuts) {
        if (value <= edge) return label
    }
    return cuts.last().second + "+"
}

fun shortClassName(name: String): String =
    name.substringAfterLast(".").ifEmpty { name }

private fun tokenWeight(token: String): Double = when {
    token.startsWith("anchor:") -> 1.6
    token.startsWith("cls:") -> 1.2
    token.startsWith("vid:") -> 1.2
    token.startsWith("kind:") -> 0.9
    token.startsWith("attr:") -> 0.7
    token.startsWith("op:") -> 0.6
    token.startsWith("txt:") -> 0.5
    token.startsWith("desc:") -> 0.5
    token.startsWith("click:") -> 0.5
    token.startsWith("cc:") -> 0.4
    token.startsWith("depth:") -> 0.3
    else -> 0.2
}

private fun onDeviceTokenWeight(token: String): Double = when {
    token.startsWith("vid:") -> 1.6
    token.startsWith("click:") -> 1.5
    token.startsWith("txt:") -> 1.4
    token.startsWith("anchor:") -> 1.4
    token.startsWith("cls:") -> 1.1
    token.startsWith("ctx:") -> 1.0
    token.startsWith("desc:") -> 0.5
    token.startsWith("cc:") -> 0.4
    token.startsWith("depth:") -> 0.3
    else -> 0.2
}

private fun extractEffectiveResourceId(node: NormalizedSnapshotNode): String? {
    val vid = node.attr.vid?.trim()
    if (!vid.isNullOrEmpty()) return vid
    val id = node.attr.id?.trim()
    if (id.isNullOrEmpty() || SYSTEM_GENERIC_ID_PREFIX.containsMatchIn(id)) return null
    val slashIndex = id.lastIndexOf('/')
    val shortId = if (slashIndex >= 0) {
        id.substring(slashIndex + 1).trim()
    } else {
        id
    }
    return shortId.ifEmpty { null }
}

private fun selectorTieBreakPriority(record: FewShotRecord): Int {
    val selector = record.selector.trim()
    var priority = 0
    if (
        record.selectorShape.hasHierarchy ||
        record.selectorShape.hasSibling ||
        CONTEXT_RELATION_SELECTOR_RE.containsMatchIn(selector)
    ) {
        priority += 3
    }
    if (RESOURCE_ID_SELECTOR_RE.containsMatchIn(selector)) {
        priority += 2
    }
    if (record.selectorShape.hasAt || selector.contains("@")) {
        priority += 1
    }
    if (BARE_SINGLE_TEXT_OR_DESC_RE.matches(selector)) {
        priority -= 2
    }
    return priority
}

private fun compareFewShotHits(a: FewShotHit, b: FewShotHit): Int {
    if (abs(b.score - a.score) > 1e-9) {
        return if (b.score > a.score) 1 else -1
    }
    val priorityDiff =
        selectorTieBreakPriority(b.record) - selectorTieBreakPriority(a.record)
    if (priorityDiff != 0) return priorityDiff
    val lengthDiff = a.record.selector.length - b.record.selector.length
    if (lengthDiff != 0) return lengthDiff
    return a.record.id.compareTo(b.record.id)
}

fun buildFeatureTokens(
    target: FewShotTarget,
    context: FewShotContext,
    selectorShape: FewShotSelectorShape? = null,
): List<String> = buildFeatureTokens(
    FewShotFeatureInput(target, context, selectorShape),
)

fun buildFeatureTokens(input: FewShotFeatureInput): List<String> {
    val target = input.target
    val context = input.context
    val selectorShape = input.selectorShape
    val tokens = LinkedHashSet<String>()
    tokens.add("cls:" + shortClassName(if (target.name.isEmpty()) "View" else target.name))
    tokens.add("vid:" + if (!target.vid.isNullOrEmpty()) "yes" else "no")
    tokens.add("txt:" + if (!target.text.isNullOrEmpty()) "yes" else "no")
    tokens.add("desc:" + if (!target.desc.isNullOrEmpty()) "yes" else "no")
    tokens.add("click:" + if (target.clickable) "yes" else "no")
    tokens.add(
        "cc:" + bucket(
            target.childCount,
            listOf(0 to "0", 1 to "1", 3 to "2-3"),
        ),
    )
    tokens.add(
        "depth:" + bucket(
            target.depth,
            listOf(3 to "d0-3", 5 to "d4-5", 8 to "d6-8"),
        ),
    )
    if (selectorShape != null) {
        tokens.add("kind:" + selectorShape.kind)
        if (selectorShape.hasAt) tokens.add("op:at")
        if (selectorShape.hasUnion) tokens.add("op:union")
        for (attr in selectorShape.attrs) tokens.add("attr:$attr")
    }
    for (anchor in context.anchors) {
        for (word in anchor.anchorWords.orEmpty()) {
            tokens.add("anchor:$word")
        }
    }
    return tokens.sorted()
}

fun featureSimilarity(a: List<String>, b: List<String>): Double {
    val left = HashMap<String, Double>()
    var normA = 0.0
    for (token in a) {
        val weight = tokenWeight(token)
        left[token] = weight
        normA += weight * weight
    }
    var normB = 0.0
    var dot = 0.0
    for (token in b) {
        val weight = tokenWeight(token)
        normB += weight * weight
        val other = left[token]
        if (other != null) dot += other * weight
    }
    if (normA == 0.0 || normB == 0.0) return 0.0
    return dot / sqrt(normA * normB)
}

private fun onDeviceSimilarity(a: List<String>, b: List<String>): Double {
    val left = HashMap<String, Double>()
    var normA = 0.0
    for (token in a) {
        val weight = onDeviceTokenWeight(token)
        left[token] = weight
        normA += weight * weight
    }
    var normB = 0.0
    var dot = 0.0
    for (token in b) {
        val weight = onDeviceTokenWeight(token)
        normB += weight * weight
        val other = left[token]
        if (other != null) dot += other * weight
    }
    if (normA == 0.0 || normB == 0.0) return 0.0
    return dot / sqrt(normA * normB)
}

fun retrieveFewShot(
    library: List<FewShotRecord>,
    query: FewShotQuery,
    k: Int = 3,
): List<FewShotHit> {
    if (k <= 0) return emptyList()
    val hits = library.map { record ->
        FewShotHit(
            record = record,
            score = featureSimilarity(query.features, record.features),
        )
    }.sortedWith(::compareFewShotHits)

    val seen = LinkedHashSet<String>()
    val picked = mutableListOf<FewShotHit>()
    for (hit in hits) {
        if (!seen.add(hit.record.selector)) continue
        picked.add(hit)
        if (picked.size >= k) break
    }
    return picked
}

private fun toBrief(node: NormalizedSnapshotNode): FewShotNodeBrief {
    val anchors = LinkedHashSet<String>()
    val resId = extractEffectiveResourceId(node)
    val text = "${node.attr.text.orEmpty()} ${node.attr.desc.orEmpty()} ${resId.orEmpty()}"
        .lowercase()
    for (word in ANCHOR_WORDS) {
        if (text.contains(word.lowercase())) anchors.add(word)
    }
    return FewShotNodeBrief(
        id = node.id,
        name = node.attr.name,
        vid = resId,
        text = node.attr.text,
        desc = node.attr.desc,
        clickable = node.attr.clickable,
        visible = node.attr.visibleToUser,
        anchorWords = anchors.takeIf { it.isNotEmpty() }?.toList(),
    )
}

fun buildQueryFromSnapshot(
    snapshot: NormalizedSnapshot,
    targetNode: NormalizedSnapshotNode,
    ancestors: List<NormalizedSnapshotNode>,
    siblings: List<NormalizedSnapshotNode>,
): FewShotQuery {
    val target = FewShotTarget(
        id = targetNode.id,
        name = targetNode.attr.name,
        vid = extractEffectiveResourceId(targetNode),
        text = targetNode.attr.text,
        desc = targetNode.attr.desc,
        clickable = targetNode.attr.clickable,
        childCount = targetNode.attr.childCount,
        depth = targetNode.attr.depth,
        bounds = listOf(
            targetNode.attr.left,
            targetNode.attr.top,
            targetNode.attr.right,
            targetNode.attr.bottom,
        ),
    )
    val ancestorBriefs = ancestors.take(4).map(::toBrief)
    val siblingBriefs = siblings
        .filter { it.attr.visibleToUser }
        .take(8)
        .map(::toBrief)

    val scanIds = LinkedHashSet<Int>()
    scanIds.add(targetNode.pid)
    ancestors.getOrNull(1)?.let { scanIds.add(it.id) }

    val anchors = mutableListOf<FewShotNodeBrief>()
    for (node in snapshot.nodes) {
        if (node.id == targetNode.id || node.pid !in scanIds) continue
        if (!node.attr.visibleToUser) continue
        val brief = toBrief(node)
        if (!brief.anchorWords.isNullOrEmpty()) anchors.add(brief)
        if (anchors.size >= 8) break
    }

    val targetPath = buildList {
        addAll(ancestorBriefs.map { shortClassName(it.name) }.reversed())
        add(shortClassName(targetNode.attr.name))
    }.joinToString(" > ")
    val context = FewShotContext(
        ancestors = ancestorBriefs,
        siblings = siblingBriefs,
        anchors = anchors,
        targetPath = targetPath,
    )
    return FewShotQuery(
        target = target,
        context = context,
        features = buildFeatureTokens(target, context),
    )
}

fun buildQueryFromSnapshot(
    snapshot: NormalizedSnapshot,
    pickResult: NodePickResult,
): FewShotQuery = buildQueryFromSnapshot(
    snapshot,
    pickResult.pickedNode,
    pickResult.ancestors,
    pickResult.siblings,
)

fun parseDistilledFewShotJson(jsonText: String): List<FewShotRecord> {
    val root = DISTILLED_JSON.parseToJsonElement(jsonText) as? JsonArray
        ?: error("distilledFewShot.json 顶层必须是数组")
    return root.map { element ->
        val obj = element as? JsonObject
            ?: error("distilledFewShot.json 条目必须是对象")
        val id = obj.requiredString("i")
        val appId = obj.requiredString("a")
        val appName = obj.requiredString("n")
        val kind = obj.requiredString("k")
        val selector = obj.requiredString("s")
        val targetArray = obj["t"] as? JsonArray
            ?: error("distilledFewShot 条目 $id 缺少 t")
        val targetClass = targetArray.getOrNull(0).stringOrNull()
            ?: error("distilledFewShot 条目 $id 缺少目标类名")
        val targetVid = targetArray.getOrNull(1).stringOrNull()
        val targetText = targetArray.getOrNull(2).stringOrNull()
        val targetDesc = targetArray.getOrNull(3).stringOrNull()
        val targetClickable = targetArray.getOrNull(4).intOrNull() == 1
        val targetChildCount = targetArray.getOrNull(5).intOrNull()
        val siblings = (obj["b"] as? JsonArray).orEmpty().mapIndexed { index, siblingEl ->
            val sibling = siblingEl as? JsonArray
                ?: error("distilledFewShot 条目 $id 的 b 项必须是数组")
            val siblingClass = sibling.getOrNull(0).stringOrNull()
                ?: error("distilledFewShot 条目 $id 的兄弟节点缺少类名")
            FewShotNodeBrief(
                id = index + 2,
                name = siblingClass,
                vid = sibling.getOrNull(1).stringOrNull(),
                text = sibling.getOrNull(2).stringOrNull(),
                desc = sibling.getOrNull(3).stringOrNull(),
                clickable = sibling.getOrNull(4).intOrNull() == 1,
                visible = true,
            )
        }
        val features = (obj["f"] as? JsonArray).orEmpty().mapNotNull { it.stringOrNull() }
        val action = obj["act"].stringOrNull()
        val position = (obj["p"] as? JsonObject)?.let(GkdPosition::fromJsonObject)
        FewShotRecord(
            id = id,
            appId = appId,
            appName = appName,
            groupName = null,
            selector = selector,
            selectorShape = FewShotSelectorShape(
                kind = kind,
                hasAt = selector.contains("@"),
                hasUnion = selector.contains("||"),
                hasHierarchy = kind == "hierarchy",
                hasSibling = kind == "sibling",
                attrs = emptyList(),
            ),
            target = FewShotTarget(
                id = 1,
                name = targetClass,
                vid = targetVid,
                text = targetText,
                desc = targetDesc,
                clickable = targetClickable,
                childCount = targetChildCount,
                depth = null,
                bounds = emptyList(),
            ),
            context = FewShotContext(
                ancestors = emptyList(),
                siblings = siblings,
                anchors = emptyList(),
                targetPath = targetClass,
            ),
            features = features,
            action = action,
            position = position,
        )
    }
}

fun loadDistilledFewShotLibrary(
    resourcePath: String = DEFAULT_FEW_SHOT_RESOURCE,
): List<FewShotRecord> = parseDistilledFewShotJson(readResourceText(resourcePath))

private fun readResourceText(resourcePath: String): String {
    val normalizedPath = if (resourcePath.startsWith("/")) resourcePath else "/$resourcePath"
    val stream = FewShotRecord::class.java.getResourceAsStream(normalizedPath)
        ?: FewShotRecord::class.java.classLoader?.getResourceAsStream(
            resourcePath.removePrefix("/"),
        )
        ?: Thread.currentThread().contextClassLoader?.getResourceAsStream(
            resourcePath.removePrefix("/"),
        )
        ?: error("缺少端侧 Few-Shot 语料资源：$resourcePath")
    return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
}

private fun isObfuscatedVidValue(vid: String?): Boolean {
    if (vid.isNullOrEmpty()) return false
    if (vid in OBFUSCATED_VID_SET) return true
    if (UNUSED_RES_PREFIX_RE.containsMatchIn(vid)) return true
    if (SHORT_VID_RE.matches(vid) && DIGIT_RE.containsMatchIn(vid)) return true
    return false
}

fun retrieveOnDeviceFewShot(
    snapshot: NormalizedSnapshot,
    pickResult: NodePickResult?,
    k: Int = 3,
    library: List<FewShotRecord>? = null,
    includePosition: Boolean = false,
): List<FewShotHit> {
    if (pickResult == null || k <= 0) return emptyList()
    val targetNode = pickResult.pickedNode
    val visibleNodes = snapshot.nodes.filter { it.attr.visibleToUser }
    val tokens = LinkedHashSet<String>()
    tokens.add("cls:" + shortClassName(if (targetNode.attr.name.isEmpty()) "View" else targetNode.attr.name))
    tokens.add("desc:" + if (!targetNode.attr.desc.isNullOrEmpty()) "yes" else "no")
    tokens.add(
        "cc:" + bucket(
            targetNode.attr.childCount,
            listOf(0 to "0", 1 to "1", 3 to "2-3"),
        ),
    )
    tokens.add(
        "depth:" + bucket(
            targetNode.attr.depth,
            listOf(3 to "d0-3", 5 to "d4-5", 8 to "d6-8"),
        ),
    )

    val targetResId = extractEffectiveResourceId(targetNode)
    when {
        targetResId == null -> tokens.add("vid:no")
        isObfuscatedVidValue(targetResId) -> tokens.add("vid:obfuscated")
        else -> {
            val vidHits = visibleNodes.count {
                extractEffectiveResourceId(it) == targetResId
            }
            tokens.add(if (vidHits > 1) "vid:multi" else "vid:unique")
        }
    }

    when {
        targetNode.attr.text.isNullOrEmpty() -> tokens.add("txt:no")
        isDynamicCountdownText(targetNode.attr.text) -> tokens.add("txt:countdown")
        else -> {
            val txtHits = visibleNodes.count {
                it.attr.text == targetNode.attr.text
            }
            tokens.add(if (txtHits > 1) "txt:multi" else "txt:unique")
        }
    }

    if (targetNode.attr.clickable) {
        tokens.add("click:self")
        val wrapsTextChild = visibleNodes.any { node ->
            node.pid == targetNode.id &&
                (!node.attr.text.isNullOrEmpty() || !node.attr.desc.isNullOrEmpty()) &&
                !node.attr.clickable
        }
        if (targetNode.attr.text.isNullOrEmpty() && wrapsTextChild) {
            tokens.add("click:wraps_text_child")
        }
    } else {
        val firstClickIdx = pickResult.ancestors.indexOfFirst { it.attr.clickable }
        when {
            firstClickIdx == 0 -> tokens.add("click:parent_direct")
            firstClickIdx > 0 -> tokens.add("click:parent_deep")
            else -> tokens.add("click:none")
        }
    }

    val visibleSiblings = pickResult.siblings.filter { it.attr.visibleToUser }
    if (visibleSiblings.any { !it.attr.text.isNullOrEmpty() || !it.attr.desc.isNullOrEmpty() }) {
        tokens.add("ctx:sib_text")
    }
    if (
        visibleSiblings.any { node ->
            val resId = extractEffectiveResourceId(node)
            !resId.isNullOrEmpty() && !isObfuscatedVidValue(resId)
        }
    ) {
        tokens.add("ctx:sib_vid")
    }
    if (
        pickResult.ancestors.take(4).any { node ->
            val resId = extractEffectiveResourceId(node)
            !resId.isNullOrEmpty() && !isObfuscatedVidValue(resId)
        }
    ) {
        tokens.add("ctx:anc_vid")
    }

    val anchorSourceNodes = buildList {
        add(targetNode)
        addAll(visibleSiblings.take(8))
        addAll(pickResult.nearbyTextNodes.take(8))
        addAll(pickResult.ancestors.take(3))
    }
    for (node in anchorSourceNodes) {
        val resId = extractEffectiveResourceId(node)
        val text = "${node.attr.text.orEmpty()} ${node.attr.desc.orEmpty()} ${resId.orEmpty()}"
            .lowercase()
        for (word in ANCHOR_WORDS) {
            if (text.contains(word.lowercase())) tokens.add("anchor:$word")
        }
    }

    val queryTokens = tokens.sorted()
    val entries = library ?: defaultDistilledLibrary
    val regularScored = mutableListOf<FewShotHit>()
    val positionScored = mutableListOf<FewShotHit>()
    for (record in entries) {
        val isPositionEntry = record.selectorShape.kind == CLICK_POSITION_FEW_SHOT_KIND
        if (isPositionEntry && !includePosition) continue
        if (record.appId == snapshot.appId) continue
        val score = onDeviceSimilarity(queryTokens, record.features)
        val hit = FewShotHit(record = record, score = score)
        if (isPositionEntry) {
            positionScored.add(hit)
        } else {
            regularScored.add(hit)
        }
    }

    val scored = regularScored.sortedWith(::compareFewShotHits)
    if (includePosition) {
        val sortedPosition = positionScored.sortedWith(::compareFewShotHits)
        val picked = mutableListOf<FewShotHit>()
        val seenSelectors = LinkedHashSet<String>()
        for (hit in sortedPosition) {
            if (picked.size >= k) break
            if (hit.record.selector in seenSelectors) continue
            seenSelectors.add(hit.record.selector)
            picked.add(hit)
        }
        if (picked.size < k) {
            for (hit in scored) {
                if (picked.size >= k) break
                if (hit.record.selector in seenSelectors) continue
                seenSelectors.add(hit.record.selector)
                picked.add(hit)
            }
        }
        return picked.map { hit ->
            FewShotHit(record = hit.record, score = round6(hit.score))
        }
    }

    if (scored.isEmpty()) return emptyList()

    val bestScore = scored.first().score
    val picked = mutableListOf<FewShotHit>()
    val seenSelectors = LinkedHashSet<String>()
    val usedKinds = LinkedHashSet<String>()

    for (hit in scored) {
        if (picked.size >= k) break
        if (hit.record.selector in seenSelectors) continue
        val kind = hit.record.selectorShape.kind
        if (kind in usedKinds) continue
        if (picked.isNotEmpty() && hit.score < bestScore * 0.72) continue
        seenSelectors.add(hit.record.selector)
        usedKinds.add(kind)
        picked.add(hit)
    }

    for (hit in scored) {
        if (picked.size >= k) break
        if (hit.record.selector in seenSelectors) continue
        seenSelectors.add(hit.record.selector)
        picked.add(hit)
    }

    return picked.map { hit ->
        FewShotHit(record = hit.record, score = round6(hit.score))
    }
}

private fun JsonObject.requiredString(key: String): String =
    this[key].stringOrNull() ?: error("distilledFewShot 条目缺少 $key")

private fun JsonElement?.stringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content
}

private fun JsonElement?.intOrNull(): Int? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.content.toIntOrNull()
}
