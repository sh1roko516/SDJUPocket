package com.sh1roko.sdjupocket.dev

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.platform.runtime.ExtensionSetting
import com.sh1roko.sdjupocket.ui.component.*
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.TextField

internal fun Entry.summary() = listOfNotNull(
    spec.settings.size.takeIf { it > 0 }?.let { "$it 项设置" },
    spec.inputs.size.takeIf { it > 0 }?.let { "$it 项服务" },
).joinToString(" · ")

@Composable
internal fun PluginSettings(destination: SettingsPage, state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val title = when (destination) {
        is SettingsPage.Service -> "服务来源"
        else -> "插件设置"
    }
    val scroll = rememberScrollState(destination.scrollOffset)
    DisposableEffect(destination) {
        onDispose { destination.scrollOffset = scroll.value }
    }
    InkScaffold(title = title, onBack = model::close, modifier = Modifier.imePadding()) { insets ->
        PageContent(insets, scrollState = scroll, contentPadding = PaddingValues(bottom = 30.dp)) {
            state.error?.let { Hint(it) }
            when (destination) {
                is SettingsPage.Index -> {
                    val items = inventory.entries.filter(inventory::configurable)
                        .sortedByDescending { it.spec.inputs.isNotEmpty() }
                    if (items.isEmpty()) {
                        SettingsSection("还没有可配置的插件") {
                            SettingsRow("从插件管理安装「任务清单」和任务来源示例，或导入带有设置的插件。")
                        }
                    } else {
                        SettingsSection("已注册设置") {
                            items.forEachIndexed { index, item ->
                                if (index != 0) SettingsRowDivider()
                                val status = when {
                                    inventory.config(item).damaged -> "需要重置"
                                    !item.enabled -> "已停用"
                                    else -> item.summary()
                                }
                                SettingNavRow(item.spec.name, "$status\n${item.spec.id}") {
                                    model.settings(SettingsPage.Plugin(item.spec.id))
                                }
                            }
                        }
                        Hint("在使用数据的插件里选择来源。每个插件的偏好单独保存在本机。")
                    }
                }
                is SettingsPage.Plugin -> Preferences(destination, state, model)
                is SettingsPage.Service -> ServiceSources(
                    inventory.byId.getValue(destination.owner), destination.capability, state, model,
                )
            }
        }
    }
}

@Composable
private fun Preferences(page: SettingsPage.Plugin, state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val item = inventory.byId.getValue(page.id)
    val spec = item.spec
    val config = inventory.config(item)
    var reset by rememberSaveable(item.digest) { mutableStateOf(false) }
    SettingsSection(spec.name) {
        val status = if (item.enabled) "版本 ${spec.version}" else "已停用 · 设置仍会保留"
        val permission = if (spec.permissions.isEmpty()) "未申请权限" else "未授权 · ${spec.permissions.joinToString("、")}"
        SettingsRow(spec.id, subtitle = "$status\n$permission")
        if (!config.damaged) spec.inputs.forEach { (key, label) ->
            SettingsRowDivider()
            val ref = config.sources[key]
            val provider = inventory.byId[ref?.id]
            val summary = when {
                ref == null -> "未选择"
                provider == null || !ref.matches(provider) -> "原来源不可用 · ${ref.id}"
                inventory.sample(item, key, provider) == null -> "暂不可用 · ${provider.spec.name}"
                else -> provider.spec.name
            }
            SettingNavRow("$label · 数据来源", summary) { model.settings(SettingsPage.Service(spec.id, key)) }
        }
    }
    if (!config.damaged && spec.settings.isNotEmpty()) {
        SettingsSection("偏好设置") {
            spec.settings.forEachIndexed { index, field ->
                key(field.key) {
                    if (index != 0) SettingsRowDivider()
                    PreferenceField(field, config.value(field), page.drafts, !state.busy) { value ->
                        model.configure(item, field.key, value)
                    }
                }
            }
        }
        if (spec.settings.any { it.type == "text" }) Hint("仅用于普通偏好，请勿填写账号、密码或密钥。")
    }
    if (config.overrides.isNotEmpty() || config.damaged) {
        SettingsSection(if (config.damaged) "设置已损坏，已暂停使用此插件" else "重置") {
            SettingActionRow("恢复默认设置", { reset = !reset })
            SettingsReveal(reset) {
                SettingsRowDivider()
                SettingActionRow(
                    if (config.damaged) "清除损坏的设置和来源选择" else "确认恢复 · 保留来源选择",
                    {
                        if (!state.busy) {
                            reset = false
                            page.drafts.clear()
                            model.reset(item)
                        }
                    }, danger = true,
                )
            }
        }
    }
}

@Composable
private fun PreferenceField(
    field: ExtensionSetting,
    saved: String,
    drafts: MutableMap<String, String>,
    enabled: Boolean,
    save: (String) -> Unit,
) {
    val draft = drafts[field.key] ?: saved
    LaunchedEffect(saved) {
        if (drafts[field.key] == saved) drafts.remove(field.key)
    }
    var editing by rememberSaveable { mutableStateOf(false) }
    when (field.type) {
        "toggle" -> SettingSwitchRow(field.title, saved.toBoolean(), { save(it.toString()) }, enabled = enabled)
        "choice" -> {
            SettingNavRow(field.title, saved) { editing = !editing }
            SettingsReveal(editing) {
                for (option in field.options) {
                    SettingChoiceRow(option, option == saved, {
                        if (enabled) {
                            if (option != saved) save(option)
                            editing = false
                        }
                    })
                }
            }
        }
        "range" -> {
            val number = draft.toInt()
            SettingValueRow(field.title, number.toString())
            Slider(
                value = number.toFloat(),
                valueRange = field.min.toFloat()..field.max.toFloat(),
                onValueChange = {
                    val value = field.min + ((it - field.min) / field.step).roundToInt() * field.step
                    drafts[field.key] = value.coerceIn(field.min, field.max).toString()
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
            )
            SettingsReveal(number.toString() != saved) {
                SettingActionRow("保存数值", { save(number.toString()) }, trailingText = "$number")
            }
        }
        "text" -> {
            var overflow by remember { mutableStateOf(false) }
            val focus = LocalFocusManager.current
            val valid = !overflow && field.accepts(draft)
            val commit = {
                if (enabled && valid) {
                    if (draft != saved) save(draft)
                    focus.clearFocus()
                }
            }
            TextField(
                value = draft,
                onValueChange = {
                    overflow = it.length > 80
                    if (!overflow) drafts[field.key] = it
                },
                label = field.title,
                singleLine = true, enabled = enabled,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            )
            SettingsReveal(overflow || draft != saved) {
                if (valid) SettingActionRow("保存文本", commit, trailingText = "${draft.length}/80")
                else SettingsRow("请限制在 80 字内，去掉首尾空格和特殊控制字符")
            }
        }
    }
}

@Composable
private fun ServiceSources(owner: Entry, capability: String, state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val selected = inventory.config(owner).sources[capability]
    val candidates = inventory.entries.filter { capability in it.spec.provides && it != owner }
    val current = candidates.firstOrNull { selected?.matches(it) == true }
    val preview = current?.let { inventory.sample(owner, capability, it) }
    SettingsSection(owner.spec.inputs.getValue(capability)) {
        val message = when {
            !owner.enabled -> "请先在插件管理启用 ${owner.spec.name}"
            selected == null -> "选择一个提供者以查看离线示例"
            preview == null -> "原来源不可用，已保留选择。可重新启用或选择其他来源。"
            else -> "示例数据 · $preview"
        }
        SettingsRow(current?.spec?.name ?: selected?.id ?: "尚未选择", subtitle = message)
        if (selected != null) {
            SettingsRowDivider()
            SettingActionRow("清除选择", { model.select(owner, capability, null) })
        }
    }
    if (candidates.isEmpty()) {
        SettingsSection("暂无提供者") { SettingsRow("请返回插件管理，安装提供 $capability 的插件。") }
    }
    for (item in candidates) key(item.digest) {
        val sample = inventory.sample(owner, capability, item)
        val damaged = inventory.config(item).damaged
        val settingsPage = SettingsPage.Plugin(item.spec.id)
        SettingsSection("${item.spec.id} · ${item.digest.take(10)}") {
            if (sample != null) {
                SettingChoiceRow(item.spec.name, current == item, {
                    if (current != item) model.select(owner, capability, item)
                }, subtitle = "示例 · $sample")
            } else {
                SettingsRow(item.spec.name, subtitle = when {
                    damaged -> "设置已损坏，请先重置"
                    !item.enabled -> "提供者已停用"
                    !owner.enabled -> "服务已停用"
                    capability !in item.spec.samples -> "没有离线示例，暂不可试读"
                    else -> "依赖未满足或存在循环"
                })
            }
            if (!damaged) {
                SettingsRowDivider()
                SettingSwitchRow("启用此插件", item.enabled, { model.toggleSource(item) },
                    subtitle = if (item.spec.permissions.isEmpty()) "影响所有使用它的服务 · 未申请权限"
                        else "影响所有使用它的服务 · 权限未授予", enabled = !state.busy)
            }
            if (inventory.configurable(item) && settingsPage !in state.pages) {
                SettingsRowDivider()
                SettingNavRow("提供者设置") { model.settings(settingsPage) }
            }
        }
    }
    Hint("${owner.spec.id} · $capability\n当前只试读包内的静态示例，不会访问网络或账号。")
}
