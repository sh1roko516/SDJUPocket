package com.sh1roko.sdjupocket.school

import com.sh1roko.sdjupocket.data.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ScheduleAdapterTest {
    private val term = AcademicTerm(2026, 1)

    private fun adapter(index: ScheduleIndex, reply: AcademicTerm = term, onFetch: () -> Unit = {}) =
        ScheduleAdapter(object : SchoolScheduleFormat {
            override fun decode(term: AcademicTerm, payload: String) = index
            override fun acceptsBackup(term: AcademicTerm?, payload: String) = payload == "offline"
        }) { _, _ ->
            SchoolScheduleSource {
                onFetch()
                SchoolScheduleDocument(reply, "offline", index)
            }
        }

    @Test fun rejectsWrongSemesterAndOutlyingWeeksBeforeAnyProjection() = runBlocking {
        val spring = AcademicTerm(2026, 2)
        val wrong = adapter(ScheduleIndex.Builder(Semester(LocalDate.of(2027, 3, 1), 12)).build(), spring)
        val overflow = adapter(ScheduleIndex.Builder().apply {
            add("2026-09-14", Int.MAX_VALUE, "示例", "", "09:00", "10:00")
        }.build())
        for (school in listOf(wrong, overflow)) {
            assertFalse(school.format.acceptsBackup(term, "offline"))
            assertThrows(SchoolScheduleError::class.java) { school.format.decode(term, "offline") }
            assertTrue(runCatching { school.open(1) {}.fetch(term) }.exceptionOrNull() is SchoolScheduleError)
        }
        val last = adapter(ScheduleIndex.Builder().apply {
            add(Semester.Legacy.mondayOf(60).toString(), 60, "示例", "", "09:00", "10:00")
        }.build())
        assertTrue(last.format.acceptsBackup(term, "offline"))
        assertTrue(last.format.acceptsBackup(null, "offline"))
        assertFalse(last.format.acceptsBackup(term, "unknown"))
        assertEquals(60, last.format.decode(term, "offline").totalWeeks)
        assertEquals(60, last.open(1) {}.fetch(term).index.totalWeeks)
    }

    @Test fun providerCannotReturnOrStartAnotherRequestAfterLosingAccess() = runBlocking {
        var calls = 0
        val source = adapter(ScheduleIndex.Empty) { calls++ }.open(1) {
            if (calls > 0) throw CancellationException()
        }
        repeat(2) {
            assertTrue(runCatching { source.fetch(term) }.exceptionOrNull() is CancellationException)
        }
        assertEquals(1, calls)
    }
}
