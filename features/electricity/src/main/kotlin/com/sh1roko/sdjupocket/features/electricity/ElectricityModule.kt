package com.sh1roko.sdjupocket.features.electricity

import com.sh1roko.sdjupocket.contracts.electricity.*
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import com.sh1roko.sdjupocket.data.repository.dailyElectricityUsage
import com.sh1roko.sdjupocket.data.repository.estimateElectricityDays
import com.sh1roko.sdjupocket.platform.api.*
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive

object ElectricityCapabilities {
    const val MODULE_ID = "official.electricity"
    private val version = Version(1, 0, 0)
    val reader = Offer(Key("campus.electricity.read", ElectricityService::class), version)
    val source = Offer(Key("campus.electricity.source", ElectricitySource::class), version)
    val local = Offer(Key("campus.electricity.local", ElectricityLocal::class), version)
    private val supported = VersionRange(version, Version(2, 0, 0))
    val sourceNeed = Need(source.key, supported)
    val localNeed = Need(local.key, supported)
}

class ElectricityModule : PocketModule {
    override val descriptor = with(ElectricityCapabilities) {
        Descriptor(
            id = MODULE_ID,
            version = reader.version,
            scope = Scope.ACCOUNT,
            provides = listOf(reader),
            requires = listOf(sourceNeed, localNeed),
        )
    }

    override fun create(inputs: Inputs): ModuleSession {
        val service = with(ElectricityCapabilities) {
            ElectricityReader(inputs.required(sourceNeed), inputs.required(localNeed))
        }
        return object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(ElectricityCapabilities.reader, service)
            override suspend fun stop() = Unit
        }
    }
}

private val onlineProviders = ProviderPlan(listOf(ElectricityOrigin.METER, ElectricityOrigin.FALLBACK))

internal class ElectricityReader(
    private val source: ElectricitySource,
    private val local: ElectricityLocal,
    private val date: () -> LocalDate = ElectricityHistory::today,
) : ElectricityService {
    override suspend fun latest(room: String, today: LocalDate): ElecReading? = withContext(Dispatchers.IO) {
        if (room.isBlank()) return@withContext null
        local.latest(room, today)?.takeIf {
            it.roomId == room && it.date <= today.toString() && it.balance?.isFinite() == true
        }
    }

    override suspend fun recent(room: String, today: LocalDate): List<ElecReading> = withContext(Dispatchers.IO) {
        if (room.isBlank()) return@withContext emptyList()
        val first = today.minusDays(1).toString()
        val last = today.toString()
        local.recent(room, today).filter { it.roomId == room && it.date in first..last }
    }

    override suspend fun load(room: String, forceRefresh: Boolean, localOnly: Boolean): ElectricityReport? {
        val query = source.open(room, localOnly) ?: return null
        var meterError: String? = null
        var fallbackError: String? = null
        val online = if (localOnly || room.isBlank()) null else onlineProviders.firstAvailable { id ->
            val update = when (id) {
                ElectricityOrigin.METER -> if (query.meterAvailable) query.updateMeter() else null
                ElectricityOrigin.FALLBACK -> {
                    // Consult the cache only if the meter did not commit a reading.
                    currentCoroutineContext().ensureActive()
                    val cached = latest(room, date()) != null
                    if (forceRefresh || query.preferLive || query.meterAvailable || !cached) {
                        query.updateFallback(cached)
                    } else null
                }
                ElectricityOrigin.LOCAL -> null
            }
            when (update) {
                null -> null
                ElectricityUpdate.Saved -> update
                is ElectricityUpdate.Failed -> {
                    if (id == ElectricityOrigin.METER) meterError = update.message else fallbackError = update.message
                    null
                }
            }
        }
        currentCoroutineContext().ensureActive()
        val today = date()
        val revision = query.revision
        val rows = if (room.isBlank()) emptyList() else query.readings(today)
        val through = today.toString()
        require(rows.all { it.roomId == room && it.date <= through }) { "房间或抄表日期不匹配" }
        val latest = rows.lastOrNull { it.balance?.isFinite() == true }
        val usage = dailyElectricityUsage(rows)
        return ElectricityReport(
            revision = revision,
            asOf = today,
            origin = online?.id ?: ElectricityOrigin.LOCAL,
            latest = latest,
            rows = rows,
            usageByDate = usage,
            yesterdayUsage = usage[today.minusDays(1).toString()],
            estimatedDays = latest?.balance?.let { estimateElectricityDays(it, usage, today) },
            meterError = meterError,
            fallbackError = fallbackError,
        )
    }
}
