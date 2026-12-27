package com.sh1roko.sdjupocket.data.backup

import android.content.ContentResolver
import android.net.Uri
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.repository.ElectricityRepository
import com.sh1roko.sdjupocket.data.repository.ScheduleRepository
import java.io.IOException
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** One instance per account screen session, including the time spent inside the document picker. */
internal class BackupRepository(
    private val resolver: ContentResolver,
    private val session: SessionStore,
    private val settings: SettingsStore,
    private val db: AppDatabase,
    private val electricity: ElectricityRepository,
    private val schedule: ScheduleRepository,
    private val owner: String,
    private val generation: Long,
) {
    private fun checkSession() {
        if (generation != session.generation || !session.isLoggedIn || session.loginName != owner) {
            throw BackupFailure("校园账号已变更，请重新打开备份页")
        }
    }

    suspend fun export(
        uri: Uri,
        password: CharArray,
        includeStudy: Boolean,
        includeAppearance: Boolean,
        includeWallpaper: Boolean,
        includeOriginal: Boolean,
    ): String = withContext(Dispatchers.IO) {
        checkSession()
        val study = if (includeStudy) {
            val blob = session.studyPassword(owner, generation)
                ?: throw BackupFailure("请先使用账号密码登录学习通，或取消勾选学习通账号密码")
            try {
                StudyCredentials.open(blob, owner)
            } catch (_: Exception) {
                throw BackupFailure("无法读取学习通密码，请重新登录或取消勾选学习通账号密码")
            }
        } else null
        val appearance = if (includeAppearance) settings.current else null
        val data = db.snapshot(owner, electricity.roomNo, study, appearance)
        val context = currentCoroutineContext()
        fun write(files: WallpaperFiles?): String {
            if (data.size == 0 && study == null && appearance == null && files == null) {
                throw BackupFailure("当前账号还没有可备份的数据")
            }
            var opened = false
            try {
                BackupCodec.write(data, password, files, {
                    context.ensureActive()
                    checkSession()
                }) {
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
                if (appearance != null) "个性化设置" else null,
                if (files?.original != null) "壁纸及原图" else if (files != null) "壁纸图片" else null,
                if (study != null) "学习通账号密码" else null,
            ).joinToString("、", prefix = "已导出 ")
        }
        if (includeWallpaper) settings.wallpaper.exportFiles(includeOriginal, ::write) else write(null)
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
    ): String = withContext(Dispatchers.IO) {
        checkSession()
        if (includeWallpaper) settings.wallpaper.stageImport { directory ->
            merge(uri, password, includeStudy, includeAppearance, directory)
        } else merge(uri, password, includeStudy, includeAppearance, null)
    }

    private suspend fun merge(
        uri: Uri,
        password: CharArray,
        includeStudy: Boolean,
        includeAppearance: Boolean,
        directory: File?,
    ): String {
        val context = currentCoroutineContext()
        var images: WallpaperFiles? = null
        val stream = resolver.openInputStream(uri) ?: throw IOException()
        val data = stream.use { input ->
            BackupCodec.decode(input, password, owner, directory, {
                context.ensureActive()
                checkSession()
            }) { images = it }
        }
        context.ensureActive()
        checkSession()
        val files = images
        val prepared = files?.let { settings.wallpaper.prepareImport(it) }
        val encrypted = if (includeStudy && data.study != null && !session.studyLinked && !session.hasStudyPassword) {
            data.study.seal(owner)
        } else {
            null
        }
        val result = session.accounts.commit(generation) {
            db.merge(owner, session.userName, data) {
                context.ensureActive()
                checkSession()
            }
        }
        val wallpaperNote = when {
            directory == null -> ""
            files == null || prepared == null -> "\n文件中没有壁纸图片，已保留本机壁纸"
            else -> {
                checkSession()
                session.accounts.commit(generation) { settings.wallpaper.installImport(files, prepared) }
                if (files.original == null) "\n已恢复壁纸图片" else "\n已恢复壁纸和可重新裁剪的原图"
            }
        }
        val note = synchronized(session) {
            if (generation != session.generation || session.loginName != owner) return@synchronized ""
            if (electricity.roomNo.isBlank() && data.room.isNotBlank()) electricity.saveRoomNo(data.room)
            when {
                !includeStudy -> ""
                data.legacyStudy -> "\n旧版备份仅含网页登录状态，请使用账号密码重新登录学习通"
                data.study == null -> "\n文件中没有学习通账号密码"
                encrypted != null && session.restoreStudy(owner, generation, encrypted) ->
                    "\n已恢复学习通账号密码，下次同步时将自动登录"
                else -> "\n已保留本机的学习通账号"
            }
        }
        val appearanceNote = when {
            !includeAppearance -> ""
            data.appearance == null -> "\n文件中没有个性化设置，已保留本机配置"
            else -> withContext(Dispatchers.Main.immediate) {
                checkSession()
                session.accounts.commit(generation) { settings.restoreAppearance(data.appearance) }
                "\n已恢复概览布局与外观设置"
            }
        }
        if (data.courses.isNotEmpty()) schedule.invalidateSchedule()
        return "新增 " + result.inserted + " 条，更新 " + result.updated + " 条，跳过 " + result.skipped + " 条" + appearanceNote + wallpaperNote + note
    }
}
