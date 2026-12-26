package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.platform.LocalLayoutDirection
import com.sh1roko.sdjupocket.ui.component.InkScrollPane
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import android.content.Intent
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import com.sh1roko.sdjupocket.data.remote.seat.*
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.*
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
    val client = remember { ServiceLocator.seatClient() }
    var selection by remember { mutableStateOf<Selection?>(null) }
    var form by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val open: (String) -> Unit = { form = it }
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
    form?.let { route ->
        BookingForm(client, route) {
            form = null
            revision++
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
private fun Choice(label: String, selected: Boolean?, action: () -> Unit) {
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
                if (selected == null) Modifier.clickable(role = Role.Button, onClick = action)
                else Modifier.selectable(selected, role = Role.RadioButton, onClick = action),
            )
            .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = foreground)
    }
}

@Composable
private fun Link(title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) {
    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        SettingNavRow(title, subtitle, value, onClick = onClick)
    }
}

@Composable
private fun BookingHome(
    client: SeatClient,
    revision: Int,
    back: () -> Unit,
    open: (String) -> Unit,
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
        TopBarAction("学校页") { open(query.schoolRoute) }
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
                LazyColumn(
                    state = lists.getValue(shownTab),
                    modifier = Modifier.fillMaxSize().pageInteraction(shownTab == tab),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(
                        top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                ) {
                    if (shownTab != SeatTab.Current) item(key = "filters") {
                        AppCard(Modifier.fillMaxWidth().animateContentSize(tween(220)), insideMargin = PaddingValues(0.dp)) {
                            WindowDropdownPreference(
                                title = "预约类型", items = listOf("图书馆座位", "研讨室"),
                                selectedIndex = if (shownQuery.room) 1 else 0,
                                onSelectedIndexChange = {
                                    if (shownQuery.room != (it == 1)) change(SeatQuery(shownTab, room = it == 1))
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
                            val page = shownResult.value
                            if (page != null && page.buildings.isNotEmpty()) {
                                SettingsRowDivider()
                                WindowDropdownPreference(
                                    title = "场馆", items = page.buildings.map { it.second },
                                    selectedIndex = page.buildings.indexOfFirst { it.first == page.building }.coerceAtLeast(0),
                                    onSelectedIndexChange = {
                                        change(shownQuery.copy(building = page.buildings[it].first, day = page.day, page = 1))
                                    },
                                )
                            }
                        }
                    }
                    val page = shownResult.value
                    if (page == null) {
                        item {
                            if (shownResult.loading) Hint("正在查询学校预约系统…")
                            else Link(shownResult.error.orEmpty(), "点击重试，或从右上角进入学校页") { refresh++ }
                        }
                        return@LazyColumn
                    }
                    if (shownTab == SeatTab.Book && page.day != null) {
                        item {
                            LaunchedEffect(page.day, page.days) {
                                val index = page.days.indexOf(page.day)
                                if (index >= 0 && dates.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                                    dates.scrollToItem(index)
                                }
                            }
                            LazyRow(state = dates, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(page.days) { date ->
                                    Choice(dayLabel.format(date), date == page.day) {
                                        if (date != page.day) change(shownQuery.copy(day = date, page = 1, building = page.building))
                                    }
                                }
                            }
                        }
                        if (page.places.isEmpty()) item { Hint("所选日期暂无可选场地") }
                        items(page.places) { place ->
                            Link(place.name, place.building.ifBlank { null }, place.detail.ifBlank { null }) {
                                select(Selection(place, page.day, shownQuery.room))
                            }
                        }
                    } else {
                        if (page.records.isEmpty()) item {
                            Hint(when (shownTab) {
                                SeatTab.Current -> "当前没有进行中的座位或研讨室预约"
                                SeatTab.Breaches -> "暂无违约记录"
                                else -> "暂无预约记录"
                            })
                        }
                        items(page.records) { record ->
                            Link(record.title, listOf(record.time, record.status).filter(String::isNotEmpty).joinToString("\n")) {
                                open(shownQuery.schoolRoute)
                            }
                        }
                        if (shownTab == SeatTab.Current && page.records.isNotEmpty()) item {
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
    client: SeatClient, selection: Selection, revision: Int, open: (String) -> Unit, back: () -> Unit,
) {
    var period by remember(selection) { mutableStateOf<Period?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val result = request(selection to period, revision + refresh) { client.availability(selection, period) }
    val available = remember(result) { result.value?.spots.orEmpty().filter(Spot::available) }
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
                    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                        Text(place.name, style = MiuixTheme.textStyles.title3)
                        Text(listOf(place.building, dayLabel.format(selection.day)).filter(String::isNotBlank).joinToString(" · "),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        result.value?.notes?.forEach { Text(it, modifier = Modifier.padding(top = 6.dp)) }
                    }
                    val periods = result.value?.periods.orEmpty()
                    if (periods.size == 1) {
                        Hint("预约时段  " + periods.single().label)
                    } else if (periods.size > 1) {
                        AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                            WindowDropdownPreference(
                                title = "查询时段", items = periods.map { it.label },
                                selectedIndex = periods.indexOf(period).coerceAtLeast(0),
                                onSelectedIndexChange = { period = periods[it] },
                            )
                        }
                    }
                    if (result.loading) Hint("正在查询开放时段…")
                    result.error?.let { Link(it, "点击重试") { refresh++ } }
                    if (selection.room) {
                        Link("选择时段并预约", "在学校页面选择起止时间、添加同行人并确认") { open(selection.route()) }
                    } else {
                        Link("查看座位图", "在学校页面按位置选座") { open(selection.route()) }
                        if (result.value != null) {
                            Hint(when {
                                periods.isEmpty() -> "暂无固定时段，请在座位图查看当天开放情况"
                                available.isEmpty() -> "该时段暂无空闲座位"
                                periods.size > 1 -> "空闲座位 " + available.size + " 个 · 选座后请在学校页面重新选择预约时段"
                                else -> "空闲座位 " + available.size + " 个 · 点选后请在学校页面核对日期、时段和座位，再确认预约"
                            })
                        }
                    }
                }
            }
            items(available, key = { it.id }) { seat ->
                Choice(seat.name, null) { open(selection.route(seat)) }
            }
        }
    }
}

@Composable
private fun BookingForm(client: SeatClient, target: String, close: () -> Unit) {
    BackHandler(onBack = close)
    key(target) {
        var attempt by remember { mutableIntStateOf(0) }
        val context = LocalContext.current
        val login = request(target, attempt) { client.formLogin() }
        var error by remember(attempt) { mutableStateOf<String?>(null) }
        val failure = error ?: login.error
        val form = remember(attempt) { SeatForm(target) { error = it } }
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
                            val url = SeatClient.HOME + "#/mo/" + target
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }.onFailure {
                                Toast.makeText(context, "未找到浏览器", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    login.value == null -> Hint("正在连接学校预约系统…")
                    else -> AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { WebView(it).also { view -> form.open(view, login.value) } },
                        onRelease = { form.close(it) },
                    )
                }
            }
        }
    }
}
