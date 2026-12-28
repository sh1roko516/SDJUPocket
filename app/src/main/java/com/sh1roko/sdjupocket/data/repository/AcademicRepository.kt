package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.contracts.academic.AcademicCache
import com.sh1roko.sdjupocket.contracts.academic.AcademicSource
import com.sh1roko.sdjupocket.contracts.academic.AcademicStorage
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import com.sh1roko.sdjupocket.data.local.db.AppDatabase
import com.sh1roko.sdjupocket.data.local.db.academicRows
import com.sh1roko.sdjupocket.data.local.db.saveAcademic
import com.sh1roko.sdjupocket.data.mapping.AcademicSection
import com.sh1roko.sdjupocket.data.remote.jwgl.AcademicError
import com.sh1roko.sdjupocket.data.remote.jwgl.AcademicRecords
import com.sh1roko.sdjupocket.data.remote.jwgl.JwglWeb
import com.sh1roko.sdjupocket.data.remote.jwgl.PlanParser
import com.sh1roko.sdjupocket.data.remote.jwgl.WebExpired
import com.sh1roko.sdjupocket.data.remote.jwgl.value
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Host-only adapter. The reader shares this web session across the active campus account. */
internal class AcademicRepository(
    private val web: JwglWeb,
    private val db: AppDatabase,
    modules: ModuleStore,
) : AcademicSource {
    val storage = AcademicStorage(cache(AcademicSection.Exams), cache(AcademicSection.Grades), cache(AcademicSection.Plan))

    private fun <T : Any> cache(section: AcademicSection<T>) = object : AcademicCache<T> {
        override val revision get() = db.academicRestores.version(web.owner, section.key)
        override suspend fun read() = cached(section)
        override suspend fun save(data: T, fetchedAt: Long, expectedRevision: Long, committed: () -> Unit) {
            save(section, data, fetchedAt, expectedRevision, committed)
        }
    }

    private val activation = modules.admission(Builtin.Academic)
    // Cache reads never wait behind another tab's network request.
    private suspend fun <T : Any> cached(section: AcademicSection<T>) = withContext(Dispatchers.IO) {
        web.checkOwner()
        val id = db.findAccount(web.owner)?.id ?: return@withContext null
        section.restore(db.academicRows(id, section.key)).also { web.checkOwner() }
    }

    private suspend fun <T : Any> save(
        section: AcademicSection<T>, value: T, time: Long, expectedRevision: Long, committed: () -> Unit,
    ) = withContext(Dispatchers.IO) {
        val rows = section.encode(value, time)
        currentCoroutineContext().ensureActive()
        val owner = activation ?: throw kotlinx.coroutines.CancellationException("教务查询已停用")
        web.commit {
            owner.commit {
                coroutineContext.ensureActive()
                if (db.saveAcademic(web.owner, web.ownerName, rows, web::checkOwner, expectedRevision)) committed()
            }
        }
    }

    private val lock = Mutex()
    private var menu: Map<String, String>? = null

    override suspend fun exams() = query("考试信息", "/for-std/exam-arrange") {
        AcademicRecords.exams(web.read(it).doc)
    }

    override suspend fun plan() = query("培养方案完成情况", "/for-std/program-completion-preview") {
        PlanParser.parse(web.read(it).doc)
    }

    override suspend fun grades() = query("我的成绩", "/for-std/grade/sheet") { path ->
        val sheet = AcademicRecords.sheet(web.read(path))
        val base = path.substringBefore('?').trimEnd('/')
        val student = sheet.student
        val referer = webUrl(path)
        val normal = try {
            val ids = JSONObject(web.read("$base/get-not-retake-grade/$student", referer).body)
                .getJSONArray("notRetakeGradeIds")
            (0 until ids.length()).mapTo(mutableSetOf()) { ids.getString(it) }
        } catch (expired: WebExpired) {
            throw expired
        } catch (_: JSONException) {
            emptySet()
        } catch (_: IOException) {
            emptySet()
        }
        val terms = sheet.semesters.map { (id, label) ->
            currentCoroutineContext().ensureActive()
            try {
                val response = web.read("$base/info/$student?semester=$id", referer)
                AcademicRecords.grades(response.body, id, label, normal)
            } catch (expired: WebExpired) {
                throw expired
            } catch (_: IOException) {
                GradeTerm(label, emptyList(), id, "该学期成绩读取失败，请刷新重试")
            } catch (_: JSONException) {
                GradeTerm(label, emptyList(), id, "无法识别该学期成绩，请刷新重试")
            }
        }
        if (terms.isNotEmpty() && terms.all { it.problem != null }) {
            throw AcademicError("未能读取各学期成绩，请稍后刷新")
        }
        terms
    }

    private suspend fun <T> query(title: String, fallback: String, load: suspend (String) -> T): T =
        withContext(Dispatchers.IO) {
            lock.withLock {
                web.checkOwner()
                val cached = menu != null
                suspend fun read(): T {
                    currentCoroutineContext().ensureActive()
                    val paths = menu ?: menuPaths(web.login()).also { menu = it }
                    currentCoroutineContext().ensureActive()
                    val result = load(paths[title] ?: fallback)
                    currentCoroutineContext().ensureActive()
                    web.checkOwner()
                    return result
                }
                try {
                    read()
                } catch (error: WebExpired) {
                    menu = null
                    if (!cached) throw error
                    currentCoroutineContext().ensureActive()
                    read()
                }
            }
        }

    private fun webUrl(path: String) = JwglWeb.ROOT.resolve(path)
        ?: throw AcademicError("无效的教务入口")

    private fun menuPaths(items: JSONArray): Map<String, String> = buildMap {
        fun visit(list: JSONArray) {
            for (i in 0 until list.length()) {
                val item = list.getJSONObject(i)
                val url = JwglWeb.ROOT.resolve(item.value("href"))
                if (url != null && url.host == JwglWeb.ROOT.host && url.isHttps &&
                    url.port == 443 && url.encodedPath.startsWith("/for-std/")) {
                    put(item.value("title"), url.encodedPath)
                }
                item.optJSONArray("children")?.let(::visit)
            }
        }
        visit(items)
    }
}
