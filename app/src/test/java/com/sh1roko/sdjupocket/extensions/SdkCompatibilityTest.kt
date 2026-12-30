package com.sh1roko.sdjupocket.extensions

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SdkCompatibilityTest {
    @Test fun sharedFixturesAgreeWithSupportedApis() {
        val cases = javaClass.getResourceAsStream("/cases.json")!!.bufferedReader().use { JSONArray(it.readText()) }
        assertTrue(cases.length() >= 97)
        val names = (0 until cases.length()).map { cases.getJSONObject(it).getString("name") }.toSet()
        assertEquals(cases.length(), names.size)
        assertTrue(names.containsAll(listOf(
            "tables-pair", "tables-low-min", "tables-mixed", "tables-no-contributions",
            "exam-summary-only",
            "week-only", "week-all-four", "week-old-api", "week-next-only", "week-extra-field", "week-duplicate",
            "assignment-only", "assignment-no-declarations", "assignment-old-api", "assignment-hidden",
            "assignment-hidden-ungranted", "assignment-action", "assignment-all-three", "assignment-extra-permission",
            "button-only-authorized-manifest", "button-only-missing-permission", "next-course",
            "next-course-mixed", "api1-to-2-next-course", "next-course-no-button",
            "settings-all", "settings-shared-view", "settings-conditional-permission", "settings-hidden-link",
            "page-overview", "page-api2", "page-nested", "page-shared-view",
        )))
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            val files = case.getJSONObject("files")
            val output = ByteArrayOutputStream()
            ZipOutputStream(output).use { zip ->
                files.keys().forEach { name ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(files.getString(name).toByteArray())
                    zip.closeEntry()
                }
            }
            val valid = try {
                val pkg = PluginCodec.parse(output.toByteArray())
                when (case.getString("name")) {
                    "tables-pair" -> {
                        assertEquals(8, pkg.apiMin)
                        assertTrue(pkg.cards.isEmpty() && pkg.permissions.isEmpty())
                        assertEquals(setOf("exams", "schedule"), pkg.tableMappings.map { it.target }.toSet())
                    }
                    "exam-summary-only" -> {
                        assertEquals(7, pkg.apiMin)
                        assertEquals(setOf(PluginCodec.EXAM_SUMMARY_READ), pkg.permissions)
                        assertEquals(PluginNode.ExamSummary(), pkg.cards.single().root)
                    }
                    "week-only" -> {
                        assertEquals(6, pkg.apiMin)
                        assertEquals(setOf(PluginCodec.WEEK_READ), pkg.permissions)
                        assertEquals(PluginNode.ScheduleWeek, pkg.cards.single().root)
                    }
                    "week-all-four" -> {
                        assertEquals(setOf(PluginCodec.WEEK_READ, PluginCodec.COURSE_READ, PluginCodec.EXAMS_READ,
                            PluginCodec.ASSIGNMENTS_READ), pkg.permissions)
                        val nodes = (pkg.cards.single().root as PluginNode.Items).children
                        assertEquals(listOf(PluginNode.ScheduleWeek, PluginNode.NextCourse, PluginNode.NextExam,
                            PluginNode.NextAssignment), nodes)
                    }
                    "assignment-only" -> {
                        assertEquals(5, pkg.apiMin)
                        assertEquals(setOf(PluginCodec.ASSIGNMENTS_READ), pkg.permissions)
                        assertEquals(PluginNode.NextAssignment, pkg.cards.single().root)
                    }
                    "assignment-all-three" -> {
                        assertEquals(setOf(PluginCodec.ASSIGNMENTS_READ, PluginCodec.EXAMS_READ, PluginCodec.COURSE_READ), pkg.permissions)
                        val nodes = (pkg.cards.single().root as PluginNode.Items).children
                        assertEquals(listOf(PluginNode.NextAssignment, PluginNode.NextExam, PluginNode.NextCourse), nodes)
                    }
                    "settings-all" -> {
                        val card = pkg.cards.single()
                        val schema = requireNotNull(card.settings)
                        val selected = schema.save(mapOf("show" to "off", "mode" to "b", "note" to "自定义"))
                        assertEquals(3, (card.display().root as PluginNode.Group).children.size)
                        assertEquals(PluginNode.Group(listOf(PluginNode.Text("自定义"))), card.display(selected).root)
                    }
                    "page-overview" -> {
                        val page = pkg.pages.single()
                        assertEquals("community.demo/page.today", page.id)
                        assertEquals(listOf("community.demo/summary"), page.cardIds)
                        assertEquals(PluginNode.OpenPage(page), pkg.cards.first().root)
                    }
                    "next-course" -> {
                        assertEquals(setOf(PluginCodec.COURSE_READ), pkg.permissions)
                        assertEquals(PluginNode.NextCourse, pkg.cards.single().root)
                    }
                    "next-course-mixed" -> {
                        assertEquals(setOf(PluginCodec.COURSE_READ, PluginCodec.EXAMS_READ), pkg.permissions)
                        val children = (pkg.cards.single().root as PluginNode.Group).children
                        assertTrue(PluginNode.NextCourse in children && PluginNode.NextExam in children)
                    }
                }
                true
            } catch (_: IllegalArgumentException) {
                false
            }
            assertEquals(case.getString("name"), case.getBoolean("valid"), valid)
        }
    }
}
