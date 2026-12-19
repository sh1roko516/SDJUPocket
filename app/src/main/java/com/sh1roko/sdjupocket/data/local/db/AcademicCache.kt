package com.sh1roko.sdjupocket.data.local.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.sh1roko.sdjupocket.data.remote.jwgl.Credits
import com.sh1roko.sdjupocket.data.remote.jwgl.Exam
import com.sh1roko.sdjupocket.data.remote.jwgl.ExamGroup
import com.sh1roko.sdjupocket.data.remote.jwgl.Fields
import com.sh1roko.sdjupocket.data.remote.jwgl.Grade
import com.sh1roko.sdjupocket.data.remote.jwgl.GradeTerm
import com.sh1roko.sdjupocket.data.remote.jwgl.PlanCourse
import com.sh1roko.sdjupocket.data.remote.jwgl.PlanModule
import com.sh1roko.sdjupocket.data.remote.jwgl.TrainingPlan
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

internal class AcademicRow(val key: String, val fetchedAt: Long, val payload: ByteArray) {
    fun validate() {
        require(fetchedAt > 0 && payload.size in 1..MAX_BYTES)
        when (key) {
            "exams" -> read { exams() }
            "plan" -> read { plan() }
            "grades" -> read { semesters() }
            else -> {
                require(key.matches(Regex("grade:[0-9]{1,20}")))
                read { grades() }
            }
        }
    }

    fun <T> read(block: DataInputStream.() -> T): T = DataInputStream(payload.inputStream()).use {
        require(it.readUnsignedByte() == 1)
        val result = it.block()
        require(it.available() == 0)
        result
    }

    companion object {
        const val MAX_BYTES = 1024 * 1024
        const val MAX_ROWS = 131 // exams + plan + ordered semester index + up to 128 terms
    }
}

// Persist only display models. No portal HTML, session data or internal student identifiers.
private fun row(key: String, time: Long, write: DataOutputStream.() -> Unit): AcademicRow {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use {
        it.writeByte(1)
        write(it)
    }
    require(bytes.size() <= AcademicRow.MAX_BYTES)
    return AcademicRow(key, time, bytes.toByteArray())
}

private fun <T> DataOutputStream.list(items: Collection<T>, block: DataOutputStream.(T) -> Unit) {
    require(items.size <= 10_000)
    writeInt(items.size)
    items.forEach { block(it) }
}

private fun <T> DataInputStream.list(limit: Int = 10_000, block: DataInputStream.() -> T): List<T> {
    val count = readInt()
    require(count in 0..minOf(limit, available()))
    return List(count) { block() }
}

private fun DataOutputStream.fields(values: Fields) = list(values.entries) { (k, v) ->
    writeUTF(k)
    writeUTF(v)
}

private fun DataInputStream.fields() = list { readUTF() to readUTF() }.toMap()

private fun DataInputStream.exams() = list {
    ExamGroup(
        readBoolean(), list { Exam(readUTF(), readUTF(), readUTF(), readUTF(), fields()) },
        list { readUTF() },
    )
}

private fun DataInputStream.semesters() = list(128) {
    val id = readUTF()
    require(id.matches(Regex("[0-9]{1,20}")))
    id to readUTF()
}.also { require(it.distinctBy { term -> term.first }.size == it.size) }

private fun DataInputStream.grades() = list {
    val title = readUTF()
    val score = readUTF()
    val passed = when (readByte().toInt()) {
        -1 -> null
        0 -> false
        1 -> true
        else -> error("Invalid grade status")
    }
    Grade(title, score, passed, readUTF(), readUTF(), fields())
}

private fun DataOutputStream.credits(c: Credits) {
    writeUTF(c.required)
    writeUTF(c.passed)
    writeUTF(c.failed)
    writeUTF(c.taking)
    fields(c.details)
}

private fun DataInputStream.credits() = Credits(readUTF(), readUTF(), readUTF(), readUTF(), fields())

private fun DataOutputStream.modules(nodes: List<PlanModule>, depth: Int = 0) {
    require(depth <= 24)
    list(nodes) { m ->
        writeUTF(m.title)
        writeUTF(m.status)
        credits(m.credits)
        list(m.courses) { c ->
            writeUTF(c.title)
            writeUTF(c.code)
            writeUTF(c.status)
            writeUTF(c.credits)
            writeUTF(c.kind)
            writeUTF(c.terms)
            fields(c.details)
        }
        modules(m.children, depth + 1)
    }
}

private fun DataInputStream.modules(depth: Int = 0): List<PlanModule> {
    require(depth <= 24)
    return list {
        PlanModule(
            readUTF(), readUTF(), credits(),
            list { PlanCourse(readUTF(), readUTF(), readUTF(), readUTF(), readUTF(), readUTF(), fields()) },
            modules(depth + 1),
        )
    }
}

private fun DataInputStream.plan() = TrainingPlan(readUTF(), credits(), modules())

internal class CachedAcademic<T>(val data: T, val fetchedAt: Long)

internal class AcademicSection<T>(
    val key: String,
    val encode: (T, Long) -> List<AcademicRow>,
    val decode: (AcademicRow, Map<String, AcademicRow>) -> T,
) {
    fun restore(rows: List<AcademicRow>): CachedAcademic<T>? {
        val byKey = rows.associateBy { it.key }
        val index = byKey[key] ?: return null
        return CachedAcademic(decode(index, byKey), index.fetchedAt)
    }

    companion object {
        val Exams = AcademicSection<List<ExamGroup>>("exams", { groups, now ->
            listOf(row("exams", now) {
                list(groups) { group ->
                    writeBoolean(group.finished)
                    list(group.entries) {
                        writeUTF(it.title)
                        writeUTF(it.type)
                        writeUTF(it.time)
                        writeUTF(it.place)
                        fields(it.fields)
                    }
                    list(group.notes) { writeUTF(it) }
                }
            })
        }, { index, _ -> index.read { exams() } })

        val Plan = AcademicSection<TrainingPlan>("plan", { plan, now ->
            listOf(row("plan", now) {
                writeUTF(plan.title)
                credits(plan.totals)
                modules(plan.modules)
            })
        }, { index, _ -> index.read { plan() } })

        // Keep the official order, even for an empty sheet. A failed term never advances its timestamp.
        val Grades = AcademicSection<List<GradeTerm>>("grades", { terms, now ->
            require(terms.size <= 128)
            buildList {
                add(row("grades", now) {
                    list(terms) {
                        writeUTF(it.semester)
                        writeUTF(it.name)
                    }
                })
                for (term in terms) {
                    if (term.problem != null) continue
                    add(row("grade:" + term.semester, now) {
                        list(term.entries) {
                            writeUTF(it.title)
                            writeUTF(it.score)
                            writeByte(when (it.passed) {
                                null -> -1
                                false -> 0
                                true -> 1
                            })
                            writeUTF(it.credits)
                            writeUTF(it.points)
                            fields(it.fields)
                        }
                    })
                }
            }
        }, { index, rows ->
            index.read { semesters() }.map { (id, label) ->
                val term = rows["grade:$id"]
                val problem = when {
                    term == null -> "该学期暂无本地记录，请刷新重试"
                    term.fetchedAt < index.fetchedAt -> "本学期上次刷新失败，显示此前保存的成绩"
                    else -> null
                }
                GradeTerm(label, term?.read { grades() }.orEmpty(), id, problem)
            }
        })
    }
}

internal fun AppDatabase.academicRows(id: Long, section: String? = null): List<AcademicRow> = synchronized(this) {
    val filter = when (section) {
        null -> ""
        "grades" -> " AND (kind = 'grades' OR kind GLOB 'grade:*')"
        "exams", "plan" -> " AND kind = '$section'"
        else -> error("Unknown academic section")
    }
    readableDatabase.rawQuery(
        "SELECT kind, fetchedAt, payload FROM academic_cache WHERE accountId = ?$filter", arrayOf(id.toString()),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(AcademicRow(cursor.getString(0), cursor.getLong(1), cursor.getBlob(2)))
        }
    }
}

internal fun AcademicRow.values(id: Long) = ContentValues().apply {
    put("accountId", id)
    put("kind", key)
    put("fetchedAt", fetchedAt)
    put("payload", payload)
}

internal fun AppDatabase.saveAcademic(owner: String, name: String, rows: List<AcademicRow>, checkOwner: () -> Unit) =
    synchronized(this) {
        checkOwner()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val id = upsertAccount(owner, name)
            check(id >= 0)
            for (r in rows) {
                check(db.insertWithOnConflict("academic_cache", null, r.values(id), SQLiteDatabase.CONFLICT_REPLACE) >= 0)
            }
            checkOwner()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
