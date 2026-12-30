package com.sh1roko.sdjupocket.dev

import android.content.Context
import androidx.compose.runtime.Composable
import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import com.sh1roko.sdjupocket.contracts.study.StudySignInRequired
import com.sh1roko.sdjupocket.core.storage.DeviceCipher
import com.sh1roko.sdjupocket.data.remote.study.StudyBrowserUnsupported
import com.sh1roko.sdjupocket.data.remote.study.StudyInteractionRequired
import com.sh1roko.sdjupocket.dev.learning.*
import com.sh1roko.sdjupocket.dev.login.LearningLogin
import com.sh1roko.sdjupocket.dev.login.LearningSignIn
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A browser submission is opaque outside the native account flow. */
class LearningSubmission internal constructor(
    internal val account: String? = null,
    internal val password: String? = null,
    internal val browser: List<String>? = null,
)

@Composable
fun LearningForm(busy: Boolean, onLogin: (LearningSubmission) -> Unit) {
    LearningSignIn(busy, { account, password -> onLogin(LearningSubmission(account, password)) },
        { cookies -> onLogin(LearningSubmission(browser = cookies)) })
}

class ChaoxingDeadline(val key: String, val deadline: Long)

class LearningFeed(
    val key: String,
    val renewable: Boolean,
    val fetchedAt: Long?,
    val partial: Boolean,
    val paused: Boolean = false,
    val reminders: List<ChaoxingDeadline> = emptyList(),
    val read: (String, Int, String?, String?, Long) -> String?,
)

/** Only the final publish is serialized with revocation. No WebView or network waits under that lock. */
interface LearningConnection {
    fun damaged(): Boolean = false
    fun current(): LearningFeed?
    suspend fun prepare(submission: LearningSubmission?): () -> Unit
    fun clear()
}

class LearningProblem(val hint: String) : IOException()

fun learningConnection(context: Context): LearningConnection = NativeLearning(context.applicationContext)

// A refresh never resubmits a password after a network or parser failure. A second rejection
// escapes to the account page instead of looping in the background.
internal suspend fun <T> readWithRenewal(
    initial: List<String>,
    renew: suspend () -> List<String>?,
    fetch: suspend (List<String>) -> T,
): Pair<T, List<String>?> = try {
    fetch(initial) to null
} catch (_: StudySignInRequired) {
    currentCoroutineContext().ensureActive()
    val renewed = renew() ?: throw StudySignInRequired()
    fetch(renewed) to renewed
}

internal fun LearningData.requireVerifiedLogin() {
    if (courses.value != null) return
    if (courses.status == "changed") throw StudyPageChangedException()
    throw IOException()
}

private class NativeLearning(context: Context) : LearningConnection {
    private val login = LearningLogin(context)
    private val cipher = DeviceCipher("pocket_dev_learning_cache_v1")
    private val root = File(context.noBackupFilesDir, "learning-snapshots")
    private fun file(key: String) = File(root, key)
    private fun prune(keep: String?) {
        root.listFiles()?.filter { it.name != keep && it.name != "$keep.hold" }?.forEach { it.delete() }
    }

    override fun damaged() = login.hasRecord() && current() == null
    private var loaded: LearningFeed? = null
    private var loadedRevision = -1L

    // Multiple activities share one account on disk. A new revision also invalidates in-memory data.
    override fun current(): LearningFeed? {
        if (loadedRevision == revision) {
            val existing = loaded ?: return null
            if (existing.paused == file("${existing.key}.hold").exists()) return existing
        }
        val key = login.sessionKey()
        if (key != null) prune(key)
        loaded = key?.let {
            val data = try {
                val file = file(it)
                require(file.length() <= 10L * 1024 * 1024)
                decodeLearning(cipher.open(file.readText(), it))
            } catch (_: Exception) {
                null // A damaged or interrupted cache write never changes the login.
            }
            feed(it, data)
        }
        loadedRevision = revision
        return loaded
    }

    private fun feed(key: String, data: LearningData?) = LearningFeed(
        key, login.hasPassword(), data?.fetchedAt,
        data != null && (data.courses.value == null || data.assignments.value == null || data.exams.value == null),
        file("$key.hold").exists(),
        data?.reminders.orEmpty(),
    ) { section, offset, order, filter, now -> data?.read(section, offset, order, filter, now) }

    override suspend fun prepare(submission: LearningSubmission?): () -> Unit {
        try {
            val (data, cookies) = if (submission != null) {
                val candidate = submission.browser ?: login.signIn(
                    requireNotNull(submission.account), requireNotNull(submission.password),
                )
                fetchLearning(candidate) to candidate
            } else {
                val key = login.sessionKey() ?: throw StudySignInRequired()
                val hold = file("$key.hold")
                if (hold.exists()) throw StudyInteractionRequired()
                try {
                    readWithRenewal(login.cookies() ?: throw StudySignInRequired(), { login.renew(key) }, ::fetchLearning)
                } catch (problem: IOException) {
                    if (problem is StudyInteractionRequired || problem is StudySignInRequired ||
                        problem is StudyBrowserUnsupported
                    ) {
                        currentCoroutineContext().ensureActive()
                        // A rejected login must not silently re-submit the password on every open.
                        if (login.sessionKey() == key && (root.isDirectory || root.mkdirs())) {
                            hold.createNewFile()
                        }
                    }
                    throw problem
                }
            }
            if (cookies != null) data.requireVerifiedLogin()
            currentCoroutineContext().ensureActive()
            val key = if (submission != null) UUID.randomUUID().toString() else checkNotNull(login.sessionKey())
            val encrypted = try {
                cipher.seal(data.encode(), key).encodeToByteArray()
            } catch (error: Exception) {
                throw LearningProblem("无法加密学习记录，已保留上次登录状态")
            }
            return {
                check(root.isDirectory || root.mkdirs())
                val pending = file("pending")
                try {
                    pending.outputStream().use {
                        it.write(encrypted)
                        it.fd.sync()
                    }
                    // A new account never points at the previous account's snapshot. Publish
                    // credentials last, so a full disk cannot silently drop the old session.
                    Files.move(pending.toPath(), file(key).toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING)
                    if (submission != null) {
                        try {
                            login.save(requireNotNull(cookies), submission.account, submission.password, key)
                        } catch (error: Exception) {
                            file(key).delete()
                            throw error
                        }
                    } else if (cookies != null) login.saveRenewal(cookies)
                    revision++
                    loaded = feed(key, data)
                    loadedRevision = revision
                    prune(key)
                } finally {
                    pending.delete()
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: LearningProblem) {
            throw error
        } catch (error: Exception) {
            throw LearningProblem(when (error) {
                is StudyBrowserUnsupported -> "当前 WebView 不支持自动登录，请更新后重试或使用网页登录"
                is StudyInteractionRequired -> "登录需要进一步验证，请使用网页登录"
                is StudySignInRequired -> "登录未通过验证，请重新登录学习通"
                is StudyPageChangedException -> "学习通页面暂时无法识别，请稍后刷新"
                is IllegalArgumentException -> "请检查账号和密码格式"
                else -> "暂时无法连接学习通，请检查网络后重试"
            })
        }
    }

    override fun clear() {
        try {
            login.clear()
            prune(null)
        } finally {
            revision++
        }
    }

    private companion object {
        // The shell serializes current, publish and clear with the shared inventory lock.
        var revision = 0L
    }
}
