package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.extensions.WeekDisplay
import com.sh1roko.sdjupocket.extensions.displayWeek
import com.sh1roko.sdjupocket.extensions.visibleCourseName
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.school.SchoolSources
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Local-only input to the host renderer. The plugin never receives the backing course object. */
internal suspend fun nextLocalCourse(
    owner: String, generation: Long, school: SchoolSources.Visit<*>, now: LocalDateTime,
): ScheduleEntry? =
    readLocalSchedule(owner, generation, school) {
        localWindow(now.toLocalDate()).nextCourse(now) { visibleCourseName(it).isNotEmpty() }
    }

internal suspend fun localCourseWeek(
    owner: String, generation: Long, school: SchoolSources.Visit<*>, today: LocalDate,
): WeekDisplay? =
    readLocalSchedule(owner, generation, school) {
        localWeek(today, includeTomorrow = false).displayWeek(today)
    }

private suspend fun <T> readLocalSchedule(
    owner: String, generation: Long, school: SchoolSources.Visit<*>, read: suspend ScheduleHost.() -> T,
): T? = withContext(Dispatchers.IO) {
    val session = ServiceLocator.sessionStore
    fun valid() = school.current() && owner.isNotBlank() && owner == session.loginName && generation == session.generation &&
        session.isLoggedIn && ServiceLocator.modules.current.enabled(Builtin.ScheduleData)
    if (!valid()) return@withContext null
    val host = ServiceLocator.schedule
    if (host.visit.key !== school || !host.current()) return@withContext null
    host.read().takeIf { valid() && host.current() }
}
