package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.SchoolScheduleError
import com.sh1roko.sdjupocket.data.model.SchoolScheduleFormat
import com.sh1roko.sdjupocket.data.repository.ScheduleProviders
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.ScheduleAdapter
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolService
import com.sh1roko.sdjupocket.school.SchoolServices
import com.sh1roko.sdjupocket.school.SchoolSource
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.CancellationException

/** Availability comes from trusted registration, never a plugin manifest or a failed request. */
internal class SchoolAdapters(
    val services: SchoolServices,
    notices: NoticeAdapter? = null,
    schedule: ScheduleAdapter? = null,
    academic: AcademicAdapter? = null,
    val calendar: SchoolCalendar = requireNotNull(schedule).calendar,
    val scheduleProviders: ScheduleProviders = ScheduleProviders.Default,
) {
    init {
        require((SchoolService.Notices in services) == (notices != null))
        require((SchoolService.Schedule in services) == (schedule != null))
        require((SchoolService.Academic in services) == (academic != null))
        require(schedule == null || schedule.calendar === calendar)
    }

    private val directory = notices
    val notices get() = directory ?: throw CancellationException("当前学校未提供资讯")
    // Backups retain the school's identity and calendar even when there is no timetable provider.
    // Never substitute the SDJU decoder or contact its login service.
    val schedule = schedule ?: ScheduleAdapter(UnavailableTimetable, calendar) { _, _ ->
        throw CancellationException("当前学校未提供课表")
    }
    val academic = academic ?: AcademicAdapter()

    private object UnavailableTimetable : SchoolScheduleFormat {
        override fun decode(term: AcademicTerm, payload: String): Nothing =
            throw SchoolScheduleError("当前学校未提供课表")
        override fun acceptsBackup(term: AcademicTerm?, payload: String) = false
    }
}

/** The only writer for the registered family. Retire module admissions before notifying UI readers. */
internal class SchoolDirectory(
    private val modules: ModuleStore,
    initial: SchoolAdapters,
    vararg alternatives: SchoolAdapters,
) {
    private val registered = (listOf(initial) + alternatives).associateBy { it.services.school }
    private val sources = SchoolSources(
        SchoolSource(initial.services.school, initial),
        *alternatives.map { SchoolSource(it.services.school, it) }.toTypedArray(),
    )
    val state get() = sources.state

    init {
        require(modules.current.services === initial.services) { "初始学校与组件配置不一致" }
    }

    fun <R : Any> project(adapter: (SchoolAdapters) -> R) = sources.project(adapter)

    suspend fun select(expected: SchoolSources.Visit<SchoolAdapters>, id: SchoolId): Boolean {
        val next = registered[id] ?: return false
        if (expected.source.id == id) return sources.current(expected)
        return modules.selectSchool(next.services, { sources.advance(expected, id) }, sources::announce)
    }
}
