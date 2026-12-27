package com.sh1roko.sdjupocket.di

import android.content.Context
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.NoticeCache
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.remote.notices.CampusNotices
import com.sh1roko.sdjupocket.data.remote.notices.NoticeIndexAdapter
import com.sh1roko.sdjupocket.data.remote.notices.NoticeWeb
import com.sh1roko.sdjupocket.data.remote.notices.PublicNotices
import com.sh1roko.sdjupocket.features.notice.NoticeModule
import com.sh1roko.sdjupocket.features.notice.NoticeViewModel
import com.sh1roko.sdjupocket.platform.api.*
import com.sh1roko.sdjupocket.platform.runtime.ModuleRuntime
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** A single graph captures one account generation, including resources opened by WebView threads. */
internal fun noticeModel(
    context: Context,
    session: SessionStore,
    credentials: CredentialStore,
    campusEnabled: Boolean = true,
): NoticeViewModel {
    val accounts = session.accounts
    val generation = session.generation
    val modules = ModuleStore.get(context)
    val active = AtomicBoolean(true)
    fun checkAccess() {
        accounts.check(generation)
        if (!active.get() || !modules.current.enabled(Builtin.Notice)) {
            throw CancellationException("资讯通知已停用")
        }
    }
    val web by lazy {
        NoticeWeb(session, credentials, generation, campusEnabled, ::checkAccess) { commit ->
            modules.withSnapshot { commit() }
        }
    }
    val host = NoticeHost(
        publicSource = { PublicNotices(web) },
        campusSource = if (campusEnabled) ({ CampusNotices(web) }) else null,
        index = { NoticeIndexAdapter(NoticeCache(context, web.owner), web) },
        checkOwner = ::checkAccess,
    )
    fun revoke() {
        active.set(false)
        host.close()
    }
    val registration = modules.watch(Builtin.Notice, ::revoke)
    val subscription = try {
        accounts.scope(generation).coroutineContext.job.invokeOnCompletion {
            registration.close()
            revoke()
        }
    } catch (_: CancellationException) {
        registration.close()
        revoke()
        null
    }
    return NoticeViewModel(host) {
        subscription?.dispose()
        registration.close()
        revoke()
    }
}

internal class NoticeHost(
    publicSource: () -> PublicNoticeSource,
    campusSource: (() -> CampusNoticeSource)?,
    index: () -> NoticeIndexStore,
    private val checkOwner: () -> Unit,
) : NoticeReaderService, AutoCloseable {
    private val closed = AtomicBoolean()
    private val runtime = ModuleRuntime(buildList {
        add(NoticeModule())
        add(provider(NoticeCapabilities.publicSource, publicSource))
        add(provider(NoticeCapabilities.indexStore, index))
        if (campusSource != null) add(provider(NoticeCapabilities.campusSource, campusSource))
    })
    private val account = runtime.app.child()

    private fun checkActive() {
        if (closed.get()) throw CancellationException("资讯服务已关闭")
        checkOwner()
    }

    private suspend fun <T> read(block: suspend NoticeReaderService.() -> T): T {
        checkActive()
        try {
            val service = account.service(NoticeCapabilities.MODULE_ID, NoticeCapabilities.reader)
            checkActive()
            return service.block()
        } finally {
            checkActive()
        }
    }

    override suspend fun snapshot(category: NoticeCategory) = read { snapshot(category) }
    override suspend fun refresh(category: NoticeCategory, previous: NoticeList?) = read { refresh(category, previous) }
    override suspend fun article(category: NoticeCategory, item: Headline): Article {
        val article = read { article(category, item) }
        return article.copy(
            pdf = article.pdf?.guard(),
            images = article.images.mapValues { it.value.guard() },
        )
    }

    // Revoke handles synchronously, even before runtime shutdown reaches the service.
    private fun NoticeResource.guard() = NoticeResource {
        checkActive()
        try {
            this@guard.read()
        } finally {
            checkActive()
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            // ViewModel cleanup runs after its scope is cancelled. Runtime shutdown is bounded and idempotent.
            CoroutineScope(Dispatchers.Default).launch { runtime.app.close() }
        }
    }
}

private fun <T : Any> provider(offer: Offer<T>, factory: () -> T) = object : PocketModule {
    override val descriptor = Descriptor(
        id = "host." + offer.key.id, version = offer.version, scope = Scope.ACCOUNT, provides = listOf(offer),
    )

    override fun create(inputs: Inputs) = object : ModuleSession {
        override suspend fun start(outputs: Outputs) = outputs.bind(offer, factory())
        override suspend fun stop() = Unit
    }
}
