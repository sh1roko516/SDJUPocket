package com.sh1roko.sdjupocket.data.remote.notices

import com.sh1roko.sdjupocket.contracts.notice.Article
import com.sh1roko.sdjupocket.contracts.notice.Headline
import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeError
import com.sh1roko.sdjupocket.contracts.notice.NoticeList
import com.sh1roko.sdjupocket.contracts.notice.NoticeResource
import com.sh1roko.sdjupocket.contracts.notice.NoticeResourceKind
import java.time.Instant
import java.time.ZoneId
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.safety.Safelist

internal val NoticeCategory.url: String
    get() = when (this) {
        NoticeCategory.School -> "https://www.sdju.edu.cn/xwgg/list.htm"
        NoticeCategory.Week -> "https://www.sdju.edu.cn/yzap/list.htm"
        NoticeCategory.Campus -> "https://ehall.sdju.edu.cn/_s2/students_zx/main.psp?title=%E6%A0%A1%E5%86%85%E9%80%9A%E7%9F%A5&siteid=2&columnid=50"
    }

// The authenticated request chain may carry tickets. Its addresses must never become index or browser links.
private val authField = Regex(
    """(?:^|[?&#;])(?:ticket|(?:access_|refresh_|id_)?token|password|authorization|cookie|j?sessionid|samlresponse)=""",
    RegexOption.IGNORE_CASE,
)

internal fun HttpUrl.canPublish(): Boolean =
    username.isEmpty() && password.isEmpty() && host != "reader.invalid" &&
        !authField.containsMatchIn(query.orEmpty()) && !authField.containsMatchIn(fragment.orEmpty()) &&
        pathSegments.none { authField.containsMatchIn(it) }

internal fun HttpUrl.isNoticeIndexUrl(): Boolean = isNoticeUrl() && canPublish()

internal object NoticeParser {
    fun published(page: Page): NoticeList {
        val doc = Jsoup.parse(page.html(), page.url.toString())
        // The home page template contains a second, unrelated news list in the sidebar.
        val list = doc.selectFirst(".col_news_list .news_list") ?: throw NoticeError("暂时无法读取该栏目")
        val items = list.select("li.news").mapNotNull { row ->
            val a = row.selectFirst(".news_title a[href]") ?: return@mapNotNull null
            val title = a.attr("title").trim().ifEmpty { a.text() }
            val url = a.attr("href").takeIf { it.isNotBlank() }?.let(page.url::resolve)?.takeIf { it.isNoticeIndexUrl() } ?: return@mapNotNull null
            val year = row.selectFirst(".news_year")?.text()
            val date = if (year != null) year + "-" + row.select(".news_day").text().replace('.', '-')
                else row.select(".news_meta").text()
            if (title.isBlank()) null else Headline(title, date, url.toString())
        }.distinctBy { it.url }
        if (items.isEmpty()) throw NoticeError("暂时无法读取该栏目")
        val next = doc.selectFirst(".col_news_list .wp_paging a.next[href]")?.attr("href")
            ?.takeIf { it.isNotBlank() }?.let(page.url::resolve)?.takeIf { it.isNoticeIndexUrl() && it.host == PUBLIC && it != page.url }
        return NoticeList(items, next?.toString())
    }

    private val sitePattern = Regex("""["']site["']\s*:\s*["']([A-Za-z0-9_.-]{1,128})["']""")

    fun campusEndpoint(portal: Page, index: Int): String {
        val site = sitePattern.find(portal.html())?.groupValues?.get(1)
            ?: throw NoticeError("校园门户未返回栏目配置，请稍后重试")
        // The student portal uses a zero-based page index, not a row offset.
        return "https://mnews.sdju.edu.cn/mobile/getPortalArticleList16.rst?checkpm=0&_p=" + site +
            "&beginIndex=" + index + "&pageSize=8&siteId=2&columnId=50&title=&publishOrgName=" +
            "&beginTime=&endTime=&callback=notice"
    }

    fun campus(body: String, index: Int): NoticeList {
        val text = body.trim().removeSuffix(";").trim()
        val json = if (text.startsWith("notice(") && text.endsWith(")")) text.substring(7, text.lastIndex) else text
        val data = JSONObject(json).getJSONObject("data")
        val rows = data.getJSONArray("articles")
        val total = data.getInt("count")
        val items = (0 until rows.length()).mapNotNull {
            val row = rows.getJSONObject(it)
            val title = Jsoup.parseBodyFragment(row.optString("title")).text()
            val url = row.optString("articleUrl").replaceFirst("http://mnews.sdju.edu.cn/", "https://mnews.sdju.edu.cn/")
                .toHttpUrlOrNull()?.takeIf { it.isNoticeIndexUrl() } ?: return@mapNotNull null
            val time = row.optLong("publishTimestamp")
            val day = if (time > 0) Instant.ofEpochMilli(time).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString() else ""
            if (title.isBlank()) null else Headline(title, day, url.toString(), row.optString("publishOrgName"))
        }.distinctBy { it.url }
        if (total < rows.length() || (items.isEmpty() && total > 0)) {
            throw NoticeError("暂时无法解析校内通知")
        }
        return NoticeList(items, if ((index + 1L) * 8 < total) (index + 1).toString() else null)
    }

    fun article(
        page: Page,
        item: Headline,
        resource: (String, NoticeResourceKind) -> NoticeResource,
    ): Article {
        val doc = Jsoup.parse(page.html(), page.url.toString())
        val content = doc.selectFirst(".wp_articlecontent") ?: throw NoticeError("此通知暂时无法解析，请查看原文")
        val heading = doc.selectFirst(".arti_title, .arti_title1")?.text().orEmpty().ifBlank { item.title }
        val meta = doc.select(".arti_publisher, .arti_update").eachText().joinToString(" · ")
            .ifBlank { listOf(item.source, item.date).filter(String::isNotEmpty).joinToString(" · ") }
        content.select("script, style, .sudy-attachment-icon").remove()
        val pdf = content.select("[pdfsrc]").asSequence().filter { it.attr("pdfsrc").isNotBlank() }
            .mapNotNull { page.url.resolve(it.attr("pdfsrc"))?.toString() }
            .firstOrNull { it.toHttpUrlOrNull()?.isNoticeUrl() == true }
            ?.let { resource(it, NoticeResourceKind.Pdf) }
        val images = mutableMapOf<String, NoticeResource>()
        val imageKeys = mutableMapOf<String, String>()
        for (image in content.select("img")) {
            val url = sequenceOf("data-original", "data-src", "src")
                .filter { image.attr(it).isNotBlank() }.mapNotNull { page.url.resolve(image.attr(it))?.toString() }
                .firstOrNull { it.toHttpUrlOrNull()?.isNoticeUrl() == true }
            if (url == null) {
                image.remove()
                continue
            }
            val key = imageKeys.getOrPut(url) {
                val address = "https://reader.invalid/img/${images.size}"
                images[address] = resource(url, NoticeResourceKind.Image)
                address
            }
            image.attr("src", key)
        }
        val links = mutableMapOf<String, String>()
        for (anchor in content.select("a[href]")) {
            // Resolve the raw attribute before sanitizing. Jsoup can drop userinfo from absUrl.
            val target = anchor.attr("href").takeIf { it.isNotBlank() }?.let(page.url::resolve)
            if (target == null || !target.canPublish()) {
                anchor.unwrap()
                continue
            }
            val key = "https://reader.invalid/link/${links.size}"
            links[key] = target.toString()
            anchor.attr("href", key)
        }
        if (content.text().isBlank() && content.select("img, a[href]").isEmpty() && pdf == null) {
            throw NoticeError("未能读取正文，请查看原文")
        }
        val html = Jsoup.clean(content.html(), "https://reader.invalid/", Safelist.basicWithImages()
            .addTags("table", "thead", "tbody", "tfoot", "tr", "th", "td", "div", "h1", "h2", "h3", "h4", "hr", "sup", "sub")
            .addAttributes("th", "colspan", "rowspan").addAttributes("td", "colspan", "rowspan")
            .removeAttributes("blockquote", "cite").removeAttributes("q", "cite")
            .removeAttributes("img", "width", "height"))
        return Article(heading, meta, html, pdf, images.toMap(), links.toMap())
    }
}
