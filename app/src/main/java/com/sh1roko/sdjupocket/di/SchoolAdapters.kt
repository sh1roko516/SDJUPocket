package com.sh1roko.sdjupocket.di

import com.sh1roko.sdjupocket.school.ScheduleAdapter

/** One trusted, compiled school family. Omitted academic access is local-only, never another school's login. */
internal class SchoolAdapters(
    val notices: NoticeAdapter,
    val schedule: ScheduleAdapter,
    val academic: AcademicAdapter = AcademicAdapter(),
)
