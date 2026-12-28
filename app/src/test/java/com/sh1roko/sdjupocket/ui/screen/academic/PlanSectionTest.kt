package com.sh1roko.sdjupocket.ui.screen.academic

import com.sh1roko.sdjupocket.contracts.academic.Credits
import com.sh1roko.sdjupocket.contracts.academic.PlanCourse
import com.sh1roko.sdjupocket.contracts.academic.PlanModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanSectionTest {
    private fun course(code: String) = PlanCourse("专业实验", code, "", "", "", "", emptyMap())

    private fun module(
        title: String,
        courses: List<PlanCourse> = emptyList(),
        children: List<PlanModule> = emptyList(),
        details: Map<String, String> = emptyMap(),
    ) = PlanModule(title, "", Credits("", "", "", "", details), courses, children)

    private val electives = module("选修", courses = listOf(course("EE01"), course("EE02")))
    private val plan = listOf(
        module("通识"),
        module("专业", children = listOf(module("必修"), module("实践", children = listOf(electives)))),
    )

    @Test fun filteringPreservesOriginalBranchNumbersAndCourseIndices() {
        val result = plan.planSections("ee02").single()
        assertEquals("2", result.number)
        assertEquals("2.2", result.children.single().number)
        val leaf = result.children.single().children.single()
        assertEquals("2.2.1", leaf.number)
        assertEquals(1, leaf.courses.single().index)
        assertSame(electives.courses.last(), leaf.courses.single().value)
        assertEquals(2, plan.planSections("")[1].children[1].children[0].courses.size)
    }

    @Test fun matchingAnAncestorIncludesItsFullSubtreeAndDuplicateTitles() {
        val result = plan.planSections("实践").single().children.single()
        val courses = result.children.single().courses
        assertEquals(listOf("EE01", "EE02"), courses.map { it.value.code })
        assertEquals(listOf(0, 1), courses.map { it.index })
        assertTrue(plan.planSections("不存在").isEmpty())
    }

    @Test fun onlySectionsWithContentAreExpandable() {
        val sections = plan.planSections("")
        assertFalse(sections[0].canExpand)
        assertTrue(sections[1].canExpand)
        assertTrue(listOf(electives).planSections("").single().canExpand)
        assertTrue(listOf(module("其它", details = mapOf("已修学分" to "2"))).planSections("").single().canExpand)
    }

    @Test fun collapseKeepsTheSameKeysAndRailsUntilTheLastFrame() {
        val sections = plan.planSections("")
        val opened = mapOf<Any, Boolean>("2" to true, "2.2" to true, "2.2.1" to true)
        val closed = opened + ("2" to false)
        val before = sections.visiblePlanRows(opened, false, emptySet(), 12)
        val during = sections.visiblePlanRows(closed, false, setOf("2"), 12)
        assertEquals(before.map { it.key }, during.map { it.key })
        assertEquals(before.map { it.levels }, during.map { it.levels })
        assertEquals(listOf(true), during[2].levels)
        assertEquals(listOf(false, false, true), during[5].levels)
        assertEquals(listOf(false, false, false), during[6].levels)
        assertTrue(during.take(2).all { it.revealing == null })
        assertTrue(during.drop(2).all { it.revealing == "2" })
        assertEquals((0..4).toList(), during.drop(2).map { it.order })
        assertEquals(2, sections.visiblePlanRows(closed, false, emptySet(), 12).size)
    }

    @Test fun longBranchesAreBoundedDuringMotionWithoutDroppingFollowingSiblings() {
        val sections = listOf(module("实验", List(200) { course("EE$it") }), module("通识")).planSections("")
        val opened = mapOf<Any, Boolean>("1" to true)
        val during = sections.visiblePlanRows(opened, false, setOf("1"), 10)
        assertEquals(12, during.size)
        assertEquals("module:2", during.last().key)
        assertEquals(202, sections.visiblePlanRows(opened, false, emptySet(), 10).size)
        assertTrue(sections.visiblePlanRows(emptyMap(), true, setOf("1"), 10).all { it.revealing == null })
    }

    @Test fun academicGroupsKeepRowsThroughExitAndBoundTheFirstFrame() {
        for (open in listOf(true, false)) {
            assertEquals(12, groupRowCount(200, open, moving = true, window = 12))
            assertEquals(1, groupRowCount(1, open, moving = true, window = 12))
        }
        assertEquals(0, groupRowCount(200, open = false, moving = false, window = 12))
        assertEquals(200, groupRowCount(200, open = true, moving = false, window = 12))
    }

    @Test fun rowsStartClosedAndReverseOnTheSameCurve() {
        val frames = (0..100).map { step -> (0..12).map { groupRowFraction(step / 100f, it) } }
        assertTrue(frames.first().all { it == 0f })
        assertTrue(frames.last().all { it == 1f })
        assertTrue(frames.all { row -> row.zipWithNext().all { (a, b) -> a >= b } })
        assertTrue(frames.zipWithNext().all { (a, b) -> a.indices.all { a[it] <= b[it] } })
    }

    @Test fun aRowsGuideLabelsExcludeItselfAndFollowItsAncestorPath() {
        val rows = plan.planSections("ee02").visiblePlanRows(emptyMap(), true, emptySet(), 10)
        fun labels(index: Int) = (0 until PLAN_LANES).mapNotNull { rows[index].parentAt(it)?.module?.title }
        assertTrue(labels(0).isEmpty())
        assertEquals(listOf("专业"), labels(1))
        assertEquals(listOf("专业", "实践"), labels(2))
        assertEquals(listOf("专业", "实践", "选修"), labels(3))
    }

    @Test fun deeperCoursesUseTheLastGuideForTheirClosestParent() {
        val deep = listOf(module("大类", children = plan))
        val rows = deep.planSections("ee01").visiblePlanRows(emptyMap(), true, emptySet(), 10)
        val course = rows.last()
        assertEquals(3, course.lanes)
        assertEquals("大类", course.parentAt(0)?.module?.title)
        assertEquals("专业", course.parentAt(1)?.module?.title)
        assertEquals("选修", course.parentAt(2)?.module?.title)
    }

    @Test fun titleFitsTheScreenWithoutSplittingCharacters() {
        assertEquals(listOf("课", "𠀀", "e\u0301"), verticalTitle("课 𠀀e\u0301", 3))
        assertEquals(listOf("通", "识", "…"), verticalTitle("通识必修", 3))
        assertTrue(verticalTitle("必修", 0).isEmpty())
        assertTrue(verticalTitle("  ", 4).isEmpty())
    }
}
