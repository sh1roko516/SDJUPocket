package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import com.sh1roko.sdjupocket.platform.api.ProviderPlan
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

    object Table : Local(ScheduleOrigin.TABLE) {
        override fun read(data: LocalSchedules) = data.table
        override fun write(data: LocalSchedules, table: LocalTimetable?) = data.copy(table = table)
    }

    fun registration(unavailable: String? = null) = ProviderCatalog.Entry(origin, this, unavailable)
}

internal sealed interface SourceEdit {
    data class Arrange(val order: List<ScheduleOrigin>) : SourceEdit
    data class Select(val origin: ScheduleOrigin) : SourceEdit
    data class CreateManual(val semester: Semester) : SourceEdit
    data class Import(val semester: Semester, val lessons: List<ImportedLesson>) : SourceEdit
    data class ImportTable(val semester: Semester, val lessons: List<ImportedLesson>) : SourceEdit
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

    fun resolve(data: LocalSchedules) = try {
        catalog.resolve(ProviderPlan(data.order)).map { (_, provider) ->
            if (provider is ScheduleProvider.Local && provider.read(data) == null) {
                throw UnavailableScheduleProvider("请先准备${provider.origin.title}")
            }
            provider
        }
    } catch (problem: ScheduleSourceProblem) {
        throw problem
    } catch (error: IllegalArgumentException) {
        throw UnavailableScheduleProvider(error.message ?: "所选来源暂不可用")
    }

    private fun LocalSchedules.arrange(order: List<ScheduleOrigin>): LocalSchedules {
        val plan = ProviderPlan(order)
        return copy(active = plan.order.first(), overlays = plan.order.drop(1)).also { resolve(it) }
    }

    private fun LocalSchedules.include(origin: ScheduleOrigin) =
        arrange(if (overlays.isEmpty()) listOf(origin) else (order + origin).distinct())

    fun apply(data: LocalSchedules, edit: SourceEdit): LocalSchedules = when (edit) {
        is SourceEdit.Select -> data.arrange(listOf(edit.origin))
        is SourceEdit.Arrange -> data.arrange(edit.order)
        is SourceEdit.CreateManual -> {
            val provider = ScheduleProvider.Manual
            requireProvider(provider.origin)
            require(provider.read(data) == null) { "手动课表已存在，请切换来源" }
            provider.write(data, LocalTimetable(edit.semester)).include(provider.origin)
        }
        is SourceEdit.Import -> {
            val provider = ScheduleProvider.Ics
            requireProvider(provider.origin)
            require(edit.lessons.isNotEmpty()) { "请先导入有效的课程" }
            provider.write(data, LocalTimetable(edit.semester, edit.lessons)).include(provider.origin)
        }
        is SourceEdit.ImportTable -> {
            val provider = ScheduleProvider.Table
            requireProvider(provider.origin)
            require(provider.read(data) == null) { "请先移除旧表格课表，再导入新表格" }
            require(edit.lessons.isNotEmpty()) { "请先导入有效的课程" }
            provider.write(data, LocalTimetable(edit.semester, edit.lessons)).include(provider.origin)
        }
        is SourceEdit.Remove -> {
            require(edit.origin !in data.order) { "请先切换到其他课表" }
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
            ScheduleProvider.Table.registration(),
        )
    }
}
