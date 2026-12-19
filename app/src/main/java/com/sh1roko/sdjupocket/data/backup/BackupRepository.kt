package com.sh1roko.sdjupocket.data.backup

import android.content.ContentResolver
import android.net.Uri
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.remote.study.StudySignInRequired
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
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

    suspend fun export(uri: Uri, password: CharArray, includeStudy: Boolean): String = withContext(Dispatchers.IO) {
        checkSession()
        val study = if (includeStudy) {
            val values = try {
                StudyWebClient.exportSession(session, owner)
            } catch (_: StudySignInRequired) {
                throw BackupFailure("学习通登录已失效，请重新登录或关闭登录状态备份")
            }
            if (values.none(String::isNotBlank)) {
                throw BackupFailure("学习通登录已失效，请重新登录或关闭登录状态备份")
            }
            values
        } else {
            emptyList()
        }
        val data = db.snapshot(owner, electricity.roomNo, study)
        if (data.size == 0 && study.isEmpty()) throw BackupFailure("当前账号还没有可备份的数据")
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
        "已导出 " + data.size + " 条记录" + if (study.isEmpty()) "" else "和学习通登录状态"
    }

    /** A failed or partial export must not leave an empty or truncated backup behind. */
    private fun discardFailedExport(uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }

    suspend fun restore(uri: Uri, password: CharArray, includeStudy: Boolean): String = withContext(Dispatchers.IO) {
        checkSession()
        val stream = resolver.openInputStream(uri) ?: throw IOException()
        val data = stream.use { BackupCodec.decode(it, password, owner) }
        val encrypted = if (includeStudy && data.study.isNotEmpty() && !session.studyLinked) {
            StudyWebClient.sealSession(data.study, owner)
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
                data.study.isEmpty() -> "\n文件中没有学习通登录状态"
                encrypted != null && session.restoreStudy(owner, generation, encrypted) ->
                    "\n已恢复学习通登录状态，打开学习页后联网验证"
                else -> "\n已保留本机的学习通登录状态"
            }
        }
        if (data.courses.isNotEmpty()) schedule.invalidateSchedule()
        "新增 " + result.inserted + " 条，更新 " + result.updated + " 条，跳过 " + result.skipped + " 条" + note
    }
}
