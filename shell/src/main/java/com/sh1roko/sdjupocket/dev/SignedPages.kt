package com.sh1roko.sdjupocket.dev

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.EOFException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

internal const val MAX_PACKAGE_BYTES = 256 * 1024

internal fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256").digest(this).toHexString()

internal class InvalidPageSignature : IllegalArgumentException("页面插件签名无效，请从原发布者重新获取安装包")

/** Authenticates the package, not the real-world identity or privileges of its author. */
internal object SignedPages {
    private val magic = "SDPAGES1".encodeToByteArray()
    // DER SubjectPublicKeyInfo for an uncompressed EC point on prime256v1.
    private val prefix = "3059301306072a8648ce3d020106082a8648ce3d03010703420004".hexToByteArray()
    private const val KEY_END = 8 + 91

    fun matches(bytes: ByteArray) = bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] }

    fun verify(bytes: ByteArray): String {
        try {
            require(bytes.size > KEY_END + 2)
            val der = bytes.copyOfRange(magic.size, KEY_END)
            require(prefix.indices.all { der[it] == prefix[it] })
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
            val offset = payloadOffset(bytes)
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(key)
            verifier.update(bytes, 0, KEY_END)
            verifier.update(bytes, offset, bytes.size - offset)
            require(verifier.verify(bytes, KEY_END + 2, offset - KEY_END - 2))
            return der.sha256()
        } catch (_: GeneralSecurityException) {
            throw InvalidPageSignature()
        } catch (_: IllegalArgumentException) {
            throw InvalidPageSignature()
        }
    }

    private fun payloadOffset(bytes: ByteArray): Int {
        val length = ((bytes[KEY_END].toInt() and 255) shl 8) or (bytes[KEY_END + 1].toInt() and 255)
        val offset = KEY_END + 2 + length
        require(length in 8..72 && offset < bytes.size)
        return offset
    }

    fun archive(bytes: ByteArray) = bytes.copyOfRange(payloadOffset(bytes), bytes.size)
}

private fun versionOrder(version: String): Long =
    version.split('.').fold(0L) { total, part -> total * 10_000 + part.toLong() }

internal fun Entry.updateBlocker(candidate: Entry): String? = when {
    spec.id != candidate.spec.id -> "插件标识不一致"
    signer == null -> "已安装版本没有发布者签名，无法核对更新来源"
    candidate.signer == null -> "更新包没有发布者签名，已保留原版本"
    signer != candidate.signer -> "发布者密钥与已安装版本不同，已阻止替换"
    !isPage || !candidate.isPage -> "此类型的插件暂不支持更新"
    versionOrder(candidate.spec.version) <= versionOrder(spec.version) -> "只能导入更高版本。若已保留上一版，可在插件详情中回退。"
    else -> null
}

/**
 * Private disk format, never accepted by the document picker. Both signed packages live in one
 * atomically replaced file, so a crash cannot expose half an update or two installed versions.
 */
internal class PageSlot(val current: Preview, val previous: Preview? = null) {
    fun publish(root: File, destination: File, beforePublish: () -> Unit) {
        val pending = File(root, "page.pending")
        try {
            pending.outputStream().use { stream ->
                val out = DataOutputStream(stream.buffered())
                out.writeInt(FORMAT)
                current.writeTo(out)
                previous?.writeTo(out) ?: out.writeInt(0)
                out.flush()
                stream.fd.sync()
            }
            val staged = read(pending)
            require(staged.current.entry == current.entry && staged.previous?.entry == previous?.entry)
            beforePublish()
            Files.move(pending.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    companion object {
        private const val FORMAT = 0x53445031

        private fun DataInputStream.packageBytes(length: Int): ByteArray {
            require(length in 1..MAX_PACKAGE_BYTES)
            return ByteArray(length).also { readFully(it) }
        }

        fun read(file: File, active: Entry? = null, backup: Entry? = null): PageSlot {
            require(file.length() in 12L..(2L * MAX_PACKAGE_BYTES + 12))
            DataInputStream(file.inputStream().buffered()).use { input ->
                require(input.readInt() == FORMAT)
                val current = Preview.parse(input.packageBytes(input.readInt()), active)
                require(current.entry.signer != null)
                // A damaged rollback copy must not prevent a valid active version from opening.
                val previous = try {
                    val size = input.readInt()
                    if (size == 0) null else {
                        val old = Preview.parse(input.packageBytes(size), backup)
                        require(input.read() == -1 && old.entry.updateBlocker(current.entry) == null)
                        old
                    }
                } catch (_: EOFException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
                return PageSlot(current, previous)
            }
        }
    }
}
