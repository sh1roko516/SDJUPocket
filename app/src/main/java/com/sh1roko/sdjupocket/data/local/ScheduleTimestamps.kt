package com.sh1roko.sdjupocket.data.local

import java.util.concurrent.TimeUnit

/** Allow modest clock drift between devices without letting a bad revision win every merge. */
internal object ScheduleTimestamps {
    fun latest(now: Long = System.currentTimeMillis()) = now + TimeUnit.DAYS.toMillis(1)

    // Legacy builds could store Long.MAX_VALUE. Such rows must remain editable and removable.
    fun next(previous: Long, now: Long = System.currentTimeMillis()): Long =
        if (previous in now until latest(now)) previous + 1 else now
}
