package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.buildVisualTargetIds
import com.gkdrulebuilder.android.domain.core.canSelectorFastQuery
import com.gkdrulebuilder.android.domain.core.isClickWithinVisualTarget
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.ceil

private data class CandidateSeed(
    val strategyName: MvpStrategyName,
    val title: String,
    val baseScore: Int,
    val plan: SelectorPlan,
    val groupName: String,
    val debugReasons: List<String>,
)

private data class TextualAttr(
    val key: SelectorAttr,
    val value: String,
)

private data class TextPrefix(
    val op: SelectorOperator,
    val value: String,
)

private data class StableRes(
    val attr: SelectorAttr,
    val value: String,
)

private enum class NarrowStrength {
    TEXT,
    RESOURCE,
    STRUCTURE,
}

private data class NarrowTarget(
    val selector: SimpleSelector,
    val label: String,
)

private data class NarrowContext(
    val selector: SimpleSelector,
    val strength: NarrowStrength,
)

private const val OFF_TARGET_RANK_PENALTY = 25
private const val NARROWING_MAX_TARGET_SELECTORS = 4
private const val NARROWING_MAX_CONTEXTS = 6

private val ANCHOR_LOCKED_SKIPPED_STRATEGIES = setOf(
    MvpStrategyName.CLICKABLE_ANCESTOR_FALLBACK,
    MvpStrategyName.CLICK_PARENT_DIRECT_CHILD_TEXT,
    MvpStrategyName.CLICK_PARENT_BY_CHILD_ID_VID,
    MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK,
)

private val STABLE_ACTION_RESOURCE_PATTERN =
    Regex("""(^|[_\-.])(skip|close|cancel)([_\-.]|$)""")
private val WORD_AD_PATTERN = Regex("""\bad\b""")
private val KEEP_DIGIT_PATTERN = Regex("""\d""")
private val SKIP_LEADING_PATTERN = Regex("""^skip\b""", RegexOption.IGNORE_CASE)
private val SKIP_TRAILING_PATTERN = Regex("""\bskip$""", RegexOption.IGNORE_CASE)
private val PURE_DIGIT_PATTERN = Regex("""^\d+$""")
private val OBFUSCATED_SHORT_MIXED_PATTERN = Regex("""^[a-z0-9]{2,3}$""")
private val OBFUSCATED_CONSONANTS_PATTERN = Regex("""^[bcdfghjklmnpqrstvwxz]{3}$""")
private val VERSION_SHORT_PATTERN = Regex("""^v\d+$""")
private val MACHINE_ASSET_EXT_PATTERN = Regex(
    """^(?:webp|png|jpe?g|gif|svg|avif|bmp|mp4|json)$""",
    RegexOption.IGNORE_CASE,
)
private val MACHINE_ASSET_URL_PATTERN = Regex("""^https?://""", RegexOption.IGNORE_CASE)
private val MACHINE_ASSET_CDN_PATTERN = Regex("""^O1CN01[0-9A-Za-z_!-]{8,}""")
private val MACHINE_ASSET_FILE_PATTERN = Regex(
    """\.(?:png|jpe?g|webp|gif|svg)(?:_\d+x\d+[^\s]*)?_?$""",
    RegexOption.IGNORE_CASE,
)
private val DYNAMIC_NUMERIC_PREFIX_PAREN = Regex(
    """^([\u4e00-\u9fa5A-Za-z]{2,10})[（(]\s*\d+(?:\.\d+)?\s*[A-Za-z%MBKGT天秒次个件条张]*\s*[）)]$""",
)
private val DYNAMIC_NUMERIC_PREFIX_SUFFIX = Regex(
    """^([\u4e00-\u9fa5]{3,10}?)\s*\d+(?:\.\d+)?\s*(?:天|秒|次|个|件|条|%|MB|KB|GB|M|K)$""",
    RegexOption.IGNORE_CASE,
)
private val CLOSE_WORD_PATTERN = Regex("""^close\b""", RegexOption.IGNORE_CASE)

private val KNOWN_SHORT_SEMANTIC_IDS = setOf(
    "ad", "ok", "no", "tv", "iv", "bt", "bg", "up", "go", "id",
    "btn", "txt", "img", "icn", "lbl", "msg", "nav", "tab", "bar",
    "dlg", "hdr", "ftr", "cnt", "lyt", "box", "row", "col", "src",
    "url", "tag", "num", "max", "min", "top", "btm", "lft", "rgt",
    "sdk", "app", "web", "vip", "pay", "buy", "cls", "del", "add",
    "sub", "opt", "cfg", "tip", "adv", "end", "new", "hot", "pop",
)

private val HIGH_COLLISION_GENERIC_RESOURCES = setOf(
    "title", "tvtitle", "tv_title", "alerttitle", "dialog_title",
    "desc", "tvdesc", "tv_desc", "content", "tvcontent", "tv_content",
    "name", "tvname", "tv_name", "text", "tvtext", "tv_text",
    "button1", "button2", "text1", "text2",
)

fun generateSelectorCandidates(context: GenerationContext): List<SelectorCandidate> {
    val isSwipeMode = context.ruleSettings.action == "swipe"
    val isPositionMode = isClickPositionEnabled(context.ruleSettings)
    val isAnchorLocked = isSwipeMode || isPositionMode
    val rawSeeds = buildList {
        addAll(stableResourceSemantic(context))
        addAll(exactVid(context))
        addAll(exactId(context))
        addAll(exactDesc(context))
        addAll(typePlusExactAttr(context))
        addAll(exactTextWithContext(context))
        addAll(textSkipGuarded(context))
        addAll(clickParentDirectChildText(context))
        addAll(clickParentByChildIdVid(context))
        addAll(simpleSiblingCancelVsCTA(context))
        addAll(simpleContextRelation(context))
        addAll(ambiguousTargetNarrowing(context))
        addAll(structuralTargetFallback(context))
        addAll(adContainerSkipFallback(context))
        addAll(clickableAncestorFallback(context))
        addAll(visibleNodeFallback(context))
        addAll(negativeActionVariantUnion(context))
    }
    val seeds = rawSeeds
        .filter { !isAnchorLocked || it.strategyName !in ANCHOR_LOCKED_SKIPPED_STRATEGIES }
        .map { seed ->
            if (isAnchorLocked) {
                seed.copy(plan = ensureAnchorVisibleToUser(seed.plan))
            } else {
                seed
            }
        }

    val visualTargetIds = buildVisualTargetIds(
        snapshot = context.snapshot,
        pickedNode = context.pickedNode,
        clickableAncestor = if (isPositionMode) null else context.clickableAncestor,
    )
    val candidates = seeds
        .mapIndexed { index, seed ->
            buildCandidate(
                context = context,
                seed = seed,
                index = index,
                visualTargetIds = visualTargetIds,
            )
        }
        .filter { candidate ->
            candidate.strategyName != MvpStrategyName.AMBIGUOUS_TARGET_NARROWING ||
                (
                    candidate.validation.hitCount == 1 &&
                        candidate.validation.clickNodes.firstOrNull()?.id == context.pickedNode.id
                    )
        }
    return dedupeCandidates(candidates).sortedWith(
        Comparator { a, b ->
            val bEffective = effectiveCandidateScore(b)
            val aEffective = effectiveCandidateScore(a)
            if (bEffective != aEffective) return@Comparator bEffective - aEffective
            if (b.risk.finalScore != a.risk.finalScore) {
                return@Comparator b.risk.finalScore - a.risk.finalScore
            }
            b.baseScore - a.baseScore
        },
    )
}

private fun exactVid(context: GenerationContext): List<CandidateSeed> {
    val node = context.pickedNode
    val vid = node.attr.vid
    if (vid.isNullOrEmpty()) return emptyList()
    val seeds = mutableListOf<CandidateSeed>()
    if (node.attr.visibleToUser) {
        seeds.add(
            singleSeed(
                MvpStrategyName.EXACT_VID,
                "精确 vid（可见）",
                96,
                SimpleSelector(
                    conditions = listOf(
                        SelectorCondition(SelectorAttr.VID, SelectorOperator.EQ, vid),
                        SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                    ),
                ),
                listOf("点击可见节点 vid=$vid"),
            ),
        )
        val stableText = semanticNodeText(node)
        if (
            !stableText.isNullOrEmpty() &&
            !isDynamicCountdownText(stableText) &&
            !hasDynamicNumericPart(stableText) &&
            isHighCollisionGenericResource(vid)
        ) {
            seeds.add(
                singleSeed(
                    MvpStrategyName.EXACT_VID,
                    "精确 vid + 文本守卫",
                    97,
                    SimpleSelector(
                        conditions = listOf(
                            SelectorCondition(SelectorAttr.VID, SelectorOperator.EQ, vid),
                            SelectorCondition(
                                if (!node.attr.text.isNullOrEmpty()) {
                                    SelectorAttr.TEXT
                                } else {
                                    SelectorAttr.DESC
                                },
                                SelectorOperator.EQ,
                                stableText,
                            ),
                            SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                        ),
                    ),
                    listOf("点击泛化 vid=$vid 且匹配文本 $stableText"),
                ),
            )
        }
    }
    seeds.add(
        singleSeed(
            MvpStrategyName.EXACT_VID,
            "精确 vid",
            95,
            exactSelector(SelectorAttr.VID, vid),
            listOf("点击节点 vid=$vid"),
        ),
    )
    return seeds
}

private fun exactId(context: GenerationContext): List<CandidateSeed> {
    val id = context.pickedNode.attr.id
    if (id.isNullOrEmpty()) return emptyList()
    val seeds = mutableListOf<CandidateSeed>()
    if (context.pickedNode.attr.visibleToUser) {
        seeds.add(
            singleSeed(
                MvpStrategyName.EXACT_ID,
                "精确 id（可见）",
                94,
                SimpleSelector(
                    conditions = listOf(
                        SelectorCondition(SelectorAttr.ID, SelectorOperator.EQ, id),
                        SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                    ),
                ),
                listOf("点击可见节点 id=$id"),
            ),
        )
    }
    seeds.add(
        singleSeed(
            MvpStrategyName.EXACT_ID,
            "精确 id",
            93,
            exactSelector(SelectorAttr.ID, id),
            listOf("点击节点 id=$id"),
        ),
    )
    return seeds
}

private fun exactDesc(context: GenerationContext): List<CandidateSeed> {
    val desc = context.pickedNode.attr.desc
    if (desc.isNullOrEmpty() || isMachineAssetText(desc)) return emptyList()
    return listOf(
        singleSeed(
            MvpStrategyName.EXACT_DESC,
            "精确 desc",
            82,
            exactSelector(SelectorAttr.DESC, desc),
            listOf("点击节点 desc=$desc"),
        ),
    )
}

private fun typePlusExactAttr(context: GenerationContext): List<CandidateSeed> {
    val node = context.pickedNode
    val typeName = shortTypeName(node)
    val attr = preferredTextualAttr(node) ?: return emptyList()
    if (attr.key == SelectorAttr.TEXT && isDynamicCountdownText(attr.value)) return emptyList()

    val seeds = mutableListOf<CandidateSeed>()
    val dynamicPrefix = if (attr.key == SelectorAttr.TEXT) {
        extractDynamicNumericPrefix(attr.value)
    } else {
        null
    }
    if (dynamicPrefix != null && node.attr.visibleToUser) {
        seeds.add(
            singleSeed(
                MvpStrategyName.TYPE_PLUS_EXACT_ATTR,
                "类型 + 稳定文本前缀",
                86,
                SimpleSelector(
                    typeName = typeName,
                    conditions = listOf(
                        SelectorCondition(SelectorAttr.TEXT, SelectorOperator.STARTS_WITH, dynamicPrefix),
                        SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                    ),
                ),
                listOf("文本含动态数值，使用前缀 $dynamicPrefix 提升跨版本稳定性"),
            ),
        )
    }

    val template = analyzeTextTemplate(attr.value)
    if (template.hasVariable && (template.prefix != null || template.suffix != null)) {
        val stableRes = when {
            !node.attr.vid.isNullOrEmpty() &&
                !isObfuscatedResourceId(node.attr.vid) &&
                !isHighCollisionGenericResource(node.attr.vid) ->
                StableRes(SelectorAttr.VID, node.attr.vid!!)

            !node.attr.id.isNullOrEmpty() &&
                !isObfuscatedResourceId(node.attr.id) &&
                !isHighCollisionGenericResource(node.attr.id) ->
                StableRes(SelectorAttr.ID, node.attr.id!!)

            else -> null
        }
        val baseResConditions = if (stableRes != null) {
            listOf(
                SelectorCondition(
                    stableRes.attr,
                    SelectorOperator.EQ,
                    stableRes.value,
                ),
            )
        } else {
            emptyList()
        }
        val visConditions = if (node.attr.visibleToUser) {
            listOf(
                SelectorCondition(
                    SelectorAttr.VISIBLE_TO_USER,
                    SelectorOperator.EQ,
                    true,
                ),
            )
        } else {
            emptyList()
        }

        if (template.prefix != null && template.suffix != null) {
            if (stableRes != null) {
                seeds.add(
                    singleSeed(
                        MvpStrategyName.TYPE_PLUS_EXACT_ATTR,
                        "稳定 ${stableRes.attr.wire} + 文本前后缀",
                        91,
                        SimpleSelector(
                            typeName = typeName,
                            conditions = baseResConditions + listOf(
                                SelectorCondition(attr.key, SelectorOperator.STARTS_WITH, template.prefix),
                                SelectorCondition(attr.key, SelectorOperator.ENDS_WITH, template.suffix),
                            ) + visConditions,
                        ),
                        listOf(
                            "文本含中间变量，结合稳定 ${stableRes.attr.wire}=${stableRes.value} 与前缀「${template.prefix}」+ 后缀「${template.suffix}」（支持 fastQuery）",
                        ),
                    ),
                )
            }
            seeds.add(
                singleSeed(
                    MvpStrategyName.TYPE_PLUS_EXACT_ATTR,
                    "类型 + 文本前后缀",
                    88,
                    SimpleSelector(
                        typeName = typeName,
                        conditions = listOf(
                            SelectorCondition(attr.key, SelectorOperator.STARTS_WITH, template.prefix),
                            SelectorCondition(attr.key, SelectorOperator.ENDS_WITH, template.suffix),
                        ) + visConditions,
                    ),
                    listOf(
                        "文本含中间变量，使用前缀「${template.prefix}」+ 后缀「${template.suffix}」（支持 fastQuery）",
                    ),
                ),
            )
        }

        if (template.prefix != null && template.prefix != dynamicPrefix) {
            if (stableRes != null) {
                seeds.add(
                    singleSeed(
                        MvpStrategyName.TYPE_PLUS_EXACT_ATTR,
                        "稳定 ${stableRes.attr.wire} + 文本前缀",
                        90,
                        SimpleSelector(
                            typeName = typeName,
                            conditions = baseResConditions + listOf(
                                SelectorCondition(attr.key, SelectorOperator.STARTS_WITH, template.prefix),
                            ) + visConditions,
                        ),
                        listOf(
                            "文本含动态变量，使用稳定 ${stableRes.attr.wire}=${stableRes.value} + 前缀「${template.prefix}」（支持 fastQuery）",
                        ),
                    ),
                )
            }
            seeds.add(
                singleSeed(
                    MvpStrategyName.TYPE_PLUS_EXACT_ATTR,
                    "类型 + 文本前缀",
                    86,
                    SimpleSelector(
                        typeName = typeName,
                        conditions = listOf(
                            SelectorCondition(attr.key, SelectorOperator.STARTS_WITH, template.prefix),
                        ) + visConditions,
                    ),
                    listOf("文本含动态变量，使用前缀「${template.prefix}」（支持 fastQuery）"),
                ),
            )
        }

        if (template.suffix != null && template.prefix == null) {
            seeds.add(
                singleSeed(
                    MvpStrategyName.TYPE_PLUS_EXACT_ATTR,
                    if (stableRes != null) {
                        "稳定 ${stableRes.attr.wire} + 文本后缀"
                    } else {
                        "类型 + 文本后缀"
                    },
                    if (stableRes != null) 89 else 84,
                    SimpleSelector(
                        typeName = typeName,
                        conditions = baseResConditions + listOf(
                            SelectorCondition(attr.key, SelectorOperator.ENDS_WITH, template.suffix),
                        ) + visConditions,
                    ),
                    listOf("文本开头含动态变量，使用后缀「${template.suffix}」"),
                ),
            )
        }

        if (template.regex != null) {
            seeds.add(
                singleSeed(
                    MvpStrategyName.TYPE_PLUS_EXACT_ATTR,
                    if (stableRes != null) {
                        "稳定 ${stableRes.attr.wire} + 变量正则"
                    } else {
                        "类型 + 变量正则（兜底）"
                    },
                    if (stableRes != null) 85 else 79,
                    SimpleSelector(
                        typeName = typeName,
                        conditions = baseResConditions + listOf(
                            SelectorCondition(attr.key, SelectorOperator.MATCHES, template.regex),
                        ) + visConditions,
                    ),
                    listOf(
                        if (stableRes != null) {
                            "文本含动态变量，用稳定 ${stableRes.attr.wire} + 正则兜底（保留 fastQuery）"
                        } else {
                            "纯正则兜底匹配动态变量（不支持 fastQuery，建议优先选用前缀/后缀或稳定 vid/id）"
                        },
                    ),
                ),
            )
        }
    }

    if (typeName != null && node.attr.visibleToUser) {
        seeds.add(
            singleSeed(
                MvpStrategyName.TYPE_PLUS_EXACT_ATTR,
                "类型 + 精确属性（可见）",
                85,
                SimpleSelector(
                    typeName = typeName,
                    conditions = listOf(
                        SelectorCondition(attr.key, SelectorOperator.EQ, attr.value),
                        SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                    ),
                ),
                listOf("使用 $typeName + visibleToUser 限制 ${attr.key.wire}"),
            ),
        )
    }

    if (typeName != null) {
        seeds.add(
            singleSeed(
                MvpStrategyName.TYPE_PLUS_EXACT_ATTR,
                "类型 + 精确属性",
                84,
                exactSelector(attr.key, attr.value, typeName),
                listOf("使用 $typeName 限制裸 ${attr.key.wire}"),
            ),
        )
    }
    return seeds
}

private fun exactTextWithContext(context: GenerationContext): List<CandidateSeed> {
    val attr = preferredTextualAttr(context.pickedNode) ?: return emptyList()
    if (!isGenericText(attr.value)) return emptyList()
    if (attr.key == SelectorAttr.TEXT && isDynamicCountdownText(attr.value)) return emptyList()
    val contextNode = findContextTextNode(context) ?: return emptyList()
    val contextSelector = selectorForTextNode(contextNode)
    val targetSelector = exactSelector(
        attr.key,
        attr.value,
        shortTypeName(context.pickedNode),
    )
    return listOf(
        CandidateSeed(
            strategyName = MvpStrategyName.EXACT_TEXT_WITH_CONTEXT,
            title = "上下文 + 精确文本",
            baseScore = 80,
            plan = SelectorPlan.MatchesChain(
                context = contextSelector,
                target = targetSelector,
            ),
            groupName = groupNameForContext(contextNode, "功能类-自动生成"),
            debugReasons = listOf("${attr.value} 是泛化短词，补充上下文 ${nodeText(contextNode)}"),
        ),
    )
}

private fun textSkipGuarded(context: GenerationContext): List<CandidateSeed> {
    val node = context.pickedNode
    val text = node.attr.text ?: node.attr.desc
    if (text.isNullOrEmpty() || !isSkipLikeText(text)) return emptyList()
    return listOf(
        singleSeed(
            MvpStrategyName.TEXT_SKIP_GUARDED,
            "归一化跳过文本",
            78,
            skipTextSelector(null, text),
            listOf("包含跳过语义，并归一化倒计时文本"),
        ),
    )
}

private fun stableResourceSemantic(context: GenerationContext): List<CandidateSeed> {
    val seeds = mutableListOf<CandidateSeed>()
    for (node in context.snapshot.nodes) {
        if (!node.attr.visibleToUser) continue
        if (!hasStableActionResource(node)) continue
        if (isDangerousActionNode(node)) continue
        if (isGenericSkipContainer(node) && hasPreferredSkipControlDescendant(context, node)) {
            continue
        }
        if (!node.attr.clickable && hasClickableActionResourceAncestor(context, node)) {
            continue
        }
        val selector = stableResourceSelector(node) ?: continue
        val actionResourceScore = stableActionResourceScore(node)
        seeds.add(
            CandidateSeed(
                strategyName = MvpStrategyName.STABLE_RESOURCE_SEMANTIC,
                title = "稳定资源 ID + 动作语义",
                baseScore = actionResourceScore,
                plan = SelectorPlan.Simple(selector),
                groupName = if (resourceText(node).contains("跳过")) "开屏广告" else "功能类-自动生成",
                debugReasons = listOf(
                    "发现稳定动作资源 ${node.attr.id ?: node.attr.vid}",
                    "动作语义 ${resourceText(node).ifEmpty { "来自资源名" }}",
                ),
            ),
        )
    }
    return seeds
}

private fun adContainerSkipFallback(context: GenerationContext): List<CandidateSeed> {
    val seeds = mutableListOf<CandidateSeed>()
    val skipNodes = context.snapshot.nodes.filter { node ->
        val text = node.attr.text ?: node.attr.desc ?: ""
        node.attr.visibleToUser && isSkipLikeText(text) && !isDangerousActionNode(node)
    }

    for (container in context.snapshot.nodes.filter(::isAdContainerNode)) {
        val ancestor = stableContainerSelector(container) ?: continue
        val descendant = skipNodes.firstOrNull { isDescendantOf(context, it, container) } ?: continue
        val rawText = descendant.attr.text ?: descendant.attr.desc
        seeds.add(
            CandidateSeed(
                strategyName = MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK,
                title = "点击 WebView 广告右上角跳过",
                baseScore = 88,
                plan = SelectorPlan.AncestorDescendant(
                    ancestor = ancestor,
                    descendant = skipTextSelector(shortTypeName(descendant), rawText),
                ),
                groupName = "开屏广告",
                debugReasons = listOf(
                    "跳过节点位于广告容器 ${container.attr.id ?: container.attr.vid ?: container.attr.name} 内",
                ),
            ),
        )
    }
    return seeds
}

private fun clickParentDirectChildText(context: GenerationContext): List<CandidateSeed> {
    val text = context.pickedNode.attr.text
    val parent = context.clickableAncestor
    if (text.isNullOrEmpty() || parent == null || context.pickedNode.attr.clickable) return emptyList()
    val child = if (isDynamicCountdownText(text)) {
        skipTextSelector(shortTypeName(context.pickedNode), text)
    } else {
        exactSelector(SelectorAttr.TEXT, text, shortTypeName(context.pickedNode))
    }
    return listOf(
        CandidateSeed(
            strategyName = MvpStrategyName.CLICK_PARENT_DIRECT_CHILD_TEXT,
            title = "点击父节点 + 子文本",
            baseScore = 76,
            plan = SelectorPlan.ParentChild(
                parent = clickableSelector(),
                child = child,
                clickTarget = "parent",
            ),
            groupName = "功能类-自动生成",
            debugReasons = listOf("子文本不可点击，最近 clickable 祖先可作为点击目标"),
        ),
    )
}

private fun clickParentByChildIdVid(context: GenerationContext): List<CandidateSeed> {
    val parent = context.clickableAncestor
    if (parent == null || context.pickedNode.attr.clickable) return emptyList()
    val childSelector = childStableSelector(context.pickedNode) ?: return emptyList()
    return listOf(
        CandidateSeed(
            strategyName = MvpStrategyName.CLICK_PARENT_BY_CHILD_ID_VID,
            title = "点击父节点 + 子稳定属性",
            baseScore = 79,
            plan = SelectorPlan.ParentChild(
                parent = clickableSelector(),
                child = childSelector,
                clickTarget = "parent",
            ),
            groupName = "功能类-自动生成",
            debugReasons = listOf("子节点有稳定属性，但点击热区在父节点"),
        ),
    )
}

private fun clickableAncestorFallback(context: GenerationContext): List<CandidateSeed> {
    val parent = context.clickableAncestor
    if (parent == null || context.pickedNode.attr.clickable) return emptyList()
    if (preferredTextualAttr(context.pickedNode) != null || childStableSelector(context.pickedNode) != null) {
        return emptyList()
    }
    return listOf(
        CandidateSeed(
            strategyName = MvpStrategyName.CLICKABLE_ANCESTOR_FALLBACK,
            title = "可点击父区域兜底",
            baseScore = 46,
            plan = SelectorPlan.Simple(
                fallbackNodeSelector(parent, requireClickable = true),
            ),
            groupName = "功能类-自动生成",
            debugReasons = listOf(
                "点击节点缺少 id/vid/text/desc，使用最近可点击父区域作为低分兜底。",
            ),
        ),
    )
}

private fun visibleNodeFallback(context: GenerationContext): List<CandidateSeed> {
    val node = context.pickedNode
    if (preferredTextualAttr(node) != null || childStableSelector(node) != null) return emptyList()
    if (
        !node.attr.clickable &&
        context.clickableAncestor != null &&
        !isClickPositionEnabled(context.ruleSettings)
    ) {
        return emptyList()
    }
    return listOf(
        CandidateSeed(
            strategyName = MvpStrategyName.VISIBLE_NODE_FALLBACK,
            title = "可见节点兜底",
            baseScore = if (node.attr.clickable) 42 else 32,
            plan = SelectorPlan.Simple(
                fallbackNodeSelector(node, requireClickable = node.attr.clickable),
            ),
            groupName = "功能类-自动生成",
            debugReasons = listOf(
                "目标节点缺少稳定属性，生成低分兜底 selector，主要用于避免候选为空和辅助人工判断。",
            ),
        ),
    )
}

private fun negativeActionVariantUnion(context: GenerationContext): List<CandidateSeed> {
    val node = context.pickedNode
    val text = node.attr.text
    if (text.isNullOrEmpty()) return emptyList()
    val variantGroup = RiskWords.NEGATIVE_ACTION_VARIANT_GROUPS.firstOrNull { group ->
        group.any { it == text }
    }
    if (variantGroup == null || variantGroup.size <= 1) return emptyList()
    return listOf(
        CandidateSeed(
            strategyName = MvpStrategyName.NEGATIVE_ACTION_VARIANT_UNION,
            title = "否定动作变体合并",
            baseScore = 65,
            plan = SelectorPlan.Simple(
                SimpleSelector(
                    typeName = shortTypeName(node),
                    conditions = listOf(
                        SelectorCondition(SelectorAttr.TEXT, SelectorOperator.OR_EQ, variantGroup),
                        SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                    ),
                ),
            ),
            groupName = groupNameForContextByText(text, "功能类-自动生成"),
            debugReasons = listOf(
                "\"$text\" 属于同义否定词组 (${variantGroup.joinToString(" / ")})，合并为 orEq 变体",
            ),
        ),
    )
}

private fun groupNameForContextByText(text: String, fallback: String): String {
    if (text.contains("权限")) return "权限提示"
    if (text.contains("通知")) return "通知提示"
    if (text.contains("更新") || text.contains("升级")) return "更新提示"
    if (text.contains("评价") || text.contains("评分") || text.contains("好评")) {
        return "评价提示"
    }
    if (text.contains("青少年")) return "青少年模式"
    return fallback
}

private fun simpleSiblingCancelVsCTA(context: GenerationContext): List<CandidateSeed> {
    val attr = preferredTextualAttr(context.pickedNode) ?: return emptyList()
    if (attr.value !in RiskWords.NEGATIVE_ACTION_TEXT) return emptyList()
    val ctaSibling = context.siblings.firstOrNull { node ->
        val value = nodeText(node)
        !value.isNullOrEmpty() && RiskWords.POSITIVE_CTA_TEXT.any { value.contains(it) }
    } ?: return emptyList()

    val relation = if (ctaSibling.attr.index > context.pickedNode.attr.index) "next" else "previous"
    val distance = abs(ctaSibling.attr.index - context.pickedNode.attr.index)
    if (distance < 1 || distance > 5) return emptyList()

    return listOf(
        CandidateSeed(
            strategyName = MvpStrategyName.SIMPLE_SIBLING_CANCEL_VS_CTA,
            title = "取消按钮 + 同层 CTA",
            baseScore = 74,
            plan = SelectorPlan.Sibling(
                target = exactSelector(
                    attr.key,
                    attr.value,
                    shortTypeName(context.pickedNode),
                ),
                neighbor = selectorForTextNode(ctaSibling),
                relation = relation,
                distance = SelectorDistance.Fixed(distance),
            ),
            groupName = groupNameForContext(ctaSibling, "功能类-自动生成"),
            debugReasons = listOf("${attr.value} 与 ${nodeText(ctaSibling)} 是同层相邻动作"),
        ),
    )
}

private fun simpleContextRelation(context: GenerationContext): List<CandidateSeed> {
    val picked = context.pickedNode
    val targetText = picked.attr.text ?: picked.attr.desc
    if (targetText.isNullOrEmpty()) return anonymousClickableContextRelation(context)
    if (picked.pid < 0) return emptyList()

    val contextSibling = context.siblings.firstOrNull { node ->
        val value = nodeText(node)
        !value.isNullOrEmpty() && RiskWords.CONTEXT_HINT_WORDS.any { value.contains(it) }
    } ?: return emptyList()

    val relation = if (picked.attr.index > contextSibling.attr.index) "next" else "previous"
    val distance = abs(picked.attr.index - contextSibling.attr.index)
    if (distance < 1 || distance > 5) return emptyList()

    val contextSel = selectorForTextNode(contextSibling)
    val targetSel = selectorForTextNode(picked)
    val groupName = groupNameForContext(contextSibling, "功能类-自动生成")
    val baseReason = "目标与上下文 ${nodeText(contextSibling)} 在同一父节点下"

    val seeds = mutableListOf(
        CandidateSeed(
            strategyName = MvpStrategyName.SIMPLE_CONTEXT_RELATION,
            title = "一跳上下文关系",
            baseScore = 72,
            plan = SelectorPlan.ContextSibling(
                context = contextSel,
                target = targetSel,
                relation = relation,
                distance = SelectorDistance.Fixed(distance),
            ),
            groupName = groupName,
            debugReasons = listOf(baseReason),
        ),
    )

    if (distance >= 2) {
        seeds.add(
            CandidateSeed(
                strategyName = MvpStrategyName.SIMPLE_CONTEXT_RELATION,
                title = "上下文 + 多项式距离",
                baseScore = 68,
                plan = SelectorPlan.ContextSibling(
                    context = contextSel,
                    target = targetSel,
                    relation = relation,
                    distance = SelectorDistance.AnyPositive,
                ),
                groupName = groupName,
                debugReasons = listOf(
                    "$baseReason，且距离为 $distance，额外用 +(n) 兼容间距漂移",
                ),
            ),
        )
    }
    return seeds
}

private fun anonymousClickableContextRelation(context: GenerationContext): List<CandidateSeed> {
    val picked = context.pickedNode
    if (
        !picked.attr.vid.isNullOrEmpty() ||
        !picked.attr.id.isNullOrEmpty() ||
        !picked.attr.desc.isNullOrEmpty()
    ) {
        return emptyList()
    }

    if (picked.attr.clickable) {
        val anchor = context.siblings
            .filter { it.attr.visibleToUser }
            .map { it to nodeText(it) }
            .filter { (_, value) ->
                !value.isNullOrEmpty() && value.length <= 16 && !PURE_DIGIT_PATTERN.matches(value)
            }
            .sortedBy { (_, value) -> value!!.length }
            .firstOrNull()
        if (anchor != null) {
            val anchorNode = anchor.first
            val anchorValue = anchor.second!!
            val distance = abs(picked.attr.index - anchorNode.attr.index)
            if (distance in 1..4) {
                val relation = if (anchorNode.attr.index > picked.attr.index) "next" else "previous"
                val contextSel = selectorForTextNode(anchorNode)
                val groupName = groupNameForContext(anchorNode, "功能类-自动生成")
                val reason = "目标无稳定资源名，用相邻文字 $anchorValue 锚定"
                return listOf(
                    CandidateSeed(
                        strategyName = MvpStrategyName.SIMPLE_CONTEXT_RELATION,
                        title = "匿名图标 + 相邻文字锚点",
                        baseScore = 76,
                        plan = SelectorPlan.Sibling(
                            target = clickableSelector(true).copy(
                                typeName = shortTypeName(picked),
                            ),
                            neighbor = contextSel,
                            relation = relation,
                            distance = SelectorDistance.Fixed(distance),
                        ),
                        groupName = groupName,
                        debugReasons = listOf(reason),
                    ),
                    CandidateSeed(
                        strategyName = MvpStrategyName.SIMPLE_CONTEXT_RELATION,
                        title = "匿名可点控件 + 相邻文字锚点",
                        baseScore = 74,
                        plan = SelectorPlan.Sibling(
                            target = clickableSelector(true),
                            neighbor = contextSel,
                            relation = relation,
                            distance = SelectorDistance.Fixed(distance),
                        ),
                        groupName = groupName,
                        debugReasons = listOf(reason),
                    ),
                )
            }
        }
    }

    if (picked.attr.clickable || context.clickableAncestor != null) return emptyList()
    val container = context.ancestors.firstOrNull { ancestor ->
        !isWholeScreenAncestor(context.snapshot, ancestor) && ancestor.attr.childCount >= 2
    } ?: return emptyList()
    val containerTexts = collectVisibleDescendants(context.snapshot, container.id, 6)
        .filter { it.id != picked.id }
        .map { it to nodeText(it) }
        .filter { (node, value) ->
            !value.isNullOrEmpty() &&
                value.length in 2..18 &&
                selectorHitCount(context.snapshot, selectorForTextNode(node)) == 1
        }
    val contextWords = RiskWords.CONTEXT_HINT_WORDS + RiskWords.POSITIVE_CTA_TEXT
    val bestAnchor = containerTexts.firstOrNull { (_, value) ->
        contextWords.any { word -> value!!.contains(word) }
    } ?: containerTexts.firstOrNull() ?: return emptyList()
    val anchorValue = bestAnchor.second!!
    val targetSelector = structuralTargetSelector(picked, "relaxed")
    val plan = SelectorPlan.MatchesChain(
        context = selectorForTextNode(bestAnchor.first),
        target = targetSelector,
    )
    if (!planHitsExactly(context.snapshot, plan, picked.id)) return emptyList()
    return listOf(
        CandidateSeed(
            strategyName = MvpStrategyName.SIMPLE_CONTEXT_RELATION,
            title = "弹窗语义锚点 + 匿名关闭图标",
            baseScore = 66,
            plan = plan,
            groupName = groupNameForContext(bestAnchor.first, "弹窗广告"),
            debugReasons = listOf(
                "匿名关闭控件缺少稳定属性，绑定同弹窗唯一语义文本「$anchorValue」防全页误触",
            ),
        ),
    )
}

private fun ambiguousTargetNarrowing(context: GenerationContext): List<CandidateSeed> {
    val seeds = mutableListOf<CandidateSeed>()
    var ambiguousTargets = 0
    for (target in narrowingTargetSelectors(context.pickedNode)) {
        if (ambiguousTargets >= NARROWING_MAX_TARGET_SELECTORS) break
        val hitCount = selectorHitCount(context.snapshot, target.selector)
        if (hitCount <= 1) continue
        ambiguousTargets += 1
        seeds.addAll(narrowByDescendant(context, target, hitCount))
        seeds.addAll(narrowByAncestor(context, target, hitCount))
        seeds.addAll(narrowBySibling(context, target, hitCount))
        seeds.addAll(narrowByParent(context, target, hitCount))
    }
    return seeds
}

private fun narrowByDescendant(
    context: GenerationContext,
    target: NarrowTarget,
    targetHitCount: Int,
): List<CandidateSeed> {
    val picked = context.pickedNode
    if (picked.attr.childCount <= 0) return emptyList()
    val descendants = collectVisibleDescendants(context.snapshot, picked.id, 3)
    val seeds = mutableListOf<CandidateSeed>()
    for (child in descendants.take(10)) {
        val childCtx = narrowingContextSelector(child) ?: continue
        if (childCtx.strength == NarrowStrength.STRUCTURE) continue
        val isDirectChild = child.pid == picked.id
        val plan: SelectorPlan = if (isDirectChild) {
            SelectorPlan.ParentChild(
                parent = target.selector,
                child = childCtx.selector,
                clickTarget = "parent",
            )
        } else {
            SelectorPlan.AncestorDescendant(
                ancestor = target.selector.copy(at = true),
                descendant = childCtx.selector,
            )
        }
        if (!planHitsExactly(context.snapshot, plan, picked.id)) continue
        val childLabel = semanticNodeText(child)
            ?: child.attr.vid
            ?: child.attr.id
            ?: child.attr.name
        seeds.add(
            CandidateSeed(
                strategyName = MvpStrategyName.AMBIGUOUS_TARGET_NARROWING,
                title = if (isDirectChild) "子锚点收窄父容器" else "后代锚点收窄容器",
                baseScore = if (childCtx.strength == NarrowStrength.TEXT) 88 else 86,
                plan = plan,
                groupName = groupNameForContext(child, "功能类-自动生成"),
                debugReasons = listOf(
                    "目标${target.label}命中 $targetHitCount 个控件，用内部${if (isDirectChild) "子节点" else "后代"} $childLabel 收窄",
                ),
            ),
        )
        break
    }
    return seeds
}

private fun collectVisibleDescendants(
    snapshot: NormalizedSnapshot,
    rootId: Int,
    maxDepth: Int,
): List<NormalizedSnapshotNode> {
    val out = mutableListOf<NormalizedSnapshotNode>()
    val queue = ArrayDeque<Pair<Int, Int>>()
    queue.addLast(rootId to 0)
    while (queue.isNotEmpty()) {
        val (id, depth) = queue.removeFirst()
        if (depth >= maxDepth) continue
        val node = snapshot.nodeById[id] ?: continue
        for (childId in node.children) {
            val child = snapshot.nodeById[childId] ?: continue
            if (child.attr.visibleToUser) out.add(child)
            queue.addLast(childId to (depth + 1))
        }
    }
    return out
}

private fun structuralTargetFallback(context: GenerationContext): List<CandidateSeed> {
    val node = context.pickedNode
    if (
        preferredTextualAttr(node) != null ||
        (!node.attr.id.isNullOrEmpty() && !isObfuscatedResourceId(node.attr.id)) ||
        (!node.attr.vid.isNullOrEmpty() && !isObfuscatedResourceId(node.attr.vid))
    ) {
        return emptyList()
    }

    val sizeFreeBase = structuralTargetSelectorWithoutSize(node)
    val relaxedBase = structuralTargetSelector(node, "relaxed")
    val tightBase = structuralTargetSelector(node, "tight")
    val variants = listOf(
        Triple(sizeFreeBase, 69, "（无尺寸锁死）"),
        Triple(relaxedBase, 68, "（宽松尺寸）"),
        Triple(tightBase, 66, ""),
        Triple(
            relaxedBase.copy(
                conditions = relaxedBase.conditions + SelectorCondition(
                    SelectorAttr.INDEX,
                    SelectorOperator.EQ,
                    node.attr.index,
                ),
            ),
            60,
            " + index",
        ),
        Triple(
            relaxedBase.copy(
                conditions = relaxedBase.conditions + SelectorCondition(
                    SelectorAttr.DEPTH,
                    SelectorOperator.EQ,
                    node.attr.depth,
                ),
            ),
            60,
            " + depth",
        ),
        Triple(
            tightBase.copy(
                conditions = tightBase.conditions + listOf(
                    SelectorCondition(SelectorAttr.INDEX, SelectorOperator.EQ, node.attr.index),
                    SelectorCondition(SelectorAttr.DEPTH, SelectorOperator.EQ, node.attr.depth),
                ),
            ),
            56,
            " + index + depth",
        ),
    )

    for ((selector, score, suffix) in variants) {
        val plan = SelectorPlan.Simple(selector)
        if (!planHitsExactly(context.snapshot, plan, node.id)) continue
        return listOf(
            CandidateSeed(
                strategyName = MvpStrategyName.STRUCTURAL_TARGET_FALLBACK,
                title = "匿名控件结构定位",
                baseScore = score,
                plan = plan,
                groupName = "功能类-自动生成",
                debugReasons = listOf(
                    "目标无稳定文字/资源名，用类型、childCount${suffix}收窄到唯一控件；换版本后需复核",
                ),
            ),
        )
    }
    return emptyList()
}

private fun narrowByAncestor(
    context: GenerationContext,
    target: NarrowTarget,
    targetHitCount: Int,
): List<CandidateSeed> {
    for (ancestor in context.ancestors.take(NARROWING_MAX_CONTEXTS)) {
        if (isWholeScreenAncestor(context.snapshot, ancestor)) continue
        val narrowContext = narrowingContextSelector(ancestor) ?: continue
        val ancestorHits = selectorHitCount(context.snapshot, narrowContext.selector)
        if (ancestorHits == 0 || ancestorHits > 8) continue
        val plan = SelectorPlan.AncestorDescendant(
            ancestor = narrowContext.selector,
            descendant = target.selector,
        )
        if (!planHitsExactly(context.snapshot, plan, context.pickedNode.id)) continue
        val ancestorLabel = nodeText(ancestor)
            ?: ancestor.attr.id
            ?: ancestor.attr.vid
            ?: ancestor.attr.name
        return listOf(
            CandidateSeed(
                strategyName = MvpStrategyName.AMBIGUOUS_TARGET_NARROWING,
                title = "祖先上下文收窄",
                baseScore = narrowScore("ancestor", narrowContext.strength),
                plan = plan,
                groupName = groupNameForContext(ancestor, "功能类-自动生成"),
                debugReasons = listOf(
                    "目标${target.label}命中 $targetHitCount 个控件，用唯一祖先 $ancestorLabel 收窄",
                ),
            ),
        )
    }
    return emptyList()
}

private fun narrowBySibling(
    context: GenerationContext,
    target: NarrowTarget,
    targetHitCount: Int,
): List<CandidateSeed> {
    val picked = context.pickedNode
    val siblings = context.siblings.sortedBy { sibling ->
        abs(sibling.attr.index - picked.attr.index)
    }
    for (sibling in siblings.take(NARROWING_MAX_CONTEXTS)) {
        val distance = abs(sibling.attr.index - picked.attr.index)
        if (distance < 1 || distance > 6) continue
        val narrowContext = narrowingContextSelector(sibling) ?: continue
        if (selectorHitCount(context.snapshot, narrowContext.selector) != 1) continue
        val relation = if (picked.attr.index > sibling.attr.index) "next" else "previous"
        val siblingLabel = semanticNodeText(sibling)
            ?: sibling.attr.id
            ?: sibling.attr.vid
            ?: sibling.attr.name
        if (distance >= 2 && narrowContext.strength != NarrowStrength.STRUCTURE) {
            val flexiblePlan = SelectorPlan.ContextSibling(
                context = narrowContext.selector,
                target = target.selector,
                relation = relation,
                distance = SelectorDistance.AnyPositive,
            )
            if (planHitsExactly(context.snapshot, flexiblePlan, picked.id)) {
                return listOf(
                    CandidateSeed(
                        strategyName = MvpStrategyName.AMBIGUOUS_TARGET_NARROWING,
                        title = "相邻兄弟弹性收窄",
                        baseScore = narrowScore("sibling", narrowContext.strength) + 1,
                        plan = flexiblePlan,
                        groupName = groupNameForContext(sibling, "功能类-自动生成"),
                        debugReasons = listOf(
                            "目标${target.label}命中 $targetHitCount 个控件，用唯一兄弟 $siblingLabel 弹性距离收窄",
                        ),
                    ),
                )
            }
        }
        val plan = SelectorPlan.ContextSibling(
            context = narrowContext.selector,
            target = target.selector,
            relation = relation,
            distance = SelectorDistance.Fixed(distance),
        )
        if (!planHitsExactly(context.snapshot, plan, picked.id)) continue
        return listOf(
            CandidateSeed(
                strategyName = MvpStrategyName.AMBIGUOUS_TARGET_NARROWING,
                title = "相邻兄弟收窄",
                baseScore = narrowScore("sibling", narrowContext.strength),
                plan = plan,
                groupName = groupNameForContext(sibling, "功能类-自动生成"),
                debugReasons = listOf(
                    "目标${target.label}命中 $targetHitCount 个控件，用唯一兄弟 $siblingLabel 收窄",
                ),
            ),
        )
    }
    return emptyList()
}

private fun narrowByParent(
    context: GenerationContext,
    target: NarrowTarget,
    targetHitCount: Int,
): List<CandidateSeed> {
    val parent = context.ancestors.firstOrNull() ?: context.clickableAncestor ?: return emptyList()
    val narrowContext = narrowingContextSelector(parent) ?: return emptyList()
    val parentHits = selectorHitCount(context.snapshot, narrowContext.selector)
    if (parentHits == 0 || parentHits > 8) return emptyList()
    val plan = SelectorPlan.ParentChild(
        parent = narrowContext.selector,
        child = target.selector,
        clickTarget = "child",
    )
    if (!planHitsExactly(context.snapshot, plan, context.pickedNode.id)) return emptyList()
    return listOf(
        CandidateSeed(
            strategyName = MvpStrategyName.AMBIGUOUS_TARGET_NARROWING,
            title = "父容器收窄",
            baseScore = narrowScore("parent", narrowContext.strength),
            plan = plan,
            groupName = groupNameForContext(parent, "功能类-自动生成"),
            debugReasons = listOf("目标${target.label}命中 $targetHitCount 个控件，用唯一父容器收窄"),
        ),
    )
}

private fun narrowingTargetSelectors(node: NormalizedSnapshotNode): List<NarrowTarget> {
    val result = mutableListOf<NarrowTarget>()
    val seen = HashSet<String>()
    fun push(selector: SimpleSelector, label: String) {
        val key = formatSimpleSelector(selector)
        if (!seen.add(key)) return
        result.add(NarrowTarget(selector, label))
    }

    if (preferredTextualAttr(node) != null) {
        push(selectorForTextNode(node), "文本")
    }
    if (!node.attr.vid.isNullOrEmpty() && !isObfuscatedResourceId(node.attr.vid)) {
        push(
            SimpleSelector(
                typeName = shortTypeName(node),
                conditions = listOf(
                    SelectorCondition(SelectorAttr.VID, SelectorOperator.EQ, node.attr.vid),
                ) + if (node.attr.visibleToUser) {
                    listOf(
                        SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                    )
                } else {
                    emptyList()
                },
            ),
            "vid",
        )
    }
    if (!node.attr.id.isNullOrEmpty() && !isObfuscatedResourceId(node.attr.id)) {
        push(
            SimpleSelector(
                typeName = shortTypeName(node),
                conditions = listOf(
                    SelectorCondition(SelectorAttr.ID, SelectorOperator.EQ, node.attr.id),
                ) + if (node.attr.visibleToUser) {
                    listOf(
                        SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                    )
                } else {
                    emptyList()
                },
            ),
            "id",
        )
    }
    if (node.attr.clickable) {
        push(
            SimpleSelector(
                typeName = shortTypeName(node),
                conditions = listOf(
                    SelectorCondition(SelectorAttr.CLICKABLE, SelectorOperator.EQ, true),
                    SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                ),
            ),
            "可点类型",
        )
    }
    push(structuralTargetSelectorWithoutSize(node), "无尺寸结构")
    push(structuralTargetSelector(node, "relaxed"), "宽松结构")
    return result
}

private fun relaxedUpperBound(px: Int): Int {
    val padded = maxOf(px + 20.0, ceil(px * 1.25))
    return (ceil(padded / 10.0) * 10.0).toInt()
}

private fun structuralTargetSelectorWithoutSize(node: NormalizedSnapshotNode): SimpleSelector {
    val conditions = mutableListOf<SelectorCondition>()
    if (node.attr.clickable) {
        conditions.add(SelectorCondition(SelectorAttr.CLICKABLE, SelectorOperator.EQ, true))
    }
    conditions.add(SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true))
    conditions.add(
        SelectorCondition(SelectorAttr.CHILD_COUNT, SelectorOperator.EQ, node.attr.childCount),
    )
    return SimpleSelector(
        typeName = fallbackTypeName(node),
        conditions = conditions,
    )
}

private fun structuralTargetSelector(
    node: NormalizedSnapshotNode,
    mode: String = "relaxed",
): SimpleSelector {
    val base = structuralTargetSelectorWithoutSize(node)
    val conditions = base.conditions.toMutableList()
    if (node.attr.width > 0) {
        conditions.add(
            SelectorCondition(
                SelectorAttr.WIDTH,
                SelectorOperator.LTE,
                if (mode == "relaxed") relaxedUpperBound(node.attr.width) else node.attr.width,
            ),
        )
    }
    if (node.attr.height > 0) {
        conditions.add(
            SelectorCondition(
                SelectorAttr.HEIGHT,
                SelectorOperator.LTE,
                if (mode == "relaxed") relaxedUpperBound(node.attr.height) else node.attr.height,
            ),
        )
    }
    return SimpleSelector(typeName = base.typeName, conditions = conditions)
}

private fun narrowingContextSelector(node: NormalizedSnapshotNode): NarrowContext? {
    if (preferredTextualAttr(node) != null) {
        return NarrowContext(
            selector = selectorForTextNode(node),
            strength = NarrowStrength.TEXT,
        )
    }
    if (!node.attr.vid.isNullOrEmpty() && !isObfuscatedResourceId(node.attr.vid)) {
        return NarrowContext(
            selector = exactSelector(SelectorAttr.VID, node.attr.vid, shortTypeName(node)),
            strength = NarrowStrength.RESOURCE,
        )
    }
    if (!node.attr.id.isNullOrEmpty() && !isObfuscatedResourceId(node.attr.id)) {
        return NarrowContext(
            selector = exactSelector(SelectorAttr.ID, node.attr.id, shortTypeName(node)),
            strength = NarrowStrength.RESOURCE,
        )
    }
    if (node.attr.childCount > 0) {
        return NarrowContext(
            selector = SimpleSelector(
                typeName = shortTypeName(node),
                conditions = listOf(
                    SelectorCondition(SelectorAttr.CHILD_COUNT, SelectorOperator.EQ, node.attr.childCount),
                    SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
                ),
            ),
            strength = NarrowStrength.STRUCTURE,
        )
    }
    return null
}

private fun narrowScore(kind: String, strength: NarrowStrength): Int = when (kind) {
    "ancestor" -> when (strength) {
        NarrowStrength.TEXT -> 86
        NarrowStrength.RESOURCE -> 82
        NarrowStrength.STRUCTURE -> 70
    }

    "sibling" -> when (strength) {
        NarrowStrength.TEXT -> 82
        NarrowStrength.RESOURCE -> 78
        NarrowStrength.STRUCTURE -> 66
    }

    else -> when (strength) {
        NarrowStrength.TEXT -> 84
        NarrowStrength.RESOURCE -> 80
        NarrowStrength.STRUCTURE -> 68
    }
}

private fun selectorHitCount(snapshot: NormalizedSnapshot, selector: SimpleSelector): Int =
    validateSelectorPlan(snapshot, SelectorPlan.Simple(selector)).hitCount

private fun planHitsExactly(
    snapshot: NormalizedSnapshot,
    plan: SelectorPlan,
    nodeId: Int,
): Boolean {
    val validation = validateSelectorPlan(snapshot, plan)
    return validation.hitCount == 1 && validation.clickNodes.firstOrNull()?.id == nodeId
}

private fun isWholeScreenAncestor(
    snapshot: NormalizedSnapshot,
    node: NormalizedSnapshotNode,
): Boolean = maxOf(0, node.attr.width).toDouble() * maxOf(0, node.attr.height).toDouble() >=
    snapshot.screenWidth.toDouble() * snapshot.screenHeight.toDouble() * 0.9

private fun singleSeed(
    strategyName: MvpStrategyName,
    title: String,
    baseScore: Int,
    selector: SimpleSelector,
    debugReasons: List<String>,
): CandidateSeed = CandidateSeed(
    strategyName = strategyName,
    title = title,
    baseScore = baseScore,
    plan = SelectorPlan.Simple(selector),
    groupName = if (strategyName == MvpStrategyName.TEXT_SKIP_GUARDED) {
        "开屏广告"
    } else {
        "功能类-自动生成"
    },
    debugReasons = debugReasons,
)

private fun addVisibleToUser(selector: SimpleSelector): SimpleSelector {
    if (selector.conditions.any { it.attr == SelectorAttr.VISIBLE_TO_USER }) return selector
    return selector.copy(
        conditions = selector.conditions + SelectorCondition(
            SelectorAttr.VISIBLE_TO_USER,
            SelectorOperator.EQ,
            true,
        ),
    )
}

private fun ensureAnchorVisibleToUser(plan: SelectorPlan): SelectorPlan = when (plan) {
    is SelectorPlan.Simple -> plan.copy(selector = addVisibleToUser(plan.selector))
    is SelectorPlan.ParentChild -> if (plan.clickTarget == "parent") {
        plan.copy(parent = addVisibleToUser(plan.parent))
    } else {
        plan.copy(child = addVisibleToUser(plan.child))
    }

    is SelectorPlan.Sibling -> plan.copy(target = addVisibleToUser(plan.target))
    is SelectorPlan.ContextSibling -> plan.copy(target = addVisibleToUser(plan.target))
    is SelectorPlan.MatchesChain -> plan.copy(target = addVisibleToUser(plan.target))
    is SelectorPlan.AncestorDescendant -> if (plan.ancestor.at) {
        plan.copy(ancestor = addVisibleToUser(plan.ancestor))
    } else {
        plan.copy(descendant = addVisibleToUser(plan.descendant))
    }
}

private fun buildCandidate(
    context: GenerationContext,
    seed: CandidateSeed,
    index: Int,
    visualTargetIds: Set<Int>,
): SelectorCandidate {
    val baseRule = createRuleDraft(seed.plan, context.ruleSettings, seed.title)
    val configuredActivityIds = parseActivityIdsSetting(context.ruleSettings.activityIds)
    val configuredActivityValue = StringOrList.from(configuredActivityIds)
    val draftGroupName = context.ruleSettings.groupName.trim().ifEmpty { seed.groupName }
    val actionValidation = validateAppRuleAgainstSnapshot(
        context.snapshot,
        AppRuleDraft(
            id = context.snapshot.appId,
            name = context.snapshot.appInfo?.name ?: context.snapshot.appId,
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = draftGroupName,
                    activityIds = configuredActivityValue,
                    rules = listOf(RuleDraft(key = 0, matches = serializePlan(seed.plan))),
                ),
            ),
        ),
    ).first()
    val actionPlan = buildActionPlan(
        snapshot = context.snapshot,
        pickedNode = context.pickedNode,
        plan = seed.plan,
        validation = actionValidation,
        strategyName = seed.strategyName,
        ruleSettings = context.ruleSettings,
    )
    val rule = applyActionPlanToRule(baseRule, actionPlan)
    val validation = validateAppRuleAgainstSnapshot(
        context.snapshot,
        AppRuleDraft(
            id = context.snapshot.appId,
            name = context.snapshot.appInfo?.name ?: context.snapshot.appId,
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = draftGroupName,
                    rules = listOf(rule),
                ),
            ),
        ),
    ).first()
    val risk = scoreCandidate(
        baseScore = seed.baseScore,
        snapshot = context.snapshot,
        plan = seed.plan,
        rule = rule,
        validation = validation,
        allowNoActivityIds = hasShortOneShotWindow(context.ruleSettings),
    )

    val clickedIds = validation.clickNodes.map { it.id }
    val offTarget = clickedIds.isNotEmpty() &&
        !isClickWithinVisualTarget(clickedIds, visualTargetIds)

    return SelectorCandidate(
        id = "${seed.strategyName.wire}-$index",
        strategyName = seed.strategyName,
        title = seed.title,
        plan = seed.plan,
        rule = rule,
        actionPlan = actionPlan,
        groupName = draftGroupName,
        baseScore = seed.baseScore,
        rankPenalty = if (offTarget) OFF_TARGET_RANK_PENALTY else 0,
        validation = validation,
        risk = risk,
        riskNotes = actionPlan.riskNotes,
        debugAdvice = actionPlan.debugAdvice,
        debugReasons = seed.debugReasons + (
            if (offTarget) {
                listOf("点击目标 #${clickedIds.joinToString(",")} 偏离所选控件 #${context.pickedNode.id} 的视觉摞，排序降权")
            } else {
                emptyList()
            }
            ) + listOf("matches: ${serializePlan(seed.plan).joinToString(" && ")}"),
    )
}

private fun dedupeCandidates(candidates: List<SelectorCandidate>): List<SelectorCandidate> {
    val seen = HashSet<String>()
    return candidates.filter { candidate ->
        val key = candidateDedupeKey(candidate)
        if (!seen.add(key)) false else true
    }
}

internal fun candidateDedupeKey(candidate: SelectorCandidate): String = buildJsonObject {
    put("rule", candidate.rule.toJsonObject())
    put("action", candidate.actionPlan.action?.let(::JsonPrimitive) ?: JsonNull)
    put("actionDelay", candidate.actionPlan.actionDelay?.let(::JsonPrimitive) ?: JsonNull)
    put("actionMaximum", candidate.actionPlan.actionMaximum?.let(::JsonPrimitive) ?: JsonNull)
    put("actionCd", candidate.actionPlan.actionCd?.let(::JsonPrimitive) ?: JsonNull)
    put("matchRoot", candidate.actionPlan.matchRoot?.let(::JsonPrimitive) ?: JsonNull)
}.toString()

private fun effectiveCandidateScore(candidate: SelectorCandidate): Int = maxOf(
    0,
    minOf(
        140,
        candidate.risk.finalScore +
            candidate.actionPlan.rankAdjustment -
            candidate.rankPenalty,
    ),
)

private fun preferredTextualAttr(node: NormalizedSnapshotNode): TextualAttr? {
    val text = node.attr.text
    if (!text.isNullOrEmpty() && !isMachineAssetText(text)) {
        return TextualAttr(SelectorAttr.TEXT, text)
    }
    val desc = node.attr.desc
    if (!desc.isNullOrEmpty() && !isMachineAssetText(desc)) {
        return TextualAttr(SelectorAttr.DESC, desc)
    }
    return null
}

private fun childStableSelector(node: NormalizedSnapshotNode): SimpleSelector? {
    if (!node.attr.vid.isNullOrEmpty() && !isObfuscatedResourceId(node.attr.vid)) {
        return exactSelector(SelectorAttr.VID, node.attr.vid, shortTypeName(node))
    }
    if (!node.attr.id.isNullOrEmpty() && !isObfuscatedResourceId(node.attr.id)) {
        return exactSelector(SelectorAttr.ID, node.attr.id, shortTypeName(node))
    }
    if (!node.attr.desc.isNullOrEmpty() && !isMachineAssetText(node.attr.desc)) {
        return exactSelector(SelectorAttr.DESC, node.attr.desc, shortTypeName(node))
    }
    return null
}

private fun stableResourceSelector(node: NormalizedSnapshotNode): SimpleSelector? {
    val resourceAttr = when {
        !node.attr.vid.isNullOrEmpty() -> SelectorAttr.VID
        !node.attr.id.isNullOrEmpty() -> SelectorAttr.ID
        else -> null
    }
    val resourceValue = if (!node.attr.vid.isNullOrEmpty()) node.attr.vid else node.attr.id
    if (resourceAttr == null || resourceValue.isNullOrEmpty()) return null

    val conditions = mutableListOf(
        SelectorCondition(resourceAttr, SelectorOperator.EQ, resourceValue),
    )
    val text = resourceText(node)
    val prefix = if (text.isNotEmpty()) semanticTextPrefix(text) else null
    val textAttr = when {
        !node.attr.text.isNullOrEmpty() -> SelectorAttr.TEXT
        !node.attr.desc.isNullOrEmpty() -> SelectorAttr.DESC
        else -> null
    }
    if (prefix != null && textAttr != null) {
        conditions.add(SelectorCondition(textAttr, prefix.op, prefix.value))
    }
    conditions.add(SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true))
    return SimpleSelector(conditions = conditions)
}

private fun stableContainerSelector(node: NormalizedSnapshotNode): SimpleSelector? {
    val typeName = containerTypeName(node)
    if (!node.attr.id.isNullOrEmpty()) {
        return exactSelector(SelectorAttr.ID, node.attr.id, typeName)
    }
    if (!node.attr.vid.isNullOrEmpty()) {
        return exactSelector(SelectorAttr.VID, node.attr.vid, typeName)
    }
    return null
}

private fun fallbackNodeSelector(
    node: NormalizedSnapshotNode,
    requireClickable: Boolean,
): SimpleSelector {
    val conditions = mutableListOf<SelectorCondition>()
    if (requireClickable) {
        conditions.add(SelectorCondition(SelectorAttr.CLICKABLE, SelectorOperator.EQ, true))
    }
    conditions.add(SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true))
    if (node.attr.width > 0) {
        conditions.add(SelectorCondition(SelectorAttr.WIDTH, SelectorOperator.LTE, node.attr.width))
    }
    if (node.attr.height > 0) {
        conditions.add(SelectorCondition(SelectorAttr.HEIGHT, SelectorOperator.LTE, node.attr.height))
    }
    return SimpleSelector(typeName = fallbackTypeName(node), conditions = conditions)
}

private fun containerTypeName(node: NormalizedSnapshotNode): String? {
    val short = node.attr.name.substringAfterLast('.')
    if (short.isEmpty() || short == "View") return null
    return short
}

private fun fallbackTypeName(node: NormalizedSnapshotNode): String? {
    val short = node.attr.name.substringAfterLast('.')
    if (short.isEmpty() || short == "View") return null
    return short
}

private fun skipTextSelector(
    typeName: String?,
    rawText: String?,
): SimpleSelector {
    val trimmed = rawText?.trim().orEmpty()
    val textCondition = when {
        trimmed.endsWith("跳过") && !trimmed.startsWith("跳过") ->
            SelectorCondition(SelectorAttr.TEXT, SelectorOperator.ENDS_WITH, "跳过")

        SKIP_LEADING_PATTERN.containsMatchIn(trimmed) ->
            SelectorCondition(SelectorAttr.TEXT, SelectorOperator.STARTS_WITH, trimmed.take(4))

        SKIP_TRAILING_PATTERN.containsMatchIn(trimmed) ->
            SelectorCondition(SelectorAttr.TEXT, SelectorOperator.ENDS_WITH, trimmed.takeLast(4))

        else -> SelectorCondition(SelectorAttr.TEXT, SelectorOperator.STARTS_WITH, "跳过")
    }
    return SimpleSelector(
        typeName = typeName,
        conditions = listOf(
            textCondition,
            SelectorCondition(SelectorAttr.TEXT_LENGTH, SelectorOperator.LT, 10),
            SelectorCondition(SelectorAttr.WIDTH, SelectorOperator.LTE, 500),
            SelectorCondition(SelectorAttr.HEIGHT, SelectorOperator.LTE, 300),
            SelectorCondition(SelectorAttr.VISIBLE_TO_USER, SelectorOperator.EQ, true),
        ),
    )
}

private fun selectorForTextNode(node: NormalizedSnapshotNode): SimpleSelector {
    val text = node.attr.text
    if (!text.isNullOrEmpty() && isDynamicCountdownText(text)) {
        return skipTextSelector(shortTypeName(node), text)
    }
    if (!text.isNullOrEmpty() && !isMachineAssetText(text)) {
        val dynPrefix = extractDynamicNumericPrefix(text)
        if (dynPrefix != null) {
            return SimpleSelector(
                typeName = shortTypeName(node),
                conditions = listOf(
                    SelectorCondition(SelectorAttr.TEXT, SelectorOperator.STARTS_WITH, dynPrefix),
                ),
            )
        }
        return exactSelector(SelectorAttr.TEXT, text, shortTypeName(node))
    }
    val desc = node.attr.desc
    if (!desc.isNullOrEmpty() && !isMachineAssetText(desc)) {
        return exactSelector(SelectorAttr.DESC, desc, shortTypeName(node))
    }
    if (!node.attr.vid.isNullOrEmpty()) {
        return exactSelector(SelectorAttr.VID, node.attr.vid, shortTypeName(node))
    }
    return exactSelector(
        SelectorAttr.ID,
        node.attr.id ?: node.id.toString(),
        shortTypeName(node),
    )
}

private fun findContextTextNode(context: GenerationContext): NormalizedSnapshotNode? {
    val nonFullscreenAncestors = context.ancestors.filter {
        !isWholeScreenAncestor(context.snapshot, it)
    }
    val all = context.siblings +
        nonFullscreenAncestors +
        context.nearbyTextNodes +
        context.ancestors
    val pickedText = nodeText(context.pickedNode)
    return all.firstOrNull { node ->
        val text = nodeText(node)
        if (text.isNullOrEmpty() || text == pickedText) return@firstOrNull false
        RiskWords.CONTEXT_HINT_WORDS.any { text.contains(it) }
    } ?: all.firstOrNull { node ->
        val text = nodeText(node)
        !text.isNullOrEmpty() && text.length >= 3 && !isGenericText(text)
    }
}

private fun groupNameForContext(node: NormalizedSnapshotNode, fallback: String): String {
    val text = nodeText(node).orEmpty()
    if (text.contains("权限")) return "权限提示"
    if (text.contains("通知")) return "通知提示"
    if (text.contains("更新") || text.contains("升级")) return "更新提示"
    if (text.contains("评价") || text.contains("评分") || text.contains("好评")) {
        return "评价提示"
    }
    if (text.contains("广告")) return "局部广告"
    if (text.contains("青少年")) return "青少年模式"
    return fallback
}

private fun shortTypeName(node: NormalizedSnapshotNode): String? {
    val short = node.attr.name.substringAfterLast('.')
    if (
        short.isEmpty() ||
        short == "View" ||
        short == "FrameLayout" ||
        short == "LinearLayout"
    ) {
        return null
    }
    return short
}

private fun nodeText(node: NormalizedSnapshotNode): String? = semanticNodeText(node)

private fun semanticNodeText(node: NormalizedSnapshotNode): String? {
    val text = node.attr.text
    if (!text.isNullOrEmpty() && !isMachineAssetText(text)) return text
    val desc = node.attr.desc
    if (!desc.isNullOrEmpty() && !isMachineAssetText(desc)) return desc
    return null
}

fun isMachineAssetText(value: String): Boolean {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return true
    if (MACHINE_ASSET_EXT_PATTERN.matches(trimmed)) return true
    if (MACHINE_ASSET_URL_PATTERN.containsMatchIn(trimmed)) return true
    if (MACHINE_ASSET_CDN_PATTERN.containsMatchIn(trimmed)) return true
    if (MACHINE_ASSET_FILE_PATTERN.containsMatchIn(trimmed)) return true
    return false
}

fun isObfuscatedResourceId(raw: String?): Boolean {
    if (raw.isNullOrEmpty()) return false
    val short = (if (raw.contains(":id/")) raw.split(":id/").last() else raw).trim()
    if (short.isEmpty()) return false
    val lower = short.lowercase()
    if (
        lower == "obfuscated" ||
        lower == "0_resource_name_obfuscated" ||
        lower == "arg" ||
        lower == "pdd" ||
        lower.startsWith("unused_res_")
    ) {
        return true
    }
    if (
        OBFUSCATED_SHORT_MIXED_PATTERN.matches(lower) &&
        KEEP_DIGIT_PATTERN.containsMatchIn(lower) &&
        !VERSION_SHORT_PATTERN.matches(lower)
    ) {
        return true
    }
    if (
        OBFUSCATED_CONSONANTS_PATTERN.matches(lower) &&
        lower !in KNOWN_SHORT_SEMANTIC_IDS
    ) {
        return true
    }
    return false
}

fun isHighCollisionGenericResource(raw: String?): Boolean {
    if (raw.isNullOrEmpty()) return false
    val short = (if (raw.contains(":id/")) raw.split(":id/").last() else raw)
        .trim()
        .lowercase()
    return short in HIGH_COLLISION_GENERIC_RESOURCES
}

private fun hasDynamicNumericPart(text: String): Boolean =
    KEEP_DIGIT_PATTERN.containsMatchIn(text)

private fun extractDynamicNumericPrefix(text: String): String? {
    val trimmed = text.trim()
    DYNAMIC_NUMERIC_PREFIX_PAREN.find(trimmed)?.groupValues?.get(1)?.let { return it }
    DYNAMIC_NUMERIC_PREFIX_SUFFIX.find(trimmed)?.groupValues?.get(1)?.let { return it }
    return null
}

private fun resourceText(node: NormalizedSnapshotNode): String =
    node.attr.text ?: node.attr.desc ?: ""

private fun isGenericText(text: String): Boolean =
    RiskWords.GENERIC_ACTION_TEXT.contains(text) ||
        isDynamicCountdownText(text) ||
        text.length <= 2

private fun semanticTextPrefix(text: String): TextPrefix? {
    val trimmed = text.trim()
    if (isSkipLikeText(trimmed)) {
        if (trimmed.endsWith("跳过") && !trimmed.startsWith("跳过")) {
            return TextPrefix(SelectorOperator.ENDS_WITH, "跳过")
        }
        if (SKIP_TRAILING_PATTERN.containsMatchIn(trimmed) && !SKIP_LEADING_PATTERN.containsMatchIn(trimmed)) {
            return TextPrefix(SelectorOperator.ENDS_WITH, trimmed.takeLast(4))
        }
        if (SKIP_LEADING_PATTERN.containsMatchIn(trimmed)) {
            return TextPrefix(SelectorOperator.STARTS_WITH, trimmed.take(4))
        }
        return TextPrefix(SelectorOperator.STARTS_WITH, "跳过")
    }
    if (trimmed.startsWith("关闭")) return TextPrefix(SelectorOperator.STARTS_WITH, "关闭")
    if (trimmed.startsWith("取消")) return TextPrefix(SelectorOperator.STARTS_WITH, "取消")
    if (CLOSE_WORD_PATTERN.containsMatchIn(trimmed)) {
        return TextPrefix(SelectorOperator.STARTS_WITH, "Close")
    }
    return null
}

private fun hasStableActionResource(node: NormalizedSnapshotNode): Boolean {
    val resource = "${node.attr.id.orEmpty()} ${node.attr.vid.orEmpty()}".lowercase()
    if (isAdSdkOverlayResource(resource)) return false
    return STABLE_ACTION_RESOURCE_PATTERN.containsMatchIn(resource) ||
        resource.contains("skipad") ||
        resource.contains("skipview") ||
        resource.contains("skipbtn") ||
        resource.contains("closebtn") ||
        resource.contains("tv_ad_skip") ||
        resource.contains("ad_skip") ||
        resource.contains("btn_skip") ||
        resource.contains("btn_close") ||
        resource.contains("_close") ||
        resource.contains("_cancel")
}

private fun stableActionResourceScore(node: NormalizedSnapshotNode): Int {
    val resource = "${node.attr.id.orEmpty()} ${node.attr.vid.orEmpty()}".lowercase()
    if (
        resource.contains("skip_ll") ||
        resource.contains("skip_btn") ||
        resource.contains("btn_skip") ||
        resource.contains("tv_ad_skip") ||
        resource.contains("ad_skip")
    ) {
        return 99
    }
    if (
        resource.contains("sound_and_skip") ||
        resource.contains("sound_skip") ||
        resource.contains("skip_layout")
    ) {
        return 90
    }
    return 98
}

private fun isGenericSkipContainer(node: NormalizedSnapshotNode): Boolean {
    val resource = "${node.attr.id.orEmpty()} ${node.attr.vid.orEmpty()}".lowercase()
    return resource.contains("sound_and_skip") ||
        resource.contains("sound_skip") ||
        resource.contains("skip_layout")
}

private fun hasPreferredSkipControlDescendant(
    context: GenerationContext,
    node: NormalizedSnapshotNode,
): Boolean = context.snapshot.nodes.any { candidate ->
    if (candidate.id == node.id || !candidate.attr.visibleToUser) return@any false
    if (!isDescendantOf(context, candidate, node)) return@any false
    stableActionResourceScore(candidate) > stableActionResourceScore(node)
}

private fun hasClickableActionResourceAncestor(
    context: GenerationContext,
    node: NormalizedSnapshotNode,
): Boolean {
    var pid = node.pid
    var depth = 0
    while (pid >= 0 && depth < 3) {
        val ancestor = context.snapshot.nodeById[pid] ?: break
        if (
            ancestor.attr.clickable &&
            ancestor.attr.visibleToUser &&
            hasStableActionResource(ancestor) &&
            !isDangerousActionNode(ancestor)
        ) {
            return true
        }
        pid = ancestor.pid
        depth += 1
    }
    return false
}

private fun isAdContainerNode(node: NormalizedSnapshotNode): Boolean {
    val value = "${node.attr.id.orEmpty()} ${node.attr.vid.orEmpty()} ${node.attr.name}".lowercase()
    if (
        value.contains("skip") ||
        value.contains("click_group") ||
        value.contains("shade") ||
        value.contains("mask")
    ) {
        return false
    }
    return value.contains("advert") ||
        value.contains("splash") ||
        value.contains("nativead") ||
        value.contains("ptgadvertlayout") ||
        WORD_AD_PATTERN.containsMatchIn(value)
}

private fun isDangerousActionNode(node: NormalizedSnapshotNode): Boolean {
    val value = listOf(node.attr.text, node.attr.desc, node.attr.id, node.attr.vid)
        .filter { !it.isNullOrEmpty() }
        .joinToString(" ")
        .lowercase()
    return listOf(
        "下载",
        "安装",
        "打开",
        "立即打开",
        "查看详情",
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
        "shade",
        "mask",
        "click_area",
        "clickarea",
        "click_group",
    ).any { value.contains(it.lowercase()) }
}

private fun isAdSdkOverlayResource(resource: String): Boolean {
    val hasSkipOrClose = resource.contains("skip") ||
        resource.contains("close") ||
        resource.contains("cancel")
    val hasOverlaySignal = resource.contains("shade") ||
        resource.contains("mask") ||
        resource.contains("hotarea") ||
        resource.contains("hot_area") ||
        resource.contains("click_area") ||
        resource.contains("clickarea") ||
        resource.contains("click_group") ||
        resource.contains("ad_click") ||
        resource.contains("splash_click")
    return hasOverlaySignal && (hasSkipOrClose || resource.contains("click_group"))
}

private fun isDescendantOf(
    context: GenerationContext,
    node: NormalizedSnapshotNode,
    ancestor: NormalizedSnapshotNode,
): Boolean {
    var pid = node.pid
    while (pid >= 0) {
        if (pid == ancestor.id) return true
        pid = context.snapshot.nodeById[pid]?.pid ?: -1
    }
    return false
}

private fun hasShortOneShotWindow(settings: RuleSettings): Boolean =
    parseActivityIdsSetting(settings.activityIds).isEmpty() &&
        settings.matchTime != null &&
        settings.matchTime <= 30000 &&
        settings.actionMaximum == 1 &&
        (settings.resetMatch == "app" || settings.resetMatch == "match")
