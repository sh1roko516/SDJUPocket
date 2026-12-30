package com.sh1roko.sdjupocket.dev

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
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
    data class Plugin(val id: String) : SettingsPage() {
        val drafts = mutableStateMapOf<String, String>()
    }
    data class Service(val owner: String, val capability: String) : SettingsPage()
}

internal data class ShellState(
    val inventory: Inventory? = null,
    val examples: List<Preview> = emptyList(),
    val selected: Entry? = null,
    val preview: Preview? = null,
    val pages: List<SettingsPage> = emptyList(),
    val busy: Boolean = false,
    val damagedStore: Boolean = false,
    val running: Boolean = false,
    val outcome: ComputeResult? = null,
    val error: String? = null,
)

internal class ShellModel(app: Application) : AndroidViewModel(app) {
    private val shelf = ExtensionShelf(File(app.noBackupFilesDir, "extensions-v1"))
    private val services = ServiceRuntime(shelf) { input, depth, exchange ->
        ComputeRunner.run(app, input, depth = depth, exchange = exchange)
    }
    private val state = MutableStateFlow(ShellState())
    val ui = state.asStateFlow()

    private var pendingDocument: Uri? = null
    private var computation: Job? = null

    init { reload() }

    fun reload() = runIo { readInventory() }

    private fun readInventory(): ShellState {
        val inventory = shelf.load()
        val assets = getApplication<Application>().assets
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
        return ShellState(inventory, examples, error = if (examples.size != paths.size) "部分内置示例无法读取" else null)
    }

    fun open(entry: Entry, candidate: Preview? = null) {
        if (!state.value.busy) state.value = state.value.copy(selected = entry, preview = candidate, error = null)
    }

    fun settings(page: SettingsPage) {
        stopComputation()
        val current = state.value
        if (current.busy || page in current.pages || current.inventory == null) return
        state.value = current.copy(pages = current.pages + page, error = null)
    }

    fun close() {
        stopComputation()
        val current = state.value
        if (current.busy) return
        state.value = if (current.pages.isEmpty()) {
            current.copy(selected = null, preview = null, outcome = null, error = null)
        } else {
            current.copy(pages = current.pages.dropLast(1), error = null)
        }
    }

    fun compute() {
        val current = state.value
        val entry = current.selected ?: return
        if (current.busy || current.preview != null || current.pages.isNotEmpty() ||
            current.inventory?.byId?.get(entry.spec.id) != entry ||
            !entry.enabled || entry.spec.execution == null) return
        state.value = current.copy(busy = true, running = true, outcome = null, error = null)
        computation = viewModelScope.launch {
            val result = try {
                if (entry.isService) services.run(entry) else {
                    val input = withContext(Dispatchers.IO) { shelf.prepare(entry) }
                    ComputeRunner.run(getApplication(), input)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                ComputeResult.Failure.UNAVAILABLE
            }
            ensureActive()
            state.value = current.copy(outcome = result, error = null,
                damagedStore = current.damagedStore || result == ComputeResult.Failure.DAMAGED)
        }
    }

    fun stopComputation() {
        if (state.value.running) {
            computation?.cancel()
            state.value = state.value.copy(busy = false, running = false)
        }
    }

    fun configure(entry: Entry, key: String, value: String) = runIo { previous ->
        previous.copy(inventory = shelf.setValue(entry, key, value))
    }

    fun resetDamagedData() = runIo { previous ->
        previous.copy(inventory = shelf.resetDamagedData(), damagedStore = false)
    }

    fun clearData(entry: Entry) = runIo { previous ->
        previous.copy(inventory = shelf.clearData(entry))
    }

    fun reset(entry: Entry) = runIo { previous ->
        previous.copy(inventory = shelf.reset(entry))
    }

    fun select(owner: Entry, capability: String, provider: Entry?) = runIo { previous ->
        previous.copy(inventory = shelf.select(owner, capability, provider))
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
            } catch (_: IllegalArgumentException) {
                // A document provider can control its own exception messages.
                throw IllegalArgumentException("无法识别此插件，请选择 SDK 格式 1 至 4 的 .sdplugin 文件（不超过 256 KiB）")
            }
            current.copy(selected = preview.entry, preview = preview)
        }
    }

    fun install() = runIo { previous ->
        val item = checkNotNull(previous.preview)
        previous.copy(inventory = shelf.install(item), selected = null, preview = null)
    }

    fun toggle() = runIo { previous ->
        val selected = checkNotNull(previous.selected)
        val inventory = shelf.toggle(selected)
        previous.copy(inventory = inventory, selected = inventory.byId.getValue(selected.spec.id))
    }

    fun remove(fileName: String) = runIo { previous ->
        previous.copy(inventory = shelf.remove(fileName), selected = null, preview = null)
    }

    private fun runIo(operation: (ShellState) -> ShellState) {
        val previous = state.value.copy(error = null, outcome = null)
        if (previous.busy) return
        state.value = previous.copy(busy = true)
        viewModelScope.launch {
            state.value = try {
                withContext(Dispatchers.IO) { operation(previous) }.let { next ->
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
            pendingDocument?.let {
                pendingDocument = null
                importFile(it)
            }
        }
    }
}
