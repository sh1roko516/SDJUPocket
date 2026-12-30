package com.sh1roko.sdjupocket.dev

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A native settings control only. Page code has no permission or alarm API. */
@Composable
internal fun ChaoxingReminderSettings(state: ShellState, model: ShellModel, entry: Entry) {
    val inventory = state.inventory ?: return
    if (state.preview != null || !entry.learningReader || inventory.byId[entry.spec.id] != entry) return
    val binding = remember(inventory, entry) { inventory.chaoxingReminderScope(entry) }
    val active = ChaoxingReminders.active.collectAsState().value
    val checked = binding != null && active == binding
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // Do not restore a permission result into a different window, session or package.
    var asking by remember(state, entry, active) { mutableStateOf(false) }
    var saving by remember(state, entry) { mutableStateOf(false) }
    var denied by remember(state, entry) { mutableStateOf(false) }
    var failed by remember(state, entry) { mutableStateOf(false) }
    fun save(enable: Boolean) {
        if (model.ui.value !== state || state.busy || saving || binding == null) return
        denied = enable && !ChaoxingReminders.allowed(app)
        if (denied) return
        saving = true
        val previous = active
        scope.launch {
            failed = !withContext(Dispatchers.IO) {
                ChaoxingReminders.change(app, model.shelf, inventory, entry, previous, enable)
            }
            saving = false
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (asking) {
            asking = false
            if (granted) save(true) else denied = true
        }
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        denied = !ChaoxingReminders.allowed(app)
    }
    SettingsSection("本地提醒") {
        SettingSwitchRow("作业截止提醒", checked, { enable ->
            if (model.ui.value !== state || state.busy || asking || saving || binding == null)
                return@SettingSwitchRow
            failed = false
            if (enable && Build.VERSION.SDK_INT >= 33 &&
                app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                asking = true
                try {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } catch (_: RuntimeException) {
                    asking = false
                    denied = true
                }
            } else save(enable)
        }, subtitle = when {
            binding == null -> "请先登录，选择并授权学习通来源，再授权此页面。"
            !checked && active != null -> "已有其他页面接收提醒。开启后，点按通知将改为打开此页面。"
            else -> "每份作业在截止前 24 小时内提醒一次。只使用最近 24 小时同步的准确截止时间，系统可能延迟送达。"
        }, enabled = binding != null && !state.busy && !asking && !saving)
        if (denied) {
            SettingsRowDivider()
            SettingNavRow("系统通知设置", subtitle = "请允许应用和学习通作业通知，返回后重新开启提醒。") {
                try {
                    settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName))
                } catch (_: RuntimeException) {
                    failed = true
                }
            }
        }
        if (failed) SettingsRow("操作未完成，请检查授权和系统设置后重试。")
    }
}
