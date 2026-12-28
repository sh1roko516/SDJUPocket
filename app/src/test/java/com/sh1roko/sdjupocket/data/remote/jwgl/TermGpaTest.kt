package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.contracts.academic.Grade
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import com.sh1roko.sdjupocket.contracts.academic.TermGpa
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TermGpaTest {
    private fun grade(score: String, credits: String = "1", points: String = "", code: String = "") =
        Grade("同名课程", score, null, credits, points, mapOf("课程代码" to code))

    @Test fun weightsPublishedCoursesByCreditsAndKeepsZeroPointsInTheDenominator() {
        val json = """{"semesterId2studentGrades":{"1":[
            {"published":true,"gaGrade":90,"gp":4.2,"credits":2.5},
            {"published":true,"gaGrade":"B","credits":1},
            {"published":true,"gaGrade":0,"gp":0,"credits":0.5,"passed":false},
            {"published":false,"gaGrade":98,"gp":4.5,"credits":3},
            {"published":true,"gaGrade":null,"gp":0,"credits":3}
        ],"2":[{"published":true,"gaGrade":97,"credits":4}]}}"""
        val gpa = AcademicRecords.grades(json, "1", "第一学期", emptySet()).gpa
        assertEquals("3.40", gpa.average?.toPlainString())
        assertEquals("4.0", gpa.credits.toPlainString())
        assertEquals(3, gpa.count)
        assertNull(gpa.convertedPoints(0))
        assertEquals("3.1", gpa.convertedPoints(1)?.toPlainString())
        assertTrue(gpa.includes(2))
        assertFalse(gpa.includes(3))
        assertEquals("4.50", AcademicRecords.grades(json, "2", "第二学期", emptySet()).gpa.average?.toPlainString())
    }

    @Test fun convertsBothEndsOfEachBandAndLetterGrades() {
        val examples = mapOf(
            "4.50" to listOf("96", "100", "A+"), "4.20" to listOf("91", "95", "A"),
            "3.90" to listOf("86", "90.0", "A−"), "3.40" to listOf("81", "85", "B+"),
            "3.10" to listOf("76", "80", "B"), "2.80" to listOf("71", "75", "B-"),
            "2.30" to listOf("68", "70", "C+"), "2.00" to listOf("66", "67", "C"),
            "1.50" to listOf("63", "65", "C-"), "1.00" to listOf("60分", "62", "D"),
            "0.00" to listOf("0", "59", "F"),
        )
        examples.forEach { (expected, scores) ->
            scores.forEach { assertEquals(it, expected, TermGpa(listOf(grade(it))).average?.toPlainString()) }
        }
    }

    @Test fun noUsableGradesIsDifferentFromZero() {
        val invalid = listOf(
            grade("合格"), grade("101"), grade("—", points = "0"), grade("缓考", points = "0"),
            grade("80", "0"), grade("80", "-1"), grade("80", ""), grade("80", "1e99"),
            grade("80", points = "5"), grade("80", points = "-1"),
        )
        assertNull(TermGpa(emptyList()).average)
        assertNull(TermGpa(invalid).average)
        val zero = TermGpa(invalid + grade("不及格", points = "0"))
        assertEquals(1, zero.count)
        assertEquals("0.00", zero.average?.toPlainString())
    }

    @Test fun sameCodeUsesHighestPointsWithoutMergingRowsByTitleOrChangingTheTranscript() {
        val term = GradeTerm("一", listOf(
            grade("62", code = "A"), grade("91", code = "A"), grade("91", code = "A"),
            grade("96"), grade("60"), grade("F", code = "B"),
        ), "1")
        assertEquals(6, term.entries.size)
        assertFalse(term.gpa.includes(0))
        assertTrue(term.gpa.includes(1))
        assertFalse(term.gpa.includes(2))
        assertEquals(4, term.gpa.count)
        assertEquals("2.43", term.gpa.average?.toPlainString())
    }
}
