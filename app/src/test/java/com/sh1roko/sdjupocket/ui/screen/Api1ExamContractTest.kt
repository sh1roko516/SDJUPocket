package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class Api1ExamContractTest {
    @Test fun projectionHonorsUtf16LimitWithoutSplittingSupplementaryCharacters() {
        for (count in 78..80) {
            val name = "课".repeat(count)
            val exam = Exam(name + "😀尾", "类型", "待定", "教室", emptyMap())
            val groups = listOf(ExamGroup(false, listOf(exam), emptyList()))
            val expected = if (count == 78) name + "😀" else name
            assertEquals("$expected · 时间待公布", nextExamText(groups, Instant.parse("2027-01-05T01:30:00Z")))
        }
    }

    @Test fun countdownMatchesSdkAtCampusTimeAndOmitsPrivateFields() {
        val json = requireNotNull(javaClass.getResourceAsStream("/api1/schema.json"))
            .bufferedReader().use { JSONObject(it.readText()) }
        val times = json.getJSONObject("x-compatibility").getJSONObject("nextExam")
        val exam = Exam("示例数学", "类型", "2027-01-06 09:30-10:30", "教室", mapOf("座位" to "保密"))
        val groups = listOf(ExamGroup(false, listOf(exam), emptyList()))
        for (at in times.keys()) {
            val expected = if (times.isNull(at)) null else "示例数学 · " + times.getString(at)
            assertEquals(at, expected, nextExamText(groups, Instant.parse(at)))
        }
    }
}
