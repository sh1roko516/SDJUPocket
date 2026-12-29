package com.sh1roko.sdjupocket.modules

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.ui.screen.Destination
import org.junit.Assert.*
import org.junit.Test

class StationRegistrationTest {
    private val start = ModuleSnapshot()
    private val item = OverviewItem.Station

    @Test fun oldPageActionsAndCardIdentifiersContinueToResolve() {
        assertEquals(Destination.Station, start.resolveDestination("official.station/parcels"))
        assertEquals(Destination.Station, start.resolveAction("official.station/open"))
        assertEquals("official.station/summary", start.cardId(item))
        assertEquals(Builtin.StationView, start.owner(Destination.Station))
        assertNotNull(start.detail(Destination.Station))
        assertEquals("campus.station.read", Builtin.Station.services.single().id)
    }

    @Test fun dataAndPageSettingsSurviveRestoreIndependently() {
        val counts = start.changed(Builtin.StationView, false)
        assertNull(counts.resolveAction("official.station/open"))
        assertNull(counts.detail(Destination.Station))
        assertNotNull(counts.summary(item)?.manual)
        assertSame(start.activation(Builtin.Station), counts.activation(Builtin.Station))
        val restored = ModuleSnapshot(counts.changed(Builtin.Station, false).disabled)
        assertNull(restored.summary(item))
        assertNull(restored.resolveDestination("official.station/parcels"))
        assertTrue(restored.allows(Destination.Account))
        val resumed = restored.changed(Builtin.Station, true)
        assertTrue(resumed.allows(item))
        assertFalse(resumed.allows(Destination.Station))
        assertEquals(start.more, restored.changed(Builtin.StationView, true).more)
    }
}
