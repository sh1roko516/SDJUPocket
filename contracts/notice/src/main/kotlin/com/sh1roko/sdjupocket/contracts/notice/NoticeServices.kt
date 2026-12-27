package com.sh1roko.sdjupocket.contracts.notice

import com.sh1roko.sdjupocket.platform.api.Key
import com.sh1roko.sdjupocket.platform.api.Need
import com.sh1roko.sdjupocket.platform.api.Offer
import com.sh1roko.sdjupocket.platform.api.Version
import com.sh1roko.sdjupocket.platform.api.VersionRange
import java.io.IOException

/** Only display fixed, safe failure messages. Never wrap cancellation as a source failure. */
class NoticeError(val reason: String) : IOException()

/** Main-safe, cancellable operations. Implementations validate the category, cursor and address. */
interface NoticeSource {
    /** Null requests the first page. Only a confirmed empty category may return an empty first page. */
    suspend fun list(category: NoticeCategory, cursor: String?): NoticeList

    /** Load sanitized content. Image and PDF downloads are deferred until explicitly requested. */
    suspend fun article(item: Headline): Article
}

/** Public categories continue working when campus authentication is unavailable. */
interface PublicNoticeSource : NoticeSource

/** Optional account-scoped source for the protected category. */
interface CampusNoticeSource : NoticeSource

/** Local index scoped to one account generation. Reads and writes must reject a revoked owner. */
interface NoticeIndexStore {
    /** Return null for a cache miss. Do not start a network request. */
    suspend fun read(category: NoticeCategory): NoticeList?

    /** Replace the stored snapshot for this category. Throw on failure and propagate cancellation. */
    suspend fun write(category: NoticeCategory, list: NoticeList)
}

/** Keep readable results even when persisting the snapshot failed. */
data class NoticeRefresh(val list: NoticeList, val saved: Boolean = true)

/** Read-only, account-scoped service. Operations are main-safe and propagate cancellation. */
interface NoticeReaderService {
    /** Load only the local snapshot. A missing snapshot differs from a confirmed empty list. */
    suspend fun snapshot(category: NoticeCategory): NoticeList?

    /** Pass null to refresh the first page, or a same-category snapshot to append its next page. */
    // previous must be the exact latest snapshot returned for this account and category.
    suspend fun refresh(category: NoticeCategory, previous: NoticeList? = null): NoticeRefresh

    /** Resolve an article through the source that owns this category. */
    suspend fun article(category: NoticeCategory, item: Headline): Article
}

/** Stable typed capability identities. The account service accepts compatible 1.x providers. */
object NoticeCapabilities {
    const val MODULE_ID = "official.notice"
    private val version = Version(1, 0, 0)
    private val supported = VersionRange(version, Version(2, 0, 0))

    val publicSource = Offer(Key("sdju.notice.public", PublicNoticeSource::class), version)
    val campusSource = Offer(Key("sdju.notice.campus", CampusNoticeSource::class), version)
    val indexStore = Offer(Key("campus.notice.index", NoticeIndexStore::class), version)
    val reader = Offer(Key("campus.notice.read", NoticeReaderService::class), version)

    val publicNeed = Need(publicSource.key, supported)
    val campusNeed = Need(campusSource.key, supported)
    val indexNeed = Need(indexStore.key, supported)
}
