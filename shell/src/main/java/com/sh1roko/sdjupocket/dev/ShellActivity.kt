package com.sh1roko.sdjupocket.dev

import android.os.Bundle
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
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.theme.PocketTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

class ShellActivity : ComponentActivity() {
    private val model by viewModels<ShellModel>()

    override fun onStop() {
        if (!isChangingConfigurations) model.stopComputation()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PocketTheme(isDark = isSystemInDarkTheme(), seed = 0xFF137C83.toInt()) {
                PluginHome(model)
            }
        }
    }
}

@Composable
private fun PluginHome(model: ShellModel) {
    val state by model.ui.collectAsState()
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) model.importFile(uri)
    }
    val listScroll = rememberScrollState()
    BackHandler(state.selected != null || state.pages.isNotEmpty()) { model.close() }
    AnimatedContent(
        targetState = state,
        contentKey = { it.pages.lastOrNull() ?: it.selected?.digest },
        transitionSpec = {
            val direction = if (targetState.pages.size < initialState.pages.size ||
                (targetState.pages.isEmpty() && targetState.selected == null)
            ) -1 else 1
            (slideInHorizontally { direction * it / 4 } + fadeIn()) togetherWith
                (slideOutHorizontally { -direction * it / 4 } + fadeOut())
        },
        label = "plugin-navigation",
    ) { page ->
        val entry = page.selected
        val destination = page.pages.lastOrNull()
        if (destination != null) {
            PluginSettings(destination, page, model)
        } else if (entry != null) {
            PluginDetail(page, entry, model)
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
                Summary(inventory)
                if (inventory.entries.isNotEmpty()) {
                    SettingsSection("已安装") {
                        inventory.entries.forEachIndexed { i, item ->
                            if (i > 0) SettingsRowDivider()
                            val result = inventory.resolution.getValue(item.spec.id)
                            val status = when {
                                inventory.config(item).damaged -> "设置损坏"
                                !item.enabled -> "已停用"
                                result.ready -> "依赖就绪"
                                else -> "缺少依赖"
                            }
                            val source = if (page.examples.any { it.entry.digest == item.digest }) "示例" else "本地"
                            val origin = if (item.spec.execution != null) "$source · 计算" else source
                            SettingNavRow(item.spec.name, "$origin · ${item.spec.id}", status) { model.open(item) }
                        }
                    }
                }
                if (inventory.damaged.isNotEmpty()) SettingsSection("文件损坏，已跳过加载") {
                    inventory.damaged.forEach { name ->
                        SettingActionRow("移除损坏的包 " + name.take(8), { model.remove(name) })
                    }
                }
                val hints = stringArrayResource(R.array.example_guide)
                    .associate { it.substringBefore('|') to it.substringAfter('|') }
                val available = page.examples.filterNot { it.entry.spec.id in inventory.byId }
                    .sortedBy { hints.keys.indexOf(it.entry.spec.id) }
                if (available.isNotEmpty()) SettingsSection("可安装的示例") {
                    available.forEachIndexed { i, candidate ->
                        val item = candidate.entry
                        if (i > 0) SettingsRowDivider()
                        SettingNavRow(item.spec.name, subtitle = hints[item.spec.id]) {
                            model.open(item, candidate)
                        }
                    }
                }
                Hint("开发预览 · ${BuildConfig.VERSION_NAME}\n计算插件仅在手动运行时读取自己的设置。其他插件仅供预览。")
            }
        }
    }
}

@Composable
private fun Summary(inventory: Inventory) {
    val colors = MiuixTheme.colorScheme
    val total = inventory.entries.size
    val ready = inventory.resolution.values.count { it.ready }
    val damaged = inventory.entries.count { inventory.config(it).damaged }
    val blocked = inventory.entries.count { it.enabled } - ready
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        .background(Brush.linearGradient(listOf(colors.primary.copy(alpha = .16f),
            colors.primary.copy(alpha = .05f))), RoundedCornerShape(24.dp))
        .animateContentSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (total == 0) "试试本地计算" else "$ready 个插件依赖就绪",
            color = colors.primary, fontWeight = FontWeight.SemiBold, fontSize = 21.sp)
        Text(when {
            total == 0 -> stringResource(R.string.start_tip)
            damaged > 0 -> "$damaged 个插件的设置已损坏，请到插件设置中重置。"
            blocked > 0 -> "$blocked 个插件需要补齐依赖或重新选择来源，点开详情查看。"
            else -> "已安装 $total 个，已停用 ${total - ready} 个。"
        }, style = MiuixTheme.textStyles.body2, color = colors.onSurface)
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 16.dp))
}

@Composable
private fun PluginDetail(state: ShellState, entry: Entry, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val spec = entry.spec
    val installing = state.preview != null
    val collision = installing && spec.id in inventory.byId
    val bundled = state.examples.any { it.entry.digest == entry.digest }
    val resolution = remember(inventory, entry, installing) {
        if (installing && !collision) inventory.resolve(inventory.entries + entry).getValue(spec.id)
        else inventory.resolution.getValue(spec.id)
    }
    var removing by remember { mutableStateOf(false) }
    val affected = remember(inventory, entry) {
        if (installing) emptyList() else inventory.affectedBy(entry)
    }
    InkScaffold(
        title = if (installing) "安装预览" else "插件详情",
        onBack = model::close,
        actions = {
            if (installing && !collision) TopBarAction("安装", !state.busy, state.busy, model::install)
        },
    ) { insets ->
        PageContent(insets, contentPadding = PaddingValues(bottom = 30.dp)) {
            SettingsSection(if (bundled) "内置示例" else "本地文件 · 未验证发布者") {
                SettingsRow(spec.name, subtitle = "${spec.id}  ·  v${spec.version}")
                if (!installing) {
                    SettingsRowDivider()
                    SettingSwitchRow("启用插件", entry.enabled, { model.toggle() }, enabled = !state.busy)
                }
            }
            if (state.error != null) Hint(state.error)
            if (spec.execution == "compute@1" && !collision) {
                ComputePanel(state, model, installing, entry.enabled && !inventory.config(entry).damaged, bundled)
            }
            if (!installing && inventory.configurable(entry)) {
                SettingsSection("个性化") {
                    SettingNavRow("插件设置", subtitle = entry.summary()) {
                        model.settings(SettingsPage.Plugin(spec.id))
                    }
                }
            } else if (installing && (spec.settings.isNotEmpty() || spec.inputs.isNotEmpty())) {
                SettingsSection("安装后可配置") { SettingsRow(entry.summary()) }
            }
            if (collision) {
                Hint("已安装相同标识的插件。为避免替换其他来源的内容，请先移除原插件。")
            } else {
                SettingsSection("依赖状态") {
                    SettingsRow(when {
                        inventory.config(entry).damaged -> "设置损坏，请在插件设置中恢复默认"
                        !entry.enabled -> "已停用"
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
                    val providers = if (collision) null else resolution.providers[capability]
                    SettingsRow(capability, subtitle = providers?.takeIf { it.isNotEmpty() }?.joinToString("、") {
                        inventory.byId.getValue(it).spec.name
                    })
                }
            }
            if (spec.permissions.isNotEmpty()) SettingsSection("声明的权限 · 未授予") {
                spec.permissions.forEach { SettingsRow(it) }
            }
            if (spec.execution == null) Hint("此格式仅供预览，不运行插件代码。")
            Hint("SHA-256  ${entry.digest}")
            if (!installing && !state.running) SettingsSection("管理") {
                SettingsReveal(!removing) {
                    SettingActionRow("卸载插件", { removing = true })
                }
                SettingsReveal(removing) {
                    SettingsRow("确认卸载？", subtitle = "将移除此插件及其设置。其他插件保留，引用此来源的服务不会自动换源。")
                    SettingActionRow("确认卸载", { model.remove(entry.fileName) }, danger = true, trailingText = "移除")
                    SettingActionRow("取消", { removing = false })
                }
            }
        }
    }
}

@Composable
private fun ComputePanel(state: ShellState, model: ShellModel, installing: Boolean, enabled: Boolean, bundled: Boolean) {
    SettingsSection("本地计算") {
        Column(Modifier.animateContentSize()) {
            when {
                installing -> SettingsRow("安装后可手动运行", subtitle = "在独立进程中读取此插件的设置，返回纯文本。不能访问账号、网络和文件。")
                !enabled -> SettingsRow("暂不可运行", subtitle = "请先启用插件并确认设置正常。")
                else -> {
                    val result = state.outcome
                    when {
                        state.running -> SettingsRow("正在计算…", subtitle = "离开本页将停止运行")
                        result is ComputeResult.Text -> SettingsRow("插件输出", subtitle = result.value)
                        result is ComputeResult.Failure -> SettingsRow("未完成", subtitle = result.hint)
                        else -> SettingsRow(
                            "在独立进程中运行",
                            subtitle = if (bundled) "仅使用此插件已保存的设置，返回纯文本。"
                            else "来自本地文件，发布者未验证。只向它提供自己的设置，请勿填写敏感信息。",
                        )
                    }
                    SettingsRowDivider()
                    if (state.running) SettingActionRow("停止计算", model::stopComputation)
                    else SettingActionRow(if (result == null) "运行一次" else "重新运行", model::compute,
                        trailingText = "QuickJS · 离线")
                }
            }
        }
    }
}
