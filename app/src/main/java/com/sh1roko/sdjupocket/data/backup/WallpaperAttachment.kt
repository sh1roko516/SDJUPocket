package com.sh1roko.sdjupocket.data.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class WallpaperFiles(val crop: File, val original: File?, val seed: Int?)

/**
 * Each export gets a fresh attachment key inside the authenticated account payload.
 * File number + chunk index identify each GCM nonce under that key. The authenticated
 * lengths determine exactly how many blocks must follow, even if restoration is skipped.
 */
internal class WallpaperAttachment private constructor(
    private val key: ByteArray,
    private val lengths: List<Int>,
    private val seed: Int?,
) : AutoCloseable {
    init {
        require(lengths[0] in 1..68 * MIB && lengths[1] in 0..64 * MIB)
    }

    override fun close() = key.fill(0)

    fun header(stream: DataOutputStream) = with(stream) {
        write(key)
        lengths.forEach(::writeInt)
        writeBoolean(seed != null)
        seed?.let(::writeInt)
    }

    private fun cipher(mode: Int, file: Int, index: Int): Cipher {
        val nonce = ByteBuffer.allocate(12).putInt(file).putLong(index.toLong()).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
        }
    }

    fun write(files: WallpaperFiles, output: OutputStream, checkActive: () -> Unit) {
        val buffer = ByteArray(MIB)
        try {
            listOfNotNull(files.crop, files.original).forEachIndexed { type, file ->
                DataInputStream(file.inputStream()).use { input ->
                    for (start in 0 until lengths[type] step MIB) {
                        checkActive()
                        val count = minOf(MIB, lengths[type] - start)
                        input.readFully(buffer, 0, count)
                        output.write(cipher(Cipher.ENCRYPT_MODE, type, start / MIB).doFinal(buffer, 0, count))
                    }
                    if (input.read() != -1) throw BackupFailure("壁纸文件已改变，请重新导出")
                }
            }
        } finally {
            buffer.fill(0)
        }
    }

    fun read(input: DataInputStream, directory: File?, checkActive: () -> Unit): WallpaperFiles? {
        val buffer = ByteArray(MIB + TAG)
        val crop = directory?.resolve("crop")
        val original = if (lengths[1] == 0) null else directory?.resolve("original")
        listOf(crop, original).forEachIndexed { type, file ->
            file?.outputStream().use { output ->
                for (start in 0 until lengths[type] step MIB) {
                    checkActive()
                    val count = minOf(MIB, lengths[type] - start) + TAG
                    input.readFully(buffer, 0, count)
                    val bytes = cipher(Cipher.DECRYPT_MODE, type, start / MIB).doFinal(buffer, 0, count)
                    try {
                        output?.write(bytes)
                    } finally {
                        bytes.fill(0)
                    }
                }
            }
        }
        if (input.read() != -1) throw BackupFailure("壁纸备份包含多余数据")
        return crop?.let { WallpaperFiles(it, original, seed) }
    }

    companion object {
        private const val MIB = 1024 * 1024
        private const val TAG = 16

        fun create(files: WallpaperFiles): WallpaperAttachment {
            val crop = files.crop.length()
            val source = files.original?.length() ?: 0L
            if (crop !in 1L..68L * MIB || (files.original != null && source !in 1L..64L * MIB)) {
                throw BackupFailure("壁纸文件大小异常，请重新选择壁纸或取消导出图片")
            }
            return WallpaperAttachment(
                ByteArray(32).also(SecureRandom()::nextBytes), listOf(crop.toInt(), source.toInt()), files.seed,
            )
        }

        fun parse(stream: DataInputStream) = with(stream) {
            WallpaperAttachment(
                ByteArray(32).also { readFully(it) }, listOf(readInt(), readInt()), if (readBoolean()) readInt() else null,
            )
        }
    }
}
