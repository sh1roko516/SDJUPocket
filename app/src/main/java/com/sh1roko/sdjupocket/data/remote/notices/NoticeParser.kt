package com.sh1roko.sdjupocket.data.remote.notices

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import org.jsoup.safety.Safelist

internal enum class NoticeCategory(val label: String, val url: String) {
    School("校务公告", "https://www.sdju.edu.cn/xwgg/list.htm"),
    Week("一周安排", "https://www.sdju.edu.cn/yzap/list.htm"),
    Campus("校内通知", "https://ehall.sdju.edu.cn/_s2/students_zx/main.psp?title=%E6%A0%A1%E5%86%85%E9%80%9A%E7%9F%A5&siteid=2&columnid=50"),
}

internal data class Headline(val title: String, val date: String, val url: String, val source: String = "")
internal data class NoticeList(val items: List<Headline>, val next: String?, val updated: Long = System.currentTimeMillis())
internal data class Article(val heading: String, val meta: String, val body: String, val pdf: String?)

internal fun NoticeList.append(batch: NoticeList): NoticeList {
    val merged = (items + batch.items).distinctBy { it.url }
    return copy(items = merged, next = batch.next.takeIf { merged.size > items.size && it != next })
}

internal object NoticeParser {
    fun published(page: Page): NoticeList {
        val doc = Jsoup.parse(page.html(), page.url.toString())
        // The home page template contains a second, unrelated news list in the sidebar.
        val list = doc.selectFirst(".col_news_list .news_list") ?: throw NoticeError("暂时无法读取该栏目")
        val items = list.select("li.news").mapNotNull { row ->
            val a = row.selectFirst(".news_title a[href]") ?: return@mapNotNull null
            val title = a.attr("title").trim().ifEmpty { a.text() }
            val url = a.absUrl("href").toHttpUrlOrNull()?.takeIf { it.isNoticeUrl() } ?: return@mapNotNull null
            val year = row.selectFirst(".news_year")?.text()
            val date = if (year != null) year + "-" + row.select(".news_day").text().replace('.', '-')
                else row.select(".news_meta").text()
            if (title.isBlank()) null else Headline(title, date, url.toString())
        }.distinctBy { it.url }
        if (items.isEmpty()) throw NoticeError("暂时无法读取该栏目")
        val next = doc.selectFirst(".col_news_list .wp_paging a.next[href]")?.absUrl("href")
            ?.toHttpUrlOrNull()?.takeIf { it.isNoticeUrl() && it.host == PUBLIC && it != page.url }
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
                .toHttpUrlOrNull()?.takeIf { it.isNoticeUrl() } ?: return@mapNotNull null
            val time = row.optLong("publishTimestamp")
            val day = if (time > 0) Instant.ofEpochMilli(time).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString() else ""
            if (title.isBlank()) null else Headline(title, day, url.toString(), row.optString("publishOrgName"))
        }.distinctBy { it.url }
        if (items.isEmpty() && total > 0) throw NoticeError("暂时无法解析校内通知")
        return NoticeList(items, if ((index + 1) * 8 < total) (index + 1).toString() else null)
    }

    fun article(page: Page, item: Headline): Article {
        val doc = Jsoup.parse(page.html(), page.url.toString())
        val content = doc.selectFirst(".wp_articlecontent") ?: throw NoticeError("此通知暂时无法解析，请查看原文")
        val heading = doc.selectFirst(".arti_title, .arti_title1")?.text().orEmpty().ifBlank { item.title }
        val meta = doc.select(".arti_publisher, .arti_update").eachText().joinToString(" · ")
            .ifBlank { listOf(item.source, item.date).filter(String::isNotEmpty).joinToString(" · ") }
        val pdf = content.select("[pdfsrc]").asSequence().map { it.absUrl("pdfsrc") }
            .firstOrNull { it.toHttpUrlOrNull()?.isNoticeUrl() == true }
        content.select("script, style, .sudy-attachment-icon").remove()
        for (image in content.select("img")) {
            val url = sequenceOf("data-original", "data-src", "src").map { image.absUrl(it) }
                .firstOrNull { it.toHttpUrlOrNull()?.isNoticeUrl() == true }
            if (url == null) image.remove() else image.attr("src", url)
        }
        for (anchor in content.select("a[href]")) {
            val target = anchor.absUrl("href").toHttpUrlOrNull()
            if (target == null || target.username.isNotEmpty() || target.password.isNotEmpty()) anchor.unwrap()
            else anchor.attr("href", target.toString())
        }
        if (content.text().isBlank() && content.select("img, a[href]").isEmpty() && pdf == null) {
            throw NoticeError("未能读取正文，请查看原文")
        }
        val html = Jsoup.clean(content.html(), page.url.toString(), Safelist.basicWithImages()
            .addTags("table", "thead", "tbody", "tfoot", "tr", "th", "td", "div", "h1", "h2", "h3", "h4", "hr", "sup", "sub")
            .addAttributes("th", "colspan", "rowspan").addAttributes("td", "colspan", "rowspan")
            .removeAttributes("img", "width", "height"))
        return Article(heading, meta, html, pdf)
    }
}
