package com.sh1roko.sdjupocket.ui.screen

import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.features.notice.NoticeWindow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun noticeWindow(active: Boolean): NoticeWindow {
    val context = LocalContext.current
    val directory = ServiceLocator.noticeDirectory
    fun open(url: String) {
        if (!active) return
        runCatching {
            val address = requireNotNull(url.toHttpUrlOrNull())
            require(directory.canOpen(address.toString()))
            context.startActivity(Intent(Intent.ACTION_VIEW, address.toString().toUri()))
        }.onFailure {
            Toast.makeText(context, "未找到可打开该链接的应用", Toast.LENGTH_SHORT).show()
        }
    }
    return NoticeWindow(
        createModel = { ServiceLocator.noticeViewModel() },
        openCategory = { open(directory.categoryUrl(it)) },
        open = ::open,
    )
}
