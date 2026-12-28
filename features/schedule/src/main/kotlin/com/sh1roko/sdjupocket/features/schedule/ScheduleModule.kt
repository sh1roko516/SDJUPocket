package com.sh1roko.sdjupocket.features.schedule

import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleProjection
import com.sh1roko.sdjupocket.data.model.ScheduleRefresh
import com.sh1roko.sdjupocket.data.model.ScheduleService
import com.sh1roko.sdjupocket.data.model.ScheduleSource
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.platform.api.*
import java.time.LocalDate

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
    }
}

/** Calendars can start in late August or January. Only consult a neighbour when needed. */
fun adjacentTerm(date: LocalDate): AcademicTerm? = when (date.monthValue) {
    1 -> AcademicTerm(date.year - 1, 2)
    2 -> AcademicTerm(date.year - 1, 1)
    8 -> AcademicTerm(date.year, 1)
    9 -> AcademicTerm(date.year - 1, 2)
    else -> null
}

suspend fun readScheduleWindow(source: ScheduleSource, date: LocalDate, includeTomorrow: Boolean): ScheduleWindow {
    val days = if (includeTomorrow) listOf(date, date.plusDays(1)) else listOf(date)
    val terms = days.mapTo(linkedSetOf()) { AcademicTerm.current(it) }
    val loaded = mutableMapOf<AcademicTerm, ScheduleLoadResult>()
    for (term in terms) source.cached(term, readOnly = true)?.let { loaded[term] = it }
    for (day in days) {
        val adjacent = adjacentTerm(day) ?: continue
        val index = loaded[AcademicTerm.current(day)]?.schedule
        if (index != null && index.semester.weekOf(day) in 1..index.totalWeeks) continue
        if (terms.add(adjacent)) source.cached(adjacent, readOnly = true)?.let { loaded[adjacent] = it }
    }
    val rows = if (loaded.values.any { it.origin == ScheduleOrigin.SCHOOL }) source.rules() else emptyList()
    return ScheduleWindow(loaded.mapValues { ScheduleProjection(it.value, rows) })
}
