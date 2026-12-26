package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.remote.notices.*
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.viewmodel.NoticeViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val updatedFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
private val categories = NoticeCategory.entries.map { it.label }

@Composable
internal fun NoticeScreen(active: Boolean, onBack: () -> Unit, model: NoticeViewModel = viewModel()) {
    val state by model.ui.collectAsState()
    var selected by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val scroll = rememberLazyListState()
    val context = LocalContext.current
    val category = state.category
    LaunchedEffect(Unit) { model.load(category) }
    fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }.onFailure {
            Toast.makeText(context, "未找到可打开该链接的应用", Toast.LENGTH_SHORT).show()
        }
    }
    AnimatedDetailPage(
        target = selected, isDetail = { it != null }, label = "notice reader",
        previousPage = { null }, active = active, retainBase = true, onBack = { selected = null },
    ) { entry ->
        if (entry != null) {
            NoticeDetail(Headline(entry[0], entry[1], entry[2], entry[3]), model.web, { selected = null }, ::open)
        } else {
            InkScaffold("资讯通知", onBack = onBack, actions = {
                RefreshAction(state.loading) { model.load(category) }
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
                                    model.load(NoticeCategory.entries[index])
                                }
                            },
                        )
                    }
                }) { padding ->
                    LazyColumn(
                        state = scroll, modifier = Modifier.fillMaxSize(),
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
                            AnimatedContent(state.warning, label = "notice warning") { warning ->
                                if (warning != null) {
                                    AppCard(Modifier.fillMaxWidth().padding(top = 10.dp),
                                        insideMargin = PaddingValues(0.dp)) {
                                        SettingNavRow(warning, "打开学校网页") { open(category.url) }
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
                                    selected = listOf(item.title, item.date, item.url, item.source)
                                }
                            }
                        }
                        if (list?.next != null) item {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                TopBarAction(if (state.loadingMore) "正在加载…" else "加载更多", enabled = !state.loading, busy = state.loadingMore) {
                                    model.load(category, more = true)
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
private fun NoticeDetail(item: Headline, web: NoticeWeb, back: () -> Unit, open: (String) -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var content by remember(item) { mutableStateOf<Article?>(null) }
    var error by remember(item) { mutableStateOf<String?>(null) }
    LaunchedEffect(item, attempt) {
        error = null
        try {
            content = withContext(Dispatchers.IO) { NoticeParser.article(web.get(item.url), item) }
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
                NoticeReader(article, web, open, padding)
            }
        }
    }
}
