package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.extensions.visibleCourseName
import com.sh1roko.sdjupocket.modules.Builtin
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Local-only input to the host renderer. The plugin never receives the backing course object. */
internal suspend fun nextLocalCourse(owner: String, generation: Long, now: LocalDateTime): ScheduleEntry? =
    withContext(Dispatchers.IO) {
        val session = ServiceLocator.sessionStore
        fun valid() = owner.isNotBlank() && owner == session.loginName && generation == session.generation &&
            session.isLoggedIn && ServiceLocator.modules.current.enabled(Builtin.ScheduleData)
        if (!valid()) return@withContext null
        val window = ServiceLocator.schedule.localWindow(now.toLocalDate())
        if (valid()) window.nextCourse(now) { visibleCourseName(it).isNotEmpty() } else null
    }
