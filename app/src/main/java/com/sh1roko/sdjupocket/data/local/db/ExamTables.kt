package com.sh1roko.sdjupocket.data.local.db

import com.sh1roko.sdjupocket.platform.runtime.validTableField
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime

/** Stable across a room or seat correction. The official row always wins across sources. */
internal class ExamKey(name: String, date: LocalDate, start: LocalTime) {
    private val title = name.trim().replace(spaces, " ").lowercase()
    private val at = date.atTime(start)

    override fun equals(other: Any?) = other is ExamKey && title == other.title && at == other.at
    override fun hashCode() = 31 * title.hashCode() + at.hashCode()

    private companion object {
        val spaces = Regex("[\\s\\u3000]+")
    }
}

internal data class FileExam(
    val name: String,
    val date: LocalDate,
    val start: LocalTime,
    val end: LocalTime,
    val place: String = "",
    val type: String = "",
    val seat: String = "",
) {
    init {
        require(name.isNotBlank()) { "请填写考试名称" }
        require(date.year in 1..9999) { "考试日期超出范围" }
        require(start < end && start.second == 0 && end.second == 0 && start.nano == 0 && end.nano == 0) {
            "结束时间须晚于开始时间，精确到分钟且不跨日"
        }
        for (field in listOf(name, place, type, seat)) {
            require(field.validTableField()) {
                "考试字段过长或含控制字符"
            }
        }
    }

    val key = ExamKey(name, date, start)
    val time get() = "$date $start–$end"
    override fun toString() = "FileExam(…)"
}

internal class ExamBatch(val enabled: Boolean, val entries: List<FileExam>)

/** Only normalized rows travel in a backup. A picker URI, header or unmapped column never does. */
internal class ExamTables private constructor(val batches: List<ExamBatch>) {
    val count = batches.sumOf { it.entries.size }
    private val keys = batches.flatMap { it.entries }.mapTo(hashSetOf()) { it.key }

    init {
        require(batches.size <= 32) { "最多保留 32 份考试表格，请先移除旧表格" }
        require(count <= 1024) { "本地考试最多保留 1024 场，请先移除旧表格" }
        require(keys.size == count && batches.all { it.entries.isNotEmpty() }) { "考试表格存在重复或空批次" }
    }

    fun append(rows: List<FileExam>): ExamTables {
        val fresh = rows.distinct().filterNot { it.key in keys }
        require(fresh.isNotEmpty()) { "这些考试已在本地表格中，原记录未修改" }
        require(fresh.distinctBy { it.key }.size == fresh.size) { "同名同时的考试内容不一致，请核对后再导入" }
        return ExamTables(batches + ExamBatch(true, fresh))
    }

    fun toggle(index: Int, enabled: Boolean) = ExamTables(batches.toMutableList().apply {
        this[index] = ExamBatch(enabled, this[index].entries)
    })

    fun remove(index: Int) = ExamTables(batches.toMutableList().apply { removeAt(index) })

    /** Neither duplicate restoration nor a stale archive can reactivate locally paused rows. */
    fun merge(incoming: ExamTables): ExamTables {
        val additions = incoming.batches.mapNotNull { batch ->
            val fresh = batch.entries.filterNot { it.key in keys }
            if (fresh.isEmpty()) null else ExamBatch(batch.enabled, fresh)
        }
        return if (additions.isEmpty()) this else ExamTables(batches + additions)
    }

    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { stream ->
            stream.writeByte(1)
            stream.writeByte(batches.size)
            for (batch in batches) {
                stream.writeBoolean(batch.enabled)
                stream.writeShort(batch.entries.size)
                for (row in batch.entries) {
                    stream.writeUTF(row.name)
                    stream.writeInt(row.date.toEpochDay().toInt())
                    stream.writeShort(row.start.toSecondOfDay() / 60)
                    stream.writeShort(row.end.toSecondOfDay() / 60)
                    stream.writeUTF(row.place)
                    stream.writeUTF(row.type)
                    stream.writeUTF(row.seat)
                }
            }
        }
        require(out.size() <= MAX_BYTES) { "本地考试表格总大小超过 1 MB，请先精简内容" }
        return out.toByteArray()
    }

    companion object {
        val EMPTY = ExamTables(emptyList())
        const val MAX_BYTES = 1024 * 1024

        fun decode(bytes: ByteArray): ExamTables {
            require(bytes.size in 2..MAX_BYTES)
            try {
                return DataInputStream(bytes.inputStream()).use { input ->
                    require(input.readUnsignedByte() == 1)
                    val count = input.readUnsignedByte().also { require(it <= 32) }
                    var remaining = 1024
                    fun time(): LocalTime {
                        val minute = input.readUnsignedShort().also { require(it < 1440) }
                        return LocalTime.ofSecondOfDay(minute * 60L)
                    }
                    val tables = ExamTables(List(count) {
                        val enabled = input.readUnsignedByte().also { require(it <= 1) } == 1
                        val size = input.readUnsignedShort().also { require(it in 1..remaining) }
                        remaining -= size
                        ExamBatch(enabled, List(size) {
                            FileExam(
                                input.readUTF(), LocalDate.ofEpochDay(input.readInt().toLong()), time(), time(),
                                input.readUTF(), input.readUTF(), input.readUTF(),
                            )
                        })
                    })
                    require(input.available() == 0)
                    tables
                }
            } catch (e: IOException) {
                throw IllegalArgumentException("本地考试表格不完整", e)
            }
        }
    }
}
