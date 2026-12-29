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
