package com.sh1roko.sdjupocket.dev.sdju

import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicSource
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** Web credentials are session-bound. Offline display data belongs to the profile across logins. */
internal class AcademicBridge(
    private val root: File,
    private val http: () -> OkHttpClient,
    private val seal: (String, String) -> String,
    private val open: (String, String) -> String,
    private val now: () -> Long,
) {
    private val refresh = Mutex()
    private fun credential(session: String) = File(root, "jwgl-web-$session")
    private fun scope(profile: String, session: String) = "academic/web/v1/$profile/$session"

    suspend fun connect(username: String, password: String) =
        JwglAcademicWeb(http()).connect(username, password)

    fun remember(profile: String, session: String, cookies: String) {
        credential(session).replace(seal(cookies, scope(profile, session)))
    }

    fun forget(session: String) {
        Files.deleteIfExists(credential(session).toPath())
    }

    suspend fun query(
        profile: String, session: String, params: Map<String, String>,
        cacheOnly: Boolean, publish: (() -> Unit) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val request = AcademicRequest(params)
        val file = File(File(root, profile), "${request.column}.academic")
        val owner = "academic/data/v1/$profile/${request.column}"

        fun cached(): AcademicColumn? = try {
            if (file.length() in 1L..MAX_CACHE) AcademicColumn.decode(open(file.readText(), owner)) else null
        } catch (_: Exception) {
            null
        }

        if (!request.refresh || cacheOnly) {
            cached()?.let { return@withContext it.page(request, cached = true) }
            if (cacheOnly) throw IOException()
        }

        // Only the online path waits. Concurrent exams and grades may both rotate the same cookie.
        refresh.withLock {
            currentCoroutineContext().ensureActive()
            val previous = cached()
            if (!request.refresh && previous != null) return@withLock previous.page(request, cached = true)
            val login = credential(session)
            val original: String
            val rotated: String?
            val encrypted: String
            val page: String
            try {
                val web = JwglAcademicWeb(http())
                val cookies = try {
                    require(login.length() in 1L..65_536L)
                    original = login.readText()
                    open(original, scope(profile, session)).also(web::restore)
                } catch (_: Exception) {
                    throw LoginRequired()
                }
                val source = SdjuAcademicSource { web }
                // Grades can involve many sequential calls. Leave time for cache fallback
                // and the remaining plugin hops before the isolated service deadline.
                val column = withTimeoutOrNull(20_000L) {
                    if (request.column == "exams") {
                        val exams = source.exams()
                        AcademicColumn.exams(now(), exams)
                    } else {
                        val grades = source.grades()
                        AcademicColumn.grades(now(), grades, previous)
                    }
                } ?: throw IOException()
                page = column.page(request, cached = false)
                rotated = web.snapshot().takeIf { it != cookies }?.let { seal(it, scope(profile, session)) }
                encrypted = seal(column.encode(), owner)
                require(encrypted.length <= MAX_CACHE)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                val reconnect = failure is LoginRequired
                if (previous == null) {
                    if (reconnect) throw LoginRequired()
                    throw IOException()
                }
                val warning = if (reconnect) "请重新连接教务网页，当前显示本地记录"
                    else "未能刷新教务数据，当前显示本地记录"
                return@withLock previous.page(request, cached = true, warning)
            }

            // No network or projection errors can be confused with rejection by the host guard.
            currentCoroutineContext().ensureActive()
            publish {
                if (!login.isFile || login.readText() != original) throw LoginRequired()
                if (rotated != null) login.replace(rotated)
                file.replace(encrypted)
            }
            page
        }
    }

    private companion object {
        const val MAX_CACHE = 4_000_000L
    }
}
