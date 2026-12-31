package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.sdju.CampusConnection
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode

/** Real provider package, fake authenticated gateway. No network or device account is used. */
internal class FixtureCampus(root: java.io.File) : CampusConnection {
    var network = 0
    var offlineMiss = false
    var academicLogins = 0
    var academicWrites = 0
    private var connected: Pair<String, String>? = null
    override suspend fun connectAcademic(username: String, password: String): (String, String) -> Unit {
        academicLogins++
        return { profile, session -> connected = profile to session }
    }

    override suspend fun academic(
        profile: String, session: String, params: Map<String, String>, cacheOnly: Boolean, publish: (() -> Unit) -> Unit,
    ): String {
        if (connected != (profile to session)) throw com.sh1roko.sdjupocket.dev.sdju.LoginRequired()
        val data = com.sh1roko.sdjupocket.dev.sdju.demoAcademicRecords("a", params, 1_800_000_000_000L)
        if (!cacheOnly) publish { academicWrites++ }
        return data
    }
    override val records = com.sh1roko.sdjupocket.dev.sdju.campusConnection(root).records
    override suspend fun login(username: String, password: String): (String, String) -> Unit = { _, _ -> }
    override fun forgetLogin(session: String) = Unit

    override suspend fun week(
        profile: String, session: String, params: Map<String, String>, cacheOnly: Boolean, publish: (() -> Unit) -> Unit,
    ): String {
        if (cacheOnly) {
            check(params["refresh"] == "0")
            if (offlineMiss) throw java.io.IOException("No term cache")
        } else if (params["refresh"] == "1") network++
        val first = "2026-2027学年第1学期"
        val second = "2026-2027学年第2学期"
        val spring = params["term"] == second
        val term = if (spring) second else first
        val start = if (spring) "2027-02-22" else "2026-09-07"
        val name = if (spring) "春季实训" else "秋季实训"
        val week = params.getValue("week").toInt()
        val counts = List(18) { if (spring && it == 1) "[5,5,5,5,5,5,5]" else "[1,0,0,0,0,0,0]" }.joinToString(",")
        val lessons = if (spring && week == 2) {
            (0 until 35).joinToString(",") {
                """{"day":${it / 5 + 1},"context":"${"课程".repeat(12)}$it","slot":${it % 5 + 1},"span":1,"place":"教学楼 A101"}"""
            }.also { check(it.encodeToByteArray().size > 4096) }
        } else """{"day":1,"context":"$name","slot":1,"span":1,"startTime":"08:30","endTime":"09:15","place":"A101"}"""
        return """{"term":"$term","terms":["$first","$second"],"week":$week,"weeks":18,"start":"$start",
            "counts":[$counts],"catalog":["$name","另一周的课"],
            "updatedAt":1798673840000,"lessons":[$lessons]}"""
    }
}

internal suspend fun verifyCampusSchedule(
    shelf: ExtensionShelf, runtime: ServiceRuntime, adapter: Entry, gateway: FixtureCampus,
) {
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
    check(spring.name() == "春季实训")
    val reopened = frame()
    check((reopened.controls().getValue("week") as PageNode.Pager).hint.contains("第二学期"))
    check(spring.controls().getValue("notice").label.contains("更新于"))
    check(spring.tap("rules").tap("pick").controls().values.any { it.label == "另一周的课" })
    val full = spring.tap("week", "open").tap("calendar", "2")
    check((full.controls().getValue("grid") as PageNode.Grid).cells.size == 35)
    val subscribed = shelf.subscribe(page, true, shelf.load().revision)
    val card = ServiceSubscription.Overview(page, subscribed.revision)
    val monday = java.time.Instant.parse("2027-02-22T00:00:00Z").toEpochMilli()
    suspend fun lessons(date: Long, manual: Boolean = false): OverviewCard {
        val result = runtime.read(card, manual, date)
        check(result is Reading.Ready) { "overview: $result" }
        return result.value
    }
    gateway.network = 0
    val firstDay = lessons(monday)
    check(firstDay.rows.single().title == "春季实训" && firstDay.rows.single().label == "08:30")
    check(firstDay.updatedAt == 1798673840000L && gateway.network == 0)
    gateway.offlineMiss = true
    check(lessons(monday).rows.single().title == "春季实训")
    check(frame().name() == "春季实训")
    gateway.offlineMiss = false
    check(lessons(monday + 7 * 86_400_000L, manual = true).rows.size == 5)
    check(gateway.network == 1)

    // Desktop and reminder grants do not require a foreground card. Exercise the real
    // packages and isolated provider chain at a deterministic campus date.
    shelf.subscribe(page, false, subscribed.revision)
    shelf.setSurface(page, Surface.WIDGET, true, 0, shelf.load().revision)
    val active = shelf.setSurface(page, Surface.REMINDERS, true, 10, shelf.load().revision)
    check(active.overview.isEmpty())
    val widget = ServiceSubscription.Widget(page, active.revision)
    val alarms = ServiceSubscription.Reminders(page, active.revision)
    val home = runtime.read(widget, now = monday)
    check(home is Reading.Ready && home.value == firstDay) { "widget: $home" }
    val record = runtime.read(alarms, now = monday)
    check(record is Reading.Ready && record.value.single().let {
        it.title == "春季实训" && it.at == monday + 30 * 60_000L && it.detail?.contains("A101") == true
    }) { "events: $record" }
    val sunday = monday + 13 * 86_400_000L + 6 * 3_600_000L
    val across = runtime.read(alarms, now = sunday)
    check(across is Reading.Ready && across.value.any { it.title == "春季实训" }) { "cross week: $across" }
    check(gateway.network == 1)
    shelf.allowQuery(adapter, jwglRead, false, sid)
    check(shelf.load().surfaces.empty && runtime.read(alarms) is Reading.Failed && runtime.read(widget) is Reading.Failed)
    check(shelf.load().overview.isEmpty() && runtime.read(card) is Reading.Failed)
    check(runtime.run(page) == ComputeResult.Failure.SCHOOL_DENIED)
    shelf.useAccount(null)
}
