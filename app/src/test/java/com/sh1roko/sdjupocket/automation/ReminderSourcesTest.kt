package com.sh1roko.sdjupocket.automation

import com.sh1roko.sdjupocket.adapters.chaoxing.ChaoxingStudyRequests
import com.sh1roko.sdjupocket.adapters.chaoxing.StudyPage
import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleFormat
import com.sh1roko.sdjupocket.data.local.db.AppDatabase.CourseCacheRow
import com.sh1roko.sdjupocket.data.local.db.SchoolAccountId
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleProjection
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleSource
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.repository.LocalSnapshot
import com.sh1roko.sdjupocket.data.repository.LocalTimetable
import com.sh1roko.sdjupocket.data.repository.ScheduleResponses
import com.sh1roko.sdjupocket.data.repository.asSchedule
import com.sh1roko.sdjupocket.features.schedule.readScheduleWindow
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.school.SchoolId
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderSourcesTest {
    private val now = Instant.parse("2026-09-20T15:55:00Z").toEpochMilli()
    private val day = 86_400_000L
    private val owner = "synthetic-owner"

    @Test fun courseWindowWakeAndMeterUseTheSameCampusMidnight() {
        // now is Monday 00:55 in Tokyo but still Sunday 23:55 in Shanghai.
        val zone = ZoneId.of("Asia/Tokyo")
        val calendar = SchoolCalendar("测试学校", "东区", zone, listOf("07:30" to "08:15"), SchoolCalendar.Legacy.terms)
        val index = ScheduleIndex.Builder(Semester.Legacy, calendar).apply {
            add("2026-09-20", 1, "昨天", "", "07:30", "08:15")
            add("2026-09-22", 2, "明天", "", "07:30", "08:15")
        }.build()
        val window = ScheduleWindow(mapOf(
            AcademicTerm(2026, 1) to ScheduleProjection(ScheduleLoadResult(index, now, true), emptyList()),
        ))
        val tomorrow = Instant.parse("2026-09-21T15:00:00Z").toEpochMilli()
        assertEquals(tomorrow, reminderWakeAt(null, true, now, zone))
        val item = courseReminders(now, window, SchoolId("test"))!!.single()
        assertEquals(Instant.parse("2026-09-21T22:30:00Z").toEpochMilli(), item.at)
        assertTrue(item.firstSlot)
        val projection = courseSnapshot(now, window, SchoolId("test"))!!
        val trial = RoutineEngine.trial(
            Routine(), ReminderInputs(courses = projection.items, courseDays = projection.days), RoutineClock(now, zone),
        )
        assertEquals(true, trial.matches[RoutineCondition.FIRST_TOMORROW])
        val meter = ElecReading("room-a", "2026-09-21", 1.2, 0.0)
        assertEquals(PowerReading(0.0, tomorrow - day, "room-a"), powerReading("room-a", meter, zone))
    }

    @Test fun localSchedulesDoNotExpireAfterSevenDays() {
        val term = AcademicTerm(2026, 1)
        val index = ScheduleIndex.Builder().apply {
            add("2026-09-20", 1, "实验", "", "23:58", "23:59")
        }.build()
        fun read(origin: ScheduleOrigin, timestamp: Long) = courseReminders(now, ScheduleWindow(mapOf(
            term to ScheduleProjection(ScheduleLoadResult(index, timestamp, true, origin = origin), emptyList()),
        )))
        assertNull(read(ScheduleOrigin.SCHOOL, now - day * 7))
        assertNull(read(ScheduleOrigin.ICS, now + 1))
        assertEquals(1, read(ScheduleOrigin.ICS, now - day * 90)!!.size)
    }

    @Test fun mergedRemindersUseTheFirstValidOriginalForEachLesson() {
        val school = ScheduleIndex.Builder().apply {
            add("2026-09-21", 2, "实验", "", "08:10", "09:40")
            add("2026-09-21", 2, "讲座", "", "10:00", "11:30")
        }.build()
        val shared = ScheduleRule(RuleKind.Add, name = "实验", weekday = 1, slot = 1, weeks = setOf(2))
        val extra = ScheduleRule(RuleKind.Add, name = "自习", weekday = 1, slot = 3, weeks = setOf(2))
        val local = LocalSchedules(
            manual = LocalTimetable(Semester.Legacy, rules = listOf(shared, extra)),
            overlays = listOf(ScheduleOrigin.MANUAL),
        )
        fun ids(schoolAt: Long, localAt: Long = now - 90 * day): List<String>? {
            val result = LocalSnapshot(localAt, local).compose(ScheduleLoadResult(school, schoolAt, true))!!
            val window = ScheduleWindow(mapOf(AcademicTerm(2026, 1) to ScheduleProjection(result, emptyList())))
            return courseReminders(now, window)?.map { it.id }
        }
        val schoolIds = listOf(reminderDigest("lesson", "实验"), reminderDigest("lesson", "讲座"))
        val extraId = reminderDigest("custom", extra.customId)
        val expired = now - 7 * day
        assertEquals(schoolIds + extraId, ids(expired + 1))
        assertEquals(listOf(reminderDigest("custom", shared.customId), extraId), ids(expired))
        assertEquals(schoolIds, ids(now, localAt = now + 1))
        assertNull(ids(expired, localAt = now + 1))
    }

    @Test fun aMatchingLessonAtAnotherSchoolDoesNotReuseTheSentToken() {
        val term = AcademicTerm(2026, 1)
        val index = ScheduleIndex.Builder().apply {
            add("2026-09-20", 1, "实验", "", "23:58", "23:59")
        }.build()
        val window = ScheduleWindow(mapOf(
            term to ScheduleProjection(ScheduleLoadResult(index, now, true), emptyList()),
        ))
        fun item(id: SchoolId) = courseReminders(now, window, id)!!.single()
        val original = item(SchoolId.Sdju)
        val other = item(SchoolId("second"))
        assertEquals(ReminderItem(reminderDigest("lesson", "实验"), original.at), original)
        assertEquals(original.at, other.at)
        assertFalse(original == other)
        assertEquals(other, item(SchoolId("second")))
    }

    @Test fun lastCheckTimesFollowTheirOwnSchoolWithoutResettingTheBudget() {
        val scope = reminderDigest(owner)
        val course = ReminderRecord(now, ReminderReason.EMPTY, nextAt = now + 60_000)
        val state = ReminderState(
            ownerScope = scope, evaluatedAt = now,
            last = mapOf(ReminderKind.COURSE to course, ReminderKind.HOMEWORK to course),
            deliveries = mapOf(reminderDigest("old") to ReminderDelivery(ReminderKind.COURSE, now)),
        )
        val saved = ReminderCodec.encodeState(state)
        assertFalse(saved.contains("courseSchool"))
        val original = checkNotNull(ReminderCodec.decodeState(saved, scope))
        assertEquals(state, original)
        val second = SchoolId("other")
        val switched = original.forSchool(second)
        assertEquals(mapOf(ReminderKind.HOMEWORK to course), switched.last)
        assertEquals(original.deliveries, switched.deliveries)
        val updated = switched.copy(last = state.last)
        val raw = ReminderCodec.encodeState(updated)
        val reopened = checkNotNull(ReminderCodec.decodeState(raw, scope))
        assertEquals(updated, reopened)
        assertEquals(switched.last, reopened.forSchool(SchoolId.Sdju).last)
        val invalid = org.json.JSONObject(raw).put("courseSchool", 42).toString()
        assertNull(ReminderCodec.decodeState(invalid, scope))
    }

    @Test fun readsOnlyEnabledRulesWithAvailableSources() {
        val all = ModuleSnapshot()
        val settings = ReminderSettings(rules = ReminderKind.entries.associateWith { ReminderRule(enabled = true) })
        for (kind in ReminderKind.entries) {
            assertTrue(settings.shouldRead(kind, all))
            assertFalse(ReminderSettings().shouldRead(kind, all))
            assertFalse(settings.copy(paused = true).shouldRead(kind, all))
            val invalid = settings.withRule(kind, ReminderRule(enabled = true, dailyLimit = 0))
            assertFalse(invalid.shouldRead(kind, all))
            assertFalse(settings.shouldRead(kind, ModuleSnapshot(setOf(kind.source))))
        }
        val noTimetable = all.changed(Builtin.ScheduleView, false)
        assertTrue(settings.shouldRead(ReminderKind.COURSE, noTimetable))
        assertTrue(settings.shouldRead(ReminderKind.HOMEWORK, noTimetable))
    }

    @Test fun appliesHiddenAndAddedLessonsAcrossSundayMidnightAndPreservesIdentityAfterEdits() {
        val raw = """
            {
              "2026-09-20":[{"weekIndex":1,"context":"隐藏课","startTime":"23:58"}],
              "2026-09-21":[{"weekIndex":2,"context":"实验课","startTime":"00:05"},
                            {"weekIndex":2,"context":"实验课","startTime":"00:05"},
                            {"weekIndex":2,"context":"时间无效","startTime":"25:30"}],
              "2026-09-22":[{"weekIndex":2,"context":"后天","startTime":"08:10"}]
            }
        """.trimIndent()
        val hide = ScheduleRule(RuleKind.Hide, target = "隐藏课")
        val extra = ScheduleRule(RuleKind.Add, name = "自习", weekday = 1, slot = 2, weeks = setOf(2))
        val edit = ScheduleRule(RuleKind.Edit, target = "实验课", name = "实验课新名称", place = "新教室")
        fun read(rules: List<ScheduleRule>) = courseReminders(now, 7, rules) {
            CourseCacheRow(SchoolAccountId(SchoolId.Sdju, 7), it.key, now, raw)
        }
        val items = requireNotNull(read(listOf(hide, extra)))
        assertEquals(listOf(now + 600_000, Instant.parse("2026-09-21T02:00:00Z").toEpochMilli()), items.map { it.at })
        assertEquals(items, read(listOf(hide, extra, edit)))
        assertEquals(3, read(listOf(hide.copy(enabled = false), extra))!!.size)
    }

    @Test fun checksActualSemesterPerDateAndRejectsUntrustedOrStaleCourseCaches() {
        val boundary = Instant.parse("2027-01-31T15:55:00Z").toEpochMilli()
        val raw = """{"2027-02-01":[{"weekIndex":1,"context":"新学期","startTime":"00:02"}]}"""
        val row = CourseCacheRow(SchoolAccountId(SchoolId.Sdju, 7), "2026-2027-2", boundary, raw)
        val requested = mutableListOf<String>()
        val items = courseReminders(boundary, 7, emptyList()) { term ->
            requested += term.key
            row.takeIf { it.term == term.key }
        }
        assertEquals(listOf("2026-2027-1", "2026-2027-2"), requested)
        assertEquals(boundary + 420_000, items!!.single().at)
        for (bad in listOf(
            row.copy(owner = row.owner.copy(accountId = 8)),
            row.copy(owner = row.owner.copy(school = SchoolId("other"))),
            row.copy(term = "2025-2026-2"), row.copy(payloadJson = "{}"),
            row.copy(fetchedAt = boundary + 1), row.copy(fetchedAt = boundary - 7 * day),
        )) {
            assertNull(courseReminders(boundary, 7, emptyList()) { bad })
        }
    }

    @Test fun usesActualMeterDayAndRoomWithoutConvertingMissingBalancesToZero() {
        val meter = ElecReading("room-a", "2026-09-20", 1.2, 0.0)
        val measuredAt = Instant.parse("2026-09-19T16:00:00Z").toEpochMilli()
        assertEquals(PowerReading(0.0, measuredAt, "room-a"), powerReading("room-a", meter))
        assertNull(powerReading("room-b", meter))
        assertNull(powerReading("", meter.copy(roomId = "")))
        assertNull(powerReading("room-a", meter.copy(balance = null)))
        assertNull(powerReading("room-a", meter.copy(balance = Double.NaN)))
        assertNull(powerReading("room-a", meter.copy(date = "2026-09-31")))
    }

    @Test fun persistsOnlyConfirmedPendingAssignmentsAndScopesThemToAnOwnerAndFreshSnapshot() {
        fun row(work: Int, status: String, deadline: String) = """
            <li data="/work?workId=$work&amp;courseId=52"><div role="option">
              <p>同名作业</p><span class="status">$status</span><span>课程甲</span>
              <span class="fr">$deadline</span>
            </div></li>
        """.trimIndent()
        val exact = "2026-09-21 12:00"
        val html = """<ul class="nav">""" + listOf(
            row(1, "未交", exact), row(2, "待提交", exact), row(3, "待批阅", exact),
            row(4, "", exact), row(5, "未交", "剩余 10 小时"), row(6, "未交", "--"),
            row(7, "未交", "2026-09-20 15:00"), row(8, "未交", "2026-10-10 09:00"),
        ).joinToString("") + "</ul>"
        val assignments = runBlocking {
            ChaoxingStudyRequests { StudyPage(html, Instant.ofEpochMilli(now)) }.assignments()
        }
        val raw = encodeStudyReminders(owner, assignments, now)
        assertFalse(raw.contains("同名作业") || raw.contains("课程甲") || raw.contains(owner))
        val items = requireNotNull(studyReminders(owner, raw, now))
        assertEquals(2, items.map { it.id }.distinct().size)
        assertTrue(items.all { it.at == Instant.parse("2026-09-21T04:00:00Z").toEpochMilli() })
        val renamed = assignments.map { it.copy(title = "更名") }
        assertEquals(items, studyReminders(owner, encodeStudyReminders(owner, renamed, now), now))
        assertNull(studyReminders("other", raw, now))
        assertNull(studyReminders(owner, raw, now - 1))
        assertNull(studyReminders(owner, raw, now + day))
        assertNull(studyReminders(owner, "{}", now))
        assertEquals(emptyList<ReminderItem>(), studyReminders(owner, encodeStudyReminders(owner, emptyList(), now), now))
    }
}

private fun courseReminders(
    now: Long,
    accountId: Long,
    rules: List<ScheduleRule>,
    load: (AcademicTerm) -> CourseCacheRow?,
) = runBlocking {
    val responses = ScheduleResponses { payload, term -> SdjuScheduleFormat.decode(term, payload) }
    val source = object : ScheduleSource {
        override suspend fun cached(term: AcademicTerm, readOnly: Boolean) =
            load(term)?.asSchedule(SchoolAccountId(SchoolId.Sdju, accountId), term, responses)
        override suspend fun rules() = rules
        override suspend fun cachedTermKeys() = error("Unexpected term query")
    }
    val date = Instant.ofEpochMilli(now).atZone(ReminderEngine.DEFAULT_ZONE).toLocalDate()
    courseReminders(now, readScheduleWindow(source, date, includeTomorrow = true))
}
