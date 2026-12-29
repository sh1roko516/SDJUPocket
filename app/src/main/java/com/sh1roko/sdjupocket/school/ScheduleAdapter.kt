package com.sh1roko.sdjupocket.school

import com.sh1roko.sdjupocket.data.model.SchoolScheduleFormat
import com.sh1roko.sdjupocket.data.model.SchoolScheduleSource

/** The decoder is available offline. The authenticated client is created only for an online fetch. */
internal class ScheduleAdapter(
    val format: SchoolScheduleFormat,
    val open: (generation: Long, checkAccess: () -> Unit) -> SchoolScheduleSource,
)
