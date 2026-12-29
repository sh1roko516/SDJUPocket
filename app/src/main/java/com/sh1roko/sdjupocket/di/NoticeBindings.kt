package com.sh1roko.sdjupocket.di

import android.content.Context
import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuCampusNotices
import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuNoticeDirectory
import com.sh1roko.sdjupocket.adapters.sdju.notice.SdjuPublicNotices
import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.NoticeCache
import com.sh1roko.sdjupocket.data.local.NoticeIndexOwner
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.data.mapping.NoticeIndexAdapter
import com.sh1roko.sdjupocket.data.remote.notices.NoticeWeb
import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.data.session.AccountOperation
import com.sh1roko.sdjupocket.features.notice.NoticeRegistration
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSource
import com.sh1roko.sdjupocket.school.SchoolSources
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** Directory, source factories and authentication policy travel together. No global credential API. */
internal class NoticeAdapter(
    val directory: NoticeDirectory,
    val bind: (generation: Long, checkAccess: () -> Unit) -> NoticeProviders,
) {
    val sections = directory.sections
}

internal class NoticeProviders(
    val publicSource: () -> PublicNoticeSource,
    val campusSource: (() -> CampusNoticeSource)? = null,
)

/** Only this adapter has access to the SDJU login. Opening the menu never starts a client. */
internal fun sdjuNotices(
    session: SessionStore,
    campusEnabled: Boolean = true,
    credentials: () -> CredentialStore,
) = SchoolSource(
    SchoolId.Sdju,
    NoticeAdapter(SdjuNoticeDirectory) { generation, check ->
        val web by lazy { NoticeWeb(session, credentials, generation, campusEnabled, check) }
        NoticeProviders(
            publicSource = { SdjuPublicNotices(web) },
            campusSource = if (campusEnabled) ({ SdjuCampusNotices(web) }) else null,
        )
    },
)

internal class NoticeAccess(
    private val schools: SchoolSources<NoticeAdapter>,
    private val visit: SchoolSources.Visit<NoticeAdapter>,
    private val operation: AccountOperation,
    private val account: () -> String,
) {
    private val login = account().ifBlank { throw CancellationException("校园账号已退出") }
    val owner = NoticeIndexOwner(visit.source.id, login)
    val directory = visit.source.adapter.directory

    fun check() {
        operation.check(EmptyCoroutineContext)
        schools.check(visit)
        if (account() != login) throw CancellationException("校园账号已变更")
    }

    fun commit(context: CoroutineContext, write: () -> Unit) = operation.commit(context) {
        schools.commit(visit) {
            context.ensureActive()
            if (account() != login) throw CancellationException("校园账号已变更")
            write()
        }
    }

    fun index(context: Context) = NoticeIndexAdapter(NoticeCache(context, owner), directory, ::check, ::commit)
}

internal class NoticeBinding(
    val visit: SchoolSources.Visit<NoticeAdapter>,
    val reader: AccountServices<NoticeReaderService>.Binding,
) {
    init {
        require(reader.boundTo(visit))
    }

    val directory get() = visit.source.adapter.directory
    val sections get() = visit.source.adapter.sections
    val school get() = visit.source.id
}

internal class NoticeBindings(
    accounts: AccountLifetime,
    modules: ModuleStore,
    val schools: SchoolSources<NoticeAdapter>,
    account: () -> String,
    index: (NoticeAccess) -> NoticeIndexStore,
) {
    private val services = AccountServices(
        accounts, modules, Builtin.Notice, NoticeRegistration.reader.offer, schools.state,
    ) { checkCurrent ->
        val visit = schools.state.value
        val operation = AccountOperation(accounts, modules, Builtin.Notice)
        val access = NoticeAccess(schools, visit, operation, account)
        // The account or visit could have changed between checking the binding and
        // capturing its inputs. Reject the old request before invoking another adapter.
        checkCurrent()
        access.check()
        val sources = visit.source.adapter.bind(operation.generation, access::check)
        noticeRuntime(sources.publicSource, { index(access) }, sources.campusSource)
    }

    /** Capture directory and reader as one unit without blocking the UI on a disk write. */
    fun current(): NoticeBinding {
        while (true) {
            val visit = schools.state.value
            val reader = services.current()
            if (reader.boundTo(visit)) return NoticeBinding(visit, reader)
        }
    }
}
