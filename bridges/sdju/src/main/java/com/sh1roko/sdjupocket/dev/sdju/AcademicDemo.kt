package com.sh1roko.sdjupocket.dev.sdju

import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.Grade
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm

/** Fictional records use the same projection, term GPA and pagination as the web adapter. */
fun demoAcademicRecords(account: String, params: Map<String, String>, now: Long): String {
    require(account == "a" || account == "b")
    val request = AcademicRequest(params)
    val data = if (request.column == "exams") {
        AcademicColumn.exams(now, if (account == "b") emptyList() else listOf(
            ExamGroup(false, listOf(
                Exam("高等数学", "期末考试", "2027-01-11 09:00–11:00", "示例楼 A101",
                    mapOf("座位号" to "18", "考试形式" to "闭卷")),
                Exam("程序设计", "上机考试", "2027-01-13 13:00–15:00", "实训楼 B205",
                    mapOf("座位号" to "06")),
            ), listOf("模拟安排，仅供体验。请提前 15 分钟到场。")),
            ExamGroup(true, listOf(
                Exam("大学英语", "口试", "2026-12-10 10:00–10:30", "示例楼 C202",
                    mapOf("考试形式" to "小组口试")),
            ), emptyList()),
        ))
    } else {
        fun course(title: String, mark: String, credits: String, points: String, code: String) =
            Grade(title, mark, true, credits, points, mapOf("课程代码" to code, "修读方式" to "初修"))
        AcademicColumn.grades(now, if (account == "b") emptyList() else listOf(
            GradeTerm("2026–2027 学年 · 第一学期", listOf(
                course("工程制图", "92", "3", "4.2", "DR01"),
                course("线性代数", "88", "3", "3.9", "MA02"),
                course("大学英语", "84", "2", "3.4", "EN03"),
                course("电路实验", "91", "1", "", "EE04"),
                course("大学体育", "78", "1", "3.1", "PE05"),
                course("电子技术基础", "82", "2", "3.4", "EE06"),
                course("创新实践", "通过", "1", "", "IN07"),
            ), "2026-1"),
            GradeTerm("2025–2026 学年 · 第二学期", listOf(
                course("计算机基础", "97", "2", "4.5", "CS01"),
            ), "2025-2"),
        ), null)
    }
    return data.page(request, cached = !request.refresh)
}
