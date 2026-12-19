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

    suspend fun export(uri: Uri, password: CharArray, includeStudy: Boolean, includeAppearance: Boolean): String = withContext(Dispatchers.IO) {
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
        if (data.size == 0 && study == null && appearance == null) throw BackupFailure("当前账号还没有可备份的数据")
        val file = BackupCodec.encode(data, password)
        currentCoroutineContext().ensureActive()
        checkSession()
        val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException()
        try {
            stream.use { it.write(file) }
        } catch (error: IOException) {
            discardFailedExport(uri)
            throw error
        } catch (error: SecurityException) {
            discardFailedExport(uri)
            throw error
        }
        "已导出 " + data.size + " 条记录" + (if (appearance == null) "" else "、个性化设置") +
            (if (study == null) "" else "、学习通账号密码")
    }

    /** A failed or partial export must not leave an empty or truncated backup behind. */
    private fun discardFailedExport(uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }

    suspend fun restore(uri: Uri, password: CharArray, includeStudy: Boolean, includeAppearance: Boolean): String = withContext(Dispatchers.IO) {
        checkSession()
        val stream = resolver.openInputStream(uri) ?: throw IOException()
        val data = stream.use { BackupCodec.decode(it, password, owner) }
        val encrypted = if (includeStudy && data.study != null && !session.studyLinked && !session.hasStudyPassword) {
            data.study.seal(owner)
        } else {
            null
        }
        val context = currentCoroutineContext()
        val result = db.merge(owner, session.userName, data) {
            context.ensureActive()
            checkSession()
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
                settings.restoreAppearance(data.appearance)
                "\n已恢复概览布局与外观设置"
            }
        }
        if (data.courses.isNotEmpty()) schedule.invalidateSchedule()
        "新增 " + result.inserted + " 条，更新 " + result.updated + " 条，跳过 " + result.skipped + " 条" + appearanceNote + note
    }
}
