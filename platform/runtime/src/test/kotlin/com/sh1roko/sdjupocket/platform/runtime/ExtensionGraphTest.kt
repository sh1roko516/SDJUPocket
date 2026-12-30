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
    private val selectable = service.copy(inputs = mapOf(source to "学习数据"))
    private val input = ServiceInput(service.id, source)

    @Test fun allGroupMembersMustBeReadyEvenWithIndependentAlternatives() {
        val merged = selectable.copy(sourceModes = mapOf(source to "multiple"))
        val second = adapter.copy(id = "demo.second")
        val spare = adapter.copy(id = "demo.spare")
        val installed = listOf(page, merged, spare, second, adapter)
        val groups = mapOf(input to listOf(adapter.id, second.id))
        assertTrue(ExtensionGraph.resolve(installed, groups = groups).values.all { it.ready })
        for (inactive in listOf(adapter, second)) {
            val off = ExtensionGraph.resolve(installed, setOf(inactive.id), groups = groups)
            assertFalse(off.getValue(page.id).ready)
            val blocked = off.getValue(merged.id)
            assertFalse(blocked.ready)
            assertTrue(blocked.issues.single().contains("已停用"))
            assertTrue(spare.id in blocked.providers.getValue(source))
        }
        val missing = ExtensionGraph.resolve(installed - second, groups = groups)
        assertFalse(missing.getValue(page.id).ready)
        assertTrue(missing.getValue(merged.id).issues.single().contains("已移除"))
        val repaired = mapOf(input to listOf(adapter.id, spare.id))
        assertTrue(ExtensionGraph.resolve(installed - second, groups = repaired).getValue(page.id).ready)
    }

    @Test fun oneRootedMemberCannotMaskACyclicIncompatibleOrReplacedMember() {
        val merged = selectable.copy(sourceModes = mapOf(source to "multiple"))
        val loop = adapter.copy(id = "demo.loop", requires = listOf(read))
        val newer = adapter.copy(id = "demo.newer", provides = listOf("campus.study.source@2"))
        val installed = listOf(page, loop, adapter, newer, merged)
        for (member in listOf(loop.id, newer.id, "")) {
            val groups = mapOf(input to listOf(adapter.id, member))
            val result = ExtensionGraph.resolve(installed, groups = groups)
            assertFalse(result.getValue(page.id).ready)
            val blocked = result.getValue(merged.id)
            assertFalse(blocked.ready)
            assertTrue(blocked.issues.single().contains("学习数据"))
            assertEquals(listOf(adapter.id), blocked.providers[source])
        }
    }

    @Test fun queriesRequireTheSelectedAdapterToAdvertiseTheExactSessionVersion() {
        val consumer = page.copy(
            requires = emptyList(), dependencies = mapOf(adapter.id to "1.0.0"),
            permissions = listOf("school.query"), execution = "service@1",
            requests = listOf(SessionRequest(adapter.id, source, "demo.read")),
        )
        val other = adapter.copy(id = "another.adapter")
        val newer = adapter.copy(provides = listOf("campus.study.source@2"))
        val mismatch = ExtensionGraph.resolve(listOf(consumer, newer, other)).getValue(consumer.id)
        assertFalse(mismatch.ready)
        assertTrue(mismatch.issues.single().contains(source))
        val installed = listOf(consumer, adapter, other)
        assertTrue(ExtensionGraph.resolve(installed).getValue(consumer.id).ready)
        assertFalse(ExtensionGraph.resolve(installed, setOf(adapter.id)).getValue(consumer.id).ready)
    }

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

    @Test fun disabledBindingBlocksOnlyItsConsumerAndDownstreamUntilReselectedOrCleared() {
        val alternative = adapter.copy(id = "demo.alternative")
        val other = selectable.copy(id = "demo.other", provides = emptyList())
        val installed = listOf(adapter, alternative, selectable, page, other)
        val selected = mapOf(input to adapter.id)
        val all = ExtensionGraph.resolve(installed, selections = selected)
        assertEquals(listOf(adapter.id, alternative.id), all.getValue(service.id).providers[source])
        val off = setOf(adapter.id)
        val result = ExtensionGraph.resolve(installed, off, selected)
        val blocked = result.getValue(service.id)
        assertFalse(blocked.ready)
        assertTrue(blocked.issues.single().contains("已停用"))
        assertFalse(result.getValue(page.id).ready)
        assertTrue(result.getValue(other.id).ready)
        assertEquals(listOf(alternative.id), blocked.providers[source])
        assertTrue(ExtensionGraph.resolve(installed, off, mapOf(input to alternative.id)).getValue(page.id).ready)
        assertTrue(ExtensionGraph.resolve(installed, off).getValue(page.id).ready)
    }

    @Test fun staleOrIncompatibleBindingsDoNotSilentlyFallback() {
        val newer = adapter.copy(id = "demo.newer", provides = listOf("campus.study.source@2"))
        val blocked = adapter.copy(id = "demo.broken", dependencies = mapOf("demo.missing" to "1.0.0"))
        for (id in listOf("", "demo.removed", newer.id, blocked.id)) {
            val result = ExtensionGraph.resolve(
                listOf(selectable, adapter, newer, blocked), selections = mapOf(input to id),
            ).getValue(service.id)
            assertFalse(result.ready)
            assertTrue(result.issues.single().contains("学习数据"))
            assertEquals(listOf(adapter.id), result.providers[source])
        }
    }

    @Test fun bindingIntoLoopRejectsCyclicOfferButKeepsRootedReplacement() {
        val cyclic = adapter.copy(id = "demo.cyclic", requires = listOf(read))
        val installed = listOf(cyclic, selectable, adapter)
        val result = ExtensionGraph.resolve(installed, selections = mapOf(input to cyclic.id))
        assertFalse(result.getValue(cyclic.id).ready)
        val blocked = result.getValue(service.id)
        assertFalse(blocked.ready)
        assertTrue(blocked.issues.single().contains("循环"))
        assertEquals(listOf(adapter.id), blocked.providers[source])
        val repaired = ExtensionGraph.resolve(installed, selections = mapOf(input to adapter.id))
        assertTrue(repaired.values.all { it.ready })
        assertEquals(listOf(adapter.id), repaired.getValue(service.id).providers[source])
    }

    @Test fun providerCanFulfilSeveralBoundInputsAndAnExplicitDependencyAtOnce() {
        val second = "campus.study.notes@1"
        val provider = adapter.copy(provides = listOf(source, second))
        val consumer = selectable.copy(
            inputs = mapOf(source to "学习数据", second to "笔记"),
            requires = listOf(source, second),
            dependencies = mapOf(adapter.id to "1.0.0"),
        )
        val choices = mapOf(input to adapter.id, ServiceInput(consumer.id, second) to adapter.id)
        assertTrue(ExtensionGraph.resolve(listOf(provider, consumer), selections = choices).values.all { it.ready })
    }

    @Test fun undeclaredSelectionsCannotConstrainLegacyRequirementsOrPackageDependencies() {
        val consumer = service.copy(dependencies = mapOf(adapter.id to "1.0.0"))
        val stale = mapOf(input to "", ServiceInput(service.id, adapter.id) to "")
        assertTrue(ExtensionGraph.resolve(listOf(consumer, adapter), selections = stale).values.all { it.ready })
    }
}
