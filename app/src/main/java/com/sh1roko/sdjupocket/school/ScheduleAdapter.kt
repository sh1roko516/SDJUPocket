package com.sh1roko.sdjupocket.school

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.SchoolScheduleError
import com.sh1roko.sdjupocket.data.model.SchoolScheduleFormat
import com.sh1roko.sdjupocket.data.model.SchoolScheduleSource

/** The decoder is available offline. The authenticated client is created only for an online fetch. */
internal class ScheduleAdapter(
    decoder: SchoolScheduleFormat,
    private val create: (generation: Long, checkAccess: () -> Unit) -> SchoolScheduleSource,
) {
    // A single outlying occurrence can extend totalWeeks far beyond the declared semester.
    // Both offline and fresh indexes drive week iteration in the rule picker.
    private fun validate(term: AcademicTerm, index: ScheduleIndex) {
        if (!term.containsStart(index.semester.firstMonday) || index.totalWeeks !in 1..60) {
            throw SchoolScheduleError("课表学期或教学周异常，请重新刷新")
        }
    }

    val format = object : SchoolScheduleFormat by decoder {
        override fun decode(term: AcademicTerm, payload: String): ScheduleIndex =
            decoder.decode(term, payload).also { validate(term, it) }

        override fun acceptsBackup(term: AcademicTerm?, payload: String): Boolean {
            if (!decoder.acceptsBackup(term, payload)) return false
            // Opaque pre-semester keys are validated by the legacy decoder alone.
            if (term == null) return true
            return try {
                decode(term, payload)
                true
            } catch (_: SchoolScheduleError) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
        }
    }

    fun open(generation: Long, checkAccess: () -> Unit): SchoolScheduleSource {
        checkAccess()
        val source = create(generation, checkAccess)
        return SchoolScheduleSource { term ->
            checkAccess()
            source.fetch(term).also {
                checkAccess()
                if (it.term != term) throw SchoolScheduleError("课表学期不匹配，请重新刷新")
                validate(term, it.index)
            }
        }
    }
}
