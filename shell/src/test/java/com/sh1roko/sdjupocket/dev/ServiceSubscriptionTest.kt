package com.sh1roko.sdjupocket.dev

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServiceSubscriptionTest {
    @get:Rule val dir = TemporaryFolder()
    private val shelf by lazy { ExtensionShelf(dir.root) }
    private val key = "schedule.workspace@1"
    private fun install(id: String): Entry {
        val file = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
        return shelf.install(file.inputStream().use(Preview::read)).byId.getValue(id)
    }

    private val owner by lazy { install("page.schedule") }
    private val workspace by lazy { install("schedule.service") }
    private val local by lazy { install("schedule.local") }
    private val title = ComputeResult.Text("""{"title":"概览","subtitle":"本地","rows":[]}""")
    private val call = """{"op":"call","capability":"schedule.workspace@1","payload":"{}"}"""

    private suspend fun configure(): Entry {
        val runtime = ServiceRuntime(shelf) { input, _, exchange ->
            if ("trial" in input.preferences.decodeToString()) {
                val capability = if (key in input.preferences.decodeToString()) key else "schedule.source@1"
                exchange("""{"op":"call","capability":"$capability","payload":"{}"}""".encodeToByteArray())
            }
            ComputeResult.Text("演示")
        }
        val service = workspace
        val source = local
        val consumer = owner
        suspend fun bind(root: Entry, capability: String, provider: Entry) {
            val request = SourceTrial(root, capability, provider, shelf.load().revision)
            shelf.acceptTrial(runtime.trial(request), false, actions = root == consumer)
        }
        bind(service, "schedule.source@1", source)
        bind(consumer, key, service)
        return consumer
    }

    @Test fun grantsAreIndependentAndDoNotReturnWhenAProviderIsReenabled() = runBlocking {
        configure()
        fun allow(surface: Surface, enabled: Boolean = true, lead: Int = 10) =
            shelf.setSurface(owner, surface, enabled, lead, shelf.load().revision)
        val widget = allow(Surface.WIDGET)
        assertTrue(widget.overview.isEmpty() && widget.surfaces.reminders.isEmpty())
        val active = allow(Surface.REMINDERS)
        val notice = active.surfaces.reminders.getValue(owner.digest)
        assertNotEquals(active.surfaces.widget?.scope, notice.scope)
        assertEquals(active.surfaces, ExtensionShelf(dir.root).load().surfaces)
        assertThrows(IllegalArgumentException::class.java) {
            shelf.setSurface(owner, Surface.REMINDERS, false, 5, widget.revision)
        }
        assertThrows(IllegalArgumentException::class.java) { allow(Surface.REMINDERS, lead = 11) }
        assertEquals(notice.copy(lead = 15), allow(Surface.REMINDERS, lead = 15).surfaces.reminders[owner.digest])
        enable()
        val disabled = allow(Surface.WIDGET, false)
        assertNull(disabled.surfaces.widget)
        assertEquals(1, disabled.overview.size)
        assertEquals(1, disabled.surfaces.reminders.size)
        assertNotEquals(widget.surfaces.widget?.ticket, allow(Surface.WIDGET).surfaces.widget?.ticket)
        shelf.toggle(local)
        shelf.toggle(local.copy(enabled = false))
        assertTrue(shelf.load().surfaces.empty)
        allow(Surface.WIDGET)
        allow(Surface.REMINDERS)
        shelf.useAccount("a")
        shelf.useAccount(null)
        assertTrue(shelf.load().surfaces.empty)
    }

    @Test fun backgroundSubscriptionsCannotRefreshOrBorrowAnOverviewGrant() = runBlocking {
        configure()
        enable()
        val preferences = mutableListOf<String>()
        val runtime = ServiceRuntime(shelf) { input, _, _ ->
            preferences.add(input.preferences.decodeToString())
            ComputeResult.Text("""{"events":[]}""")
        }
        val version = shelf.load().revision
        assertTrue(runtime.read(ServiceSubscription.Widget(owner, version)) is Reading.Failed)
        assertTrue(runtime.read(ServiceSubscription.Reminders(owner, version)) is Reading.Failed)
        val active = shelf.setSurface(owner, Surface.REMINDERS, true, 5, version)
        val reminders = ServiceSubscription.Reminders(owner, active.revision)
        assertTrue(runtime.read(reminders, refresh = true) is Reading.Failed)
        assertTrue(preferences.isEmpty())
        assertEquals(Reading.Ready(emptyList<ReminderEvent>()), runtime.read(reminders, now = 1234L))
        assertTrue(preferences.single().contains(REMINDERS_CAPABILITY))
        assertFalse(preferences.single().contains("refresh"))
        val late = ServiceRuntime(shelf) { _, _, _ ->
            shelf.setSurface(owner, Surface.REMINDERS, false, 5, active.revision)
            ComputeResult.Text("""{"events":[]}""")
        }
        assertTrue(late.read(reminders) is Reading.Failed)
        assertTrue(shelf.load().surfaces.empty)
    }

    private fun enable(): ServiceSubscription.Overview {
        val current = shelf.subscribe(owner, true, shelf.load().revision)
        return ServiceSubscription.Overview(owner, current.revision)
    }

    @Test fun consentRequiresSourcesAndDoesNotFollowAnotherProfileOrReinstall() = runBlocking {
        val item = owner
        assertThrows(IllegalArgumentException::class.java) { shelf.subscribe(item, true, shelf.load().revision) }
        configure()
        val subscription = enable()
        assertTrue(subscription.approved(ExtensionShelf(dir.root).load()))
        shelf.useAccount("a")
        assertTrue(shelf.load().overview.isEmpty())
        shelf.useAccount(null)
        assertTrue(shelf.load().overview.isEmpty())
        enable()
        shelf.toggle(local)
        shelf.toggle(local.copy(enabled = false))
        assertTrue(shelf.load().overview.isEmpty())
        enable()
        shelf.remove(owner.fileName, owner)
        install("page.schedule")
        assertTrue(shelf.load().overview.isEmpty())
    }

    @Test fun rootCannotWriteOrInvokeHostHooksEvenIfItCatchesTheRejection() = runBlocking {
        configure()
        val subscription = enable()
        for (request in listOf(
            """{"op":"set","key":"x","value":"a"}""",
            """{"op":"render","state":"","sections":[]}""",
            """{"op":"call","capability":"local.overview@1","payload":"{}"}""",
            """{"op":"call","capability":"local.reminders@1","payload":"{}"}""",
            """{"op":"call","capability":"local.backup@1","payload":"{}"}""",
            """{"op":"activation"}""",
            """{"op":"propose"}""",
        )) {
            val runtime = ServiceRuntime(shelf) { _, _, exchange ->
                exchange(request.encodeToByteArray())
                title
            }
            assertEquals(Reading.Failed(ComputeResult.Failure.SERVICE), runtime.read(subscription, refresh = true))
        }
    }

    @Test fun providerNeverReceivesActivationOrPersistsChanges() = runBlocking {
        configure()
        val subscription = enable()
        val runtime = ServiceRuntime(shelf) { input, depth, exchange ->
            if (depth == 0) {
                assertTrue(input.preferences.decodeToString().contains(""""kind":"subscription""""))
                exchange(call.encodeToByteArray())
            } else {
                val reply = exchange("""{"op":"activation"}""".encodeToByteArray()).decodeToString()
                assertTrue(reply.contains("none"))
                exchange("""{"op":"set","key":"test","value":"temporary"}""".encodeToByteArray())
            }
            title
        }
        assertTrue(runtime.read(subscription) is Reading.Ready)
        assertNull(ServiceStore(dir.root).begin().get(workspace.digest, "test"))
        val probe = ServiceRuntime(shelf) { _, depth, exchange ->
            if (depth == 0) {
                val response = exchange(call.dropLast(1).plus(""","cacheOnly":"1"}""").encodeToByteArray())
                assertTrue(response.decodeToString().contains("cache_miss"))
            }
            else exchange("""{"op":"set","key":"test","value":"no"}""".encodeToByteArray())
            title
        }
        assertTrue(probe.read(subscription) is Reading.Ready)
        assertNull(ServiceStore(dir.root).begin().get(workspace.digest, "test"))
    }

    @Test fun revokeWhileComputingRejectsTheLateResult() = runBlocking {
        configure()
        val subscription = enable()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runtime = ServiceRuntime(shelf) { _, _, _ ->
            started.complete(Unit)
            release.await()
            title
        }
        val pending = async { runtime.read(subscription) }
        withTimeout(3000) { started.await() }
        shelf.subscribe(owner, false, shelf.load().revision)
        release.complete(Unit)
        assertTrue(pending.await() is Reading.Failed)
        assertTrue(shelf.load().overview.isEmpty())
    }

    @Test fun visibleObserverUpdatesForLocalCommitsAndClearsOnSourceRevocation() = runBlocking {
        configure()
        val subscription = enable()
        var generation = 0
        val feed = SubscriptionFeed(subscription) { _, manual ->
            Reading.Ready(OverviewCard((++generation).toString(), if (manual) "刷新" else "自动", emptyList(), null, null))
        }
        val job = launch { feed.observe() }
        try {
            withTimeout(5000) {
                feed.state.first { it.data?.title == "1" }
                feed.refresh()
                feed.state.first { it.data?.subtitle == "刷新" }
                ServiceStore(dir.root).begin().apply { set(workspace.digest, "example", "value") }.commit()
                val latest = feed.state.first { it.data?.title == "3" }
                assertEquals("自动", latest.data?.subtitle)
                shelf.load().sourcePublished(local, local)
                feed.state.first { it.data?.title == "4" }
                shelf.reviseSources(owner, key, emptyList(), shelf.load().revision)
                feed.state.first { it.data == null }
                assertTrue(shelf.load().overview.isEmpty())
            }
        } finally {
            job.cancelAndJoin()
        }
    }
}
