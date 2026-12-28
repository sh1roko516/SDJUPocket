package com.sh1roko.sdjupocket.ui.screen.academic

import com.sh1roko.sdjupocket.contracts.academic.PlanCourse
import com.sh1roko.sdjupocket.contracts.academic.PlanModule
import java.text.BreakIterator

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

internal class PlanRow(
    val section: PlanSection,
    val levels: List<Boolean>,
    private val ancestors: List<PlanSection>,
    val course: IndexedValue<PlanCourse>? = null,
    val revealing: String? = null,
    val order: Int = 0,
) {
    val lanes = levels.size.coerceAtMost(PLAN_LANES)

    // Deeper branches share the innermost guide. Keep the immediate parent visible there.
    fun parentAt(lane: Int): PlanSection? = when {
        lane !in 0 until lanes -> null
        lane == PLAN_LANES - 1 -> ancestors.last()
        else -> ancestors[lane]
    }

    val key = if (course == null) "module:${section.number}" else "course:${section.number}:${course.index}"
}

/**
 * Keep collapsing descendants in the list until the last frame. Bound the transient subtree:
 * on the first frame rows have zero height, so LazyColumn would measure even offscreen courses.
 */
internal fun List<PlanSection>.visiblePlanRows(
    expanded: Map<Any, Boolean>,
    searching: Boolean,
    animating: Set<String>,
    window: Int,
): List<PlanRow> = buildList {
    fun appendSection(
        section: PlanSection,
        levels: List<Boolean>,
        ancestors: List<PlanSection>,
        revealing: String?,
        start: Int,
        limit: Int,
    ) {
        add(PlanRow(section, levels, ancestors, revealing = revealing, order = size - start))
        val path = section.number
        val moving = !searching && path in animating
        if (!searching && expanded[path] != true && !moving) return
        val parents = ancestors + section
        val owner = revealing ?: path.takeIf { moving }
        val first = if (revealing == null) size else start
        val end = if (owner == null) limit else minOf(limit, first + window)
        for ((position, course) in section.courses.withIndex()) {
            if (size >= end) return
            val follows = position < section.courses.lastIndex || section.children.isNotEmpty()
            add(PlanRow(section, levels + follows, parents, course, owner, size - first))
        }
        section.children.forEachIndexed { index, child ->
            if (size >= end) return
            appendSection(child, levels + (index < section.children.lastIndex), parents, owner, first, end)
        }
    }
    for (root in this@visiblePlanRows) appendSection(root, emptyList(), emptyList(), null, 0, Int.MAX_VALUE)
}

internal fun groupRowCount(count: Int, open: Boolean, moving: Boolean, window: Int): Int = when {
    moving -> minOf(count, window)
    open -> count
    else -> 0
}

/** The same fraction controls both the height of a row and its leading gap, in either direction. */
internal fun groupRowFraction(progress: Float, order: Int): Float {
    val delay = order.coerceAtMost(4) * 0.075f
    return ((progress - delay) / (1f - delay)).coerceIn(0f, 1f)
}

internal const val PLAN_LANES = 3

/** Keep Latin and Chinese characters upright. Never split a surrogate pair or a combining mark. */
internal fun verticalTitle(title: String, capacity: Int): List<String> {
    if (capacity <= 0) return emptyList()
    val boundaries = BreakIterator.getCharacterInstance().apply { setText(title) }
    val glyphs = mutableListOf<String>()
    var start = boundaries.first()
    while (true) {
        val end = boundaries.next()
        if (end == BreakIterator.DONE) return glyphs
        val glyph = title.substring(start, end)
        start = end
        if (glyph.isBlank()) continue
        if (glyphs.size == capacity) {
            glyphs[glyphs.lastIndex] = "…"
            return glyphs
        }
        glyphs.add(glyph)
    }
}
