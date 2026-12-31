package com.sh1roko.sdjupocket.dev.sdju

import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleFormat
import com.sh1roko.sdjupocket.adapters.sdju.schedule.SdjuScheduleSource
import com.sh1roko.sdjupocket.core.network.handleNetworkDenial
import com.sh1roko.sdjupocket.core.storage.DeviceCipher
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.CasException
import com.sh1roko.sdjupocket.data.model.ScheduleAuthExpiredException
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.SchoolScheduleError
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.data.remote.cas.CasClient
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglClient
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.YearMonth
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/** Binary service snapshots have a separate authenticated namespace from terms and login credentials. */
interface ProtectedRecords {
    fun protect(snapshot: ByteArray): ByteArray
    fun restore(envelope: ByteArray): ByteArray
}

/** The host receives only opaque credential publishers and bounded display projections. */
interface CampusConnection {
    val records: ProtectedRecords
    suspend fun login(username: String, password: String): (profile: String, session: String) -> Unit
    suspend fun connectAcademic(username: String, password: String): (profile: String, session: String) -> Unit =
        throw LoginProblem("教务网页暂不可用")
    fun forgetLogin(session: String)
    suspend fun academic(
        profile: String,
        session: String,
        params: Map<String, String>,
        cacheOnly: Boolean = false,
        publish: (() -> Unit) -> Unit,
    ): String = throw LoginRequired()
    suspend fun week(
        profile: String,
        session: String,
        params: Map<String, String>,
        cacheOnly: Boolean = false,
        publish: (() -> Unit) -> Unit,
    ): String
}

class LoginProblem(val hint: String) : Exception()
class LoginRequired : Exception()
class SemesterUnavailable : Exception()

fun campusConnection(root: File): CampusConnection {
    val cipher = DeviceCipher("sdjupocket.dev.sdju.v1")
    val http by lazy {
        OkHttpClient.Builder()
            .handleNetworkDenial()
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(18, TimeUnit.SECONDS)
            .build()
    }
    val client by lazy { JwglClient(CasClient(http), http) }
    return SdjuConnection(
        root,
        authenticate = { name, password -> client.fetchIdToken(name, password) },
        fetch = { token, month -> client.fetchSchedulesRaw(token, month) },
        seal = cipher::seal,
        open = cipher::open,
        academicHttp = { http },
    )
}

internal class SdjuConnection(
    private val root: File,
    private val authenticate: suspend (String, String) -> String,
    private val fetch: suspend (String, YearMonth) -> String,
    private val seal: (String, String) -> String,
    private val open: (String, String) -> String,
    private val now: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = { LocalDate.now(campusTimeZone) },
    academicHttp: () -> OkHttpClient = { error("Missing academic transport") },
) : CampusConnection {
    private val academics = AcademicBridge(root, academicHttp, seal, open, now)

    override val records = object : ProtectedRecords {
        private val scope = "services/snapshot/v2"

        override fun protect(snapshot: ByteArray) =
            seal(Base64.getEncoder().encodeToString(snapshot), scope).encodeToByteArray()

        override fun restore(envelope: ByteArray): ByteArray = Base64.getDecoder().decode(
            open(envelope.decodeToString(throwOnInvalidSequence = true), scope),
        )
    }

    override suspend fun login(username: String, password: String): (String, String) -> Unit {
        val token = authenticateSafely(username, password, authenticate)
        // A failed or superseded login never replaces another account's credentials.
        return { profile, session -> credential(session).replace(seal(token, "$profile/$session")) }
    }

    override suspend fun connectAcademic(username: String, password: String): (String, String) -> Unit {
        val cookies = authenticateSafely(username, password, academics::connect)
        return { profile, session -> academics.remember(profile, session, cookies) }
    }

    override suspend fun academic(
        profile: String, session: String, params: Map<String, String>,
        cacheOnly: Boolean, publish: (() -> Unit) -> Unit,
    ): String = academics.query(profile, session, params, cacheOnly, publish)

    private suspend fun authenticateSafely(
        username: String, password: String, attempt: suspend (String, String) -> String,
    ): String {
        if (username.isBlank() || username.length > 80 || password.isBlank() || password.length > 256) {
            throw LoginProblem("请检查学号和密码")
        }
        return try {
            attempt(username, password)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (invalid: CasException) {
            throw LoginProblem(invalid.message ?: "统一认证未通过")
        } catch (_: Exception) {
            throw LoginProblem("未能登录教务系统，请检查校园网络后重试")
        }
    }

    private fun credential(session: String) = File(root, "jwgl-token-$session")

    override fun forgetLogin(session: String) {
        try {
            Files.deleteIfExists(credential(session).toPath())
        } finally {
            academics.forget(session)
        }
    }

    override suspend fun week(
        profile: String, session: String, params: Map<String, String>,
        cacheOnly: Boolean, publish: (() -> Unit) -> Unit,
    ): String {
        require(params.keys == setOf("week", "term", "refresh"))
        val week = params.getValue("week").toInt()
        require(week in 1..30 && week.toString() == params.getValue("week"))
        val refresh = when (params.getValue("refresh")) {
            "0" -> false
            "1" -> true
            else -> throw IllegalArgumentException()
        }
        val date = today()
        val folder = File(root, profile)
        val keys = folder.list().orEmpty().mapNotNull { it.removeSuffix(".term").takeIf { key -> "$key.term" == it } }
        val choices = AcademicTerm.choices(date, keys).take(20)
        val term = params.getValue("term").let { label ->
            if (label.isEmpty()) AcademicTerm.current(date)
            else choices.singleOrNull { it.fullLabel == label } ?: throw SemesterUnavailable()
        }
        val file = File(folder, "${term.key}.term")
        val owner = "$profile/${term.key}"
        if (!refresh && file.isFile) {
            val cached = try {
                require(file.length() in 1L..2_000_000L)
                val payload = open(file.readText(), owner)
                // Dev 46 stored just the timetable JSON. Do not infer a fetch time from
                // reading or moving that file. New snapshots authenticate both fields.
                val stamp = payload.substringBefore('\n', "").toLongOrNull()
                val data = if (stamp == null) payload else payload.substringAfter('\n')
                SdjuScheduleFormat.decode(term, data) to stamp
            } catch (_: Exception) {
                null
            }
            if (cached != null) return cached.first.project(term, week, choices, cached.second)
        }
        // Prefetch is read-only even if a provider explicitly asks for a refresh.
        if (cacheOnly) throw IOException("No local timetable")
        val token = try {
            val login = credential(session)
            require(login.length() in 1L..65_536L)
            open(login.readText(), "$profile/$session")
        } catch (_: Exception) {
            throw LoginRequired()
        }
        val doc = try {
            SdjuScheduleSource { month -> fetch(token, month) }.fetch(term)
        } catch (_: ScheduleAuthExpiredException) {
            // Keep the signed-in local profile and its offline term even if the JWT expires.
            throw LoginRequired()
        } catch (_: SchoolScheduleError) {
            throw SemesterUnavailable()
        }
        val updatedAt = now()
        val result = doc.index.project(term, week, choices, updatedAt)
        val compact = SdjuScheduleFormat.compactLegacy(term, doc.payload)
        if (compact != null) {
            val encrypted = seal("$updatedAt\n$compact", owner)
            currentCoroutineContext().ensureActive()
            publish { file.replace(encrypted) }
        }
        return result
    }
}

// Normalize display labels only. The source document and the cached term retain their originals.
private val spacing = Regex("""[\s\p{Z}]+""")
private fun String.displayLabel() = replace(spacing, " ").trim()

private fun ScheduleIndex.project(
    term: AcademicTerm, week: Int, choices: List<AcademicTerm>, updatedAt: Long?,
): String {
    if (week !in 1..totalWeeks || totalWeeks > 30) throw SemesterUnavailable()
    val lessons = JSONArray()
    val counts = JSONArray()
    for (number in 1..totalWeeks) {
        val row = JSONArray()
        for (date in semester.datesOf(number)) {
            val day = entriesOn(date.toString()).filter { it.weekIndex == number }
            row.put(day.size)
            if (number == week) for (course in day) {
                val lesson = JSONObject().put("day", date.dayOfWeek.value)
                    .put("context", course.name.displayLabel()).put("place", course.place.displayLabel())
                    .put("slot", course.slot).put("span", course.span)
                if (course.startTime < course.endTime &&
                    (course.startTime != calendar.slots[course.slot - 1].first ||
                        course.endTime != calendar.slots[course.slot + course.span - 2].second)
                ) lesson.put("startTime", course.startTime).put("endTime", course.endTime)
                lessons.put(lesson)
            }
        }
        counts.put(row)
    }
    val reply = JSONObject().put("term", term.fullLabel)
        .put("terms", JSONArray(choices.map { it.fullLabel }))
        .put("week", week).put("weeks", totalWeeks)
        .put("start", semester.firstMonday.toString())
        .put("counts", counts).put("lessons", lessons)
    if (updatedAt != null) reply.put("updatedAt", updatedAt)
    val catalog = courseNames().map { it.displayLabel() }.distinct()
    if (catalog.size <= 100 && catalog.all { it.length in 1..80 }) {
        val names = JSONArray(catalog)
        // The school projection is quoted once by the service bridge. Keep the optional
        // list within the envelope even for labels containing escaped punctuation.
        reply.put("catalog", names)
        if (JSONObject.quote(reply.toString()).encodeToByteArray().size > 32 * 1024 - 128) reply.remove("catalog")
    }
    return reply.toString()
}

internal fun File.replace(value: String) {
    val folder = requireNotNull(parentFile)
    check(folder.isDirectory || folder.mkdirs())
    val pending = File(folder, "$name.pending")
    try {
        pending.outputStream().use {
            it.write(value.encodeToByteArray())
            it.fd.sync()
        }
        Files.move(pending.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        pending.delete()
    }
}
