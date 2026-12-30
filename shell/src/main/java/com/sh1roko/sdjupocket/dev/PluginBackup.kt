package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.extensions.pluginUtf8
import java.io.InputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal const val BACKUP_CAPABILITY = "local.backup@1"
internal val Entry.supportsBackup get() = spec.execution == "service@1" &&
    BACKUP_CAPABILITY in spec.samples && "local.storage" in spec.permissions
internal class AccountMismatch : Exception()
internal class BackupRejected : Exception()
internal class BackupUnreadable : Exception()

// A bounded file, independent of both the Android Keystore and the local profile seed.
// Context is authenticated but never placed in the file or forwarded to the plugin.
internal object BackupEnvelope {
    private val magic = "SDJP-BACKUP-1".encodeToByteArray()
    private const val SALT = 16
    private const val IV = 12
    private const val TAG = 16
    private const val PAYLOAD = 11_000
    private val random = SecureRandom()
    private val headerSize = magic.size + SALT + IV

    fun read(input: InputStream): ByteArray {
        val bytes = ByteArray(headerSize + PAYLOAD + TAG + 1)
        var size = 0
        while (size < bytes.size) {
            val n = input.read(bytes, size, bytes.size - size)
            if (n < 0) return bytes.copyOf(size)
            if (n == 0) throw BackupUnreadable()
            size += n
        }
        throw BackupUnreadable()
    }

    private fun cipher(mode: Int, password: CharArray, header: ByteArray, context: String): Cipher {
        require(password.size in 8..128)
        val salt = header.copyOfRange(magic.size, magic.size + SALT)
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        try {
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, header, header.size - IV, IV))
                updateAAD(header)
                updateAAD(context.encodeToByteArray())
            }
        } finally {
            key.fill(0)
        }
    }

    fun seal(payload: String, password: CharArray, context: String): ByteArray {
        val raw = payload.encodeToByteArray()
        require(raw.size in 1..PAYLOAD)
        val header = magic + ByteArray(SALT + IV).also(random::nextBytes)
        return try {
            header + cipher(Cipher.ENCRYPT_MODE, password, header, context).doFinal(raw)
        } finally {
            raw.fill(0)
        }
    }

    fun open(bytes: ByteArray, password: CharArray, context: String): String {
        if (bytes.size !in (headerSize + TAG + 1)..(headerSize + TAG + PAYLOAD) ||
            !bytes.copyOf(magic.size).contentEquals(magic)) throw BackupUnreadable()
        val plain = try {
            cipher(Cipher.DECRYPT_MODE, password, bytes.copyOf(headerSize), context)
                .doFinal(bytes, headerSize, bytes.size - headerSize)
        } catch (_: GeneralSecurityException) {
            throw BackupUnreadable()
        }
        return try { plain.pluginUtf8() } finally { plain.fill(0) }
    }
}

internal class RestorePreview(
    private val snapshot: ServiceSnapshot,
    val added: Int,
    val skipped: Int,
) {
    suspend fun confirm(shelf: ExtensionShelf) = withContext(Dispatchers.IO) {
        check(added > 0)
        val job = currentCoroutineContext()
        shelf.commit(snapshot) { job.isActive }
    }
}

/** Only the host can enter this path. No service graph, network, actions or events. */
internal class PluginBackup(
    private val shelf: ExtensionShelf,
    private val engine: ServiceInterpreter,
    private val entry: Entry,
    private val revision: Long,
    private val bundledDigest: String?,
) {
    private fun binding(snapshot: ServiceSnapshot, student: String): String {
        val account = snapshot.account
        val partition = when {
            account == null -> "guest"
            account.isCampusProfile() -> "sdju/$student"
            else -> "demo/$account"
        }
        // Only a verified built-in or the same publisher can migrate across versions.
        val identity = when {
            entry.digest == bundledDigest -> "bundled"
            entry.signer != null -> "publisher/${entry.signer}"
            else -> "archive/${entry.digest}"
        }
        return "${entry.spec.id}/$identity/$partition"
    }

    suspend fun export(student: String, password: CharArray): ByteArray = withContext(Dispatchers.IO) {
        val snapshot = shelf.backupSession(entry, revision, student)
        val payload = exchange(snapshot, "")
        val result = BackupEnvelope.seal(payload, password, binding(snapshot, student))
        currentCoroutineContext().ensureActive()
        check(shelf.isCurrent(snapshot))
        result
    }

    suspend fun preview(student: String, password: CharArray, bytes: ByteArray): RestorePreview =
        withContext(Dispatchers.IO) {
            val snapshot = shelf.backupSession(entry, revision, student)
            val payload = BackupEnvelope.open(bytes, password, binding(snapshot, student))
            currentCoroutineContext().ensureActive()
            val report = PluginJson(exchange(snapshot, payload)).parse()
            report.only("total", "added", "skipped")
            val added = report.int("added")
            val skipped = report.int("skipped")
            require(added in 0..11_000 && skipped in 0..11_000 && report.int("total") == added + skipped)
            RestorePreview(snapshot, added, skipped)
        }

    private suspend fun exchange(snapshot: ServiceSnapshot, payload: String): String {
        val address = storageAddress(entry.digest, snapshot.account)
        val input = shelf.serviceInput(snapshot, entry, BACKUP_CAPABILITY, payload, backup = true)
        var rejected = false
        val output = engine.invoke(input, 0) { raw ->
            currentCoroutineContext().ensureActive()
            check(shelf.isCurrent(snapshot))
            try {
                require(!rejected && raw.size in 1..MESSAGE_LIMIT)
                val message = PluginJson(raw.pluginUtf8(), maxStringLength = 2048).parse()
                val key = message.string("key")
                val op = message.string("op")
                if (op == "set") message.only("op", "key", "value") else message.only("op", "key")
                val value = when {
                    op == "get" -> snapshot.tx.get(address, key)
                    payload.isNotEmpty() && op == "set" -> {
                        snapshot.tx.set(address, key, message.string("value"))
                        null
                    }
                    payload.isNotEmpty() && op == "remove" -> {
                        snapshot.tx.remove(address, key)
                        null
                    }
                    else -> throw IllegalArgumentException()
                }
                """{"ok":true,"value":${value?.let(::quoteJson) ?: "null"}}""".encodeToByteArray()
            } catch (_: IllegalArgumentException) {
                rejected = true
                """{"ok":false,"error":"rejected"}""".encodeToByteArray()
            }
        }
        currentCoroutineContext().ensureActive()
        check(shelf.isCurrent(snapshot))
        if (rejected || output !is ComputeResult.Text) throw BackupRejected()
        return output.value
    }
}
