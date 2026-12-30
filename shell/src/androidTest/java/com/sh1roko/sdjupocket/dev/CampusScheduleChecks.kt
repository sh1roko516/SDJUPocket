package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.sdju.CampusConnection
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode

/** Real provider package, fake authenticated gateway. No network or device account is used. */
internal class FixtureCampus(root: java.io.File) : CampusConnection {
    override val records = com.sh1roko.sdjupocket.dev.sdju.campusConnection(root).records
    override suspend fun login(username: String, password: String): (String, String) -> Unit = { _, _ -> }
    override fun forgetLogin(session: String) = Unit

    override suspend fun week(
        profile: String, session: String, params: Map<String, String>, publish: (() -> Unit) -> Unit,
    ): String {
        val first = "2026-2027学年第1学期"
        val second = "2026-2027学年第2学期"
        val spring = params["term"] == second
        val term = if (spring) second else first
        val start = if (spring) "2027-02-22" else "2026-09-07"
        val name = if (spring) "春季实训" else "秋季实训"
        val week = params.getValue("week").toInt()
        val counts = List(18) { "[1,0,0,0,0,0,0]" }.joinToString(",")
        return """{"term":"$term","terms":["$first","$second"],"week":$week,"weeks":18,"start":"$start",
            "counts":[$counts],"catalog":["$name","另一周的课"],
            "lessons":[{"day":1,"context":"$name","slot":1,"span":1,"startTime":"08:30","endTime":"09:15","place":"A101"}]}"""
    }
}

internal suspend fun verifyCampusSchedule(shelf: ExtensionShelf, runtime: ServiceRuntime, adapter: Entry) {
    val inventory = shelf.loginCampus(shelf.load().revision, "fixture", "fixture")
    val page = inventory.byId.getValue("page.schedule")
    val service = inventory.byId.getValue("schedule.service")
    val sid = inventory.school.sessionId
    shelf.allowQuery(adapter, jwglRead, true, sid)
    val trial = SourceTrial(service, "schedule.source@1", adapter, shelf.load().revision)
    shelf.acceptTrial(runtime.trial(trial), false)
    suspend fun frame(input: PageInteraction? = null): ComputeResult.Page {
        val result = runtime.run(page, input)
        check(result is ComputeResult.Page) { result.toString() }
        return result
    }
    suspend fun ComputeResult.Page.tap(id: String, value: String = "") =
        frame(PageInteraction(this, PageEvent(id, value)))
    fun ComputeResult.Page.controls() = content.sections.flatMap { it.nodes }.associateBy { it.id }
    fun ComputeResult.Page.name() = (controls().getValue("grid") as PageNode.Grid).cells.single().label
    val autumn = frame()
    check(autumn.name() == "秋季实训")
    val calendar = autumn.tap("week", "open")
    check((calendar.controls().getValue("term") as PageNode.Menu).options.size == 2)
    val switched = calendar.tap("term", "1")
    check((switched.controls().getValue("calendar") as PageNode.Calendar).start == "2027-02-22")
    val spring = switched.tap("calendar", "4")
    check(spring.name() == "春季实训" && frame().name() == "春季实训")
    check(spring.tap("rules").tap("pick").controls().values.any { it.label == "另一周的课" })
    shelf.allowQuery(adapter, jwglRead, false, sid)
    check(runtime.run(page) == ComputeResult.Failure.SCHOOL_DENIED)
    shelf.useAccount(null)
}
