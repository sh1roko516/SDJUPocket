package com.sh1roko.sdjupocket.features.notice

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.platform.api.AccountReader
import com.sh1roko.sdjupocket.platform.api.ReaderPage
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info

/** Supplied by the signed-in host when a window actually displays this page. */
class NoticeWindow(
    val schoolKey: String,
    val createModel: () -> NoticeViewModel,
    val openCategory: (NoticeCategory) -> Unit,
    val open: (String) -> Unit,
)

/** No Context, account, reader instance or window is kept in the process-wide registration. */
object NoticeRegistration {
    val reader = AccountReader(NoticeModule(), NoticeCapabilities.reader, "资讯列表与正文")
    val inbox = ReaderPage<ImageVector, @Composable (Boolean, () -> Unit, NoticeWindow) -> Unit>(
        reader = reader,
        key = "inbox",
        title = "资讯通知",
        subtitle = "校务公告、一周安排与校内通知",
        position = 30,
        icon = { MiuixIcons.Info },
        action = "open",
        content = { active, back, window ->
            val model = viewModel<NoticeViewModel> { window.createModel() }
            NoticeScreen(active, back, model, window.schoolKey, window.openCategory, window.open)
        },
    )
}
