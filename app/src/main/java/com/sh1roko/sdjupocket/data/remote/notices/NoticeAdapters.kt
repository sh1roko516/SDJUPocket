package com.sh1roko.sdjupocket.data.remote.notices

import com.sh1roko.sdjupocket.contracts.notice.*
import com.sh1roko.sdjupocket.data.local.NoticeCache
import com.sh1roko.sdjupocket.data.mapping.read
import com.sh1roko.sdjupocket.data.mapping.prepareWrite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class PublicNotices(private val web: NoticeWeb) : PublicNoticeSource {
    override suspend fun list(category: NoticeCategory, cursor: String?) = withContext(Dispatchers.IO) {
        require(category != NoticeCategory.Campus)
        val address = (cursor ?: category.url).toHttpUrlOrNull()
            ?.takeIf { it.host == PUBLIC && it.isNoticeIndexUrl() } ?: throw NoticeError("该栏目地址已失效")
        NoticeParser.published(web.get(address.toString())).also { web.checkOwner() }
    }

    override suspend fun article(item: Headline) = web.readArticle(item)
}

internal class CampusNotices(private val web: NoticeWeb) : CampusNoticeSource {
    override suspend fun list(category: NoticeCategory, cursor: String?) = withContext(Dispatchers.IO) {
        require(category == NoticeCategory.Campus)
        val page = if (cursor == null) 0 else cursor.toIntOrNull()?.takeIf { it > 0 }
            ?: throw NoticeError("该栏目页码已失效")
        web.campus(page).also { web.checkOwner() }
    }

    override suspend fun article(item: Headline) = web.readArticle(item)
}

private suspend fun NoticeWeb.readArticle(item: Headline) = withContext(Dispatchers.IO) {
    if (item.url.toHttpUrlOrNull()?.isNoticeIndexUrl() != true) throw NoticeError("该通知地址已失效")
    val resources = NoticeResources(::get, ::checkOwner)
    NoticeParser.article(get(item.url), item, resources::bind).also { checkOwner() }
}

internal class NoticeIndexAdapter(private val cache: NoticeCache, private val web: NoticeWeb) : NoticeIndexStore {
    override suspend fun read(category: NoticeCategory) = withContext(Dispatchers.IO) {
        web.checkOwner()
        cache.read(category).also { web.checkOwner() }
    }

    override suspend fun write(category: NoticeCategory, list: NoticeList) = withContext(Dispatchers.IO) {
        web.checkOwner()
        val publish = cache.prepareWrite(category, list)
        web.commit {
            ensureActive()
            publish()
        }
    }
}
