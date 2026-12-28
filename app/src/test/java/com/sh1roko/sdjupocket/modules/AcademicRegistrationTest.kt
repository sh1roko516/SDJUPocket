package com.sh1roko.sdjupocket.modules

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import org.junit.Assert.*
import org.junit.Test

/** Literal IDs and v1 flags, independent of the current declarations and encoder. */
class AcademicRegistrationTest {
    private val source = """{
        "schema":1, "name":"教务", "tabs":["host.home","host.more"], "start":"host.home",
        "cards":[
            {"instance":"00000000-0000-4000-8000-000000000001","type":"official.academic/exams","visible":true,"configVersion":1,"config":{}},
            {"instance":"00000000-0000-4000-8000-000000000002","type":"official.academic/exams","visible":true,"configVersion":1,"config":{"options":"examSeat,moreExams"}},
            {"instance":"00000000-0000-4000-8000-000000000003","type":"official.academic/progress","visible":true,"configVersion":1,"config":{"options":"noProgress,planPercent"}},
            {"instance":"00000000-0000-4000-8000-000000000004","type":"official.academic/progress","visible":false,"configVersion":1,"config":{}}
        ],
        "actions":["official.academic/open-results","official.academic/open-plan"]
    }"""

    @Test fun schoolRowsActionsAndLegacyDestinationsStayAligned() {
        val initial = ModuleSnapshot()
        val module = Builtin.Academic
        assertEquals("official.academic", module.id)
        assertEquals("campus.academic.read", module.services.single().id)
        assertEquals("教务考试、成绩与培养方案", module.services.single().title)
        val destinations = listOf(Destination.ExamsAndGrades, Destination.TrainingPlan)
        val rows = initial.more.getValue("学校事务").take(2)
        assertEquals(destinations, rows.map { it.destination })
        assertEquals(listOf("考试与成绩", "培养方案"), rows.map { it.title })
        assertEquals(listOf("教务考试安排与已公布成绩", "学分进度与课程完成情况"), rows.map { it.subtitle })
        val paused = initial.changed(module, false)
        val restored = paused.changed(module, true)
        for ((index, key) in listOf("results", "plan").withIndex()) {
            val destination = destinations[index]
            val page = "official.academic/$key"
            val action = "official.academic/open-$key"
            assertEquals("official.academic/entry.$key", rows[index].id)
            assertSame(module, initial.owner(destination))
            for (snapshot in listOf(initial, restored)) {
                assertEquals(destination, snapshot.resolveDestination(page))
                assertEquals(destination, snapshot.resolveDestination(destination.name))
                assertEquals(destination, snapshot.resolveAction(action))
                assertEquals(destination, snapshot.resolveAction(destination.name))
                assertNull(snapshot.resolveAction(page))
                assertNull(snapshot.resolveDestination(action))
                assertNotNull(snapshot.detail(destination))
            }
            assertNull(paused.resolveAction(action))
            assertNull(paused.resolveDestination(page))
            assertNull(paused.detail(destination))
        }
        assertEquals(initial.more, restored.more)
    }

    @Test fun summariesExposeOnlyTheirRegisteredDestinationAndTimeDependency() {
        val active = ModuleSnapshot()
        val off = active.changed(Builtin.Academic, false)
        val restored = off.changed(Builtin.Academic, true)
        val cards = mapOf(
            OverviewItem.Exams to Destination.ExamsAndGrades,
            OverviewItem.Plan to Destination.TrainingPlan,
        )
        for ((item, page) in cards) {
            val registration = requireNotNull(active.summary(item))
            assertEquals(page, registration.destination)
            assertNotNull(registration.manual)
            assertEquals(item == OverviewItem.Exams, registration.usesClock)
            assertNull(off.summary(item))
            assertSame(registration, restored.summary(item))
        }
        assertNotSame(active.summary(OverviewItem.Exams)?.manual, active.summary(OverviewItem.Plan)?.manual)
        val clock = requireNotNull(active.summary(OverviewItem.Clock))
        assertTrue(clock.usesClock)
        assertNull(clock.manual)
        assertNull(clock.destination)
    }

    @Test fun repeatedInstancesKeepTheirOwnDisplayOptionsAcrossPauseBackupAndRestart() {
        val workspace = WorkspaceCodec.importTemplate(source)
        val state = WorkspaceState(workspace.id, listOf(workspace))
        val paused = ModuleStore.decode("v1\nofficial.academic\nend")
        assertTrue(workspace.cards.none { it.available(paused, emptySet()) })
        assertEquals(listOf("official.academic/exams", "official.academic/progress") + workspace.actions, workspace.missing(paused))
        val decoded = WorkspaceCodec.decode(WorkspaceCodec.encode(state))
        assertEquals(state, decoded)
        val restored = paused.changed(Builtin.Academic, true)
        val template = WorkspaceCodec.importTemplate(WorkspaceCodec.exportTemplate(decoded.active))
        for (result in listOf(decoded.active, template)) {
            assertTrue(result.missing(restored).isEmpty())
            assertEquals(4, result.cards.distinctBy { it.instance }.size)
            assertEquals(listOf(true, true, true, false), result.cards.map { it.visible })
            assertEquals(listOf(OverviewItem.Exams, OverviewItem.Exams, OverviewItem.Plan, OverviewItem.Plan),
                result.cards.map { restored.resolveCard(it.type) })
            val (one, three, percent, bar) = result.cards.map { it.options }
            assertFalse(one[OverviewOption.MoreExams])
            assertTrue(three[OverviewOption.MoreExams] && three[OverviewOption.ExamSeat])
            assertFalse(percent[OverviewOption.Progress])
            assertTrue(percent[OverviewOption.Percent])
            assertTrue(bar[OverviewOption.Progress] && !bar[OverviewOption.Percent])
            assertEquals(workspace.actions, result.actions)
        }
    }
}
