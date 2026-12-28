package com.sh1roko.sdjupocket.features.notice

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.core.text.HtmlCompat
import com.sh1roko.sdjupocket.contracts.notice.Article
import com.sh1roko.sdjupocket.ui.component.LoadingHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A provider failure should not prevent reading text or an already rendered weekly PDF. */
@Composable
internal fun SimpleNoticeReader(article: Article, preview: PdfPreview, padding: PaddingValues) {
    val colors = MiuixTheme.colorScheme
    val text by produceState<String?>(null, article) {
        value = withContext(Dispatchers.Default) {
            // The body is already sanitized. Keep plain text only, with no clickable spans or image fetches.
            // HtmlCompat drops table markup and collapses ASCII spaces. Keep each row legible.
            val html = article.body.replace("</td>", "&#8195;</td>").replace("</th>", "&#8195;</th>")
                .replace("</tr>", "<br></tr>")
            HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
                .replace('\uFFFC', ' ').trim()
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 20.dp,
            bottom = padding.calculateBottomPadding() + 32.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                article.heading,
                style = MiuixTheme.textStyles.title3.copy(fontWeight = FontWeight.SemiBold, lineBreak = LineBreak.Heading),
            )
        }
        if (article.meta.isNotBlank()) item {
            Text(article.meta, style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary)
        }
        item {
            Text(
                "网页组件暂不可用，已切换至简版。完整内容请点右上角「原文」。",
                style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary,
            )
        }
        items(preview.pages.size) { index ->
            val jpeg = preview.pages[index]
            // Only decode visible pages. These are local 1800px-or-smaller JPEGs produced by PdfRenderer.
            val page by produceState<ImageBitmap?>(null, jpeg) {
                value = withContext(Dispatchers.Default) {
                    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap()
                }
            }
            val image = page
            if (image == null) {
                LoadingHint("正在准备第 ${index + 1} 页", Modifier.fillMaxWidth().aspectRatio(0.75f))
            } else {
                Image(
                    image, "第 ${index + 1} 页", Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height),
                )
            }
        }
        if (!text.isNullOrBlank()) item {
            Text(text.orEmpty(), style = MiuixTheme.textStyles.body1.copy(lineHeight = 1.5.em))
        }
    }
}
