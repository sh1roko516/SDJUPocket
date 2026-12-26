package com.sh1roko.sdjupocket.ui.screen.academic

import com.sh1roko.sdjupocket.data.remote.jwgl.Credits
import com.sh1roko.sdjupocket.data.remote.jwgl.PlanCourse
import com.sh1roko.sdjupocket.data.remote.jwgl.PlanModule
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

    @Test fun rowsStartClosedAndReverseOnTheSameCurve() {
        val frames = (0..100).map { step -> (0..12).map { planRowFraction(step / 100f, it) } }
        assertTrue(frames.first().all { it == 0f })
        assertTrue(frames.last().all { it == 1f })
        assertTrue(frames.all { row -> row.zipWithNext().all { (a, b) -> a >= b } })
        assertTrue(frames.zipWithNext().all { (a, b) -> a.indices.all { a[it] <= b[it] } })
    }
}
