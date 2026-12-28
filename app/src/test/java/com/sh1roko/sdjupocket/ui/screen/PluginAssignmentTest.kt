package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import java.time.Instant
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class PluginAssignmentTest {
    private val now = Instant.parse("2027-01-04T00:00:00Z")
    private val connected = StudyUiState(connected = true)
    private val item = StudyAssignment("实验报告", "示例物理", "private-id", now.plusSeconds(1800), false, "private-reminder")

    @Test fun hostAndSdkAgreeOnAllSharedAssignmentsIncludingSubMinuteAndUtf16Edges() {
        val cases = javaClass.getResourceAsStream("/api5/next-assignment.json")!!.bufferedReader().use { JSONArray(it.readText()) }
        assertTrue(cases.length() >= 11)
        for (n in 0 until cases.length()) {
            val case = cases.getJSONObject(n)
            val name = case.getString("name")
            val items = case.getJSONArray("items")
            val ui = connected.copy(assignments = List(items.length()) { i ->
                val data = items.getJSONObject(i)
                StudyAssignment(
                    data.getString("title"), data.getString("course"), "ignored",
                    Instant.parse(data.getString("deadline")), data.getBoolean("approximate"),
                )
            })
            val frame = ui.assignmentFrame(Instant.parse(case.getString("at")))
            val expect = case.optJSONObject("expected")
            if (expect == null) {
                assertNull(name, frame.display.next)
                assertEquals(name, "暂无待交作业", frame.display.notice)
            } else {
                val actual = checkNotNull(frame.display.next) { name }
                assertEquals(name, expect.getString("title"), actual.title)
                assertEquals(name, expect.getString("course"), actual.course)
                assertEquals(name, expect.getString("deadline"), actual.deadline)
                assertEquals(name, expect.getString("remaining"), actual.remaining)
                assertEquals(name, expect.getBoolean("urgent"), actual.urgent)
                assertEquals(name, expect.getInt("count"), actual.count)
                assertNull(name, frame.display.notice)
                assertTrue(name, checkNotNull(frame.nextTickMillis) in 1..60_000L)
            }
        }
    }

    @Test fun initialLoadRequiresAnIdleConnectionAndNeverRetriesOnAnError() {
        assertTrue(connected.needsAssignments())
        val loading = connected.assignmentFrame(now)
        assertSame(AssignmentDisplay.loading, loading.display)
        assertNull(loading.nextTickMillis)
        for (other in listOf(
            StudyUiState(), connected.copy(accountBusy = true), connected.copy(signingIn = true),
            connected.copy(refreshing = true), connected.copy(assignments = emptyList()),
            connected.copy(assignmentError = "do not retry"),
        )) assertFalse(other.needsAssignments())
        val failed = connected.copy(assignmentError = "internal service response").assignmentFrame(now)
        assertTrue(failed.canRefresh)
        assertEquals("暂时无法读取作业，请在学习页刷新", failed.display.notice)
        assertNull(failed.display.next)
    }

    @Test fun noExpiredItemsIdentifiersOrArbitraryServiceMessagesSurvive() {
        val ui = connected.copy(assignments = listOf(item), assignmentError = "sensitive error", accountMessage = "private")
        val shown = ui.assignmentFrame(now).display
        assertEquals("上次结果，更新失败", shown.notice)
        assertEquals("实验报告", shown.next?.title)
        assertFalse(shown.next.toString().contains("实验报告"))
        val expired = ui.assignmentFrame(item.deadline)
        assertEquals("暂无待交作业 · 上次结果，更新失败", expired.display.notice)
        assertNull(expired.display.next)
        assertEquals(60_000L, expired.nextTickMillis)
        val loggedOut = ui.copy(connected = false).assignmentFrame(now)
        assertEquals("登录学习通后查看待交作业", loggedOut.display.notice)
        assertNull(loggedOut.display.next)
        assertFalse(loggedOut.canRefresh)
        assertNull(loggedOut.nextTickMillis)
    }

    @Test fun localTickAdvancesAtTheActualBoundaryAndSelectsTheNextTitle() {
        val second = item.copy(deadline = now.plusSeconds(86_400), title = "第二项")
        val ui = connected.copy(assignments = listOf(second, item))
        val before = ui.assignmentFrame(item.deadline.minusNanos(1))
        assertEquals(1L, before.nextTickMillis)
        assertEquals(2, before.display.next?.count)
        val after = ui.assignmentFrame(item.deadline)
        assertEquals("第二项", after.display.next?.title)
        assertEquals(1, after.display.next?.count)
        val day = connected.copy(assignments = listOf(second))
        assertEquals(false, day.assignmentFrame(now).display.next?.urgent)
        assertEquals(true, day.assignmentFrame(now.plusNanos(1)).display.next?.urgent)
        assertEquals(1L, day.assignmentFrame(now).nextTickMillis)
        assertEquals(60_000L, day.assignmentFrame(now.plusMillis(1)).nextTickMillis)
    }
}
