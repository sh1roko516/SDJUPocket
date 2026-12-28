package com.sh1roko.sdjupocket.data.remote.study

import com.sh1roko.sdjupocket.contracts.study.StudyPageChangedException
import java.time.Instant
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyWebParserTest {
    private val now = Instant.parse("2026-12-31T14:00:00Z")
    private val baseUrl = "https://mooc1-api.chaoxing.com/work/stu-work".toHttpUrl()

    @Test fun redirectsMayChangeOnlyQueryAndFragmentForTheSameStudyCookie() {
        assertTrue(sameStudyEndpoint(baseUrl, baseUrl.resolve("?page=1#start")!!))
        for (target in listOf(
            "/work/next", "https://mooc1.chaoxing.com/work/stu-work", "http://mooc1-api.chaoxing.com/work/stu-work",
            "https://user@mooc1-api.chaoxing.com/work/stu-work", "https://mooc1-api.chaoxing.com:8080/work/stu-work",
        )) assertFalse(sameStudyEndpoint(baseUrl, baseUrl.resolve(target)!!))
    }

    @Test
    fun distinguishesPendingSubmittedAndEstimatedDeadlines() {
        val html = """
            <ul class="nav">
              <li data="/work/list?taskrefId=1&amp;courseId=10"><div role="option">
                <p>力学报告</p><span class="status">待提交</span><span>物理</span>
                <span class="fr" title="2026-12-31 23:00">剩余 1 小时</span>
              </div></li>
              <li data="/work/list?taskrefId=2"><div role="option">
                <p>章节练习</p><span class="status">待批阅</span><span>数学</span>
                <span class="fr">截止 12-31 23:00</span>
              </div></li>
              <li data="/work/list?taskrefId=3"><div role="option">
                <p>课程作业</p><span class="status">未提交</span><span>数学</span>
                <span class="fr">还剩 2 小时 30 分钟</span>
              </div></li>
            </ul>
        """.trimIndent()
        val assignments = StudyWebParser.assignments(html, baseUrl, now)
        assertEquals(listOf("力学报告", "课程作业"), assignments.map { it.title })
        val (urgent, estimated) = assignments
        assertTrue(urgent.isUrgent(now))
        assertFalse(urgent.approximateDeadline)
        assertFalse(urgent.isDue(now.plusSeconds(3600)))
        assertEquals(Instant.parse("2026-12-31T16:30:00Z"), estimated.deadline)
        assertTrue(estimated.approximateDeadline)
        assertFalse(urgent.isUrgent(urgent.deadline.minusSeconds(86_400)))
    }

    @Test
    fun resolvesYearlessDateAcrossNewYear() {
        assertEquals(
            Instant.parse("2027-01-01T00:00:00Z"),
            StudyWebParser.parseLocalDate("截止 01-01 08:00", now),
        )
    }

    @Test
    fun excludesClosedExpiredAndUndatedAssignments() {
        val html = """
            <ul class="nav">
              <li><div role="option">
                <p>已结束</p><span class="status">未交</span><span>物理</span><span class="fr">已截止</span>
              </div></li>
              <li data-end-time="2026-12-31 20:00"><div role="option">
                <p>逾期</p><span class="status">未交</span><span>物理</span>
              </div></li>
              <li><div role="option">
                <p>缺少时间</p><span class="status">未提交</span><span>物理</span>
              </div></li>
              <li><div role="option">
                <p>时间占位符</p><span class="status">未提交</span><span>物理</span><span class="fr">--</span>
              </div></li>
            </ul>
        """.trimIndent()
        assertTrue(StudyWebParser.assignments(html, baseUrl, now).isEmpty())
    }

    @Test
    fun preservesFullCourseNameAndAcceptsAnUnlabeledCountdown() {
        val html = """
            <ul class="nav"><li data="/work/list?courseId=42"><div role="option">
              <p>课程作业</p><span class="status">未提交</span>
              <span title="面向智能制造的工程数学与计算方法">面向智能制造的工程数学…</span>
              <span class="fr">2 小时 30 分钟</span>
            </div></li></ul>
        """.trimIndent()
        val assignment = StudyWebParser.assignments(html, baseUrl, now).single()
        assertEquals("面向智能制造的工程数学与计算方法", assignment.course)
        assertEquals("42", assignment.courseId)
        assertEquals(now.plusSeconds(9_000), assignment.deadline)
    }

    @Test
    fun readsExamCourseFromExistingLinkWithoutVisitingIt() {
        val html = """
            <table class="dataTable">
              <tr class="dataTr">
                <td>1</td><td>期末测验</td><td>2027-01-03 09:00 至 11:00</td>
                <td>120 分钟</td><td>未开始</td><td>未作答</td><td>--</td><td>线上</td>
                <td><a onclick="go('/exam/test?refer=%252Fexam%252Flist%253FcourseId%253D42')">查看</a></td>
              </tr>
            </table>
        """.trimIndent()
        val exam = StudyWebParser.exams(html, baseUrl, mapOf("42" to "线性代数")).single()
        assertEquals("线性代数", exam.course)
        assertEquals("未开始 · 未作答", exam.status)
        assertEquals("2027-01-03 09:00 至 11:00", exam.time)
    }

    @Test
    fun recognizesExplicitEmptyLists() {
        assertTrue(StudyWebParser.assignments("<p>暂无作业</p>", baseUrl, now).isEmpty())
        assertTrue(StudyWebParser.exams("<p>暂无考试</p>", baseUrl, emptyMap()).isEmpty())
    }

    @Test(expected = StudyPageChangedException::class)
    fun unknownMarkupDoesNotPassAsEmpty() {
        StudyWebParser.assignments("<html><title>用户登录</title></html>", baseUrl, now)
    }
}
