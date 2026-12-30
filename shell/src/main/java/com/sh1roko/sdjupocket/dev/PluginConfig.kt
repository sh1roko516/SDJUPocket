package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.platform.runtime.ExtensionSetting
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Neither a display name nor a locally declared id authenticates a replacement. */
internal data class SourceRef(val id: String, val digest: String) {
    fun matches(entry: Entry?) = entry?.spec?.id == id && entry.digest == digest
}

internal data class PluginConfig(
    val overrides: Map<String, String> = emptyMap(),
    val sources: Map<String, SourceRef> = emptyMap(),
    val damaged: Boolean = false,
) {
    fun value(field: ExtensionSetting) = overrides[field.key] ?: field.default

    fun withValue(field: ExtensionSetting, value: String): PluginConfig {
        require(field.accepts(value)) { "请检查设置内容" }
        return copy(overrides = if (value == field.default) overrides - field.key else overrides + (field.key to value))
    }
}

/** One small, versioned snapshot per installed archive in noBackupFilesDir. Caller holds the shelf lock. */
internal class ConfigFiles(private val root: File) {
    private fun file(digest: String) = File(root, "$digest.config")

    fun read(entry: Entry, strict: Boolean = false): PluginConfig {
        val file = file(entry.digest)
        if (Files.notExists(file.toPath())) return PluginConfig()
        return try {
            require(Files.size(file.toPath()) in 1L..16384L)
            DataInputStream(file.inputStream().buffered()).use { stream ->
                require(stream.readInt() == 1)
                val values = mutableMapOf<String, String>()
                repeat(stream.readUnsignedByte()) {
                    val key = stream.readUTF()
                    val value = stream.readUTF()
                    require(entry.spec.settings.any { it.key == key && it.accepts(value) })
                    require(values.put(key, value) == null)
                }
                val bindings = mutableMapOf<String, SourceRef>()
                repeat(stream.readUnsignedByte()) {
                    val capability = stream.readUTF()
                    val source = SourceRef(stream.readUTF(), stream.readUTF())
                    require(capability in entry.spec.inputs && source.id.matches(ID) &&
                        source.id.length <= 80 && source.digest.matches(HASH))
                    require(bindings.put(capability, source) == null)
                }
                require(stream.read() == -1)
                PluginConfig(values, bindings)
            }
        } catch (error: IOException) {
            if (strict && error !is java.io.EOFException && error !is java.io.UTFDataFormatException) throw error
            PluginConfig(damaged = true)
        } catch (_: IllegalArgumentException) {
            PluginConfig(damaged = true)
        }
    }

    fun write(entry: Entry, config: PluginConfig) {
        val pending = File(root, "config.pending")
        try {
            pending.outputStream().use { output ->
                val data = DataOutputStream(output.buffered())
                data.writeInt(1)
                data.writeByte(config.overrides.size)
                config.overrides.forEach { (key, value) ->
                    data.writeUTF(key)
                    data.writeUTF(value)
                }
                data.writeByte(config.sources.size)
                config.sources.forEach { (capability, source) ->
                    data.writeUTF(capability)
                    data.writeUTF(source.id)
                    data.writeUTF(source.digest)
                }
                data.flush()
                output.fd.sync()
            }
            Files.move(pending.toPath(), file(entry.digest).toPath(),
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
