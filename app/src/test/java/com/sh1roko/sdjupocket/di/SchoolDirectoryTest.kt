package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolService
import com.sh1roko.sdjupocket.school.SchoolServices
import com.sh1roko.sdjupocket.ui.screen.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SchoolDirectoryTest {
    private val limited = SchoolServices(SchoolId("harbor"), emptySet())
    private val sdju = SchoolServices(SchoolId.Sdju, setOf(
        SchoolService.CampusCard, SchoolService.Payment, SchoolService.Electricity,
        SchoolService.Seats, SchoolService.Map, SchoolService.Portal,
    ))

    private fun family(grants: SchoolServices) = SchoolAdapters(grants, calendar = SchoolCalendar.Legacy)

    @Test fun invalidSchoolGrantsAndIncompleteRegistrationsAreRejected() {
        for (service in SchoolService.entries - setOf(SchoolService.Schedule, SchoolService.Notices, SchoolService.Academic)) {
            assertThrows(IllegalArgumentException::class.java) { SchoolServices(limited.school, setOf(service)) }
        }
        for (service in listOf(SchoolService.Payment, SchoolService.MapLocation, SchoolService.SeatBooking)) {
            assertThrows(IllegalArgumentException::class.java) { SchoolServices(SchoolId.Sdju, setOf(service)) }
        }
        for (service in listOf(SchoolService.Schedule, SchoolService.Notices, SchoolService.Academic)) {
            assertThrows(IllegalArgumentException::class.java) { family(SchoolServices(limited.school, setOf(service))) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            SchoolAdapters(limited, calendar = SchoolCalendar.Legacy, academic = AcademicAdapter())
        }
        val local = family(limited)
        assertThrows(CancellationException::class.java) { local.notices }
        assertFalse(local.schedule.format.acceptsBackup(null, "{}"))
        assertThrows(CancellationException::class.java) { local.schedule.open(1) {} }
    }

    @Test fun capabilitySubsetBlocksActionsAndRoutesWithoutHidingReadOnlyViews() {
        val snapshot = ModuleSnapshot(services = sdju)
        assertTrue(snapshot.allows(Destination.Seats))
        assertTrue(snapshot.allows(Destination.CampusMap))
        assertTrue(snapshot.services.weChat)
        assertTrue(snapshot.services.portal)
        assertFalse(snapshot.supported(Builtin.SeatBooking))
        assertFalse(snapshot.supported(Builtin.MapLocation))
        val cardOnly = ModuleSnapshot(services = SchoolServices(SchoolId.Sdju, setOf(SchoolService.CampusCard)))
        assertTrue(cardOnly.allows(Destination.Card))
        assertFalse(cardOnly.services.weChat)
        assertFalse(cardOnly.allowsTab("Payment"))
        assertFalse(cardOnly.allows(Destination.DadaStyle))
        assertTrue(cardOnly.more.values.flatten().none { it.destination == Destination.Seats })
        assertTrue(cardOnly.actions.none { it.owner == Builtin.SeatsView })
        assertTrue(cardOnly.cards.none { it.owner == Builtin.Academic })
        assertTrue(cardOnly.tabs.none { it.owner == Builtin.ScheduleView })
        assertTrue(cardOnly.allowsTab("Study"))
    }

    @Test fun availabilityNeverBecomesAPersistedUserChoice() = runBlocking<Unit> {
        val preferences = setOf(Builtin.Payment.id, "unknown.future")
        val writes = mutableListOf<Set<String>>()
        val modules = ModuleStore(ModuleSnapshot(preferences, services = sdju), { writes.add(it) })
        val schools = SchoolDirectory(modules, family(sdju), family(limited))
        val initial = schools.state.value
        val proof = checkNotNull(modules.admission(Builtin.Electricity))
        val stopped = mutableListOf<Builtin>()
        modules.watch(Builtin.Card) { stopped += Builtin.Card }
        modules.watch(Builtin.Station) { stopped += Builtin.Station }
        assertTrue(schools.select(initial, limited.school))
        assertTrue(writes.isEmpty())
        val current = modules.current
        assertFalse(modules.setEnabled(Builtin.CardView, true, current))
        assertFalse(modules.setEnabled(Builtin.Card, false, current))
        assertSame(current, modules.state.value)
        assertEquals(listOf(Builtin.Card), stopped)
        assertTrue(modules.setEnabled(Builtin.Clock, false, current))
        assertEquals(preferences + Builtin.Clock.id, writes.single())
        assertTrue(schools.select(schools.state.value, SchoolId.Sdju))
        assertFalse(schools.select(initial, limited.school))
        assertTrue(modules.current.enabled(Builtin.Electricity))
        assertFalse(modules.current.enabled(Builtin.Payment))
        assertFalse(modules.current.enabled(Builtin.Clock))
        assertEquals(1, writes.size)
        assertThrows(CancellationException::class.java) { proof.commit { fail() } }
    }

    @Test fun onlyOneSchoolSelectionCanWinAndSharedServicesRetire() = runBlocking<Unit> {
        val profiles = listOf("alpha", "beta", "gamma").map {
            SchoolServices(SchoolId(it), setOf(SchoolService.Academic))
        }
        val modules = ModuleStore(ModuleSnapshot(services = profiles.first()), { fail() })
        fun local(s: SchoolServices) = SchoolAdapters(s, academic = AcademicAdapter(), calendar = SchoolCalendar.Legacy)
        val directory = SchoolDirectory(modules, local(profiles[0]), local(profiles[1]), local(profiles[2]))
        val original = directory.state.value
        var retired = 0
        modules.watch(Builtin.Academic) { retired++ }
        val grant = checkNotNull(modules.admission(Builtin.Academic))
        val results = profiles.drop(1).map { async { directory.select(original, it.school) } }.awaitAll()
        assertEquals(1, results.count { it })
        assertEquals(1, retired)
        assertSame(directory.state.value.source.adapter.services, modules.state.value.services)
        assertTrue(modules.current.enabled(Builtin.Academic))
        assertThrows(CancellationException::class.java) { grant.commit { fail() } }
    }
}
