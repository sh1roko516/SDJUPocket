package com.sh1roko.sdjupocket.contracts.academic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class AcademicModelsTest {
    @Test fun failedGradeReadKeepsOnlyTheMatchingTermAndItsGpa() {
        val previous = GradeTerm("A", listOf(Grade("private-title", "95", true, "2", "", emptyMap())), "1")
        val failed = GradeTerm("A", emptyList(), "1", "failed")
        val other = GradeTerm("A", emptyList(), "2", "failed")
        val recovered = failed.keepingPrevious(previous)
        assertSame(previous.gpa, recovered.gpa)
        assertEquals("4.20", recovered.gpa.average.toString())
        assertSame(other, other.keepingPrevious(previous))
        assertFalse(recovered.entries.toString().contains("private-"))
    }
}
