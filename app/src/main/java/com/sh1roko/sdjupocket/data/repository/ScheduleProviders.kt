package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import com.sh1roko.sdjupocket.platform.runtime.ProviderCatalog

/** The origin is the durable ID in local.v1. A provider holds no account, network or UI state. */
internal sealed class ScheduleProvider(val origin: ScheduleOrigin) {
    object School : ScheduleProvider(ScheduleOrigin.SCHOOL)

    sealed class Local(origin: ScheduleOrigin) : ScheduleProvider(origin) {
        abstract fun read(data: LocalSchedules): LocalTimetable?
        abstract fun write(data: LocalSchedules, table: LocalTimetable?): LocalSchedules
    }

    object Manual : Local(ScheduleOrigin.MANUAL) {
        override fun read(data: LocalSchedules) = data.manual
        override fun write(data: LocalSchedules, table: LocalTimetable?) = data.copy(manual = table)
    }

    object Ics : Local(ScheduleOrigin.ICS) {
        override fun read(data: LocalSchedules) = data.ics
        override fun write(data: LocalSchedules, table: LocalTimetable?) = data.copy(ics = table)
    }

    fun registration(unavailable: String? = null) = ProviderCatalog.Entry(origin, this, unavailable)
}

internal sealed interface SourceEdit {
    data class Select(val origin: ScheduleOrigin) : SourceEdit
    data class CreateManual(val semester: Semester) : SourceEdit
    data class Import(val semester: Semester, val lessons: List<ImportedLesson>) : SourceEdit
    data class Remove(val origin: ScheduleOrigin) : SourceEdit
}

internal class UnavailableScheduleProvider(reason: String) :
    ScheduleSourceProblem("$reason，请在「教学日历 → 课表来源」中重新选择")

/** One registration per school. The row for a term owns the choice, never the order of the catalog. */
internal class ScheduleProviders(vararg entries: ProviderCatalog.Entry<ScheduleOrigin, ScheduleProvider>) {
    private val catalog = ProviderCatalog(entries.toList())
    val entries get() = catalog.entries

    init {
        require(entries.all { it.id == it.provider.origin })
        require(entries.any { it.unavailable == null })
    }

    fun available(origin: ScheduleOrigin) = catalog[origin]?.let { it.unavailable == null } ?: false

    fun requireProvider(origin: ScheduleOrigin): ScheduleProvider = try {
        catalog.requireAvailable(origin)
    } catch (error: IllegalArgumentException) {
        throw UnavailableScheduleProvider(error.message ?: "所选来源暂不可用")
    }

    /** Only the registered school provider can request a school cache read or network fetch. */
    fun selected(data: LocalSchedules): LocalTimetable? = when (val provider = requireProvider(data.active)) {
        ScheduleProvider.School -> null
        is ScheduleProvider.Local -> provider.read(data)
            ?: throw UnavailableScheduleProvider("请先准备${provider.origin.title}")
    }

    fun apply(data: LocalSchedules, edit: SourceEdit): LocalSchedules = when (edit) {
        is SourceEdit.Select -> data.copy(active = edit.origin).also { selected(it) }
        is SourceEdit.CreateManual -> {
            val provider = ScheduleProvider.Manual
            requireProvider(provider.origin)
            require(provider.read(data) == null) { "手动课表已存在，请切换来源" }
            provider.write(data, LocalTimetable(edit.semester)).copy(active = provider.origin)
        }
        is SourceEdit.Import -> {
            val provider = ScheduleProvider.Ics
            requireProvider(provider.origin)
            require(edit.lessons.isNotEmpty()) { "请先导入有效的课程" }
            provider.write(data, LocalTimetable(edit.semester, edit.lessons)).copy(active = provider.origin)
        }
        is SourceEdit.Remove -> {
            require(data.active != edit.origin) { "请先切换到其他课表" }
            val provider = catalog[edit.origin]?.provider as? ScheduleProvider.Local
                ?: throw IllegalArgumentException("只能移除已注册的本地课表")
            require(provider.read(data) != null) { "本地课表已移除" }
            provider.write(data, null)
        }
    }

    companion object {
        val Default = ScheduleProviders(
            ScheduleProvider.School.registration(),
            ScheduleProvider.Manual.registration(),
            ScheduleProvider.Ics.registration(),
        )
    }
}
