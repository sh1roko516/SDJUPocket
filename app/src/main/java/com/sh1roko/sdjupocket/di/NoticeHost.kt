package com.sh1roko.sdjupocket.di

import android.content.Context
import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuCampusNotices
import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuPublicNotices
import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.NoticeCache
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.mapping.NoticeIndexAdapter
import com.sh1roko.sdjupocket.data.remote.notices.NoticeWeb
import com.sh1roko.sdjupocket.features.notice.NoticeCapabilities
import com.sh1roko.sdjupocket.features.notice.NoticeModule
import com.sh1roko.sdjupocket.features.notice.NoticeViewModel
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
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
    directory: NoticeDirectory,
    campusEnabled: Boolean = true,
): NoticeViewModel {
    val accounts = session.accounts
    val generation = session.generation
    val owner = session.loginName
    val modules = ModuleStore.get(context)
    val active = AtomicBoolean(true)
    fun checkAccess() {
        accounts.check(generation)
        if (owner.isBlank() || owner != session.loginName) throw CancellationException("校园账号已变更")
        if (!active.get() || !modules.current.enabled(Builtin.Notice)) {
            throw CancellationException("资讯通知已停用")
        }
    }
    val web by lazy {
        NoticeWeb(session, credentials, generation, campusEnabled, ::checkAccess)
    }
    val host = NoticeHost(
        publicSource = { SdjuPublicNotices(web) },
        campusSource = if (campusEnabled) ({ SdjuCampusNotices(web) }) else null,
        index = {
            NoticeIndexAdapter(NoticeCache(context, owner), directory, ::checkAccess) { write ->
                accounts.commit(generation) { modules.withSnapshot { write() } }
            }
        },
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
    private val runtime = assembleModules(buildList {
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
