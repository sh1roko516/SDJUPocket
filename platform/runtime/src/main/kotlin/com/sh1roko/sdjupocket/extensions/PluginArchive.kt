package com.sh1roko.sdjupocket.extensions

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import java.util.zip.ZipEntry

/**
 * Small, single-disk ZIP32 profile. No archive paths are ever resolved on the filesystem.
 * ZipInputStream alone cannot check Unix file types or verify that the directory agrees
 * with the local headers. Validate both, including exact record boundaries, before use.
 */
class PluginArchive(private val bytes: ByteArray) {
    private val zip = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    private data class Entry(
        val path: String,
        val offset: Int,
        val flags: Int,
        val method: Int,
        val crc: Int,
        val compressed: Int,
        val size: Int,
    )

    fun files(extension: Boolean = false): Map<String, String> {
        require(bytes.size in END_SIZE..MAX_ARCHIVE_BYTES) { "插件包大小不符合要求" }
        val end = bytes.size - END_SIZE
        checkZip(zip.getInt(end) == 0x06054b50 && zip.getInt(end + 4) == 0 && short(end + 20) == 0)
        val count = short(end + 10)
        require(count in 1..256 && short(end + 8) == count) { "插件包条目数不符合要求" }
        require(!extension || count == 2) { "扩展包仅可包含 manifest.json 和 main.js" }
        val directory = length(end + 16)
        checkZip(directory <= end && length(end + 12) == end - directory)

        var position = directory
        var total = 0
        val names = mutableSetOf<String>()
        val entries = List(count) {
            checkZip(position <= end - CENTRAL_SIZE && zip.getInt(position) == 0x02014b50)
            val flags = short(position + 8)
            val method = short(position + 10)
            val compressed = length(position + 20)
            val size = length(position + 24)
            val pathSize = short(position + 28)
            val extraSize = short(position + 30)
            val attributes = zip.getInt(position + 38)
            val pathStart = position + CENTRAL_SIZE
            val next = pathStart + pathSize + extraSize
            checkZip(next <= end && pathSize in 1..80 && zip.getInt(position + 32) == 0)
            val path = bytes.decodeToString(pathStart, pathStart + pathSize)
            val limit = when {
                path == "manifest.json" -> 64 * 1024
                extension && path == "main.js" -> 128 * 1024
                extension -> throw IllegalArgumentException("扩展包仅可包含 manifest.json 和 main.js")
                path == "views/" || path == "resources/" -> 0
                viewPath.matches(path) -> 128 * 1024
                resourcePath.matches(path) -> 2048
                else -> throw IllegalArgumentException("插件包包含不允许的路径或文件类型")
            }
            require(names.add(path)) { "插件包包含重复文件" }
            val fileType = attributes ushr 28
            val directoryEntry = path.endsWith('/')
            require(fileType == 0 || fileType == (if (directoryEntry) 4 else 8)) {
                "插件包禁止符号链接和特殊文件"
            }
            // DOS volume labels, reparse points and directories disguised as files.
            checkZip(attributes and 0x408 == 0 && (directoryEntry || attributes and 0x10 == 0))
            checkExtra(pathStart + pathSize, next)
            when (method) {
                ZipEntry.STORED -> checkZip(flags and 0x0800.inv() == 0 && compressed == size)
                ZipEntry.DEFLATED -> checkZip(flags and 0x080e.inv() == 0)
                else -> throw IllegalArgumentException("插件包压缩方式不支持")
            }
            require(size <= limit && size <= MAX_INFLATED - total) { "插件内容超出解压上限" }
            total += size
            val entry = Entry(path, length(position + 42), flags, method, zip.getInt(position + 16), compressed, size)
            position = next
            entry
        }
        checkZip(position == end)

        val files = mutableMapOf<String, String>()
        position = 0
        for (entry in entries.sortedBy { it.offset }) {
            checkZip(entry.offset == position)
            val start = localData(entry, directory)
            position = start + entry.compressed
            if (entry.flags and DESCRIPTOR != 0) {
                checkZip(position <= directory - 16 && zip.getInt(position) == 0x08074b50)
                verifySizes(position + 4, entry)
                position += 16
            }
            val content = decode(start, entry)
            if (!entry.path.endsWith('/')) files[entry.path] = content.pluginUtf8()
        }
        checkZip(position == directory)
        return files
    }

    private fun localData(entry: Entry, end: Int): Int {
        val start = entry.offset
        checkZip(start <= end - LOCAL_SIZE && zip.getInt(start) == 0x04034b50)
        checkZip(short(start + 6) == entry.flags && short(start + 8) == entry.method)
        val name = start + LOCAL_SIZE
        val extra = name + short(start + 26)
        val data = extra + short(start + 28)
        checkZip(data <= end && entry.compressed <= end - data)
        checkZip(extra - name == entry.path.length && bytes.decodeToString(name, extra) == entry.path)
        checkExtra(extra, data)
        if (entry.flags and DESCRIPTOR == 0) {
            verifySizes(start + 14, entry)
        } else {
            checkZip(zip.getInt(start + 14) == 0 && zip.getLong(start + 18) == 0L)
        }
        return data
    }

    private fun verifySizes(offset: Int, entry: Entry) {
        checkZip(zip.getInt(offset) == entry.crc)
        checkZip(length(offset + 4) == entry.compressed && length(offset + 8) == entry.size)
    }

    private fun checkExtra(start: Int, end: Int) {
        var cursor = start
        while (cursor < end) {
            checkZip(cursor <= end - 4)
            // Allow common timestamps and UID/GID metadata. Reject alternate names and link metadata.
            when (short(cursor)) {
                0x5455, 0x000a, 0x7875 -> Unit
                else -> throw IllegalArgumentException("插件包包含不支持的 ZIP 扩展字段")
            }
            cursor += 4 + short(cursor + 2)
            checkZip(cursor <= end)
        }
    }

    private fun decode(start: Int, entry: Entry): ByteArray {
        val output = if (entry.method == ZipEntry.STORED) {
            bytes.copyOfRange(start, start + entry.size)
        } else {
            val inflater = Inflater(true)
            try {
                inflater.setInput(bytes, start, entry.compressed)
                // One sentinel byte detects forged sizes without inflating the remaining stream.
                val data = ByteArray(entry.size + 1)
                var written = 0
                while (!inflater.finished()) {
                    val count = inflater.inflate(data, written, data.size - written)
                    checkZip(count > 0 || inflater.finished())
                    written += count
                    checkZip(written <= entry.size)
                }
                checkZip(written == entry.size && inflater.remaining == 0)
                data.copyOf(written)
            } catch (_: DataFormatException) {
                throw IllegalArgumentException("插件压缩数据已损坏")
            } finally {
                inflater.end()
            }
        }
        checkZip(CRC32().apply { update(output) }.value.toInt() == entry.crc)
        return output
    }

    private fun short(offset: Int) = zip.getShort(offset).toInt() and 0xffff
    private fun length(offset: Int) = zip.getInt(offset).also { checkZip(it >= 0) }
    private fun checkZip(valid: Boolean) = require(valid) { "插件包已损坏或 ZIP 格式不支持" }

    companion object {
        const val MAX_ARCHIVE_BYTES = 4 * 1024 * 1024
        private const val END_SIZE = 22
        private const val CENTRAL_SIZE = 46
        private const val LOCAL_SIZE = 30
        private const val DESCRIPTOR = 8
        private const val MAX_INFLATED = 8 * 1024 * 1024

        val viewPath = Regex("""views/[a-z][a-z0-9_-]{0,47}\.json""")
        val resourcePath = Regex("""resources/[a-z][a-z0-9_-]{0,47}\.txt""")
    }
}
