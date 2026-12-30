package com.sh1roko.sdjupocket.dev

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A local cache key, never an authorization token. Called under the shelf lock. */
internal class SourceRevision(private val root: File) {
    // A plain hash of other plugins' settings would expose short, guessable values.
    private val seed by lazy {
        val file = File(root, "source-revision")
        if (file.isFile && file.length() == 32L) file.readBytes() else {
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val pending = File(root, "source-revision.pending")
            pending.writeBytes(bytes)
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
            bytes
        }
    }

    // Use a separate domain from source revisions. No student number is stored or exposed to JS.
    fun campusProfile(username: String): String = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(seed, "HmacSHA256"))
        "campus-" + doFinal("jwgl/profile/$username".encodeToByteArray()).toHexString()
    }

    fun forInput(inventory: Inventory, owner: Entry, key: String): String {
        require(key in owner.spec.sourceModes && inventory.byId[owner.spec.id] == owner)
        val providers = inventory.serviceProviders(owner, key)
        require(providers.isNotEmpty())
        val bytes = ByteArrayOutputStream()
        val visited = mutableSetOf<String>()
        DataOutputStream(bytes).use { out ->
            fun preferences(entry: Entry) {
                val overrides = inventory.config(entry).overrides
                out.writeInt(overrides.size)
                for ((name, value) in overrides.toSortedMap()) {
                    out.writeUTF(name)
                    out.writeUTF(value)
                }
            }
            fun include(entry: Entry) {
                out.writeUTF(entry.digest)
                if (!visited.add(entry.digest)) return
                preferences(entry)
                val deps = entry.spec.dependencies.keys.sorted()
                out.writeInt(deps.size)
                deps.forEach { include(inventory.byId.getValue(it)) }
                val inputs = entry.spec.inputs.keys.sorted()
                out.writeInt(inputs.size)
                for (input in inputs) {
                    out.writeUTF(input)
                    val choices = inventory.serviceProviders(entry, input)
                    out.writeInt(choices.size)
                    choices.forEach(::include)
                }
            }
            out.writeUTF(owner.digest)
            preferences(owner)
            out.writeUTF(key)
            out.writeInt(providers.size)
            providers.forEach(::include)
        }
        return Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(seed, "HmacSHA256"))
            doFinal(bytes.toByteArray()).toHexString()
        }
    }
}
