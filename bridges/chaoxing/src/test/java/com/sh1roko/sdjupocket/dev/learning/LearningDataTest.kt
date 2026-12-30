package com.sh1roko.sdjupocket.dev.learning

import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.contracts.study.StudyExam
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LearningDataTest {
    private val fetchedAt = 1_745_000_000_000L
    private val deadline = Instant.ofEpochMilli(fetchedAt + 42)
    private val item = StudyAssignment("作业 \"例\" 🧩", "", null, deadline, true, "private-reminder")
    private val data = LearningData(
        fetchedAt,
        LearningSection("ok", mapOf("01" to "课程", "02" to "课程")),
        LearningSection("ok", listOf(item)),
        LearningSection("unavailable", null),
    )

    @Test fun cacheRoundTripPreservesWireFieldsAndStripsReminderIds() {
        val encoded = data.encode()
        assertFalse("private-reminder" in encoded)
        assertFalse("reminderId" in encoded)
        assertFalse("课程" in data.toString())
        assertFalse("课程" in data.courses.toString())
        val restored = decodeLearning(encoded)
        assertEquals(data.courses.value, restored.courses.value)
        assertEquals(listOf(item.copy(reminderId = null)), restored.assignments.value)
        assertEquals("unavailable", restored.exams.status)
        val summary = JSONObject(restored.read("summary", 0))
        assertEquals(fetchedAt, summary.getLong("fetchedAt"))
        assertEquals(2, summary.getJSONObject("courses").getInt("count"))
        assertSame(JSONObject.NULL, summary.getJSONObject("exams").get("count"))
        val assignment = JSONObject(restored.read("assignments", 0)).getJSONArray("items").getJSONObject(0)
        assertEquals(item.title, assignment.getString("title"))
        assertEquals(deadline.toEpochMilli(), assignment.getLong("deadline"))
        assertSame(JSONObject.NULL, assignment.get("courseId"))
        assertTrue(assignment.getBoolean("approximateDeadline"))
        val unavailable = JSONObject(restored.read("exams", 0))
        assertEquals("unavailable", unavailable.getString("status"))
        assertEquals(0, unavailable.getJSONArray("items").length())
        assertSame(JSONObject.NULL, unavailable.get("next"))
    }

    @Test fun liveCountsFiltersAndGlobalOrderingPrecedePagination() {
        val tasks = List(25) { i -> item.copy(title = "任务$i", course = if (i == 24) "A" else "B",
            deadline = Instant.ofEpochMilli(fetchedAt + i * 3_600_000L)) }.reversed()
        val snapshot = LearningData(fetchedAt, data.courses, LearningSection("ok", tasks), data.exams)
        val first = JSONObject(snapshot.read("assignments", 0, "course"))
        assertEquals("任务24", first.getJSONArray("items").getJSONObject(0).getString("title"))
        assertEquals(24, first.getInt("count"))
        val urgent = JSONObject(snapshot.read("assignments", 20, "deadline", "urgent"))
        assertEquals(23, urgent.getInt("count"))
        assertEquals("任务21", urgent.getJSONArray("items").getJSONObject(0).getString("title"))
        val last = JSONObject(snapshot.read("summary", 0, now = fetchedAt + 86_400_000))
        assertEquals(0, last.getJSONObject("assignments").getInt("count"))
        assertThrows(IllegalArgumentException::class.java) { snapshot.read("exams", 0, "course") }
    }

    @Test fun reminderIndexIsHostOnlyAndOldSnapshotsStillLoad() {
        assertNull(item.chaoxingDeadline())
        val confirmed = item.copy(approximateDeadline = false)
        val due = requireNotNull(confirmed.chaoxingDeadline())
        val fresh = LearningData(fetchedAt, data.courses, LearningSection("ok", listOf(confirmed)), data.exams, listOf(due))
        val cache = fresh.encode()
        assertFalse(cache.contains("private-reminder"))
        val restored = decodeLearning(cache)
        assertEquals(due.key, restored.reminders.single().key)
        assertFalse(restored.read("assignments", 0).contains(due.key))
        val old = JSONObject(cache).put("version", 1).apply { remove("deadlines") }
        assertTrue(decodeLearning(old.toString()).reminders.isEmpty())
    }

    @Test fun pagesPreserveOrderUnderBothRowAndEncodedByteLimits() {
        val longTitle = "测".repeat(240)
        val exams = List(40) { StudyExam(longTitle + it, "课程", "\\\"".repeat(80), "待考") }
        val rows = LearningData(
            fetchedAt,
            LearningSection("ok", (1..1000).associate { it.toString() to "课" }),
            LearningSection("ok", emptyList()),
            LearningSection("ok", exams),
        )
        val restored = decodeLearning(rows.encode())
        val first = JSONObject(restored.read("courses", 0))
        assertEquals(20, first.getInt("next"))
        assertEquals(20, first.getJSONArray("items").length())
        val last = JSONObject(restored.read("courses", 999))
        assertEquals("1000", last.getJSONArray("items").getJSONObject(0).getString("id"))
        assertSame(JSONObject.NULL, last.get("next"))
        assertEquals(0, JSONObject(restored.read("courses", 1000)).getJSONArray("items").length())
        var offset = 0
        val titles = mutableListOf<String>()
        while (true) {
            val text = restored.read("exams", offset)
            assertTrue(text.encodeToByteArray().size < 3000)
            val page = JSONObject(text)
            val items = page.getJSONArray("items")
            assertEquals(exams.size, page.getInt("count"))
            assertTrue(items.length() in 1..3)
            repeat(items.length()) { titles += items.getJSONObject(it).getString("title") }
            if (page.isNull("next")) break
            offset = page.getInt("next")
            assertEquals(titles.size, offset)
        }
        assertEquals(exams.map(StudyExam::title), titles)
        val empty = JSONObject(restored.read("assignments", 0))
        assertEquals("ok", empty.getString("status"))
        assertEquals(0, empty.getInt("count"))
    }

    @Test fun invalidQueryOrCorruptSnapshotCannotMasqueradeAsAnEmptyRead() {
        for ((section, offset) in listOf("summary" to 1, "exams" to -1, "courses" to 1001, "cookie" to 0)) {
            assertThrows(IllegalArgumentException::class.java) { data.read(section, offset) }
        }
        val original = data.encode()
        val badInputs = listOf(
            original + "trailing",
            """{"version":1,""" + original.drop(1),
            original.replace("\"01\"", "\"02\""),
            original.replace("\"unavailable\"", "\"ok\""),
            original.replace("\"deadline\":${deadline.toEpochMilli()}", "\"deadline\":-1"),
            original.replace("\"approximateDeadline\":true", "\"approximateDeadline\":\"true\""),
            original.replace("\"courseId\":null", "\"courseId\":42"),
            original.replace("\"courseId\":null", "\"reminderId\":\"private\""),
            original.replace("课程", "课\u202e程"),
            original.replace("课程", "课".repeat(257)),
            original.replace("\"count\":2", "\"count\":0"),
            """{"deep":""" + "[".repeat(2000),
        )
        for (bad in badInputs) {
            val failure = assertThrows(IllegalArgumentException::class.java) { decodeLearning(bad) }
            assertNull(failure.message)
            assertNull(failure.cause)
        }
    }

    @Test fun invalidTextOrOversizeRowsAreRejectedBeforePublication() {
        for (name in listOf("", " ", " leading", "课\u0000程", "课\u2028程", "课\ud800程", "课".repeat(257))) {
            assertThrows(IllegalArgumentException::class.java) { mapOf("id" to name).checkedCourses() }
        }
        assertThrows(IllegalArgumentException::class.java) { mapOf("i".repeat(97) to "name").checkedCourses() }
        assertThrows(IllegalArgumentException::class.java) { List(1001) { item }.checkedAssignments() }
        val field = "试".repeat(256)
        assertThrows(IllegalArgumentException::class.java) {
            listOf(StudyExam(field, field, field, field)).checkedExams()
        }
    }
}
