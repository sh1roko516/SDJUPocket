package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sh1roko.sdjupocket.extensions.*
import com.sh1roko.sdjupocket.ui.component.*
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A composition key is only a hash. Validate saved input against the original address too. */
internal fun PluginEditorKey.restoreInputs(raw: List<String>, count: Int): List<String>? {
    val address = address()
    if (raw.size != address.size + count || raw.take(address.size) != address) return null
    return raw.drop(address.size)
}

/** No projection, activation or plugin callback runs in the editor. The preview uses sample labels. */
@Composable
internal fun PluginSettingsDialog(
    binding: CardBinding,
    saved: SavedCardPreferences?,
    request: PluginEditorKey,
    scopeLabel: String,
    saving: Boolean = false,
    draft: Boolean = false,
    onDismiss: () -> Unit,
    onApply: (SavedCardPreferences?) -> Unit,
) {
    val pkg = binding.install.pkg
    val card = binding.card
    val origin = binding.install.settingsOrigin
    val schema = card.settings
    val foreign = saved != null && !origin.accepts(saved.origin)
    val initial = remember(binding, saved) { schema?.resolve(if (foreign) null else saved?.choices) }
    val review = foreign || initial?.review == true || (schema == null && saved != null)
    val fields = schema?.fields.orEmpty()
    key(request) {
        fun defaults() = fields.map { initial?.values?.get(it.id) ?: it.initial }
        val inputSaver = remember(request, fields.size, initial) {
            Saver<List<String>, ArrayList<String>>(
                save = { request.address().apply { addAll(it) } },
                restore = { request.restoreInputs(it, fields.size) ?: defaults() },
            )
        }
        var inputs by rememberSaveable(stateSaver = inputSaver) {
            mutableStateOf(defaults())
        }
        var reset by rememberSaveable { mutableStateOf(false) }
        var preview by rememberSaveable { mutableStateOf(false) }
        val values = fields.mapIndexed { index, field -> field.id to inputs[index] }.toMap()
        val valid = fields.all { it.accepts(values.getValue(it.id)) }
        val changed = if (reset) saved != null else review || values != initial?.values
        val selection = remember(values, reset, valid, origin, schema) {
            if (schema == null || !valid || reset) null else SavedCardPreferences(origin, schema.save(values))
        }
        fun update(index: Int, value: String) {
            if (saving) return
            reset = false
            inputs = inputs.mapIndexed { i, old -> if (i == index) value else old }
        }
        val colors = MiuixTheme.colorScheme
        val styles = MiuixTheme.textStyles
        Dialog(onDismissRequest = { if (!saving) onDismiss() }) {
            val focus = LocalFocusManager.current
            val reveal = remember { BringIntoViewRequester() }
            Card(Modifier.fillMaxWidth().imePadding().resultEntrance(), insideMargin = PaddingValues(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TopBarAction("取消", enabled = !saving, onClick = onDismiss)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text("显示设置", Modifier.semantics { heading() }, style = styles.title3)
                    }
                    TopBarAction(
                        if (saving) "保存中" else if (draft) "应用" else "保存",
                        enabled = valid && changed && !saving, busy = saving,
                    ) { onApply(selection) }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    SettingsRow(binding.title, subtitle = "${binding.install.originLabel} · ${pkg.name}\n$scopeLabel")
                    if (review) WorkspaceHint(when {
                        foreign -> "安装来源已变化。未读取旧设置，保存后将替换原有配置。"
                        schema == null -> "此版本不再提供设置。确认后将清除此卡片的旧配置。"
                        else -> "配置版本或选项已变化。已保留兼容项，请核对后保存。"
                    })
                    SettingsRowDivider()
                    if (schema != null) {
                        fields.forEachIndexed { index, field ->
                            key(field.id) {
                                when (field.kind) {
                                    SettingKind.Toggle -> SettingSwitchRow(
                                        field.label, inputs[index] == "on",
                                        { update(index, if (it) "on" else "off") }, enabled = !saving,
                                    )
                                    SettingKind.Choice -> PluginChoice(field, inputs[index], !saving) { update(index, it) }
                                    SettingKind.Text -> PluginNote(field, inputs[index], !saving) { update(index, it) }
                                }
                            }
                        }
                        if (fields.any { it.kind == SettingKind.Text }) {
                            WorkspaceHint("备注会显示在卡片上，请勿填写密码、验证码或其他敏感信息。")
                        }
                        SettingsRowDivider()
                        SettingActionRow("效果预览", {
                            focus.clearFocus()
                            preview = !preview
                        }, trailingText = if (preview) "收起" else "展开")
                        SettingsReveal(preview, onRevealed = { if (valid) reveal.bringIntoView() }) {
                            if (!valid) WorkspaceHint("请先修正上方的备注。")
                            else Box(
                                Modifier.fillMaxWidth().bringIntoViewRequester(reveal).padding(horizontal = 12.dp)
                                    .background(colors.primary.copy(alpha = 0.07f), RoundedCornerShape(16.dp))
                                    .padding(top = 16.dp),
                            ) {
                                PluginCardPreview(pkg, binding.configured(selection).display)
                            }
                        }
                        if (saved != null || changed) {
                            SettingActionRow(
                                if (reset) "已恢复默认，确认后生效" else "恢复默认",
                                {
                                    if (!saving) {
                                        inputs = fields.map { it.initial }
                                        reset = true
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginChoice(field: SettingField, value: String, enabled: Boolean, update: (String) -> Unit) {
    val labels = field.options.values.toList()
    val ids = field.options.keys.toList()
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(field.label, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MiuixTheme.textStyles.body1)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale
            val width = (labels.size * (labels.maxOf { it.length } * 16f * scale + 20f) + 32f).dp
            if (labels.size <= 3 && scale <= 1.3f && width <= maxWidth) {
                SegmentedTextSwitch(
                    labels, ids.indexOf(value), { update(ids[it]) },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp), equalWidth = true, enabled = enabled,
                )
            } else Column(Modifier.selectableGroup().pageInteraction(enabled)) {
                ids.forEachIndexed { index, id -> SettingChoiceRow(labels[index], id == value, { update(id) }) }
            }
        }
    }
}

@Composable
private fun PluginNote(field: SettingField, value: String, enabled: Boolean, update: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val valid = field.accepts(value)
    var overflow by remember(field.id, value) { mutableStateOf(false) }
    TextField(
        value = value,
        onValueChange = {
            overflow = it.length > CardPreferences.MAX_TEXT
            if (!overflow) update(it)
        },
        label = field.label,
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
    if (overflow || !valid || value.length >= CardPreferences.MAX_TEXT - 10) {
        Text(
            when {
                overflow -> "超出 ${CardPreferences.MAX_TEXT} 字限制，原内容已保留。请缩短后再输入。"
                value.isBlank() -> "内容不能为空，请输入文字或使用默认内容。"
                !valid -> "请填写单行纯文本，避免尖括号和不可见控制符。"
                else -> "${value.length} / ${CardPreferences.MAX_TEXT}"
            },
            Modifier.padding(horizontal = 16.dp),
            color = if (valid && !overflow) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.error,
            style = MiuixTheme.textStyles.footnote2,
        )
        if (!valid) SettingActionRow("仅恢复这项内容", {
            if (enabled) {
                focus.clearFocus()
                update(field.initial)
            }
        }, trailingText = "恢复")
    }
}
