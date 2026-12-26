package com.sh1roko.sdjupocket.ui.screen.academic

import com.sh1roko.sdjupocket.data.remote.jwgl.PlanCourse
import com.sh1roko.sdjupocket.data.remote.jwgl.PlanModule

/** Number the original tree before filtering. A search must never transfer expansion to another row. */
internal class PlanSection(
    val number: String,
    val module: PlanModule,
    val courses: List<IndexedValue<PlanCourse>>,
    val children: List<PlanSection>,
) {
    val canExpand: Boolean
        get() = courses.isNotEmpty() || children.isNotEmpty() || module.credits.details.isNotEmpty()
}

internal fun List<PlanModule>.planSections(query: String, prefix: String = ""): List<PlanSection> =
    mapIndexedNotNull { index, module ->
        val number = prefix + (index + 1)
        val full = query.isBlank() || module.title.contains(query, ignoreCase = true)
        val children = module.children.planSections(if (full) "" else query, "$number.")
        val courses = module.courses.withIndex().filter { (_, course) ->
            full || course.title.contains(query, ignoreCase = true) || course.code.contains(query, ignoreCase = true)
        }
        if (full || children.isNotEmpty() || courses.isNotEmpty()) {
            PlanSection(number, module, courses, children)
        } else null
    }
