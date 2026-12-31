package com.sh1roko.sdjupocket.dev

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Explicitly invoked on a test device. Never shipped in either application APK. */
class ComputeChecks : Instrumentation() {
    private var checkNotices = false

    override fun onCreate(arguments: Bundle?) {
        checkNotices = arguments?.getString("localNotices") == "1"
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val checks = mutableListOf<String>()
        val output = Bundle()
        var current = "initialization"
        try {
            runBlocking {
                suspend fun invoke(source: String): ComputeResult = ComputeRunner.run(targetContext,
                    Computation(source.encodeToByteArray(), """{"name":"学校🎓"}""".encodeToByteArray()))
                suspend fun expect(name: String, script: String, expected: ComputeResult) {
                    current = name
                    val result = invoke(script)
                    check(result == expected) { (result as? ComputeResult.Failure)?.name ?: "unexpected text" }
                    checks.add(name)
                }
                val ok = "export function compute(s){return s.name + (2+3)}"
                val answer = ComputeResult.Text("学校🎓5")
                expect("unicode", ok, answer)
                expect("no host APIs", """
                    export function compute() {
                        globalThis.marker = 42;
                        return [typeof fetch,typeof std,typeof os,typeof require,typeof Java].join(',');
                    }
                """, ComputeResult.Text(List(5) { "undefined" }.joinToString(",")))
                expect("fresh global", "export function compute(){return typeof globalThis.marker}",
                    ComputeResult.Text("undefined"))
                expect("loop", "export function compute(){while(true){}}", ComputeResult.Failure.TIMEOUT)
                expect("after loop", ok, answer)
                expect("memory", "export function compute(){return 'x'.repeat(20 * 1024 * 1024)}",
                    ComputeResult.Failure.LIMIT)
                expect("after memory", ok, answer)
                expect("exact output", "export function compute(){return '🎓'.repeat(1024)}",
                    ComputeResult.Text("🎓".repeat(1024)))
                expect("output cap", "export function compute(){return 'x'.repeat(4097)}",
                    ComputeResult.Failure.CONTRACT)
                expect("promise", "export async function compute(){return 'x'}", ComputeResult.Failure.CONTRACT)
                expect("missing export", "const value=1", ComputeResult.Failure.CONTRACT)
                expect("exception", "export function compute(){throw Error('do not forward')}",
                    ComputeResult.Failure.SCRIPT)
                expect("no imports", "import 'os';export function compute(){return 'x'}", ComputeResult.Failure.SCRIPT)
                current = "cancellation"
                check(withTimeoutOrNull(125L) { invoke("export function compute(){while(true){}}") } == null)
                checks.add(current)
                expect("after cancel", ok, answer)
                current = "legacy rebind"
                repeat(3) {
                    val source = "export function compute() {return 'rebound'}"
                    val input = Computation(source.encodeToByteArray(), "{}".encodeToByteArray())
                    check(ComputeRunner.run(targetContext, input, legacyBinding = true) == ComputeResult.Text("rebound"))
                }
                checks.add(current)

                current = "promise bridge"
                val asyncScript = """
                    export async function invoke(input, exchange) {
                        const next = await Promise.resolve(input.name)
                        const reply = await Promise.resolve(JSON.parse(exchange('{"op":"get","key":"test"}')))
                        return next + reply.value
                    }
                """.trimIndent()
                suspend fun service(source: String, bridge: suspend (ByteArray) -> ByteArray) =
                    ComputeRunner.run(targetContext, Computation(source.encodeToByteArray(),
                        """{"name":"学校🎓"}""".encodeToByteArray()), exchange = bridge)
                check(service(asyncScript) {
                    check(it.decodeToString() == """{"op":"get","key":"test"}""")
                    kotlinx.coroutines.delay(510L)
                    """{"ok":true,"value":"5"}""".encodeToByteArray()
                } == answer)
                checks.add(current)
                current = "escaped bridge payload"
                val frame = quoteJson("\n".repeat(2048)).encodeToByteArray()
                check(service("""export function invoke(input, exchange) {
                    const response = exchange('"' + '\\u000a'.repeat(2048) + '"')
                    return JSON.parse(response).length.toString()
                }""") {
                    check(it.contentEquals(frame))
                    frame
                } == ComputeResult.Text("2048"))
                checks.add(current)
                current = "promise bounds"
                check(service("export function invoke(){ return new Promise(() => {}) }") { byteArrayOf() }
                    == ComputeResult.Failure.CONTRACT)
                check(service("export async function invoke(){while(true) await Promise.resolve()}") { byteArrayOf() }
                    == ComputeResult.Failure.LIMIT)
                checks.add(current)
                current = "bridge cancel"
                check(withTimeoutOrNull(300L) {
                    service(asyncScript) { kotlinx.coroutines.delay(2_000L); byteArrayOf() }
                } == null)
                checks.add(current)
                current = "isolated service and storage"
                val root = java.nio.file.Files.createTempDirectory(targetContext.cacheDir.toPath(), "bridge").toFile()
                try {
                    val pin = targetContext.assets.open("examples/school.sdju.sdplugin")
                        .use(Preview::read).entry.digest
                    val local = object : LearningConnection {
                        var signedIn = false
                        var hasExams = false
                        var noCache = false
                        val now = System.currentTimeMillis()
                        var lastOrder: String? = null
                        var lastFilter: String? = null
                        override fun current() = if (!signedIn) null else LearningFeed(
                            "fixture", true, now.takeUnless { noCache }, true,
                            reminders = listOf(ChaoxingDeadline("a".repeat(64), now + 3_600_000L)),
                        ) { section, _, order, filter, now ->
                            if (section == "assignments") {
                                lastOrder = order
                                lastFilter = filter
                            }
                            when (section) {
                                "exams" -> """{"status":"ok","count":1,"items":[{"title":"期末","course":"示例课程","time":"明天","status":"待考"}],"next":null}"""
                                "summary" -> if (hasExams) {
                                    """{"fetchedAt":$now,"courses":{"status":"ok","count":1},"assignments":{"status":"ok","count":1},"exams":{"status":"ok","count":1}}"""
                                } else """{"fetchedAt":1800000000000,"courses":{"status":"ok","count":1},"assignments":{"status":"ok","count":1},"exams":{"status":"unavailable","count":null}}"""
                                "courses" -> """{"status":"ok","count":1,"items":[{"id":"a","name":"示例课程"}],"next":null}"""
                                "assignments" -> """{"status":"ok","count":1,"items":[{"title":"练习","course":"示例课程","courseId":"a","deadline":${now + 3_600_000L},"approximateDeadline":false}],"next":null}"""
                                else -> error("unexpected query")
                            }
                        }
                        override suspend fun prepare(submission: LearningSubmission?): () -> Unit = error("offline")
                        override fun clear() { signedIn = false }
                    }
                    val campusFixture = FixtureCampus(root)
                    val shelf = ExtensionShelf(root, pin, learning = local, campus = campusFixture)
                    fun install(name: String) = targetContext.assets.open("examples/$name.sdplugin")
                        .use(Preview::read).also { shelf.install(it) }.entry
                    val owner = install("demo.planner")
                    val library = install("demo.library")
                    val runtime = ServiceRuntime(shelf) { bytes, depth, bridge ->
                        ComputeRunner.run(targetContext, bytes, depth = depth, exchange = bridge)
                    }
                    val capability = "demo.books.read@1"
                    check(runtime.run(owner) == ComputeResult.Failure.SOURCE)
                    shelf.select(owner, capability, library)
                    val first = runtime.run(owner)
                    check(first is ComputeResult.Text && first.value.contains("累计阅读 20 页")) { first.toString() }
                    checks.add(current)
                    current = "revoke and recover"
                    shelf.select(owner, capability, null)
                    check(runtime.run(owner) == ComputeResult.Failure.SOURCE)
                    shelf.select(owner, capability, library)
                    val second = runtime.run(owner)
                    check(second is ComputeResult.Text && second.value.contains("累计阅读 40 页"))
                    checks.add(current)
                    current = "school session grant"
                    install(DEMO_ADAPTER)
                    val query = install("demo.enrolments")
                    check(runtime.run(query) == ComputeResult.Failure.SCHOOL_EXPIRED)
                    fun permit(allow: Boolean = true) {
                        shelf.allowQuery(query, enrolments, allow, shelf.load().school.sessionId)
                    }
                    shelf.useAccount("a")
                    check(runtime.run(query) == ComputeResult.Failure.SCHOOL_DENIED)
                    permit()
                    suspend fun expectCourses(summary: String) {
                        val result = runtime.run(query)
                        check(result is ComputeResult.Text && result.value.contains(summary)) { result.toString() }
                    }
                    expectCourses("合计 9 学分")
                    checks.add(current)
                    current = "school switch and empty term"
                    shelf.useAccount("b")
                    check(runtime.run(query) == ComputeResult.Failure.SCHOOL_DENIED)
                    permit()
                    expectCourses("合计 5 学分")
                    shelf.setValue(query, "term", "春季学期")
                    expectCourses("本学期暂无课程")
                    checks.add(current)
                    current = "school revoke and logout"
                    permit(false)
                    check(runtime.run(query) == ComputeResult.Failure.SCHOOL_DENIED)
                    shelf.useAccount(null)
                    check(runtime.run(query) == ComputeResult.Failure.SCHOOL_EXPIRED)
                    checks.add(current)
                    current = "page first render"
                    val page = install("demo.checklist")
                    suspend fun render(interaction: PageInteraction? = null): ComputeResult.Page {
                        val result = runtime.run(page, interaction)
                        check(result is ComputeResult.Page) { result.toString() }
                        return result
                    }
                    fun ComputeResult.Page.nodes() = content.sections.flatMap { it.nodes }.associateBy { it.id }
                    val initial = render()
                    check((initial.nodes().getValue("progress") as PageNode.Progress).value == 0)
                    check(!initial.content.accepts(PageEvent("reset", "")))
                    checks.add(current)
                    current = "page partial update"
                    val checked = render(PageInteraction(initial, PageEvent("preview", "1")))
                    check((checked.nodes().getValue("progress") as PageNode.Progress).value == 33)
                    check(checked.nodes()["review"] === initial.nodes()["review"])
                    check(checked.content.accepts(PageEvent("reset", "")))
                    checks.add(current)
                    current = "page filter and persist"
                    val filtered = render(PageInteraction(checked, PageEvent("filter", "2")))
                    check("preview" in filtered.nodes() && "review" !in filtered.nodes())
                    val reopened = render()
                    check("review" in reopened.nodes() && (reopened.nodes()["preview"] as PageNode.Toggle).checked)
                    checks.add(current)
                    current = "page reset and reopen"
                    render(PageInteraction(reopened, PageEvent("reset", "")))
                    check(!render().content.accepts(PageEvent("reset", "")))
                    checks.add(current)
                    current = "selection read and missing grant"
                    val selection = install("page.selection")
                    val schoolSession = shelf.useAccount("a").school.sessionId
                    fun grant(request: com.sh1roko.sdjupocket.platform.runtime.SessionRequest) {
                        shelf.allowQuery(selection, request, true, schoolSession)
                    }
                    suspend fun courses(interaction: PageInteraction? = null): ComputeResult.Page {
                        val result = runtime.run(selection, interaction)
                        check(result is ComputeResult.Page) { result.toString() }
                        return result
                    }
                    suspend fun ComputeResult.Page.click(id: String, value: String = "") =
                        courses(PageInteraction(this, PageEvent(id, value)))
                    fun ComputeResult.Page.totals() = (nodes().getValue("totals") as PageNode.Metrics).values
                    check(runtime.run(selection) == ComputeResult.Failure.SCHOOL_DENIED)
                    grant(selectionRead)
                    val catalog = courses()
                    check(catalog.totals() == listOf("0", "0", "6"))
                    check(catalog.click("add_m101").proposal?.needsGrant == true)
                    checks.add(current)
                    current = "selection cancel, confirm and requery"
                    grant(selectionAdd)
                    val authorizedCatalog = courses()
                    val cancelled = requireNotNull(authorizedCatalog.click("add_m101").proposal)
                    cancelled.discard()
                    check(runCatching { shelf.confirm(cancelled) }.isFailure)
                    check(courses().totals().first() == "0")
                    val adding = requireNotNull(authorizedCatalog.click("add_m101").proposal)
                    check(adding.course.id == "M101" && adding.request == selectionAdd)
                    shelf.confirm(adding)
                    check(runCatching { shelf.confirm(adding) }.isFailure)
                    check(courses().totals() == listOf("1", "3", "6"))
                    checks.add(current)
                    current = "selection separate drop grant"
                    check(courses().click("tab", "1").click("drop_m101").proposal?.needsGrant == true)
                    grant(selectionDrop)
                    val dropping = requireNotNull(courses().click("tab", "1").click("drop_m101").proposal)
                    check(dropping.request == selectionDrop)
                    shelf.confirm(dropping)
                    check(courses().totals() == listOf("0", "0", "6"))
                    shelf.useAccount(null)
                    checks.add(current)
                    suspend fun verifyScheduleWorkspace() {
                        current = "schedule trial grants"
                        val preview = install("page.schedule")
                        val schedule = install("schedule.service")
                        val personal = install("schedule.local")
                        val campus = install("schedule.sdju")
                        val sourceKey = "schedule.source@1"
                        val serviceKey = "schedule.workspace@1"
                        suspend fun tryInput(consumer: Entry, key: String, candidate: Entry) =
                            runtime.trial(SourceTrial(consumer, key, candidate, shelf.load().revision))
                        suspend fun weekly(click: PageInteraction? = null): ComputeResult.Page {
                            val result = runtime.run(preview, click)
                            check(result is ComputeResult.Page) { result.toString() }
                            if (click == null && (result.nodes()["week"] as? PageNode.Pager)?.index != 1) {
                                val calendar = weekly(PageInteraction(result, PageEvent("week", "open")))
                                return weekly(PageInteraction(calendar, PageEvent("calendar", "1")))
                            }
                            return result
                        }
                        fun ComputeResult.Page.grid() = nodes().getValue("grid") as PageNode.Grid
                        val trial = tryInput(schedule, sourceKey, personal)
                        check("程序设计" in trial.summary && shelf.load().serviceProvider(schedule, sourceKey) == null)
                        shelf.acceptTrial(trial, false)
                        shelf.acceptTrial(tryInput(preview, serviceKey, schedule), false, actions = true)
                        check(weekly().grid().cells.size == 1)
                        checks.add(current)
                        current = "schedule merged weekly service"
                        val sid = shelf.useAccount("a").school.sessionId
                        shelf.allowQuery(campus, scheduleRead, true, sid)
                        val extra = tryInput(schedule, sourceKey, campus)
                        check("高等数学" in extra.summary)
                        shelf.acceptTrial(extra, true)
                        val week = weekly()
                        check(week.content.actions == listOf("refresh", "rules"))
                        check(week.grid().cells.size == 3 && week.grid().presentation == "timetable")
                        check(week.grid().rows.size == 5 && week.grid().columns.size == 7)
                        fun ComputeResult.Page.hasCourse(name: String) =
                            (nodes().getValue("grid") as PageNode.Grid).cells.any { it.label == name }
                        suspend fun ComputeResult.Page.tap(id: String, value: String = "") =
                            weekly(PageInteraction(this, PageEvent(id, value)))
                        check(week.hasCourse("高等数学"))
                        val turn = PageInteraction(week, PageEvent("week", "next"))
                        val candidate = checkNotNull(runtime.prepareTurn(preview, turn))
                        val next = runtime.run(preview, turn, prepared = candidate) as ComputeResult.Page
                        check(next === candidate.page)
                        check(next.grid().cells.size == 2 && (next.nodes()["week"] as PageNode.Pager).index == 2)
                        check(next.hasCourse("大学物理"))
                        checks.add(current)
                        current = "calendar and nested back"
                        val month = week.tap("week", "open")
                        check(month.content.back)
                        check(month.content.title == "教学日历" && month.nodes()["calendar"] is PageNode.Calendar)
                        check(month.tap("calendar", "2").hasCourse("大学物理"))
                        val detail = weekly().tap("grid", "0,0")
                        check(detail.content.back && detail.nodes().getValue("lesson").label == "高等数学")
                        check(detail.tap("@back").hasCourse("高等数学"))
                        checks.add(current)
                        current = "custom lessons and cache"
                        val beforeDeny = shelf.load()
                        shelf.allowActions(preview, serviceKey, schedule, false, beforeDeny.revision)
                        val denied = weekly().tap("grid", "0,1")
                            .tap("save", """["新课","A201","吴老师","2","1","2","1-3"]""")
                        check("允许本地编辑" in denied.nodes().getValue("problem").label)
                        check(!weekly().hasCourse("新课"))
                        shelf.allowActions(preview, serviceKey, schedule, true, shelf.load().revision)
                        val add = weekly().tap("grid", "0,1")
                        check(add.nodes().getValue("save") is PageNode.Form)
                        val saved = add.tap("save", """["新课","A201","吴老师","2","1","2","1-3"]""")
                        check(saved.hasCourse("新课"))
                        val cached = weekly()
                        check(cached.hasCourse("新课") && cached.nodes().getValue("refresh").hint.contains("缓存"))
                        check(cached.tap("week", "next").hasCourse("新课"))
                        checks.add(current)
                        current = "rule persistence across source changes"
                        shelf.reviseSources(schedule, sourceKey, listOf(personal.ref()), shelf.load().revision)
                        check(weekly().hasCourse("新课") && !weekly().hasCourse("高等数学"))
                        shelf.acceptTrial(tryInput(schedule, sourceKey, campus), true)
                        check(weekly().hasCourse("新课") && weekly().hasCourse("高等数学"))
                        checks.add(current)
                        current = "encrypted backup and restore"
                        val savedRules = exportScheduleFixture(targetContext, shelf, schedule)
                        current = "rule management"
                        val rule = weekly().tap("rules").tap("rule_0")
                        rule.tap("delete").tap("confirm")
                        check(!weekly().hasCourse("新课"))
                        current = "encrypted restore and deduplication"
                        restoreScheduleFixture(targetContext, shelf, schedule, savedRules)
                        check(weekly().hasCourse("新课"))
                        weekly().tap("rules").tap("rule_0").tap("delete").tap("confirm")
                        checks.add(current)
                        current = "rule management"
                        val hidden = weekly().tap("grid", "0,0").tap("hide").tap("confirm")
                        check(!hidden.hasCourse("高等数学"))
                        hidden.tap("rules").tap("rule_0").tap("delete").tap("confirm")
                        check(weekly().hasCourse("高等数学"))
                        checks.add(current)
                        current = "schedule priority and revocation"
                        shelf.setValue(schedule, "merge", "false")
                        check(weekly().grid().cells.size == 1)
                        val order = shelf.load()
                        shelf.reviseSources(schedule, sourceKey, order.config(schedule).bindings.getValue(sourceKey).reversed(), order.revision)
                        check(weekly().grid().cells.size == 2)
                        shelf.allowQuery(campus, scheduleRead, false, sid)
                        check(runtime.run(preview) == ComputeResult.Failure.SCHOOL_DENIED)
                        val other = shelf.useAccount("b").school.sessionId
                        shelf.allowQuery(campus, scheduleRead, true, other)
                        check(weekly().hasCourse("工程制图"))
                        shelf.useAccount(null)
                        checks.add(current)
                    }
                    verifyScheduleWorkspace()
                    current = "campus term, overview, widget, reminders across weeks, revocation"
                    verifyCampusSchedule(shelf, runtime, install("schedule.jwgl"), campusFixture)
                    checks.add(current)
                    current = "academic grants, exam details, GPA across pages and identity checks"
                    verifyAcademic(shelf, runtime, campusFixture, ::install)
                    checks.add(current)
                    if (checkNotices) {
                        current = "local notifications and dismissal"
                        verifyLocalNotices(targetContext)
                        checks.add(current)
                    }
                    current = "chaoxing guest and grant"
                    val chaoxing = install("adapter.chaoxing")
                    suspend fun chaoxingFrame(event: PageInteraction? = null): ComputeResult.Page {
                        val result = runtime.run(chaoxing, event)
                        check(result is ComputeResult.Page) { result.toString() }
                        return result
                    }
                    check("setup" in chaoxingFrame().nodes())
                    local.signedIn = true
                    check(runtime.run(chaoxing) == ComputeResult.Failure.LEARNING_DENIED)
                    shelf.allowLearning(chaoxing, true, shelf.load().revision)
                    val summary = chaoxingFrame()
                    check("courses" in summary.nodes() && !summary.content.accepts(PageEvent("exams", "")))
                    checks.add(current)
                    current = "chaoxing preview and revoke"
                    val list = chaoxingFrame(PageInteraction(summary, PageEvent("assignments", "")))
                    check(list.nodes().getValue("row_0").label == "练习")
                    val back = chaoxingFrame(PageInteraction(list, PageEvent("back", "")))
                    check("synced" in back.nodes())
                    val reader = learningReader()
                    shelf.install(reader)
                    val consumer = reader.entry
                    shelf.select(consumer, CHAOXING_RECORDS, chaoxing)
                    check(runtime.run(consumer) == ComputeResult.Failure.LEARNING_DENIED)
                    shelf.allowLearning(consumer, true, shelf.load().revision)
                    val answerPage = runtime.run(consumer)
                    check(answerPage is ComputeResult.Page && answerPage.nodes().getValue("count").label == "课程 1")
                    shelf.allowLearning(chaoxing, false, shelf.load().revision)
                    check(runtime.run(consumer) == ComputeResult.Failure.LEARNING_DENIED)
                    shelf.allowLearning(chaoxing, true, shelf.load().revision)
                    shelf.select(consumer, CHAOXING_RECORDS, null)
                    shelf.select(consumer, CHAOXING_RECORDS, chaoxing)
                    check(runtime.run(consumer) == ComputeResult.Failure.LEARNING_DENIED)
                    checks.add(current)
                    current = "chaoxing page, service and controls"
                    val readerPage = install("page.chaoxing")
                    shelf.select(readerPage, CHAOXING_RECORDS, chaoxing)
                    check(runtime.run(readerPage) == ComputeResult.Failure.LEARNING_DENIED)
                    val authorized = shelf.allowLearning(readerPage, true, shelf.load().revision)
                    suspend fun renderReader(previous: ComputeResult.Page? = null, id: String = "", choice: String = ""): ComputeResult.Page {
                        val result = runtime.run(readerPage, previous?.let { PageInteraction(it, PageEvent(id, choice)) })
                        check(result is ComputeResult.Page) { result.toString() }
                        return result
                    }
                    local.noCache = true
                    check("setup" in renderReader().nodes())
                    local.noCache = false
                    val firstRead = renderReader()
                    check((firstRead.nodes()["totals"] as PageNode.Metrics).values == listOf("1", "1"))
                    val row = firstRead.nodes()["row_0"] as PageNode.Record
                    check(row.label == "练习" && row.tone == "urgent" && row.badge.isNotBlank())
                    val sorted = renderReader(firstRead, "order", "1")
                    val urgent = renderReader(sorted, "urgent", "1")
                    check(local.lastOrder == "course" && local.lastFilter == "urgent")
                    checks.add(current)
                    current = "chaoxing page, refresh, tick and stale timers"
                    val tick = ChaoxingResume(urgent, authorized, refreshed = false)
                    val timed = runtime.run(readerPage, resume = tick) as ComputeResult.Page
                    check((timed.nodes()["urgent"] as PageNode.Toggle).checked)
                    val unavailable = renderReader(timed, "tab", "1")
                    check("message" in unavailable.nodes() && "row_0" !in unavailable.nodes())
                    local.hasExams = true
                    val exams = runtime.run(readerPage, resume = ChaoxingResume(unavailable, authorized, refreshed = true))
                    check(exams is ComputeResult.Page && (exams.nodes()["row_0"] as PageNode.Record).badge == "待考")
                    if (ChaoxingReminders.allowed(targetContext)) {
                        checks.add(current)
                        current = "chaoxing notification and one-time tap"
                        val sandbox = object : android.content.ContextWrapper(targetContext) {
                            override fun getNoBackupFilesDir() = root
                        }
                        val files = ChaoxingReminderStore(java.io.File(root, "extensions-v1").apply { mkdirs() })
                        try {
                            check(ChaoxingReminders.change(sandbox, shelf, authorized, readerPage, null, true))
                            val token = requireNotNull(files.read()).tap
                            check(token.isNotEmpty())
                            ChaoxingReminders.refresh(sandbox, shelf)
                            check(files.read()?.tap == token)
                            fun tap(value: String) = ChaoxingReminders.consume(
                                sandbox, android.content.Intent(CHAOXING_REMINDER_OPEN).putExtra("chaoxingTap", value),
                                shelf, authorized,
                            )
                            check(tap("forged") == null && tap(token) == readerPage && tap(token) == null)
                        } finally {
                            files.clear()
                            ChaoxingReminders.refresh(sandbox, shelf)
                        }
                    }
                    shelf.allowLearning(readerPage, false, shelf.load().revision)
                    check(runtime.run(readerPage, resume = tick) == ComputeResult.Failure.LEARNING_DENIED)
                    shelf.allowLearning(readerPage, true, shelf.load().revision)
                    check(runtime.run(readerPage, resume = tick) == ComputeResult.Failure.STALE)
                    shelf.signOutLearning(shelf.load().revision)
                    check(runtime.run(consumer) == ComputeResult.Failure.LEARNING_DENIED)
                    check("setup" in chaoxingFrame().nodes())
                    checks.add(current)
                } finally {
                    root.deleteRecursively()
                }
            }
            output.putString("passed", checks.joinToString())
            finish(Activity.RESULT_OK, output)
        } catch (error: Throwable) {
            output.putString("passed", checks.joinToString())
            output.putString("failed", "$current · ${error.javaClass.simpleName} ${error.message?.take(80)}")
            finish(Activity.RESULT_CANCELED, output)
        }
    }
}
