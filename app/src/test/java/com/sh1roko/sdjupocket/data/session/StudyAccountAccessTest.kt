package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StudyAccountAccessTest {
    @Test fun staleWindowCannotReleaseAnotherWindowsWebProfile() {
        val gate = StudyBrowserGate()
        val first = Any()
        val second = Any()
        assertTrue(gate.acquire(first))
        assertFalse(gate.acquire(second))
        gate.release(first)
        assertTrue(gate.acquire(second))
        gate.release(first)
        assertTrue(gate.owns(second))
        assertFalse(gate.owns(first))
    }

    @Test fun delayedCookieCleanupOwnsTheGateAndCannotReleaseANewerWindow() {
        val gate = StudyBrowserGate()
        val first = Any()
        val second = Any()
        lateinit var finish: () -> Unit
        assertTrue(gate.acquire(first))
        gate.clear(first) { finish = it }
        gate.release(first)
        assertFalse(gate.acquire(second))
        finish()
        assertTrue(gate.acquire(second))
        finish()
        assertTrue(gate.owns(second))
        gate.clear(second) { throw IllegalStateException("WebView unavailable") }
        assertTrue(gate.acquire(first))
    }

    @Test fun obsoleteLoginCannotPublishAfterModuleOrCampusChanges() = runBlocking {
        val accounts = AccountLifetime()
        val modules = ModuleStore(ModuleSnapshot(), {})
        val callback = StudyAccountAccess(accounts, modules, 0L)
        assertTrue(callback.commit { true })
        assertTrue(modules.setEnabled(Builtin.Study, false, modules.current))
        assertFalse(callback.commit { error("obsolete login") })
        // Host account management remains available even when study queries are disabled.
        val disabled = StudyAccountAccess(accounts, modules, 0L)
        assertTrue(disabled.commit { true })
        assertTrue(modules.setEnabled(Builtin.Study, true, modules.current))
        assertFalse(disabled.commit { error("outdated callback") })
        assertFalse(callback.commit { error("obsolete login after re-enable") })
        val current = StudyAccountAccess(accounts, modules, 0L)
        accounts.rotate(0L) {}
        assertFalse(current.commit { error("previous owner") })
    }
}
