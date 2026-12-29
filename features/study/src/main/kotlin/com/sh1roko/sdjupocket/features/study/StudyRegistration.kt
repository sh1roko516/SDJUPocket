package com.sh1roko.sdjupocket.features.study

import com.sh1roko.sdjupocket.platform.api.AccountReader

/** Stable IDs for the study reader, its consumers and the separately switchable native page. */
object StudyRegistration {
    const val id = StudyCapabilities.MODULE_ID
    const val title = "学习通数据"
    const val description = "作业、考试、待交作业摘要与截止提醒"
    const val homework = "homework"
    val reader = AccountReader(StudyModule(), StudyCapabilities.reader, "作业与考试查询")

    object Reminder {
        const val topic = "homework.due"
    }

    object View {
        const val id = "official.study.view"
        const val title = "学习页面"
        const val description = "底栏的作业与考试列表，可单独停用"
        // Keep the original workspace ID even though this tab now has its own activation.
        const val tab = "${StudyRegistration.id}/home"
        const val tabTitle = "学习"
        const val position = 20
    }
}
