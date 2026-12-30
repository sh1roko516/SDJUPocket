package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.extensions.PluginJson
import org.junit.Assert.*
import org.junit.Test

class NativePageTest {
    private val text = """{"id":"name","type":"text","label":"今日计划"}"""
    private val progress = """{"id":"bar","type":"progress","label":"进度","value":20}"""
    private val toggle = """{"id":"read","type":"toggle","label":"阅读","checked":0}"""
    private val button = """{"id":"reset","type":"button","label":"重置","hint":"重新开始"}"""
    private val choice = """{"id":"filter","type":"choice","label":"筛选","options":["全部","未完成"],"selected":0}"""
    private val header = section("header", "概况", "$text,$progress")
    private val tasks = section("tasks", "", "$toggle,$button,$choice")
    private val full = render("$header,$tasks")

    private fun section(id: String, title: String, nodes: String) =
        """{"id":"$id","title":"$title","nodes":[$nodes]}"""
    private fun render(sections: String, state: String = "") =
        """{"op":"render","state":"$state","sections":[$sections]}"""
    private fun patch(nodes: String, state: String = "") =
        """{"op":"patch","state":"$state","changes":[$nodes]}"""
    private fun page(json: String, previous: NativePage? = null) =
        NativePageCodec.apply(previous, PluginJson(json, maxStringLength = 2048).parse())

    private fun reject(json: String, previous: NativePage? = null) {
        assertThrows(json.take(160), IllegalArgumentException::class.java) { page(json, previous) }
    }

    @Test fun acceptsOnlyCurrentInteractiveActionsInCanonicalForm() {
        val frame = page(full)
        assertTrue(frame.accepts(PageEvent("reset", "")))
        assertTrue(frame.accepts(PageEvent("read", "1")))
        assertTrue(frame.accepts(PageEvent("filter", "1")))
        for (event in listOf(
            PageEvent("missing", ""), PageEvent("tasks", ""), PageEvent("name", ""),
            PageEvent("bar", "20"), PageEvent("reset", "1"), PageEvent("read", "0"),
            PageEvent("read", "true"), PageEvent("filter", "0"), PageEvent("filter", "01"),
            PageEvent("filter", "2"), PageEvent("filter", "-1"), PageEvent("filter", "未完成"),
        )) assertFalse(event.toString(), frame.accepts(event))

        val checked = page(patch(toggle.replace(":0", ":1")), frame)
        assertFalse(checked.accepts(PageEvent("read", "1")))
        assertTrue(checked.accepts(PageEvent("read", "0")))
        val disabled = page(patch(listOf(button, choice, toggle).joinToString(",") {
            it.dropLast(1) + ""","enabled":0}"""
        }), frame)
        assertFalse(disabled.accepts(PageEvent("reset", "")))
        assertFalse(disabled.accepts(PageEvent("read", "1")))
        assertFalse(disabled.accepts(PageEvent("filter", "1")))
    }

    @Test fun patchReusesUnchangedSectionsAndSiblingsAndPreservesOriginalState() {
        val before = page(full)
        assertSame(before, page(patch(toggle), before))
        val stateOnly = page(patch(toggle, "next"), before)
        assertSame(before.sections, stateOnly.sections)
        val after = page(patch("$button,${toggle.replace(":0", ":1")}", "updated"), before)
        assertSame(before.sections[0], after.sections[0])
        assertNotSame(before.sections[1], after.sections[1])
        assertSame(before.sections[1].nodes[1], after.sections[1].nodes[1])
        assertSame(before.sections[1].nodes[2], after.sections[1].nodes[2])
        assertEquals("updated", after.state)
        assertTrue((after.sections[1].nodes[0] as PageNode.Toggle).checked)
        assertFalse((before.sections[1].nodes[0] as PageNode.Toggle).checked)
        assertEquals("", before.state)
    }

    @Test fun renderReordersAndMovesExistingNodesById() {
        val old = page(full)
        assertSame(old, page(full, old))
        val moved = page(render("$tasks," + section("new", "移动", progress)), old)
        assertSame(old.sections[1], moved.sections[0])
        assertSame(old.sections[0].nodes[1], moved.sections[1].nodes[0])
        assertNotSame(old.sections[0], moved.sections[1])
        val reduced = page(render(header), moved)
        assertFalse(reduced.accepts(PageEvent("reset", "")))
    }

    @Test fun patchRequiresExistingMatchingIdsAndKindsAndIsAtomic() {
        val old = page(full)
        reject(patch(toggle))
        val first = toggle.replace(":0", ":1")
        for (invalid in listOf(
            patch(""), patch("$first,$first"), patch("$first,${text.replace("name", "unknown")}"),
            patch("$first,${text.replace("name", "reset")}"), patch(text.replace("name", "tasks")),
            patch("""{"id":"reset","type":"button"}"""), patch("123"),
            patch(button).replace(""""changes":""", """"unused":1,"changes":"""),
        )) {
            reject(invalid, old)
            assertTrue(old.accepts(PageEvent("read", "1")))
        }
    }

    @Test fun shapeAndIdsAreStrict() {
        for (invalid in listOf(
            full.replace("render", "show"), full.replace(""""state":"",""", ""),
            full.replace(""""sections":""", """"other":1,"sections":"""),
            render(""), render("123"), render("$header,$header"),
            render(section("tasks", "", "")), render(section("tasks", "", "123")),
            full.replace(""""title":"概况"""", """"title":"概况","other":1"""),
            full.replace("name", "tasks"), full.replace("name", "filter"),
            full.replace("name", "A"), full.replace("name", "1node"),
            full.replace("header", "h".repeat(33)), full.replace("name", "t".repeat(33)),
            full.replace("text", "image"), full.replace(""""type":"text"""", """"type":"text","enabled":1"""),
            full.replace(""""checked":0""", """"checked":2"""), full.replace(""""checked":0""", """"checked":"0""""),
            full.replace(""""value":20""", """"value":101"""), full.replace(""""selected":0""", """"selected":2"""),
            full.replace(""""全部","未完成"""", """"全部""""), full.replace("未完成", "全部"),
            full.replace(""""未完成"""", "42"), full.replace(""""未完成"""", """"a","b","c","d""""),
            full.replace(""""type":"button"""", """"type":"button","enabled":2"""),
        )) reject(invalid)
    }

    @Test fun stateUsesUtf8AndLabelsUseUtf16WithoutUnsafeCharacters() {
        val state = "🎓".repeat(512)
        assertEquals(state, page(render(header, state)).state)
        reject(render(header, state + "a"))
        val valid = full.replace("今日计划", "🎓".repeat(32))
        assertEquals(64, page(valid).sections.first().nodes.first().label.length)
        reject(valid.replaceFirst("🎓", "🎓a"))
        reject(full.replace("概况", "题".repeat(41)))
        reject(full.replace("重新开始", "简".repeat(161)))
        reject(full.replace("全部", "项".repeat(17)))
        reject(full.replace("今日计划", ""))
        for (bad in listOf("\\n", "\\t", "\\u0000", "\\u0085", "\\u202e", "\\u2067", "\\u2028", "\\uD800")) {
            reject(full.replace("今日计划", "ab${bad}c"))
            reject(render(header, bad))
        }
    }

    @Test fun allCardinalityLimitsAreEnforcedBeforePublication() {
        fun group(index: Int, count: Int) = section("s$index", "", (1..count).joinToString(",") {
            text.replace("name", "n${index}_$it")
        })
        fun groups(size: Int, count: Int = 1) = (1..size).joinToString(",") { group(it, count) }
        assertEquals(32, page(render(groups(32))).sections.size)
        assertEquals(6, page(render(groups(6, 16))).sections.size)
        reject(render(groups(33)))
        reject(render(groups(1, 17)))
        reject(render(groups(6, 16) + "," + group(7, 1)))
    }
}
