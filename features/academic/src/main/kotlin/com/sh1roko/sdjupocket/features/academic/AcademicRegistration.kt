package com.sh1roko.sdjupocket.features.academic

import com.sh1roko.sdjupocket.platform.api.AccountReader

/** Stable contribution keys only. Routes, icons, card options and window lifetimes belong to the host. */
object AcademicRegistration {
    const val id = AcademicCapabilities.MODULE_ID
    const val title = "教务查询"
    const val description = "考试安排、学科成绩与培养方案"
    val reader = AccountReader(AcademicModule(), AcademicCapabilities.reader, "教务考试、成绩与培养方案")

    enum class Page(
        val key: String,
        val title: String,
        val subtitle: String,
        val position: Int,
        val action: String,
    ) {
        Results("results", "考试与成绩", "教务考试安排与已公布成绩", 10, "open-results"),
        Plan("plan", "培养方案", "学分进度与课程完成情况", 20, "open-plan"),
    }

    enum class Summary(val key: String, val page: Page) {
        Exams("exams", Page.Results),
        Progress("progress", Page.Plan),
    }
}
