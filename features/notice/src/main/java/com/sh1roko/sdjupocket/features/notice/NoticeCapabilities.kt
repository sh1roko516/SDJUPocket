package com.sh1roko.sdjupocket.features.notice

import com.sh1roko.sdjupocket.contracts.notice.CampusNoticeSource
import com.sh1roko.sdjupocket.contracts.notice.NoticeIndexStore
import com.sh1roko.sdjupocket.contracts.notice.NoticeReaderService
import com.sh1roko.sdjupocket.contracts.notice.PublicNoticeSource
import com.sh1roko.sdjupocket.platform.api.Key
import com.sh1roko.sdjupocket.platform.api.Need
import com.sh1roko.sdjupocket.platform.api.Offer
import com.sh1roko.sdjupocket.platform.api.Version
import com.sh1roko.sdjupocket.platform.api.VersionRange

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
