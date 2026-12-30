package com.sh1roko.sdjupocket.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginCodecTest {
    @Test fun bundledExampleDecodesToRestrictedHostOperations() {
        val archive = zip(
            MANIFEST to example(MANIFEST),
            "views/" to byteArrayOf(),
            VIEW to example(VIEW),
        )
        val parsed = PluginCodec.parse(PluginCodec.read(archive.inputStream()))
        assertEquals("community.examcountdown", parsed.id)
        assertEquals("0.1.0", parsed.version)
        assertEquals("community.examples", parsed.source)
        assertEquals("考试倒计时", parsed.name)
        assertEquals(setOf(PluginCodec.EXAMS_READ), parsed.permissions)
        assertTrue(parsed.sha256.matches(Regex("[0-9a-f]{64}")))
        val card = parsed.cards.single()
        assertEquals("community.examcountdown/next", card.id)
        assertEquals("下一场考试", card.title)
        assertEquals(
            PluginNode.Group(listOf(
                PluginNode.Title("考试倒计时"),
                PluginNode.NextExam,
                PluginNode.Button("查看考试安排"),
            )),
            card.root,
        )
    }

    private val agenda = """{"id":"day-plan","title":"今天","cards":["hello"]}"""
    private val launch = """{"type":"openPage","page":"day-plan"}"""

    private fun pagePackage(
        pages: String = "[$agenda]",
        link: String = launch,
        content: String = plain,
        min: Int = 3,
        owner: String = "community.hello",
    ): ByteArray {
        val root = manifest.replace("community.hello", owner)
            .replace("\"min\":1,\"max\":1", "\"min\":$min,\"max\":3")
            .replace("[$card]", """[$card,{"id":"start","view":"views/open.json"}],"pages":$pages""")
        return pack(root, content, "views/open.json" to link.toByteArray())
    }

    @Test fun pagesReferenceOnlyLocalCardsAndUseStableWorkspaceKeys() {
        val pkg = PluginCodec.parse(pagePackage())
        val page = pkg.pages.single()
        assertEquals("community.hello/page.day-plan", page.id)
        assertEquals("今天", page.title)
        assertEquals(listOf("community.hello/hello"), page.cardIds)
        assertEquals(PluginNode.OpenPage(page), pkg.cards.last().root)
        assertTrue(pkg.permissions.isEmpty())
        assertTrue(PluginCodec.parse(pack()).pages.isEmpty())
        val ordered = PluginCodec.parse(pagePackage(
            pages = "[${agenda.replace("[\"hello\"]", "[\"start\",\"hello\"]")}]",
            link = plain,
        ))
        assertEquals(ordered.cards.map { it.id }.reversed(), ordered.pages.single().cardIds)
    }

    @Test fun olderApisCannotSmugglePagesAndPageLinksAreBounded() {
        for (min in listOf(1, 2)) rejects(pagePackage(min = min))
        rejects(pack(manifest, launch))
        rejects(pagePackage(link = """{"type":"openPage","page":"other.app/page.day-plan"}"""))
        rejects(pagePackage(link = """{"type":"openPage","page":"day-plan","url":"https://example.org"}"""))
        rejects(pagePackage(content = group(listOf(group(listOf(launch))))))
        rejects(pagePackage(content = launch, link = plain))
        rejects(pagePackage(pages = "[$agenda,$agenda]"))
        rejects(pagePackage(pages = "[]"))
        rejects(pagePackage(pages = (1..5).joinToString(",", "[", "]") { agenda.replace("day-plan", "day-$it") }, link = plain))
        for (value in listOf("missing", "other.app/card", "host.home", "../hello", "official.study/home")) {
            rejects(pagePackage(pages = "[${agenda.replace("hello", value)}]", link = plain))
        }
        rejects(pagePackage(pages = """[{"id":"to--day","title":"日","cards":["hello"]}]""", link = plain))
        rejects(pagePackage(pages = """[{"id":"day","title":" ","cards":["hello"]}]""", link = plain))
        rejects(pagePackage(pages = """[{"id":"day","title":"日","cards":[]}]""", link = plain))
        rejects(pagePackage(pages = """[{"id":"day","title":"日","cards":["hello","hello"]}]""", link = plain))
        rejects(pagePackage(pages = """[{"id":"day","title":"日","cards":["hello"],"params":{}}]""", link = plain))
        rejects(pagePackage(owner = "community." + "x".repeat(82)))
    }

    @Test fun storedPackageSupportsPlainTextResourcesAndNoPermissions() {
        val view = """
            {"type":"list","children":[
              {"type":"title","text":"标题"},
              {"type":"text","resource":"resources/note.txt"},
              {"type":"status","text":"离线"},
              {"type":"progress","text":"进度","percent":60}
            ]}
        """.trimIndent()
        val bytes = zip(
            MANIFEST to withResources.toByteArray(), VIEW to view.toByteArray(),
            RESOURCE to "文本\r\n".toByteArray(), stored = true,
        )
        val parsed = PluginCodec.parse(bytes)
        assertEquals("local", parsed.source)
        assertEquals("community.hello", parsed.name)
        assertEquals(emptySet<String>(), parsed.permissions)
        assertEquals(
            PluginNode.Items(listOf(
                PluginNode.Title("标题"),
                PluginNode.Text("文本"),
                PluginNode.Status("离线"),
                PluginNode.Progress("进度", 60),
            )),
            parsed.cards.single().root,
        )
        assertTrue(PluginCodec.version("1.10.0") > PluginCodec.version("1.2.9"))
    }

    @Test fun rejectsUnknownFieldsCoercionCollidingKeysAndUnsafePayloads() {
        listOf(
            manifest + "{}",
            manifest.replace("\"id\":", "\"id\":\"first.id\",\"\\u0069d\":"),
            manifest.replace("\"min\":1", "\"min\":01"),
            manifest.replace("\"min\":1", "\"min\":\"1\""),
            manifest.replace("\"min\":1", "\"min\":1.0"),
            manifest.replace("\"min\":1", "\"min\":true"),
            manifest.replace("\"max\":1", "\"max\":1,"),
            manifest.replace("\"max\":1", "\"max\":1,\"extra\":1"),
            manifest.replace("declarative", "script"),
            manifest.replace("\"network\":[]", "\"network\":[\"https://example.org\"]"),
            manifest.replace("\"network\":[]", "\"network\":null"),
            manifest.replace("\"cards\":", "\"entry\":\"classes.dex\",\"cards\":"),
            manifest.replace("\"cards\":", "\"source\":\"file:///private\",\"cards\":"),
            manifest.replace("\"cards\":", "\"name\":\"\\u202eFake\",\"cards\":"),
            manifest.replace("\"cards\":", "\"name\":\"\\ud800\",\"cards\":"),
            manifest.replace("\"cards\":", "\"name\":\"<b>text</b>\",\"cards\":"),
            manifest.replace("\"cards\":", "\"name\":\"" + "a".repeat(513) + "\",\"cards\":"),
            "[".repeat(10_000),
        ).forEach { rejects(pack(it)) }
        rejects(zip(MANIFEST to manifest.toByteArray(), VIEW to byteArrayOf(0xff.toByte())))
    }

    @Test fun rejectsInvalidIdsVersionsAndPermissions() {
        listOf("host.core", "official.notice", "bad", ".bad", "Upper.Case", "test.a/b", "a." + "b".repeat(95))
            .forEach { rejects(pack(manifest.replace("community.hello", it))) }
        listOf("1", "1.0", "-1.0.0", "1.2.3.4", "1.02.3", "1.0.*", "2147483648.0.0", "1.0.0-beta")
            .forEach { rejects(pack(manifest.replace("1.0.0", it))) }
        listOf(
            manifest.replace("\"min\":1", "\"min\":0"),
            manifest.replace("\"min\":1", "\"min\":2"),
            manifest.replace("\"max\":1", "\"max\":0"),
            manifest.replace("[$card]", "[]"),
            manifest.replace("[$card]", "[$card,$card]"),
            manifest.replace("[$card]", (1..9).joinToString(",", "[", "]") { card.replace("hello", "test$it") }),
            manifest.replace(card, card.replace("hello", "other/id")),
            manifest.replace("[]", "[\"unknown\"]"),
            manifest.replace("\"permissions\":[]", "\"permissions\":[\"academic.exams.read\"]"),
            manifest.replace("\"requires\":{}", "\"requires\":{\"unknown\":\">=1.0.0 <2.0.0\"}"),
        ).forEach { rejects(pack(it)) }
        val exam = example(MANIFEST).decodeToString()
        val view = example(VIEW).decodeToString()
        listOf("1.*", ">=1.0.0", ">=2.0.0 <3.0.0", ">=0.1.0 <1.0.0", ">=2.0.0 <1.0.0", ">=1.0.0 <=2.0.0")
            .forEach { rejects(pack(exam.replace(">=1.0.0 <2.0.0", it), view)) }
        rejects(pack(exam.replace("\"academic.exams.read\"", "\"academic.exams.read\",\"academic.exams.read\""), view))
        rejects(pack(exam.replace("\"academic.exams.read\"", ""), view))
        rejects(pack(exam, view.replace("openExams", "openUrl")))
        rejects(pack(exam, view.replace("openExams", "install")))
        rejects(pack(exam, plain))
    }

    @Test fun componentTreeAndActionsAreBounded() {
        listOf(
            """{"type":"nextExam"}""",
            """{"type":"button","text":"打开","action":"openExams"}""",
            """{"type":"webview","url":"https://example.org"}""",
            """{"type":"text","text":"a","class":"java.lang.Runtime"}""",
            """{"type":"text","text":"<script>bad()</script>"}""",
            """{"type":"progress","text":"a","percent":101}""",
            """{"type":"progress","text":"a","percent":"20"}""",
            """{"type":"text","resource":"resources/note.txt"}""",
            """{"type":"group","children":[]}""",
            group(List(17) { plain }),
            group(List(4) { group(List(16) { plain }) }),
            (1..16).fold(plain) { child, _ -> group(listOf(child)) },
        ).forEach { rejects(pack(view = it)) }
        val depth16 = (1..15).fold(plain) { child, _ -> group(listOf(child)) }
        PluginCodec.parse(pack(view = depth16))
        val nodes64 = group(List(3) { group(List(16) { plain }) } + group(List(11) { plain }))
        PluginCodec.parse(pack(view = nodes64))
    }

    @Test fun referencesMustAccountForAllFilesAndTheirUses() {
        val ref = """{"type":"status","resource":"$RESOURCE"}"""
        val text = "note".toByteArray()
        rejects(zip(VIEW to plain.toByteArray()))
        rejects(zip(MANIFEST to manifest.toByteArray()))
        rejects(pack(manifest.replace(VIEW, "views/missing.json")))
        rejects(pack(withResources, ref))
        rejects(pack(withResources, plain, RESOURCE to text))
        rejects(pack(manifest, ref, RESOURCE to text))
        rejects(pack(withResources, ref.replace("note", "other"), RESOURCE to text))
        rejects(pack(withResources, ref.replace("status\"", "status\",\"text\":\"x\""), RESOURCE to text))
        rejects(pack(withResources, ref, RESOURCE to "<b>unsafe</b>".toByteArray()))
        rejects(pack(withResources.replace(RESOURCE, RESOURCE + "\",\"" + RESOURCE), ref, RESOURCE to text))
        rejects(pack(manifest, plain, "views/other.json" to plain.toByteArray()))
        rejects(pack(manifest, plain, RESOURCE to text))
    }

    @Test fun rejectsNonCanonicalPathsExecutablesAndExcessEntries() {
        listOf(
            "../x", "views/../a.json", "/views/a.json", "views\\a.json", "views//a.json",
            "views/A.json", "./manifest.json", "C:/views/a.json", "views/a.json\u0000",
            "views/script.js", "resources/main.dex", "classes.dex", "lib/arm64-v8a/lib.so", "app.apk",
        ).forEach { rejects(pack(manifest, plain, it to byteArrayOf())) }
        val entries = List(257) { "views/test$it.json" to byteArrayOf() }
        rejects(zip(*entries.toTypedArray()))
        rejects(pack(view = plain + " ".repeat(128 * 1024)))
        val tooLarge = List(65) { "views/test$it.json" to ByteArray(128 * 1024) }
        rejects(zip(*tooLarge.toTypedArray()))
        val stream = ByteArray(PluginCodec.MAX_ARCHIVE_BYTES + 50).inputStream()
        assertThrows(IllegalArgumentException::class.java) { PluginCodec.read(stream) }
        assertEquals(49, stream.available())
        rejects(ByteArray(PluginCodec.MAX_ARCHIVE_BYTES + 1))
    }

    @Test fun verifiesZipDirectoryAndLocalHeadersIncludingLinkTypesAndDescriptors() {
        val bytes = pack()
        PluginCodec.parse(bytes)
        rejects(bytes.copyOf(bytes.size - 1))
        rejects(bytes + 0)
        val central = buffer(bytes).getInt(bytes.size - 6)
        fun mutate(change: ByteBuffer.() -> Unit) = rejects(bytes.copyOf().also { buffer(it).change() })
        mutate { putInt(central + 38, 0xa1ff0000.toInt()) } // Unix symlink
        mutate { putInt(central + 38, 0x0400) } // reparse point
        mutate { putShort(central + 8, 1) } // encrypted
        mutate { putInt(central + 42, 1) } // unaccounted prefix
        mutate { putInt(central + 20, Int.MAX_VALUE) }
        mutate { putInt(central + 24, Int.MAX_VALUE) }
        mutate { put(central + 46, 'x'.code.toByte()) }
        mutate { put(30, 'x'.code.toByte()) }
        mutate { putShort(28, 0x7fff) }
        mutate { putInt(central - 4, 1) }
        mutate { putInt(central - 12, 0) }
        mutate { putInt(bytes.size - 6, -1) }
        mutate { putInt(bytes.size - 10, -1) }
        mutate { putShort(bytes.size - 14, 0) }
        // Forge the same smaller uncompressed size in both records. Inflater must still stop at the cap.
        val compressed = buffer(bytes).getInt(central + 20)
        val descriptor = 30 + MANIFEST.length + buffer(bytes).getShort(28) + compressed
        mutate { putInt(central + 24, 1); putInt(descriptor + 12, 1) }
        val second = central + 46 + MANIFEST.length + buffer(bytes).getShort(central + 30)
        mutate { putInt(second + 42, 0) } // overlapping local files
        val duplicate = pack(manifest, plain, "views/copy.json" to plain.toByteArray())
        val copy = "views/copy.json".toByteArray()
        for (offset in 0..duplicate.size - copy.size) {
            if (copy.indices.all { duplicate[offset + it] == copy[it] }) VIEW.toByteArray().copyInto(duplicate, offset)
        }
        rejects(duplicate)
    }

    @Test fun readCapabilitiesHaveUniqueLookupsAndStableStoragePositions() {
        assertEquals(mapOf(
            1 to "academic.exams.read", 2 to "schedule.next.read",
            3 to "study.assignments.read", 4 to "schedule.week.read",
            5 to "academic.exams.summary.read",
        ), PluginCapability.entries.associate { it.flag to it.permission })
        assertEquals(PluginCapability.entries.size, PluginCapability.entries.map { it.flag }.distinct().size)
        for (read in PluginCapability.entries) {
            assertEquals(read, PluginCapability.forPermission(read.permission))
            assertEquals(read, PluginCapability.forCapability(read.capability))
            assertTrue(PluginCodec.compatible(read.minApi, PluginCodec.API, setOf(read.permission)))
            assertTrue(!PluginCodec.compatible(read.minApi - 1, PluginCodec.API, setOf(read.permission)))
        }
    }

    @Test fun examSummaryKeepsAllFieldsAndCannotUseLegacyExamAccessOrPluginSettings() {
        val base = manifest.replace(""""min":1,"max":1""", """"min":7,"max":7""")
        val summary = base.replace(""""requires":{}""", """"requires":{"academic.exams.summary":">=1.0.0 <2.0.0"}""")
            .replace(""""permissions":[]""", """"permissions":["academic.exams.summary.read"]""")
        val node = """{"type":"examSummary","details":[["seat"],["place","type"],["count"]]}"""
        val withPage = summary.dropLast(1) + ""","pages":[$agenda]}"""
        val parsed = PluginCodec.parse(pack(withPage, node))
        assertEquals(setOf(PluginCodec.EXAM_SUMMARY_READ), parsed.permissions)
        assertEquals(listOf(parsed.cards.single().id), parsed.pages.single().cardIds)
        assertEquals(PluginNode.ExamSummary(listOf(listOf("seat"), listOf("place", "type"), listOf("count"))),
            parsed.cards.single().root)
        rejects(pack(base, node))
        rejects(pack(summary.replace("academic.exams.summary", "academic.exams"), node))
        rejects(pack(summary.replace(""""min":7""", """"min":6"""), node))
        rejects(pack(summary, """{"type":"nextExam"}"""))
        rejects(pack(summary, group(listOf(node))))
        val toggle = """"settings":{"version":1,"fields":[{"type":"toggle","id":"show","label":"显示","default":"off"}]}"""
        rejects(pack(summary.replace(card, "${card.dropLast(1)},$toggle}"), node))
        rejects(pack(summary, """{"type":"examSummary"}"""))
        rejects(pack(summary, node.dropLast(1) + ""","action":"openExams"}"""))
        for (invalid in listOf(
            """[]""", """["place","seat","type","count"]""", """[[],["place","seat","type","count"]]""",
            """[["place","seat","type"]]""", """[["place","seat","seat","type","count"]]""",
            """[["place","seat","type","room"]]""", """[["place","seat","type",1]]""",
        )) rejects(pack(summary, """{"type":"examSummary","details":$invalid}"""))
    }

    @Test fun weekRequiresItsOwnApiCapabilityAndPermissionWithoutAnyParameters() {
        val node = """{"type":"scheduleWeek"}"""
        val next = """{"type":"nextCourse"}"""
        val base = manifest.replace(""""min":1,"max":1""", """"min":6,"max":6""")
        val week = base.replace(""""requires":{}""", """"requires":{"schedule.week":">=1.0.0 <2.0.0"}""")
            .replace(""""permissions":[]""", """"permissions":["schedule.week.read"]""")
        val parsed = PluginCodec.parse(pack(week, node))
        assertEquals(setOf(PluginCodec.WEEK_READ), parsed.permissions)
        assertEquals(PluginNode.ScheduleWeek, parsed.cards.single().root)
        rejects(pack(week.replace(""""min":6""", """"min":5"""), node))
        rejects(pack(week.replace(">=1.0.0", ">=1.0.1"), node))
        rejects(pack(base, node))
        rejects(pack(week.replace("schedule.week.read", "schedule.next.read"), node))
        rejects(pack(week.replace("schedule.week", "schedule.next"), node))
        rejects(pack(week, next))
        rejects(pack(week, plain))
        rejects(pack(week, """{"type":"scheduleWeek","date":"2027-01-01"}"""))
        rejects(pack(week, group(listOf(node, group(listOf(node))))))
        val toggle = """"settings":{"version":1,"fields":[{"type":"toggle","id":"show","label":"显示","default":"off"}]}"""
        val conditional = week.replace(card, "${card.dropLast(1)},$toggle}")
        val hidden = """{"type":"ifSetting","field":"show","equals":"on","children":[$node]}"""
        assertTrue(PluginCodec.parse(pack(conditional, hidden)).cards.single().root is PluginNode.IfSetting)
        rejects(pack(conditional, group(listOf(node, hidden))))
        val twoCards = week.replace("[$card]", """[$card,{"id":"other","view":"$VIEW"}]""")
        assertEquals(2, PluginCodec.parse(pack(twoCards, node)).cards.size)
    }

    @Test fun newerApiOffersAnUpgradePathWithoutEchoingUnknownPermissions() {
        val future = PluginCodec.API + 1
        val newer = manifest.replace(""""min":1,"max":1""", """"min":$future,"max":$future""")
            .replace(""""permissions":[]""", """"permissions":["future.read"]""")
        val failure = assertThrows(IllegalArgumentException::class.java) { PluginCodec.parse(pack(newer)) }
        val message = failure.message.orEmpty()
        assertTrue(message.contains("最低需要 API $future"))
        assertTrue(message.contains("API 1–${PluginCodec.API}"))
        assertTrue("future.read" !in message)
        fun withExtraField(json: String) = json.replaceFirst("{", """{"futureOption":"x",""")
        val extra = assertThrows(IllegalArgumentException::class.java) {
            PluginCodec.parse(pack(withExtraField(newer)))
        }
        assertEquals(message, extra.message)
        val known = assertThrows(IllegalArgumentException::class.java) {
            PluginCodec.parse(pack(withExtraField(manifest)))
        }
        assertTrue(known.message.orEmpty().contains("不支持的字段"))
        val invalid = assertThrows(IllegalArgumentException::class.java) {
            PluginCodec.parse(pack(newer.replace(""""max":$future""", """"max":1""")))
        }
        assertTrue(invalid.message.orEmpty().contains("版本范围无效"))
    }

    private val card = """{"id":"hello","view":"$VIEW"}"""
    private val manifest = """
        {"id":"community.hello","version":"1.0.0","kind":"declarative","api":{"min":1,"max":1},
         "requires":{},"permissions":[],"network":[],"cards":[$card]}
    """.trimIndent()
    private val withResources = manifest.replace("\"cards\":", "\"resources\":[\"$RESOURCE\"],\"cards\":")
    private val plain = """{"type":"text","text":"hello"}"""

    private fun group(items: List<String>) = """{"type":"group","children":[${items.joinToString(",")}]}"""
    private fun buffer(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    private fun example(path: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/plugins/exam-countdown/$path")).use { it.readBytes() }

    private fun rejects(bytes: ByteArray) {
        assertThrows(IllegalArgumentException::class.java) { PluginCodec.parse(bytes) }
    }

    private fun pack(
        root: String = manifest,
        view: String = plain,
        vararg extra: Pair<String, ByteArray>,
    ) = zip(MANIFEST to root.toByteArray(), VIEW to view.toByteArray(), *extra)

    private fun zip(vararg files: Pair<String, ByteArray>, stored: Boolean = false): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, bytes) in files) {
                val entry = ZipEntry(name).apply {
                    time = 0L
                    if (stored) {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        crc = CRC32().apply { update(bytes) }.value
                    }
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private companion object {
        const val MANIFEST = "manifest.json"
        const val VIEW = "views/next.json"
        const val RESOURCE = "resources/note.txt"
    }
}
