package com.sh1roko.sdjupocket.data.session

import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleRecoveryTest {
    @Test fun unreadableOrMalformedSnapshotsStartWithOnlyTheHost() {
        val missing = ModuleStore.load({ false }) { throw FileNotFoundException() }
        assertTrue(missing.enabled(Builtin.Academic))
        val cases = listOf(
            ModuleStore.load({ true }) { throw FileNotFoundException() },
            ModuleStore.load({ true }) { byteArrayOf(0xc3.toByte(), 0x42) },
            ModuleStore.load({ true }) { ByteArray(16 * 1024 + 1) },
            ModuleStore.load({ true }) { "v1".toByteArray() },
        )
        cases.forEach { snapshot ->
            assertEquals(listOf(Builtin.Host), Builtin.entries.filter(snapshot::enabled))
        }
    }

    @Test fun restoringDependenciesAndReturningToTheSameAccountNeverReadmitsOldWork() = runBlocking {
        val disabled = Builtin.entries.filterNot { it == Builtin.Host }.map { it.id }.toSet()
        var disk = ModuleStore.encode(disabled + "future.optional")
        val modules = ModuleStore(ModuleStore.decode(disk), { disk = ModuleStore.encode(it) })
        val accounts = AccountLifetime()
        val week = "official.schedule.view/week"
        val plan = WorkspaceState.migrate().active.copy(start = week)
        val writes = mutableListOf<String>()
        fun request() = AccountOperation(accounts, modules, Builtin.ScheduleView)
        fun deliver(request: AccountOperation, result: String) {
            request.commit(coroutineContext) { writes += result }
        }

        assertEquals(listOf(Workspace.HOME, Workspace.MORE), plan.availableTabs(modules.current))
        assertEquals(Workspace.HOME, plan.safeStart(modules.current))
        assertThrows(CancellationException::class.java) { request() }
        assertTrue(modules.setEnabled(Builtin.ScheduleView, true, modules.current))
        val first = request()
        assertTrue(modules.setEnabled(Builtin.ScheduleData, false, modules.current))
        assertEquals(Workspace.HOME, plan.safeStart(modules.current))
        assertTrue(modules.setEnabled(Builtin.ScheduleData, true, modules.current))
        assertThrows(CancellationException::class.java) { deliver(first, "before disable") }

        val second = request()
        val other = accounts.rotate(accounts.generation) {}
        val pending = request()
        accounts.rotate(other) {}
        assertThrows(CancellationException::class.java) { deliver(second, "old A") }
        assertThrows(CancellationException::class.java) { deliver(pending, "B") }
        deliver(request(), "new A")
        assertEquals(listOf("new A"), writes)

        val restored = ModuleStore.decode(disk)
        assertEquals(week, plan.safeStart(restored))
        assertTrue("future.optional" in restored.disabled)
        assertFalse(restored.enabled(Builtin.Academic))
    }
}
