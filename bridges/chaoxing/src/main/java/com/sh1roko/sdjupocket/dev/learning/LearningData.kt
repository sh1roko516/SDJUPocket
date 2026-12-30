package com.sh1roko.sdjupocket.dev.learning

import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.contracts.study.StudyExam
import com.sh1roko.sdjupocket.core.common.boundedJsonObject
import com.sh1roko.sdjupocket.dev.ChaoxingDeadline
import java.security.MessageDigest
import java.text.Collator
import java.time.Instant
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_ROWS = 1000
private const val PAGE_ROWS = 20
private const val PAGE_BYTES = 3000
private const val CACHE_BYTES = 6 * 1024 * 1024
private const val MAX_MILLIS = 9_007_199_254_740_991L
private val reminderKey = Regex("[a-f0-9]{64}")
private val forbidden = Regex("""[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]""")

/** A failed read has no value. Only a verified response can report zero records. */
internal class LearningSection<T : Any>(val status: String, val value: T?) {
    init {
        require(if (value == null) status == "changed" || status == "unavailable" else status == "ok")
    }
}

internal fun StudyAssignment.chaoxingDeadline(): ChaoxingDeadline? {
    val id = reminderId?.takeUnless { approximateDeadline || it.isBlank() } ?: return null
    val digest = MessageDigest.getInstance("SHA-256").digest(id.encodeToByteArray())
    val hex = digest.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    return ChaoxingDeadline(hex, deadline.toEpochMilli())
}

internal class LearningData(
    val fetchedAt: Long,
    val courses: LearningSection<Map<String, String>>,
    val assignments: LearningSection<List<StudyAssignment>>,
    val exams: LearningSection<List<StudyExam>>,
    val reminders: List<ChaoxingDeadline> = emptyList(),
) {
    // Sort the entire snapshot once per ordering, before filtering and applying the cursor.
    private val byDeadline by lazy {
        assignments.value?.sortedWith(compareBy({ it.deadline }, { it.course }, { it.title }))
    }
    private val byCourse by lazy {
        val collator = Collator.getInstance(Locale.CHINA)
        byDeadline?.sortedWith { a, b -> collator.compare(a.course, b.course) }
    }

    fun pending(now: Long, order: String?, filter: String?): List<StudyAssignment>? {
        val rows = if (order == "course") byCourse else byDeadline
        return rows?.filter {
            val due = it.deadline.toEpochMilli()
            due > now && (filter != "urgent" || due - now < 86_400_000L)
        }
    }

    init {
        require(fetchedAt in 0..MAX_MILLIS)
        require(reminders.size <= assignments.value.orEmpty().size)
        require(reminders.all { it.key.matches(reminderKey) && it.deadline in 0..MAX_MILLIS })
        require(courses.value != null || assignments.value != null || exams.value != null)
    }
}

private fun String.label(required: Boolean = false, limit: Int = 256) = apply {
    require(length <= limit && (!required || isNotBlank()))
    require(trim() == this && !forbidden.containsMatchIn(this))
}

private fun courseJson(entry: Map.Entry<String, String>) = JSONObject()
    .put("id", entry.key.label(required = true, limit = 96))
    .put("name", entry.value.label(required = true))

// Deliberately omit reminderId, which may include class and task identifiers.
private fun assignmentJson(item: StudyAssignment) = JSONObject()
    .put("title", item.title.label(required = true))
    .put("course", item.course.label())
    .put("courseId", item.courseId?.label(required = true, limit = 96) ?: JSONObject.NULL)
    .put("deadline", item.deadline.toEpochMilli().also { require(it in 0..MAX_MILLIS) })
    .put("approximateDeadline", item.approximateDeadline)

private fun examJson(item: StudyExam) = JSONObject()
    .put("title", item.title.label(required = true))
    .put("course", item.course.label())
    .put("time", item.time.label())
    .put("status", item.status.label())

private const val PAGE_OVERHEAD = 100 // Envelope, counts (at most four digits), and delimiters.

/** Never publish a section that cannot be paged in its entirety. */
private fun <T> validate(rows: Collection<T>, encode: (T) -> JSONObject) {
    require(rows.size <= MAX_ROWS)
    for (item in rows) {
        require(encode(item).toString().encodeToByteArray().size + PAGE_OVERHEAD + 1 < PAGE_BYTES)
    }
}

internal fun Map<String, String>.checkedCourses() = apply { validate(entries, ::courseJson) }
internal fun List<StudyAssignment>.checkedAssignments() = apply { validate(this, ::assignmentJson) }
internal fun List<StudyExam>.checkedExams() = apply { validate(this, ::examJson) }

private fun LearningSection<*>.summary(count: Int?) = JSONObject()
    .put("status", status)
    .put("count", count ?: JSONObject.NULL)

private fun <T> LearningSection<*>.records(
    rows: Collection<T>?,
    offset: Int?,
    encode: (T) -> JSONObject,
): JSONObject {
    val items = JSONArray()
    val start = offset ?: 0
    var bytes = PAGE_OVERHEAD
    for (item in rows.orEmpty().asSequence().drop(start)) {
        if (offset != null && items.length() == PAGE_ROWS) break
        val row = encode(item)
        if (offset != null) {
            bytes += row.toString().encodeToByteArray().size + 1
            if (bytes >= PAGE_BYTES) break
        }
        items.put(row)
    }
    val end = start + items.length()
    val next = end.takeIf { it < (rows?.size ?: 0) }
    require(next == null || next > start)
    return summary(rows?.size).put("items", items).put("next", next ?: JSONObject.NULL)
}

internal fun LearningData.read(
    section: String, offset: Int, order: String? = null, filter: String? = null, now: Long = fetchedAt,
): String {
    require(section == "assignments" || order == null && filter == null)
    require(order == null || order == "deadline" || order == "course")
    require(filter == null || filter == "all" || filter == "urgent")
    require(offset in 0..MAX_ROWS)
    val result = when (section) {
        "summary" -> {
            require(offset == 0)
            JSONObject().put("fetchedAt", fetchedAt)
                .put("courses", courses.summary(courses.value?.size))
                .put("assignments", assignments.summary(pending(now, null, null)?.size))
                .put("exams", exams.summary(exams.value?.size))
        }
        "courses" -> courses.records(courses.value?.entries, offset, ::courseJson)
        "assignments" -> assignments.records(pending(now, order, filter), offset, ::assignmentJson)
        "exams" -> exams.records(exams.value, offset, ::examJson)
        else -> throw IllegalArgumentException()
    }
    return result.toString().also { require(it.encodeToByteArray().size < PAGE_BYTES) }
}

/** The deadline index stays inside the encrypted host snapshot, never in a plugin reply. */
internal fun LearningData.encode(): String = JSONObject()
    .put("version", 2)
    .put("deadlines", JSONArray().apply {
        for (item in reminders) put(JSONObject().put("key", item.key).put("due", item.deadline))
    })
    .put("fetchedAt", fetchedAt)
    .put("courses", courses.records(courses.value?.entries, null, ::courseJson))
    .put("assignments", assignments.records(assignments.value, null, ::assignmentJson))
    .put("exams", exams.records(exams.value, null, ::examJson))
    .toString().also { require(it.encodeToByteArray().size <= CACHE_BYTES) }

private fun JSONObject.millis(key: String): Long = when (val value = get(key)) {
    is Long -> value
    is Int -> value.toLong()
    else -> throw IllegalArgumentException()
}

private fun <T : Any> JSONObject.section(name: String, decode: (List<JSONObject>) -> T): LearningSection<T> {
    val section = getJSONObject(name)
    require(section.length() == 4 && section.get("next") === JSONObject.NULL)
    val status = section.get("status") as String
    val items = section.getJSONArray("items")
    require(items.length() <= MAX_ROWS)
    if (section.get("count") === JSONObject.NULL) {
        require(items.length() == 0)
        return LearningSection(status, null)
    }
    require(section.get("count") == items.length())
    return LearningSection(status, decode(List(items.length(), items::getJSONObject)))
}

internal fun decodeLearning(text: String): LearningData = try {
    require(text.length <= CACHE_BYTES && text.encodeToByteArray().size <= CACHE_BYTES)
    val root = boundedJsonObject(text, maxDepth = 4)
    val deadlines = when (root.get("version")) {
        1 -> emptyList<ChaoxingDeadline>().also { require(root.length() == 5) }
        2 -> {
            require(root.length() == 6)
            val rows = root.getJSONArray("deadlines")
            require(rows.length() <= MAX_ROWS)
            List(rows.length()) { index ->
                val item = rows.getJSONObject(index)
                require(item.length() == 2)
                ChaoxingDeadline(item.get("key") as String, item.millis("due"))
            }
        }
        else -> throw IllegalArgumentException()
    }
    LearningData(
        fetchedAt = root.millis("fetchedAt"),
        reminders = deadlines,
        courses = root.section("courses") { rows ->
            rows.associate {
                require(it.length() == 2)
                (it.get("id") as String) to (it.get("name") as String)
            }.also { require(it.size == rows.size) }.checkedCourses()
        },
        assignments = root.section("assignments") { rows ->
            rows.map {
                require(it.length() == 5)
                StudyAssignment(
                    title = it.get("title") as String,
                    course = it.get("course") as String,
                    courseId = it.get("courseId").takeUnless { id -> id === JSONObject.NULL } as String?,
                    deadline = Instant.ofEpochMilli(it.millis("deadline")),
                    approximateDeadline = it.get("approximateDeadline") as Boolean,
                )
            }.checkedAssignments()
        },
        exams = root.section("exams") { rows ->
            rows.map {
                require(it.length() == 4)
                StudyExam(
                    title = it.get("title") as String,
                    course = it.get("course") as String,
                    time = it.get("time") as String,
                    status = it.get("status") as String,
                )
            }.checkedExams()
        },
    )
} catch (_: Exception) {
    throw IllegalArgumentException()
}
