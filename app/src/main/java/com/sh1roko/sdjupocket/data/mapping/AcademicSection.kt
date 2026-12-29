package com.sh1roko.sdjupocket.data.mapping

import com.sh1roko.sdjupocket.contracts.academic.AcademicSnapshot
import com.sh1roko.sdjupocket.contracts.academic.Credits
import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.Fields
import com.sh1roko.sdjupocket.contracts.academic.Grade
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import com.sh1roko.sdjupocket.contracts.academic.PlanCourse
import com.sh1roko.sdjupocket.contracts.academic.PlanModule
import com.sh1roko.sdjupocket.contracts.academic.TrainingPlan
import com.sh1roko.sdjupocket.contracts.academic.byExamStatus
import com.sh1roko.sdjupocket.data.local.db.AcademicRow
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

// The persisted grade index and the per-semester key must use the same stable, bounded ID.
private val semesterId = Regex("[0-9]{1,20}")

internal fun List<GradeTerm>.hasValidSemesterKeys() =
    size <= 128 && all { semesterId.matches(it.semester) } && mapTo(hashSetOf()) { it.semester }.size == size

internal fun AcademicRow.gradeKeys(): List<String> {
    require(key == "grades")
    return read { semesters() }.map { (id, _) -> "grade:$id" }
}

internal fun AcademicRow.validate() {
    require(fetchedAt > 0 && payload.size in 1..AcademicRow.MAX_BYTES)
    when (key) {
        "exams" -> read { exams() }
        "plan" -> read { plan() }
        "grades" -> read { semesters() }
        else -> {
            require(key.startsWith("grade:") && semesterId.matches(key.removePrefix("grade:")))
            read { grades() }
        }
    }
}

private fun <T> AcademicRow.read(block: DataInputStream.() -> T): T = DataInputStream(payload.inputStream()).use {
    require(it.readUnsignedByte() == 1)
    val result = it.block()
    require(it.available() == 0)
    result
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
    require(semesterId.matches(id))
    id to readUTF()
}.also { require(it.distinctBy { term -> term.first }.size == it.size) }

private fun DataInputStream.grades() = list {
    val title = readUTF()
    val score = readUTF()
    val passed = when (readByte().toInt()) {
        -1 -> null
        0 -> false
        1 -> true
        else -> throw IllegalArgumentException("Invalid grade status")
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

internal class AcademicSection<T : Any>(
    val key: String,
    val encode: (T, Long) -> List<AcademicRow>,
    val decode: (AcademicRow, Map<String, AcademicRow>) -> T,
) {
    /** The caller holds a consistent database view across both lookups. Fetch only listed terms. */
    fun records(load: (List<String>) -> List<AcademicRow>): List<AcademicRow> {
        val index = load(listOf(key))
        if (this !== Grades || index.isEmpty()) return index
        val keys = index.single().gradeKeys()
        return if (keys.isEmpty()) index else index + load(keys)
    }

    fun restore(rows: List<AcademicRow>): AcademicSnapshot<T>? {
        val byKey = rows.associateBy { it.key }
        val index = byKey[key] ?: return null
        return AcademicSnapshot(decode(index, byKey), index.fetchedAt)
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
        }, { index, _ -> index.read { exams() }.byExamStatus() })

        val Plan = AcademicSection<TrainingPlan>("plan", { plan, now ->
            listOf(row("plan", now) {
                writeUTF(plan.title)
                credits(plan.totals)
                modules(plan.modules)
            })
        }, { index, _ -> index.read { plan() } })

        // Keep the official order, even for an empty sheet. A failed term never advances its timestamp.
        val Grades = AcademicSection<List<GradeTerm>>("grades", { terms, now ->
            require(terms.hasValidSemesterKeys())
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
                    // A clock correction or a merge can leave a term ahead of the current index.
                    term.fetchedAt > index.fetchedAt -> "成绩和学期列表的更新时间不同，显示已保存的成绩"
                    else -> null
                }
                // A corrupt payload only invalidates that term. Backup validation remains strict.
                try {
                    GradeTerm(label, term?.read { grades() }.orEmpty(), id, problem)
                } catch (_: java.io.IOException) {
                    GradeTerm(label, emptyList(), id, "该学期本地记录异常，请刷新重试")
                } catch (_: IllegalArgumentException) {
                    GradeTerm(label, emptyList(), id, "该学期本地记录异常，请刷新重试")
                }
            }
        })
    }
}
