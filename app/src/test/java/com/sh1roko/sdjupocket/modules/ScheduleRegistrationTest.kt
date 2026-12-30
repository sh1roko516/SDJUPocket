package com.sh1roko.sdjupocket.modules

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import org.junit.Assert.*
import org.junit.Test

/** Keep persisted IDs independent of the production declarations and the current encoder. */
class ScheduleRegistrationTest {
    private val data = Builtin.ScheduleData
    private val view = Builtin.ScheduleView
    private val week = "official.schedule.view/week"
    private val card = "official.schedule/day"
    private val shortcut = "official.schedule.view/open-calendar"

    private val template = """{
        "schema":1, "name":"课程", "tabs":["host.home","official.schedule.view/week","host.more"],
        "start":"official.schedule.view/week",
        "cards":[
            {"instance":"00000000-0000-4000-8000-000000000001","type":"official.schedule/day","visible":true,"configVersion":1,"config":{"options":"remaining"}},
            {"instance":"00000000-0000-4000-8000-000000000002","type":"official.schedule/day","visible":true,"configVersion":1,"config":{"offset":1,"options":"endTime,teacher,lessonNote"}},
            {"instance":"00000000-0000-4000-8000-000000000003","type":"official.schedule/day","visible":false,"configVersion":1,"config":{"offset":1,"options":"summaryOnly"}}
        ],
        "actions":["official.schedule.view/open-calendar"]
    }"""

    @Test fun theWeekPageConsumesTheReaderAndNeverOwnsItsData() {
        assertEquals("official.schedule", data.id)
        assertEquals("official.schedule.view", view.id)
        assertTrue(data.requires.isEmpty())
        assertEquals(listOf(data), view.requires)
        assertEquals("campus.schedule.read", data.services.single().id)
        assertEquals("课程数据与规则投影", data.services.single().title)
        assertEquals(card, data.cards.single().id)
        assertEquals("official.schedule/config.day", data.settings.single().id)
        assertEquals(listOf("下一节课", "今日课表", "本周课表"), data.widgets)
        assertTrue(data.pages.isEmpty() && data.actions.isEmpty())
        assertTrue(view.cards.isEmpty() && view.services.isEmpty() && view.widgets.isEmpty())
        assertEquals(
            listOf(week, "official.schedule.view/calendar", "official.schedule.view/rules", "official.schedule.view/sources"),
            view.pages.map { it.id },
        )
        assertEquals(listOf(shortcut, "official.schedule.view/open-sources"), view.actions.map { it.id })
    }

    @Test fun allFourSavedChoicesAndLegacyNamesRespectTheEffectiveDependency() {
        val workspace = WorkspaceCodec.importTemplate(template)
        for (withData in listOf(false, true)) for (withView in listOf(false, true)) {
            val disabled = buildSet {
                if (!withData) add("official.schedule")
                if (!withView) add("official.schedule.view")
            }
            val state = ModuleStore.decode(ModuleStore.encode(disabled))
            val showView = withData && withView
            assertEquals(disabled, state.disabled)
            assertEquals(withData, state.enabled(data))
            assertEquals(showView, state.enabled(view))
            assertEquals(withData, state.allows(OverviewItem.Schedule))
            for (id in listOf(card, "schedule")) {
                assertEquals(OverviewItem.Schedule.takeIf { withData }, state.resolveCard(id))
            }
            val summary = state.summary(OverviewItem.Schedule)
            assertEquals(withData, summary?.manual != null)
            assertEquals(withData, summary?.usesClock == true)
            assertNull(summary?.destination)
            assertEquals(showView, state.tabContent("Schedule") != null)
            assertEquals("Schedule".takeIf { showView }, state.resolveTab(week))
            assertEquals(showView, state.allowsTab("Schedule"))
            val pages = mapOf(
                "calendar" to Destination.ScheduleCalendar, "rules" to Destination.ScheduleRules,
                "sources" to Destination.ScheduleSources,
            )
            for ((key, page) in pages) {
                assertSame(view, state.owner(page))
                assertEquals(page.takeIf { showView }, state.resolveDestination("official.schedule.view/$key"))
                assertEquals(page.takeIf { showView }, state.resolveDestination(page.name))
                assertNull(state.resolveAction("official.schedule.view/$key"))
            }
            for (id in listOf(shortcut, "ScheduleCalendar")) {
                assertEquals(Destination.ScheduleCalendar.takeIf { showView }, state.resolveAction(id))
            }
            for (id in listOf("official.schedule.view/open-sources", "ScheduleSources")) {
                assertEquals(Destination.ScheduleSources.takeIf { showView }, state.resolveAction(id))
            }
            assertNull(state.resolveAction("ScheduleRules"))
            assertEquals(if (showView) week else "host.home", workspace.safeStart(state))
            assertEquals(showView, week in workspace.availableTabs(state))
            assertEquals(!withData, card in workspace.missing(state))
            assertEquals(!showView, shortcut in workspace.missing(state))
        }
    }

    @Test fun onlyVisibleDatesAndTheWeekOptionAffectTheSubscription() {
        val cards = WorkspaceCodec.importTemplate(template).cards
        val today = cards.first()
        val tomorrow = cards[1]
        val duplicate = tomorrow.copy(options = today.options)
        val week = WorkspaceCard.create(OverviewItem.Clock)
        val noWeek = week.copy(options = OverviewOptions(setOf(OverviewOption.Week)))
        val enabled = ModuleSnapshot()
        assertNull(enabled.summarySource(noWeek))
        assertNull(enabled.changed(data, false).summarySource(week))
        assertEquals(OverviewItem.Schedule, enabled.changed(view, false).summarySource(week))
        assertEquals(setOf(OverviewItem.Schedule), listOf(week, today, tomorrow).mapNotNullTo(mutableSetOf(), enabled::summarySource))
        assertEquals(CourseDemand(setOf(0, 1), false), CourseDemand.from(cards))
        assertEquals(CourseDemand(setOf(0), false), CourseDemand.from(listOf(today, cards.last())))
        assertEquals(CourseDemand(setOf(1), true), CourseDemand.from(listOf(tomorrow, duplicate, week)))
        assertEquals(CourseDemand(emptySet(), true), CourseDemand.from(listOf(week)))
        assertNull(CourseDemand.from(listOf(noWeek, cards.last())))
        assertEquals(CourseDemand.from(cards), CourseDemand.from(cards.reversed() + duplicate + noWeek))
    }

    @Test fun restoringTheReaderDoesNotResetExplicitChoicesOrDuplicateCardSettings() {
        val work = WorkspaceCodec.importTemplate(template)
        val state = WorkspaceState(work.id, listOf(work))
        val first = ModuleSnapshot()
        val paused = first.changed(view, false)
        assertSame(first.activation(data), paused.activation(data))
        assertNotSame(first.activation(view), paused.activation(view))
        val restored = paused.changed(data, false).changed(data, true)
        assertNotSame(first.activation(data), restored.activation(data))
        assertFalse(restored.enabled(view))
        val decoded = WorkspaceCodec.decode(WorkspaceCodec.encode(state))
        assertEquals(state, decoded)
        for (result in listOf(decoded.active, WorkspaceCodec.importTemplate(WorkspaceCodec.exportTemplate(decoded.active)))) {
            assertEquals(listOf(week, shortcut), result.missing(restored))
            assertTrue(result.missing(restored.changed(view, true)).isEmpty())
            assertEquals(3, result.cards.distinctBy { it.instance }.size)
            assertEquals(listOf(0, 1, 1), result.cards.map { it.offset })
            assertEquals(listOf(true, true, false), result.cards.map { it.visible })
            val (today, tomorrow, hidden) = result.cards.map { it.options }
            assertTrue(today[OverviewOption.Remaining] && !today[OverviewOption.Teacher])
            assertTrue(tomorrow[OverviewOption.EndTime] && tomorrow[OverviewOption.Teacher] && tomorrow[OverviewOption.LessonNote])
            assertFalse(tomorrow[OverviewOption.Remaining] || hidden[OverviewOption.Courses])
            assertEquals(listOf(shortcut), result.actions)
        }
    }
}
