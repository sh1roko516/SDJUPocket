package com.sh1roko.sdjupocket.dev

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.sh1roko.sdjupocket.ui.component.*

@Composable
internal fun SurfaceSettings(entry: Entry, state: ShellState, model: ShellModel) {
    if (!entry.supportsOverview && !entry.supportsReminders) return
    val inventory = state.inventory ?: return
    if (state.preview != null || inventory.byId[entry.spec.id] != entry) return
    val blocker = inventory.overviewBlocker(entry)
    val context = LocalContext.current
    val widget = inventory.surfaces.widget
    val selected = widget?.owner == entry.digest
    val grant = inventory.surfaces.reminders[entry.digest]
    val enabled = blocker == null && !state.busy
    var manual by remember(entry, selected) { mutableStateOf(false) }
    val choices = remember { BringIntoViewRequester() }
    var expanded by remember(entry, grant) { mutableStateOf(false) }
    var asking by remember(entry, inventory) { mutableStateOf(false) }
    var denied by remember(entry, grant) {
        mutableStateOf(grant != null && !BackgroundSubscriptions.allowed(context))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (denied || grant != null) denied = !BackgroundSubscriptions.allowed(context)
    }
    fun enableAlerts() {
        denied = !BackgroundSubscriptions.allowed(context)
        if (!denied) model.setSurface(entry, state, Surface.REMINDERS, true)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (asking) {
            asking = false
            if (allowed) enableAlerts() else denied = true
        }
    }
    val system = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        denied = !BackgroundSubscriptions.allowed(context)
        if (!denied && grant != null) BackgroundSubscriptions.request(context)
    }
    SettingsSection("桌面与提醒") {
        if (entry.supportsOverview) {
            val other = inventory.entries.firstOrNull { it.digest == widget?.owner && !selected }
            SettingSwitchRow("在桌面显示", selected, {
                model.setSurface(entry, state, Surface.WIDGET, it)
            }, subtitle = blocker ?: when {
                other != null -> "开启后，所有 Dev 小组件将改为显示此插件，替换「${other.spec.name}」。"
                else -> "所有 Dev 小组件都会显示此卡片，请留意桌面隐私。"
            }, enabled = enabled && !asking)
            SettingsReveal(selected) {
                SettingsRowDivider()
                if (!manual && SubscriptionWidget.pinSupported(context)) {
                    SettingActionRow("添加到桌面", {
                        manual = !SubscriptionWidget.requestPin(context)
                    })
                } else SettingsRow("在桌面长按空白处，进入小组件列表，找到口袋电机 Dev 后拖动添加。")
            }
        }
        if (entry.supportsReminders) {
            if (entry.supportsOverview) SettingsRowDivider()
            SettingSwitchRow("开启提醒", grant != null, { turnOn ->
                when {
                    !turnOn -> model.setSurface(entry, state, Surface.REMINDERS, false)
                    Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED -> {
                        asking = true
                        try {
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } catch (_: RuntimeException) {
                            asking = false
                            denied = true
                        }
                    }
                    else -> enableAlerts()
                }
            }, subtitle = blocker ?: (entry.spec.samples.getValue(REMINDERS_CAPABILITY) +
                "。仅读取本地数据，系统省电可能延迟提醒。"), enabled = enabled && !asking)
            SettingsReveal(grant != null) {
                val minutes = grant?.lead ?: 10
                SettingsRowDivider()
                SettingNavRow("提前时间", value = "$minutes 分钟") { expanded = !expanded }
                SettingsReveal(expanded, onRevealed = { choices.bringIntoView() }) {
                    Column(Modifier.bringIntoViewRequester(choices)) {
                        for (lead in leadOptions) {
                            SettingChoiceRow("$lead 分钟", lead == minutes, {
                                expanded = false
                                if (lead != minutes) model.setSurface(entry, state, Surface.REMINDERS, true, lead)
                            })
                        }
                    }
                }
            }
            SettingsReveal(denied) {
                SettingsRowDivider()
                SettingNavRow("系统通知设置", "请允许应用和「插件提醒」通知，再返回检查提醒开关。") {
                    try {
                        system.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    } catch (_: RuntimeException) {
                        denied = true
                    }
                }
            }
        }
    }
}
