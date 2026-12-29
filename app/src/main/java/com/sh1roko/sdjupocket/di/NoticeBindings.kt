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
import com.sh1roko.sdjupocket.school.SchoolVisit
import com.sh1roko.sdjupocket.school.SchoolVisits
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** Directory, source factories and authentication policy travel together. No global credential API. */
internal class NoticeAdapter(
    val directory: NoticeDirectory,
    private val create: (generation: Long, checkAccess: () -> Unit) -> NoticeProviders,
) {
    val sections = directory.sections

    // A failed cache write must leave valid news readable. Reject invalid rows before the
    // service can publish them as an unsaved page, including pages beyond the disk limit.
    private abstract class Checked(
        private val source: NoticeSource,
        private val directory: NoticeDirectory,
    ) : NoticeSource by source {
        override suspend fun list(category: NoticeCategory, cursor: String?): NoticeList {
            if (category !in directory.sections.categories || cursor != null && !directory.acceptsCursor(category, cursor)) {
                throw NoticeError("资讯栏目或页码已失效")
            }
            val page = source.list(category, cursor)
            if (page.items.any { it.title.isBlank() || !directory.acceptsHeadline(it.url) } ||
                page.next?.let { !directory.acceptsCursor(category, it) } == true
            ) throw NoticeError("资讯内容异常，请稍后刷新")
            return page
        }
    }

    fun bind(generation: Long, checkAccess: () -> Unit): NoticeProviders {
        val sources = create(generation, checkAccess)
        return NoticeProviders(
            publicSource = { object : Checked(sources.publicSource(), directory), PublicNoticeSource {} },
            campusSource = sources.campusSource?.let { open ->
                { object : Checked(open(), directory), CampusNoticeSource {} }
            },
        )
    }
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
) = NoticeAdapter(SdjuNoticeDirectory) { generation, check ->
    val web by lazy { NoticeWeb(session, credentials, generation, campusEnabled, check) }
    NoticeProviders(
        publicSource = { SdjuPublicNotices(web) },
        campusSource = if (campusEnabled) ({ SdjuCampusNotices(web) }) else null,
    )
}

internal class NoticeAccess(
    private val visit: SchoolVisit<NoticeAdapter>,
    private val operation: AccountOperation,
    private val account: () -> String,
) {
    private val login = account().ifBlank { throw CancellationException("校园账号已退出") }
    val owner = NoticeIndexOwner(visit.id, login)
    val directory = visit.adapter.directory

    fun check() {
        operation.check(EmptyCoroutineContext)
        visit.check()
        if (account() != login) throw CancellationException("校园账号已变更")
    }

    fun commit(context: CoroutineContext, write: () -> Unit) = operation.commit(context) {
        visit.commit {
            context.ensureActive()
            if (account() != login) throw CancellationException("校园账号已变更")
            write()
        }
    }

    fun index(context: Context) = NoticeIndexAdapter(NoticeCache(context, owner), directory, ::check, ::commit)
}

internal class NoticeBinding(
    val visit: SchoolVisit<NoticeAdapter>,
    val reader: AccountServices<NoticeReaderService>.Binding,
) {
    init {
        require(reader.boundTo(visit.key))
    }

    val directory get() = visit.adapter.directory
    val sections get() = visit.adapter.sections
    val school get() = visit.id
}

internal class NoticeBindings(
    accounts: AccountLifetime,
    modules: ModuleStore,
    val schools: SchoolVisits<NoticeAdapter>,
    account: () -> String,
    index: (NoticeAccess) -> NoticeIndexStore,
) {
    private val services = AccountServices(
        accounts, modules, Builtin.Notice, NoticeRegistration.reader.offer, schools.state,
    ) { checkCurrent ->
        val visit = schools.capture()
        val operation = AccountOperation(accounts, modules, Builtin.Notice)
        val access = NoticeAccess(visit, operation, account)
        // The account or visit could have changed between checking the binding and
        // capturing its inputs. Reject the old request before invoking another adapter.
        checkCurrent()
        access.check()
        val sources = visit.adapter.bind(operation.generation, access::check)
        noticeRuntime(sources.publicSource, { index(access) }, sources.campusSource)
    }

    /** Capture directory and reader as one unit without blocking the UI on a disk write. */
    fun current(): NoticeBinding {
        while (true) {
            val visit = schools.capture()
            val reader = services.current()
            if (reader.boundTo(visit.key)) return NoticeBinding(visit, reader)
        }
    }
}
