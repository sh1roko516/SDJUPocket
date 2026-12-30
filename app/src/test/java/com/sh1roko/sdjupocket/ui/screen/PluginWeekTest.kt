package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleWindow
import com.sh1roko.sdjupocket.extensions.*
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class PluginWeekTest {
    private val today = WeekDisplay.example.today
    private val grants = setOf(PluginCodec.WEEK_READ, PluginCodec.ASSIGNMENTS_READ)
    private val settings = PluginSettings(1, listOf(SettingField("show", SettingKind.Toggle, "显示", "off")))
    private val card = PluginCard("demo.week/week", "本周", PluginNode.Group(listOf(
        PluginNode.IfSetting("show", "on", listOf(PluginNode.ScheduleWeek)),
        PluginNode.NextAssignment,
    )), settings)
    private val pkg = PluginPackage("demo.week", "本周", "1.0.0", "example", grants, listOf(card), "digest", 6, 6)
    private val plugin = InstalledPlugin(pkg, true, grants, false)
    private fun CardBinding.shown() = configured(SavedCardPreferences(
        install.settingsOrigin, settings.save(mapOf("show" to "on")),
    ))

    @Test fun androidMatchesSdkForEveryDayAndExposedField() {
        val cases = javaClass.getResourceAsStream("/api6/schedule-week.json")!!.bufferedReader().use { JSONArray(it.readText()) }
        assertTrue(cases.length() >= 3)
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            val expected = case.getJSONArray("expected")
            val actual = projectWeek(LocalDate.parse(case.getString("today"))) { date ->
                val rows = case.getJSONObject("days").optJSONArray(date.toString())
                val entries = rows?.let {
                    List(it.length()) { i ->
                        val row = it.getJSONObject(i)
                        ScheduleEntry(date.toString(), row.getString("name"), row.getString("place"),
                            row.getString("start"), row.getString("end"), 1, 1,
                            teacher = "私密", note = "私密", originalName = "私密", customId = "私密")
                    }.sortedBy { lesson -> lesson.startTime }
                }
                projectDay(date, entries)
            }
            assertEquals(7, actual.days.size)
            actual.days.forEachIndexed { i, day ->
                val row = expected.getJSONObject(i)
                assertEquals(row.getString("date"), day.date.toString())
                assertEquals(row.getBoolean("known"), day.known)
                assertEquals(row.getInt("omitted"), day.omitted)
                val items = row.getJSONArray("items")
                assertEquals(items.length(), day.items.size)
                day.items.forEachIndexed { j, item ->
                    val data = items.getJSONObject(j)
                    assertEquals(listOf("name", "place", "start", "end").map { data.getString(it) },
                        listOf(item.name, item.place, item.start, item.end))
                }
            }
        }
        assertTrue(ScheduleWindow(emptyMap()).displayWeek(today).days.none { it.known })
    }

    @Test fun onlyTheVisibleGrantedNodeCanRequestThisWeek() = runBlocking {
        var reads = 0
        val modules = ModuleSnapshot()
        fun surface(installed: InstalledPlugin) = PluginSurface(PluginState(listOf(installed)), { modules }, week = {
            assertEquals(today, it)
            reads++
            WeekDisplay.example
        }) { true }
        val active = surface(plugin)
        val hidden = active.cards.getValue(card.id)
        assertNull(active.weekDisplay(hidden, modules, today))
        assertNull(active.weekDisplay(CardBinding(plugin, card).shown(), modules, today))
        for (other in listOf(
            plugin.copy(pkg = pkg.copy(permissions = setOf(PluginCodec.COURSE_READ)),
                grants = setOf(PluginCodec.COURSE_READ)),
            plugin.copy(pkg = pkg.copy(apiMin = 5)),
        )) {
            val blocked = surface(other)
            assertNull(blocked.weekDisplay(blocked.cards.getValue(card.id).shown(), modules, today))
        }
        assertEquals(0, reads)
        assertFalse(active.readsCourse(hidden.shown(), modules))
        assertSame(WeekDisplay.example, active.weekDisplay(hidden.shown(), modules, today))
        assertEquals(1, reads)
    }

    @Test fun readsCannotSurviveReplacementAndIndependentGrantsDoNotShareSnapshots() = runBlocking {
        var modules = ModuleSnapshot()
        var current = true
        var afterRead = {}
        val surface = PluginSurface(PluginState(listOf(plugin)), { modules }, week = {
            afterRead()
            WeekDisplay.example
        }) { current }
        val row = surface.cards.getValue(card.id).shown()
        val week = surface.access(row, modules, PluginCapability.Week).capture(WeekDisplay.example)!!
        var revision = 1
        val homework = surface.access(row, modules, PluginCapability.Assignments).restrictedTo { revision == 1 }
            .capture("作业")!!
        assertNull(homework.valueFor(PluginCapability.Week))
        assertEquals("作业", homework.valueFor(PluginCapability.Assignments))
        afterRead = { modules = modules.changed(Builtin.ScheduleData, false).changed(Builtin.ScheduleData, true) }
        assertNull(surface.weekDisplay(row, modules, today))
        assertNull(week.valueFor(PluginCapability.Week))
        assertEquals("作业", homework.valueFor(PluginCapability.Assignments))
        revision++
        assertNull(homework.valueFor(PluginCapability.Assignments))
        val fresh = surface.access(row, modules, PluginCapability.Week).capture(WeekDisplay.example)!!
        afterRead = { current = false }
        assertNull(surface.weekDisplay(row, modules, today))
        assertNull(fresh.valueFor(PluginCapability.Week))
    }
}
