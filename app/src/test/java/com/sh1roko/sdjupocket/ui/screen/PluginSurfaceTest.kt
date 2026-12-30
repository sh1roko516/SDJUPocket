package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleSource
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCard
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginPageSpec
import com.sh1roko.sdjupocket.extensions.PluginSettings
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.extensions.SettingField
import com.sh1roko.sdjupocket.extensions.SettingKind
import com.sh1roko.sdjupocket.extensions.visibleCourseName
import com.sh1roko.sdjupocket.features.schedule.readScheduleWindow
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolService
import com.sh1roko.sdjupocket.school.SchoolServices
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginSurfaceTest {
    private val now = Instant.parse("2026-01-02T01:00:59.900Z")

    private fun projection(vararg times: String) = nextExamText(
        listOf(ExamGroup(false, times.map { Exam("物理", "秘密", it, "私密", mapOf("座位" to "私密")) }, emptyList())),
        now,
    )

    @Test fun projectionOnlyUsesKnownStartAndTitleAtCampusTime() {
        assertEquals("物理 · 1月2日 09:02 · 还有 2 分钟", projection("时间未定", "2026-01-02 09:02-10:12"))
        assertEquals("物理 · 时间待公布", projection("2026-01-02"))
        assertEquals("物理 · 时间待公布", projection("待定"))
        assertNull(projection("2025-12-01 09:02"))
        assertNull(projection())
    }

    @Test fun examProjectionUsesTheBoundCampusClockAndCountsRealMinutesAcrossDst() {
        val zone = ZoneId.of("America/New_York")
        fun exam(time: String, instant: String): String? {
            val entry = Exam("物理", "", time, "", emptyMap())
            return nextExamText(listOf(ExamGroup(false, listOf(entry), emptyList())), Instant.parse(instant), zone)
        }
        assertEquals("物理 · 3月8日 03:10 · 还有 20 分钟", exam("2026-03-08 03:10", "2026-03-08T06:50:00Z"))
        assertEquals("物理 · 11月1日 01:50 · 还有 20 分钟", exam("2026-11-01 01:50", "2026-11-01T06:30:00Z"))
    }

    @Test fun staticCardsAndNavigationButtonsDoNotSubscribeToExamData() {
        val items = PluginNode.Items(listOf(PluginNode.Button("查看"), PluginNode.Text("结果")))
        assertFalse(items.containsExam())
        assertTrue(PluginNode.Group(listOf(items, PluginNode.Items(listOf(PluginNode.NextExam)))).containsExam())
    }

    private val local = LocalDateTime.parse("2026-01-02T09:00")
    private val course = ScheduleEntry(
        "2026-01-02", "  课程\n \t\u2028\u202e名称 ", "秘密地点", "10:00", "11:30", 18, 2,
        originalName = "原名称", teacher = "老师", note = "备注", customId = "私密标识",
    )

    @Test fun projectionHasOnlyTheSanitizedCourseNameAndStartWithinTheTwoDayWindow() {
        assertEquals("课程 名称 · 1月2日 10:00", nextCourseText(course, local))
        assertEquals("课程 名称 · 1月3日 10:00", nextCourseText(course.copy(date = "2026-01-03"), local))
        val title = "课".repeat(79)
        assertEquals("$title · 1月2日 10:00", nextCourseText(course.copy(name = title + "📚大学"), local))
        assertNull(nextCourseText(course.copy(startTime = "09:00"), local))
        assertNull(nextCourseText(course.copy(startTime = "无"), local))
        assertNull(nextCourseText(course.copy(date = "2026-01-04"), local))
        assertNull(nextCourseText(course.copy(name = "\n \t"), local))
        assertNull(nextCourseText(course.copy(name = "\u200b\u202e"), local))
        assertEquals("", visibleCourseName("\u200b\u0000\u2066"))
        assertEquals(title, visibleCourseName("$title 乙"))
        assertEquals("甲 乙", visibleCourseName("甲\ud800\u200D\udfff乙"))
        assertEquals("甲".repeat(78), visibleCourseName("甲".repeat(78) + " 📚乙"))
        assertEquals("甲".repeat(77) + " 📚", visibleCourseName("甲".repeat(77) + " 📚乙"))
    }

    @Test fun localWindowAndSdkPreviewAgreeAcrossShanghaiMidnightAndExactStarts() = runBlocking {
        val cases = requireNotNull(javaClass.getResourceAsStream("/api2/next-course.json"))
            .bufferedReader().use { JSONObject(it.readText()) }
        val schedule = ScheduleIndex.Builder().apply {
            add("2027-01-04", 17, "\u200b", "隐藏", "08:00", "08:05")
            add("2027-01-04", 17, "示例物理", "隐藏", "08:10", "09:40")
            add("2027-01-05", 17, "示例英语", "隐藏", "10:00", "11:30")
        }.build()
        val source = object : ScheduleSource {
            override suspend fun cached(term: AcademicTerm, readOnly: Boolean): ScheduleLoadResult {
                assertTrue(readOnly)
                return ScheduleLoadResult(schedule, 0L, true)
            }
            override suspend fun cachedTermKeys(): List<String> = error("No catalog query")
            override suspend fun rules() = emptyList<ScheduleRule>()
        }
        for (input in cases.keys()) {
            val now = Instant.parse(input).atZone(campusTimeZone).toLocalDateTime()
            val window = readScheduleWindow(source, now.toLocalDate(), includeTomorrow = true)
            val expected = if (cases.isNull(input)) null else cases.getString(input)
            val entry = window.nextCourse(now) { visibleCourseName(it).isNotEmpty() }
            assertEquals(input, expected, entry?.let { nextCourseText(it, now) })
        }
    }

    private fun coursePlugin(): InstalledPlugin {
        val data = PluginCard("demo.course/data", "课程", PluginNode.Items(listOf(PluginNode.NextCourse)))
        val other = PluginCard("demo.course/static", "说明", PluginNode.Text("说明"))
        val permissions = setOf(PluginCodec.COURSE_READ)
        val pkg = PluginPackage("demo.course", "课程", "1.0.0", "demo", permissions, listOf(data, other), "digest", 2, 2)
        return InstalledPlugin(pkg, true, permissions, false)
    }

    private fun withPage(): InstalledPlugin {
        val original = coursePlugin()
        val page = PluginPageSpec("demo.course/page.daily", "今日", original.pkg.cards.map { it.id }.reversed())
        val launcher = PluginCard("demo.course/start", "入口", PluginNode.OpenPage(page))
        val exams = PluginCard("demo.course/exams", "考试", PluginNode.NextExam)
        val grants = original.grants + PluginCodec.EXAMS_READ
        val pkg = original.pkg.copy(
            apiMin = 3, apiMax = 3, pages = listOf(page), cards = original.pkg.cards + launcher + exams, permissions = grants,
        )
        return original.copy(pkg = pkg, grants = grants)
    }

    @Test fun aPageCanOnlyOpenExamsFromAnExplicitButton() {
        val base = withPage()
        val button = PluginCard("demo.course/detail", "详情", PluginNode.Items(listOf(PluginNode.Button("考试"))))
        val plugin = base.copy(pkg = base.pkg.copy(cards = base.pkg.cards + button))
        val modules = ModuleSnapshot()
        var active = true
        val surface = PluginSurface(PluginState(listOf(plugin)), { modules }) { active }
        val action = surface.cards.getValue(button.id)
        val data = surface.cards.getValue("demo.course/exams")
        assertTrue(surface.opensExams(action, modules))
        assertFalse(surface.readsExams(action, modules))
        assertFalse(surface.opensExams(data, modules))
        assertTrue(surface.readsExams(data, modules))
        val page = surface.pages.values.single()
        assertFalse(page.cards.any { surface.opensExams(it, modules) || surface.readsExams(it, modules) })
        active = false
        assertFalse(surface.opensExams(action, modules))
    }

    @Test fun shortcutsDistinguishDuplicateTitlesAndPluginNames() {
        fun installed(id: String, name: String, ids: List<String> = listOf("daily")): InstalledPlugin {
            val sample = withPage()
            val card = PluginCard("$id/body", "内容", PluginNode.Text("示例"))
            val pages = ids.map { PluginPageSpec("$id/page.$it", "今日", listOf(card.id)) }
            return sample.copy(pkg = sample.pkg.copy(id = id, name = name, pages = pages, cards = listOf(card)))
        }
        val one = installed("demo.one", "课程")
        val others = listOf(
            installed("demo.two", "课程"), installed("demo.three", "考试"),
            installed("demo.four", "日程", listOf("a", "b")),
        )
        val surface = PluginSurface(PluginState(others + one))
        val labels = surface.pages.values.map { surface.pageLabel(it, compact = true) }
        assertEquals(5, labels.toSet().size)
        assertTrue(labels.any { "考试" in it })
        assertTrue(labels.any { "demo.two" in it })
        val imitator = installed("demo.five", "手册").let {
            it.copy(pkg = it.pkg.copy(pages = listOf(it.pkg.pages.single().copy(title = "今日 · 课程"))))
        }
        val collision = PluginSurface(PluginState(listOf(one, others[1], imitator)))
        assertEquals(3, collision.pages.values.map { collision.pageLabel(it, compact = true) }.toSet().size)
        val group = installed("demo.six", "笔记", listOf("a", "b", "c")).pkg
        val pages = group.pages.take(2) + group.pages.last().copy(title = "今日 · a")
        val trio = group.copy(pages = pages)
        assertEquals(3, pages.map(trio::pageTitle).toSet().size)
        val single = PluginSurface(PluginState(listOf(one)))
        assertEquals("今日", single.pageLabel(single.pages.values.single(), compact = true))
    }

    @Test fun pageLinksRecheckCatalogIdentityOwnerAndExactPackage() {
        val plugin = withPage()
        val state = PluginState(listOf(plugin))
        val modules = ModuleSnapshot()
        var live = true
        val surface = PluginSurface(state, { modules }) { live }
        val spec = plugin.pkg.pages.single()
        val page = surface.pages.getValue(spec.id)
        val entry = surface.cards.getValue("demo.course/start")
        assertEquals(spec.cardIds, page.cards.map { it.card.id })
        assertSame(page, surface.resolvePage(spec.id, "digest"))
        assertNull(surface.resolvePage(spec.id, "replacement"))
        assertSame(page, surface.link(entry, spec))
        assertNull(surface.link(entry, spec.copy()))
        assertNull(surface.link(page.cards.first(), spec))
        val newSurface = PluginSurface(state.copy(revision = 2), { modules }) { true }
        assertFalse(newSurface.canOpen(page))
        assertNull(newSurface.link(entry, spec))
        live = false
        assertFalse(surface.canOpen(page))
        assertNull(surface.resolvePage(spec.id, "digest"))
        assertNull(surface.link(entry, spec))
    }

    @Test fun pageRequiresEveryGrantAndEveryCardInTheSameActiveInstallation() {
        val plugin = withPage()
        val state = PluginState(listOf(plugin))
        val id = plugin.pkg.id
        val disabled = listOf(
            plugin.copy(blocked = true), plugin.copy(enabled = false),
            plugin.copy(grants = setOf(PluginCodec.COURSE_READ)),
            plugin.copy(pkg = plugin.pkg.copy(cards = plugin.pkg.cards.drop(1))),
        )
        for (other in disabled) assertTrue(PluginSurface(PluginState(listOf(other))).pages.isEmpty())
        assertTrue(PluginSurface(state.copy(paused = true)).pages.isEmpty())
        assertTrue(PluginSurface(state.copy(quarantined = setOf(id))).pages.isEmpty())
        assertTrue(PluginSurface().pages.isEmpty())
        val foreign = coursePlugin().let { it.copy(pkg = it.pkg.copy(id = "other.plugin")) }
        assertTrue(PluginSurface(PluginState(listOf(plugin, foreign))).pages.isEmpty())
    }

    @Test fun selectedBranchesControlReadsAndLinksButNeverBypassTheOriginalGrant() = runBlocking {
        val base = withPage()
        val page = base.pkg.pages.single()
        val schema = PluginSettings(1, listOf(SettingField("show", SettingKind.Toggle, "显示", "off")))
        val conditional = PluginNode.IfSetting("show", "on", listOf(
            PluginNode.NextCourse, PluginNode.NextExam, PluginNode.Button("考试"), PluginNode.OpenPage(page),
        ))
        val test = PluginCard("demo.course/conditional", "示例", conditional, schema)
        val plugin = base.copy(pkg = base.pkg.copy(apiMin = 4, apiMax = 4, cards = base.pkg.cards + test))
        val modules = ModuleSnapshot()
        var reads = 0
        var current = true
        val surface = PluginSurface(PluginState(listOf(plugin)), { modules }, { reads++; null }) { current }
        val hidden = surface.cards.getValue(test.id)
        val selected = SavedCardPreferences(plugin.settingsOrigin, schema.save(mapOf("show" to "on")))
        val shown = hidden.configured(selected)
        val stale = hidden.configured(selected.copy(choices = selected.choices.copy(version = 2)))
        val other = hidden.configured(selected.copy(origin = selected.origin.copy(source = "another")))
        val copy = CardBinding(plugin, test).configured(selected)
        for (blocked in listOf(hidden, stale, other, copy)) {
            assertNull(surface.courseText(blocked, modules, local))
            assertFalse(surface.readsExams(blocked, modules))
            assertFalse(surface.opensExams(blocked, modules))
            assertNull(surface.link(blocked, page))
        }
        assertEquals(0, reads)
        assertTrue(surface.readsExams(shown, modules))
        assertTrue(surface.opensExams(shown, modules))
        assertSame(surface.pages.getValue(page.id), surface.link(shown, page))
        surface.courseText(shown, modules, local)
        assertEquals(1, reads)
        current = false
        assertNull(surface.link(shown, page))
        assertFalse(surface.readsExams(shown, modules))
        assertFalse(surface.opensExams(shown, modules))
        assertNull(surface.courseText(shown, modules, local))
        assertEquals(1, reads)
    }

    @Test fun assignmentRefreshChecksTheConfiguredRowCurrentGrantAndStudyActivation() {
        val settings = PluginSettings(1, listOf(SettingField("show", SettingKind.Toggle, "显示", "off")))
        val root = PluginNode.IfSetting("show", "on", listOf(PluginNode.NextAssignment))
        val card = PluginCard("demo.tasks/focus", "作业", root, settings)
        val grants = setOf(PluginCodec.ASSIGNMENTS_READ)
        val pkg = PluginPackage("demo.tasks", "作业", "1.0.0", "demo", grants, listOf(card), "digest", 5, 5)
        val plugin = InstalledPlugin(pkg, true, grants, false)
        var current = true
        var modules = ModuleSnapshot()
        val surface = PluginSurface(PluginState(listOf(plugin)), { modules }) { current }
        val hidden = surface.cards.getValue(card.id)
        val on = SavedCardPreferences(plugin.settingsOrigin, settings.save(mapOf("show" to "on")))
        val shown = hidden.configured(on)
        val stale = hidden.configured(on.copy(choices = on.choices.copy(version = 2)))
        val detached = CardBinding(plugin, card).configured(on)
        val builtins = listOf(OverviewItem.Clock)
        val both = builtins + OverviewItem.Homework
        val blocked = listOf(hidden, stale, detached)
        assertTrue(blocked.none { surface.readsAssignments(it, modules) })
        assertEquals(builtins, surface.refreshSources(builtins, blocked, modules))
        assertEquals(both, surface.refreshSources(builtins, blocked + shown + shown, modules))
        assertEquals(both, surface.refreshSources(both, listOf(shown), modules))
        assertFalse(surface.readsCourse(shown, modules))
        assertFalse(surface.readsExams(shown, modules))
        val previous = modules
        modules = modules.changed(Builtin.Study, false)
        assertFalse(surface.readsAssignments(shown, previous))
        assertFalse(surface.readsAssignments(shown, modules))
        modules = modules.changed(Builtin.Study, true)
        assertFalse(surface.readsAssignments(shown, previous))
        assertTrue(surface.readsAssignments(shown, modules))
        current = false
        assertFalse(surface.readsAssignments(shown, modules))
        assertEquals(builtins, surface.refreshSources(builtins, listOf(shown), modules))
        val revoked = PluginSurface(PluginState(listOf(plugin.copy(grants = emptySet()))), { modules }) { true }
        assertTrue(revoked.cards.isEmpty())
        assertFalse(revoked.readsAssignments(shown, modules))
    }

    @Test fun examGrantIsBoundToTheCurrentCatalogAndAcademicActivation() {
        var modules = ModuleSnapshot()
        val previous = modules
        val plugin = withPage()
        val surface = PluginSurface(PluginState(listOf(plugin)), { modules }) { true }
        val card = surface.cards.getValue("demo.course/exams")
        assertTrue(surface.readsExams(card, previous))
        assertFalse(surface.readsExams(CardBinding(card.install, card.card), previous))
        modules = modules.changed(Builtin.Academic, false)
        assertFalse(surface.readsExams(card, previous))
        assertFalse(surface.readsExams(card, modules))
        modules = modules.changed(Builtin.Academic, true)
        assertFalse(surface.readsExams(card, previous))
        assertTrue(surface.readsExams(card, modules))
    }

    @Test fun courseCardDependsOnlyOnScheduleDataAndRejectsStaleAndDisabledReads() = runBlocking {
        val plugin = coursePlugin()
        val state = PluginState(plugins = listOf(plugin))
        var modules = ModuleSnapshot(setOf(Builtin.Academic.id, Builtin.ScheduleView.id))
        val original = modules
        var calls = 0
        var current = true
        var duringRead: () -> Unit = {}
        val surface = PluginSurface(state, { modules }, {
            calls++
            duringRead()
            course
        }) { current }
        val binding = surface.cards.getValue("demo.course/data")
        assertFalse(surface.readsExams(binding, modules))
        assertNull(surface.courseText(surface.cards.getValue("demo.course/static"), modules, local))
        assertEquals(0, calls)
        assertEquals("课程 名称 · 1月2日 10:00", surface.courseText(binding, modules, local))
        duringRead = { current = false }
        assertNull(surface.courseText(binding, modules, local)) // account or grant changed mid-read
        assertNull(surface.courseText(binding, modules, local))
        assertEquals(2, calls)
        current = true
        duringRead = { modules = modules.changed(Builtin.ScheduleData, false).changed(Builtin.ScheduleData, true) }
        assertNull(surface.courseText(binding, original, local)) // same module re-enabled with a new activation
        assertNull(surface.courseText(binding, original, local))
        modules = modules.changed(Builtin.ScheduleData, false)
        assertNull(surface.courseText(binding, modules, local))
        assertEquals(3, calls)
        assertTrue(PluginSurface(state.copy(paused = true)).cards.isEmpty())
        assertTrue(PluginSurface(state.copy(plugins = listOf(plugin.copy(grants = emptySet())))).cards.isEmpty())
    }

    @Test fun grantsCannotExposeMissingSchoolServicesButOtherPluginCardsRemainAvailable() {
        val base = withPage()
        val button = PluginCard("demo.course/detail", "详情", PluginNode.Items(listOf(PluginNode.Button("考试"))))
        val plugin = base.copy(pkg = base.pkg.copy(cards = base.pkg.cards + button))
        val modules = ModuleSnapshot(
            services = SchoolServices(SchoolId("harbor"), setOf(SchoolService.Notices, SchoolService.Schedule)),
        )
        val surface = PluginSurface(PluginState(listOf(plugin)), { modules }) { true }
        assertTrue(surface.readsCourse(surface.cards.getValue("demo.course/data"), modules))
        assertFalse(surface.readsExams(surface.cards.getValue("demo.course/exams"), modules))
        assertFalse(surface.opensExams(surface.cards.getValue(button.id), modules))
        assertTrue(surface.refreshSources(emptyList(), surface.cards.values, modules).isEmpty())
    }
}
