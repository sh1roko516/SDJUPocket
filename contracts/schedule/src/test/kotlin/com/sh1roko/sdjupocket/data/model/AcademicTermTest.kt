package com.sh1roko.sdjupocket.data.model

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class AcademicTermTest {
    private val autumn = AcademicTerm(2026, 1)
    private val spring = AcademicTerm(2026, 2)

    @Test fun menuOrdersCachedTermsNewestFirstAndKeepsBothCurrentTerms() {
        val older = AcademicTerm(2024, 2)
        val previous = AcademicTerm(2025, 1)
        assertEquals(
            listOf(spring, autumn, previous, older),
            AcademicTerm.choices(autumn, listOf(
                older.key, previous.key, autumn.key, previous.key, "2025-2030-2", "broken", "2025-2026-3",
            )),
        )
        assertEquals(listOf(spring, autumn), AcademicTerm.choices(spring, emptyList()))
        assertEquals("2026-2027学年第2学期", spring.fullLabel)
    }

    @Test fun earlyAutumnCanBeCreatedAndRestoredOnlyFromAugust() {
        val upcoming = AcademicTerm(2027, 1)
        val august = LocalDate.of(2027, 8, 1)
        assertEquals(listOf(upcoming, spring, autumn), AcademicTerm.choices(august, listOf(upcoming.key)))
        assertEquals(upcoming, AcademicTerm.restore(august, upcoming.key))
        assertEquals(spring, AcademicTerm.restore(august.minusDays(1), upcoming.key))
        assertEquals(spring, AcademicTerm.restore(august, AcademicTerm(2027, 2).key))
    }

    @Test fun selectionRestoresLegacyNumbersAndFullYearKeys() {
        val earlier = AcademicTerm(2025, 2)
        assertEquals(spring, AcademicTerm.restore(autumn, "2"))
        assertEquals(earlier, AcademicTerm.restore(autumn, earlier.key))
        assertEquals(autumn, AcademicTerm.restore(autumn, ""))
        assertEquals(autumn, AcademicTerm.restore(autumn, "2027-2028-2"))
    }

    @Test fun monthAndCacheKeyFollowTheSchoolYearAcrossJanuary() {
        assertEquals(autumn, AcademicTerm.current(LocalDate.of(2027, 1, 2)))
        assertEquals(spring, AcademicTerm.current(LocalDate.of(2027, 2, 22)))
        assertEquals(YearMonth.of(2026, 11), autumn.queryMonth)
        assertEquals(YearMonth.of(2027, 5), spring.queryMonth)
        assertEquals("2026-2027-1", autumn.key)
        assertEquals("2026-2027-2", spring.key)
        assertEquals("2027-2028-1", AcademicTerm.current(LocalDate.of(2027, 9, 1)).key)
    }
}
