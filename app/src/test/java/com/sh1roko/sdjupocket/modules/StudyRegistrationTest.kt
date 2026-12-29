package com.sh1roko.sdjupocket.modules

import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.ui.screen.Destination
import org.junit.Assert.*
import org.junit.Test

class StudyRegistrationTest {
    private val start = ModuleSnapshot()
    private val item = OverviewItem.Homework

    @Test fun oldWorkspaceAndReminderIdsStayWithTheOriginalReader() {
        assertEquals("official.study/home", start.tabId("Study"))
        assertEquals("Study", start.resolveTab("official.study/home"))
        assertEquals(Builtin.StudyView, start.tabOwner("Study"))
        assertNotNull(start.tabContent("Study"))
        assertEquals("official.study/homework", start.cardId(item))
        assertEquals("official.study/home", start.summary(item)?.tab)
        assertEquals("official.study", ReminderKind.HOMEWORK.source)
        assertEquals("homework.due", ReminderKind.HOMEWORK.topic)
        assertEquals("campus.study.read", Builtin.Study.services.single().id)
    }

    @Test fun disablingThePageDoesNotRetireTheReaderOrRestoreAnExplicitlyHiddenTab() {
        val cardsOnly = start.changed(Builtin.StudyView, false)
        assertSame(start.activation(Builtin.Study), cardsOnly.activation(Builtin.Study))
        assertNull(cardsOnly.tabContent("Study"))
        assertNull(cardsOnly.resolveTab(checkNotNull(cardsOnly.summary(item)?.tab)))
        assertNotNull(cardsOnly.summary(item)?.manual)
        val restored = cardsOnly.changed(Builtin.Study, false).changed(Builtin.Study, true)
        assertFalse(restored.allowsTab("Study"))
        assertTrue(restored.allows(item))
    }

    @Test fun oldDisabledReaderBlocksTheNewPageButNotSignIn() {
        val disabled = ModuleSnapshot(setOf("official.study"))
        assertFalse(disabled.allowsTab("Study"))
        assertNull(disabled.resolveCard("official.study/homework"))
        assertNull(disabled.summary(item))
        assertTrue(disabled.allows(Destination.StudyAccount))
        assertEquals(listOf(Builtin.Study), disabled.blockers(Builtin.StudyView))
        assertEquals(start.tabs, disabled.changed(Builtin.StudyView, true).tabs)
    }
}
