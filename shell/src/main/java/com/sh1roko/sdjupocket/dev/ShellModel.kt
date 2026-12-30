package com.sh1roko.sdjupocket.dev

import android.app.Application
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sh1roko.sdjupocket.platform.runtime.NativePage
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import com.sh1roko.sdjupocket.platform.runtime.SessionRequest
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed class SettingsPage {
    // Retain only while this screen is on the back stack, outside the Android saved-state bundle.
    var scrollOffset = 0

    class Index : SettingsPage()
    class Account : SettingsPage()
    class Learning : SettingsPage()
    data class Access(val id: String) : SettingsPage()
    data class Plugin(val id: String) : SettingsPage() {
        val drafts = mutableStateMapOf<String, String>()
    }
    data class Service(val owner: String, val capability: String) : SettingsPage()
}

/** Ephemeral. Page data and actions never enter the Android saved-state bundle. */
internal class OpenPage(
    val frame: ComputeResult.Page? = null,
    val proposal: SchoolProposal? = null,
    val failedEvent: PageEvent? = null,
    val error: String? = null,
    val neighbours: PagerWindow = PagerWindow(),
)

internal data class ShellState(
    val inventory: Inventory? = null,
    val examples: List<Preview> = emptyList(),
    val selected: Entry? = null,
    val preview: Preview? = null,
    val pages: List<SettingsPage> = emptyList(),
    val busy: Boolean = false,
    val damagedStore: Boolean = false,
    val running: Boolean = false,
    val syncing: Boolean = false,
    val outcome: ComputeResult? = null,
    val display: OpenPage? = null,
    val trial: SourceTrial? = null,
    val receipt: TrialReceipt? = null,
    val academicUpdate: Long? = null,
    val error: String? = null,
    val managing: Boolean = false,
    val direct: Boolean = false,
) {
    val home get() = selected == null && pages.isEmpty() && display == null
    val onOverview get() = home && !managing && inventory?.overview?.isNotEmpty() == true
}

// A new manifest can change a preference's type or remove a service entirely. Never reuse old
// navigation arguments or drafts with a different package, even on a concurrent inventory refresh.
internal fun ShellState.reconciledWith(before: Inventory?): ShellState {
    val current = inventory ?: return this
    val valid = pages.takeWhile { page ->
        val id = when (page) {
            is SettingsPage.Plugin -> page.id
            is SettingsPage.Service -> page.owner
            is SettingsPage.Access -> page.id
            else -> return@takeWhile true
        }
        val entry = current.byId[id]
        entry != null && before?.byId?.get(id)?.digest == entry.digest &&
            (page !is SettingsPage.Service || page.capability in entry.spec.inputs)
    }
    val installed = selected?.let { current.byId[it.spec.id] }
    val invalid = preview == null && selected != null && selected.digest != installed?.digest
    return if (invalid) copy(selected = null, pages = emptyList(), outcome = null, display = null)
    else copy(pages = valid, selected = if (preview != null) selected else installed)
}

internal fun ShellState.afterLearningSync(updated: Inventory?, error: String?) = copy(
    inventory = updated ?: inventory,
    error = error,
    display = if (updated != null && display != null) OpenPage() else display,
)

// Both the reminder receiver and the activity initialize the same shelf on IO.
internal fun devShelf(app: Context): ExtensionShelf {
    val digest = try {
        app.assets.open("examples/$DEMO_ADAPTER.sdplugin").use(Preview::read).entry.digest
    } catch (_: java.io.IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
    val root = File(app.noBackupFilesDir, "extensions-v1")
    return ExtensionShelf(root, digest, learning = learningConnection(app),
        campus = com.sh1roko.sdjupocket.dev.sdju.campusConnection(root)).also {
        try {
            it.migrateChaoxing { app.assets.open("examples/adapter.chaoxing.sdplugin").use(Preview::read) }
        } catch (_: java.io.IOException) {
            // The original remains available for retry on next launch.
        } catch (_: IllegalArgumentException) {
            // A missing or damaged bundled example must not break unrelated plugins.
        }
    }
}

internal class ShellModel(app: Application) : AndroidViewModel(app) {
    val shelf by lazy { devShelf(app) }
    private val services by lazy {
        ServiceRuntime(shelf) { input, depth, exchange ->
            ComputeRunner.run(app, input, depth = depth, exchange = exchange)
        }
    }
    private val state = MutableStateFlow(ShellState())
    val ui = state.asStateFlow()

    private var pendingDocument: Uri? = null
    private var computation: Job? = null
    private var refresh: Job? = null
    private var expiry: Job? = null

    init {
        reload()
        viewModelScope.launch {
            state.mapNotNull { it.inventory }.distinctUntilChanged().collect {
                withContext(Dispatchers.IO) { ChaoxingReminders.refresh(app, shelf) }
            }
        }
        // Observe committed writes as well as campus snapshots which can be replaced
        // without a service transaction. A background read never commits its own state.
        viewModelScope.launch(Dispatchers.IO) {
            var previous: SurfaceBindings? = null
            val loaded = state.mapNotNull { it.inventory }.distinctUntilChangedBy { it.revision to it.surfaces }
            combine(loaded, servicePublications, ExtensionShelf.campusChanges) { inventory, _, _ -> inventory.surfaces }
                .collectLatest { bindings ->
                    // Collapse bursts of local writes, but never defer removal of a grant.
                    if (bindings == previous) delay(500)
                    if (previous == null || !bindings.empty || bindings != previous) {
                        try {
                            BackgroundSubscriptions.changed(app, shelf, previous)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            BackgroundSubscriptions.request(app)
                        }
                    }
                    previous = bindings
                }
        }
        // A different activity can revoke a grant, switch accounts or uninstall the current plugin.
        viewModelScope.launch {
            ExtensionShelf.revisions.collect { discardStaleInventory() }
        }
    }

    private fun discardStaleInventory(): Boolean {
        val current = state.value
        if (current.busy && !current.running) return false // This may be our own pending change.
        val generation = current.display?.frame?.generation ?: current.inventory?.revision ?: return false
        if (generation == ExtensionShelf.revisions.value) return false
        stopComputation()
        // Remove a stale confirmation (including a matching id/version that was reinstalled).
        state.value = ShellState(examples = current.examples)
        runIo { readInventory().copy(error = ComputeResult.Failure.STALE.hint) }
        return true
    }

    private fun dismissPage(reason: ComputeResult.Failure) {
        state.value = state.value.copy(display = null, outcome = null)
        runIo { previous ->
            val inventory = shelf.load()
            val selected = previous.selected?.let { old ->
                inventory.byId[old.spec.id]?.takeIf { it.digest == old.digest }
            }
            previous.copy(inventory = inventory, selected = selected, error = reason.hint)
        }
    }

    fun reload() = runIo { readInventory() }

    fun managePlugins() {
        val shown = state.value
        if (!shown.busy && shown.onOverview) state.value = shown.copy(managing = true, error = null)
    }

    fun subscribe(entry: Entry, shown: ShellState, enable: Boolean) {
        if (state.value !== shown || shown.busy || shown.preview != null) return
        val inventory = shown.inventory ?: return
        runIo { before ->
            val updated = shelf.subscribe(entry, enable, inventory.revision)
            if (enable) ShellState(updated, before.examples, damagedStore = before.damagedStore)
            else before.copy(inventory = updated, managing = before.managing && updated.overview.isNotEmpty())
        }
    }

    fun setSurface(entry: Entry, shown: ShellState, surface: Surface, enable: Boolean, lead: Int = 10) {
        val inventory = shown.inventory ?: return
        if (state.value !== shown || shown.busy || shown.preview != null) return
        runIo { before ->
            before.copy(inventory = shelf.setSurface(entry, surface, enable, lead, inventory.revision))
        }
    }

    fun overviewFeed(entry: Entry, revision: Long) =
        SubscriptionFeed(ServiceSubscription.Overview(entry, revision)) { subscription, manual ->
            services.read(subscription, manual)
        }

    fun openFromOverview(entry: Entry, shown: ShellState) {
        val inventory = shown.inventory ?: return
        if (state.value !== shown || !shown.onOverview || shown.busy ||
            inventory.revision != ExtensionShelf.revisions.value || entry !in inventory.overview
        ) return
        if (!entry.isPage) return open(entry)
        state.value = shown.copy(selected = entry, direct = true, error = null)
        compute()
    }

    fun refreshReminders() {
        if (state.value.inventory != null) viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            ChaoxingReminders.refresh(app, shelf)
            if (state.value.inventory?.surfaces?.reminders?.isNotEmpty() == true) {
                BackgroundSubscriptions.request(app)
            }
        }
    }

    fun openReminder(intent: Intent) {
        if (intent.action == OPEN_SURFACE) {
            val ticket = intent.getStringExtra(HANDLE) ?: return
            viewModelScope.launch {
                val loaded = state.first { !it.busy && (it.inventory != null || it.error != null) }
                val inventory = loaded.inventory ?: return@launch
                val grant = inventory.surfaces.run {
                    listOfNotNull(widget).plus(reminders.values).singleOrNull { it.ticket == ticket }
                } ?: return@launch
                if (!loaded.home || inventory.revision != ExtensionShelf.revisions.value) return@launch
                val entry = inventory.entries.singleOrNull { it.digest == grant.owner } ?: return@launch
                if (entry.isPage) {
                    state.value = loaded.copy(selected = entry, direct = true, error = null)
                    compute()
                } else open(entry)
            }
            return
        }
        if (intent.action != CHAOXING_REMINDER_OPEN) return
        viewModelScope.launch {
            val loaded = state.first { !it.busy && (it.inventory != null || it.error != null) }
            val inventory = loaded.inventory ?: return@launch
            val entry = withContext(Dispatchers.IO) {
                ChaoxingReminders.consume(getApplication(), intent, shelf, inventory)
            } ?: return@launch
            if (loaded !== state.value || loaded.selected != null || loaded.pages.isNotEmpty()) return@launch
            open(entry)
            compute()
        }
    }

    fun installChaoxingAdapter() = runIo { previous ->
        val item = previous.examples.single { it.entry.spec.id == "adapter.chaoxing" && it.entry.learningAdapter }
        val reader = requireNotNull(previous.selected)
        require(reader.learningReader && previous.preview == null)
        val updated = shelf.install(item)
        previous.copy(inventory = updated, pages = listOf(SettingsPage.Service(reader.spec.id, CHAOXING_RECORDS)))
    }

    fun installSchoolAdapter() = runIo { previous ->
        val inventory = requireNotNull(previous.inventory)
        val sample = previous.examples.single { inventory.school.trusted(it.entry) }
        previous.copy(inventory = shelf.install(sample))
    }

    fun useAccount(account: String?) = runIo { previous ->
        require(previous.pages.lastOrNull() is SettingsPage.Account)
        previous.copy(inventory = shelf.useAccount(account))
    }

    fun loginCampus(shown: ShellState, username: String, password: String, academic: Boolean = false) {
        if (shown !== state.value || shown.busy || shown.pages.lastOrNull() !is SettingsPage.Account) return
        val current = shown.inventory ?: return
        state.value = shown.copy(busy = true, syncing = true, error = null)
        refresh = viewModelScope.launch {
            val next = try {
                val updated = withContext(Dispatchers.IO) {
                    if (academic) shelf.connectAcademic(current.revision, username, password)
                    else shelf.loginCampus(current.revision, username, password)
                }
                shown.copy(inventory = updated, display = null, trial = null, receipt = null, outcome = null,
                    error = null, academicUpdate = updated.revision.takeIf { academic })
            } catch (_: CancellationException) {
                ensureActive()
                shown.copy(error = "账号已变化，请重新检查")
            } catch (problem: com.sh1roko.sdjupocket.dev.sdju.LoginProblem) {
                shown.copy(error = problem.hint)
            } catch (_: ServiceStore.Damaged) {
                shown.copy(error = ComputeResult.Failure.DAMAGED.hint, damagedStore = true)
            } catch (_: Exception) {
                shown.copy(error = "未能保存教务会话，请检查设备存储")
            }
            ensureActive()
            state.value = next
            refresh = null
            if (!discardStaleInventory()) watchExpiry()
        }
    }

    fun resetSelection(shown: ShellState) {
        if (state.value !== shown || shown.pages.lastOrNull() !is SettingsPage.Account) return
        runIo { previous ->
            previous.copy(inventory = shelf.resetSelection(requireNotNull(previous.inventory)))
        }
    }

    fun allowQuery(owner: Entry, request: SessionRequest, allow: Boolean) = runIo { previous ->
        require(previous.pages.lastOrNull() == SettingsPage.Access(owner.spec.id))
        val expected = previous.inventory?.school?.sessionId
        previous.copy(inventory = shelf.allowQuery(owner, request, allow, expected, requireNotNull(previous.inventory).revision))
    }

    fun sourcesFromPage(shown: ShellState) {
        val owner = shown.selected ?: return
        if (state.value !== shown || shown.busy || shown.display == null || owner.spec.sourceModes.isEmpty()) return
        val target = owner.spec.sourceModes.keys.singleOrNull()?.let { SettingsPage.Service(owner.spec.id, it) }
            ?: SettingsPage.Plugin(owner.spec.id)
        state.value = shown.copy(display = null, error = null, pages = listOf(target))
    }

    fun schoolFromPage(shown: ShellState) {
        val owner = shown.selected ?: return
        if (state.value !== shown || shown.busy || shown.display == null || owner.spec.requests.isEmpty()) return
        shown.display.proposal?.discard()
        state.value = shown.copy(display = null, error = null, pages = listOf(SettingsPage.Access(owner.spec.id)))
    }

    fun cancelProposal(proposal: SchoolProposal, expired: Boolean = false) {
        proposal.discard()
        val current = state.value
        if (current.display?.proposal !== proposal) return
        state.value = current.copy(display = OpenPage(current.display.frame),
            error = if (expired) "本次确认已过期，请重新选择课程" else null)
    }

    fun confirmProposal(proposal: SchoolProposal) {
        val current = state.value
        if (current.busy || current.display?.proposal !== proposal || current.selected != proposal.owner ||
            proposal.needsGrant || proposal.problem != null) return
        state.value = current.copy(busy = true, display = OpenPage(), error = null)
        viewModelScope.launch {
            val inventory = try {
                withContext(Dispatchers.IO) { shelf.confirm(proposal) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                state.value = current.copy(display = null, error = "本次操作未能确认，请检查授权并重新查询")
                if (!discardStaleInventory()) checkExpiry()
                return@launch
            }
            state.value = current.copy(inventory = inventory, display = OpenPage(), error = null)
            if (discardStaleInventory()) return@launch
            android.widget.Toast.makeText(getApplication<Application>(), "${proposal.action}成功",
                android.widget.Toast.LENGTH_SHORT).show()
            execute(null)
        }
    }

    fun learningFromPage(shown: ShellState) {
        if (state.value !== shown || shown.busy || shown.display == null || shown.selected?.usesLearning != true) return
        state.value = shown.copy(display = null, error = null, pages = listOf(SettingsPage.Learning()))
    }

    fun allowLearning(entry: Entry, grant: Boolean, shown: ShellState) {
        if (shown !== state.value || shown.pages.lastOrNull() !is SettingsPage.Learning) return
        runIo { it.copy(inventory = shelf.allowLearning(entry, grant, requireNotNull(shown.inventory).revision)) }
    }

    fun signOutLearning(shown: ShellState) {
        if (shown !== state.value || shown.pages.lastOrNull() !is SettingsPage.Learning) return
        runIo { it.copy(inventory = shelf.signOutLearning(requireNotNull(shown.inventory).revision)) }
    }

    fun syncLearning(shown: ShellState, submission: LearningSubmission? = null) {
        if (state.value !== shown || shown.busy) return
        val inventory = shown.inventory ?: return
        val page = shown.display != null && shown.selected?.let(inventory::canReadLearning) == true
        if ((page && submission != null) || (!page && shown.pages.lastOrNull() !is SettingsPage.Learning)) return
        state.value = shown.copy(busy = true, syncing = true, error = null)
        refresh = viewModelScope.launch {
            var error: String? = null
            val updated = try {
                withContext(Dispatchers.IO) { shelf.syncLearning(inventory.revision, submission) }
            } catch (_: CancellationException) {
                ensureActive()
                error = "账号或授权已变化，请重新检查"
                null
            } catch (problem: LearningProblem) {
                error = problem.hint
                null
            } catch (_: Exception) {
                error = "学习记录保存失败，请检查存储空间"
                null
            }
            ensureActive()
            // Drop old event tokens before checking the new generation, otherwise a successful
            // refresh looks exactly like a revoke from another window.
            val next = shown.afterLearningSync(updated, error)
            state.value = if (updated == null && error != null) {
                // Renewal can pause while the cached frame remains valid.
                val latest = withContext(Dispatchers.IO) {
                    try { shelf.load() } catch (_: Exception) { inventory }
                }
                next.copy(inventory = latest.takeIf { it.revision == inventory.revision } ?: inventory)
            } else next
            refresh = null
            if (discardStaleInventory()) return@launch
            if (page && updated != null) {
                // Only the view preferences survive a refresh. No previous event remains valid.
                val resume = if (shown.selected.learningReader &&
                    inventory.learning.session == updated.learning.session
                ) shown.display.frame?.let { ChaoxingResume(it, updated, refreshed = true) } else null
                execute(null, autoRefresh = false, resume = resume)
            } else watchExpiry()
        }
    }

    fun stopSync() {
        if (!state.value.syncing) return
        refresh?.cancel()
        refresh = null
        state.value = state.value.copy(syncing = false, busy = false)
        discardStaleInventory()
    }

    private fun watchExpiry() {
        expiry?.cancel()
        val school = state.value.inventory?.school ?: return
        if (school.sessionId == null || school.campus) return
        // A failed disk read must not spin on an expired snapshot.
        if (!school.activeAt(System.currentTimeMillis()) && state.value.error != null) return
        expiry = viewModelScope.launch {
            while (school.activeAt(System.currentTimeMillis())) {
                delay((school.expiresAt - System.currentTimeMillis()).coerceIn(1, 60_000))
            }
            if (state.value.inventory?.school?.sessionId == school.sessionId) checkExpiry()
        }
    }

    fun checkExpiry() {
        if (discardStaleInventory()) return
        val current = state.value
        val inventory = current.inventory ?: return
        val school = inventory.school
        if (school.sessionId == null || school.activeAt(System.currentTimeMillis())) return
        val selected = current.selected
        val scoped = current.trial != null || (selected != null && inventory.usesProfile(selected))
        if (current.running && !scoped) return
        if (current.running) stopComputation()
        if (state.value.busy) return // Recheck after the pending edit.
        if (scoped) state.value = state.value.copy(display = null, outcome = null)
        runIo { it.copy(inventory = shelf.load()) }
    }

    private fun readInventory(): ShellState {
        val assets = getApplication<Application>().assets
        // A failed migration must still expose plugin management and explicit store recovery.
        var damaged = false
        val warning = try {
            shelf.migrateScheduleExamples { id -> assets.open("examples/$id.sdplugin").use(Preview::read) }
            null
        } catch (_: ServiceStore.Damaged) {
            damaged = true
            ComputeResult.Failure.DAMAGED.hint
        } catch (_: java.io.IOException) {
            "课表示例升级未完成，请检查存储空间后重试"
        } catch (_: IllegalArgumentException) {
            "课表示例未能升级，请检查插件文件"
        }
        val inventory = shelf.load()
        val paths = assets.list("examples").orEmpty()
        val examples = paths.sorted().mapNotNull { path ->
            try {
                assets.open("examples/$path").use(Preview::read)
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: java.io.IOException) {
                null
            }
        }
        return ShellState(inventory, examples, damagedStore = damaged,
            error = warning ?: if (examples.size != paths.size) "部分内置示例无法读取" else null)
    }

    fun open(entry: Entry, candidate: Preview? = null) {
        val current = state.value
        if (!current.busy && current.selected == null && current.pages.isEmpty()) {
            state.value = current.copy(selected = entry, preview = candidate, direct = false, error = null)
        }
    }

    fun settings(page: SettingsPage) {
        if (state.value.display != null) return
        stopComputation()
        val current = state.value
        if (current.busy || page in current.pages || current.inventory == null) return
        state.value = current.copy(pages = current.pages + page, error = null)
    }

    // A failed navigation must not trap the user. Other failures keep the previous frame navigable.
    fun navigateBack() {
        val shown = state.value
        val page = shown.display
        val frame = page?.frame?.content
        if (!shown.busy && page?.failedEvent?.target != "@back" && page?.proposal == null && frame?.back == true) {
            sendEvent(frame, PageEvent("@back", ""))
        } else close()
    }

    fun close() {
        stopSync()
        stopComputation()
        val current = state.value
        if (current.busy) return
        state.value = when {
            current.display != null && current.direct ->
                current.copy(display = null, selected = null, direct = false, error = null)
            current.display != null -> current.copy(display = null, error = null)
            current.pages.isNotEmpty() -> current.copy(pages = current.pages.dropLast(1), error = null)
            current.home -> current.copy(managing = false, error = null)
            else -> current.copy(selected = null, preview = null, direct = false, outcome = null, error = null)
        }
        checkExpiry()
    }

    fun compute() {
        if (state.value.display == null) execute(null)
    }

    suspend fun preload(display: OpenPage) {
        val current = state.value
        val entry = current.selected ?: return
        val page = display.frame ?: return
        if (current.display !== display || current.busy || display.error != null || display.proposal != null ||
            page.generation != current.inventory?.revision || entry.usesLearning
        ) return
        display.neighbours.populate(services, entry, page)
    }

    fun sendEvent(frame: NativePage, event: PageEvent) {
        val display = state.value.display ?: return
        // Late callbacks from an outgoing composition must not run against another frame.
        if (display.proposal != null || display.frame?.content !== frame || !frame.accepts(event)) return
        stopSync()
        if (state.value.display === display) execute(PageInteraction(display.frame, event))
    }

    fun retryPage(display: OpenPage) {
        if (state.value.display !== display || display.error == null || state.value.syncing) return
        val retry = if (display.frame != null && display.failedEvent != null)
            PageInteraction(display.frame, display.failedEvent) else null
        execute(retry)
    }

    fun tick(shown: ShellState) {
        if (state.value !== shown || shown.busy || shown.selected?.learningReader != true) return
        val frame = shown.display?.frame ?: return
        val inventory = shown.inventory ?: return
        if (frame.generation != inventory.revision) return
        execute(null, autoRefresh = false, resume = ChaoxingResume(frame, inventory, refreshed = false))
    }

    private fun execute(
        interaction: PageInteraction?, autoRefresh: Boolean = true, resume: ChaoxingResume? = null,
    ) {
        val current = state.value
        val entry = current.selected ?: return
        if (current.busy || current.preview != null || current.pages.isNotEmpty() ||
            current.inventory?.byId?.get(entry.spec.id) != entry ||
            !entry.enabled || entry.spec.execution == null) return
        // A reload after interruption requests a fresh render without replaying the gesture.
        val lastFrame = interaction?.previous ?: current.display?.frame
        val prepared = current.display?.neighbours?.take(entry, interaction)
        val opening = if (entry.isPage) OpenPage(lastFrame, neighbours = PagerWindow(prepared?.target)) else null
        val submission = interaction != null && interaction.previous.content.sections.any { section ->
            section.nodes.any { it is PageNode.Form && it.id == interaction.event.target }
        }
        // A successful local interaction does not repair a failed network sync.
        val syncError = current.error.takeIf { entry.usesLearning && current.display != null }
        state.value = current.copy(busy = true, running = true, display = opening, outcome = null, error = syncError)
        computation = viewModelScope.launch {
            val result = try {
                if (entry.isService) services.run(entry, interaction, resume, prepared) else {
                    val input = withContext(Dispatchers.IO) { shelf.prepare(entry) }
                    ComputeRunner.run(getApplication(), input)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                ComputeResult.Failure.UNAVAILABLE
            }
            ensureActive()
            if (result is ComputeResult.Failure && result in setOf(
                    ComputeResult.Failure.SCHOOL_EXPIRED, ComputeResult.Failure.SCHOOL_DENIED, ComputeResult.Failure.STALE,
                    ComputeResult.Failure.LEARNING_DENIED,
                )) {
                state.value = current
                dismissPage(result)
                return@launch
            }
            state.value = when {
                // A proposed action is not a result. Keep the last trusted frame until a fresh query.
                result is ComputeResult.Page && result.proposal != null ->
                    current.copy(display = OpenPage(lastFrame, proposal = result.proposal))
                result is ComputeResult.Page -> current.copy(display = OpenPage(result), error = syncError)
                entry.isPage && result is ComputeResult.Failure -> current.copy(
                    display = OpenPage(lastFrame, failedEvent = interaction?.event?.takeUnless { submission }, error =
                        if (submission) "未能完成操作，请核对表单后重新提交。"
                        else if (entry.spec.sourceModes.isNotEmpty() && result in setOf(
                                ComputeResult.Failure.SCRIPT, ComputeResult.Failure.SERVICE, ComputeResult.Failure.SOURCE,
                            )) {
                            val retained = if (lastFrame == null) "" else "仍显示上次结果。"
                            "来源读取失败。${retained}请在「来源」中重新试读或检查配置。"
                        } else result.hint),
                    damagedStore = current.damagedStore || result == ComputeResult.Failure.DAMAGED,
                )
                else -> current.copy(outcome = result, error = null,
                    damagedStore = current.damagedStore || result == ComputeResult.Failure.DAMAGED)
            }
            checkExpiry()
            // Render cached records first. Explicit interaction may cancel the background refresh.
            if (autoRefresh && result is ComputeResult.Page && interaction == null && lastFrame == null &&
                current.inventory.canReadLearning(entry) && !current.inventory.learning.paused &&
                System.currentTimeMillis() - (current.inventory.learning.fetchedAt ?: 0L) !in 0L..300_000L
            ) syncLearning(state.value)
        }
    }

    fun stopComputation() {
        state.value.display?.neighbours?.stop()
        state.value.display?.proposal?.let { cancelProposal(it) }
        if (state.value.trial != null) state.value = state.value.copy(trial = null, receipt = null)
        if (state.value.running) {
            computation?.cancel()
            val display = state.value.display?.let { OpenPage(it.frame, error = "页面更新已中断，请重新加载") }
            state.value = state.value.copy(busy = false, running = false, display = display)
        }
    }

    fun configure(entry: Entry, key: String, value: String) = runIo { previous ->
        previous.copy(inventory = shelf.setValue(entry, key, value))
    }

    fun resetDamagedData() = runIo {
        shelf.resetDamagedData()
        readInventory()
    }

    fun clearData(entry: Entry) = runIo { previous ->
        previous.copy(inventory = shelf.clearData(entry))
    }

    fun reset(entry: Entry) = runIo { previous ->
        previous.copy(inventory = shelf.reset(entry))
    }

    fun select(owner: Entry, capability: String, provider: Entry?, shown: ShellState) {
        if (state.value !== shown) return
        runIo { previous ->
            previous.copy(inventory = shelf.select(owner, capability, provider, requireNotNull(shown.inventory).revision))
        }
    }

    fun installSource(candidate: Preview, shown: ShellState) {
        val page = shown.pages.lastOrNull() as? SettingsPage.Service ?: return
        if (state.value !== shown || candidate !in shown.examples || page.capability !in candidate.entry.spec.provides) return
        runIo { it.copy(inventory = shelf.install(candidate)) }
    }

    fun trial(shown: ShellState, request: SourceTrial) {
        if (state.value !== shown || shown.busy ||
            shown.pages.lastOrNull() != SettingsPage.Service(request.owner.spec.id, request.capability)) return
        val pending = shown.copy(trial = request, receipt = null, error = null, outcome = null)
        state.value = pending.copy(busy = true, running = true)
        computation = viewModelScope.launch {
            val result = try {
                pending.copy(receipt = services.trial(request))
            } catch (failure: SchoolTrialFailure) {
                pending.copy(error = failure.failure.hint)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                pending.copy(error = "试读失败，原选择未变。请检查提供者设置与授权。")
            }
            ensureActive()
            if (state.value.trial !== request) return@launch
            state.value = result
            checkExpiry()
        }
    }

    fun acceptTrial(shown: ShellState, receipt: TrialReceipt, append: Boolean, actions: Boolean) {
        if (state.value !== shown || shown.receipt !== receipt) return
        runIo { it.copy(inventory = shelf.acceptTrial(receipt, append, actions)) }
    }

    fun allowActions(shown: ShellState, owner: Entry, key: String, provider: Entry, grant: Boolean) {
        if (state.value !== shown || shown.pages.lastOrNull() != SettingsPage.Service(owner.spec.id, key)) return
        runIo { it.copy(inventory = shelf.allowActions(owner, key, provider, grant, requireNotNull(shown.inventory).revision)) }
    }

    fun reviseSources(shown: ShellState, owner: Entry, key: String, refs: List<SourceRef>) {
        if (state.value !== shown || shown.pages.lastOrNull() != SettingsPage.Service(owner.spec.id, key)) return
        runIo { it.copy(inventory = shelf.reviseSources(owner, key, refs, requireNotNull(shown.inventory).revision)) }
    }

    fun toggleSource(provider: Entry) = runIo { previous ->
        val inventory = shelf.toggle(provider)
        previous.copy(inventory = inventory, selected = previous.selected?.let { inventory.byId[it.spec.id] })
    }

    // After process recreation the document result can arrive before the inventory.
    fun importFile(uri: Uri) {
        if (state.value.busy) {
            pendingDocument = uri
            return
        }
        runIo { previous ->
            val current = if (previous.inventory == null) readInventory() else previous
            require(uri.scheme == "content") { "请通过系统文件选择器打开插件" }
            val resolver = getApplication<Application>().contentResolver
            val preview = try {
                checkNotNull(resolver.openInputStream(uri)).use(Preview::read)
            } catch (invalid: InvalidPageSignature) {
                throw invalid
            } catch (_: IllegalArgumentException) {
                // A document provider can control its own exception messages.
                throw IllegalArgumentException("无法识别此插件，请选择 SDK 格式 1 至 6 的 .sdplugin 文件（不超过 256 KiB）")
            }
            current.copy(inventory = shelf.load(), selected = preview.entry, preview = preview)
        }
    }

    fun install() = runIo { previous ->
        val item = checkNotNull(previous.preview)
        val inventory = shelf.install(item)
        // Keep the detail open so the first launch remains an explicit user action.
        previous.copy(inventory = inventory, selected = item.entry.takeIf { it.isPage }, preview = null)
    }

    fun update(old: Entry) = runIo { previous ->
        val preview = requireNotNull(previous.preview)
        require(previous.selected == preview.entry && previous.inventory?.byId?.get(old.spec.id) == old)
        val inventory = shelf.update(old, preview, requireNotNull(previous.inventory).revision)
        previous.copy(inventory = inventory, selected = inventory.byId.getValue(old.spec.id), preview = null)
    }

    fun rollback(entry: Entry, previous: Entry) = runIo { state ->
        require(state.selected == entry && state.preview == null)
        val inventory = shelf.rollback(entry, previous, requireNotNull(state.inventory).revision)
        state.copy(inventory = inventory, selected = inventory.byId.getValue(entry.spec.id))
    }

    fun toggle() = runIo { previous ->
        val selected = checkNotNull(previous.selected)
        val inventory = shelf.toggle(selected)
        previous.copy(inventory = inventory, selected = inventory.byId.getValue(selected.spec.id))
    }

    fun remove(fileName: String, expected: Entry? = null) = runIo { previous ->
        val inventory = shelf.remove(fileName, expected, requireNotNull(previous.inventory).revision)
        previous.copy(inventory = inventory, selected = null, preview = null)
    }

    private fun runIo(operation: (ShellState) -> ShellState) {
        val previous = state.value.copy(error = null, outcome = null, trial = null, receipt = null)
        if (previous.busy) return
        state.value = previous.copy(busy = true)
        viewModelScope.launch {
            state.value = try {
                withContext(Dispatchers.IO) { operation(previous) }.reconciledWith(previous.inventory).let { next ->
                    if (next.inventory?.needsStoreRecovery == true) next.copy(
                        damagedStore = true, error = ComputeResult.Failure.DAMAGED.hint,
                    ) else next
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: ServiceStore.Damaged) {
                previous.copy(error = ComputeResult.Failure.DAMAGED.hint, damagedStore = true)
            } catch (invalid: IllegalArgumentException) {
                previous.copy(error = invalid.message?.take(120) ?: "插件格式不正确")
            } catch (_: Exception) {
                previous.copy(error = "无法读取或保存插件，请检查文件与可用空间后重试")
            }
            if (discardStaleInventory()) return@launch
            watchExpiry()
            pendingDocument?.let {
                pendingDocument = null
                importFile(it)
            }
        }
    }
}
