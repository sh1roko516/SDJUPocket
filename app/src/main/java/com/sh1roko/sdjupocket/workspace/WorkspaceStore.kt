package com.sh1roko.sdjupocket.workspace

import android.content.Context
import android.util.AtomicFile
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.local.SettingsStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** All disk calls run on IO. Never acquire the account lock from this class. */
internal class WorkspaceStore(
    private val legacy: () -> OverviewLayout,
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
) {
    private val sessions = mutableMapOf<String, MutableStateFlow<WorkspaceState>>()

    private fun decode(text: String?): WorkspaceState? = text?.let {
        try {
            WorkspaceCodec.decode(it)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun session(
        owner: String,
        starter: StarterLayout? = null,
        onStart: (StarterResult) -> Unit = {},
    ): MutableStateFlow<WorkspaceState> {
        val key = storageKey(owner)
        return sessions.getOrPut(key) {
            val raw = read(key)
            val previous = if (raw == null) read("$key.previous") else null
            val initial = if (raw == null && previous == null) legacy() else null
            val customize = starter != null && initial == OverviewLayout()
            val state = when {
                customize -> checkNotNull(starter).create()
                initial != null -> WorkspaceState.migrate(initial)
                else -> decode(raw) ?: decode(previous ?: read("$key.previous")) ?: WorkspaceState.migrate()
            }
            // A fallback is read-only until the user explicitly saves. Never replace an
            // unreadable or future snapshot with a first-use layout.
            if (raw == null) {
                try {
                    write(key, WorkspaceCodec.encode(state))
                    if (customize) onStart(StarterResult.Applied)
                } catch (_: IOException) {
                    if (customize) onStart(StarterResult.MemoryOnly)
                }
            }
            MutableStateFlow(state)
        }
    }

    /** A choice from the sign-in window can only seed this owner's first session. */
    @Synchronized fun open(owner: String, starter: StarterLayout?): WorkspaceOpening {
        var result = if (starter == null) StarterResult.Standard else StarterResult.Existing
        val flow = session(owner, starter) { result = it }
        return WorkspaceOpening(flow.asStateFlow(), result)
    }

    @Synchronized fun observe(owner: String): StateFlow<WorkspaceState> = session(owner).asStateFlow()
    @Synchronized fun snapshot(owner: String): WorkspaceState = session(owner).value

    @Synchronized fun replace(owner: String, expected: WorkspaceState, next: WorkspaceState): Boolean {
        val flow = session(owner)
        if (flow.value != expected) return false
        val encoded = WorkspaceCodec.encode(next)
        val key = storageKey(owner)
        write("$key.previous", WorkspaceCodec.encode(expected))
        write(key, encoded)
        flow.value = next
        return true
    }

    @Synchronized fun merge(owner: String, incoming: WorkspaceState) {
        val current = snapshot(owner)
        val result = current.merge(incoming)
        if (result != current) check(replace(owner, current, result))
    }

    companion object {
        internal fun load(exists: () -> Boolean, read: () -> ByteArray): String? = try {
            read().decodeToString(throwOnInvalidSequence = true)
        } catch (_: FileNotFoundException) {
            if (exists()) "" else null
        } catch (_: IOException) {
            ""
        }

        internal fun storageKey(owner: String): String {
            require(owner.isNotBlank())
            return MessageDigest.getInstance("SHA-256").digest(owner.toByteArray()).toHexString()
        }

        fun create(context: Context): WorkspaceStore {
            val dir = File(context.noBackupFilesDir, "workspaces-v1")
            fun file(key: String) = AtomicFile(File(dir, key))
            return WorkspaceStore(
                legacy = { SettingsStore.get(context).current.overview },
                read = { key ->
                    val target = file(key)
                    load({ target.baseFile.exists() }) {
                        target.openRead().use { input ->
                            if (input.channel.size() > WorkspaceCodec.MAX_BYTES) byteArrayOf()
                            else input.readBytes()
                        }
                    }
                },
                write = { key, text ->
                    val target = file(key)
                    val output = target.startWrite()
                    try {
                        output.write(text.toByteArray())
                        target.finishWrite(output)
                    } catch (error: Throwable) {
                        target.failWrite(output)
                        throw error
                    }
                },
            )
        }
    }
}
