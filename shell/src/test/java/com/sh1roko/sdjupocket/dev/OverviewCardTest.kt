package com.sh1roko.sdjupocket.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OverviewCardTest {
    private val row = """{"label":"08:10","title":"高等数学","detail":"A201"}"""
    private val card = """{"title":"今日课表","rows":[$row]}"""
    private val empty = """{"title":"今日课表","subtitle":"今天没课","rows":[]}"""

    private fun reject(raw: String) {
        assertThrows(IllegalArgumentException::class.java) { parseOverviewCard(raw) }
    }

    @Test fun readsAWholeSnapshotWithoutSynthesizingMissingFields() {
        assertEquals(
            OverviewCard("今日课表", null, listOf(OverviewRow("08:10", "高等数学", "A201")), null, null),
            parseOverviewCard(card),
        )
        val raw = """{"title":"借阅","rows":[],"subtitle":"暂无借阅","updatedAt":1798673840000,"footer":"本地缓存"}"""
        assertEquals(
            OverviewCard("借阅", "暂无借阅", emptyList(), "本地缓存", 1798673840000L),
            parseOverviewCard(raw),
        )
        assertEquals("🎓", parseOverviewCard(empty.replace("今日课表", """\ud83c\udf93""")).title)
    }

    @Test fun requiresAReadableEmptyStateAndRejectsUnexpectedStructure() {
        reject("""{"title":"课表","rows":[]}""")
        reject("""{"title":"课表","subtitle":"无课"}""")
        reject("""{"title":"课表","rows":[null]}""")
        reject(card.replace(row, "1"))
        reject(card.replace(row, """{"title":"高等数学"}"""))
        reject(card.replace(row, """{"label":"08:10"}"""))
        reject(card.replace(row, row.dropLast(1) + ""","action":"open"}"""))
        reject(card.replace(row, row.dropLast(1) + ""","labe\u006c":"12:00"}"""))
        reject(card.dropLast(1) + ""","tit\u006ce":"另一标题"}""")
        reject(card.dropLast(1) + ""","id":"item"}""")
        reject(card.dropLast(1) + ""","footer":0}""")
        reject("$card{}")
    }

    @Test fun rowAndTextLimitsCountUtf16Units() {
        val full = card.replace(row, List(5) { row }.joinToString(","))
        assertEquals(5, parseOverviewCard(full).rows.size)
        reject(card.replace(row, List(6) { row }.joinToString(",")))
        val raw = card.dropLast(1) + ""","subtitle":"副标题","footer":"脚注"}"""
        for ((field, max) in listOf("今日课表" to 24, "08:10" to 16, "高等数学" to 64,
            "A201" to 72, "副标题" to 72, "脚注" to 72)) {
            val text = "🎓".repeat(max / 2)
            parseOverviewCard(raw.replace(field, text))
            reject(raw.replace(field, text + "字"))
        }
    }

    @Test fun forbidsControlCharactersAndBrokenSurrogatesAfterUnescaping() {
        for (bad in listOf("", " 前", "尾　", "a\\nb", "\\u0000", "\\u2028", "\\u2029",
            "\\u202e", "\\u2066", "\\udfff", "\\ud800", "\ud800")) {
            reject(card.replace("高等数学", bad))
            reject(empty.replace("今天没课", bad))
        }
    }

    @Test fun timestampsMustBeIntegerMillisecondsInRange() {
        fun stamp(value: String) = empty.dropLast(1) + ""","updatedAt":$value}"""
        for (value in listOf(1L, 253402300799999L)) {
            assertEquals(value, parseOverviewCard(stamp(value.toString())).updatedAt)
        }
        for (bad in listOf("0", "-1", "1.5", "1e3", "\"1\"", "253402300800000", "null")) reject(stamp(bad))
    }

    @Test fun boundsUtf8BytesBeforeParsing() {
        val limit = card + " ".repeat(4096 - card.encodeToByteArray().size)
        assertEquals(parseOverviewCard(card), parseOverviewCard(limit))
        reject("$limit ")
    }
}
