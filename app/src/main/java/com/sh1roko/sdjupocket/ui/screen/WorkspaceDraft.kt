package com.sh1roko.sdjupocket.ui.screen

import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Keep the original alongside the draft so rotation cannot turn a stale edit into a fresh one. */
internal data class WorkspaceDraft(val source: WorkspaceState, val value: WorkspaceState = source) {
    val dirty get() = value != source

    fun commit(modules: ModuleSnapshot): WorkspaceState {
        val original = source.workspaces.associateBy { it.id }
        return value.copy(workspaces = value.workspaces.map { item ->
            val previous = original[item.id]
            val next = if (item.id == value.activeId || previous != item)
                item.copy(start = item.savedStart(modules)) else item
            if (previous == null || next == previous) next else next.copy(revision = previous.revision + 1)
        })
    }
}

/**
 * Small edits survive process death. Large edits stay in this activity's memory across rotations:
 * avoid serializing hundreds of private notes into the system bundle or writing a plaintext file.
 * Only the matching saved instance and account may reclaim that slot.
 */
internal class WorkspaceDraftCache : ViewModel() {
    private var pending: Pending? = null
    private class Pending(val owner: String, val token: ByteArray, val draft: WorkspaceDraft)

    fun clear(owner: String) {
        if (pending?.owner == owner) pending = null
    }

    fun save(owner: String, draft: WorkspaceDraft): ByteArray? {
        clear(owner)
        if (!draft.dirty) return null
        fun WorkspaceState.richSlots() = workspaces.sumOf { workspace ->
            workspace.pageSettings.size + workspace.cards.count { it.preferences != null || it.presentation != null }
        }
        if (maxOf(draft.value.richSlots(), draft.source.richSlots()) < 128) {
            try {
                val buffer = ByteArrayOutputStream()
                GZIPOutputStream(buffer).bufferedWriter().use {
                    it.appendLine(owner)
                    it.appendLine(WorkspaceCodec.encode(draft.source))
                    it.write(WorkspaceCodec.encode(draft.value))
                }
                if (buffer.size() <= 128 * 1024) return buffer.toByteArray()
            } catch (_: IllegalArgumentException) {
                // An unsaved edit can temporarily exceed the private snapshot limit.
            }
        }
        val token = UUID.randomUUID().toString().toByteArray()
        pending = Pending(owner, token, draft)
        return token
    }

    fun restore(owner: String, bytes: ByteArray): WorkspaceDraft? {
        if (bytes.firstOrNull() != 0x1f.toByte()) {
            val slot = pending ?: return null
            if (slot.owner != owner || !slot.token.contentEquals(bytes)) return null
            pending = null
            return slot.draft
        }
        return runCatching {
            GZIPInputStream(bytes.inputStream()).bufferedReader().use {
                require(it.readLine() == owner)
                WorkspaceDraft(
                    WorkspaceCodec.decodeBackup(requireNotNull(it.readLine())),
                    WorkspaceCodec.decodeBackup(requireNotNull(it.readLine())),
                )
            }
        }.getOrNull()
    }
}

@Composable
internal fun rememberWorkspaceDraft(owner: String, state: WorkspaceState): MutableState<WorkspaceDraft> {
    // Module stores are intentionally disposed on configuration changes. Use only the activity
    // for the short-lived overflow slot, never the singleton service locator.
    val activity = LocalActivity.current
    val cache = if (activity is ViewModelStoreOwner) {
        viewModel<WorkspaceDraftCache>(activity) { WorkspaceDraftCache() }
    } else remember { WorkspaceDraftCache() }
    DisposableEffect(owner, activity) {
        onDispose { if (activity?.isChangingConfigurations != true) cache.clear(owner) }
    }
    var lost = false
    val saver = Saver<WorkspaceDraft, ByteArray>(
        save = { cache.save(owner, it) },
        restore = {
            // A null inner state restoration can create a non-null MutableState containing null.
            cache.restore(owner, it) ?: WorkspaceDraft(state).also { lost = true }
        },
    )
    val draft = rememberSaveable(owner, stateSaver = saver) { mutableStateOf(WorkspaceDraft(state)) }
    if (lost) {
        val context = LocalContext.current
        LaunchedEffect(owner) {
            Toast.makeText(context, "上次的工作区草稿未能恢复，已载入最近保存的方案。", Toast.LENGTH_LONG).show()
        }
    }
    return draft
}
