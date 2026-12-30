package com.sh1roko.sdjupocket.data.backup

import android.content.Context
import android.net.Uri
import com.sh1roko.sdjupocket.automation.ReminderCoordinator
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.school.ScheduleAdapter
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolVisit
import com.sh1roko.sdjupocket.workspace.WorkspaceStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** One instance per account screen session, including the time spent inside the document picker. */
internal class BackupRepository(
    appContext: Context,
    private val session: SessionStore,
    private val settings: SettingsStore,
    private val db: AppDatabase,
    loadElectricity: () -> ElectricityRepository,
    private val wallpaper: WallpaperArchive,
    private val visit: SchoolVisit<ScheduleAdapter>,
    private val invalidateSchedule: (Set<String>) -> Unit,
    private val owner: String,
    private val generation: Long,
    private val workspace: WorkspaceStore,
) {
    private val electricity by lazy(loadElectricity)
    private val resolver = appContext.contentResolver
    private val reminders = ReminderCoordinator(appContext, owner, generation)

    private val schedule = LocalScheduleArchive(visit.id, visit.adapter.format, visit.adapter.calendar)
    val schoolDataOnly = visit.id != SchoolId.Sdju

    fun isCurrent() = visit.current() && generation == session.generation && session.isLoggedIn && session.loginName == owner

    private fun checkOptions(study: Boolean, appearance: Boolean, images: Boolean) {
        checkSession()
        if (schoolDataOnly && (study || appearance || images)) {
            throw BackupFailure("当前学校仅支持备份和恢复课表、课程规则与教务记录")
        }
    }

    private fun <R> publish(write: () -> R) = session.accounts.commit(generation) {
        visit.commit {
            checkSession()
            write()
        }
    }

    private fun checkSession() {
        if (!isCurrent()) {
            throw BackupFailure("学校或校园账号已变更，请重新打开备份页")
        }
    }

    suspend fun export(
        uri: Uri,
        password: CharArray,
        includeStudy: Boolean,
        includeAppearance: Boolean,
        includeWallpaper: Boolean,
        includeOriginal: Boolean,
        skipFutureHistory: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        checkOptions(includeStudy, includeAppearance, includeWallpaper || includeOriginal)
        val studyRevision = session.studyRevisions.value
        val study = if (includeStudy) {
            val blob = session.studyPassword(owner, generation, studyRevision)
                ?: throw BackupFailure("请先使用账号密码登录学习通，或取消勾选学习通账号密码")
            try {
                StudyCredentials.open(blob, owner)
            } catch (_: Exception) {
                throw BackupFailure("无法读取学习通密码，请重新登录或取消勾选学习通账号密码")
            }
        } else null
        val appearance = if (includeAppearance) settings.current else null
        val state = if (includeAppearance) publish { workspace.snapshot(owner) } else null
        val reminderSettings = if (includeAppearance) reminders.exportSettings() else null
        val context = currentCoroutineContext()
        fun checkExport() {
            context.ensureActive()
            checkSession()
            if (includeStudy && studyRevision != session.studyRevisions.value) {
                throw BackupFailure("学习通账号已变更，请重新导出")
            }
        }
        val data = db.snapshot(
            owner, if (schoolDataOnly) "" else electricity.readRoomNo(), study, appearance, schedule,
            workspace = state, reminders = reminderSettings,
            skipFutureHistory = skipFutureHistory, checkActive = ::checkExport,
        )
        fun write(files: WallpaperFiles?): String {
            if (data.size == 0 && study == null && appearance == null && files == null) {
                throw BackupFailure("当前账号还没有可备份的数据")
            }
            var opened = false
            try {
                BackupCodec.write(data, password, files, ::checkExport) {
                    checkExport()
                    val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException()
                    opened = true
                    stream
                }
            } catch (failure: Exception) {
                if (opened) discardFailedExport(uri)
                throw failure
            }
            return listOfNotNull(
                if (data.size > 0) "离线记录 " + data.size + " 条" else null,
                if (appearance != null) "个性化设置与工作区" else null,
                if (reminderSettings != null) "本地提醒规则" else null,
                if (files?.original != null) "壁纸及原图" else if (files != null) "壁纸图片" else null,
                if (study != null) "学习通账号密码" else null,
            ).joinToString("、", prefix = "已导出 ") + data.exportNotes()
        }
        if (includeWallpaper) wallpaper.export(includeOriginal, ::write) else write(null)
    }

    /** A failed or partial export must not leave an empty or truncated backup behind. */
    private fun discardFailedExport(uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }

    suspend fun restore(
        uri: Uri,
        password: CharArray,
        includeStudy: Boolean,
        includeAppearance: Boolean,
        includeWallpaper: Boolean,
    ): RestoreReport = withContext(Dispatchers.IO) {
        checkOptions(includeStudy, includeAppearance, includeWallpaper)
        if (includeWallpaper) wallpaper.stage { directory ->
            merge(uri, password, includeStudy, includeAppearance, directory)
        } else merge(uri, password, includeStudy, includeAppearance, null)
    }

    private suspend fun merge(
        uri: Uri,
        password: CharArray,
        includeStudy: Boolean,
        includeAppearance: Boolean,
        directory: File?,
    ): RestoreReport {
        val context = currentCoroutineContext()
        var images: WallpaperFiles? = null
        val stream = resolver.openInputStream(uri) ?: throw IOException()
        val data = stream.use { input ->
            BackupCodec.decodeForSchool(input, password, owner, visit.id, directory, {
                context.ensureActive()
                checkSession()
            }) { images = it }
        }
        context.ensureActive()
        checkSession()
        val plan = BackupMerge(owner, data, schedule)
        context.ensureActive()
        checkSession()
        val files = images
        val prepared = files?.let(wallpaper::prepare)
        // Resolve the old room against local evidence before importing any new readings.
        if (!schoolDataOnly) electricity.readRoomNo()
        val encrypted = if (includeStudy && data.study != null && !session.studyLinked && !session.hasStudyPassword) {
            data.study.seal(owner)
        } else {
            null
        }
        return reminders.duringRestore { restoreRules ->
            val result = publish {
                db.merge(plan, session.userName, invalidateSchedule) {
                    context.ensureActive()
                    checkSession()
                }
            }
            try {
                val report = RestoreReport(result)
                if (directory != null) report.step("壁纸") {
                    if (files == null || prepared == null) "文件中没有壁纸图片，已保留本机壁纸"
                    else {
                        publish { prepared() }
                        if (files.original == null) "已恢复壁纸图片" else "已恢复壁纸和可重新裁剪的原图"
                    }
                }
                if (!schoolDataOnly && data.room.isNotBlank()) report.step("房间号") {
                    publish {
                        if (electricity.roomNo.isBlank()) check(electricity.saveRoomNo(data.room, generation, expectedRoom = ""))
                    }
                    ""
                }
                if (includeStudy) report.step("学习通账号") {
                    publish {
                        when {
                            data.legacyStudy -> "旧版备份仅含网页登录状态，请使用账号密码重新登录学习通"
                            data.study == null -> "文件中没有学习通账号密码"
                            encrypted != null && session.restoreStudy(owner, generation, encrypted) ->
                                "已恢复学习通账号密码，下次同步时将自动登录"
                            else -> "已保留本机的学习通账号"
                        }
                    }
                }
                if (includeAppearance) {
                    data.workspaceForRestore()?.let { incoming ->
                        report.step("工作区") {
                            publish { workspace.merge(owner, incoming) }
                            "已按修订号合并当前账号的工作区"
                        }
                    }
                    data.reminders?.let { incoming ->
                        report.step("本地提醒") {
                            publish { restoreRules(incoming) }
                            "已恢复本地提醒设置，所有规则均已关闭。请在「本地提醒」中确认数据来源和通知权限后逐项开启。"
                        }
                    }
                    report.step("个性化设置") {
                        if (data.appearance == null) "文件中没有个性化设置，已保留本机配置"
                        else withContext(Dispatchers.Main.immediate) {
                            publish {
                                // The device's legacy layout is also the migration source for other accounts.
                                settings.restoreAppearance(data.appearance.copy(overview = settings.current.overview))
                            }
                            "已恢复外观设置"
                        }
                    }
                }
                report
            } finally {
                // The records are durable even if the screen went away or an attachment failed.
                CampusDataChanges.notifyChanged()
            }
        }
    }
}

internal fun AccountBackup.exportNotes() = buildString {
    if (courses.any { it.compacted }) {
        append("\n超大旧课表已按学期精简，保留全部课次和教学周。本机原始数据未改动。")
    }
    if (omittedGradeTerms > 0) {
        append("\n已保留当前成绩目录及对应记录。目录外有 $omittedGradeTerms 个学期的成绩仅保留在本机。")
        when (omittedFutureTerms) {
            0 -> append("这些记录超出了备份条数限制。")
            omittedGradeTerms -> append("这些记录的采集时间异常。")
            else -> append("其中 $omittedFutureTerms 个学期的采集时间异常，其余超出了备份条数限制。")
        }
    }
}
