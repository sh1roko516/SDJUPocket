package com.sh1roko.sdjupocket.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.TableMapping
import com.sh1roko.sdjupocket.localmode.LocalPluginStore
import com.sh1roko.sdjupocket.platform.runtime.DelimitedTable
import com.sh1roko.sdjupocket.platform.runtime.TableField
import com.sh1roko.sdjupocket.platform.runtime.TableFormatException
import com.sh1roko.sdjupocket.platform.runtime.TablePreview
import com.sh1roko.sdjupocket.platform.runtime.TableRow
import com.sh1roko.sdjupocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun TableMappingInfo(pkg: PluginPackage, localMode: Boolean = false) {
    for (mapping in pkg.tableMappings) {
        val target = when {
            mapping.target == "schedule" -> if (localMode) "我的课表" else "课表来源"
            localMode -> "考试安排（仅校园账号模式）"
            else -> "考试安排"
        }
        SettingsRow(mapping.title, subtitle = "$target · ${mapping.columns.size} 列，仅提供列名对应关系，扩展无法读取文件。")
    }
}

private data class Preset(val id: String, val label: String, val mapping: TableMapping)

@Composable
private fun presets(target: String, local: Boolean): List<Preset> {
    val extensions: List<InstalledPlugin>
    if (local) {
        val context = LocalContext.current.applicationContext
        extensions = produceState(emptyList<InstalledPlugin>(), context) {
            val state = withContext(Dispatchers.IO) { LocalPluginStore.get(context).observe() }
            state.collect { value = it.enabled.filter { plugin -> plugin.pkg.id !in it.state.quarantined } }
        }.value
    } else {
        val surface = LocalPlugins.current
        val state = surface.state
        extensions = if (state == null || state.paused || !surface.current()) emptyList()
        else state.plugins.filter { it.enabled && it.ready && !it.blocked && it.pkg.id !in state.quarantined }
    }
    return extensions.flatMap { plugin ->
        plugin.pkg.tableMappings.filter { it.target == target }.map {
            Preset(plugin.pkg.sha256, "${plugin.pkg.name} · ${plugin.originLabel} · ${plugin.pkg.id}", it)
        }
    }
}

private sealed interface EditColumns {
    data object Templates : EditColumns
    class Column(val field: TableField) : EditColumns
}

/** The picker grant is used once. Only typed, verified rows can cross the explicit confirmation. */
@Composable
internal fun <T : Any> TableImport(
    target: String,
    revision: Any?,
    enabled: Boolean,
    fields: List<TableField>,
    decode: (TableRow) -> T,
    describe: (T) -> String,
    submitLabel: String,
    submit: (List<T>) -> Unit,
    validate: (List<T>) -> Unit = {},
    localMode: Boolean = false,
    previewRevision: Any? = revision,
) = key(target, revision, localMode) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val active by rememberUpdatedState(enabled)
    var picking by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var table by remember { mutableStateOf<DelimitedTable?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val expected = picking
        picking = false
        if (!expected || uri == null || !active) return@rememberLauncherForActivityResult
        if (uri.scheme != "content" || uri.authority.isNullOrBlank()) {
            failure = "请选择系统文件管理器提供的 CSV 文档"
            return@rememberLauncherForActivityResult
        }
        reading = true
        failure = null
        table = null
        scope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    // A document provider may include the URI or account in its exception text.
                    val stream = try {
                        resolver.openInputStream(uri)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    stream?.use { DelimitedTable.read(it) }
                }
                if (active) {
                    table = parsed
                    if (parsed == null) failure = "无法打开文件，请重新选择"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = (e as? TableFormatException)?.message ?: "读取失败，请将文件保存到设备后重试"
            } finally {
                reading = false
            }
        }
    }
    SettingsSection("导入 CSV 表格") {
        val header = fields.joinToString(",") { it.title }
        SettingsRow(
            when {
                reading -> "正在读取表格…"
                table == null -> "选择文件"
                else -> "重新选择文件"
            },
            subtitle = "UTF-8 编码，英文逗号分隔，最多 512 KiB、1024 行数据。首行示例\n$header" +
                "\n日期用 2026-09-01，时间用 08:10。只保存确认导入的字段。",
            onClick = if (!enabled || picking || reading) null else ({
                picking = true
                try {
                    picker.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream"))
                } catch (_: Exception) {
                    picking = false
                    failure = "无法打开系统文件选择器"
                }
            }),
        )
        failure?.let { SettingsRow("未导入", subtitle = it) }
    }
    table?.let { data ->
        key(data) {
            ColumnSelection(data, fields, presets(target, localMode), previewRevision, enabled && !picking, decode, validate,
                describe, submitLabel, submit, discard = { table = null })
        }
    }
}

@Composable
private fun <T : Any> ColumnSelection(
    table: DelimitedTable, fields: List<TableField>, templates: List<Preset>, previewRevision: Any?, enabled: Boolean,
    decode: (TableRow) -> T, validate: (List<T>) -> Unit, describe: (T) -> String, submitLabel: String,
    submit: (List<T>) -> Unit, discard: () -> Unit,
) {
    var template by remember { mutableStateOf<Preset?>(null) }
    var columns by remember { mutableStateOf(table.suggest(fields)) }
    var edit by remember { mutableStateOf<EditColumns?>(null) }
    val missing = template != null && template !in templates
    val current by rememberUpdatedState(enabled)
    if (!enabled) LaunchedEffect(Unit) { edit = null }
    SettingsSection("核对列名 · 共 ${table.size} 行") {
        if (templates.isNotEmpty() || template != null) {
            SettingsRow(
                "列名模板", subtitle = template?.let { "${it.mapping.title} · ${it.label}" } ?: "自动匹配，可手动调整",
                onClick = if (!enabled) null else ({ edit = EditColumns.Templates }),
            )
            val unmatched = template?.mapping?.columns.orEmpty().filter { (id, name) ->
                name !in table.headers && columns[id] == null
            }
            if (unmatched.isNotEmpty()) {
                SettingsRow("未匹配的模板列", subtitle = unmatched.values.joinToString("、") + "。可手动指定对应列。")
            }
            SettingsRowDivider()
        }
        fields.forEach { field ->
            val column = columns[field.id]
            SettingsRow(
                field.title + if (field.required) "" else "（可选）",
                subtitle = column ?: if (field.required) "请选择对应列" else "不导入",
                onClick = if (!enabled) null else ({ edit = EditColumns.Column(field) }),
            )
        }
    }
    if (enabled) when (val dialog = edit) {
        null -> Unit
        EditColumns.Templates -> WorkspaceDialog("列名模板", { edit = null }) {
            fun apply(preset: Preset?) {
                if (!current) return
                columns = table.suggest(fields, preset?.mapping?.columns)
                template = preset
                edit = null
            }
            Column(Modifier.selectableGroup()) {
                SettingChoiceRow("自动匹配", template == null, { apply(null) }, "根据列名识别，重新匹配会清除手动选择")
                templates.forEach { preset ->
                    SettingChoiceRow(preset.mapping.title, template == preset, { apply(preset) },
                        preset.label + "\n" + preset.mapping.columns.values.joinToString("、"))
                }
            }
        }
        is EditColumns.Column -> WorkspaceDialog(dialog.field.title, { edit = null }) {
            val id = dialog.field.id
            Column(Modifier.selectableGroup()) {
                if (!dialog.field.required) SettingChoiceRow("不导入", id !in columns, {
                    columns = columns - id
                    edit = null
                })
                for (name in table.headers) {
                    val previous = fields.firstOrNull { it.id != id && columns[it.id] == name }
                    SettingChoiceRow(name, name == columns[id], {
                        columns = columns.filterValues { it != name } + (id to name)
                        edit = null
                    }, previous?.let { "选择后将取消与“${it.title}”的关联" })
                }
            }
        }
    }

    key(columns, missing, previewRevision) {
        var preview by remember { mutableStateOf<TablePreview<T>?>(null) }
        var issue by remember { mutableStateOf<String?>(null) }
        var offset by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            if (missing) {
                issue = "模板已停用或发生变化，请重新选择模板或使用自动匹配"
                return@LaunchedEffect
            }
            try {
                preview = withContext(Dispatchers.Default) { table.project(fields, columns, decode, validate) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                issue = (e as? IllegalArgumentException)?.message ?: "请检查表格格式和列名"
            }
        }
        SettingsSection("导入预览") {
            val result = preview
            if (result == null) {
                SettingsRow(issue ?: "正在核对表格…")
            } else {
                SettingsRow("${result.records.size} 条有效记录", subtitle =
                    if (result.duplicates > 0) "已合并 ${result.duplicates} 条重复记录" else "确认前不会写入数据")
                val end = minOf(offset + 4, result.records.size)
                if (offset > 0) SettingsRow("上一页", onClick = { offset = (offset - 4).coerceAtLeast(0) })
                result.records.subList(offset, end).forEachIndexed { index, row ->
                    SettingsRow("${offset + index + 1} · ${describe(row)}")
                }
                if (end < result.records.size) SettingsRow("下一页", onClick = { offset = end })
                Button(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    enabled = enabled, onClick = { if (current) submit(result.records) },
                ) { Text(submitLabel) }
            }
            SettingsRow("取消导入", onClick = if (enabled) discard else null)
        }
    }
}
