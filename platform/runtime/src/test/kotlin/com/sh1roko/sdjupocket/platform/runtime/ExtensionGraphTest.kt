package com.sh1roko.sdjupocket.platform.runtime

import org.junit.Assert.*
import org.junit.Test

class ExtensionGraphTest {
    private val source = "campus.study.source@1"
    private val read = "campus.study.read@1"
    private val adapter = ExtensionSpec(
        "demo.adapter", "适配器", "1.10.0", listOf(source), emptyList(), emptyMap(), listOf("network.read"),
    )
    private val service = adapter.copy(
        id = "demo.service", provides = listOf(read), requires = listOf(source),
    )
    private val page = adapter.copy(
        id = "demo.view", provides = emptyList(), requires = listOf(read), permissions = emptyList(),
    )

    @Test fun reverseInstallOrderPropagatesEnableAndDisableWithoutRetainingState() {
        val installed = listOf(page, service, adapter)
        val off = ExtensionGraph.resolve(installed, setOf(adapter.id))
        assertTrue(off.values.all { !it.ready && it.issues.isNotEmpty() })
        assertTrue(off.getValue(service.id).issues.single().contains("已停用"))
        assertEquals(emptyList<String>(), off.getValue(page.id).providers[read])

        val on = ExtensionGraph.resolve(installed)
        assertTrue(on.values.all { it.ready && it.issues.isEmpty() })
        assertEquals(listOf(service.id), on.getValue(page.id).providers[read])
        assertEquals(listOf(adapter.id), on.getValue(service.id).providers[source])
    }

    @Test fun dependencyMinimumIsNumericAndIndependentOfOtherAvailableProviders() {
        val alternative = adapter.copy(id = "demo.other")
        fun resolve(minimum: String, vararg others: ExtensionSpec) = ExtensionGraph.resolve(
            listOf(page, service.copy(dependencies = mapOf(adapter.id to minimum)), alternative) + others,
        )
        for (minimum in listOf("1.9.99", "1.10.0")) {
            assertTrue(resolve(minimum, adapter).getValue(page.id).ready)
        }
        val old = resolve("1.10.1", adapter)
        assertTrue(old.getValue(service.id).issues.single().contains("1.10.1"))
        assertFalse(old.getValue(page.id).ready)
        assertTrue(resolve("1.0.0").getValue(service.id).issues.single().contains("缺少插件"))
    }

    @Test fun candidatesPreserveDisplayOrderAndRespectCapabilityMajor() {
        val other = adapter.copy(id = "demo.other")
        val newer = adapter.copy(id = "demo.newer", provides = listOf("campus.study.source@2"))
        val result = ExtensionGraph.resolve(listOf(other, service, newer, adapter)).getValue(service.id)
        assertEquals(listOf(other.id, adapter.id), result.providers[source])
        assertFalse(ExtensionGraph.resolve(listOf(service, newer)).getValue(service.id).ready)
    }

    @Test fun guardedCycleCannotSupplyItsOwnFallback() {
        val loop = adapter.copy(id = "demo.loop", dependencies = mapOf(page.id to "1.0.0"))
        val chain = listOf(page, service, loop)
        assertTrue(ExtensionGraph.resolve(chain).values.all { !it.ready && it.issues.isNotEmpty() })
        val broken = ExtensionGraph.resolve(chain + adapter)
        assertTrue(broken.values.all { it.ready })
        assertEquals(listOf(adapter.id), broken.getValue(service.id).providers[source])
    }

    @Test fun selfSupplyAndSelfDependencyCannotStart() {
        val self = adapter.copy(requires = listOf(source))
        val blocked = ExtensionGraph.resolve(listOf(self)).getValue(self.id)
        assertFalse(blocked.ready)
        assertTrue(blocked.providers.getValue(source).isEmpty())
        val explicit = adapter.copy(dependencies = mapOf(adapter.id to "1.0.0"))
        assertFalse(ExtensionGraph.resolve(listOf(explicit)).getValue(explicit.id).ready)
    }

    @Test fun duplicateIdsAreInvalidEvenWhenDisabled() {
        assertThrows(IllegalArgumentException::class.java) {
            ExtensionGraph.resolve(listOf(adapter, adapter.copy(version = "2.0.0")), setOf(adapter.id))
        }
    }
}
