package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.sdju.LoginProblem
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode

internal suspend fun verifyAcademic(
    shelf: ExtensionShelf, runtime: ServiceRuntime, gateway: FixtureCampus, install: (String) -> Entry,
) {
    val page = install("page.academic")
    val service = install("academic.service")
    val demo = install("academic.sdju")
    val campus = install("academic.jwgl")
    suspend fun bind(consumer: Entry, key: String, candidate: Entry) {
        val trial = runtime.trial(SourceTrial(consumer, key, candidate, shelf.load().revision))
        shelf.acceptTrial(trial, false)
    }
    suspend fun frame(event: PageInteraction? = null): ComputeResult.Page {
        val result = runtime.run(page, event)
        check(result is ComputeResult.Page) { "academic ${event?.event?.target}: $result" }
        return result
    }
    suspend fun ComputeResult.Page.tap(id: String, value: String = "") =
        frame(PageInteraction(this, PageEvent(id, value)))
    fun ComputeResult.Page.nodes() = content.sections.flatMap { it.nodes }.associateBy { it.id }
    fun ComputeResult.Page.record(id: String) = nodes().getValue(id) as PageNode.Record

    val session = shelf.useAccount("a").school.sessionId
    check(shelf.load().schoolStatus(campus) == SchoolStatus.SIGN_IN)
    shelf.allowQuery(demo, demoAcademicRead, true, session)
    bind(service, "academic.source@1", demo)
    bind(page, "academic.records@1", service)
    val exams = frame()
    check(exams.record("row_0").label == "高等数学")
    val detail = exams.tap("detail_0")
    check(detail.content.back && detail.content.title == "考试明细")
    val previous = detail.tap("@back").tap("group_1")
    check(previous.record("row_0").label == "大学英语")
    val grades = previous.tap("column", "1")
    check(grades.record("summary").badge == "GPA 3.77") { grades.record("summary").badge }
    val next = grades.tap("next")
    check(next.record("summary") == grades.record("summary"))
    check(next.record("row_0").label == "电子技术基础")
    val retained = next.tap("column", "0").tap("column", "1")
    check(retained.record("row_0") == next.record("row_0"))
    check(retained.tap("previous").tap("refresh").record("row_0").label == "工程制图")

    val other = shelf.useAccount("b").school.sessionId
    check(runtime.run(page) == ComputeResult.Failure.SCHOOL_DENIED)
    shelf.allowQuery(demo, demoAcademicRead, true, other)
    check("row_0" !in frame().nodes())

    val real = shelf.loginCampus(shelf.load().revision, "fixture", "fixture")
    val sid = real.school.sessionId
    val timetable = real.byId.getValue("schedule.jwgl")
    shelf.allowQuery(timetable, jwglRead, true, sid)
    check(shelf.load().schoolStatus(campus) == SchoolStatus.GRANT)
    shelf.allowQuery(campus, academicRead, true, sid)
    val revision = shelf.load().revision
    check(runCatching { shelf.connectAcademic(revision, "other", "fixture") }.exceptionOrNull() is LoginProblem)
    check(gateway.academicLogins == 0)
    val failure = runCatching { bind(service, "academic.source@1", campus) }.exceptionOrNull()
    check(failure is SchoolTrialFailure && failure.failure == ComputeResult.Failure.SCHOOL_REAUTH) { "$failure" }
    val linked = shelf.connectAcademic(revision, "fixture", "fixture")
    check(gateway.academicLogins == 1 && linked.school.sessionId == sid && linked.school.queriesGranted(timetable))
    bind(service, "academic.source@1", campus)
    check(gateway.academicWrites == 0)
    check(frame().record("row_0").label == "高等数学" && gateway.academicWrites > 0)
    shelf.allowQuery(campus, academicRead, false, sid)
    check(runtime.run(page) == ComputeResult.Failure.SCHOOL_DENIED && shelf.load().school.queriesGranted(timetable))
    shelf.useAccount(null)
}
