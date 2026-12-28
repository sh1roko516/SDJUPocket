package com.sh1roko.sdjupocket.features.notice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.ui.component.*
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val updatedFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
private val categories = NoticeCategory.entries.map { it.label }

@Composable
fun NoticeScreen(
    active: Boolean,
    onBack: () -> Unit,
    model: NoticeViewModel,
    openCategory: (NoticeCategory) -> Unit,
    open: (String) -> Unit,
) {
    // Only match a restored key against the new session's list. No URL or title in a Bundle.
    var savedKey by rememberSaveable(model) { mutableStateOf<ByteArray?>(null) }
    var preferred by rememberSaveable(model) { mutableStateOf(model.feed.ui.value.category) }
    val scroll = rememberSaveable(model, saver = LazyListState.Saver) { LazyListState() }
    // Replacing the owner must also dispose any outgoing WebView or retained transition.
    key(model) {
        val feed = model.feed
        val state by feed.ui.collectAsState()
        var selected by remember { mutableStateOf<Headline?>(null) }
        val category = state.category
        LaunchedEffect(active, feed) {
            if (active) feed.open(preferred)
        }
        LaunchedEffect(active, category, state.list, state.loading) {
            val key = savedKey ?: return@LaunchedEffect
            if (!active || selected != null || category != preferred) return@LaunchedEffect
            val match = state.list?.items?.firstOrNull { it.restoreKey().contentEquals(key) }
            if (match != null) selected = match
            else if (!state.loading && state.list != null) savedKey = null
        }
        fun closeArticle() {
            savedKey = null
            selected = null
        }
        AnimatedDetailPage(
            target = selected, isDetail = { it != null }, label = "notice reader",
            previousPage = { null }, active = active, retainBase = true, onBack = ::closeArticle,
        ) { entry ->
            if (entry != null) {
                val reading = active && selected == entry
                NoticeDetail(entry, category, model.reader, reading, ::closeArticle) { url ->
                    if (active && selected == entry) open(url)
                }
            } else {
                InkScaffold(NoticeRegistration.inbox.title, onBack = onBack, actions = {
                    RefreshAction(state.loading) { feed.load(category) }
                }) { insets ->
                    val list = state.list
                    InkScrollPane(insets, Modifier.pageWidth(), header = {
                        AppCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            insideMargin = PaddingValues(0.dp)) {
                            WindowDropdownPreference(
                                title = "资讯类型", items = categories, selectedIndex = category.ordinal,
                                onSelectedIndexChange = { index ->
                                    if (index != category.ordinal) {
                                        scroll.requestScrollToItem(0)
                                        savedKey = null
                                        preferred = NoticeCategory.entries[index]
                                        feed.load(preferred)
                                    }
                                },
                            )
                        }
                    }) { padding ->
                        LazyColumn(
                            state = if (list == null) rememberLazyListState() else scroll,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(),
                                bottom = padding.calculateBottomPadding() + 24.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            item(key = "status") {
                                val hint = when {
                                    list == null -> if (state.loading) "正在读取" + category.label + "…" else "还没有缓存"
                                    list.items.isEmpty() -> "本栏目暂无通知"
                                    else -> "更新于 " + updatedFormat.format(Instant.ofEpochMilli(list.updated)) +
                                        if (state.loading && !state.loadingMore) " · 正在更新" else ""
                                }
                                Text(hint, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.padding(start = 12.dp, top = 4.dp).busyShine(state.loading && !state.loadingMore))
                                val hintAction = state.warning?.let { it to state.offerWebsite }
                                AnimatedContent(hintAction, label = "notice warning") { message ->
                                    if (message != null) {
                                        val (warning, offerWebsite) = message
                                        if (offerWebsite) {
                                            AppCard(Modifier.fillMaxWidth().padding(top = 10.dp),
                                                insideMargin = PaddingValues(0.dp)) {
                                                SettingNavRow(warning, "打开学校网页") { openCategory(category) }
                                            }
                                        } else {
                                            Text(
                                                warning, style = MiuixTheme.textStyles.footnote1,
                                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            items(list?.items.orEmpty(), key = { it.url }) { item ->
                                AppCard(
                                    Modifier.fillMaxWidth().animateItem(
                                        fadeInSpec = tween(180), placementSpec = tween(245), fadeOutSpec = null,
                                    ),
                                    insideMargin = PaddingValues(0.dp),
                                ) {
                                    SettingNavRow(item.title, listOf(item.date, item.source)
                                        .filter(String::isNotBlank).joinToString("  ·  ").ifBlank { null }) {
                                        savedKey = item.restoreKey()
                                        selected = item
                                    }
                                }
                            }
                            if (list?.next != null) item {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    TopBarAction(if (state.loadingMore) "正在加载…" else "加载更多", enabled = !state.loading, busy = state.loadingMore) {
                                        feed.load(category, more = true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoticeDetail(
    item: Headline,
    category: NoticeCategory,
    reader: NoticeReaderService,
    active: Boolean,
    back: () -> Unit,
    open: (String) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var content by remember(item) { mutableStateOf<Article?>(null) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    LaunchedEffect(active, reader, item, attempt) {
        if (!active || content != null) return@LaunchedEffect
        error = null
        try {
            content = reader.article(category, item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = (e as? NoticeError)?.reason ?: "正文加载失败，请检查网络后重试"
        }
    }
    InkScaffold("通知详情", onBack = back, actions = { TopBarAction("原文") { open(item.url) } }) { insets ->
        InkScrollPane(insets) { padding ->
            val article = content
            if (article == null) {
                AppCard(Modifier.verticalScroll(rememberScrollState()).padding(padding).fillMaxWidth().padding(16.dp), insideMargin = PaddingValues(18.dp)) {
                    Text(item.title, style = MiuixTheme.textStyles.title3)
                    Spacer(Modifier.height(12.dp))
                    Text(error ?: "正在加载正文…", Modifier.busyShine(error == null), color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    if (error != null) TopBarAction("重试") { attempt++ }
                }
            } else {
                NoticeReader(article, open, padding)
            }
        }
    }
}

private fun Headline.restoreKey() = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
