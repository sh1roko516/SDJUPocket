package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleProjection
import com.sh1roko.sdjupocket.data.model.ScheduleRefresh
import com.sh1roko.sdjupocket.data.model.ScheduleService
import com.sh1roko.sdjupocket.data.model.ScheduleSource
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.platform.api.*
import java.time.LocalDate
import java.util.concurrent.CancellationException

object ScheduleCapabilities {
    const val MODULE_ID = "official.schedule"
    private val version = Version(1, 0, 0)
    private val supported = VersionRange(version, Version(2, 0, 0))

    val source = Offer(Key("campus.schedule.source", ScheduleSource::class), version)
    val refresh = Offer(Key("campus.schedule.refresh", ScheduleRefresh::class), version)
    val reader = Offer(Key("campus.schedule.read", ScheduleService::class), version)
    val sourceNeed = Need(source.key, supported)
    val refreshNeed = Need(refresh.key, supported)
}

/** Starting an account only binds a reader. Offline hosts can omit the refresh provider entirely. */
class ScheduleModule : PocketModule {
    override val descriptor = with(ScheduleCapabilities) {
        Descriptor(
            id = MODULE_ID,
            version = reader.version,
            scope = Scope.ACCOUNT,
            provides = listOf(reader),
            requires = listOf(sourceNeed),
            optional = listOf(refreshNeed),
        )
    }

    override fun create(inputs: Inputs): ModuleSession {
        val reader = with(ScheduleCapabilities) {
            Reader(inputs.required(sourceNeed), inputs.optional(refreshNeed))
        }
        return object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(ScheduleCapabilities.reader, reader)
            override suspend fun stop() = Unit
        }
    }

    private class Reader(
        private val source: ScheduleSource,
        private val remote: ScheduleRefresh?,
    ) : ScheduleService {
        override suspend fun loadCached(term: AcademicTerm) = source.cached(term, readOnly = false)
        override suspend fun refresh(term: AcademicTerm) =
            remote?.refresh(term) ?: loadCached(term) ?: error("该学期暂无离线课表")
        override suspend fun cachedTermKeys() = source.cachedTermKeys()
        override suspend fun rules() = source.rules()
        override suspend fun localWindow(date: LocalDate, includeTomorrow: Boolean) =
            readScheduleWindow(source, date, includeTomorrow)
        override suspend fun localWeek(date: LocalDate, includeTomorrow: Boolean) =
            readScheduleWeek(source, date, includeTomorrow)
    }
}

/** Compatibility entry point for the original two-term calendar. */
fun adjacentTerm(date: LocalDate): AcademicTerm? = SchoolCalendar.Legacy.adjacent(date).firstOrNull()

suspend fun readScheduleWindow(source: ScheduleSource, date: LocalDate, includeTomorrow: Boolean): ScheduleWindow =
    readDays(source, if (includeTomorrow) listOf(date, date.plusDays(1)) else listOf(date))

internal suspend fun readScheduleWeek(source: ScheduleSource, date: LocalDate, includeTomorrow: Boolean): ScheduleWindow {
    val monday = date.minusDays(date.dayOfWeek.value - 1L)
    val count = if (includeTomorrow && date.dayOfWeek.value == 7) 8 else 7
    return readDays(source, List(count) { monday.plusDays(it.toLong()) })
}

private suspend fun readDays(source: ScheduleSource, days: List<LocalDate>): ScheduleWindow {
    val calendar = source.schoolCalendar
    val terms = days.mapTo(linkedSetOf()) { calendar.current(it) }
    val loaded = mutableMapOf<AcademicTerm, ScheduleLoadResult>()
    for (term in terms) source.cached(term, readOnly = true)?.let { loaded[term] = it }
    for (day in days) {
        if (loaded[calendar.current(day)]?.coversBeforeRules(day) == true) continue
        for (adjacent in calendar.adjacent(day)) {
            if (terms.add(adjacent)) source.cached(adjacent, readOnly = true)?.let { loaded[adjacent] = it }
            if (loaded[adjacent]?.coversBeforeRules(day) == true) break
        }
    }
    val school = loaded.filterValues { it.hasSchoolData }.keys
    val rows = try {
        if (school.isEmpty()) emptyList() else source.rules()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        val blocked = school.filterTo(mutableSetOf()) { loaded.getValue(it).composition == null }
        if (blocked.size == loaded.size) throw error
        // Preserve local layers. A school-only term stays unavailable and can only participate in date lookup.
        val safe = loaded.mapValues { (term, result) ->
            ScheduleProjection(result, if (term in blocked) emptyList() else null)
        }
        return ScheduleWindow(safe, unavailable = blocked, schoolCalendar = calendar)
    }
    return ScheduleWindow(loaded.mapValues { ScheduleProjection(it.value, rows) }, schoolCalendar = calendar)
}
