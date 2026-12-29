package com.sh1roko.sdjupocket.extensions.catalog

import com.sh1roko.sdjupocket.extensions.BundledOfficial
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.pluginUtf8
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

internal object CatalogVerifier {
    const val MAX_INDEX_BYTES = 256 * 1024

    /** The caller owns the stream. Never buffer an unbounded SAF document. */
    fun read(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val remaining = MAX_INDEX_BYTES - out.size()
            val count = input.read(buffer, 0, minOf(remaining + 1, buffer.size))
            if (count == -1) return out.toByteArray()
            require(count in 1..remaining) { "目录读取失败或超过 256 KiB" }
            out.write(buffer, 0, count)
        }
    }

    /** Signed by default. Only a community import can opt in to a plain JSON index. */
    fun verify(
        bytes: ByteArray,
        previous: CatalogSnapshot? = null,
        nowMillis: Long = System.currentTimeMillis(),
        allowUnsigned: Boolean = false,
    ): CatalogSnapshot = decode(bytes, allowUnsigned).also {
        require(it.isFresh(nowMillis)) { "目录尚未生效或已经过期，请检查系统时间或选择最新目录" }
        if (previous != null) it.requireSuccessorOf(previous)
    }

    /** Only for the previously committed local record, never for importing a new index. */
    fun restore(
        bytes: ByteArray, fingerprint: String, sequence: Int, allowUnsigned: Boolean = false,
    ): CatalogSnapshot = decode(bytes, allowUnsigned).also {
        require(it.fingerprint == fingerprint && it.sequence == sequence) { "已保存的目录身份或序号不符" }
    }

    fun verifyPackage(
        snapshot: CatalogSnapshot,
        entry: CatalogEntry,
        bytes: ByteArray,
        nowMillis: Long = System.currentTimeMillis(),
    ): PluginPackage {
        require(snapshot.isFresh(nowMillis)) { "请先导入有效期内的新目录" }
        return verifyContents(snapshot, entry, bytes)
    }

    /** Only the immutable, APK-pinned pair can be used for offline recovery beyond feed expiry. */
    fun verifyEmbeddedPackage(snapshot: CatalogSnapshot, entry: CatalogEntry, bytes: ByteArray): PluginPackage {
        require(BundledOfficial.isEmbeddedIndex(snapshot) && entry.sha256 == BundledOfficial.SHA256)
        return verifyContents(snapshot, entry, bytes)
    }

    private fun verifyContents(snapshot: CatalogSnapshot, entry: CatalogEntry, bytes: ByteArray): PluginPackage {
        require(entry in snapshot.entries && entry.installable && !snapshot.blocks(entry.id, entry.version)) {
            "条目已变化、已下架、被撤回或不兼容"
        }
        require(bytes.size == entry.size && bytes.size <= PluginCodec.MAX_ARCHIVE_BYTES) { "插件包大小与目录不符" }
        val archive = bytes.copyOf()
        require(digest(archive) == entry.sha256) { "插件包摘要与目录不符" }
        snapshot.key?.let { checkSignature(it, "plugin", archive, entry.signature) }
        val pkg = PluginCodec.parse(archive)
        require(pkg.id == entry.id && pkg.version == entry.version && pkg.name == entry.name &&
            pkg.source == snapshot.source && pkg.permissions == entry.permissions) { "扩展清单与目录不符" }
        require(pkg.apiMin == entry.apiMin && pkg.apiMax == entry.apiMax) { "插件宿主 API 区间与目录不符" }
        return pkg
    }

    private fun decode(bytes: ByteArray, allowUnsigned: Boolean): CatalogSnapshot {
        require(bytes.size in 1..MAX_INDEX_BYTES) { "目录为空或超过 256 KiB" }
        val envelope = PluginJson(bytes.pluginUtf8()).parse()
        val contentHash = digest(bytes)
        // Never retry a broken signed envelope as an unsigned index. The two formats are disjoint.
        if (allowUnsigned && "schema" in envelope) {
            return CatalogMetadata.parse(envelope, null, "unsigned-$contentHash", null, contentHash)
        }
        envelope.only("payload", "signature", "rotation")
        // Chunking preserves the existing strict parser's 512-character limit on every string.
        val chunks = envelope.list("payload")
        val encoded = chunks.mapIndexed { i, chunk ->
            require(chunk is String && chunk.isNotEmpty() && (i == chunks.lastIndex || chunk.length == 512)) {
                "目录签名正文分段无效"
            }
            chunk
        }.joinToString("")
        val payload = base64(encoded)
        val body = PluginJson(payload.pluginUtf8()).parse()
        val key = publicKey(body.string("publicKey"))
        checkSignature(key, "catalog", payload, envelope.string("signature"))
        require(("previousKey" in body) == ("rotation" in envelope)) { "密钥轮换信息不完整" }
        val previous = if ("previousKey" in body) {
            val old = publicKey(body.string("previousKey"))
            checkSignature(old, "catalog rotation", payload, envelope.string("rotation"))
            digest(old.encoded)
        } else null
        return CatalogMetadata.parse(body, key, digest(key.encoded), previous, contentHash)
    }

    private fun publicKey(value: String): PublicKey = jca {
        val encoded = base64(value)
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded)) as ECPublicKey
        val p256 = AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec("secp256r1"))
        }.getParameterSpec(ECParameterSpec::class.java)
        require(key.encoded.contentEquals(encoded) && key.params.curve == p256.curve &&
            key.params.generator == p256.generator && key.params.order == p256.order &&
            key.params.cofactor == p256.cofactor) { "目录签名必须使用 P-256 公钥" }
        key
    }

    private fun checkSignature(key: PublicKey, kind: String, data: ByteArray, encoded: String) = jca {
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(key)
        verifier.update("SDJUPocket $kind v1\n".toByteArray())
        verifier.update(data)
        require(verifier.verify(base64(encoded))) { "目录或插件签名验证失败" }
    }

    private inline fun <T> jca(block: () -> T): T = try {
        block()
    } catch (_: GeneralSecurityException) {
        throw IllegalArgumentException("签名无效或当前设备不支持目录验签")
    }

    internal fun base64(text: String): ByteArray {
        val bytes = try {
            Base64.getDecoder().decode(text)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("目录 Base64 编码无效")
        }
        require(bytes.isNotEmpty() && Base64.getEncoder().encodeToString(bytes) == text) { "目录 Base64 编码无效" }
        return bytes
    }

    internal fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
}
