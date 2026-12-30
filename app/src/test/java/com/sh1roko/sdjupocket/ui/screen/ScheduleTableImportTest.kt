package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.platform.runtime.DelimitedTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleTableImportTest {
    private val semester = Semester.Legacy.copy(teachingWeeks = 1)
    private val first = semester.firstMonday
    private val row = "高数,$first,08:10,09:40"

    private fun preview(text: String) = DelimitedTable.read(text.byteInputStream()).let { table ->
        table.project(scheduleTableFields, table.suggest(scheduleTableFields), semester::tableLesson)
    }

    @Test fun acceptsMappedAliasesAndBothTermBoundaries() {
        val header = "课程名称,上课日期,上课时间,下课时间,教室"
        val table = preview("$header\n$row,A\n$row,A\n高数,${first.plusDays(6)},10:00,11:30,B")
        assertEquals(1, table.duplicates)
        assertEquals(listOf("A", "B"), table.records.map { it.place })
        assertEquals(first.plusDays(6), table.records.last().date)
        assertEquals("", preview("name,date,start,end\n$row").records.single().place)
    }

    @Test fun anyInvalidLessonRejectsTheWholeFileWithLineNumber() {
        for (bad in listOf(
            row.replace(first.toString(), first.minusDays(1).toString()),
            row.replace(first.toString(), first.plusWeeks(1).toString()),
            row.replace("09:40", "08:10"), row.replace("09:40", "07:55"),
        )) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                preview("课程,日期,开始,结束\n$row\n$bad")
            }
            assertTrue(error.message.orEmpty().contains("第 3 行"))
        }
    }
}
