package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.platform.runtime.ProviderCatalog.Entry
import com.sh1roko.sdjupocket.platform.api.ProviderPlan
import org.junit.Assert.*
import org.junit.Test

class ProviderCatalogTest {
    private val local = Entry("local", Any())
    private val remote = Entry("remote", Any(), "服务暂停")

    @Test fun freezesDisplayOrderAndResolvesTheRequestedId() {
        val registrations = mutableListOf(remote, local)
        val catalog = ProviderCatalog(registrations)
        registrations.clear()
        assertEquals(listOf(remote, local), catalog.entries)
        assertSame(local.provider, catalog.requireAvailable("local"))
        assertThrows(UnsupportedOperationException::class.java) {
            (catalog.entries as MutableList<*>).clear()
        }
    }

    @Test fun unavailableAndUnknownSelectionsNeverFallBack() {
        val catalog = ProviderCatalog(listOf(local, remote))
        assertSame(remote, catalog["remote"])
        val error = assertThrows(IllegalArgumentException::class.java) { catalog.requireAvailable("remote") }
        assertEquals(remote.unavailable, error.message)
        assertNull(catalog["missing"])
        assertThrows(IllegalArgumentException::class.java) { catalog.requireAvailable("missing") }
    }

    @Test fun resolvesOnlySelectedProvidersInPlanOrder() {
        val other = Entry("other", Any())
        val catalog = ProviderCatalog(listOf(local, remote, other))
        assertEquals(listOf(other.provider, local.provider),
            catalog.resolve(ProviderPlan(listOf("other", "local"))).map { it.value })
        assertThrows(IllegalArgumentException::class.java) {
            catalog.resolve(ProviderPlan(listOf("local", "remote")))
        }
    }

    @Test fun rejectsEmptyAmbiguousAndUnexplainedRegistrations() {
        assertThrows(IllegalArgumentException::class.java) { ProviderCatalog<String, Any>(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { ProviderCatalog(listOf(local, remote.copy(id = local.id))) }
        assertThrows(IllegalArgumentException::class.java) { ProviderCatalog(listOf(remote.copy(unavailable = "  "))) }
    }
}
