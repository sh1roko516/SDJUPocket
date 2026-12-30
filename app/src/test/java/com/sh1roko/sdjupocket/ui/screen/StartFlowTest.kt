package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.workspace.StarterLayout
import org.junit.Assert.*
import org.junit.Test

class StartFlowTest {
    private val input = StarterLayout(setOf(OverviewItem.Clock), firstUseTabs.take(1).toSet())

    @Test fun onlyFreshSignInFromCustomCanSeedTabs() {
        for (route in StartRoute.entries) {
            assertNull(route.afterLogin(3L, false, input, null).layout)
            val next = route.afterLogin(4L, true, input, null)
            assertEquals(4L, next.generation)
            if (route == StartRoute.CustomLogin) assertEquals(input, next.layout)
            else assertNull(next.layout)
        }
        assertEquals(3, firstUseTabs.size)
        assertEquals(3, input.create().active.tabs.size)
    }

    @Test fun onlyExplicitRestoreOrAllowlistedLocalServiceCanBecomeTheLandingPage() {
        for (route in listOf(StartRoute.LocalRestore, StartRoute.RestoreLogin)) {
            assertEquals(Destination.Backup, route.afterLogin(2, false, input, null).destination)
        }
        val allowed = setOf(Destination.Card, Destination.ExamsAndGrades, Destination.Electricity)
        for (page in Destination.entries) {
            val target = StartRoute.LocalLogin.afterLogin(2, true, input, page)
            assertEquals(page.takeIf { it in allowed }, target.destination)
            assertNull(StartRoute.Login.afterLogin(2, true, input, page).destination)
        }
    }

    @Test fun localLayoutRetainsClockAndHiddenItemsAndRepairsUnknownItems() {
        val layout = LocalLayout(
            LocalBlock.entries.reversed(), setOf(LocalBlock.Schedule),
            OverviewOptions().set(OverviewOption.Seconds, true),
        )
        assertEquals(layout, LocalLayout.decode(layout.encode()))
        assertEquals(LocalLayout(), LocalLayout.decode(""))
        val repaired = LocalLayout.decode("Schedule,other,Schedule")
        assertEquals(LocalBlock.Schedule, repaired.order.first())
        assertEquals(LocalBlock.entries.size, repaired.order.distinct().size)
    }
}
