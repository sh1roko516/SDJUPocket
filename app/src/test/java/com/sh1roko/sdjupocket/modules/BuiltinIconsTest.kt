package com.sh1roko.sdjupocket.modules

import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import org.junit.Assert.assertEquals
import org.junit.Test
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.*

class BuiltinIconsTest {
    @Test fun visibleRowsRetainTheirOwnIconsEvenWhenTheyShareTheSameOwner() {
        val rows = ModuleSnapshot().more.values.flatten()
        val expected = mapOf(
            Destination.ExamsAndGrades to MiuixIcons.Notes,
            Destination.TrainingPlan to TabStudyIcon,
            Destination.Notices to MiuixIcons.Info,
            Destination.Seats to TabScheduleIcon,
            Destination.Electricity to ElectricityIcon,
            Destination.Card to MiuixIcons.BankCards,
            Destination.CampusMap to MiuixIcons.Location,
            Destination.Station to MiuixIcons.Store,
            Destination.Appearance to MiuixIcons.Theme,
            Destination.OverviewSettings to TabOverviewIcon,
            Destination.Modules to MiuixIcons.Settings,
            Destination.Plugins to MiuixIcons.Link,
            Destination.Reminders to MiuixIcons.Alarm,
            Destination.Widgets to MiuixIcons.GridView,
            Destination.Account to MiuixIcons.ContactsCircle,
            Destination.Backup to MiuixIcons.Backup,
            Destination.Security to MiuixIcons.Lock,
            Destination.About to MiuixIcons.Info,
        )
        for (row in rows) assertEquals(row.id, expected[row.destination], row.icon())
        assertEquals(MiuixIcons.GridView, Builtin.Seats.icon())
        assertEquals(MiuixIcons.Info, Builtin.Notice.icon())
        assertEquals(MiuixIcons.Notes, Builtin.Academic.icon())
    }
}
