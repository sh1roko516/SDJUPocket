package com.sh1roko.sdjupocket.data.remote.study

import java.io.IOException
import java.net.URLDecoder
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import okhttp3.HttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

internal val studyTimeZone: ZoneId = ZoneId.of("Asia/Shanghai")

data class StudyAssignment(
    val title: String,
    val course: String,
    val courseId: String?,
    val deadline: Instant,
    val approximateDeadline: Boolean,
    /** Present only for a confirmed pending state and an absolute deadline. */
    val reminderId: String? = null,
) {
    fun isDue(now: Instant) = deadline.isAfter(now)

    fun isUrgent(now: Instant) = isDue(now) && Duration.between(now, deadline) < Duration.ofHours(24)
}

data class StudyExam(
    val title: String,
    val course: String,
    val time: String,
    val status: String,
)

internal class StudyPageChangedException : IOException()

internal object StudyWebParser {
    private val dueStatus = Regex("待提交|未提交|待交|未交|待完成|待做|未完成|未做|进行中|作答中|待作答|未作答|待重做|打回重做")
    private val terminalStatus = Regex("已提交|已交|已完成|待批阅|已批阅|已评阅|已批改|待互评|已截止|已过期|已逾期|逾期未|超时未|已结束")
    private val absoluteDate = Regex(
        """(?<!\d)(?:(\d{4})[-./年])?(\d{1,2})[-./月](\d{1,2})日?[ T\s]+(\d{1,2})[:：](\d{2})(?:[:：](\d{2}))?""",
    )
    private val duration = Regex("""(\d{1,5})\s*(天|小时|时|分钟|分|秒)""")
    private val bareDuration = Regex("""(?:${duration.pattern}\s*)+""")
    private val actionUrl = Regex("""\bgo\(\s*['"]([^'"]+)['"]""")
    private val emptyAssignment = Regex("暂无(?:待办|相关)?作业|没有作业|还没有作业|暂无数据|暂无记录")
    private val emptyExam = Regex("暂无(?:相关)?考试|没有考试|暂无数据|暂无记录")

    fun assignments(html: String, url: HttpUrl, now: Instant): List<StudyAssignment> {
        val document = Jsoup.parse(html)
        val rows = document.select("ul.nav > li:has(div[role=option])")
        if (rows.isEmpty() && !emptyAssignment.containsMatchIn(document.text())) {
            throw StudyPageChangedException()
        }
        return rows.mapNotNull { row ->
            val option = row.selectFirst("div[role=option]") ?: throw StudyPageChangedException()
            val title = option.selectFirst("p")?.text().orEmpty()
            if (title.isBlank()) throw StudyPageChangedException()
            val statusElement = option.selectFirst("span:nth-of-type(1)")
            val status = statusElement?.text().orEmpty()
            val remaining = option.selectFirst(".fr")?.text().orEmpty()
            val pending = !terminalStatus.containsMatchIn("$status $remaining") &&
                (dueStatus.containsMatchIn(status) || statusElement?.hasClass("status") == true)
            if (!pending) return@mapNotNull null
            val exact = listOfNotNull(
                row.attr("data-end-time").takeIf(String::isNotBlank),
                option.selectFirst("time[datetime]")?.attr("datetime"),
                option.selectFirst(".fr[title]")?.attr("title"),
                remaining,
            ).firstNotNullOfOrNull { parseLocalDate(it, now) }
            val deadline = exact ?: remainingDuration(remaining)?.let(now::plus)
            if (deadline == null || !deadline.isAfter(now)) return@mapNotNull null
            val course = option.selectFirst("span:nth-of-type(2)")?.fullLabel().orEmpty()
            val link = rowDataUrl(row, url)
            val courseId = link?.queryParameter("courseId")
            val id = link?.let {
                val workId = it.queryParameter("taskrefId")?.takeIf(String::isNotBlank)
                    ?: it.queryParameter("workId")?.takeIf(String::isNotBlank)
                if (workId == null) null else listOf(courseId, it.queryParameter("clazzId"), workId)
            }
            // A CSS class alone is useful for display but insufficient for a notification.
            val reminderId = when {
                exact == null || !dueStatus.containsMatchIn(status) -> null
                id != null -> "work\u0000" + id.joinToString("\u0000") { it.orEmpty() }
                else -> "title\u0000${courseId ?: course}\u0000$title"
            }
            val assignment = StudyAssignment(title, course, courseId, deadline, exact == null, reminderId)
            (id ?: listOf(course, title, assignment.deadline, status)) to assignment
        }.distinctBy { it.first }.map { it.second }
    }

    fun exams(html: String, url: HttpUrl, courses: Map<String, String>): List<StudyExam> {
        val document = Jsoup.parse(html)
        val rows = document.select("table.dataTable tr.dataTr")
        if (rows.isNotEmpty()) {
            return rows.map { row ->
                val cells = row.select("td")
                if (cells.size < 6 || cells[1].text().isBlank()) throw StudyPageChangedException()
                val link = row.select("a[onclick]").firstNotNullOfOrNull { element ->
                    actionUrl.find(element.attr("onclick"))?.groupValues?.get(1)?.let(url::resolve)
                }
                val entryCourse = courseName(row, link, url, courses)
                val status = listOf(cells[4].text(), cells[5].text())
                    .filter { it.isNotBlank() && it != "--" && it != "---" }.distinct().joinToString(" · ")
                StudyExam(cells[1].text(), entryCourse, cells[2].text(), status)
            }.distinct()
        }
        val cards = document.select("ul.ks_list > li:has(dl)")
        if (cards.isEmpty() && !emptyExam.containsMatchIn(document.text())) {
            throw StudyPageChangedException()
        }
        return cards.map { row ->
            val title = row.selectFirst("dl dt")?.text().orEmpty()
            if (title.isBlank()) throw StudyPageChangedException()
            StudyExam(
                title = title,
                course = courseName(row, rowDataUrl(row, url), url, courses),
                time = row.selectFirst("dl dd")?.text().orEmpty(),
                status = row.selectFirst(".ks_state")?.text().orEmpty(),
            )
        }.distinct()
    }

    private fun rowDataUrl(row: Element, base: HttpUrl): HttpUrl? =
        row.attr("data").takeIf(String::isNotBlank)?.let(base::resolve)

    private fun Element.fullLabel(): String = attr("title").trim().takeIf(String::isNotBlank)
        ?: selectFirst("[title]")?.attr("title")?.trim()?.takeIf(String::isNotBlank)
        ?: text()

    private fun courseName(row: Element, link: HttpUrl?, base: HttpUrl, courses: Map<String, String>): String {
        val refer = link?.queryParameter("refer")
        val referId = refer?.let { base.resolve(it)?.queryParameter("courseId") }
            ?: refer?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                ?.let { base.resolve(it)?.queryParameter("courseId") }
        val id = referId ?: link?.queryParameter("courseId") ?: link?.queryParameter("moocId")
        return courses[id] ?: row.selectFirst("[data-course-name]")?.attr("data-course-name")?.takeIf(String::isNotBlank)
            ?: row.selectFirst(".courseName, .course-name")?.fullLabel().orEmpty()
    }

    internal fun parseLocalDate(text: String, now: Instant): Instant? {
        val value = text.trim()
        if (value.matches(Regex("""\d{10}|\d{13}"""))) {
            val number = value.toLong()
            return if (value.length == 13) Instant.ofEpochMilli(number) else Instant.ofEpochSecond(number)
        }
        runCatching { Instant.parse(value) }.getOrNull()?.let { return it }
        val match = absoluteDate.find(value) ?: return null
        val year = match.groups[1]?.value?.toInt()
        val thisYear = now.atZone(studyTimeZone).year
        val candidates = if (year == null) (thisYear - 1..thisYear + 1).toList() else listOf(year)
        return candidates.mapNotNull {
            runCatching {
                LocalDateTime.of(
                    it, match.groupValues[2].toInt(), match.groupValues[3].toInt(),
                    match.groupValues[4].toInt(), match.groupValues[5].toInt(),
                    match.groups[6]?.value?.toInt() ?: 0,
                ).atZone(studyTimeZone).toInstant()
            }.getOrNull()
        }.minByOrNull { Duration.between(now, it).abs() }
    }

    private fun remainingDuration(text: String): Duration? {
        if (!text.contains("剩余") && !text.contains("还剩") && !bareDuration.matches(text)) return null
        val units = duration.findAll(text).toList()
        if (units.isEmpty()) return null
        val seconds = units.sumOf { match ->
            val number = match.groupValues[1].toLong()
            when (match.groupValues[2]) {
                "天" -> number * 86_400
                "小时", "时" -> number * 3_600
                "分钟", "分" -> number * 60
                else -> number
            }
        }
        return Duration.ofSeconds(seconds)
    }
}
