package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.platform.runtime.SessionRequest
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean

/** Host-side only. A plugin never receives a confirmation token or supplies the dialog text. */
internal class SchoolProposal(
    val owner: Entry,
    val revision: Long,
    val sessionId: String,
    val account: String,
    val request: SessionRequest,
    val course: DemoCourse,
    val needsGrant: Boolean,
    val problem: String?,
    private val created: Long,
) {
    private val used = AtomicBoolean()
    val action get() = if (request == selectionAdd) "模拟选课" else "模拟退课"
    fun discard() { used.set(true) }
    private val startedNanos = System.nanoTime()
    fun remainingMs() = (VALID_MS - (System.nanoTime() - startedNanos) / 1_000_000L).coerceIn(0, VALID_MS)
    fun fresh(now: Long) = now - created in 0L until VALID_MS && remainingMs() > 0
    fun consume(now: Long) {
        require(used.compareAndSet(false, true) && fresh(now) &&
            !needsGrant && problem == null) { "本次确认已失效，请重新选择课程" }
    }

    companion object {
        const val VALID_MS = 60_000L
    }
}

internal data class DemoCourse(
    val id: String,
    val name: String,
    val teacher: String,
    val time: String,
    val credits: Int,
    val seats: Int,
)

/** Fixture for the school's authenticated endpoint. No HTTP transport or real account is involved.
 * Access is serialized by the shelf, including the final policy check and atomic file replacement. */
internal class SimulatedSelection(private val root: File) {
    private val catalog = listOf(
        DemoCourse("M101", "高等数学", "林老师", "周一 1–2 节", 3, 3),
        DemoCourse("P102", "大学物理", "陈老师", "周一 1–2 节", 2, 2),
        DemoCourse("C103", "程序设计", "吴老师", "周二 3–4 节", 3, 0),
        DemoCourse("D104", "工程制图", "周老师", "周三 5–6 节", 4, 8),
        DemoCourse("L105", "大学英语", "许老师", "周四 3–4 节", 2, 1),
    ).associateBy { it.id }
    private val limit = 6

    fun course(id: String) = catalog[id] ?: throw SchoolFailure(SchoolError.DENIED)

    private fun file(account: String): File {
        require(account in demoAccounts)
        return File(root, "selection-v1-$account")
    }

    private fun selected(account: String): Set<DemoCourse> {
        val file = file(account)
        if (!file.exists()) return emptySet()
        fun damaged(): Nothing = throw SchoolFailure(SchoolError.SELECTION_DAMAGED)
        if (file.length() > 128) damaged()
        val rows = file.readLines().map { catalog[it] ?: damaged() }
        if (rows.any { it.seats <= 0 } || rows.distinctBy { it.time }.size != rows.size ||
            rows.sumOf { it.credits } > limit) damaged()
        return rows.toSet()
    }

    fun reset(account: String) {
        Files.deleteIfExists(file(account).toPath())
    }

    fun read(account: String): String {
        val selected = selected(account)
        val courses = catalog.values.joinToString { course ->
            val enrolled = course in selected
            val conflict = !enrolled && selected.any { it.time == course.time }
            val remaining = course.seats - if (enrolled) 1 else 0
            """{"id":${quoteJson(course.id)},"name":${quoteJson(course.name)},"teacher":${quoteJson(course.teacher)},"time":${quoteJson(course.time)},"credits":${course.credits},"remaining":$remaining,"selected":$enrolled,"conflict":$conflict}"""
        }
        return """{"term":"模拟春季学期","limit":$limit,"courses":[$courses]}"""
    }

    fun problem(account: String, request: SessionRequest, course: DemoCourse): String? =
        problem(selected(account), request, course)

    private fun problem(selected: Set<DemoCourse>, request: SessionRequest, course: DemoCourse): String? = when {
        request == selectionDrop -> if (course in selected) null else "还未选择这门课"
        request != selectionAdd -> throw SchoolFailure(SchoolError.DENIED)
        course in selected -> "已经选择了这门课"
        course.seats == 0 -> "这门课已满员"
        selected.any { it.time == course.time } -> "与已选课程时间冲突"
        selected.sumOf { it.credits } + course.credits > limit -> "超过 $limit 学分上限"
        else -> null
    }

    fun apply(proposal: SchoolProposal, validate: () -> Unit) {
        val file = file(proposal.account)
        val selected = selected(proposal.account)
        val course = course(proposal.course.id)
        require(course == proposal.course)
        problem(selected, proposal.request, course)?.let { throw IllegalArgumentException(it) }
        val result = if (proposal.request == selectionAdd) selected + course else selected - course
        val pending = File(root, "${file.name}.pending")
        try {
            pending.outputStream().use {
                it.write(result.joinToString("\n") { item -> item.id }.encodeToByteArray())
                it.fd.sync()
            }
            validate()
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }
}
