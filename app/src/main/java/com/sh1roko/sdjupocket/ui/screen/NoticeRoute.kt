package com.sh1roko.sdjupocket.ui.screen

import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.sh1roko.sdjupocket.di.NoticeBinding
import com.sh1roko.sdjupocket.di.NoticeBindings
import com.sh1roko.sdjupocket.di.NoticeHost
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.features.notice.NoticeRegistration
import com.sh1roko.sdjupocket.features.notice.NoticeViewModel
import com.sh1roko.sdjupocket.features.notice.NoticeWindow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal val LocalNoticeBinding = compositionLocalOf<NoticeBinding?> { null }

/** Module management also needs the description while the reader is disabled. */
@Composable
internal fun noticeSubtitle(): String {
    val sections = LocalNoticeBinding.current?.sections
        ?: ServiceLocator.notices.schools.let { schools ->
            val visit = schools.state.collectAsState().value
            remember(schools, visit) { schools.capture().adapter.sections }
        }
    return remember(sections) { NoticeRegistration.subtitle(sections) }
}

/** The same object keys the model store and supplies the directory for all of its routes. */
@Composable
internal fun rememberNoticeBinding(notices: NoticeBindings, activation: Any): NoticeBinding {
    val visit = notices.schools.state.collectAsState().value
    return remember(notices, activation, visit) { notices.current() }
}

@Composable
internal fun noticeWindow(active: Boolean): NoticeWindow {
    val context = LocalContext.current
    val binding = checkNotNull(LocalNoticeBinding.current)
    val route = remember(context, binding, active) {
        NoticeRoute(
            binding, active,
            launch = { context.startActivity(Intent(Intent.ACTION_VIEW, it.toUri())) },
            unavailable = { Toast.makeText(context, "未找到可打开该链接的应用", Toast.LENGTH_SHORT).show() },
        )
    }
    DisposableEffect(route) { onDispose(route::close) }
    return route.window
}

internal class NoticeRoute(
    private val binding: NoticeBinding,
    private val active: Boolean,
    private val launch: (String) -> Unit,
    private val unavailable: () -> Unit,
) : AutoCloseable {
    // The model belongs to the ViewModelStore. A shorter-lived route owns only its click callbacks.
    @Volatile private var closed = false

    private val directory = binding.directory

    val window = NoticeWindow(
        schoolKey = binding.school.value,
        createModel = {
            val host = NoticeHost(binding)
            NoticeViewModel(host, host.sections, host::close)
        },
        openCategory = { category ->
            if (category in binding.sections.categories) open { directory.categoryUrl(category) }
        },
        open = { url -> open { url } },
    )

    private fun current() = active && !closed && binding.visit.current() && binding.reader.current()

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
