package com.sh1roko.sdjupocket.features.seats

import com.sh1roko.sdjupocket.contracts.seats.SeatService
import com.sh1roko.sdjupocket.contracts.seats.SeatSource
import com.sh1roko.sdjupocket.data.remote.seat.*
import com.sh1roko.sdjupocket.platform.api.*
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object SeatCapabilities {
    const val MODULE_ID = "official.seats"
    private val version = Version(1, 0, 0)
    val source = Offer(Key("campus.seats.source", SeatSource::class), version)
    val reader = Offer(Key("campus.seats.read", SeatService::class), version)
    val sourceNeed = Need(source.key, VersionRange(version, Version(2, 0, 0)))
}

class SeatModule : PocketModule {
    override val descriptor = with(SeatCapabilities) {
        Descriptor(
            id = MODULE_ID,
            version = reader.version,
            scope = Scope.ACCOUNT,
            provides = listOf(reader),
            requires = listOf(sourceNeed),
        )
    }

    override fun create(inputs: Inputs): ModuleSession {
        val service = SeatQueries(inputs.required(SeatCapabilities.sourceNeed))
        return object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(SeatCapabilities.reader, service)
            override suspend fun stop() = Unit
        }
    }
}

/** Each query gets a fresh availability snapshot. Results can change even during the same day. */
internal class SeatQueries(
    private val source: SeatSource,
    private val today: () -> LocalDate = { LocalDate.now(ZoneId.of("Asia/Shanghai")) },
) : SeatService {
    override suspend fun load(query: SeatQuery): SeatPage = withContext(Dispatchers.IO) {
        require(query.page > 0)
        when (query.tab) {
            SeatTab.Current -> source.current()
            SeatTab.History, SeatTab.Breaches -> source.records(query)
            SeatTab.Book -> booking(query)
        }
    }

    private suspend fun booking(query: SeatQuery): SeatPage {
        val requested = query.day ?: today()
        val days = source.days(query.room, requested)
        val day = requested.takeIf { it in days } ?: days.firstOrNull()
            ?: throw SeatError("暂时没有开放预约的日期")
        if (!query.room) return source.areas(day).copy(days = days, day = day)

        val sites = source.buildings(day)
        val site = sites.find { it.first == query.building } ?: sites.firstOrNull()
        return source.rooms(day, site?.first, query.page).copy(
            days = days, day = day, buildings = sites, building = site?.first.orEmpty(),
        )
    }

    override suspend fun availability(selection: Selection, period: Period?): Availability = withContext(Dispatchers.IO) {
        if (selection.room) return@withContext source.roomDetails(selection)
        val periods = source.periods(selection)
        val time = period?.takeIf { it in periods } ?: periods.firstOrNull() ?: return@withContext Availability()
        Availability(periods, source.spots(selection, time), selectedPeriod = time)
    }
}
