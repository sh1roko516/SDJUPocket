package com.sh1roko.sdjupocket.modules

import androidx.compose.runtime.Composable
import com.sh1roko.sdjupocket.school.SchoolService
import com.sh1roko.sdjupocket.school.SchoolServices
import androidx.compose.ui.graphics.vector.ImageVector
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration
import com.sh1roko.sdjupocket.features.map.MapRegistration
import com.sh1roko.sdjupocket.features.map.MapRegistration.View as MapPage
import com.sh1roko.sdjupocket.features.notice.NoticeRegistration
import com.sh1roko.sdjupocket.features.seats.SeatRegistration
import com.sh1roko.sdjupocket.features.seats.SeatRegistration.View as SeatPageRegistration
import com.sh1roko.sdjupocket.features.schedule.ScheduleRegistration
import com.sh1roko.sdjupocket.features.schedule.ScheduleRegistration.View as WeekView
import com.sh1roko.sdjupocket.features.station.StationRegistration
import com.sh1roko.sdjupocket.features.station.StationRegistration.View as StationPage
import com.sh1roko.sdjupocket.features.study.StudyRegistration
import com.sh1roko.sdjupocket.features.study.StudyRegistration.View as StudyViewRegistration
import com.sh1roko.sdjupocket.platform.api.Offer
import com.sh1roko.sdjupocket.platform.api.PocketModule
import com.sh1roko.sdjupocket.platform.api.ReaderPage
import com.sh1roko.sdjupocket.platform.api.Scope
import com.sh1roko.sdjupocket.ui.screen.DadaStyleScreen
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.screen.SeatScreen
import com.sh1roko.sdjupocket.ui.screen.campus.CampusMapScreen
import com.sh1roko.sdjupocket.ui.screen.card.CardScreen
import com.sh1roko.sdjupocket.ui.screen.electricity.ElectricityScreen
import com.sh1roko.sdjupocket.ui.screen.noticeWindow
import com.sh1roko.sdjupocket.ui.screen.station.StationScreen
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabDadaCodeIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.Backup
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.ContactsCircle
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Location
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Store
import top.yukonga.miuix.kmp.icon.extended.Tasks
import top.yukonga.miuix.kmp.icon.extended.Theme
import com.sh1roko.sdjupocket.features.card.CardRegistration
import com.sh1roko.sdjupocket.features.card.CardRegistration.View as CardPage
import com.sh1roko.sdjupocket.features.electricity.ElectricityRegistration
import com.sh1roko.sdjupocket.features.electricity.ElectricityRegistration.View as ElectricityPage

// Typed native adapters are registered alongside metadata. They receive the current screen
// inputs only when composed, never during startup, enumeration or dependency checks.
internal typealias DetailContent = @Composable (active: Boolean, back: () -> Unit) -> Unit

/** Metadata only. Inspecting the catalog must not start a service, create a screen or read an account. */
internal enum class Builtin(
    val id: String,
    val title: String,
    val summary: String,
    // A snapshot may be built on a worker. Resolve the vector only when its row is composed.
    val icon: () -> ImageVector,
    val requires: List<Builtin> = emptyList(),
) {
    Host("host.core", "基础功能", "概览、更多、账号、安全和恢复入口", { MiuixIcons.GridView }),
    Clock("official.clock", "时钟", "概览时间、日期与表盘", { MiuixIcons.Recent }),
    Notice(NoticeRegistration.inbox),
    ScheduleData(ScheduleRegistration.id, ScheduleRegistration.title, ScheduleRegistration.description, { TabStudyIcon }),
    ScheduleView(WeekView.id, WeekView.title, WeekView.description, { TabScheduleIcon }, requires = listOf(ScheduleData)),
    Study(StudyRegistration.id, StudyRegistration.title, StudyRegistration.description, { MiuixIcons.Tasks }),
    StudyView(StudyViewRegistration.id, StudyViewRegistration.title, StudyViewRegistration.description,
        { TabStudyIcon }, requires = listOf(Study)),
    Academic(AcademicRegistration.id, AcademicRegistration.title, AcademicRegistration.description, { MiuixIcons.Notes }),
    Electricity(ElectricityRegistration.id, ElectricityRegistration.title, ElectricityRegistration.description, { ElectricityIcon }),
    ElectricityView(ElectricityPage.id, ElectricityPage.title, ElectricityPage.description,
        { ElectricityIcon }, requires = listOf(Electricity)),
    Card(CardRegistration.id, CardRegistration.title, CardRegistration.description, { MiuixIcons.BankCards }),
    CardView(CardPage.id, CardPage.title, CardPage.description, { MiuixIcons.BankCards }, requires = listOf(Card)),
    Payment("official.card.payment", "达达码", "付款码、支付提示和二维码样式",
        { TabDadaCodeIcon }, requires = listOf(Card)),
    Station(StationRegistration.id, StationRegistration.title, StationRegistration.description, { MiuixIcons.Store }),
    StationView(StationPage.id, StationPage.title, StationPage.description, { MiuixIcons.Store }, requires = listOf(Station)),
    Map(MapRegistration.id, MapRegistration.title, MapRegistration.description, { MiuixIcons.Location }),
    MapView(MapPage.id, MapPage.title, MapPage.description, { MiuixIcons.Location }, requires = listOf(Map)),
    MapLocation("official.map.location", "地图定位", "在校园地图上显示当前位置和朝向",
        { MiuixIcons.Location }, requires = listOf(MapView)),
    Seats(SeatRegistration.id, SeatRegistration.title, SeatRegistration.description, { MiuixIcons.GridView }),
    SeatsView(SeatPageRegistration.id, SeatPageRegistration.title, SeatPageRegistration.description,
        { TabScheduleIcon }, requires = listOf(Seats)),
    SeatBooking("official.seats.booking", "学校预约表单", "在学校页面确认、管理或取消预约",
        { MiuixIcons.Tasks }, requires = listOf(SeatsView));

    constructor(page: ReaderPage<ImageVector, *>) : this(
        page.reader.module.descriptor.id, page.title, page.subtitle, page.icon,
    )

    val pages get() = catalog.pages.filter { it.owner == this }
    val cards get() = catalog.cards.filter { it.owner == this }
    val settings get() = catalog.settings.filter { it.owner == this }
    val actions get() = catalog.actions.filter { it.owner == this }
    val tasks get() = catalog.tasks.filter { it.owner == this }
    val services get() = catalog.services.filter { it.owner == this }
    val widgets: List<String> get() = when (this) {
        ScheduleData -> ScheduleRegistration.widgets
        Electricity -> listOf("宿舍电量")
        else -> emptyList()
    }
}

internal data class Contribution(
    val owner: Builtin,
    val id: String,
    val title: String,
    val legacy: String? = null,
)

internal data class MoreEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val destination: Destination,
    val icon: () -> ImageVector,
)

private enum class Section(val label: String) {
    School("学校事务"), Life("生活服务"), Personal("个性化"), App("账号与应用")
}

private data class Row(val section: Section, val order: Int, val entry: MoreEntry)

/** Both names are indexed for old navigation and backup records. An alias may not mask another ID. */
internal fun contributionIndex(values: List<Contribution>): Map<String, Contribution> = buildMap {
    for (value in values) {
        require(value.id.isNotBlank() && put(value.id, value) == null) { "Duplicate ID: ${value.id}" }
        value.legacy?.let {
            require(it.isNotBlank() && put(it, value) == null) { "Duplicate alias: $it" }
        }
    }
}

private class Catalog {
    val tabs = mutableListOf<Contribution>()
    val pages = mutableListOf<Contribution>()
    val cards = mutableListOf<Contribution>()
    val settings = mutableListOf<Contribution>()
    val actions = mutableListOf<Contribution>()
    val tasks = mutableListOf<Contribution>()
    val services = mutableListOf<Contribution>()
    val rows = mutableListOf<Row>()
    val details = mutableMapOf<Destination, DetailContent>()
    val summaries = mutableMapOf<OverviewItem, SummaryContent>()
    val tabContent = mutableMapOf<String, TabContent>()
    val destinations = mutableMapOf<Destination, Contribution>()
    val overview = mutableMapOf<OverviewItem, Contribution>()
    private val positions = mutableMapOf<String, Int>()

    fun Builtin.service(module: PocketModule, offer: Offer<*>, title: String) {
        val descriptor = module.descriptor
        require(descriptor.id == id && descriptor.scope == Scope.ACCOUNT && offer in descriptor.provides)
        this@Catalog.services += Contribution(this, offer.key.id, title)
    }

    fun Builtin.tab(id: String, title: String, legacy: String, position: Int, content: TabContent? = null) {
        if (content != null) tabContent[legacy] = content
        val tab = Contribution(this, id, title, legacy)
        tabs += tab
        this@Catalog.pages += tab
        positions[id] = position
    }

    fun Builtin.page(
        key: String,
        destination: Destination,
        title: String,
        group: Section? = null,
        position: Int = 0,
        subtitle: String = "",
        action: String? = null,
        icon: () -> ImageVector = this.icon,
        namespace: Builtin = this,
        content: DetailContent? = null,
    ) {
        if (content != null) details[destination] = content
        // A view split must not invalidate earlier workspace, backup or shortcut identifiers.
        require(namespace == this || namespace in requires)
        val prefix = namespace.id
        val page = Contribution(this, "$prefix/$key", title, destination.name)
        require(destinations.put(destination, page) == null)
        this@Catalog.pages += page
        if (group != null) {
            val setting = Contribution(this, "$prefix/entry.$key", title, destination.name)
            this@Catalog.settings += setting
            rows += Row(group, position, MoreEntry(setting.id, title, subtitle, destination, icon))
        }
        // Actions only open a known destination. Editing credentials and making payments stay with the host.
        if (action != null) this@Catalog.actions += Contribution(this, "$prefix/$action", title, destination.name)
    }

    /** The registry holds a provider, never a particular page's session or callbacks. */
    fun <Window> Builtin.readerPage(
        destination: Destination,
        section: Section,
        entry: ReaderPage<ImageVector, @Composable (Boolean, () -> Unit, Window) -> Unit>,
        window: @Composable (Boolean) -> Window,
    ) {
        val reader = entry.reader
        service(reader.module, reader.offer, reader.title)
        page(entry.key, destination, entry.title, section, entry.position, entry.subtitle, entry.action, entry.icon) { active, back ->
            entry.content(active, back, window(active))
        }
    }

    fun Builtin.card(key: String, item: OverviewItem, content: SummaryContent? = null) {
        if (content != null) {
            content.destination?.let {
                val page = destinations.getValue(it).owner
                require(this == page || this in page.requires)
            }
            summaries[item] = content
        }
        val card = Contribution(this, "$id/$key", item.title, item.id)
        require(overview.put(item, card) == null)
        this@Catalog.cards += card
        this@Catalog.settings += Contribution(this, "$id/config.$key", "${item.title}卡片设置", item.id)
        positions[card.id] = item.ordinal
    }

    fun checkAndSort() {
        require(Builtin.entries.map { it.id }.distinct().size == Builtin.entries.size)
        require(destinations.keys == Destination.entries.toSet())
        require(overview.keys == OverviewItem.entries.toSet())
        for ((item, content) in summaries) {
            val target = content.tab ?: continue
            val owner = overview.getValue(item).owner
            val view = tabs.single { it.id == target }.owner
            require(content.destination == null && (owner == view || owner in view.requires))
        }
        val all = pages + cards + settings + actions + tasks + services
        require(all.distinctBy { it.id }.size == all.size)
        val order = compareBy<Contribution>({ positions.getValue(it.id) }, { it.id })
        tabs.sortWith(order)
        cards.sortWith(order)
        rows.sortWith(compareBy({ it.section }, { it.order }, { it.entry.id }))
    }
}

private val catalog: Catalog = Catalog().apply {
    with(Builtin.Host) {
        tab("host.home", "概览", "Overview", 10)
        tab("host.more", "更多", "More", 50)
        page("appearance", Destination.Appearance, "外观设置", Section.Personal, 10, "配色、全局壁纸与导航栏", icon = { MiuixIcons.Theme })
        page("overview", Destination.OverviewSettings, "工作区", Section.Personal, 20, "自定义概览、底栏与快捷操作", icon = { TabOverviewIcon })
        page("modules", Destination.Modules, "内置组件", Section.Personal, 30, "按功能启停，查看依赖与影响范围", icon = { MiuixIcons.Settings })
        page("plugins", Destination.Plugins, "扩展管理", Section.Personal, 35, "官方组件、社区插件与本地安装", icon = { MiuixIcons.Link })
        page("plugin-page", Destination.PluginPage, "扩展页面")
        page("reminders", Destination.Reminders, "本地提醒", Section.Personal, 38, "定时自动化、课程、作业与宿舍电量", icon = { MiuixIcons.Alarm })
        page("widgets", Destination.Widgets, "桌面小组件", Section.Personal, 40, "课表与宿舍电量")
        page("account", Destination.Account, "登录信息", Section.App, 10, icon = { MiuixIcons.ContactsCircle })
        page("backup", Destination.Backup, "备份与导出", Section.App, 20, "加密备份与同账号合并", icon = { MiuixIcons.Backup })
        page("security", Destination.Security, "安全", Section.App, 30, "PIN 锁屏、生物识别与截屏保护", icon = { MiuixIcons.Lock })
        page("about", Destination.About, "关于", Section.App, 40, icon = { MiuixIcons.Info })
        page("study-account", Destination.StudyAccount, "学习通账号")
    }
    Builtin.Clock.card("time", OverviewItem.Clock, clockSummary())
    Builtin.Notice.readerPage(Destination.Notices, Section.School, NoticeRegistration.inbox) {
        noticeWindow(it)
    }
    with(Builtin.ScheduleData) {
        val reader = ScheduleRegistration.reader
        card(ScheduleRegistration.day, OverviewItem.Schedule, daySummary())
        service(reader.module, reader.offer, reader.title)
    }
    with(Builtin.ScheduleView) {
        tab(WeekView.tab, WeekView.tabTitle, "Schedule", WeekView.position, scheduleTab())
        for (entry in WeekView.Page.entries) {
            val destination = when (entry) {
                WeekView.Page.Calendar -> Destination.ScheduleCalendar
                WeekView.Page.Rules -> Destination.ScheduleRules
                WeekView.Page.Sources -> Destination.ScheduleSources
            }
            page(entry.key, destination, entry.title, action = entry.action)
        }
    }
    with(Builtin.Study) {
        val reader = StudyRegistration.reader
        card(StudyRegistration.homework, OverviewItem.Homework, homeworkSummary())
        service(reader.module, reader.offer, reader.title)
    }
    with(StudyViewRegistration) {
        Builtin.StudyView.tab(tab, tabTitle, "Study", position, studyTab())
    }
    with(Builtin.Academic) {
        val reader = AcademicRegistration.reader
        service(reader.module, reader.offer, reader.title)
        for (route in AcademicRegistration.Page.entries) {
            val entry = route.binding(icon)
            page(entry.key, route.destination, entry.title, Section.School, entry.position,
                entry.subtitle, entry.action, entry.icon, content = entry.content)
        }
        for (summary in AcademicRegistration.Summary.entries) card(summary.key, summary.item, summary.content())
    }
    with(Builtin.ElectricityView) {
        page(
            ElectricityPage.page, Destination.Electricity, ElectricityPage.title, Section.Life,
            ElectricityPage.position, ElectricityPage.description, ElectricityPage.action, namespace = Builtin.Electricity,
        ) { active, back -> ElectricityScreen(onBack = back, active = active) }
    }
    with(Builtin.Electricity) {
        val reader = ElectricityRegistration.reader
        service(reader.module, reader.offer, reader.title)
        card(ElectricityRegistration.balance, OverviewItem.Electricity, electricitySummary())
        this@apply.tasks += Contribution(this, "$id/${ElectricityRegistration.renew}", "用电登录定期续期与网络恢复续期")
    }
    with(Builtin.CardView) {
        page(
            CardPage.page, Destination.Card, CardPage.title, Section.Life,
            CardPage.position, CardPage.description, CardPage.action, namespace = Builtin.Card,
        ) { active, back -> CardScreen(onBack = back, active = active) }
    }
    with(Builtin.Card) {
        val reader = CardRegistration.reader
        service(reader.module, reader.offer, reader.title)
        card(CardRegistration.balance, OverviewItem.Card, campusCardSummary())
    }
    with(Builtin.Payment) {
        // Keep payment in the trusted host. Existing workspace IDs must continue to resolve.
        tab("${Builtin.Card.id}/pay", title, "Payment", 30)
        page("quick", Destination.QuickPayment, title)
        page("style", Destination.DadaStyle, "自定义达达码", namespace = Builtin.Card) { active, back ->
            DadaStyleScreen(back, active)
        }
    }
    with(Builtin.StationView) {
        page(
            StationPage.page, Destination.Station, StationPage.title, Section.Life,
            StationPage.position, StationPage.description, StationPage.action, namespace = Builtin.Station,
        ) { active, back -> StationScreen(onBack = back, active = active) }
    }
    with(Builtin.Station) {
        val reader = StationRegistration.reader
        service(reader.module, reader.offer, reader.title)
        card(StationRegistration.summary, OverviewItem.Station, stationSummary())
    }
    with(Builtin.Map) {
        val reader = MapRegistration.reader
        service(reader.module, reader.offer, reader.title)
    }
    Builtin.MapView.page(
        MapPage.page, Destination.CampusMap, MapPage.title, Section.Life,
        MapPage.position, MapPage.description, MapPage.action, namespace = Builtin.Map,
    ) { active, back -> CampusMapScreen(onBack = back, active = active) }
    with(Builtin.Seats) {
        val reader = SeatRegistration.reader
        service(reader.module, reader.offer, reader.title)
    }
    Builtin.SeatsView.page(
        SeatPageRegistration.page, Destination.Seats, SeatPageRegistration.title, Section.School,
        SeatPageRegistration.position, SeatPageRegistration.description, SeatPageRegistration.action, namespace = Builtin.Seats,
    ) { active, back -> SeatScreen(active, back) }
    checkAndSort()
}

private val tabsById = contributionIndex(catalog.tabs)
private val cardsById = contributionIndex(catalog.cards)
private val pagesById = contributionIndex(catalog.destinations.values.toList())
private val actionsById = contributionIndex(catalog.actions)

/** School-neutral services stay usable under their own account and permission checks. */
private val Builtin.serviceRequirement: SchoolService? get() = when (this) {
    Builtin.Host, Builtin.Clock, Builtin.Study, Builtin.StudyView, Builtin.Station, Builtin.StationView -> null
    Builtin.ScheduleData, Builtin.ScheduleView -> SchoolService.Schedule
    Builtin.Notice -> SchoolService.Notices
    Builtin.Academic -> SchoolService.Academic
    Builtin.Electricity, Builtin.ElectricityView -> SchoolService.Electricity
    Builtin.Card, Builtin.CardView -> SchoolService.CampusCard
    Builtin.Payment -> SchoolService.Payment
    Builtin.Seats, Builtin.SeatsView -> SchoolService.Seats
    Builtin.SeatBooking -> SchoolService.SeatBooking
    Builtin.Map, Builtin.MapView -> SchoolService.Map
    Builtin.MapLocation -> SchoolService.MapLocation
}

/** Persist only explicit user choices. School availability and dependent effects are projections. */
internal class ModuleSnapshot(
    disabled: Set<String> = emptySet(),
    previous: ModuleSnapshot? = null,
    val services: SchoolServices = previous?.services ?: SchoolServices.Sdju,
) {
    val disabled = disabled.toSet() - Builtin.Host.id

    private fun eligible(candidates: Collection<Builtin>, allow: (Builtin) -> Boolean) =
        candidates.filterTo(mutableSetOf(), allow).apply {
            do {
                val changed = removeAll { module -> module.requires.any { it !in this } }
            } while (changed)
        }

    private val available = eligible(Builtin.entries) { it.serviceRequirement?.let(services::contains) != false }
    private val active = eligible(available) { it.id !in this.disabled }
    fun supported(module: Builtin) = module in available

    // Switching even between two schools with the same features retires the former readers.
    private val activations: Map<Builtin, Any> = Builtin.entries.associateWith { owner ->
        val rebound = previous?.services !== services && owner.serviceRequirement != null
        if (previous != null && !rebound && previous.enabled(owner) == enabled(owner)) previous.activation(owner) else Any()
    }
    fun activation(module: Builtin): Any = activations.getValue(module)
    fun owner(page: Destination) = catalog.destinations.getValue(page).owner
    fun tabOwner(name: String) = tabsById.getValue(name).owner
    fun enabled(module: Builtin): Boolean = module in active
    fun blockers(module: Builtin): List<Builtin> = module.requires.filterNot(::enabled)

    fun changed(module: Builtin, enabled: Boolean): ModuleSnapshot {
        if (!supported(module)) return this
        val next = disabled.toMutableSet()
        if (enabled) {
            val visited = mutableSetOf<Builtin>()
            fun enable(target: Builtin) {
                if (!visited.add(target)) return
                next.remove(target.id)
                target.requires.forEach(::enable)
            }
            enable(module)
        } else if (module != Builtin.Host) {
            next += module.id
        }
        return ModuleSnapshot(next, this)
    }

    fun affected(module: Builtin, enabled: Boolean): List<Builtin> {
        val next = changed(module, enabled)
        return Builtin.entries.filter { it != module && this.enabled(it) != next.enabled(it) }
    }

    val tabs = catalog.tabs.filter { enabled(it.owner) }
    val cards = catalog.cards.filter { enabled(it.owner) }
    val actions = catalog.actions.filter { enabled(it.owner) }
    val more = catalog.rows.asSequence().filter { allows(it.entry.destination) }
        .groupBy({ it.section.label }, { it.entry })

    fun detail(page: Destination) = catalog.details[page]?.takeIf { allows(page) }
    fun summary(card: OverviewItem) = catalog.summaries[card]?.takeIf { allows(card) }
    fun tabContent(legacy: String) = catalog.tabContent[legacy]?.takeIf { allowsTab(legacy) }

    fun allows(card: OverviewItem): Boolean = enabled(catalog.overview.getValue(card).owner)
    fun allows(destination: Destination): Boolean = enabled(catalog.destinations.getValue(destination).owner)
    fun allowsTab(name: String): Boolean = resolveTab(name) != null

    fun tabId(name: String): String? = tabsById[name]?.id
    fun destinationId(destination: Destination): String = catalog.destinations.getValue(destination).id
    fun cardId(card: OverviewItem): String = catalog.overview.getValue(card).id

    fun resolveTab(id: String): String? = tabsById[id]?.takeIf { enabled(it.owner) }?.legacy
    fun resolveDestination(id: String): Destination? = destination(pagesById[id])
    fun resolveAction(id: String): Destination? = destination(actionsById[id])
    fun resolveCard(id: String): OverviewItem? =
        cardsById[id]?.takeIf { enabled(it.owner) }?.let { card -> OverviewItem.entries.single { it.id == card.legacy } }

    private fun destination(page: Contribution?): Destination? =
        page?.takeIf { enabled(it.owner) }?.legacy?.let(Destination::valueOf)
}
