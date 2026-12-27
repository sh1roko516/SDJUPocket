package com.sh1roko.sdjupocket.features.notice

import com.sh1roko.sdjupocket.contracts.notice.Article
import com.sh1roko.sdjupocket.contracts.notice.Headline
import com.sh1roko.sdjupocket.contracts.notice.NoticeCapabilities
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeIndexStore
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.contracts.notice.PublicNoticeSource
import com.sh1roko.sdjupocket.platform.api.Descriptor
import com.sh1roko.sdjupocket.platform.api.Inputs
import com.sh1roko.sdjupocket.platform.api.ModuleSession
import com.sh1roko.sdjupocket.platform.api.Offer
import com.sh1roko.sdjupocket.platform.api.Outputs
import com.sh1roko.sdjupocket.platform.api.PocketModule
import com.sh1roko.sdjupocket.platform.api.Scope
import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime
import com.sh1roko.sdjupocket.platform.runtime.ModuleState
import com.sh1roko.sdjupocket.platform.runtime.Problem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The runtime belongs to the host. The feature itself sees only the API and typed notice contracts. */
class NoticeModuleIntegrationTest {
    private val keys = NoticeCapabilities

    private fun <T : Any> provider(id: String, offer: Offer<T>, factory: () -> T) = object : PocketModule {
        override val descriptor = Descriptor(id, offer.version, Scope.ACCOUNT, provides = listOf(offer))
        override fun create(inputs: Inputs) = object : ModuleSession {
            override suspend fun start(outputs: Outputs) = outputs.bind(offer, factory())
            override suspend fun stop() = Unit
        }
    }

    private fun index() = provider("fake.index", keys.indexStore) {
        object : NoticeIndexStore {
            private val lists = mutableMapOf<NoticeCategory, NoticeList>()
            override suspend fun read(category: NoticeCategory) = lists[category]
            override suspend fun write(category: NoticeCategory, list: NoticeList) {
                lists[category] = list
            }
        }
    }

    private class FixedSource(private val title: String) : PublicNoticeSource {
        var requests = 0
        override suspend fun list(category: NoticeCategory, cursor: String?): NoticeList {
            requests++
            return NoticeList(listOf(Headline(title, "", "https://example.org/item")), null, 100)
        }
        override suspend fun article(item: Headline) = Article(title, "", "<p>Test article</p>")
    }

    @Test fun onlyAssemblyChangesWhenSubstitutingTheSource() = runBlocking {
        for (title in listOf("Source A", "Source B")) {
            val fake = FixedSource(title)
            val public = provider("fake.public", keys.publicSource) { fake }
            val runtime = ModuleRuntime(listOf(NoticeModule(), public, index()))
            try {
                val account = runtime.app.child()
                assertEquals(ModuleState.IDLE, account.state(keys.MODULE_ID))
                assertEquals(ModuleState.IDLE, account.state("fake.public"))
                val reader = account.service(keys.MODULE_ID, keys.reader)
                assertNull(reader.snapshot(NoticeCategory.School))
                assertEquals(0, fake.requests)
                val row = reader.refresh(NoticeCategory.School).list.items.single()
                assertEquals(title, row.title)
                assertEquals(title, reader.article(NoticeCategory.School, row).heading)
                assertEquals(row, reader.snapshot(NoticeCategory.School)?.items?.single())
                assertTrue(runCatching { reader.refresh(NoticeCategory.Campus) }.exceptionOrNull() is NoticeError)
                assertEquals(1, fake.requests)
                account.close()
                assertTrue(runCatching { reader.refresh(NoticeCategory.Week) }.exceptionOrNull() is CancellationException)
                val returned = runtime.app.child().service(keys.MODULE_ID, keys.reader)
                assertNull(returned.snapshot(NoticeCategory.School))
            } finally {
                runtime.app.close()
            }
        }
    }

    @Test fun unavailableRequiredSourceIsReportedToTheHost() = runBlocking {
        val runtime = ModuleRuntime(listOf(NoticeModule(), index()))
        try {
            assertTrue(runtime.diagnostics.any {
                it.module == keys.MODULE_ID && it.need == keys.publicNeed && it.problem == Problem.MISSING && !it.optional
            })
            val account = runtime.app.child()
            val failure = runCatching { account.service(keys.MODULE_ID, keys.reader) }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals(ModuleState.IDLE, account.state("fake.index"))
        } finally {
            runtime.app.close()
        }
    }
}
