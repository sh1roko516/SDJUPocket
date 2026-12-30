package com.sh1roko.sdjupocket.platform.runtime

import org.junit.Assert.*
import org.junit.Test

class DelimitedTableTest {
    private val fields = listOf(TableField("name", "名称"), TableField("date", "日期"), TableField("start", "时间"),
        TableField("extra", "备注", required = false))
    private fun csv(text: String) = DelimitedTable.read(text.byteInputStream())
    private fun DelimitedTable.preview(columns: Map<String, String> = suggest(fields)) =
        project(fields, columns, { listOf(it["name"], it.date().toString(), it.time("start").toString(), it["extra"]) })
    private val sample = "名称,时间,日期,其他\n甲,09:05,2028-02-29,42"

    @Test fun reorderAndProjectOnlySelectedColumns() {
        assertEquals(listOf("甲", "2028-02-29", "09:05", ""), csv(sample).preview().records.single())
        val table = csv("\uFEFFDate,Start,NAME,备注\r\n2028-02-29,09:05,\"a,\"\"b\"\",c\",\r\n2028-02-29,09:05,\"a,\"\"b\"\",c\",")
        assertEquals(1, table.preview().duplicates)
        assertEquals("a,\"b\",c", table.preview().records.single().first())
    }

    @Test fun templateIsStrictAndAmbiguousMatchesRequireChoice() {
        val table = csv(sample.replace("其他","name"))
        val suggestions = table.suggest(fields)
        assertNull(suggestions["name"])
        assertThrows(IllegalArgumentException::class.java) { table.preview() }
        assertEquals("42", table.preview(suggestions + ("name" to "name")).records.single().first())
        assertThrows(IllegalArgumentException::class.java) { table.preview(suggestions + ("name" to "时间")) }
        assertTrue(table.suggest(fields, mapOf("name" to "NAME")).isEmpty())
    }

    @Test fun invalidRowsDoNotPartiallyImportOrLeakCellValues() {
        for (invalid in listOf("secret,24:00,2028-01-01,", "secret,02:01,2026-02-29,", ",00:01,2026-02-02,")) {
            val error = assertThrows(IllegalArgumentException::class.java) { csv(sample + "\n\n" + invalid).preview() }
            assertTrue(error.message!!.startsWith("第 4 行"))
            assertFalse(error.message!!.contains("secret"))
        }
    }

    @Test fun unicodeSpacesInTemplateHeadersHaveExactApiEightSemantics() {
        val table = csv("　考场,考场\n一楼,二楼")
        val mapping = table.suggest(listOf(TableField("place", "地点")), mapOf("place" to "　考场"))
        assertEquals("　考场", mapping["place"])
    }

    @Test fun malformedAndOversizeInputsAreRejectedBeforeProjection() {
        listOf("a,a\n1,2", "a,\n1,2", "a,b\n1", "a,b\n1,2,3", "a\n\"oops", "a\n\"x\"y", "a\nxy\"",
            "a\n\u202E123", "a\n" + "x".repeat(161), "a\n" + "x\n".repeat(1025),
            "a\n" + " ".repeat(DelimitedTable.MAX_BYTES), (1..33).joinToString(",") + "\n1",
        ).forEach { bad -> assertThrows(IllegalArgumentException::class.java) { csv(bad) } }
        assertEquals(1024, csv("a\n" + "x\n".repeat(1024)).size)
        assertThrows(IllegalArgumentException::class.java) { DelimitedTable.read(byteArrayOf(0xc2.toByte()).inputStream()) }
    }
}
