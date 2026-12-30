package com.sh1roko.sdjupocket.ui.screen.academic

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sh1roko.sdjupocket.data.local.db.ExamTables
import com.sh1roko.sdjupocket.data.local.db.FileExam
import com.sh1roko.sdjupocket.data.mapping.examTableFields
import com.sh1roko.sdjupocket.data.mapping.fileExam
import com.sh1roko.sdjupocket.data.mapping.projectExams
import com.sh1roko.sdjupocket.ui.component.ActionDialog
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.screen.TableImport
import com.sh1roko.sdjupocket.ui.screen.WorkspaceDialog
import com.sh1roko.sdjupocket.ui.screen.WorkspaceHint
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class ExamChange(val title: String, val message: String, val action: String, val result: ExamTables)

private fun describe(row: FileExam) = listOf(
    row.name, row.time, row.place, row.type, row.seat.takeIf { it.isNotEmpty() }?.let { "座位号 $it" },
).filterNotNull().filter { it.isNotEmpty() }.joinToString(" · ")

@Composable
internal fun ExamSourceDialog(model: AcademicViewModel, close: () -> Unit) {
    val controller = model.sources
    val state by controller.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    WorkspaceDialog("考试来源", { if (!busy) close() }) {
        WorkspaceHint("本地表格仅补充考试安排。名称、日期和开考时间相同的考试优先显示教务记录，不会修改教务数据。")
        notice?.let { WorkspaceHint(it) }
        val before = state
        if (before == null) {
            WorkspaceHint("正在读取本地表格…")
            return@WorkspaceDialog
        }
        var change by remember(before) { mutableStateOf<ExamChange?>(null) }

        fun runOperation(task: suspend () -> Unit) {
            if (busy || before !== controller.state.value) return
            busy = true
            notice = null
            scope.launch {
                try {
                    task()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    notice = (failure as? IllegalArgumentException)?.message ?: "操作失败，请检查存储空间后重试。"
                } finally {
                    busy = false
                }
            }
        }

        fun save(result: ExamTables, message: String) = runOperation {
            controller.update(before, result)
            notice = message
        }

        change?.let { plan ->
            ActionDialog(plan.title, plan.message, plan.action, onDismiss = { change = null }) {
                change = null
                save(plan.result, "本地表格已更新，共保留 ${plan.result.count} 场考试。")
            }
        }
        val tables = before.tables
        if (tables == null) {
            SettingsSection("本地表格暂时无法读取") {
                SettingsRow("重新读取", onClick = controller::reload)
                if (before.corrupted) SettingsRow("重置本地表格", onClick = {
                    change = ExamChange(
                        "重置本地考试表格？", "当前校园账号在本校的考试表格将全部移除。教务考试和原文件不受影响。",
                        "重置", ExamTables.EMPTY,
                    )
                })
            }
            return@WorkspaceDialog
        }
        TableImport(
            target = "exams", revision = before, enabled = !busy,
            fields = examTableFields, decode = ::fileExam, describe = ::describe, submitLabel = "试算追加",
            validate = { rows -> tables.append(rows).encode() },
            submit = { rows ->
                runOperation {
                    val school = model.exams.original.value.data
                    val preview = withContext(Dispatchers.Default) {
                        val next = tables.append(rows)
                        val added = next.batches.last().entries
                        val overlap = projectExams(school, ExamTables.EMPTY.append(added), controller.now()).hidden
                        val message = buildString {
                            append("新增 ${added.size} 场，跳过本地已有 ${rows.size - added.size} 场。")
                            if (school == null) append("暂无教务记录，联网刷新后自动去重。")
                            else append("新增中有 $overlap 场与当前教务记录重合，以教务为准。")
                            append("\n保存后将启用新表格，原有表格保持不变。")
                        }
                        ExamChange("追加考试表格？", message, "追加", next)
                    }
                    if (before === controller.state.value) change = preview
                }
            },
        )
        if (tables.count == 0) return@WorkspaceDialog
        SettingsSection("已保存 · ${tables.count} 场") {
            for ((index, batch) in tables.batches.withIndex().reversed()) {
                val first = batch.entries.first()
                val title = "表格 ${index + 1} · ${batch.entries.size} 场"
                SettingSwitchRow(
                    title, batch.enabled,
                    onCheckedChange = { save(tables.toggle(index, it), if (it) "已启用该表格" else "已暂停该表格") },
                    subtitle = "首条 · ${first.name}  ${first.date}", enabled = !busy,
                )
                SettingsRow("管理表格", trailing = {
                    TopBarAction("移除", enabled = !busy) {
                        change = ExamChange(
                            "移除$title？", "将移除本批考试，其他表格、教务记录和原文件不受影响。",
                            "移除", tables.remove(index),
                        )
                    }
                })
            }
        }
    }
}
