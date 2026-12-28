package com.sh1roko.sdjupocket.platform.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeContributionsTest {
    private val version = Version(1, 0, 0)
    private val offer = Offer(Key("sample.read", Runnable::class), version)

    private fun module(scope: Scope) = object : PocketModule {
        override val descriptor = Descriptor("sample.module", version, scope, provides = listOf(offer))
        override fun create(inputs: Inputs): ModuleSession = error("Catalog must not create a session")
    }

    private val reader = AccountReader(module(Scope.ACCOUNT), offer, "示例")

    @Test fun registrationUsesTheDeclaredServiceWithoutStartingIt() {
        val module = module(Scope.ACCOUNT)
        val registered = AccountReader(module, offer, "示例服务")
        assertSame(module, registered.module)
        assertSame(offer, registered.offer)
        for (scope in listOf(Scope.APP, Scope.INSTANCE)) {
            assertThrows(IllegalArgumentException::class.java) { AccountReader(module(scope), offer, "错层") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            AccountReader(module, offer.copy(version = Version(2, 0, 0)), "错版")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AccountReader(module, Offer(Key(offer.key.id, CharSequence::class), version), "错型")
        }
    }

    @Test fun pageMetadataDoesNotEvaluateIconsOrContent() {
        var draws = 0
        val page = ReaderPage(reader, "today", "今日", "示例", 10, { ++draws }, "open-today") { ++draws }
        assertSame(reader, page.reader)
        assertEquals("today", page.key)
        assertEquals("open-today", page.action)
        assertEquals(0, draws)
        assertEquals(1, page.icon())
        assertEquals(2, page.content())
    }

    @Test fun localPageAndActionKeysCannotClaimAnotherOwnerOrEachOther() {
        for ((key, action) in listOf(
            "" to null, "bad/key" to null, "a..b" to "x", "today" to "host.core/open",
            "today" to "today", "today" to "entry.today", "today" to "open ", "today" to "x".repeat(83),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                ReaderPage(reader, key, "标题", "", 0, { Unit }, action) { Unit }
            }
        }
    }
}
