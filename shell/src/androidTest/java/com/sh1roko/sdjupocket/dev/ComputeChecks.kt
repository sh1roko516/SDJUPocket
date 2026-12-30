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
    override fun onCreate(arguments: Bundle?) {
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
                        override fun current() = if (!signedIn) null else LearningFeed("fixture", true, 1L, true) { section, _ ->
                            when (section) {
                                "summary" -> """{"fetchedAt":1800000000000,"courses":{"status":"ok","count":1},"assignments":{"status":"ok","count":1},"exams":{"status":"unavailable","count":null}}"""
                                "courses" -> """{"status":"ok","count":1,"items":[{"id":"a","name":"示例课程"}],"next":null}"""
                                "assignments" -> """{"status":"ok","count":1,"items":[{"title":"练习","course":"示例课程","courseId":"a","deadline":1800000000000,"approximateDeadline":false}],"next":null}"""
                                else -> error("unexpected query")
                            }
                        }
                        override suspend fun prepare(submission: LearningSubmission?): () -> Unit = error("offline")
                        override fun clear() { signedIn = false }
                    }
                    val shelf = ExtensionShelf(root, pin, learning = local)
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
                    current = "learning guest and grant"
                    val study = install("adapter.chaoxing")
                    suspend fun studyFrame(event: PageInteraction? = null): ComputeResult.Page {
                        val result = runtime.run(study, event)
                        check(result is ComputeResult.Page) { result.toString() }
                        return result
                    }
                    check("setup" in studyFrame().nodes())
                    local.signedIn = true
                    check(runtime.run(study) == ComputeResult.Failure.LEARNING_DENIED)
                    shelf.allowLearning(study, true, shelf.load().revision)
                    val summary = studyFrame()
                    check("courses" in summary.nodes() && !summary.content.accepts(PageEvent("exams", "")))
                    checks.add(current)
                    current = "study preview and revoke"
                    val list = studyFrame(PageInteraction(summary, PageEvent("assignments", "")))
                    check(list.nodes().getValue("row_0").label == "练习")
                    val back = studyFrame(PageInteraction(list, PageEvent("back", "")))
                    check("synced" in back.nodes())
                    val reader = learningReader()
                    shelf.install(reader)
                    val consumer = reader.entry
                    shelf.select(consumer, STUDY_RECORDS, study)
                    check(runtime.run(consumer) == ComputeResult.Failure.LEARNING_DENIED)
                    shelf.allowLearning(consumer, true, shelf.load().revision)
                    val answerPage = runtime.run(consumer)
                    check(answerPage is ComputeResult.Page && answerPage.nodes().getValue("count").label == "课程 1")
                    shelf.allowLearning(study, false, shelf.load().revision)
                    check(runtime.run(consumer) == ComputeResult.Failure.LEARNING_DENIED)
                    shelf.allowLearning(study, true, shelf.load().revision)
                    shelf.select(consumer, STUDY_RECORDS, null)
                    shelf.select(consumer, STUDY_RECORDS, study)
                    check(runtime.run(consumer) == ComputeResult.Failure.LEARNING_DENIED)
                    shelf.signOutLearning(shelf.load().revision)
                    check(runtime.run(consumer) == ComputeResult.Failure.LEARNING_DENIED)
                    check("setup" in studyFrame().nodes())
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
