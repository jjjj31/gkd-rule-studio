package com.gkdrulebuilder.android.domain.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

private val CONTRACT_JSON = Json {
    ignoreUnknownKeys = true
}

private val FIXTURE_DIRECTORIES = listOf(
    "01-snapshot-normalize",
    "02-node-pick",
    "03-selector-validate",
)

private val OPERATIONS_BY_DIRECTORY = mapOf(
    "01-snapshot-normalize" to "snapshot-normalize",
    "02-node-pick" to "node-pick",
    "03-selector-validate" to "selector-validate",
)

data class FixturePair(
    val dir: String,
    val stem: String,
    val inputFile: File,
    val expectedFile: File,
) {
    override fun toString(): String = "$dir/$stem"
}

private fun findRepoRoot(): File {
    var current = File(".").absoluteFile.normalize()
    while (true) {
        if (File(current, "contracts/fixtures").isDirectory) {
            return current
        }
        current = current.parentFile
            ?: error("Unable to locate repository root containing contracts/fixtures from ${File(".").absolutePath}")
    }
}

private fun fixturesRoot(): File = File(findRepoRoot(), "contracts/fixtures")

private fun listFixturePairs(): List<FixturePair> {
    val fixturesRoot = fixturesRoot()
    val pairs = mutableListOf<FixturePair>()
    for (dir in FIXTURE_DIRECTORIES) {
        val dirFile = File(fixturesRoot, dir)
        check(dirFile.isDirectory) { "Missing contract fixture directory: $dirFile" }
        val files = dirFile.listFiles()
            ?.filter { it.isFile }
            ?.sortedBy { it.name }
            .orEmpty()
        val inputFiles = files.filter { it.name.endsWith(".input.json") }
        val expectedFiles = files.filter { it.name.endsWith(".expected.json") }
        val inputStems = inputFiles.map { it.name.removeSuffix(".input.json") }.toSet()
        val expectedStems = expectedFiles.map { it.name.removeSuffix(".expected.json") }.toSet()
        check(inputStems == expectedStems) {
            "Unpaired fixture files in $dir: input=$inputStems expected=$expectedStems"
        }
        for (inputFile in inputFiles) {
            val stem = inputFile.name.removeSuffix(".input.json")
            pairs.add(
                FixturePair(
                    dir = dir,
                    stem = stem,
                    inputFile = inputFile,
                    expectedFile = File(dirFile, "$stem.expected.json"),
                ),
            )
        }
    }
    return pairs
}

@RunWith(Parameterized::class)
class DomainCoreContractsTest(
    private val fixture: FixturePair,
) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun fixtures(): List<Array<Any>> =
            listFixturePairs().map { arrayOf<Any>(it) }
    }

    @Test
    fun matchesGoldenContractExactly() {
        val input = readJsonObject(fixture.inputFile)
        val expectedEnvelope = readJsonObject(fixture.expectedFile)

        assertEquals("input.schemaVersion", 1, input.getValue("schemaVersion").jsonPrimitive.int)
        assertEquals(
            "expected.schemaVersion",
            1,
            expectedEnvelope.getValue("schemaVersion").jsonPrimitive.int,
        )

        val operation = input.getValue("operation").jsonPrimitive.content
        assertEquals(
            "operation for ${fixture.dir}",
            OPERATIONS_BY_DIRECTORY.getValue(fixture.dir),
            operation,
        )

        val actualResult = runFixture(operation, input)
        val expectedResult = expectedEnvelope.getValue("result")
        assertEquals(fixture.toString(), expectedResult, actualResult)

        when (operation) {
            "snapshot-normalize" -> {
                val root = actualResult.getValue("root").jsonObject
                assertFalse("root must not expose screenshotUrl", root.containsKey("screenshotUrl"))
                assertFalse(
                    "golden snapshot fixture must not expose screenshotUrl",
                    expectedResult.toString().contains("screenshotUrl"),
                )
                assertFalse(
                    "Android domain output must not contain blob URLs",
                    actualResult.toString().contains("blob:"),
                )
            }

            "node-pick" -> {
                assertFalse(
                    "node-pick contract must reference integers, not embedded attr",
                    actualResult.toString().contains("\"attr\""),
                )
                for (key in listOf(
                    "containingNodeIds",
                    "ancestorIds",
                    "siblingIds",
                    "nearbyTextNodeIds",
                )) {
                    val ids = actualResult.getValue(key).jsonArray
                    assertTrue("$key must contain integer IDs", ids.all { it.isJsonInt() })
                }
                val options = actualResult.getValue("selectionOptions").jsonArray
                assertTrue(
                    "selectionOptions.nodeId must be integers",
                    options.all { it.jsonObject.getValue("nodeId").isJsonInt() },
                )
            }

            "selector-validate" -> {
                val results = actualResult.getValue("results").jsonArray
                for (resultElement in results) {
                    val result = resultElement.jsonObject
                    assertTrue(
                        "unparsed must be boolean",
                        result.getValue("unparsed") is JsonPrimitive &&
                            result.getValue("unparsed").jsonPrimitive.isString.not(),
                    )
                    assertTrue(
                        "canFastQuery must be boolean",
                        result.getValue("canFastQuery") is JsonPrimitive,
                    )
                    val clickIds = result.getValue("clickIds").jsonArray.map { it.jsonPrimitive.int }
                    val supportIds = result.getValue("supportIds").jsonArray.map { it.jsonPrimitive.int }
                    assertEquals("clickIds must be sorted ascending", clickIds.sorted(), clickIds)
                    assertEquals("supportIds must be sorted ascending", supportIds.sorted(), supportIds)
                }
            }
        }
    }
}

class DomainCoreContractsCoverageTest {
    @Test
    fun fixtureDirectoriesContainAllPairedGoldenFiles() {
        val root = fixturesRoot()
        for (dir in FIXTURE_DIRECTORIES) {
            val dirFile = File(root, dir)
            assertTrue("Missing fixture directory $dirFile", dirFile.isDirectory)
            val files = dirFile.listFiles()
                ?.filter { it.isFile }
                ?.map { it.name }
                .orEmpty()
            val inputStems = files.filter { it.endsWith(".input.json") }
                .map { it.removeSuffix(".input.json") }
                .sorted()
            val expectedStems = files.filter { it.endsWith(".expected.json") }
                .map { it.removeSuffix(".expected.json") }
                .sorted()
            assertEquals("Fixture input/expected pairing in $dir", inputStems, expectedStems)
            assertTrue("Fixture directory $dir must not be empty", inputStems.isNotEmpty())
        }

        val pairs = listFixturePairs()
        val byDir = pairs.groupBy { it.dir }
        assertTrue(
            byDir.getValue("01-snapshot-normalize").map { it.stem }
                .containsAll(listOf("desktop-null-activity", "nested-app-snapshot")),
        )
        assertTrue(
            byDir.getValue("02-node-pick").map { it.stem }
                .containsAll(listOf("non-clickable-child", "visual-stack-overlap")),
        )
        assertTrue(
            byDir.getValue("03-selector-validate").map { it.stem }
                .contains("selector-cases"),
        )
    }

    @Test
    fun selectorSyntaxAndFastQueryHelpersMatchTypeScriptSemantics() {
        assertNull(validateGkdSelectorSyntax("[vid=\"close_btn\"][clickable=true][visibleToUser=true]"))
        assertTrue(canSelectorFastQuery("[vid=\"close_btn\"][clickable=true][visibleToUser=true]"))
        assertNull(validateGkdSelectorSyntax("[clickable=true][vid=\"x\"]"))
        assertFalse(canSelectorFastQuery("[clickable=true][vid=\"x\"]"))
        assertFalse(canSelectorFastQuery("   "))

        assertNotNull(validateGkdSelectorSyntax("not a selector ???"))
        assertFalse(canSelectorFastQuery("not a selector ???"))
        assertNotNull(validateGkdSelectorSyntax("[unknownProp=true]"))
        assertNotNull(validateGkdSelectorSyntax("[clickable=\"yes\"]"))
    }

    @Test
    fun selectorAdapterExposesNodeAttributesRelationsAndChildIndexing() {
        val snapshot = loadNormalizedSnapshotFromFixture("01-snapshot-normalize", "nested-app-snapshot")

        assertEquals(listOf(6), matchGkdSelectorString(snapshot, "[_id=6]").clickIds)
        assertEquals(
            listOf(2, 3),
            matchGkdSelectorString(snapshot, "[_pid=1]").clickIds,
        )
        assertEquals(
            listOf(2, 3),
            matchGkdSelectorString(
                snapshot,
                "[parent.id=\"com.demo.notes:id/toolbar\"]",
            ).clickIds,
        )
        assertEquals(
            listOf(6),
            matchGkdSelectorString(snapshot, "[desc=\"打开第一条笔记\"]").clickIds,
        )
        assertEquals(
            listOf(1),
            matchGkdSelectorString(
                snapshot,
                "[left=0][top=0][right=1080][bottom=140][width=1080][height=140]" +
                    "[childCount=2][index=0][depth=1][focusable=false]" +
                    "[checkable=false][checked=false][editable=false]" +
                    "[longClickable=false][clickable=true][visibleToUser=true]",
            ).clickIds,
        )
        assertEquals(
            listOf(1),
            matchGkdSelectorString(snapshot, "[getChild(1).vid=\"btn_search\"]").clickIds,
        )
        assertEquals(
            emptyList<Int>(),
            matchGkdSelectorString(snapshot, "[getChild(9).vid=\"btn_search\"]").clickIds,
        )
    }
}

private fun readJsonObject(file: File): JsonObject =
    CONTRACT_JSON.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject

private fun loadNormalizedSnapshotFromFixture(
    dir: String,
    stem: String,
): NormalizedSnapshot {
    val input = readJsonObject(File(File(fixturesRoot(), dir), "$stem.input.json"))
    val snapshotElement = input["snapshot"] ?: input.getValue("rawSnapshot")
    return CONTRACT_JSON.decodeFromJsonElement<RawGkdSnapshot>(
        snapshotElement,
    ).let { normalizeSnapshot(it, "contracts-fixture") }
}

private fun runFixture(operation: String, input: JsonObject): JsonObject = when (operation) {
    "snapshot-normalize" -> runSnapshotNormalize(input)
    "node-pick" -> runNodePick(input)
    "selector-validate" -> runSelectorValidate(input)
    else -> error("Unsupported contract operation: $operation")
}

private fun runSnapshotNormalize(input: JsonObject): JsonObject {
    val rawElement = input.getValue("rawSnapshot").jsonObject
    val raw = CONTRACT_JSON.decodeFromJsonElement<RawGkdSnapshot>(rawElement)
    val sourceName = (input["sourceName"] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?: "contracts-fixture"
    val snapshot = normalizeSnapshot(raw, sourceName)
    val rootNode = snapshot.nodes.firstOrNull { it.pid < 0 }

    val root = buildJsonObject {
        put("id", snapshot.id)
        put("appId", snapshot.appId)
        if (rawElement.containsKey("activityId")) {
            put("activityId", snapshot.activityId?.let(::JsonPrimitive) ?: JsonNull)
        }
        put("screenWidth", snapshot.screenWidth)
        put("screenHeight", snapshot.screenHeight)
        put("isLandscape", snapshot.isLandscape)
        put("sourceName", snapshot.sourceName)
        put("rootNodeId", rootNode?.let { JsonPrimitive(it.id) } ?: JsonNull)
        rawElement["appInfo"]?.let { put("appInfo", it) }
        rawElement["device"]?.let { put("device", it) }
        rawElement["gkdAppInfo"]?.let { put("gkdAppInfo", it) }
    }

    val nodes = buildJsonArray {
        for (node in snapshot.nodes) {
            add(normalizedNodeToJson(node))
        }
    }

    return buildJsonObject {
        put("root", root)
        put("nodes", nodes)
    }
}

private fun normalizedNodeToJson(node: NormalizedSnapshotNode): JsonObject = buildJsonObject {
    put("id", node.id)
    put("pid", node.pid)
    put("idQf", node.idQf?.let(::JsonPrimitive) ?: JsonNull)
    put("textQf", node.textQf?.let(::JsonPrimitive) ?: JsonNull)
    put("children", intArrayToJson(node.children))
    put("attr", snapshotAttrToJson(node.attr))
}

private fun snapshotAttrToJson(attr: SnapshotNodeAttr): JsonObject = buildJsonObject {
    putNullableString("id", attr.id)
    putNullableString("vid", attr.vid)
    put("name", attr.name)
    putNullableString("text", attr.text)
    putNullableString("desc", attr.desc)
    put("clickable", attr.clickable)
    put("focusable", attr.focusable)
    put("checkable", attr.checkable)
    put("checked", attr.checked)
    put("editable", attr.editable)
    put("longClickable", attr.longClickable)
    put("visibleToUser", attr.visibleToUser)
    put("left", attr.left)
    put("top", attr.top)
    put("right", attr.right)
    put("bottom", attr.bottom)
    put("width", attr.width)
    put("height", attr.height)
    put("childCount", attr.childCount)
    put("index", attr.index)
    put("depth", attr.depth)
}

private fun runNodePick(input: JsonObject): JsonObject {
    val snapshot = CONTRACT_JSON.decodeFromJsonElement<RawGkdSnapshot>(
        input.getValue("snapshot"),
    ).let { normalizeSnapshot(it, "contracts-fixture") }
    val point = CONTRACT_JSON.decodeFromJsonElement<NodePoint>(input.getValue("point"))
    val pick = pickNodeAtPoint(snapshot, point)

    if (pick == null) {
        return buildJsonObject {
            put("point", nodePointToJson(point))
            put("pickedNodeId", JsonNull)
            put("containingNodeIds", JsonArray(emptyList()))
            put("ancestorIds", JsonArray(emptyList()))
            put("siblingIds", JsonArray(emptyList()))
            put("clickableAncestorId", JsonNull)
            put("nearbyTextNodeIds", JsonArray(emptyList()))
            put("selectionOptions", JsonArray(emptyList()))
        }
    }

    return buildJsonObject {
        put("point", nodePointToJson(pick.point))
        put("pickedNodeId", pick.pickedNode.id)
        put("containingNodeIds", intArrayToJson(pick.containingNodes.map { it.id }))
        put("ancestorIds", intArrayToJson(pick.ancestors.map { it.id }))
        put("siblingIds", intArrayToJson(pick.siblings.map { it.id }))
        put(
            "clickableAncestorId",
            pick.clickableAncestor?.let { JsonPrimitive(it.id) } ?: JsonNull,
        )
        put("nearbyTextNodeIds", intArrayToJson(pick.nearbyTextNodes.map { it.id }))
        put(
            "selectionOptions",
            buildJsonArray {
                for (option in getNodeSelectionOptions(snapshot, pick)) {
                    add(
                        buildJsonObject {
                            put("nodeId", option.node.id)
                            put("role", option.role.contractValue())
                            put("label", option.label)
                            put("typeLabel", option.typeLabel)
                            put("clickable", option.clickable)
                            put("boundsLabel", option.boundsLabel)
                        },
                    )
                }
            },
        )
    }
}

private fun runSelectorValidate(input: JsonObject): JsonObject {
    val snapshot = CONTRACT_JSON.decodeFromJsonElement<RawGkdSnapshot>(
        input.getValue("snapshot"),
    ).let { normalizeSnapshot(it, "contracts-fixture") }
    val cases = input.getValue("cases").jsonArray

    return buildJsonObject {
        put(
            "results",
            buildJsonArray {
                for (caseElement in cases) {
                    val case = caseElement.jsonObject
                    val id = case.getValue("id").jsonPrimitive.content
                    val selector = case.getValue("selector").jsonPrimitive.content
                    val result = matchGkdSelectorString(snapshot, selector)
                    add(
                        buildJsonObject {
                            put("id", id)
                            put("selector", selector)
                            put("unparsed", result.unparsed)
                            put(
                                "hasUnparsedReason",
                                !result.unparsedReason.isNullOrBlank(),
                            )
                            put("canFastQuery", result.canFastQuery)
                            put("clickIds", intArrayToJson(result.clickIds.sorted()))
                            put("supportIds", intArrayToJson(result.supportIds.sorted()))
                        },
                    )
                }
            },
        )
    }
}

private fun nodePointToJson(point: NodePoint): JsonObject = buildJsonObject {
    put("x", point.x)
    put("y", point.y)
}

private fun intArrayToJson(values: List<Int>): JsonArray =
    buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }

private fun SelectionRole.contractValue(): String = when (this) {
    SelectionRole.PICKED -> "picked"
    SelectionRole.CLICKABLE_ANCESTOR -> "clickable-ancestor"
    SelectionRole.OVERLAP -> "overlap"
}

private fun JsonObjectBuilder.putNullableString(key: String, value: String?) {
    put(key, value?.let(::JsonPrimitive) ?: JsonNull)
}

private fun JsonElement.isJsonInt(): Boolean =
    this is JsonPrimitive && !isString && content.toIntOrNull() != null
