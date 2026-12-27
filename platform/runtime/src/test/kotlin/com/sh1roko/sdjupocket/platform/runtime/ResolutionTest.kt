package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.platform.api.*
import org.junit.Assert.*
import org.junit.Test

class ResolutionTest {
    private fun plan(vararg modules: PocketModule) = Registry(modules.toList()).resolve(emptySet())
    private val a = module("test.a", listOf(title))
    private val b = module("test.b", listOf(reader), listOf(title.need()))
    private val c = module("test.c", listOf(view), optional = listOf(title.need()))

    @Test fun registrationAndStableLayerOrderNeverInvokeFactories() {
        assertTrue(plan().order.isEmpty())
        val expected = plan(a, b, c)
        assertEquals(listOf("test.a", "test.b", "test.c"), expected.order)
        assertTrue(expected.diagnostics.isEmpty())
        repeat(30) { assertEquals(expected, plan(*listOf(a, b, c).shuffled().toTypedArray())) }
    }

    @Test fun versionComparisonIsNumericAndUpperBoundIsExcluded() {
        val minimum = Version(1, 1, 0)
        val range = VersionRange(minimum, v2)
        assertTrue(minimum in range && Version(1, 10, 0) in range)
        assertFalse(v2 in range)
        assertThrows(IllegalArgumentException::class.java) { Version(-1, 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { VersionRange(v1, v1) }
        val wrong = module("test.wrong", listOf(title.copy(version = v2)))
        val diagnostic = plan(wrong, b).diagnostics.single()
        assertEquals(Problem.INCOMPATIBLE, diagnostic.problem)
        assertEquals(listOf("test.b", "test.wrong"), diagnostic.path)
        assertEquals(v2, diagnostic.candidates.single().offer.version)
        assertEquals("test.a", plan(wrong, a, b).bindings.getValue("test.b").values.single().provider)
    }

    @Test fun missingAndAmbiguousAreFatalOnlyForRequiredEdges() {
        val other = module("test.other", listOf(title))
        val missing = plan(b, c)
        assertEquals(listOf("test.c"), missing.order)
        assertEquals(listOf(false, true), missing.diagnostics.map { it.optional })
        assertTrue(missing.diagnostics.all { it.problem == Problem.MISSING })
        val conflict = plan(a, b, c, other)
        assertEquals(conflict, plan(other, c, b, a))
        assertTrue(conflict.diagnostics.all { it.problem == Problem.AMBIGUOUS })
        assertFalse("test.b" in conflict.order)
        assertTrue(conflict.bindings.getValue("test.c").isEmpty())
    }

    @Test fun invalidMetadataCannotContaminateUnrelatedModules() {
        val bad = listOf(
            module("UPPER"), module("invalid"), module("test.dupe", listOf(title, title)),
            module("test.both", requires = listOf(title.need()), optional = listOf(title.need())),
            module("test.key", listOf(offer("bad key"))),
        )
        val result = plan(a, a, c, *bad.toTypedArray())
        assertEquals(listOf("test.c"), result.order)
        assertEquals(5, result.diagnostics.count { it.problem == Problem.INVALID })
        assertEquals(1, result.diagnostics.count { it.problem == Problem.DUPLICATE })
        val different = module("test.int", listOf(Offer(Key(title.key.id, Int::class), v1)))
        assertEquals(2, plan(a, different).diagnostics.count { it.problem == Problem.TYPE_CONFLICT })
        assertEquals(Problem.MISSING, plan(module("test.self", listOf(title), listOf(title.need()))).diagnostics.single().problem)
    }

    @Test fun strongCycleIsSeparatedFromBlockedDownstreamAndOptionalConsumers() {
        val cycle = module("test.a", listOf(title), listOf(reader.need()))
        val dependent = module("test.d", requires = listOf(title.need()))
        val result = plan(cycle, b, c, dependent)
        assertEquals(listOf("test.c"), result.order)
        val issues = result.diagnostics.associateBy { it.module }
        assertEquals(listOf("test.a", "test.b", "test.a"), issues.getValue("test.a").path)
        assertEquals(Problem.CYCLE, issues.getValue("test.b").problem)
        assertEquals(Problem.BLOCKED, issues.getValue("test.d").problem)
        assertTrue(issues.getValue("test.c").optional)
        assertEquals(result, plan(dependent, c, b, cycle))
    }

    @Test fun optionalCycleDropsTheSameEdgeRegardlessOfOrder() {
        val optionalA = module("test.a", listOf(title), optional = listOf(reader.need()))
        val optionalB = module("test.b", listOf(reader), optional = listOf(title.need()))
        val result = plan(optionalB, optionalA)
        assertEquals(result, plan(optionalA, optionalB))
        assertEquals(listOf("test.b", "test.a"), result.order)
        val issue = result.diagnostics.single()
        assertEquals("test.b", issue.module)
        assertTrue(issue.optional)
        assertEquals(Problem.CYCLE, issue.problem)
        assertEquals(listOf("test.a", "test.b"), plan(optionalA, b).order)
    }

    @Test fun scopeAndRegistrationSnapshotAreEnforced() {
        val offers = mutableListOf(title)
        val registry = Registry(listOf(module("test.a", offers), b))
        offers.clear()
        assertEquals(listOf("test.a", "test.b"), registry.resolve(emptySet()).order)
        val account = module("test.a", listOf(title), scope = Scope.ACCOUNT)
        assertEquals(Problem.SCOPE, plan(account, b).diagnostics.single().problem)
        assertEquals(Problem.MISSING, registry.resolve(setOf("test.a")).diagnostics.last().problem)
    }
}
