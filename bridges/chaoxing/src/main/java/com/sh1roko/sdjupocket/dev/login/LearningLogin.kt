package com.sh1roko.sdjupocket.dev.login

import android.content.Context
import com.sh1roko.sdjupocket.adapters.chaoxing.StudyEndpoint
import com.sh1roko.sdjupocket.core.storage.DeviceCipher
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import com.sh1roko.sdjupocket.data.remote.study.StudyLogin
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Only the host can open this file. A login candidate is never persisted until the caller verifies it. */
internal class LearningLogin(
    root: File,
    private val seal: (String) -> String,
    private val open: (String) -> String,
    private val submit: suspend (StudyCredentials, () -> Boolean) -> List<String>,
) {
    constructor(context: Context) : this(
        context.noBackupFilesDir, { cipher.seal(it) }, { cipher.open(it) },
        StudyLogin(context.applicationContext)::signIn,
    )

    private val file = File(root, "learning-session-v1.bin")
    private val pending = File(root, "learning-session-v1.pending")

    suspend fun signIn(account: String, password: String): List<String> =
        request(StudyCredentials(account.trim(), password), revision, renewal = false)

    suspend fun renew(key: String? = sessionKey()): List<String>? = withContext(Dispatchers.IO) {
        val expected = revision
        val saved = read()?.takeIf { it.key == key }?.credentials ?: return@withContext null
        request(saved, expected, renewal = true)
    }

    private suspend fun request(credentials: StudyCredentials, expected: Any, renewal: Boolean): List<String> {
        val job = currentCoroutineContext()
        val current = { revision === expected && job.isActive }
        if (!current()) throw CancellationException()
        val result = submit(credentials, current)
        if (!current()) throw CancellationException()
        return Candidate(result, expected, renewal)
    }

    // Called on IO. A web login must replace both the cookie set and any prior saved password.
    fun save(
        cookies: List<String>, account: String?, password: String?, key: String = UUID.randomUUID().toString(),
    ) = synchronized(lock) {
        if (cookies is Candidate && (cookies.revision !== revision || cookies.renewal)) throw CancellationException()
        val credentials = if (account == null && password == null) null
        else StudyCredentials(requireNotNull(account).trim(), requireNotNull(password))
        write(Session(key, cookies, credentials))
    }

    fun saveRenewal(cookies: List<String>) = synchronized(lock) {
        if (cookies !is Candidate || !cookies.renewal || cookies.revision !== revision) throw CancellationException()
        val saved = read() ?: throw CancellationException()
        write(Session(saved.key, cookies, saved.credentials ?: throw CancellationException()))
    }

    fun hasRecord() = file.exists()
    fun sessionKey(): String? = read()?.key
    fun cookies(): List<String>? = read()?.cookies
    fun hasPassword(): Boolean = read()?.credentials != null

    fun clear() = synchronized(lock) {
        Files.deleteIfExists(pending.toPath())
        Files.deleteIfExists(file.toPath())
        revision = Any()
    }

    private fun read(): Session? = synchronized(lock) {
        if (file.length() !in 1L..MAX_BYTES) return null
        try {
            val parts = open(file.readText()).split('\u0000')
            val count = StudyWebClient.slots.size + 1
            require(parts.size == count || parts.size == count + 2)
            val key = UUID.fromString(parts.first()).toString()
            require(key == parts.first())
            val credentials = if (parts.size == count) null else StudyCredentials(parts[count], parts[count + 1])
            Session(key, parts.subList(1, count), credentials)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Treat corrupt ciphertext or an unavailable device key as signed out.
            null
        }
    }

    private fun write(session: Session) {
        val payload = buildList {
            add(session.key)
            addAll(session.cookies)
            session.credentials?.let {
                add(it.account)
                add(it.password)
            }
        }.joinToString("\u0000")
        val bytes = try {
            seal(payload).toByteArray()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw IOException()
        }
        if (bytes.size.toLong() !in 1L..MAX_BYTES) throw IOException()
        try {
            pending.outputStream().use {
                it.write(bytes)
                it.fd.sync()
            }
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            revision = Any()
        } finally {
            pending.delete()
        }
    }

    private class Session(val key: String, values: List<String>, val credentials: StudyCredentials?) {
        val cookies = values.toList()

        init {
            require(cookies.size == StudyWebClient.slots.size)
            require(cookies[StudyWebClient.slots.indexOf(StudyEndpoint.COURSES)].isNotBlank())
            require(cookies.all { it.length <= 64 * 1024 && it.all { c -> c in ' '..'~' } })
        }
    }

    /** Bind the exact returned list to its attempt without retaining any password while verifying. */
    private class Candidate(values: List<String>, val revision: Any, val renewal: Boolean) : AbstractList<String>() {
        private val cookies = values.toList()
        override val size get() = cookies.size
        override fun get(index: Int) = cookies[index]
        override fun toString() = "LearningLogin.Candidate"
    }

    companion object {
        private val cipher = DeviceCipher("sdjupocket_dev_learning_v1")
        private const val MAX_BYTES = 512L * 1024L
        private val lock = Any()
        @Volatile private var revision = Any()

        // A different window may sign out while this browser is still open.
        fun webCandidate(): (List<String>) -> List<String>? {
            val expected = revision
            return { values -> if (revision === expected) Candidate(values, expected, renewal = false) else null }
        }
    }
}
