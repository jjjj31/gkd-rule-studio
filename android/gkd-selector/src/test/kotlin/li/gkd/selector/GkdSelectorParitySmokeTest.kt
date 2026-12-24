package li.gkd.selector

import li.gkd.selector.property.CompareOperator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GkdSelectorParitySmokeTest {
    private class FakeNode(
        val id: Int,
        val pid: Int,
        val attr: MutableMap<String, Any?> = mutableMapOf(),
        val children: MutableList<FakeNode> = mutableListOf(),
    )

    private class Fixture(
        val root: FakeNode,
        val adapter: MemoryNodeAdapter,
        val nodes: Map<String, FakeNode>,
    )

    private class MemoryNodeAdapter(
        private val nodesById: Map<Int, FakeNode>,
    ) : NodeAdapter<FakeNode>() {
        override fun getAttr(target: Any, name: String): Any? {
            if (target !is FakeNode) return null
            return when (name) {
                "_id" -> target.id
                "_pid" -> target.pid
                "parent" -> getParent(target)
                else -> target.attr[name]
            }
        }

        override fun getInvoke(target: Any, name: String, args: List<Any>): Any? {
            if (name != "getChild" || target !is FakeNode) return null
            val rawIndex = args.firstOrNull() as? Int ?: return null
            return getChild(target, rawIndex)
        }

        override fun getName(node: FakeNode): String? = node.attr["name"] as? String

        override fun getChildCount(node: FakeNode): Int = node.children.size

        override fun getChild(node: FakeNode, index: Int): FakeNode? {
            val resolvedIndex = if (index < 0) node.children.size + index else index
            return node.children.getOrNull(resolvedIndex)
        }

        override fun getParent(node: FakeNode): FakeNode? = nodesById[node.pid]

        override fun getNodeKey(node: FakeNode): Any = node.id
    }

    private fun fixture(): Fixture {
        fun node(
            id: Int,
            pid: Int,
            name: String,
            vararg attrs: Pair<String, Any?>,
        ): FakeNode = FakeNode(
            id = id,
            pid = pid,
            attr = mutableMapOf<String, Any?>("name" to name).apply {
                attrs.forEach { (key, value) -> put(key, value) }
            },
        )

        val title = node(
            3,
            2,
            "android.widget.TextView",
            "vid" to "title",
            "text" to "跳过广告",
            "clickable" to false,
            "visibleToUser" to true,
        )
        val close = node(
            4,
            2,
            "android.widget.ImageView",
            "vid" to "ad_close",
            "desc" to "关闭",
            "clickable" to true,
            "visibleToUser" to true,
        )
        val header = node(
            2,
            1,
            "android.widget.LinearLayout",
            "vid" to "header",
            "clickable" to false,
            "visibleToUser" to true,
        ).apply {
            children += listOf(title, close)
        }

        val adText = node(
            6,
            5,
            "android.widget.TextView",
            "vid" to "ad_text",
            "text" to "广告",
            "clickable" to false,
            "visibleToUser" to true,
        )
        val skipButton = node(
            7,
            5,
            "android.widget.TextView",
            "vid" to "skip_btn",
            "text" to "5秒跳过",
            "clickable" to true,
            "visibleToUser" to true,
        )
        val image = node(
            8,
            5,
            "android.widget.ImageView",
            "vid" to "ad_image",
            "clickable" to false,
            "visibleToUser" to true,
        )
        val dialog = node(
            5,
            1,
            "android.widget.LinearLayout",
            "vid" to "dialog",
            "clickable" to false,
            "visibleToUser" to true,
        ).apply {
            children += listOf(adText, skipButton, image)
        }

        val root = node(
            1,
            -1,
            "android.widget.FrameLayout",
            "clickable" to false,
            "visibleToUser" to true,
        ).apply {
            children += listOf(header, dialog)
        }

        val nodes = listOf(root, header, title, close, dialog, adText, skipButton, image)
        val nodesById = nodes.associateBy { it.id }
        val named = mapOf(
            "root" to root,
            "title" to title,
            "ad_close" to close,
            "dialog" to dialog,
            "ad_text" to adText,
            "skip_btn" to skipButton,
            "ad_image" to image,
        )
        return Fixture(root, MemoryNodeAdapter(nodesById), named)
    }

    private fun compile(source: String): Selector {
        return when (val result = Selector.compile(source)) {
            is SelectorCompileResult.Success -> result.value
            is SelectorCompileResult.Failure ->
                throw AssertionError("Expected valid selector but got error: ${result.error.message}")
        }
    }

    private fun queryIds(
        fixture: Fixture,
        source: String,
        options: MatchOptions = MatchOptions(false),
    ): List<Int> = fixture.adapter
        .querySelectorAll(fixture.root, compile(source), options)
        .map { it.id }

    @Test
    fun compileAcceptsValidAndRejectsInvalidSyntax() {
        val valid = Selector.compile("[vid=\"ad_close\"][visibleToUser=true]")
        assertTrue(valid is SelectorCompileResult.Success)
        assertEquals(
            "[vid=\"ad_close\"][visibleToUser=true]",
            valid.value.toString(),
        )

        val invalidSyntax = Selector.compile("[vid=\"x\"")
        assertTrue(invalidSyntax is SelectorCompileResult.Failure)
        val syntaxError = (invalidSyntax as SelectorCompileResult.Failure).error
        assertEquals("']'", syntaxError.expected)
        assertEquals("EOF", syntaxError.actual)
        assertEquals(8, syntaxError.index)
        assertNull(syntaxError.detail)
        assertThrows(SelectorSyntaxException::class.java) { invalidSyntax.value }

        val empty = Selector.compile("")
        assertTrue(empty is SelectorCompileResult.Failure)
        val emptyError = (empty as SelectorCompileResult.Failure).error
        assertEquals(SelectorSyntaxException::class.java, emptyError.javaClass)
        assertEquals(0, emptyError.index)
        assertEquals(0, emptyError.range.start)

        val invalidRegex = Selector.compile("[text~=\"[\"]")
        assertTrue(invalidRegex is SelectorCompileResult.Failure)
        val regexError = (invalidRegex as SelectorCompileResult.Failure).error
        assertEquals("valid regular expression string", regexError.expected)
        assertNotNull(regexError.detail)
        assertTrue(regexError.detail!!.isNotBlank())
        assertEquals(7, regexError.range.start)
    }

    @Test
    fun validateTypeUsesDefaultSelectorTypeModel() {
        val webModel = createDefaultSelectorTypeModel(true)
        val standardModel = createDefaultSelectorTypeModel(false)

        fun validate(source: String, model: SelectorTypeModel = webModel): SelectorTypeResult =
            compile(source).validateType(model)

        assertTrue(validate("[vid=\"ad_close\"][visibleToUser=true]") is SelectorTypeResult.Success)
        assertTrue(validate("[getChild(-1).vid=\"ad_image\"]") is SelectorTypeResult.Success)
        assertTrue(validate("[text~=\".*跳过.*\"]") is SelectorTypeResult.Success)
        assertTrue(validate("[_id=1]") is SelectorTypeResult.Success)
        assertTrue(validate("[_pid=1]") is SelectorTypeResult.Success)

        val standardWebField = validate("[_id=1]", standardModel)
        assertTrue(standardWebField is SelectorTypeResult.Failure)
        assertEquals(
            SelectorTypeErrorKind.UnknownIdentifier,
            (standardWebField as SelectorTypeResult.Failure).error.kind,
        )

        val unknown = validate("[unknownProp=true]")
        assertTrue(unknown is SelectorTypeResult.Failure)
        val unknownError = (unknown as SelectorTypeResult.Failure).error
        assertEquals(SelectorTypeErrorKind.UnknownIdentifier, unknownError.kind)
        assertEquals("unknownProp", unknownError.expression)

        val operandMismatch = validate("[clickable=\"yes\"]")
        assertTrue(operandMismatch is SelectorTypeResult.Failure)
        val operandError = (operandMismatch as SelectorTypeResult.Failure).error
        assertEquals(SelectorTypeErrorKind.OperandTypeMismatch, operandError.kind)
        assertEquals("boolean", operandError.expected)
        assertEquals("string", operandError.actual)

        val argumentMismatch = validate("[getChild(\"x\").vid=\"a\"]")
        assertTrue(argumentMismatch is SelectorTypeResult.Failure)
        val argumentError = (argumentMismatch as SelectorTypeResult.Failure).error
        assertEquals(SelectorTypeErrorKind.ArgumentTypeMismatch, argumentError.kind)
        assertEquals("int", argumentError.expected)
        assertEquals("string", argumentError.actual)
    }

    @Test
    fun fastQueryListMatchesOfficialEligibility() {
        val supported = compile("[vid=\"ad_close\"][visibleToUser=true]")
        assertEquals(1, supported.fastQueryList.size)
        assertEquals(FastQuery.Vid("ad_close"), supported.fastQueryList.single())

        val textFastQuery = compile("[text=\"广告\"]")
        assertEquals(1, textFastQuery.fastQueryList.size)
        assertEquals(
            FastQuery.Text("广告", CompareOperator.Equal),
            textFastQuery.fastQueryList.single(),
        )

        val unsupportedSources = listOf(
            "[clickable=true][vid=\"x\"]",
            "[text~=\".*跳过.*\"]",
            "[text=\"广告\"] + @ImageView",
        )
        unsupportedSources.forEach { source ->
            val selector = compile(source)
            assertEquals("fastQueryList should be empty for $source", 0, selector.fastQueryList.size)
        }
    }

    @Test
    fun matchesBasicAttributesAndRelationsOnMemoryTree() {
        val fixture = fixture()
        val adapter = fixture.adapter
        val root = fixture.root
        val close = fixture.nodes.getValue("ad_close")
        val dialog = fixture.nodes.getValue("dialog")
        val skipButton = fixture.nodes.getValue("skip_btn")

        val basicSelector = compile("[vid=\"ad_close\"][visibleToUser=true]")
        assertEquals(close, basicSelector.match(close, adapter))
        assertNull(compile("[vid=\"ad_close\"][clickable=false]").match(close, adapter))
        assertEquals(listOf(4, 7), queryIds(fixture, "[clickable=true]"))
        assertEquals(listOf(6), queryIds(fixture, "[text=\"广告\"]"))

        assertEquals(listOf(7), queryIds(fixture, "[vid=\"dialog\"] > [vid=\"skip_btn\"]"))
        assertEquals(
            emptyList<Int>(),
            queryIds(fixture, "[vid=\"dialog\"] > [vid=\"title\"]"),
        )
        assertEquals(
            emptyList<Int>(),
            queryIds(fixture, "[name=\"android.widget.FrameLayout\"] > [vid=\"skip_btn\"]"),
        )

        assertEquals(
            listOf(7),
            queryIds(fixture, "[vid=\"ad_text\"] + [vid=\"skip_btn\"]"),
        )
        assertEquals(
            emptyList<Int>(),
            queryIds(fixture, "[vid=\"skip_btn\"] + [vid=\"ad_text\"]"),
        )

        assertEquals(
            listOf(6),
            queryIds(fixture, "[vid=\"skip_btn\"] - [vid=\"ad_text\"]"),
        )
        assertEquals(
            emptyList<Int>(),
            queryIds(fixture, "[vid=\"ad_text\"] - [vid=\"skip_btn\"]"),
        )

        val targetSelector = compile("@[vid=\"dialog\"] > [vid=\"skip_btn\"]")
        assertEquals(dialog, targetSelector.match(skipButton, adapter))
        assertEquals(listOf(5), queryIds(fixture, "@[vid=\"dialog\"] > [vid=\"skip_btn\"]"))

        assertEquals(listOf(5), queryIds(fixture, "[getChild(-1).vid=\"ad_image\"]"))
        assertEquals(
            emptyList<Int>(),
            queryIds(fixture, "[getChild(-1).vid=\"image\"]"),
        )
        assertEquals(listOf(5), queryIds(fixture, "[getChild(-2).vid=\"skip_btn\"]"))
        assertEquals(listOf(5), queryIds(fixture, "[getChild(0).text=\"广告\"]"))

        assertEquals(listOf(3, 7), queryIds(fixture, "[text~=\".*跳过.*\"]"))
        assertEquals(
            emptyList<Int>(),
            queryIds(fixture, "[text~=\"跳过\"]"),
        )
        assertEquals(listOf(7), queryIds(fixture, "[text!~=\".*广告.*\"][clickable=true]"))

        assertEquals(
            listOf(4),
            queryIds(
                fixture,
                "[vid=\"ad_close\"][visibleToUser=true]",
                MatchOptions(fastQuery = true),
            ),
        )
        assertEquals(
            listOf(7),
            queryIds(
                fixture,
                "[vid=\"dialog\"] > [vid=\"skip_btn\"]",
                MatchOptions(fastQuery = true),
            ),
        )
    }
}
