package com.sh1roko.sdjupocket.ui.screen

import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.remote.notices.canPublish
import com.sh1roko.sdjupocket.data.remote.notices.url
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.features.notice.NoticeScreen
import com.sh1roko.sdjupocket.features.notice.NoticeViewModel
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun NoticeRoute(active: Boolean, onBack: () -> Unit) {
    val model = viewModel<NoticeViewModel> { ServiceLocator.noticeViewModel() }
    val context = LocalContext.current
    fun open(url: String) {
        if (!active) return
        runCatching {
            val address = requireNotNull(url.toHttpUrlOrNull())
            require(address.canPublish())
            context.startActivity(Intent(Intent.ACTION_VIEW, address.toString().toUri()))
        }.onFailure {
            Toast.makeText(context, "未找到可打开该链接的应用", Toast.LENGTH_SHORT).show()
        }
    }
    NoticeScreen(active, onBack, model, openCategory = { open(it.url) }, open = ::open)
}
