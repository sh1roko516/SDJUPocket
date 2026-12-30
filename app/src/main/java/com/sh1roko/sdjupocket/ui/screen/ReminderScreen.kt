package com.sh1roko.sdjupocket.ui.screen

import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sh1roko.sdjupocket.automation.*
import com.sh1roko.sdjupocket.data.local.CampusDataChanges
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.ui.component.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private sealed interface ReminderEditor {
    class Basic(val draft: ReminderDraft) : ReminderEditor
    class Timed(val draft: RoutineDraft) : ReminderEditor
}

private enum class Operation(val label: String) {
    READ("读取"), SAVE("保存"), TRIAL("试算"), CHECK("检查"),
}

@Composable
internal fun ReminderScreen(
    active: Boolean, coordinator: ReminderCoordinator, onBack: () -> Unit,
    requestedExit: Boolean, cancelExit: () -> Unit, guardExit: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val moduleStore = ModuleStore.get(context)
    val modules by moduleStore.state.collectAsState()
    var state by remember(coordinator) { mutableStateOf<ReminderState?>(null) }
    var selected by rememberSaveable { mutableStateOf<ReminderKind?>(null) }
    var routine by rememberSaveable(stateSaver = RoutineDraft.saver) { mutableStateOf<RoutineDraft?>(null) }
    val editing = routine
    var simulation by remember(editing?.rule, modules) { mutableStateOf<RoutineTrial?>(null) }
    if (active && editing != null) LaunchedEffect(editing.rule, modules) {
        CampusDataChanges.events.collect { simulation = null }
    }
    var operation by remember { mutableStateOf<Operation?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var trial by remember(coordinator, selected, selected?.trialActivation(modules)) {
        mutableStateOf<ReminderRecord?>(null)
    }
    var leaving by remember(active) { mutableStateOf(false) }
    val stillActive by rememberUpdatedState(active)

    fun run(task: Operation, action: suspend () -> Unit) {
        if (!stillActive || operation != null) return
        operation = task
        error = null
        trial = null
        simulation = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "${task.label}失败，请重新读取当前设置。"
            } catch (_: Exception) {
                error = "${task.label}失败，请检查本机存储空间后重试。"
            } finally {
                operation = null
            }
        }
    }

    // An alarm or a post-save check can finish while this page is visible. Do not trigger
    // another evaluation, interfere with an edit, or replace a newer explicit read.
    if (active) LaunchedEffect(coordinator) {
        ReminderCoordinator.evaluations.collect {
            val previous = state ?: return@collect
            if (operation != null || previous.settings.routines.isEmpty()) return@collect
            try {
                val latest = coordinator.read()
                if (state === previous && operation == null && latest.settings == previous.settings) state = latest
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the last visible state. An explicit read still surfaces failures.
            }
        }
    }
    fun read() = run(Operation.READ) { state = coordinator.read() }
    fun checkRules() = run(Operation.CHECK) { state = coordinator.refresh() }

    var notifications by remember { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var awaitingGrant by rememberSaveable { mutableStateOf(false) }
    fun permissionResult() {
        notifications = ReminderCoordinator.notificationsAllowed(context)
        val recheck = notifications && awaitingGrant
        awaitingGrant = false
        if (recheck) checkRules() else read()
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionResult() }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { permissionResult() }
    if (active) LifecycleResumeEffect(coordinator) {
        // Ordinary visits only read local state. Evaluating real actions requires an explicit request.
        permissionResult()
        onPauseOrDispose { }
    }
    val current = state
    if (current == null) {
        LaunchedEffect(active, requestedExit) { if (active && requestedExit) onBack() }
        SubPageScaffold("本地提醒", onBack) {
            if (error == null) QueryPlaceholder("正在读取提醒设置…", Modifier.padding(16.dp))
            else SettingsSection("读取失败") {
                SettingsRow("重新读取", subtitle = error, onClick = ::read)
            }
        }
        return
    }
    val canAsk = !notifications && !asked && Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    val permission: @Composable () -> Unit = {
        SettingNavRow(
            "通知权限",
            subtitle = when {
                notifications -> "已允许，点按可管理系统通知"
                canAsk -> "点按允许通知。未授权也可编辑和试算。"
                else -> "已关闭，请在系统设置中允许本应用和本地提醒频道的通知。"
            },
        ) {
            if (active && operation == null) {
                awaitingGrant = !notifications
                try {
                    if (canAsk) {
                        asked = true
                        request.launch(POST_NOTIFICATIONS)
                    } else {
                        settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }
                } catch (_: Exception) {
                    awaitingGrant = false
                    Toast.makeText(context, "请在系统设置中打开口袋电机的通知权限", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val saved = current.settings
    val now by rememberCampusClock(active && !saved.paused && saved.routines.any { it.enabled })
    // A refresh can publish a newer evaluation than the last half-minute tick.
    val clock = remember(now, current, coordinator.zone) { RoutineClock(System.currentTimeMillis(), coordinator.zone) }
    val draft = selected?.takeIf { modules.supported(it.sourceModule) }?.let { kind ->
        rememberSaveable(kind, saver = ReminderDraft.saver) { ReminderDraft(kind, saved.rule(kind)) }
    }
    val editor = remember(editing, draft) {
        when {
            editing != null -> ReminderEditor.Timed(editing)
            draft != null -> ReminderEditor.Basic(draft)
            else -> null
        }
    }
    val dirty = editing?.changed ?: (draft != null && draft.rule != saved.rule(draft.kind))
    val locked = operation != null
    LaunchedEffect(draft?.rule, notifications) { trial = null }
    fun closeEditor() {
        selected = null
        routine = null
    }
    fun save(next: ReminderSettings) = run(Operation.SAVE) {
        state = coordinator.save(saved, next)
        closeEditor()
    }
    val back: () -> Unit = {
        when {
            operation != null -> Toast.makeText(context, "正在${operation?.label}，请稍候", Toast.LENGTH_SHORT).show()
            dirty -> leaving = true
            editor != null -> closeEditor()
            else -> onBack()
        }
    }
    androidx.compose.runtime.SideEffect { guardExit(active && (dirty || locked || editor != null)) }
    LaunchedEffect(active, requestedExit, locked, dirty) {
        if (active && requestedExit && !locked) {
            if (dirty) leaving = true else onBack()
        }
    }
    AnimatedDetailPage(
        target = editor, isDetail = { it != null }, previousPage = { null }, label = "reminder editor",
        active = active && !dirty && !locked, retainBase = true, onBack = back,
    ) { target ->
        if (target == null) {
            ReminderList(
                current, modules, coordinator.zone, clock, notifications, permission, active && !locked && editor == null, back,
                onPause = { save(saved.copy(paused = it)) },
                onEdit = { selected = it }, onRoutine = { routine = RoutineDraft(it) }, onCheck = ::checkRules,
            )
        } else if (target is ReminderEditor.Timed) {
            RoutineEditor(
                target.draft, current, modules, coordinator.zone, clock, notifications, active && !locked && target === editor,
                operation == Operation.SAVE, operation == Operation.TRIAL, permission,
                simulation.takeIf { target === editor }, back, onSave = ::save,
            ) { rule ->
                run(Operation.TRIAL) {
                    val version = CampusDataChanges.revision
                    val result = coordinator.previewRoutine(rule)
                    if (moduleStore.current === modules && CampusDataChanges.revision == version) simulation = result
                }
            }
        } else if (target is ReminderEditor.Basic && modules.supported(target.draft.kind.sourceModule)) {
            val page = target.draft
            val activation = page.kind.trialActivation(modules)
            ReminderRuleEditor(
                page, saved, coordinator.zone, active && !locked && draft === page, operation == Operation.SAVE,
                permission, trial.takeIf { activation != null && draft === page }, back,
                onSave = { save(saved.withRule(page.kind, page.rule)) },
                onTrial = if (activation == null) null else ({
                    run(Operation.TRIAL) {
                        if (page.kind.trialActivation(moduleStore.current) !== activation) return@run
                        val result = coordinator.preview(page.trial()).records.getValue(page.kind)
                        if (page.kind.trialActivation(moduleStore.current) === activation) trial = result
                    }
                }),
            )
        }
    }
    BackHandler(enabled = active && (dirty || locked), onBack = back)
    if (!active) return
    if (leaving) {
        ActionDialog("放弃未保存的更改？", "将保留上次保存的提醒规则。", "放弃", onDismiss = { leaving = false; if (requestedExit) cancelExit() }) {
            leaving = false
            closeEditor()
        }
    }
    error?.let { message ->
        ActionDialog("操作未完成", message, "重新读取", onDismiss = { error = null }, onConfirm = ::read)
    }
}

@Composable
private fun ReminderList(
    state: ReminderState,
    modules: ModuleSnapshot,
    zone: ZoneId,
    clock: RoutineClock,
    notifications: Boolean,
    permission: @Composable () -> Unit,
    enabled: Boolean,
    back: () -> Unit,
    onPause: (Boolean) -> Unit,
    onEdit: (ReminderKind) -> Unit,
    onRoutine: (Routine?) -> Unit,
    onCheck: () -> Unit,
) {
    val settings = state.settings
    val kinds = modules.supportedReminders()
    SubPageScaffold("本地提醒", back) {
        SettingsSection("当前账号") {
            SettingSwitchRow(
                "暂停全部提醒", settings.paused, onPause, enabled = enabled,
                subtitle = if (settings.paused) "已暂停，恢复后跳过已过期事项" else "暂停时保留每条规则的设置",
            )
            SettingsRowDivider()
            permission()
        }
        RoutineList(state, modules, zone, clock, notifications, enabled, onRoutine)
        if (kinds.isNotEmpty()) SettingsSection("提醒规则") {
            kinds.forEachIndexed { index, kind ->
                if (index > 0) SettingsRowDivider()
                val rule = settings.rule(kind)
                val source = kind.sourceModule
                val available = modules.enabled(source)
                val summary = if (!available) "请在内置组件中启用“${source.title}”" else when (kind) {
                    ReminderKind.COURSE -> "上课前 15 分钟"
                    ReminderKind.HOMEWORK -> "距截止不足 24 小时"
                    ReminderKind.ELECTRICITY -> "宿舍剩余电量降至 ${rule.threshold.degrees()} 度以下"
                }
                val status = when {
                    !rule.enabled -> "未启用"
                    settings.paused || !available -> "已暂停"
                    else -> "已启用"
                }
                SettingNavRow(kind.title, summary, value = status) {
                    if (enabled) onEdit(kind)
                }
            }
        }
        val checkable = settings.active && (
            kinds.any { settings.shouldRead(it, modules) } || settings.routines.any { it.enabled && it.available(modules) }
        )
        if (kinds.isNotEmpty() || checkable) SettingsSection("最近检查 · ${zone.reminderLabel}") {
            kinds.forEachIndexed { index, kind ->
                if (index > 0) SettingsRowDivider()
                val record = state.last[kind]
                val last = if (settings.shouldRead(kind, modules)) record else record?.copy(nextAt = null)
                SettingsRow(kind.title, subtitle = last?.description(zone) ?: "尚未检查")
            }
            if (checkable) {
                if (kinds.isNotEmpty()) SettingsRowDivider()
                SettingsRow("立即检查", subtitle = "检查已启用的规则。已到点且符合条件时会执行动作。", onClick = onCheck.takeIf { enabled })
            }
        }
        if (kinds.size < ReminderKind.entries.size) Text(
            "仅显示当前学校支持的基础提醒，其他规则已保留。",
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
        )
        Text(
            "提醒只读取本机已有数据，不会联网刷新。锁屏只显示概括提示。系统节电可能延迟通知，无法保证准时送达。",
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
        )
    }
}

internal val ZoneId.reminderLabel: String
    get() = if (this == ReminderEngine.DEFAULT_ZONE) "北京时间" else "校区时间 · $id"

internal val reminderTime = DateTimeFormatter.ofPattern("MM-dd HH:mm")

internal fun ReminderRecord.description(zone: ZoneId = ReminderEngine.DEFAULT_ZONE): String = buildString {
    val formatter = reminderTime.withZone(zone)
    append(formatter.format(Instant.ofEpochMilli(at)))
    append(" · ").append(reason.label)
    if (count > 0 && reason != ReminderReason.RECORDED) append(" ").append(count).append(" 条")
    if (nextAt != null) append("\n预计下次检查 ").append(formatter.format(Instant.ofEpochMilli(nextAt)))
}
