package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticeDirectory
import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleFormat
import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.data.backup.CourseBackup
import com.sh1roko.sdjupocket.data.backup.LocalScheduleArchive
import com.sh1roko.sdjupocket.data.mapping.decodeIndex
import com.sh1roko.sdjupocket.data.mapping.encodeIndex
import com.sh1roko.sdjupocket.data.model.*
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec
import com.sh1roko.sdjupocket.data.repository.LocalSnapshot
import com.sh1roko.sdjupocket.data.repository.LocalTimetable
import com.sh1roko.sdjupocket.data.repository.ScheduleInventory
import com.sh1roko.sdjupocket.data.repository.ScheduleProvider
import com.sh1roko.sdjupocket.data.repository.ScheduleProviders
import com.sh1roko.sdjupocket.data.repository.UnavailableScheduleProvider
import com.sh1roko.sdjupocket.ui.viewmodel.describe
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.features.schedule.ScheduleCapabilities
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.*
import example.harbor.HarborNotices
import example.harbor.HarborSchedule
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Compiled separately against the published SDK. Only the host supplies contract classes here. */
class HarborSchoolTest {
    private val accounts = AccountLifetime()
    private var scheduleReads = 0
    private var noticeReads = 0
    private val schedule = HarborSchedule {
        scheduleReads++
        "2026-2027-1|2026-09-07|16\n2026-09-07|A|海洋地理|东楼"
    }
    private val news = HarborNotices {
        noticeReads++
        "1|2026-09-01|新学期|正文"
    }
    private val harbor = SchoolId("harbor")
    private val modules = ModuleStore(ModuleSnapshot(), {})
    private val schools = SchoolDirectory(
        modules,
        SchoolAdapters(
            SchoolServices.Sdju,
            NoticeAdapter(SdjuNoticeDirectory) { _, _ -> error("Do not start SDJU login") },
            ScheduleAdapter(SdjuScheduleFormat) { _, _ -> error("Do not start SDJU login") },
            AcademicAdapter(),
        ),
        SchoolAdapters(
            SchoolServices(harbor, setOf(SchoolService.Schedule, SchoolService.Notices)),
            NoticeAdapter(news) { _, _ -> NoticeProviders({ news }) },
            ScheduleAdapter(schedule, HarborSchedule.calendar) { _, _ -> schedule },
            scheduleProviders = ScheduleProviders(
                ScheduleProvider.Manual.registration(),
                ScheduleProvider.School.registration(),
                ScheduleProvider.Ics.registration("示例学校未启用文件导入"),
            ),
        ),
    )
    private val visits = schools.project { it.schedule }
    private val rows = mutableMapOf<String, String>()
    private val notices = NoticeBindings(
        accounts, modules, schools.project { it.notices }, { "fixture" },
    ) { access ->
        object : NoticeIndexStore {
            override suspend fun read(category: NoticeCategory) = rows[access.owner.key(category)]?.let {
                decodeIndex(access.owner.school, category, it, access.directory)
            }

            override suspend fun write(category: NoticeCategory, list: NoticeList) {
                val encoded = encodeIndex(access.owner.school, list)
                access.commit(currentCoroutineContext()) { rows[access.owner.key(category)] = encoded }
            }
        }
    }

    @After fun close() {
        accounts.rotate(accounts.generation) {}
    }

    @Test fun providerOrderAndAvailabilityTravelWithTheSchoolWithoutOpeningASession() = runBlocking<Unit> {
        val initial = schools.state.value
        val defaults = initial.source.adapter.scheduleProviders
        assertTrue(defaults.available(ScheduleOrigin.ICS))
        assertTrue(schools.select(initial, harbor))
        val family = schools.state.value.source.adapter
        val data = ScheduleInventory(0, LocalSchedules(), null, family.scheduleProviders)
        val view = data.describe(AcademicTerm(2026, 3), family.calendar)
        assertEquals(HarborSchedule.calendar.schoolName, view.schoolName)
        assertEquals(ScheduleOrigin.MANUAL, view.choices.first().origin)
        assertEquals(ScheduleOrigin.SCHOOL, view.active)
        assertEquals("示例学校未启用文件导入", view.choices.last().unavailable)
        assertThrows(UnavailableScheduleProvider::class.java) { family.scheduleProviders.requireProvider(ScheduleOrigin.ICS) }
        assertTrue(schools.select(schools.state.value, SchoolId.Sdju))
        assertSame(defaults, schools.state.value.source.adapter.scheduleProviders)
        assertEquals(0, scheduleReads)
    }

    @Test fun thirdPartySchoolOnlyExposesItsOwnCapabilities() = runBlocking {
        val old = checkNotNull(modules.admission(Builtin.ScheduleData))
        val card = checkNotNull(modules.admission(Builtin.Card))
        val neutral = checkNotNull(modules.admission(Builtin.Study))
        assertTrue(schools.select(schools.state.value, harbor))
        val selected = modules.current
        assertEquals(harbor, selected.services.school)
        assertTrue(selected.enabled(Builtin.Notice))
        assertTrue(selected.enabled(Builtin.ScheduleView))
        assertFalse(selected.services.portal)
        assertFalse(selected.services.weChat)
        assertFalse(selected.supported(Builtin.Academic))
        assertFalse(selected.supported(Builtin.MapLocation))
        assertNull(modules.admission(Builtin.Card))
        assertNull(modules.admission(Builtin.SeatBooking))
        assertFalse(modules.setEnabled(Builtin.Electricity, true, selected))
        assertTrue(schools.select(schools.state.value, SchoolId.Sdju))
        assertTrue(modules.current.enabled(Builtin.Card))
        assertThrows(CancellationException::class.java) { old.commit { fail() } }
        assertThrows(CancellationException::class.java) { card.commit { fail() } }
        assertTrue(neutral.commit { true })
        assertEquals(0, scheduleReads + noticeReads)
    }

    @Test fun bothProvidersMoveTogetherAndOldReadersStayRevokedAfterReturn() = runBlocking {
        val old = notices.current()
        assertTrue(schools.select(schools.state.value, harbor))
        val current = notices.current()
        val visit = visits.capture()
        assertSame(current.visit.key, visit.key)
        assertEquals(listOf("海港公告"), current.sections.labels)
        assertFalse(old.visit.current())
        val source = visit.adapter.open(accounts.generation, visit::check)
        val host = NoticeHost(current)
        val category = NoticeCategory.School
        assertTrue(runCatching { host.refresh(NoticeCategory.Campus) }.exceptionOrNull() is NoticeError)
        assertEquals(0, noticeReads)
        val item = host.refresh(category).list.items.single()
        assertEquals("新学期", item.title)
        assertEquals("<p>正文</p>", host.article(category, item).body)
        assertTrue(schools.select(schools.state.value, SchoolId.Sdju))
        assertSame(SdjuNoticeDirectory, notices.current().directory)
        assertTrue(schools.select(schools.state.value, harbor))
        assertTrue(runCatching { source.fetch(AcademicTerm(2026, 1)) }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { host.snapshot(category) }.exceptionOrNull() is CancellationException)
        host.close()
        val restored = NoticeHost(notices.current())
        assertEquals(item, restored.snapshot(category)!!.items.single())
        assertTrue(runCatching { restored.article(category, item) }.exceptionOrNull() is NoticeError)
        assertEquals(2, noticeReads)
        assertEquals(0, scheduleReads)
        restored.close()
    }

    @Test fun thirdTermAndSixthPeriodSurviveManualBackupAndOfflineRead() = runBlocking {
        val term = AcademicTerm(2026, 3)
        val day = LocalDate.parse("2027-05-03")
        val sdju = visits.capture().adapter
        assertFalse(sdju.format.acceptsBackup(term, "{}"))
        assertTrue(schools.select(schools.state.value, harbor))
        val adapter = visits.capture().adapter
        val profile = adapter.calendar
        assertEquals(term, profile.current(day))
        assertEquals(term, profile.choices(day, emptyList()).first())
        assertEquals(setOf(5, 6), profile.weekends)
        val raw = "2026-2027-3|2027-05-03|12\n2027-05-03|F|航海实训|海港"
        val index = adapter.format.decode(term, raw)
        assertEquals(6, index.entriesOn(day.toString()).single().slot)
        val rule = ScheduleRule(RuleKind.Add, weekday = 1, slot = 6, weeks = setOf(1),
            name = "实训小组", term = day.toString())
        val document = LocalSchedules(ScheduleOrigin.MANUAL, LocalTimetable(index.semester, rules = listOf(rule)))
        val payload = LocalSchedulesCodec.encode(term, document, profile)
        val archive = LocalScheduleArchive(harbor, adapter.format, profile)
        val row = CourseBackup(LocalSchedulesCodec.key(term), 1L, payload)
        val restored = archive.preflight(listOf(row)).single()
        assertTrue(LocalScheduleArchive(SchoolId.Sdju, sdju.format).preflight(listOf(row)).isEmpty())
        val snapshot = LocalSnapshot(1L, LocalSchedulesCodec.decode(term, restored.payload, profile), profile)
        val runtime = scheduleRuntime(object : ScheduleSource {
            override val schoolCalendar = profile
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean) =
                if (term.number == 3 && readOnly) snapshot.result else null
            override suspend fun cachedTermKeys() = listOf(term.key)
            override suspend fun rules(): List<ScheduleRule> = error("No school rules for a manual timetable")
        })
        try {
            val reader = runtime.app.child().service(Builtin.ScheduleData.id, ScheduleCapabilities.reader)
            val window = reader.localWeek(day)
            assertSame(profile, window.schoolCalendar)
            assertEquals(term, window.termFor(day))
            val lesson = window.entriesOn(day)!!.single()
            assertEquals("实训小组", lesson.name)
            assertEquals(6, lesson.slot)
            assertEquals("19:00", lesson.startTime)
            assertEquals("19:45", lesson.endTime)
            assertEquals(0, scheduleReads)
        } finally {
            runtime.app.close()
        }
    }

    @Test fun sdkDocumentSurvivesHostBackupChecksAndOfflineWeekProjection() = runBlocking {
        assertTrue(schools.select(schools.state.value, harbor))
        val visit = visits.capture()
        val term = AcademicTerm(2026, 1)
        val doc = visit.adapter.open(accounts.generation, visit::check).fetch(term)
        val archive = LocalScheduleArchive(harbor, visit.adapter.format, visit.adapter.calendar)
        val backup = archive.forExport(CourseBackup(term.key, 1L, doc.payload))
        val row = archive.preflight(listOf(backup, backup.copy(term = "2026-2027-2"))).single()
        val local = object : ScheduleSource {
            override val schoolCalendar = visit.adapter.calendar
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean) =
                if (term.key == row.term) ScheduleLoadResult(
                    visit.adapter.format.decode(term, row.payload), row.fetchedAt, fromCache = true,
                ) else null
            override suspend fun cachedTermKeys() = listOf(row.term)
            override suspend fun rules() = emptyList<ScheduleRule>()
        }
        val runtime = scheduleRuntime(local)
        try {
            val reader = runtime.app.child().service(Builtin.ScheduleData.id, ScheduleCapabilities.reader)
            val day = HarborSchedule.campusDate(Instant.parse("2026-09-06T15:30:00Z"))
            assertEquals(LocalDate.of(2026, 9, 7), day)
            val lesson = reader.localWeek(day).entriesOn(day)!!.single()
            assertEquals("海洋地理", lesson.name)
            assertEquals("08:30", lesson.startTime)
            assertEquals("09:15", lesson.endTime)
            assertEquals(1, scheduleReads)
        } finally {
            runtime.app.close()
        }
    }
}
