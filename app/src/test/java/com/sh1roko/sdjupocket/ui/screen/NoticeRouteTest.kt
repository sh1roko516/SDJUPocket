package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticeDirectory
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeDirectory
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.di.NoticeAdapter
import com.sh1roko.sdjupocket.di.NoticeBindings
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSource
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NoticeRouteTest {
    private val accounts = AccountLifetime()
    private val modules = ModuleStore(ModuleSnapshot(), {})
    private val opened = mutableListOf<String>()
    private var warnings = 0
    private val school = SdjuNoticeDirectory.categoryUrl(NoticeCategory.School)
    private val week = SdjuNoticeDirectory.categoryUrl(NoticeCategory.Week)

    private fun route(active: Boolean = true, directory: NoticeDirectory = SdjuNoticeDirectory): NoticeRoute {
        val adapter = NoticeAdapter(directory) { _, _ -> error("Links must never start a reader") }
        val services = NoticeBindings(
            accounts, modules, SchoolSources(SchoolSource(SchoolId.Sdju, adapter)).project { it },
            account = { error("Links must not read credentials") },
            index = { error("Links must not open the cache") },
        )
        return NoticeRoute(services.current(), active, { opened += it }, { warnings++ })
    }

    @Test fun detachedWindowCannotOpenQueuedLinksOrToasts() {
        val first = route()
        val other = route().window
        val old = first.window
        first.close()
        first.close()
        for (window in listOf(old, route(active = false).window)) {
            window.open(school)
            window.openCategory(NoticeCategory.Week)
            window.open("file:///not-an-article")
        }
        assertTrue(opened.isEmpty())
        assertEquals(0, warnings)
        other.open(school)
        other.openCategory(NoticeCategory.Week)
        other.open("file:///not-an-article")
        assertEquals(listOf(school, week), opened)
        assertEquals(1, warnings)
    }

    @Test fun oldLinksNeverReactivateAndAnUnrelatedToggleLeavesValidOnesAlone() = runBlocking {
        val old = route().window
        assertTrue(modules.setEnabled(Builtin.Clock, false, modules.current))
        old.open(school)
        assertEquals(listOf(school), opened)
        opened.clear()
        assertTrue(modules.setEnabled(Builtin.Notice, false, modules.current))
        old.open(school)
        assertTrue(modules.setEnabled(Builtin.Notice, true, modules.current))
        old.openCategory(NoticeCategory.Week)
        val second = route().window
        accounts.rotate(0) {}
        second.openCategory(NoticeCategory.School)
        second.open(week)
        assertTrue(opened.isEmpty())
        assertEquals(0, warnings)
        route().window.open(week)
        assertEquals(listOf(week), opened)
    }

    @Test fun rotationWhileCheckingAnAddressIsObservedBeforeDispatch() {
        val directory = object : NoticeDirectory by SdjuNoticeDirectory {
            override fun canOpen(address: String): Boolean {
                accounts.rotate(0) {}
                return true
            }
        }
        route(directory = directory).window.open(school)
        assertTrue(opened.isEmpty())
        assertEquals(0, warnings)
    }
}
