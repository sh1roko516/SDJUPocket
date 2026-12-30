package com.sh1roko.sdjupocket.localmode

import android.content.Context
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.PluginStore
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only ordinary, zero-capability files are eligible. No catalog or grant API is exposed. */
internal fun InstalledPlugin.localOnly() =
    catalogKind == null && pkg.permissions.isEmpty() && grants.isEmpty() && !blocked

internal class LocalPluginSnapshot(
    val state: PluginState,
    val settings: Map<String, SavedCardPreferences>,
    val damaged: Set<String>,
) {
    val enabled = state.plugins.filter { it.localOnly() && it.enabled && !state.paused && it.pkg.id !in damaged }
        .sortedBy { it.pkg.id }
}

/** A separate device directory and writer. No school identity or signed-in registry is involved. */
internal class LocalPluginStore(private val root: File) {
    private val files = PluginStore(File(root, "archives"))
    private val installed by lazy { files.observe(DEVICE) }
    private val snapshots by lazy { MutableStateFlow(load()) }

    fun observe() = snapshots.asStateFlow()

    private fun load(): LocalPluginSnapshot {
        val state = installed.value
        val settings = mutableMapOf<String, SavedCardPreferences>()
        val damaged = mutableSetOf<String>()
        for (item in state.plugins.filter { it.localOnly() }) {
            val target = settingsFile(item.pkg.id)
            if (!target.exists()) continue
            try {
                require(target.length() in 1..WorkspaceCodec.MAX_BYTES.toLong())
                val cards = WorkspaceCodec.decodeBackup(target.readText()).workspaces.single().cards
                require(cards.isNotEmpty() && cards.distinctBy { it.type }.size == cards.size)
                val checked = cards.associate { card ->
                    require(card.supported)
                    val values = requireNotNull(card.preferences)
                    checkSettings(item, card.type, values)
                    card.type to values
                }
                settings.putAll(checked)
            } catch (_: IOException) {
                damaged.add(item.pkg.id)
            } catch (_: IllegalArgumentException) {
                damaged.add(item.pkg.id)
            }
        }
        return LocalPluginSnapshot(state, settings, damaged)
    }

    private fun checkSettings(item: InstalledPlugin, id: String, values: SavedCardPreferences) {
        val fields = requireNotNull(item.pkg.cards.find { it.id == id }?.settings)
        require(item.settingsOrigin == values.origin && !fields.resolve(values.choices).review)
    }

    private fun checkCurrent(expected: LocalPluginSnapshot) {
        require(snapshots.value === expected) { "本地扩展已变化，请重新打开" }
    }

    @Synchronized
    fun install(expected: LocalPluginSnapshot, preview: PluginPackage, archive: ByteArray) {
        checkCurrent(expected)
        require(archive.size <= PluginCodec.MAX_ARCHIVE_BYTES)
        val bytes = archive.copyOf()
        val pkg = PluginCodec.parse(bytes)
        require(pkg.sha256 == preview.sha256 && pkg.permissions.isEmpty()) { "仅支持无需授权的离线插件" }
        require(expected.state.plugins.none { it.pkg.id == pkg.id } && pkg.id !in expected.state.quarantined) {
            "同标识插件已存在，请先移除原插件"
        }
        // A fresh installation must never adopt notes left by an interrupted removal.
        Files.deleteIfExists(settingsFile(pkg.id).toPath())
        files.change(DEVICE, expected.state, PluginChange.Install(bytes))
        try {
            files.change(DEVICE, installed.value, PluginChange.Enable(pkg.id, true))
        } finally {
            // Even if enabling failed, expose the installed but inactive package for recovery.
            snapshots.value = load()
        }
    }

    @Synchronized
    fun enable(expected: LocalPluginSnapshot, id: String, enabled: Boolean) {
        checkCurrent(expected)
        require(expected.state.plugins.any { it.pkg.id == id && it.localOnly() })
        files.change(DEVICE, expected.state, PluginChange.Enable(id, enabled))
        snapshots.value = load()
    }

    @Synchronized
    fun remove(expected: LocalPluginSnapshot, id: String) {
        checkCurrent(expected)
        files.change(DEVICE, expected.state, PluginChange.Remove(id))
        try {
            // Quarantined archives no longer have a readable digest, but still have a pointer ID.
            Files.deleteIfExists(settingsFile(id).toPath())
        } finally {
            snapshots.value = load()
        }
    }

    // Reuse the strict private settings codec without touching the account's workspace files.
    private fun settingsFile(id: String): File {
        require(Regex("[a-z][a-z0-9.]{1,95}").matches(id))
        return File(root, "settings-$id.json")
    }

    @Synchronized
    fun configure(expected: LocalPluginSnapshot, id: String, values: SavedCardPreferences?) {
        checkCurrent(expected)
        val item = expected.enabled.single { it.pkg.cards.any { card -> card.id == id } }
        if (values != null) checkSettings(item, id, values)
        val target = settingsFile(item.pkg.id)
        val cards = item.pkg.cards.mapNotNull { card ->
            val selection = if (card.id == id) values else expected.settings[card.id]
            selection?.let { WorkspaceCard(UUID.randomUUID().toString(), card.id, preferences = it) }
        }
        if (cards.isEmpty()) Files.deleteIfExists(target.toPath()) else {
            val plan = Workspace(UUID.randomUUID().toString(), "本地扩展", cards = cards)
            val text = WorkspaceCodec.encode(WorkspaceState(plan.id, listOf(plan)))
            val staging = File(root, "settings.tmp")
            try {
                staging.outputStream().use { it.write(text.toByteArray()); it.fd.sync() }
                Files.move(staging.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                staging.delete()
            }
        }
        snapshots.value = load()
    }

    companion object {
        private const val DEVICE = "device"
        private var instance: LocalPluginStore? = null

        @Synchronized
        fun get(context: Context): LocalPluginStore = instance ?:
            LocalPluginStore(File(context.noBackupFilesDir, "local-mode/extensions")).also { instance = it }
    }
}
