package com.sh1roko.sdjupocket.ui.screen

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import com.sh1roko.sdjupocket.data.remote.seat.*
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.ui.component.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val dayLabel = DateTimeFormatter.ofPattern("M/d E", Locale.CHINA)

@Composable
internal fun SeatScreen(active: Boolean, onBack: () -> Unit) {
    val modules = ServiceLocator.modules
    val snapshot by modules.state.collectAsState()
    if (!snapshot.enabled(Builtin.SeatsView)) return
    key(moduleOwner(Builtin.SeatsView), snapshot.activation(Builtin.SeatsView)) {
        val client = remember { ServiceLocator.seatClient() }
        val approval = remember(snapshot.activation(Builtin.SeatBooking)) {
            modules.admission(Builtin.SeatBooking)
        }
        SeatContent(client, approval, active, onBack)
    }
}

private class FormRequest(val target: String, val approval: ModuleStore.Admission)

private fun SeatClient.permits(approval: ModuleStore.Admission): Boolean = try {
    current() && approval.commit { true }
} catch (_: CancellationException) {
    false
}

@Composable
private fun SeatContent(client: SeatClient, approval: ModuleStore.Admission?, active: Boolean, onBack: () -> Unit) {
    var selection by remember { mutableStateOf<Selection?>(null) }
    var form by remember { mutableStateOf<FormRequest?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val open: ((String) -> Unit)? = approval?.let { ticket ->
        { route ->
            if (active && form == null && client.permits(ticket)) {
                if (SeatAccess.acceptsForm(route)) {
                    form = FormRequest(route, ticket)
                } else {
                    Toast.makeText(context, "预约入口无效，请刷新后重试", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    AnimatedDetailPage(
        target = selection, isDetail = { it != null }, label = "seat selection",
        previousPage = { null }, active = active && form == null, retainBase = true, onBack = { selection = null },
    ) { current ->
        if (current == null) {
            BookingHome(client, revision, onBack, open) { selection = it }
        } else {
            PlaceDetail(client, current, revision, open) { selection = null }
        }
    }
    form?.let { request ->
        val close = {
            form = null
            if (active) revision += 1
        }
        // Revocation must also retire the old form if the switch is re-enabled before recomposition.
        if (active && request.approval === approval && client.permits(request.approval)) {
            BookingForm(client, request, close)
        } else {
            LaunchedEffect(request) { close() }
        }
    }
}

private class Load<T>(val value: T? = null, val error: String? = null) {
    val loading get() = value == null && error == null
}

@Composable
private fun <T> request(key: Any?, revision: Int, fetch: suspend () -> T): Load<T> {
    var result by remember(key, revision) { mutableStateOf(Load<T>()) }
    LaunchedEffect(key, revision) {
        result = try {
            Load(value = fetch())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Load(error = (e as? SeatError)?.hint ?: "加载失败，请检查网络或稍后重试")
        }
    }
    return result
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
}

@Composable
private fun Choice(label: String, selected: Boolean?, action: (() -> Unit)?) {
    val colors = MiuixTheme.colorScheme
    val background = if (selected == null) colors.surface else animateColorAsState(
        if (selected) colors.primary else colors.surface, tween(170), label = "seat date",
    ).value
    val foreground = if (selected == null) colors.onSurface else animateColorAsState(
        if (selected) colors.onPrimary else colors.onSurface, tween(170), label = "seat day text",
    ).value
    Box(
        Modifier.clip(RoundedCornerShape(14.dp))
            .background(background)
            .then(
                when {
                    action == null -> Modifier
                    selected == null -> Modifier.clickable(role = Role.Button, onClick = action)
                    else -> Modifier.selectable(selected, role = Role.RadioButton, onClick = action)
                },
            )
            .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = foreground)
    }
}

@Composable
private fun LazyItemScope.ResultRow(index: Int, content: @Composable () -> Unit) {
    Box(
        Modifier.animateItem(
            fadeInSpec = tween(180, delayMillis = 30 + index.coerceAtMost(5) * 18),
            placementSpec = null, fadeOutSpec = tween(110),
        ),
    ) { content() }
}

@Composable
private fun Link(title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) {
    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        SettingNavRow(title, subtitle, value, onClick = onClick)
    }
}

// Retain only the controls, never a selectable result from another query.
internal data class BookingChoices(
    val days: List<LocalDate>,
    val day: LocalDate,
    val buildings: List<Pair<String, String>>,
    val building: String,
) {
    fun pending(query: SeatQuery) = copy(
        day = query.day?.takeIf { it in days } ?: day,
        building = query.building.takeIf { id -> buildings.any { it.first == id } } ?: building,
    )
}

internal fun SeatPage.choices() = day?.let { BookingChoices(days, it, buildings, building) }

@Composable
private fun BookingHome(
    client: SeatClient,
    revision: Int,
    back: () -> Unit,
    open: ((String) -> Unit)?,
    select: (Selection) -> Unit,
) {
    // Keep the selected date and building when a user checks their records mid-booking.
    var tab by remember { mutableStateOf(SeatTab.Book) }
    val filters = remember { mutableStateMapOf<SeatTab, SeatQuery>() }
    val query = filters[tab] ?: SeatQuery(tab)
    var refresh by remember { mutableIntStateOf(0) }
    val result = request(query, revision + refresh) { client.load(query) }
    val lists = remember { SeatTab.entries.associateWith { LazyListState() } }
    val dates = rememberLazyListState()
    val options = remember { mutableStateMapOf<Boolean, BookingChoices>() }
    val currentChoices = remember(result) { result.value?.choices() }
    if (currentChoices != null) SideEffect { options[query.room] = currentChoices }
    fun change(next: SeatQuery) {
        if (query == next) return
        lists.getValue(next.tab).requestScrollToItem(0)
        if (next.tab == SeatTab.Book && query.room != next.room) dates.requestScrollToItem(0)
        filters[tab] = query
        filters[next.tab] = next
        tab = next.tab
    }
    InkScaffold("座位预约", onBack = back, actions = {
        RefreshAction(result.loading) { refresh++ }
        if (open != null) TopBarAction("学校页") { open(query.schoolRoute) }
    }) { insets ->
        InkScrollPane(insets, Modifier.pageWidth().padding(horizontal = 16.dp), header = {
            SegmentedTextSwitch(
                SeatTab.entries.map { it.label }, tab.ordinal,
                { index ->
                    val target = SeatTab.entries[index]
                    change(filters[target] ?: SeatQuery(target, room = query.room))
                },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), equalWidth = true,
            )
        }) { padding ->
            AnimatedContent(
                targetState = query to result,
                contentKey = { it.first.tab },
                transitionSpec = { slideBetweenTabs(targetState.first.tab.ordinal > initialState.first.tab.ordinal) },
                label = "booking tab",
            ) { (shownQuery, shownResult) ->
                val shownTab = shownQuery.tab
                val page = shownResult.value
                val choices = if (shownTab == SeatTab.Book) {
                    page?.choices() ?: options[shownQuery.room]?.pending(shownQuery)
                } else null
                LazyColumn(
                    state = lists.getValue(shownTab),
                    modifier = Modifier.fillMaxSize().pageInteraction(shownTab == tab),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(
                        top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                ) {
                    if (open == null) item(key = "read-only") {
                        Hint("当前仅供查询。如需预约或取消，请在内置组件中启用「学校预约表单」。")
                    }
                    if (shownTab != SeatTab.Current) item(key = "filters") {
                        AppCard(Modifier.fillMaxWidth().animateContentSize(tween(220)), insideMargin = PaddingValues(0.dp)) {
                            WindowDropdownPreference(
                                title = "预约类型", items = listOf("图书馆座位", "研讨室"),
                                selectedIndex = if (shownQuery.room) 1 else 0,
                                onSelectedIndexChange = {
                                    if (shownQuery.room != (it == 1)) {
                                        change(SeatQuery(shownTab, room = it == 1, day = choices?.day ?: shownQuery.day))
                                    }
                                },
                            )
                            if (shownTab == SeatTab.History || shownTab == SeatTab.Breaches) {
                                SettingsRowDivider()
                                WindowDropdownPreference(
                                    title = "记录分类", items = shownQuery.recordKinds.map { it.second },
                                    selectedIndex = shownQuery.recordKind,
                                    onSelectedIndexChange = { change(shownQuery.copy(recordKind = it, page = 1)) },
                                )
                            }
                            if (choices != null && choices.buildings.isNotEmpty()) {
                                SettingsRowDivider()
                                WindowDropdownPreference(
                                    title = "场馆", items = choices.buildings.map { it.second },
                                    selectedIndex = choices.buildings.indexOfFirst { it.first == choices.building }.coerceAtLeast(0),
                                    onSelectedIndexChange = {
                                        val id = choices.buildings[it].first
                                        if (id != choices.building) change(shownQuery.copy(building = id, day = choices.day, page = 1))
                                    },
                                )
                            }
                        }
                    }
                    if (shownTab == SeatTab.Book && (choices != null || shownResult.loading)) {
                        item(key = "dates") {
                            // Keep the horizontal scroll position and the selected chip during a requery.
                            AnimatedContent(
                                targetState = choices, contentKey = { it == null },
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(110)) },
                                label = "booking days",
                            ) { days ->
                                if (days == null) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        repeat(4) {
                                            Box(Modifier.weight(1f).height(48.dp).background(
                                                MiuixTheme.colorScheme.onSurface.copy(alpha = 0.07f), RoundedCornerShape(14.dp),
                                            ))
                                        }
                                    }
                                } else {
                                    LaunchedEffect(days.day, days.days) {
                                        val index = days.days.indexOf(days.day)
                                        if (index < 0) return@LaunchedEffect
                                        val viewport = dates.layoutInfo
                                        val chip = viewport.visibleItemsInfo.firstOrNull { it.index == index }
                                        when {
                                            chip == null -> dates.scrollToItem(index)
                                            chip.offset < viewport.viewportStartOffset ->
                                                dates.animateScrollBy((chip.offset - viewport.viewportStartOffset).toFloat())
                                            chip.offset + chip.size > viewport.viewportEndOffset ->
                                                dates.animateScrollBy((chip.offset + chip.size - viewport.viewportEndOffset).toFloat())
                                        }
                                    }
                                    LazyRow(
                                        state = dates, modifier = Modifier.pageInteraction(choices != null),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        items(days.days, key = { it.toEpochDay() }) { date ->
                                            Choice(dayLabel.format(date), date == days.day) {
                                                if (date != days.day) change(shownQuery.copy(day = date, page = 1, building = days.building))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (page == null) {
                        if (shownResult.loading) item(key = "loading") {
                            val label = when (shownTab) {
                                SeatTab.Book -> if (shownQuery.room) "正在查询研讨室…" else "正在查询图书馆座位…"
                                else -> "正在查询" + shownTab.label + "…"
                            }
                            QueryPlaceholder(label, Modifier.animateItem(fadeInSpec = tween(160),
                                placementSpec = null, fadeOutSpec = tween(120)), rows = 3)
                        } else item(key = "retry") {
                            Box(Modifier.animateItem()) {
                                val retry = if (open == null) "点击重试" else "点击重试，或从右上角进入学校页"
                                Link(shownResult.error.orEmpty(), retry) { refresh++ }
                            }
                        }
                        if (!shownResult.loading && shownQuery.page > 1) item(key = "pageRecovery") {
                            Row(Modifier.fillMaxWidth().animateItem(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TopBarAction("上一页") { change(shownQuery.copy(page = shownQuery.page - 1)) }
                                Hint("第 ${shownQuery.page} 页")
                                if (shownQuery.page > 2) {
                                    TopBarAction("回到第一页") { change(shownQuery.copy(page = 1)) }
                                }
                            }
                        }
                        return@LazyColumn
                    }
                    val bookingDay = page.day
                    if (shownTab == SeatTab.Book && bookingDay != null) {
                        if (page.places.isEmpty()) item(key = "empty") {
                            Box(Modifier.animateItem()) { Hint("所选日期暂无可选场地") }
                        }
                        itemsIndexed(page.places, key = { i, place -> "place:$i:" + place.id }) { index, place ->
                            ResultRow(index) {
                                Link(place.name, place.building.ifBlank { null }, place.detail.ifBlank { null }) {
                                    select(Selection(place, bookingDay, shownQuery.room))
                                }
                            }
                        }
                    } else {
                        if (page.records.isEmpty()) item(key = "empty") {
                            Box(Modifier.animateItem()) {
                                Hint(when (shownTab) {
                                    SeatTab.Current -> "当前没有进行中的座位或研讨室预约"
                                    SeatTab.Breaches -> "暂无违约记录"
                                    else -> "暂无预约记录"
                                })
                            }
                        }
                        itemsIndexed(page.records, key = { index, _ -> "record:$index" }) { index, record ->
                            ResultRow(index) {
                                val details = listOf(record.time, record.status).filter(String::isNotEmpty).joinToString("\n")
                                if (open == null) {
                                    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                                        SettingsRow(record.title, subtitle = details)
                                    }
                                } else Link(record.title, details) { open(shownQuery.schoolRoute) }
                            }
                        }
                        if (open != null && shownTab == SeatTab.Current && page.records.isNotEmpty()) item {
                            Link("管理我的预约", "在学校页面查看详情或取消预约") { open(shownQuery.schoolRoute) }
                        }
                    }
                    if (page.pages > 1 || shownQuery.page > 1) item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            TopBarAction("上一页", shownQuery.page > 1) { change(shownQuery.copy(page = shownQuery.page - 1, day = page.day)) }
                            Hint(shownQuery.page.toString() + " / " + page.pages)
                            TopBarAction("下一页", shownQuery.page < page.pages) { change(shownQuery.copy(page = shownQuery.page + 1, day = page.day)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceDetail(
    client: SeatClient, selection: Selection, revision: Int, open: ((String) -> Unit)?, back: () -> Unit,
) {
    var period by remember(selection) { mutableStateOf<Period?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    // Commit the effective period without issuing another query when the school closes a slot.
    val requested = remember(selection, revision, refresh) { period }
    val result = request(selection, revision + refresh) { client.availability(selection, requested) }
    val available = remember(result) { result.value?.spots.orEmpty().filter(Spot::available) }
    var previousPeriods by remember(selection) { mutableStateOf(emptyList<Period>()) }
    val periods = result.value?.periods ?: previousPeriods
    val selected = result.value?.selectedPeriod
    if (result.value != null) SideEffect {
        previousPeriods = periods
        period = selected
    }
    val place = selection.place
    InkScaffold(if (selection.room) "研讨室" else "选择座位", onBack = back, actions = {
        RefreshAction(result.loading) { refresh++ }
    }) { insets ->
        val layoutDirection = LocalLayoutDirection.current
        LazyVerticalGrid(
            columns = GridCells.Adaptive(62.dp), modifier = Modifier.fillMaxSize().pageWidth(),
            contentPadding = PaddingValues(
                start = insets.calculateStartPadding(layoutDirection) + 16.dp,
                end = insets.calculateEndPadding(layoutDirection) + 16.dp,
                top = insets.calculateTopPadding() + 16.dp,
                bottom = insets.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppCard(Modifier.fillMaxWidth().animateContentSize(tween(205)), insideMargin = PaddingValues(16.dp)) {
                        Text(place.name, style = MiuixTheme.textStyles.title3)
                        Text(listOf(place.building, dayLabel.format(selection.day)).filter(String::isNotBlank).joinToString(" · "),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        result.value?.notes?.forEach { Text(it, modifier = Modifier.padding(top = 6.dp)) }
                    }
                    if (periods.size == 1) {
                        Hint("预约时段  " + periods.single().label)
                    } else if (periods.size > 1) {
                        AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                            WindowDropdownPreference(
                                title = "查询时段", items = periods.map { it.label },
                                selectedIndex = periods.indexOf(period).coerceAtLeast(0),
                                onSelectedIndexChange = { index ->
                                    if (period != periods[index]) {
                                        period = periods[index]
                                        refresh++
                                    }
                                },
                            )
                        }
                    }
                    if (requested != null && selected != null && requested != selected) {
                        Hint("原时段已关闭，当前显示 ${selected.label} 的空位。")
                    }
                    if (open == null) {
                        Hint("当前仅供查询，学校预约表单已停用。")
                    } else if (selection.room) {
                        Link("选择时段并预约", "在学校页面选择起止时间、添加同行人并确认") { open(selection.route()) }
                    } else {
                        Link("查看座位图", "在学校页面按位置选座") { open(selection.route()) }
                    }
                    AnimatedContent(result, contentKey = { it.loading to (it.error != null) }, label = "time slots") { shown ->
                        val slots = shown.value
                        if (shown.loading) QueryPlaceholder("正在查询开放时段…")
                        else if (shown.error != null) Box(Modifier.pageInteraction(shown === result)) {
                            Link(shown.error, "点击重试") { refresh++ }
                        } else if (!selection.room && slots != null) {
                            val count = remember(slots) { slots.spots.count(Spot::available) }
                            Hint(when {
                                slots.periods.isEmpty() && open == null -> "暂无固定时段"
                                slots.periods.isEmpty() -> "暂无固定时段，请在座位图查看当天开放情况"
                                count == 0 -> "该时段暂无空闲座位"
                                open == null -> "空闲座位 $count 个"
                                slots.periods.size > 1 -> "空闲座位 $count 个 · 选座后请在学校页面重新选择预约时段"
                                else -> "空闲座位 $count 个 · 点选后请在学校页面核对日期、时段和座位，再确认预约"
                            })
                        }
                    }
                }
            }
            items(available, key = { it.id }) { seat ->
                Box(Modifier.animateItem(fadeInSpec = tween(175), placementSpec = null, fadeOutSpec = tween(100))) {
                    Choice(seat.name, null, open?.let { launch -> { launch(selection.route(seat)) } })
                }
            }
        }
    }
}

@Composable
private fun BookingForm(client: SeatClient, booking: FormRequest, close: () -> Unit) {
    BackHandler(onBack = close)
    key(booking) {
        val target = booking.target
        val current = remember(booking, client) { { client.permits(booking.approval) } }
        var attempt by remember { mutableIntStateOf(0) }
        val context = LocalContext.current
        val login = request(target, attempt) {
            if (!SeatForm.supported()) throw SeatError("请升级系统 WebView，或在浏览器中打开学校预约页")
            client.formLogin(booking.approval)
        }
        var error by remember(attempt) { mutableStateOf<String?>(null) }
        val failure = error ?: login.error
        val form = remember(attempt) { SeatForm(target, current) { error = it } }
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MiuixTheme.colorScheme.background,
            topBar = {
                SmallTopAppBar(
                    title = "学校预约页", navigationIcon = { BackAction(close) },
                    actions = { TopBarAction("关闭", onClick = close) },
                )
            },
        ) { insets ->
            Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(), contentAlignment = Alignment.Center) {
                when {
                    failure != null -> Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Hint(failure)
                        TopBarAction("重试") { attempt++ }
                        TopBarAction("用浏览器打开学校入口") {
                            if (!current()) return@TopBarAction
                            val url = SeatClient.HOME + "#/mo/" + target
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }.onFailure {
                                Toast.makeText(context, "未找到浏览器", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    login.value == null -> QueryPlaceholder("正在连接学校预约系统…", Modifier.padding(16.dp))
                    else -> AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { form.open(it, login.value) },
                        onRelease = { form.close(it) },
                    )
                }
            }
        }
    }
}
