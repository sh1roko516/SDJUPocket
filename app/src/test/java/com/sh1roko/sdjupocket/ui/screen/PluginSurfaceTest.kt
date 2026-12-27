package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.remote.jwgl.Exam
import com.sh1roko.sdjupocket.data.remote.jwgl.ExamGroup
import com.sh1roko.sdjupocket.extensions.PluginNode
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class PluginSurfaceTest {
    private val now = Instant.parse("2026-01-02T01:00:59.900Z")

    private fun projection(vararg times: String) = nextExamText(
        listOf(ExamGroup(false, times.map { Exam("物理", "秘密", it, "私密", mapOf("座位" to "私密")) }, emptyList())),
        now,
    )

    @Test fun projectionOnlyUsesKnownStartAndTitleAtCampusTime() {
        assertEquals("物理 · 1月2日 09:02 · 还有 2 分钟", projection("时间未定", "2026-01-02 09:02-10:12"))
        assertEquals("物理 · 时间待公布", projection("2026-01-02"))
        assertEquals("物理 · 时间待公布", projection("待定"))
        assertNull(projection("2025-12-01 09:02"))
        assertNull(projection())
    }

    @Test fun staticCardsAndNavigationButtonsDoNotSubscribeToExamData() {
        val items = PluginNode.Items(listOf(PluginNode.Button("查看"), PluginNode.Text("结果")))
        assertFalse(items.containsExam())
        assertTrue(PluginNode.Group(listOf(items, PluginNode.Items(listOf(PluginNode.NextExam)))).containsExam())
    }
}
