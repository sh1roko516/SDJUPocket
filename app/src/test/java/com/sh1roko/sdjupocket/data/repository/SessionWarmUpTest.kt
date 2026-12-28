package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.session.SessionManager.Scope
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionWarmUpTest {
    private fun ModuleSnapshot.targets(now: ModuleSnapshot = this) =
        Scope.entries.filter { needsWarmUp(it, now) }.toSet()

    @Test fun followsScheduleDataAndEitherEpayConsumerIndependently() {
        val all = ModuleSnapshot()
        val noTable = all.changed(Builtin.ScheduleView, false)
        assertEquals(setOf(Scope.JWGL, Scope.EPAY), noTable.targets())
        assertEquals(setOf(Scope.JWGL, Scope.EPAY), noTable.changed(Builtin.Academic, false).targets())

        val noData = all.changed(Builtin.ScheduleData, false)
        assertEquals(setOf(Scope.EPAY), noData.targets())
        assertEquals(setOf(Scope.EPAY), noData.changed(Builtin.Card, false).targets())
        assertEquals(setOf(Scope.EPAY), noData.changed(Builtin.Electricity, false).targets())

        val neither = all.changed(Builtin.Card, false).changed(Builtin.Electricity, false)
        assertEquals(setOf(Scope.JWGL), neither.targets())
        assertEquals(emptySet<Scope>(), neither.changed(Builtin.ScheduleData, false).targets())
    }

    @Test fun queuedWarmUpRequiresAtLeastOneOriginalConsumerToRemainActive() {
        val login = ModuleSnapshot()
        val changed = login.changed(Builtin.ScheduleData, false).changed(Builtin.ScheduleData, true)
            .changed(Builtin.Card, false).changed(Builtin.Clock, false)
        assertEquals(setOf(Scope.EPAY), login.targets(changed))
        val newCard = changed.changed(Builtin.Electricity, false).changed(Builtin.Card, true)
        assertEquals(emptySet<Scope>(), login.targets(newCard))
        assertEquals(setOf(Scope.JWGL, Scope.EPAY), newCard.targets())
    }
}
