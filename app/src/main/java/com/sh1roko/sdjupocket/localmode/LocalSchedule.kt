package com.sh1roko.sdjupocket.localmode

import android.content.Context
import android.util.AtomicFile
import com.sh1roko.sdjupocket.core.common.boundedJsonObject
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.SchedulePayload
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.model.TermStart
import com.sh1roko.sdjupocket.data.repository.LocalSchedules
import com.sh1roko.sdjupocket.data.repository.LocalSchedulesCodec
import com.sh1roko.sdjupocket.data.repository.LocalTimetable
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// Any Monday is permitted. These term boundaries only supply a label to the shared rule editor.
internal fun localCalendar() = SchoolCalendar(
    "本地课表", "本机", ZoneId.systemDefault(), SchoolCalendar.Legacy.slots,
    listOf(TermStart(8, latestMonth = 12), TermStart(1, latestMonth = 7)),
)

/** One local timetable, independent of every account and of the active school adapter. */
internal class LocalSchedule(
    val semester: Semester? = null,
    val courses: List<ScheduleRule> = emptyList(),
    val imported: List<ImportedLesson> = emptyList(),
    val error: String? = null,
) {
    private val calendar = localCalendar()
    val index = LocalTimetable(semester ?: Semester.Legacy, imported).index(calendar)
    val rules = ScheduleRules(courses, index.semester, calendar)

    fun entries(date: LocalDate): List<ScheduleEntry> =
        if (semester == null || semester.weekOf(date) !in 1..semester.teachingWeeks) emptyList()
        else rules.entriesOn(index, date).sortedBy { it.startTime }

    fun canUse(term: Semester) =
        term.teachingWeeks in 1..30 && term.firstMonday.year in 1900..2200 &&
            courses.all { rule -> rule.weeks.all { it in 1..term.teachingWeeks } } &&
            imported.all { term.weekOf(it.date) in 1..term.teachingWeeks }

    fun moveTo(term: Semester): LocalSchedule {
        require(canUse(term))
        return LocalSchedule(term, courses.map { it.copy(term = term.firstMonday.toString()) }, imported)
    }

    fun replace(course: ScheduleRule): LocalSchedule {
        val next = courses.filterNot { it.customId == course.customId } + course
        return LocalSchedule(semester, next, imported)
    }

    fun remove(id: String) = LocalSchedule(semester, courses.filterNot { it.customId == id }, imported)

    fun withCalendar(lessons: List<ImportedLesson>) = LocalSchedule(semester, courses, lessons)

    fun encode(): String {
        val term = requireNotNull(semester)
        require(error == null && canUse(term) && courses.all { it.kind == RuleKind.Add })
        return LocalSchedulesCodec.encode(
            calendar.current(term.firstMonday),
            LocalSchedules(
                active = ScheduleOrigin.MANUAL,
                manual = LocalTimetable(term, rules = courses),
                ics = imported.takeIf { it.isNotEmpty() }?.let { LocalTimetable(term, lessons = it) },
                overlays = if (imported.isEmpty()) emptyList() else listOf(ScheduleOrigin.ICS),
            ),
            calendar,
        )
    }

    companion object {
        fun decode(raw: String): LocalSchedule {
            SchedulePayload.checkSize(raw)
            val calendar = localCalendar()
            val key = boundedJsonObject(raw, maxDepth = 4).getString("term")
            val term = requireNotNull(calendar.parseKey(key))
            val data = LocalSchedulesCodec.decode(term, raw, calendar)
            val manual = requireNotNull(data.manual)
            val ics = data.ics
            require(data.active == ScheduleOrigin.MANUAL)
            require(data.overlays == if (ics == null) emptyList() else listOf(ScheduleOrigin.ICS))
            require(ics == null || (ics.semester == manual.semester && ics.rules.isEmpty()))
            require(calendar.current(manual.semester.firstMonday) == term && term.startYear in 1899..2200)
            require(manual.semester.firstMonday.year in 1900..2200 && manual.rules.all { it.kind == RuleKind.Add })
            return LocalSchedule(manual.semester, manual.rules, ics?.lessons.orEmpty())
        }
    }
}

/** IO only. A failed read never turns into a writable empty timetable. */
internal class LocalScheduleStore(
    private val read: () -> String?,
    private val write: (String) -> Unit,
) {
    private val snapshot = MutableStateFlow<LocalSchedule?>(null)
    val state = snapshot.asStateFlow()

    @Synchronized fun load() {
        if (snapshot.value?.error == null && snapshot.value != null) return
        snapshot.value = try {
            read()?.let(LocalSchedule::decode) ?: LocalSchedule()
        } catch (_: Exception) {
            LocalSchedule(error = "无法读取本地课表，已保留原文件。")
        }
    }

    @Synchronized fun save(expected: LocalSchedule, next: LocalSchedule) {
        check(expected === snapshot.value && expected.error == null)
        val encoded = next.encode()
        write(encoded)
        snapshot.value = next
    }

    companion object {
        private var instance: LocalScheduleStore? = null

        @Synchronized fun get(context: Context): LocalScheduleStore {
            val app = context.applicationContext
            return instance ?: run {
                val file by lazy { AtomicFile(File(app.noBackupFilesDir, "local-mode/schedule.json")) }
                LocalScheduleStore(
                    read = {
                        try {
                            file.openRead().use {
                                require(it.channel.size() <= SchedulePayload.MAX_BYTES)
                                it.readBytes().decodeToString(throwOnInvalidSequence = true)
                            }
                        } catch (e: FileNotFoundException) {
                            if (file.baseFile.exists()) throw e
                            null
                        }
                    },
                    write = { text ->
                        val output = file.startWrite()
                        try {
                            output.write(text.toByteArray())
                            file.finishWrite(output)
                        } catch (error: Throwable) {
                            file.failWrite(output)
                            throw error
                        }
                        check(file.openRead().use { it.readBytes().decodeToString() } == text)
                    },
                ).also { instance = it }
            }
        }
    }
}
