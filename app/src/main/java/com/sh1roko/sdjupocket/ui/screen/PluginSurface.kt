package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.campusTimeZone
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCard
import com.sh1roko.sdjupocket.extensions.PluginDisplay
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginPageSpec
import com.sh1roko.sdjupocket.extensions.PluginCapability
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.extensions.WeekDisplay
import com.sh1roko.sdjupocket.extensions.display
import com.sh1roko.sdjupocket.extensions.limitedPluginTitle
import com.sh1roko.sdjupocket.extensions.visibleCourseName
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.platform.api.ReadAccess
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Every configured instance remains tied to the exact binding admitted by this surface. */
internal class CardBinding private constructor(
    val install: InstalledPlugin,
    val card: PluginCard,
    base: CardBinding?,
    preferences: SavedCardPreferences?,
) {
    constructor(install: InstalledPlugin, card: PluginCard) : this(install, card, null, null)

    val origin = base ?: this
    val title: String = base?.title ?: install.pkg.cardTitle(card)
    val display = if (preferences != null && !install.settingsOrigin.accepts(preferences.origin)) {
        PluginDisplay(null, review = true)
    } else card.display(preferences?.choices)
    val examSummary = display.root as? PluginNode.ExamSummary
    val showsExam = display.root?.containsExam() == true
    val linksExams = display.root?.anyNode { it is PluginNode.Button } == true
    val showsAssignment = display.root?.anyNode { it == PluginNode.NextAssignment } == true
    val showsWeek = display.root?.anyNode { it == PluginNode.ScheduleWeek } == true
    val showsCourse = display.root?.anyNode { it == PluginNode.NextCourse } == true

    fun configured(saved: SavedCardPreferences?): CardBinding =
        if (saved == null) origin else CardBinding(install, card, origin, saved)
}

/** Page and card bindings are owned by exactly one account/catalog snapshot. */
internal class PluginPageBinding(
    val install: InstalledPlugin,
    val spec: PluginPageSpec,
    val cards: List<CardBinding>,
) {
    val title = install.pkg.pageTitle(spec)
    val label = "$title · ${install.pkg.name}"
}

// Qualify all titles if any collide, including titles that already look like a qualified label.
internal fun PluginPackage.cardTitle(card: PluginCard): String =
    if (cards.distinctBy { it.title }.size == cards.size) card.title
    else "${card.title} · ${card.id.substringAfter('/')}"

internal fun PluginPackage.pageTitle(page: PluginPageSpec): String =
    if (pages.distinctBy { it.title }.size != pages.size) {
        "${page.title} · ${page.id.substringAfter("/page.")}"
    } else page.title

internal fun PluginNode.containsExam(): Boolean = anyNode { it == PluginNode.NextExam }

private fun PluginNode.anyNode(matches: (PluginNode) -> Boolean): Boolean = when (this) {
    is PluginNode.Group -> children.any { it.anyNode(matches) }
    is PluginNode.Items -> children.any { it.anyNode(matches) }
    else -> matches(this)
}

internal class PluginSurface(
    val state: PluginState? = null,
    private val currentModules: () -> ModuleSnapshot? = { null },
    private val nextCourse: suspend (LocalDateTime) -> ScheduleEntry? = { null },
    val zone: ZoneId = campusTimeZone,
    private val week: suspend (LocalDate) -> WeekDisplay? = { null },
    val current: () -> Boolean = { false },
) {
    val cards = buildMap<String, CardBinding> {
        if (state != null && !state.paused) {
            for (plugin in state.plugins.filter { it.enabled && it.ready && !it.blocked && it.pkg.id !in state.quarantined }) {
                for (card in plugin.pkg.cards) put(card.id, CardBinding(plugin, card))
            }
        }
    }

    val pages = buildMap<String, PluginPageBinding> {
        if (state == null || state.paused) return@buildMap
        for (plugin in state.plugins) {
            // Only already admitted cards may compose a page. An incomplete page is never offered.
            if (plugin.pkg.apiMin < 3) continue
            for (spec in plugin.pkg.pages) {
                val bindings = spec.cardIds.mapNotNull(cards::get)
                if (bindings.isNotEmpty() && bindings.size == spec.cardIds.size && bindings.all { it.install === plugin }) {
                    put(spec.id, PluginPageBinding(plugin, spec, bindings))
                }
            }
        }
    }

    // Compare the final user-facing strings too. A title can contain the same separator
    // that we add between a page name and a plugin name. Qualified IDs are always unique.
    private val labels = pageLabels(compact = false)
    private val shortcuts = pageLabels(compact = true)

    private fun pageLabels(compact: Boolean): Map<String, String> {
        val counts = pages.values.groupingBy { it.title }.eachCount()
        val names = pages.mapValues { (_, page) ->
            if (compact && counts[page.title] == 1) page.title else page.label
        }
        if (names.values.toSet().size == names.size) return names
        return pages.mapValues { (id, page) -> "${page.label} · $id" }
    }

    fun pageLabel(page: PluginPageBinding, compact: Boolean = false): String =
        (if (compact) shortcuts else labels).getValue(page.spec.id)

    fun canOpen(page: PluginPageBinding): Boolean = current() && pages[page.spec.id] === page

    fun resolvePage(id: String?, digest: String?): PluginPageBinding? = pages[id]?.takeIf {
        it.install.pkg.sha256 == digest && canOpen(it)
    }

    fun link(binding: CardBinding, page: PluginPageSpec): PluginPageBinding? = pages[page.id]?.takeIf {
        it.spec === page && cards[binding.card.id] === binding.origin && it.install === binding.install &&
            binding.display.root?.anyNode { it is PluginNode.OpenPage && it.page === page } == true && canOpen(it)
    }

    fun canPlace(binding: CardBinding): Boolean {
        if (!current() || cards[binding.card.id] !== binding) return false
        val item = binding.presentedItem ?: return true
        return canPresent(binding, item, currentModules() ?: return false)
    }

    fun active(owner: Builtin, modules: ModuleSnapshot): Boolean =
        modules.enabled(owner) && current() && currentModules()?.activation(owner) === modules.activation(owner)

    private fun permits(binding: CardBinding, modules: ModuleSnapshot, capability: PluginCapability): Boolean {
        val owner = when (capability) {
            PluginCapability.Week, PluginCapability.Course -> Builtin.ScheduleData
            PluginCapability.Exams, PluginCapability.ExamSummary -> Builtin.Academic
            PluginCapability.Assignments -> Builtin.Study
        }
        return binding.install.pkg.apiMin >= capability.minApi && cards[binding.card.id] === binding.origin &&
            active(owner, modules) &&
            state?.allows(binding.install.pkg, capability.permission) == true
    }

    /** A button may open a page without entitling its card to any data on that page. */
    fun reads(binding: CardBinding, modules: ModuleSnapshot, capability: PluginCapability): Boolean {
        val requested = when (capability) {
            PluginCapability.Week -> binding.showsWeek
            PluginCapability.Course -> binding.showsCourse
            PluginCapability.Exams -> binding.showsExam
            PluginCapability.ExamSummary -> binding.examSummary != null
            PluginCapability.Assignments -> binding.showsAssignment
        }
        return requested && permits(binding, modules, capability)
    }

    fun access(binding: CardBinding, modules: ModuleSnapshot, capability: PluginCapability) =
        ReadAccess(capability) { reads(binding, modules, capability) }

    fun readsExams(binding: CardBinding, modules: ModuleSnapshot): Boolean =
        reads(binding, modules, if (binding.examSummary != null) PluginCapability.ExamSummary else PluginCapability.Exams)

    fun opensExams(binding: CardBinding, modules: ModuleSnapshot): Boolean =
        if (binding.examSummary != null) reads(binding, modules, PluginCapability.ExamSummary)
        else binding.linksExams && permits(binding, modules, PluginCapability.Exams)

    fun refreshSources(
        sources: List<OverviewItem>, rows: Collection<CardBinding>, modules: ModuleSnapshot,
    ): List<OverviewItem> = if (rows.isEmpty()) sources else buildList {
        addAll(sources)
        if (OverviewItem.Exams !in this && rows.any { readsExams(it, modules) }) add(OverviewItem.Exams)
        if (OverviewItem.Homework !in this && rows.any { readsAssignments(it, modules) }) add(OverviewItem.Homework)
    }

    fun readsAssignments(binding: CardBinding, modules: ModuleSnapshot): Boolean =
        reads(binding, modules, PluginCapability.Assignments)

    fun readsCourse(binding: CardBinding, modules: ModuleSnapshot): Boolean =
        reads(binding, modules, PluginCapability.Course)

    suspend fun courseText(binding: CardBinding, modules: ModuleSnapshot, now: LocalDateTime): String? =
        access(binding, modules, PluginCapability.Course).read {
            nextCourse(now)?.let { nextCourseText(it, now) } ?: "今天和明天暂无后续课程或缺少离线课表"
        }?.valueFor(PluginCapability.Course)

    suspend fun weekDisplay(binding: CardBinding, modules: ModuleSnapshot, today: LocalDate): WeekDisplay? =
        access(binding, modules, PluginCapability.Week).read { week(today) }?.valueFor(PluginCapability.Week)
}

internal val LocalPlugins = compositionLocalOf { PluginSurface() }

private val campusTime = DateTimeFormatter.ofPattern("M月d日 HH:mm", java.util.Locale.ROOT)

/** No room, teacher, notes or original title cross the projection boundary. */
internal fun nextCourseText(entry: ScheduleEntry, now: LocalDateTime): String? {
    val start = try {
        LocalDateTime.parse("${entry.date}T${entry.startTime}")
    } catch (_: java.time.format.DateTimeParseException) {
        return null
    }
    if (start <= now || start.toLocalDate() > now.toLocalDate().plusDays(1)) return null
    val title = visibleCourseName(entry.name)
    return if (title.isEmpty()) null else "$title · ${start.format(campusTime)}"
}

/** Projection never carries seat, place, account identifiers, credentials or server error text. */
internal fun nextExamText(groups: List<ExamGroup>, now: Instant, zone: ZoneId = campusTimeZone): String? {
    val current = now.atZone(zone)
    val local = current.toLocalDateTime()
    val pending = examStarts(groups, local)
    val next = pending.firstOrNull { it.second > local && it.second.toLocalTime() != java.time.LocalTime.MAX }
        ?: return pending.firstOrNull { it.second.toLocalTime() == java.time.LocalTime.MAX }
            ?.let { "${it.first.title.limitedPluginTitle()} · 时间待公布" }
    // If the local hour repeats, prefer the current offset so a later start never appears overdue.
    val start = ZonedDateTime.ofLocal(next.second, zone, current.offset).toInstant()
    val minutes = Duration.between(now, start).minusNanos(1).toMinutes() + 1
    val hours = (minutes + 59L) / 60L
    val wait = when {
        minutes >= 1440 -> "${hours / 24} 天 ${hours % 24} 小时"
        minutes >= 60 -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        else -> "$minutes 分钟"
    }
    return "${next.first.title.limitedPluginTitle()} · ${next.second.format(campusTime)} · 还有 $wait"
}

@Composable
internal fun ExtensionSummary(
    binding: CardBinding, modules: ModuleSnapshot, clock: State<Instant>,
    data: PluginProjections, open: (Destination) -> Unit,
    rowKey: String = binding.card.id,
    openPage: ((PluginPageBinding) -> Unit)? = null,
    manage: (() -> Unit)? = null,
) {
    val surface = LocalPlugins.current
    if (!surface.current() || surface.cards[binding.card.id] !== binding.origin) return
    val examState = data.exams
    // A page can also reference the summary as a root. Its host card keeps the normal
    // click target and status feedback. The declarative package never receives exam records.
    val layout = binding.examSummary
    if (layout != null) {
        when {
            !modules.supported(Builtin.Academic) -> OverviewDetail("本校未提供考试安排")
            !modules.enabled(Builtin.Academic) -> OverviewDetail("教务查询已停用")
            !surface.readsExams(binding, modules) -> OverviewDetail("未授权")
            examState == null -> OverviewDetail("正在读取考试安排")
            else -> key(examState) {
                val exams by examState.collectAsState()
                ExamSummary(exams, clock, OverviewOptions(), onOpen = {
                    if (surface.opensExams(binding, modules) && modules.allows(Destination.ExamsAndGrades)) {
                        open(Destination.ExamsAndGrades)
                    }
                }, zone = surface.zone, presentation = layout)
            }
        }
        return
    }
    val text = when {
        !binding.showsExam -> null
        !modules.supported(Builtin.Academic) -> "本校未提供考试安排"
        !modules.enabled(Builtin.Academic) -> "教务查询已停用"
        !surface.readsExams(binding, modules) -> "未授权"
        examState == null -> "正在读取考试安排"
        else -> key(examState) {
            val exams by examState.collectAsState()
            val now by clock
            when {
                exams.data != null -> {
                    val value = remember(exams.data, now, surface.zone) {
                        nextExamText(exams.data.orEmpty(), now, surface.zone)
                    }
                    if (exams.error == null) value else (value ?: "暂无待参加的考试") + " · 缓存，更新失败"
                }
                exams.error != null -> "暂时无法更新考试安排"
                else -> "正在读取考试安排"
            }
        }
    }
    val courseText = when {
        !binding.showsCourse -> null
        !modules.supported(Builtin.ScheduleData) -> "本校未提供课程数据"
        !modules.enabled(Builtin.ScheduleData) -> "课程数据已停用"
        !surface.readsCourse(binding, modules) -> "未授权"
        // A taller placeholder can bring a short card back into view and start a read loop.
        else -> data.course?.value?.valueFor(PluginCapability.Course)
            ?: if (LocalCompactOverview.current) "读取课表中" else "正在读取离线课表"
    }
    val week = if (!binding.showsWeek) null else {
        val reason = when {
            !modules.supported(Builtin.ScheduleData) -> "本校未提供课程数据"
            !modules.enabled(Builtin.ScheduleData) -> "课程数据已停用"
            !surface.reads(binding, modules, PluginCapability.Week) -> "未授权"
            else -> null
        }
        if (reason != null) WeekDisplay(LocalDate.now(surface.zone), notice = reason)
        else data.week?.value?.valueFor(PluginCapability.Week)
    }
    val assignment = when {
        !binding.showsAssignment -> null
        !modules.enabled(Builtin.Study) -> AssignmentDisplay("学习模块已停用")
        !surface.readsAssignments(binding, modules) -> AssignmentDisplay("未授权")
        else -> data.assignment?.display()
    }
    if (!surface.current()) return
    val controls = LocalPluginControls.current
    PluginSummary(
        binding, PluginValues(text, courseText, assignment, week),
        onSettings = if (binding.card.settings == null && !binding.display.review) null else ({
            if (surface.current()) controls.open(binding, rowKey)
        }),
        onExams = if (!surface.opensExams(binding, modules)) null else ({
            if (surface.opensExams(binding, modules)) open(Destination.ExamsAndGrades)
        }),
        onManage = manage,
        onPage = openPage?.let { navigate ->
            { spec -> surface.link(binding, spec)?.let(navigate) }
        },
    )
}
