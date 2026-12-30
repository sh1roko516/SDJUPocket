package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.extensions.PluginJson
import org.junit.Assert.*
import org.junit.Test

class NativePageTest {
    @Test fun calendarAndToolbarUseOnlyCurrentFrameTargets() {
        val calendar = """{"type":"calendar","id":"dates","label":"学年","start":"2026-12-28","selected":1,"counts":["","1,2,0,0,0,0,0"]}"""
        val menu = choice.replace("choice", "menu")
        val frame = """{"op":"render","state":"","title":"教学日历","actions":["filter"],"sections":[{"id":"s","title":"","nodes":[$menu,$calendar]}]}"""
        val initial = page(frame)
        assertTrue(initial.accepts(PageEvent("dates", "2")))
        for (value in listOf("0", "3", "02", "1,1")) assertFalse(initial.accepts(PageEvent("dates", value)))
        assertTrue(initial.accepts(PageEvent("filter", "1")))
        assertFalse(initial.accepts(PageEvent("filter", "0")))
        val changed = page(patch(calendar.replace("2026-12-28", "2027-01-04")), initial)
        assertEquals("教学日历", changed.title)
        assertEquals(listOf("filter"), changed.actions)
        reject(frame.replace("2026-12-28", "2026-12-29"))
        reject(frame.replace("2026-12-28", "2026-02-29"))
        reject(frame.replace("1,2,", "1,,"))
        reject(frame.replace("1,2,", "1,100,"))
        reject(frame.replace("1,2,", "1,"))
        reject(frame.replace("[\"filter\"]", "[\"dates\"]"))
        reject(frame.replace("[\"filter\"]", "[\"filter\",\"filter\"]"))
        reject(patch(menu.replace("筛选", "x".repeat(13))), initial)
    }

    private val text = """{"id":"name","type":"text","label":"今日计划"}"""
    private val progress = """{"id":"bar","type":"progress","label":"进度","value":20}"""
    private val toggle = """{"id":"read","type":"toggle","label":"阅读","checked":0}"""
    private val button = """{"id":"reset","type":"button","label":"重置","hint":"重新开始"}"""
    private val choice = """{"id":"filter","type":"choice","label":"筛选","options":["全部","未完成"],"selected":0}"""
    private val tabs = choice.replace("choice", "tabs")
    private val record = """{"id":"item","type":"record","label":"事项"}"""
    private val metrics = """{"id":"stats","type":"metrics","label":"概况","labels":["已读","总数"],"values":["2","12"]}"""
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

    private val spans = """{"row":0,"col":1,"label":"课程","hint":"教室","span":2,"tone":"accent"}"""
    private val grid = """{"id":"days","type":"grid","label":"日期","columns":["一","二"],"rows":["上","下",""],"cells":[$spans,{"row":1,"col":0,"label":"","enabled":0}],"activeColumn":0}"""
    private val pager = """{"id":"week","type":"pager","label":"日期","index":1,"count":3}"""
    private val field = """{"label":"姓名","value":"","max":3}"""
    private val form = """{"id":"edit","type":"form","label":"编辑","fields":[$field],"submit":"保存"}"""

    @Test fun pagerAndBackAreBoundToTheCurrentFrame() {
        val forward = render(section("body", "", pager))
        val nested = forward.dropLast(1) + ""","back":1}"""
        val start = page(nested)
        val back = PageEvent("@back", "")
        assertTrue(start.accepts(back))
        assertFalse(start.accepts(PageEvent("@back", "0")))
        assertTrue(start.accepts(PageEvent("week", "open")))
        assertTrue(start.accepts(PageEvent("week", "next")))
        assertFalse(start.accepts(PageEvent("week", "previous")))
        val last = page(patch(pager.replace(""""index":1""", """"index":3""")), start)
        assertFalse(last.accepts(PageEvent("week", "next")))
        assertTrue(last.accepts(PageEvent("week", "previous")))
        assertTrue(last.accepts(back))
        assertFalse(page(forward, start).accepts(back))
        reject(nested.replace(""""back":1""", """"back":0"""))
        reject(patch(pager).dropLast(1) + ""","back":1}""", start)
        for (invalid in listOf(":0,", ":4,")) reject(forward.replace(":1,", invalid))
        reject(forward.replace(":3}", ":31}"))
    }

    @Test fun sparseGridAcceptsOnlyAnchorsAndAvailableEmptyCells() {
        val before = render(section("body", "", grid))
        val frame = page(before)
        for (value in listOf("0,1", "0,0", "2,0", "2,1")) assertTrue(frame.accepts(PageEvent("days", value)))
        for (value in listOf("1,1", "1,0", "3,0", "2,2", "00,1", "-1,0", "1,", "0a1", "", "0,1,0")) {
            assertFalse(value, frame.accepts(PageEvent("days", value)))
        }
        val sparse = page(patch(grid.dropLast(1) + ""","empty":0}"""), frame)
        assertTrue(sparse.accepts(PageEvent("days", "0,1")))
        assertFalse(sparse.accepts(PageEvent("days", "0,0")))
        for (broken in listOf(
            before.replace(spans, "$spans,$spans"),
            before.replace(""""col":0""", """"col":1"""),
            before.replace(""""span":2""", """"span":0"""),
            before.replace(""""span":2""", """"span":2147483647"""),
            before.replace(""""activeColumn":0""", """"activeColumn":2"""),
            before.replace("accent", "pink"), before.replace("教室", "室".repeat(81)),
            before.replace(""""row":0""", """"row":3"""), before.replace(""""col":1""", """"col":2"""),
            before.replace(""""一","二"""", ""), before.replace(""""label":"课程"""", """"name":"课程""""),
        )) reject(broken)
    }

    @Test fun gridLimitIncludesImplicitCellsAndUnaffectedSectionsAfterPatch() {
        fun matrix(id: String, width: Int, height: Int): String {
            fun labels(n: Int) = List(n) { "\"\"" }.joinToString(",")
            return """{"id":"$id","type":"grid","label":"格","columns":[${labels(width)}],"rows":[${labels(height)}],"cells":[]}"""
        }
        val left = section("one", "", matrix("a", 7, 16))
        val before = page(render(left + "," + section("two", "", matrix("b", 1, 16))))
        assertTrue(before.accepts(PageEvent("a", "15,6")))
        reject(patch(matrix("b", 2, 9)), before)
        reject(render(section("too", "", matrix("a", 7, 16) + "," + matrix("b", 2, 9))))
        reject(render(section("wide", "", matrix("a", 8, 1))))
        reject(render(section("long", "", matrix("a", 1, 17))))
    }

    @Test fun formValuesAreBoundedAndSubmittedTogetherAsText() {
        val frame = page(render(section("body", "", form)))
        for (value in listOf("""[""]""", """["课程"]""", """["🎓A"]""", """["a\"b"]""")) {
            assertTrue(value, frame.accepts(PageEvent("edit", value)))
        }
        for (value in listOf("", "[]", "[1]", """ ["a"]""", """["OK",""]""", """["🎓🎓"]""", """[" a"]""",
            """["a\u202eb"]""", """["\uD800"]""", """["a"],"extra":1""", """["a\nb"]""")) {
            assertFalse(value, frame.accepts(PageEvent("edit", value)))
        }
        for (invalid in listOf(
            form.replace(":3", ":0"), form.replace(":3", ":97"), form.replace(""""value":""""", """"value":"超长默认值""""),
            form.replace(field, ""), form.replace(field, List(9) { field }.joinToString(",")), form.replace("保存", ""),
        )) reject(patch(invalid), frame)
        val many = page(patch(form.replace(field, List(8) { field.replace(":3", ":96") }.joinToString(","))), frame)
        val values = List(8) { "\"" + "课".repeat(96) + "\"" }.joinToString(",", "[", "]")
        assertFalse(many.accepts(PageEvent("edit", values)))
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

    @Test fun tabsShareSelectionRulesButCannotReplaceChoiceInAPatch() {
        val frame = page(render(section("tools", "", tabs)))
        val selected = page(patch(tabs.replace(":0", ":1")), frame)
        assertEquals(1, (selected.sections.single().nodes.single() as PageNode.Tabs).selected)
        assertTrue(frame.accepts(PageEvent("filter", "1")))
        assertTrue(selected.accepts(PageEvent("filter", "0")))
        for (value in listOf("", "0", "01", "2", "未完成")) {
            assertFalse(frame.accepts(PageEvent("filter", value)))
        }
        val disabled = page(patch(tabs.dropLast(1) + ""","enabled":0}"""), frame)
        assertFalse(disabled.accepts(PageEvent("filter", "1")))
        reject(patch(tabs), page(full))
        for (invalid in listOf(
            choice, tabs.replace(":0", ":2"), tabs.replace("未完成", "全部"),
            tabs.replace("全部", "项".repeat(17)), tabs.replace("筛选", "题".repeat(65)),
            tabs.dropLast(1) + ""","hint":"${"题".repeat(161)}"}""",
        )) reject(patch(invalid), frame)
    }

    @Test fun recordsAreReadOnlyAndOnlyTheirDisplayFieldsHaveTheLongerLimit() {
        val frame = page(render(section("list", "", record)))
        assertEquals(PageNode.Record("item", "事项"), frame.sections.single().nodes.single())
        assertFalse(frame.accepts(PageEvent("item", "")))
        val long = "🎓".repeat(128)
        val expanded = record.replace("事项", long).dropLast(1) +
            ""","hint":"$long","detail":"$long","badge":"$long","tone":"urgent"}"""
        val changed = page(patch(expanded), frame)
        assertEquals(PageNode.Record("item", long, long, long, long, "urgent"), changed.sections.single().nodes.single())
        assertSame(frame, page(patch(record.dropLast(1) + ""","hint":"","detail":"","badge":"","tone":"normal"}"""), frame))
        reject(patch(expanded.replace("urgent", "danger")), frame)
        reject(patch(record.dropLast(1) + ""","enabled":1}"""), frame)
        for (field in listOf("label", "hint", "detail", "badge")) {
            for (bad in listOf(long + "x", "a\\u202eb", " 中文")) {
                reject(patch(expanded.replace(""""$field":"$long"""", """"$field":"$bad"""")), frame)
            }
        }
    }

    @Test fun metricsRequirePairedLabelsAndValuesAndRejectEvents() {
        val frame = page(render(section("summary", "", metrics)))
        assertFalse(frame.accepts(PageEvent("stats", "")))
        val name = "项".repeat(16)
        val reading = "0".repeat(24)
        val three = metrics.replace(""""总数"""", """"$name","$name"""").replace(""""12"""", """"$reading","0"""")
        val changed = page(patch(three), frame).sections.single().nodes.single() as PageNode.Metrics
        assertEquals(listOf("已读", name, name), changed.labels)
        assertEquals(listOf("2", reading, "0"), changed.values)
        for (invalid in listOf(
            metrics.replace(""","总数"""", "").replace(""","12"""", ""),
            metrics.replace(""","12"""", ""), metrics.replace("12", "12\",\"13"),
            three.replace("已读", "已读\",\"已写").replace("2", "2\",\"3"),
            three.replace(name, name + "项"), three.replace(reading, reading + "0"),
            metrics.replace("总数", ""), metrics.replace("12", ""), metrics.replace(""""2"""", "2"),
            metrics.replace("总数", "a\\nb"), metrics.replace("12", "1\\u00002"),
            metrics.dropLast(1) + ""","hint":""}""", metrics.replace("概况", "项".repeat(65)),
        )) reject(patch(invalid), frame)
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
