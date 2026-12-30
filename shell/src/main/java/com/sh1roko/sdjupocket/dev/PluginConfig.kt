package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.platform.runtime.ExtensionSetting
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val SOURCE_LIMIT = 3

/** Neither a display name nor a locally declared id authenticates a replacement. */
internal data class SourceRef(val id: String, val digest: String, val actions: Boolean = false) {
    fun matches(entry: Entry?) = entry?.spec?.id == id && entry.digest == digest
}

internal data class PluginConfig(
    val overrides: Map<String, String> = emptyMap(),
    val bindings: Map<String, List<SourceRef>> = emptyMap(),
    val damaged: Boolean = false,
) {
    // Single-source consumers and the legacy event system use only the primary binding.
    val sources get() = bindings.mapValues { it.value.first() }

    fun bind(capability: String, refs: List<SourceRef>) = copy(
        bindings = if (refs.isEmpty()) bindings - capability else bindings + (capability to refs),
    )

    // Revoking a removed binary must not implicitly promote the next source.
    fun without(digest: String) = copy(bindings = bindings.filterValues { refs ->
        refs.none { it.digest == digest }
    })

    fun value(field: ExtensionSetting) = overrides[field.key] ?: field.default

    fun withValue(field: ExtensionSetting, value: String): PluginConfig {
        require(field.accepts(value)) { "请检查设置内容" }
        return copy(overrides = if (value == field.default) overrides - field.key else overrides + (field.key to value))
    }
}

/** One small, versioned snapshot per installed archive in noBackupFilesDir. Caller holds the shelf lock. */
internal class ConfigFiles(private val root: File) {
    private fun file(digest: String) = File(root, "$digest.config")

    fun read(entry: Entry, strict: Boolean = false) = snapshot(file(entry.digest), strict).validated(entry)

    private fun Snapshot.validated(entry: Entry): PluginConfig {
        val valid = config.overrides.all { (key, value) ->
            entry.spec.settings.any { it.key == key && it.accepts(value) }
        } && config.bindings.all { (capability, group) ->
            capability in entry.spec.inputs &&
                (version >= 2 || capability !in entry.spec.sourceModes) &&
                (group.none { it.actions } || entry.isPage && capability in entry.spec.sourceModes) &&
                (group.size == 1 || entry.spec.sourceModes[capability] == "multiple")
        }
        return if (valid) config else PluginConfig(damaged = true)
    }

    // A consumer archive may be unreadable during both removal and reinstall. Revoke from
    // the saved snapshots directly, without loading untrusted code or promoting a fallback.
    fun revokeSource(digest: String, entries: List<Entry>) {
        val owners = entries.associateBy { it.digest }
        val snapshots = root.listFiles() ?: throw IOException("无法读取插件设置目录")
        for (file in snapshots) {
            val key = file.nameWithoutExtension
            if (file.extension != "config" || key == digest || !HASH.matches(key)) continue
            val saved = snapshot(file, strict = true)
            val owner = owners[key]
            val config = if (owner != null) saved.validated(owner) else saved.config
            val retained = config.without(digest)
            if (retained == config) continue
            // Without the manifest only preferences are safe to restore. Dropping a malformed
            // group must never silently re-validate the remaining grants.
            val safe = if (owner == null) retained.copy(bindings = emptyMap()) else retained
            write(file, safe, saved.version)
        }
    }

    private data class Snapshot(val config: PluginConfig, val version: Int = 2)

    private fun snapshot(file: File, strict: Boolean): Snapshot {
        if (Files.notExists(file.toPath())) return Snapshot(PluginConfig())
        return try {
            require(Files.size(file.toPath()) in 1L..16384L)
            DataInputStream(file.inputStream().buffered()).use { stream ->
                val version = stream.readInt().also { require(it in 1..3) }
                val values = mutableMapOf<String, String>()
                repeat(stream.readUnsignedByte()) {
                    val key = stream.readUTF()
                    val value = stream.readUTF()
                    require(values.put(key, value) == null)
                }
                val bindings = mutableMapOf<String, List<SourceRef>>()
                repeat(stream.readUnsignedByte()) {
                    val capability = stream.readUTF()
                    val count = if (version == 1) 1 else stream.readUnsignedByte()
                    require(count in 1..SOURCE_LIMIT)
                    val group = List(count) {
                        val source = SourceRef(stream.readUTF(), stream.readUTF(),
                            version >= 3 && stream.readUnsignedByte().also { require(it <= 1) } == 1)
                        require(source.id.matches(ID) && source.id.length <= 80 && source.digest.matches(HASH))
                        source
                    }
                    require(group.distinctBy { it.id }.size == count && group.distinctBy { it.digest }.size == count)
                    require(bindings.put(capability, group) == null)
                }
                require(stream.read() == -1)
                Snapshot(PluginConfig(values, bindings), version)
            }
        } catch (error: IOException) {
            if (strict && error !is java.io.EOFException && error !is java.io.UTFDataFormatException) throw error
            Snapshot(PluginConfig(damaged = true))
        } catch (_: IllegalArgumentException) {
            Snapshot(PluginConfig(damaged = true))
        }
    }

    fun write(entry: Entry, config: PluginConfig) = write(file(entry.digest), config, 3)

    private fun write(destination: File, config: PluginConfig, version: Int) {
        val pending = File(root, "config.pending")
        try {
            pending.outputStream().use { output ->
                val data = DataOutputStream(output.buffered())
                data.writeInt(version)
                data.writeByte(config.overrides.size)
                config.overrides.forEach { (key, value) ->
                    data.writeUTF(key)
                    data.writeUTF(value)
                }
                data.writeByte(config.bindings.size)
                config.bindings.forEach { (capability, group) ->
                    data.writeUTF(capability)
                    if (version >= 2) data.writeByte(group.size) else require(group.size == 1)
                    group.forEach { source ->
                        data.writeUTF(source.id)
                        data.writeUTF(source.digest)
                        if (version >= 3) data.writeBoolean(source.actions)
                    }
                }
                data.flush()
                output.fd.sync()
            }
            Files.move(pending.toPath(), destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    fun clear(digest: String) {
        require(digest.matches(HASH))
        Files.deleteIfExists(file(digest).toPath())
    }

    private companion object {
        val ID = Regex("[a-z][a-z0-9-]*(?:[.][a-z][a-z0-9-]*)+")
        val HASH = Regex("[0-9a-f]{64}")
    }
}
