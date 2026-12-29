package com.sh1roko.sdjupocket.school

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class SchoolSourcesTest {
    private val a = SchoolSource(SchoolId("school-a"), "A")
    private val b = SchoolSource(SchoolId("school-b"), "B")
    private val schools = SchoolSources(a, b)

    @Test fun duplicateUnknownAndStaleChoicesNeverReplaceTheActiveAdapter() {
        assertThrows(IllegalArgumentException::class.java) { SchoolSources(a, SchoolSource(a.id, "other")) }
        val start = schools.state.value
        assertFalse(schools.select(start, SchoolId("missing")))
        assertTrue(schools.select(start, a.id))
        assertSame(start, schools.state.value)
        assertFalse(schools.select(SchoolSources(a).state.value, b.id))
        assertTrue(schools.select(start, b.id))
        assertFalse(schools.select(start, a.id))
        assertSame(b, schools.state.value.source)
    }

    @Test fun onlyAMoveNotifiesAndRetiresThePreviousConsumer() {
        var changes = 0
        val selection = SchoolSources(a, b, onChange = { changes++ })
        val old = selection.state.value
        assertTrue(old.current())
        assertTrue(selection.select(old, a.id))
        assertFalse(selection.select(old, SchoolId("unknown")))
        assertEquals(0, changes)
        assertTrue(selection.select(old, b.id))
        assertFalse(selection.select(old, a.id))
        assertFalse(old.current())
        assertThrows(CancellationException::class.java) { old.commit { fail("stale widget") } }
        assertEquals(1, changes)
    }

    @Test fun projectionsCaptureTheSameVisitAndCannotCommitAfterAChange() {
        val names = schools.project { it.lowercase() }
        val numbers = schools.project { it.first().code }
        val name = names.capture()
        val number = numbers.capture()
        assertSame(name.key, number.key)
        assertSame(names.state, numbers.state)
        assertEquals("a", name.adapter)
        assertEquals('A'.code, number.commit { number.adapter })
        assertTrue(schools.select(schools.state.value, b.id))
        assertFalse(number.current())
        assertEquals("b", names.capture().adapter)
        assertTrue(schools.select(schools.state.value, a.id))
        assertThrows(CancellationException::class.java) { name.check() }
        assertThrows(CancellationException::class.java) { number.commit { fail("old visit") } }
        assertTrue(names.capture().current())
    }

    @Test fun revisitingTheSameSchoolCannotPublishWorkFromItsPreviousVisit() {
        val old = schools.state.value
        assertTrue(schools.select(old, b.id))
        assertTrue(schools.select(schools.state.value, a.id))
        val current = schools.state.value
        assertSame(old.source, current.source)
        assertNotSame(old, current)
        assertFalse(schools.select(old, b.id))
        assertThrows(CancellationException::class.java) { schools.commit(old) { fail("stale write") } }
        var saved = false
        schools.commit(current) { saved = true }
        assertTrue(saved)
    }
}
