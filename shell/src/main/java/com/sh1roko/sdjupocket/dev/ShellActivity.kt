package com.sh1roko.sdjupocket.dev

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.theme.PocketTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

class ShellActivity : ComponentActivity() {
    private val model by viewModels<ShellModel>()

    override fun onStart() {
        super.onStart()
        model.checkExpiry()
        model.refreshReminders()
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            model.stopSync()
            model.stopComputation()
        }
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) model.openReminder(intent)
        setContent {
            PocketTheme(isDark = isSystemInDarkTheme(), seed = 0xFF137C83.toInt()) {
                PluginHome(model)
            }
        }
    }
}

// Plugin code can neither choose a destination nor pass data to the external app.
private fun openChaoxing(context: Context) {
    val opened = runCatching {
        val app = context.packageManager.getLaunchIntentForPackage("com.chaoxing.mobile")
        if (app != null) context.startActivity(app)
        app != null
    }.getOrDefault(false)
    if (!opened) runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, "https://i.mooc.chaoxing.com/space/index".toUri()))
    }.onFailure { Toast.makeText(context, "未找到学习通或可用浏览器", Toast.LENGTH_SHORT).show() }
}

@Composable
private fun PluginHome(model: ShellModel) {
    val state by model.ui.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val active = state.display
    if (active?.frame != null && !state.busy) {
        LaunchedEffect(lifecycle, active) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.preload(active) }
        }
    }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) model.importFile(uri)
    }
    val listScroll = rememberScrollState()
    val overviewScroll = rememberScrollState()
    BackHandler(!state.home || state.managing && state.inventory?.overview?.isNotEmpty() == true) {
        model.navigateBack()
    }
    state.trial?.let { SourceTrialDialog(it, state, model) }
    state.display?.proposal?.let { proposal ->
        SchoolActionDialog(proposal, state, model)
    }
    AnimatedContent(
        targetState = state,
        contentKey = { screen ->
            when {
                screen.onOverview -> "overview"
                screen.display != null -> "page/${screen.selected?.digest}"
                screen.preview != null -> "preview/${screen.selected?.digest}"
                else -> screen.pages.lastOrNull() ?: screen.selected?.digest
            }
        },
        transitionSpec = {
            val direction = if ((initialState.display != null && targetState.display == null) ||
                targetState.pages.size < initialState.pages.size ||
                (targetState.pages.isEmpty() && targetState.selected == null)
            ) -1 else 1
            (slideInHorizontally { direction * it / 4 } + fadeIn()) togetherWith
                (slideOutHorizontally { -direction * it / 4 } + fadeOut())
        },
        label = "plugin-navigation",
    ) { page ->
        val entry = page.selected
        val destination = page.pages.lastOrNull()
        val display = page.display
        if (display != null && entry != null) {
            val context = LocalContext.current
            val bundled = page.examples.any { it.entry.digest == entry.digest }
            PluginPage(
                neighbours = display.neighbours,
                entry = entry, page = display.frame?.content, busy = page.running || (page.busy && !page.syncing), error = display.error,
                onEvent = model::sendEvent, onRetry = { model.retryPage(display) },
                onBack = {
                    if (model.ui.value.display === display) {
                        if (bundled && display.frame?.content?.title?.isNotEmpty() == true) model.navigateBack()
                        else model.close()
                    }
                },
                bundled = bundled,
                simulated = remember(page.inventory, entry) {
                    page.inventory?.schoolParticipants(entry)?.any { !it.campusReader } == true
                },
                onRefresh = if (page.inventory?.canReadLearning(entry) == true) {
                    { model.syncLearning(page) }
                } else null,
                accountLabel = if (entry.spec.sourceModes.isEmpty()) "账号" else "来源",
                onAccount = when {
                    entry.spec.sourceModes.isNotEmpty() -> { { model.sourcesFromPage(page) } }
                    entry.usesLearning -> { { model.learningFromPage(page) } }
                    entry.spec.requests.isNotEmpty() -> { { model.schoolFromPage(page) } }
                    else -> null
                },
                onExternal = if (entry.learningReader) { { openChaoxing(context) } } else null,
                externalLabel = "打开学习通",
                onTick = if (entry.learningReader) { { model.tick(page) } } else null,
                syncing = page.syncing,
                syncError = page.error ?: if (entry.usesLearning && page.inventory?.learning?.paused == true)
                    "登录已过期，当前显示本地记录。请前往账号页重新验证。" else null,
            )
        } else if (destination != null) {
            PluginSettings(destination, page, model)
        } else if (entry != null) {
            PluginDetail(page, entry, model)
        } else if (page.onOverview) {
            OverviewScreen(page, model, overviewScroll)
        } else {
            PageContent(
                insets = WindowInsets.safeDrawing.asPaddingValues(),
                contentPadding = PaddingValues(bottom = 32.dp),
                scrollState = listScroll,
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 18.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("插件管理", color = MiuixTheme.colorScheme.onBackground, fontSize = 29.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    if (page.managing && page.inventory?.overview?.isNotEmpty() == true) {
                        TopBarAction("概览", enabled = !page.busy, onClick = model::close)
                    }
                    TopBarAction("设置", enabled = page.inventory != null && !page.busy) {
                        model.settings(SettingsPage.Index())
                    }
                    TopBarAction("导入", enabled = page.inventory != null && !page.busy, busy = page.busy) {
                        picker.launch(arrayOf("*/*"))
                    }
                }
                if (page.error != null) SettingsSection("操作未完成") {
                    SettingsRow(page.error)
                    SettingActionRow("重新读取插件", model::reload)
                }
                val inventory = page.inventory ?: return@PageContent
                if (page.damagedStore) SettingsSection("本地服务记录损坏") {
                    var confirm by remember { mutableStateOf(false) }
                    SettingActionRow("重置损坏的记录", { confirm = !confirm })
                    SettingsReveal(confirm) {
                        SettingsRow("会清空所有插件的本地记录和待收事件。已安装的插件、偏好和来源选择将保留。")
                        SettingActionRow("确认重置所有服务记录", model::resetDamagedData, danger = true)
                    }
                }
                Summary(inventory)
                if (inventory.overview.isEmpty() && inventory.entries.any { it.supportsOverview }) {
                    Hint("打开支持概览的插件详情，配置来源后点「添加到概览」。")
                }
                val hints = stringArrayResource(R.array.example_guide)
                    .associate { it.substringBefore('|') to it.substringAfter('|') }
                val (pageExamples, others) = page.examples.filterNot { it.entry.spec.id in inventory.byId }
                    .sortedBy { hints.keys.indexOf(it.entry.spec.id) }
                    .partition { it.entry.isPage }
                val (schoolExamples, available) = others.partition { it.entry.spec.requests.isNotEmpty() }
                val pages = inventory.entries.filter { it.isPage }
                if (pages.isNotEmpty() || pageExamples.isNotEmpty()) SettingsSection("插件页面") {
                    pages.forEachIndexed { index, item ->
                        if (index != 0) SettingsRowDivider()
                        val pending = inventory.pendingSchoolPlugin(item)
                        val status = when {
                            inventory.config(item).damaged -> "设置损坏"
                            !item.enabled -> "已停用"
                            pending != null -> inventory.schoolStatus(pending).label()
                            item.usesLearning && (!inventory.canReadLearning(item) || inventory.learning.paused) -> inventory.learning.label(item)
                            inventory.resolution[item.spec.id]?.ready != true -> "缺少依赖"
                            inventory.sourceGap(item) != null -> "待授权"
                            else -> "查看详情"
                        }
                        val bundled = page.examples.any { it.entry.digest == item.digest }
                        val summary = if (bundled) hints[item.spec.id] else "本地插件 · ${item.spec.id}"
                        SettingNavRow(item.spec.name, summary, status) { model.open(item) }
                    }
                    pageExamples.forEachIndexed { index, candidate ->
                        if (pages.isNotEmpty() || index != 0) SettingsRowDivider()
                        val item = candidate.entry
                        SettingNavRow(item.spec.name, hints[item.spec.id], "安装预览") { model.open(item, candidate) }
                    }
                }
                SettingsSection("学校服务") {
                    SchoolAccountLink(inventory, model)
                    for (candidate in schoolExamples) {
                        SettingsRowDivider()
                        val item = candidate.entry
                        SettingNavRow(item.spec.name, hints[item.spec.id], "安装预览") {
                            model.open(item, candidate)
                        }
                    }
                }
                val installed = inventory.entries.filterNot { it.isPage }.sortedByDescending { it.spec.requests.isNotEmpty() }
                if (installed.isNotEmpty()) {
                    SettingsSection("已安装") {
                        installed.forEachIndexed { i, item ->
                            if (i > 0) SettingsRowDivider()
                            val result = inventory.resolution.getValue(item.spec.id)
                            val pending = inventory.pendingSchoolPlugin(item)
                            val status = when {
                                inventory.config(item).damaged -> "设置损坏"
                                !item.enabled -> "已停用"
                                pending != null -> inventory.schoolStatus(pending).label()
                                result.ready && inventory.sourceGap(item) != null -> "待授权"
                                result.ready -> "依赖就绪"
                                else -> "缺少依赖"
                            }
                            val source = if (page.examples.any { it.entry.digest == item.digest }) "示例" else "本地"
                            val origin = when {
                                item.isService -> "$source · 服务"
                                item.spec.execution != null -> "$source · 计算"
                                else -> source
                            }
                            SettingNavRow(item.spec.name, "$origin · ${item.spec.id}", status) { model.open(item) }
                        }
                    }
                }
                if (inventory.damaged.isNotEmpty()) SettingsSection("文件损坏，已跳过加载") {
                    inventory.damaged.forEach { name ->
                        SettingActionRow("移除损坏的包 " + name.take(8), { model.remove(name) })
                    }
                }
                if (available.isNotEmpty()) SettingsSection("可安装的示例") {
                    available.forEachIndexed { i, candidate ->
                        val item = candidate.entry
                        if (i > 0) SettingsRowDivider()
                        SettingNavRow(item.spec.name, subtitle = hints[item.spec.id]) {
                            model.open(item, candidate)
                        }
                    }
                }
                Hint("开发预览 · ${BuildConfig.VERSION_NAME}\n插件仅在手动运行、授权调用或订阅后执行。")
            }
        }
    }
}

@Composable
private fun Summary(inventory: Inventory) {
    val colors = MiuixTheme.colorScheme
    val total = inventory.entries.size
    val resolved = inventory.entries.filter { inventory.resolution.getValue(it.spec.id).ready }
    val pending = resolved.count { inventory.sourceGap(it) != null || inventory.pendingSchoolPlugin(it) != null ||
        it.usesLearning && !inventory.canReadLearning(it) }
    val ready = resolved.size - pending
    val damaged = inventory.entries.count { inventory.config(it).damaged }
    val blocked = inventory.entries.count { it.enabled } - resolved.size
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        .background(Brush.linearGradient(listOf(colors.primary.copy(alpha = .16f),
            colors.primary.copy(alpha = .05f))), RoundedCornerShape(24.dp))
        .animateContentSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (total == 0) "体验插件协作" else "$ready 个插件已就绪",
            color = colors.primary, fontWeight = FontWeight.SemiBold, fontSize = 21.sp)
        Text(when {
            total == 0 -> stringResource(R.string.start_tip)
            damaged > 0 -> "$damaged 个插件的设置已损坏，请到插件设置中重置。"
            blocked > 0 -> "$blocked 个插件需要补齐依赖或重新选择来源，点开详情查看。"
            pending > 0 -> "$pending 个插件待配置，打开详情查看下一步。"
            else -> "已安装 $total 个，已停用 ${total - ready} 个。"
        }, style = MiuixTheme.textStyles.body2, color = colors.onSurface)
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 16.dp))
}

private fun Entry.pageAccess(): String {
    val trigger = when {
        supportsOverview -> "打开页面、操作控件或在概览显示已订阅的卡片时运行。"
        spec.provides.isEmpty() -> "打开页面或操作控件时运行。"
        else -> "打开页面、操作控件或其他插件经授权调用其服务时运行。"
    }
    val access = listOfNotNull(
        localAccess().takeIf { spec.permissions.isNotEmpty() },
        "经授权的服务来源".takeIf { spec.inputs.isNotEmpty() },
    )
    return if (access.isEmpty()) trigger else trigger + "运行时可用 · ${access.joinToString("、")}。"
}

private enum class DetailAction { UPDATE, ROLLBACK, REMOVE }

// Reopening the same action must never revalidate a callback from the previous confirmation.
private class Confirmation(val action: DetailAction)

@Composable
private fun PluginDetail(state: ShellState, entry: Entry, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val spec = entry.spec
    val installing = state.preview != null
    val installed = if (installing) inventory.byId[spec.id] else null
    val previous = if (installing) null else inventory.previous[spec.id]
    val blocker = installed?.updateBlocker(entry)
    val bundled = state.examples.any { it.entry.digest == entry.digest }
    val resolution = remember(inventory, entry, installing) {
        if (installing && installed == null) inventory.resolve(inventory.entries + entry).getValue(spec.id)
        else inventory.resolution.getValue(spec.id)
    }
    val affected = remember(inventory, entry) {
        if (installing) emptyList() else inventory.affectedBy(entry)
    }
    var pending by remember(state) { mutableStateOf<Confirmation?>(null) }
    val shown = pending
    fun review(action: DetailAction) {
        if (state.busy || model.ui.value !== state || pending !== shown) return
        pending = if (shown?.action == action) null else Confirmation(action)
    }
    fun confirm(action: DetailAction, apply: () -> Unit) {
        if (shown?.action != action || pending !== shown || state.busy || model.ui.value !== state) return
        pending = null
        apply()
    }
    fun back() {
        if (model.ui.value !== state) return
        if (pending != null) pending = null else model.close()
    }
    BackHandler(shown != null) { back() }
    InkScaffold(
        title = when {
            installed != null -> "更新预览"
            installing -> "安装预览"
            else -> "插件详情"
        },
        onBack = ::back,
        actions = {
            if (installing && installed == null) TopBarAction("安装", !state.busy, state.busy) {
                if (model.ui.value === state) model.install()
            }
        },
    ) { insets ->
        PageContent(insets, contentPadding = PaddingValues(bottom = 30.dp)) {
            SettingsSection(when {
                bundled -> "内置示例"
                entry.signer != null -> "本地文件 · 签名已验证"
                else -> "本地文件 · 未验证发布者"
            }) {
                val version = if (installed == null) "${spec.id}  ·  v${spec.version}"
                    else "${spec.id}\n当前 v${installed.spec.version}  →  导入 v${spec.version}"
                SettingsRow(spec.name, subtitle = version)
                if (installed != null && installed.spec.name != spec.name) {
                    SettingsRow("当前名称", subtitle = installed.spec.name)
                }
                if (blocker != null) {
                    SettingsRowDivider()
                    SettingsRow("无法更新", subtitle = blocker)
                } else if (entry.signer != null) {
                    SettingsRowDivider()
                    SettingsRow(
                        if (installed != null) "签名密钥与当前版本一致" else "签名仅用于核对更新来源",
                        subtitle = "签名不代表官方认证。请自行核对发布者身份。",
                    )
                }
                if (!installing) {
                    SettingsRowDivider()
                    SettingSwitchRow("启用插件", entry.enabled, { model.toggle() }, enabled = !state.busy)
                }
            }
            if (state.error != null) Hint(state.error)
            if (installed != null && blocker == null) {
                PageUpdatePanel(
                    inventory, installed, entry, rollback = false, busy = state.busy,
                    reviewing = shown?.action == DetailAction.UPDATE,
                    onReview = { review(DetailAction.UPDATE) },
                    onConfirm = { confirm(DetailAction.UPDATE) { model.update(installed) } },
                )
            }
            if (entry.usesLearning && !installing) {
                SettingsSection("账号与授权") { LearningLink(inventory, model, entry) }
                if (entry.learningReader) ChaoxingReminderSettings(state, model, entry)
            }
            if (spec.execution != null && installed == null) {
                ComputePanel(state, model, entry, installing, entry.enabled && !inventory.config(entry).damaged, bundled)
            }
            if (!installing && !state.running && entry.isPage && spec.sourceModes.isNotEmpty() &&
                inventory.sourceGap(entry) == null
            ) SettingsSection("服务来源") {
                for ((key, label) in spec.inputs) if (key in spec.sourceModes) {
                    SettingNavRow("配置$label", subtitle = "管理来源和授权") {
                        model.settings(SettingsPage.Service(spec.id, key))
                    }
                }
            }
            if (!installing && !state.running && entry.supportsOverview) {
                OverviewPreference(entry, state, model)
            }
            if (!installing && !state.running) SurfaceSettings(entry, state, model)
            if (previous != null && !state.running) {
                PageUpdatePanel(
                    inventory, entry, previous, rollback = true, busy = state.busy,
                    reviewing = shown?.action == DetailAction.ROLLBACK,
                    onReview = { review(DetailAction.ROLLBACK) },
                    onConfirm = { confirm(DetailAction.ROLLBACK) { model.rollback(entry, previous) } },
                )
            }
            if (!installing && inventory.configurable(entry)) {
                SettingsSection("个性化") {
                    SettingNavRow("插件设置", subtitle = entry.summary()) {
                        model.settings(SettingsPage.Plugin(spec.id))
                    }
                }
            } else if (installing && blocker == null && (spec.settings.isNotEmpty() || spec.inputs.isNotEmpty())) {
                SettingsSection(if (installed == null) "安装后可配置" else "更新后可配置") { SettingsRow(entry.summary()) }
            }
            if (installed == null) {
                SettingsSection("依赖状态") {
                    SettingsRow(when {
                        inventory.config(entry).damaged -> "设置损坏，请在插件设置中恢复默认"
                        !entry.enabled -> "已停用"
                        !installing && resolution.ready && inventory.sourceGap(entry) != null -> "服务来源待授权"
                        resolution.ready -> "依赖已满足"
                        else -> "等待补齐依赖"
                    }, subtitle = resolution.issues.takeIf { entry.enabled && !inventory.config(entry).damaged && it.isNotEmpty() }?.joinToString("\n"))
                    if (affected.isNotEmpty()) {
                        SettingsRowDivider()
                        SettingsRow("停用或卸载后受影响", subtitle = affected.joinToString("、") { it.spec.name })
                    }
                }
            }
            if (spec.provides.isNotEmpty()) SettingsSection("提供的能力") {
                spec.provides.forEach { SettingsRow(it) }
            }
            if (spec.dependencies.isNotEmpty() || spec.requires.isNotEmpty()) SettingsSection("所需插件与能力") {
                spec.dependencies.forEach { (id, version) -> SettingsRow(id, subtitle = "最低版本 $version") }
                spec.requires.forEach { capability ->
                    val providers = if (installed != null) null else resolution.providers[capability]
                    SettingsRow(capability, subtitle = providers?.takeIf { it.isNotEmpty() }?.joinToString("、") {
                        inventory.byId.getValue(it).spec.name
                    })
                }
            }
            if (spec.requests.isNotEmpty()) {
                SettingsSection("申请的学校权限") {
                    spec.requests.forEachIndexed { index, request ->
                        if (index > 0) SettingsRowDivider()
                        SettingsRow(request.title(), subtitle = request.description())
                    }
                }
            }
            if (entry.isService) {
                SettingsSection("本地能力") {
                    SettingsRow(entry.localAccess(), subtitle = "仅能使用已授权的服务。无法直接读取登录凭据、访问网络或系统文件。")
                }
            } else if (spec.permissions.isNotEmpty()) SettingsSection("声明的权限 · 未授予") {
                spec.permissions.forEach { SettingsRow(it) }
            }
            if (spec.execution == null) Hint("此格式仅供预览，不运行插件代码。")
            entry.signer?.let { Hint("签名公钥指纹 · SHA-256\n$it") }
            Hint("插件包 · SHA-256\n${entry.digest}")
            if (!installing && !state.running) SettingsSection("管理") {
                SettingsReveal(shown?.action != DetailAction.REMOVE) {
                    SettingActionRow("卸载插件", { review(DetailAction.REMOVE) })
                }
                SettingsReveal(shown?.action == DetailAction.REMOVE) {
                    val versions = if (previous == null) "此插件" else "当前版本和可回退的上一版"
                    SettingsRow("确认卸载？", subtitle = "将移除${versions}及其设置和记录。其他插件保留，引用此来源的服务不会自动换源。")
                    SettingActionRow("确认卸载", {
                        confirm(DetailAction.REMOVE) { model.remove(entry.fileName, entry) }
                    }, danger = true, trailingText = "移除")
                    SettingActionRow("取消", { review(DetailAction.REMOVE) })
                }
            }
        }
    }
}

@Composable
private fun ComputePanel(
    state: ShellState, model: ShellModel, entry: Entry, installing: Boolean, enabled: Boolean, bundled: Boolean,
) {
    val inventory = requireNotNull(state.inventory)
    val missing = if (installing) null else inventory.sourceGap(entry)
    val pending = if (installing) null else inventory.pendingSchoolPlugin(entry)
    val section = when {
        entry.isPage -> "插件页面"
        entry.isService -> "插件服务"
        else -> "本地计算"
    }
    SettingsSection(section) {
        Column(Modifier.animateContentSize()) {
            when {
                installing && "school.action" in entry.spec.permissions -> SettingsRow("安装后需授权",
                    subtitle = "选择模拟账号并允许查询即可浏览。选课与退课分别授权，每次操作都需要你确认。")
                installing && entry.campusReader -> SettingsRow("上海电机学院 · ${entry.campusScope}",
                    subtitle = "登录校园账号并单独授权后可读取真实教务数据。安装不会自动授予权限。")
                installing && entry.spec.requests.isNotEmpty() -> SettingsRow("安装后需授权",
                    subtitle = "选择模拟账号并单独授权查询。安装不会自动授予学校权限。")
                installing && entry.isPage -> SettingsRow("安装后手动打开", subtitle =
                    "页面使用应用内的原生控件。${entry.pageAccess()}")
                installing && entry.isService -> SettingsRow("安装后可手动运行",
                    subtitle = "运行时可用 · ${entry.localAccess()}。作为来源时，其他插件只有经你授权才可调用。")
                installing -> SettingsRow("安装后可手动运行", subtitle = "在独立进程中读取此插件的设置，返回纯文本。不能访问账号、网络和文件。")
                !enabled -> SettingsRow("暂不可运行", subtitle = "请先启用插件并确认设置正常。")
                pending != null -> SchoolSetupRow(pending, state, model, inventory.schoolStatus(pending))
                entry.learningReader && inventory.entries.none { it.learningAdapter } &&
                    "adapter.chaoxing" !in inventory.byId && state.examples.any { it.entry.learningAdapter } ->
                    SettingNavRow("安装学习通适配器", subtitle = "安装内置来源，再选择是否允许读取学习记录") {
                        model.installChaoxingAdapter()
                    }
                entry.learningReader && inventory.entries.none { it.learningAdapter && it.enabled } &&
                    inventory.byId["adapter.chaoxing"]?.learningAdapter == true ->
                    SettingActionRow("启用学习通适配器", { model.toggleSource(inventory.byId.getValue("adapter.chaoxing")) })
                entry.isService && inventory.resolution[entry.spec.id]?.ready != true && missing == null ->
                    SettingsRow("暂不可运行", subtitle = "请先补齐下方列出的依赖。")
                missing != null -> {
                    val owner = missing.owner
                    val key = missing.capability
                    val label = owner.spec.inputs.getValue(key)
                    SettingNavRow("配置$label", subtitle =
                        if (key in owner.spec.sourceModes) "为「${owner.spec.name}」选择并试读来源"
                        else "安装或启用提供者，并明确授权使用") {
                        model.settings(SettingsPage.Service(owner.spec.id, key))
                    }
                }
                entry.usesLearning && !inventory.canReadLearning(entry) &&
                    (entry.learningReader || inventory.learning.session != null) ->
                    SettingsRow("暂不可读取", subtitle = "请在学习通账号中登录并授权当前插件。")
                else -> {
                    val result = state.outcome
                    if (inventory.schoolStatus(entry) == SchoolStatus.READY && !state.running) {
                        SchoolAccessLink(entry, inventory, model)
                        SettingsRowDivider()
                    }
                    when {
                        state.running -> SettingsRow(if (entry.isService) "正在运行…" else "正在计算…", subtitle = "离开本页将停止运行")
                        result is ComputeResult.Text -> SettingsRow("插件输出", subtitle = result.value)
                        result is ComputeResult.Failure -> SettingsRow("未完成", subtitle = result.hint)
                        entry.isPage -> SettingsRow(
                            when {
                                bundled -> "内置页面插件"
                                entry.signer != null -> "本地插件 · 签名已验证"
                                else -> "本地插件 · 发布者未验证"
                            },
                            subtitle = entry.pageAccess(),
                        )
                        entry.campusReader -> SettingsRow(
                            if (bundled) "上海电机学院 · ${entry.campusScope}" else "发布者未验证，请核对来源",
                            subtitle = "经授权读取已登录校园账号的${entry.campusScope}。可在学校账号中撤销授权。",
                        )
                        entry.spec.requests.isNotEmpty() -> SettingsRow(
                            if (bundled) "模拟教务查询" else "发布者未验证，请核对来源",
                            subtitle = "仅使用本地模拟数据，查询不会产生实际选课或退课操作。",
                        )
                        entry.isService -> SettingsRow(
                            if (bundled) "在独立进程中运行" else "发布者未验证，请核对来源",
                            subtitle = "运行时可用 · ${entry.localAccess()}" +
                                if (entry.spec.inputs.isEmpty()) "" else "，可调用已授权的来源",
                        )
                        else -> SettingsRow(
                            "在独立进程中运行",
                            subtitle = if (bundled) "仅使用此插件已保存的设置，返回纯文本。"
                            else "来自本地文件，发布者未验证。只向它提供自己的设置，请勿填写敏感信息。",
                        )
                    }
                    SettingsRowDivider()
                    if (state.running) SettingActionRow(if (entry.isService) "停止运行" else "停止计算", model::stopComputation)
                    else if (entry.isPage) SettingActionRow("打开页面", model::compute, trailingText = "原生界面")
                    else SettingActionRow(if (result == null) "运行一次" else "重新运行", model::compute,
                        trailingText = if (inventory.schoolParticipants(entry).any { it.campusReader })
                            "QuickJS · 教务" else "QuickJS · 离线")
                }
            }
        }
    }
}
