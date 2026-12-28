package com.sh1roko.sdjupocket.data.mapping

import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeDirectory
import com.sh1roko.sdjupocket.contracts.notice.NoticeIndexStore
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.data.local.NoticeCache
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Reading an offline snapshot never initializes an HTTP client or resolves campus credentials. */
internal class NoticeIndexAdapter(
    private val cache: NoticeCache,
    private val directory: NoticeDirectory,
    private val checkOwner: () -> Unit,
    private val commit: (CoroutineContext, () -> Unit) -> Unit,
) : NoticeIndexStore {
    override suspend fun read(category: NoticeCategory) = withContext(Dispatchers.IO) {
        checkOwner()
        cache.read(category, directory).also { checkOwner() }
    }

    override suspend fun write(category: NoticeCategory, list: NoticeList) = withContext(Dispatchers.IO) {
        checkOwner()
        val publish = cache.prepareWrite(category, list, directory)
        commit(coroutineContext) {
            ensureActive()
            checkOwner()
            publish()
        }
    }
}
