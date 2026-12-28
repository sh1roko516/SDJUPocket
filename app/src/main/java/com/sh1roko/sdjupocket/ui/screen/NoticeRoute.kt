package com.sh1roko.sdjupocket.ui.screen

import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.sh1roko.sdjupocket.contracts.notice.NoticeDirectory
import com.sh1roko.sdjupocket.contracts.notice.NoticeReaderService
import com.sh1roko.sdjupocket.di.AccountServices
import com.sh1roko.sdjupocket.di.NoticeHost
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.features.notice.NoticeViewModel
import com.sh1roko.sdjupocket.features.notice.NoticeWindow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun noticeWindow(active: Boolean): NoticeWindow {
    val context = LocalContext.current
    val owner = checkNotNull(LocalViewModelStoreOwner.current)
    // Capture once for this store. Looking up a reader on click could admit a different login.
    val binding = remember(owner) { ServiceLocator.notice }
    val route = remember(context, binding, active) {
        NoticeRoute(
            binding, ServiceLocator.noticeDirectory, active,
            launch = { context.startActivity(Intent(Intent.ACTION_VIEW, it.toUri())) },
            unavailable = { Toast.makeText(context, "未找到可打开该链接的应用", Toast.LENGTH_SHORT).show() },
        )
    }
    DisposableEffect(route) { onDispose(route::close) }
    return route.window
}

internal class NoticeRoute(
    private val binding: AccountServices<NoticeReaderService>.Binding,
    private val directory: NoticeDirectory,
    private val active: Boolean,
    private val launch: (String) -> Unit,
    private val unavailable: () -> Unit,
) : AutoCloseable {
    // The model belongs to the ViewModelStore. A shorter-lived route owns only its click callbacks.
    @Volatile private var closed = false

    val window = NoticeWindow(
        createModel = {
            val host = NoticeHost(binding)
            NoticeViewModel(host, host::close)
        },
        openCategory = { category -> open { directory.categoryUrl(category) } },
        open = { url -> open { url } },
    )

    private fun current() = active && !closed && binding.current()

    private inline fun open(url: () -> String) {
        if (!current()) return
        try {
            val address = requireNotNull(url().toHttpUrlOrNull()).toString()
            require(directory.canOpen(address))
            if (current()) launch(address)
        } catch (_: Exception) {
            if (current()) unavailable()
        }
    }

    override fun close() {
        closed = true
    }
}
