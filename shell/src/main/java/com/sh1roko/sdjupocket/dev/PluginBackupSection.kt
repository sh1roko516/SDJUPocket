package com.sh1roko.sdjupocket.dev

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField

private enum class Transfer { EXPORT, IMPORT }

@Composable
internal fun PluginBackupSection(entry: Entry, state: ShellState, model: ShellModel) {
    val app = LocalContext.current.applicationContext
    val resolver = app.contentResolver
    val scope = rememberCoroutineScope()
    val inventory = requireNotNull(state.inventory)
    val account = inventory.school.account.takeIf { inventory.usesProfile(entry) }
    val campus = account?.isCampusProfile() == true
    val builtIn = state.examples.firstOrNull { it.entry.spec.id == entry.spec.id }?.entry?.digest
    val backup = remember(builtIn) {
        PluginBackup(model.shelf, ServiceInterpreter { input, depth, exchange ->
            ComputeRunner.run(app, input, depth = depth, exchange = exchange)
        }, entry, inventory.revision, builtIn)
    }
    var mode by remember { mutableStateOf<Transfer?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<RestorePreview?>(null) }
    var pending by remember { mutableStateOf<ByteArray?>(null) }
    var student by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    fun close() {
        student = ""
        password = ""
        repeat = ""
        preview = null
        pending = null
        mode = null
    }
    fun execute(operation: suspend () -> Unit) {
        if (busy || state.busy) return
        busy = true
        message = null
        scope.launch {
            try {
                operation()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: AccountMismatch) {
                message = "学号与当前校园账号不符，请核对后重试"
            } catch (_: BackupUnreadable) {
                message = "请核对备份密码、账号和插件，或重新选择完整的备份文件"
            } catch (_: BackupRejected) {
                message = "插件未能处理备份，请检查文件格式和规则容量。原有数据已保留"
            } catch (_: ActivityNotFoundException) {
                message = "找不到系统文件选择器"
            } catch (_: IOException) {
                message = "读写失败，请检查文件和剩余空间"
            } catch (_: Exception) {
                preview = null
                message = "数据或授权可能已变化，请重新打开插件设置后重试"
            } finally {
                busy = false
            }
        }
    }
    val create = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        val bytes = pending
        pending = null
        if (uri != null && bytes != null) execute {
            withContext(Dispatchers.IO) {
                val output = resolver.openOutputStream(uri, "wt") ?: throw IOException()
                output.use { it.write(bytes) }
            }
            close()
            message = "已导出加密备份"
        }
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null && mode == Transfer.IMPORT && password.isNotEmpty()) execute {
            val key = password.toCharArray()
            try {
                val bytes = withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use(BackupEnvelope::read) ?: throw IOException()
                }
                val result = backup.preview(student.trim(), key, bytes)
                password = ""
                if (result.added == 0) {
                    close()
                    message = "没有需要导入的记录，跳过 ${result.skipped} 条"
                } else preview = result
            } finally {
                key.fill('\u0000')
            }
        }
    }
    val focus = LocalFocusManager.current
    SettingsSection("备份与恢复") {
        val profile = when {
            campus -> "当前校园账号"
            account == null -> "本地模式"
            else -> "模拟账号 ${account.uppercase()}"
        }
        val description = if (builtIn == entry.digest && entry.spec.id == "schedule.service")
            "包含各学期的课程规则和自定义课程，不含课表缓存和登录凭据。"
        else "内容由插件提供。只使用可信插件和自己的备份文件。"
        SettingsRow(profile, subtitle = description + "仅能恢复到同一账号或模式。")
        if (mode == null) {
            SettingActionRow("导出加密备份", { if (!busy) { message = null; mode = Transfer.EXPORT } })
            SettingsRowDivider()
            SettingActionRow("导入备份", { if (!busy) { message = null; mode = Transfer.IMPORT } })
        } else {
            val result = preview
            val exporting = mode == Transfer.EXPORT
            if (result != null) {
                SettingsRow("将新增 ${result.added} 条，跳过 ${result.skipped} 条", subtitle = "确认后合并到$profile，保留已有记录。")
                SettingActionRow("确认导入", {
                    execute {
                        result.confirm(model.shelf)
                        close()
                        message = "已导入 ${result.added} 条，跳过 ${result.skipped} 条"
                    }
                })
            } else PrivateFields {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (campus) TextField(
                        value = student, onValueChange = { if (it.length <= 80) student = it },
                        label = "当前学号（仅在本机核对）", useLabelAsPlaceholder = true,
                        singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                    )
                    PasswordField("备份密码（至少 8 位）", password, !busy) { password = it }
                    if (exporting) PasswordField("确认备份密码", repeat, !busy) { repeat = it }
                    val match = !exporting || password == repeat
                    if (!match && repeat.isNotEmpty()) Hint("两次输入的密码不一致")
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && !state.busy && (!campus || student.isNotBlank()) &&
                            password.length >= 8 && password.isNotBlank() && match,
                        onClick = {
                            focus.clearFocus()
                            if (exporting) execute {
                                val key = password.toCharArray()
                                try {
                                    pending = backup.export(student.trim(), key)
                                    create.launch("${entry.spec.id}.sdbackup")
                                } finally {
                                    key.fill('\u0000')
                                }
                            } else try {
                                open.launch(arrayOf("*/*"))
                            } catch (_: ActivityNotFoundException) {
                                message = "找不到系统文件选择器"
                            }
                        },
                    ) { Text(if (busy) "正在处理…" else if (exporting) "选择保存位置" else "选择文件并预览") }
                }
            }
            if (!busy) SettingActionRow("取消", { close(); message = null })
        }
        message?.let { SettingsRow(it) }
    }
}

@Composable
private fun PasswordField(title: String, value: String, enabled: Boolean, changed: (String) -> Unit) {
    TextField(
        value = value, onValueChange = { if (it.length <= 128) changed(it) },
        label = title, useLabelAsPlaceholder = true, singleLine = true, enabled = enabled,
        modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )
}
