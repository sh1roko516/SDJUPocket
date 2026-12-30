package com.sh1roko.sdjupocket.widget

import com.sh1roko.sdjupocket.EntryTarget
import com.sh1roko.sdjupocket.widgetEntryTarget
import com.sh1roko.sdjupocket.data.local.WidgetAppearance
import com.sh1roko.sdjupocket.data.local.WidgetOption
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.ScheduleProjection
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.model.TermStart
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetDataTest {
    @Test fun thirdTermWeekendAndLateSlotSurviveCalendarChanges() {
        val calendar = SchoolCalendar(
            "测试学校", "东区", ZoneId.of("Asia/Tokyo"),
            SchoolCalendar.Legacy.slots + ("19:30" to "20:15"),
            listOf(TermStart(9), TermStart(1), TermStart(5)), weekends = setOf(5, 6, 7),
        )
        val term = AcademicTerm(2026, 3)
        val date = LocalDate.of(2027, 5, 9) // Sunday of week one.
        val index = ScheduleIndex.Builder(calendar.suggested(term), calendar).apply {
            add(date.toString(), 1, "实训", "", "19:30", "20:15")
        }.build()
        val projection = ScheduleProjection(ScheduleLoadResult(index, 1L, true), emptyList())
        val agenda = WidgetAgenda.from(ScheduleWindow(mapOf(term to projection)), date.atTime(19, 0))
        assertEquals(6, agenda.calendar.slots.size)
        assertEquals("实训", agenda.cell(6, 6).single().name)
        assertEquals("实训", agenda.cell(6, 5..6).single().name)
        assertEquals(date.atTime(19, 30), agenda.nextChange())
        assertEquals(6, dayRowCount(380, 1f, agenda.calendar.slots.size))
        assertEquals(6, weekRows(250, 1f, agenda.calendar.slots.size).size)
        assertEquals(5, dayRowCount(380, 1f))
    }

    @Test fun compactWeekRowsCoverEverySlotOnceEvenAtLargeFontScale() {
        for (slots in 1..16) {
            val compact = weekRows(250, 2f, slots)
            assertEquals((1..slots).toList(), compact.flatMap { it.toList() })
            assertTrue(compact.all { !it.isEmpty() })
            assertTrue(weekCellLines(250, 2f, compact.size) >= 1)
            assertEquals(slots, weekRows(480, 1f, slots).size)
        }
        assertTrue(weekRows(250, 2f, 16).size < 16)
        assertEquals(16, dayRowCount(480, 1f, 16))
    }

    @Test fun tomorrowShortcutFollowsTheCampusDateAtTapTime() {
        val today = LocalDate.of(2026, 12, 31)
        val date = "2027-01-01"
        assertEquals(EntryTarget.Tomorrow, widgetEntryTarget(WidgetKind.Next.name, date, today))
        assertEquals(EntryTarget.Schedule, widgetEntryTarget(WidgetKind.Next.name, date, today.plusDays(1)))
        assertEquals(EntryTarget.Schedule, widgetEntryTarget(WidgetKind.Next.name, null, today))
        assertEquals(EntryTarget.Power, widgetEntryTarget(WidgetKind.Power.name, date, today))
        assertNull(widgetEntryTarget("unknown", date, today))
    }

    @Test fun everyWidgetHasIndependentReversibleSettings() {
        val groups = WidgetKind.entries.map { it.options }
        assertTrue(groups.all { it.size >= 3 })
        assertEquals(WidgetOption.entries.size, groups.flatten().size)
        assertEquals(WidgetOption.entries.toSet(), groups.flatten().toSet())
        val defaults = WidgetAppearance(monet = true, showIcons = false)
        for (group in groups) {
            val changed = group.fold(defaults) { style, option -> style.set(option, !option.default) }
            val decoded = defaults.copy(changes = WidgetOption.decode(changed.encode()))
            assertEquals(changed, decoded)
            assertEquals(defaults, group.fold(decoded) { style, option -> style.set(option, option.default) })
        }
        for (bad in listOf("unknown", "nextSlot,nextSlot", "nextSlot,")) {
            assertTrue(runCatching { WidgetOption.decode(bad) }.isFailure)
        }
    }

    @Test fun hiddenPastLessonsDoNotBackfillOrPullTomorrowIntoToday() {
        val current = agenda("08:10")
        assertEquals(listOf("课程0"), current.visibleToday(1, true).map { it.name })
        assertEquals("课程1", agenda("09:40").visibleToday(1, true).single().name)
        val end = agenda("19:05")
        assertTrue(end.visibleToday(5, true).isEmpty())
        assertNull(end.nextLesson(false))
        assertEquals("次日课程", end.nextLesson(true)?.name)
    }

    private val monday = Semester.Legacy.firstMonday
    private val index = ScheduleIndex.Builder().apply {
        ScheduleEntry.TIME_SLOTS.forEachIndexed { i, (start, end) ->
            add(monday.toString(), 1, "课程$i", "教室", start, end)
        }
        add(monday.plusDays(1).toString(), 1, "次日课程", "", "10:00", "11:30")
        add(monday.plusWeeks(1).toString(), 2, "下周课程", "", "08:10", "09:40")
    }.build()

    private fun projection(index: ScheduleIndex, vararg rules: ScheduleRule) =
        ScheduleProjection(ScheduleLoadResult(index, 1L, fromCache = true), rules.toList())

    private fun agenda(time: String, day: Long = 0, vararg rules: ScheduleRule): WidgetAgenda {
        val window = ScheduleWindow(mapOf(AcademicTerm.current(monday) to projection(index, *rules)))
        return WidgetAgenda.from(window, monday.plusDays(day).atTime(LocalTime.parse(time)))
    }

    @Test fun mergedRowsUseSlotRangesAndSpeakEachActualLessonTime() {
        val range = weekRows(250, 2f, 16).first()
        assertEquals(1..2, range)
        for (showSlots in listOf(false, true)) {
            assertEquals("1–2", weekSlotLabel(range, "08:10", showSlots))
        }
        assertEquals("08:10", weekSlotLabel(1..1, "08:10", false))
        assertEquals("时段1", weekSlotLabel(1..1, "08:10", true))
        val week = agenda("08:09")
        val lateOnly = weekCellText(week.cell(1, range), false, merged = true)
        assertEquals(WeekCellText("次日课程", "次日课程 10:00 至 11:30"), lateOnly)
        val both = weekCellText(week.cell(0, range), true, merged = true)
        assertEquals("课程0 08:10 至 09:40 教室，课程1 10:00 至 11:30 教室", both.description)
        assertFalse("教室" in weekCellText(week.cell(0, range), false, merged = true).description)
    }

    @Test fun weeklyCellsBoundTheSizeOfOverlappingImportsAndRespectHiddenPlaces() {
        val entry = agenda("08:09").next!!
        assertEquals(WeekCellText("", ""), weekCellText(emptyList(), true))
        val normal = entry.copy(name = "电机学", place = "临港 教学楼")
        assertEquals(WeekCellText("电机学\n教学楼", "电机学 临港 教学楼"), weekCellText(listOf(normal), true))
        assertEquals(WeekCellText("电机学", "电机学"), weekCellText(listOf(normal), false))

        val many = List(120) { entry.copy(name = "课程号🔔" + "课".repeat(496), place = "教室".repeat(250)) }
        val visible = weekCellText(many, true)
        assertEquals("课程号🔔 +119", visible.label)
        assertTrue(visible.description.endsWith("另有117门课"))
        assertTrue(visible.description.length < 250)
        assertTrue("教室" in visible.description)
        assertFalse("教室" in weekCellText(many, false).description)
        assertTrue(weekCellText(many.take(1), true).label.length < 80)
    }

    @Test fun weekRowsKeepSpaceForTheDateHeadingAndUseTheDeclaredMinimumWhenSizeIsMissing() {
        assertEquals(2, weekCellLines(0, 1f))
        assertEquals(2, weekCellLines(140, 1f))
        assertEquals(2, weekCellLines(250, 1f))
        assertEquals(2, weekCellLines(250, 1.65f))
        assertEquals(1, weekCellLines(250, 2f))
        assertEquals(3, weekCellLines(332, 1.3f))
        assertEquals(3, weekCellLines(800, 1f))
    }

    @Test fun shortWeekRowsKeepOverlapCountAndDoNotShortenWideTilesOrSpokenNames() {
        val english = agenda("08:09").next!!.copy(name = "大学英语", place = "信息楼 B205")
        val courses = listOf(english, english.copy(name = "机械设计"))
        val full = weekCellText(courses, true)
        assertEquals("大学英语 +1", full.label)
        val compact = weekCellText(courses, true, lines = 2, widthDp = 250)
        val wide = weekCellText(courses, true, lines = 2, widthDp = 340)
        val single = weekCellText(courses, true, lines = 1, widthDp = 250)
        assertEquals("大学\n+1", compact.label)
        assertEquals("+1 大学英语", wide.label)
        assertEquals("2节", single.label)
        assertTrue(listOf(compact, wide, single).all { it.description == full.description })
        assertEquals("大学英语 信息楼 B205，机械设计 信息楼 B205", full.description)
    }

    @Test fun compactWeekCellsKeepUnicodeIntactAndRespectHiddenClassrooms() {
        val course = agenda("08:09").next!!.copy(name = "新🔔课程", place = "实训楼")
        val single = weekCellText(listOf(course), false, lines = 2)
        assertEquals(WeekCellText("新🔔课程", "新🔔课程"), single)
        val compact = weekCellText(List(120) { course }, false, lines = 2)
        assertEquals("新🔔\n+119", compact.label)
        assertTrue(compact.description.endsWith("另有117门课"))
        assertFalse("实训楼" in compact.description)
    }

    @Test fun classStartsAndEndsAtTheActualMinute() {
        val before = agenda("08:09")
        assertEquals(monday.atTime(8, 10), before.nextChange())
        assertFalse(before.ongoing(before.next!!))
        val start = agenda("08:10")
        assertTrue(start.ongoing(start.next!!))
        assertEquals(monday.atTime(9, 40), start.nextChange())
        val end = agenda("09:40")
        assertEquals("课程1", end.next?.name)
        assertEquals(monday.atTime(10, 0), end.nextChange())
    }

    @Test fun rowBudgetReservesTheCornersAndAdaptsToLargeText() {
        assertEquals(2, dayRowCount(110, 1f))
        assertEquals(3, dayRowCount(144, 1f))
        assertEquals(2, dayRowCount(144, 1.4f))
        assertEquals(1, dayRowCount(110, 2f))
        assertEquals(5, dayRowCount(380, 1f))
    }

    @Test fun smallDayWidgetKeepsCurrentOrNextClassInView() {
        assertEquals(listOf("课程2", "课程3"), agenda("12:45").visibleToday(2).map { it.name })
        val late = agenda("19:05")
        assertEquals(listOf("课程3", "课程4"), late.visibleToday(2).map { it.name })
        assertEquals("次日课程", late.next?.name)
        assertEquals(monday.plusDays(1).atStartOfDay(), late.nextChange())
        assertNull(agenda("13:00", 1).next)
    }

    @Test fun sundayLooksIntoNextWeekWithoutChangingDisplayedWeek() {
        val sunday = agenda("23:59", 6)
        assertEquals(1, sunday.week)
        assertEquals("下周课程", sunday.next?.name)
        assertEquals(7, sunday.days.size)
        assertEquals(2, agenda("00:00", 7).week)
        assertNull(agenda("09:00", -7).week)
    }

    @Test fun lastSundayKeepsTodayButUsesTheNextTermsFirstLessonAndRules() {
        val sunday = LocalDate.of(2027, 1, 31)
        val nextDay = sunday.plusDays(1)
        val current = ScheduleIndex.Builder().apply {
            add(sunday.toString(), 20, "本学期", "", "08:10", "09:40")
            add(nextDay.toString(), 21, "旧课表", "", "08:10", "09:40")
        }.build()
        val spring = Semester(nextDay, 18)
        val next = ScheduleIndex.Builder(spring).apply {
            add(nextDay.toString(), 1, "停课", "", "08:10", "09:40")
            add(nextDay.toString(), 1, "春季课程", "", "10:00", "11:30")
        }.build()
        val hide = ScheduleRule(RuleKind.Hide, term = nextDay.toString(), target = "停课")
        val window = ScheduleWindow(mapOf(
            AcademicTerm(2026, 1) to projection(current),
            AcademicTerm(2026, 2) to projection(next, hide),
        ))
        val late = WidgetAgenda.from(window, sunday.atTime(23, 59))
        assertEquals(20, late.week)
        assertEquals("本学期", late.today.single().name)
        assertEquals(listOf("本学期"), late.days.flatten().map { it.name })
        assertEquals("春季课程", late.nextLesson(true)?.name)
        assertNull(late.nextLesson(false))
        assertEquals(nextDay.atStartOfDay(), late.nextChange())
        assertEquals("明日首课", WidgetKind.nextText(late, WidgetAppearance()).first())
        assertEquals("2027-02-01", WidgetKind.Next.targetDate(WidgetData(late), WidgetAppearance()))
        val early = WidgetAgenda.from(window, sunday.atTime(8, 15))
        assertEquals("本学期", WidgetKind.nextText(early, WidgetAppearance())[2])
        assertNull(WidgetKind.Next.targetDate(WidgetData(early), WidgetAppearance()))
    }

    @Test fun onlyNextCanShowTheNewTermWhenTheCurrentCacheIsMissing() {
        val now = LocalDate.of(2027, 1, 31).atTime(23, 59)
        val semester = Semester(LocalDate.of(2027, 2, 1), 18)
        val next = ScheduleIndex.Builder(semester).apply {
            add("2027-02-01", 1, "春季首课", "", "10:00", "11:30")
        }.build()
        val spring = AcademicTerm(2026, 2)
        val agenda = WidgetAgenda.from(ScheduleWindow(mapOf(spring to projection(next))), now)
        val style = WidgetAppearance()
        val data = WidgetData(agenda)
        val shown = requireNotNull(WidgetKind.Next.agendaFor(data, style))
        assertEquals("春季首课", WidgetKind.nextText(shown, style)[2])
        assertEquals("2027-02-01", WidgetKind.Next.targetDate(data, style))
        assertEquals(semester.firstMonday.atStartOfDay(), agenda.nextChange())
        assertNull(WidgetKind.Day.agendaFor(data, style))
        assertNull(WidgetKind.Week.agendaFor(data, style))
        assertNull(WidgetKind.Day.targetDate(data, style))
        assertNull(WidgetKind.Next.targetDate(data.copy(hidden = "应用已加锁"), style))
        assertNull(WidgetKind.Next.agendaFor(data, style.set(WidgetOption.Tomorrow, false)))
        val empty = ScheduleWindow(mapOf(spring to projection(ScheduleIndex.Builder(semester).build())))
        val noLessons = WidgetAgenda.from(empty, now)
        assertNull(WidgetKind.Next.agendaFor(WidgetData(noLessons), style))
        val unavailable = WidgetAgenda.from(ScheduleWindow(emptyMap()), now)
        assertNull(WidgetKind.Next.agendaFor(WidgetData(unavailable), style))
    }

    @Test fun midweekTermBoundaryDistinguishesMissingAndEmptyCacheAndRespectsTomorrowSwitch() {
        val last = LocalDate.of(2027, 8, 31)
        val semester = Semester(LocalDate.of(2027, 2, 1), 30)
        val previous = AcademicTerm(2026, 2) to projection(ScheduleIndex.Builder(semester).build())
        val style = WidgetAppearance()
        val missing = WidgetAgenda.from(ScheduleWindow(mapOf(previous)), last.atTime(23, 59))
        assertNull(missing.next)
        assertEquals("未缓存明日课表", WidgetKind.nextText(missing, style)[2])
        assertEquals("2027-09-01", WidgetKind.Next.targetDate(WidgetData(missing), style))
        assertNull(WidgetKind.Next.targetDate(WidgetData(missing), style.set(WidgetOption.Tomorrow, false)))
        assertEquals("今天无后续课", WidgetKind.nextText(missing, style.set(WidgetOption.Tomorrow, false))[2])
        assertEquals("本周部分日期的课表不可用", WidgetKind.weekMessage(missing))
        val autumn = ScheduleIndex.Builder(Semester(LocalDate.of(2027, 9, 6), 18)).build()
        val complete = ScheduleWindow(mapOf(previous, AcademicTerm(2027, 1) to projection(autumn)))
        val empty = WidgetAgenda.from(complete, last.atTime(23, 59))
        assertEquals("今明两天无后续课", WidgetKind.nextText(empty, style)[2])
        assertNull(WidgetKind.Next.targetDate(WidgetData(empty), style))
        assertEquals("当前不在教学周", WidgetKind.weekMessage(empty))
    }

    private val boundary = LocalDate.of(2026, 8, 31) // Monday in both teaching calendars.
    private val springTerm = AcademicTerm(2025, 2)

    private fun splitWeek(unavailable: Set<AcademicTerm> = emptySet()): ScheduleWindow {
        val spring = ScheduleIndex.Builder(Semester(LocalDate.of(2026, 2, 23), 30)).apply {
            add("2026-08-31", 28, "春季收尾", "", "08:10", "09:40")
            add("2026-09-01", 28, "旧课表的周二", "", "08:10", "09:40")
        }.build()
        val autumn = ScheduleIndex.Builder(Semester(boundary, 18)).apply {
            add("2026-08-31", 1, "秋季课表的周一", "", "10:00", "11:30")
            add("2026-09-01", 1, "停课", "", "08:10", "09:40")
            add("2026-09-01", 1, "秋季首课", "", "10:00", "11:30")
            add("2026-09-06", 1, "周日实验", "", "08:10", "09:40")
            add("2026-09-07", 2, "第二周", "", "08:10", "09:40")
        }.build()
        val imported = ScheduleLoadResult(
            autumn, 2L, fromCache = true, origin = ScheduleOrigin.ICS,
            localRules = listOf(ScheduleRule(RuleKind.Hide, term = boundary.toString(), target = "停课")),
        )
        return ScheduleWindow(mapOf(
            springTerm to projection(spring),
            AcademicTerm(2026, 1) to ScheduleProjection(imported, emptyList()),
        ), unavailable)
    }

    @Test fun weekUsesEachDatesOwnTermAndLocalRulesEvenWithTomorrowDisabled() {
        val window = splitWeek()
        val mondayNight = boundary.atTime(23, 59)
        val weekOnly = WidgetAgenda.from(window, mondayNight, includeTomorrow = false)
        val combined = WidgetAgenda.from(window, mondayNight)
        assertEquals(28, weekOnly.week)
        assertNull(weekOnly.next)
        assertEquals("秋季首课", combined.next?.name)
        assertEquals("2026-09-01", WidgetKind.Next.targetDate(WidgetData(combined), WidgetAppearance()))
        assertEquals(weekOnly.days, combined.days)
        assertEquals("春季收尾", combined.cell(0, 1).single().name)
        assertTrue(combined.cell(1, 1).isEmpty())
        assertEquals("秋季首课", combined.cell(1, 2).single().name)
        assertEquals(listOf("春季收尾", "秋季首课", "周日实验"), combined.days.flatten().map { it.name })

        val sunday = WidgetAgenda.from(window, mondayNight.plusDays(6))
        assertEquals(1, sunday.week)
        assertEquals(combined.days, sunday.days)
        assertEquals("第二周", sunday.next?.name)
        val nextOnly = WidgetAgenda.from(window, sunday.now, wholeWeek = false)
        assertEquals("第二周", nextOnly.next?.name)
        assertEquals(sunday.today, nextOnly.days.flatten())
    }

    @Test fun unavailableSchoolDayDoesNotHideOrReplaceAnAvailableIcsWeek() {
        val agenda = WidgetAgenda.from(splitWeek(setOf(springTerm)), boundary.atTime(9, 0))
        val style = WidgetAppearance()
        val data = WidgetData(agenda)
        assertFalse(agenda.cached(0))
        assertTrue(agenda.cached(1))
        assertNull(agenda.week)
        assertTrue(agenda.today.isEmpty())
        assertEquals("秋季首课", agenda.tomorrow?.name)
        assertNull(WidgetKind.Day.agendaFor(data, style))
        assertEquals(agenda, WidgetKind.Week.agendaFor(data, style))
        assertNull(WidgetKind.weekMessage(agenda))
        assertEquals(listOf("秋季首课", "周日实验"), agenda.days.flatten().map { it.name })
        assertNull(WidgetKind.Week.agendaFor(data.copy(hidden = "应用已加锁"), style))
    }

    @Test fun continuingSemesterSuppliesTomorrowWhenItStillCoversTheDate() {
        val term = ScheduleIndex.Builder(Semester(LocalDate.of(2026, 2, 23), 30)).apply {
            add("2026-09-01", 28, "跨月实验", "", "08:10", "09:40")
        }.build()
        val window = ScheduleWindow(mapOf(springTerm to projection(term)))
        val week = WidgetAgenda.from(window, boundary.atTime(23, 59))
        assertTrue(week.tomorrowCached)
        assertEquals("跨月实验", week.next?.name)
        assertEquals(week.next, week.cell(1, 1).single())
        val day = WidgetAgenda.from(window, week.now, wholeWeek = false, includeTomorrow = false)
        assertTrue(day.todayCached)
        assertNull(day.next)
        assertTrue(day.days.flatten().isEmpty())
    }

    @Test fun localRulesApplyToAllSizesAndPreserveOverlaps() {
        val current = agenda("07:00", 0,
            ScheduleRule(RuleKind.Hide, target = "课程0"),
            ScheduleRule(RuleKind.Edit, target = "课程1", place = "新教室"),
            ScheduleRule(RuleKind.Add, weekday = 1, slot = 1, span = 2, weeks = setOf(1), name = "实验"),
        )
        assertEquals("实验", current.next?.name)
        assertEquals("实验", current.cell(0, 1).single().name)
        assertEquals(setOf("实验", "课程1"), current.cell(0, 2).map { it.name }.toSet())
        assertEquals("新教室", current.today.single { it.name == "课程1" }.place)
        assertEquals("课程0", agenda("07:00").next?.name)
    }

    @Test fun electricityKeepsZeroButNeverReusesOldOrOtherRoomsUsage() {
        val reading = ElecReading("A", monday.toString(), 0.0, 0.0)
        val others = listOf(reading.copy(roomId = "B", yesterdayUsage = 7.0))
        assertEquals(WidgetPower(0.0, monday.toString(), 0.0), WidgetPower.from(reading, others + reading, monday))
        assertNull(WidgetPower.from(reading, others, monday)?.yesterday)
        assertNull(WidgetPower.from(reading, listOf(reading), monday.plusDays(1))?.yesterday)
        assertNull(WidgetPower.from(reading.copy(balance = null), others, monday))
        assertEquals(9.8, WidgetPower.from(reading, listOf(reading.copy(yesterdayUsage = 9.8)), monday)?.yesterday)
    }
}
