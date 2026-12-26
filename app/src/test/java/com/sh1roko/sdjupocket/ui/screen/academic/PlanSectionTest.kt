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
}
