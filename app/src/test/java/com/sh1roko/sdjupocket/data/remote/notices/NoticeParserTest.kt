package com.sh1roko.sdjupocket.data.remote.notices

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class NoticeParserTest {
    private fun page(html: String, url: String = NoticeCategory.School.url) =
        Page(url.toHttpUrl(), html.toByteArray(), "text/html")

    private fun row(title: String, date: String, href: String = "/2026/a/page.htm") = """
        <li class="news n1">
            <div class="news_meta">$date</div>
            <div class="news_title"><a href="$href" title="$title">短标题…</a></div>
        </li>
    """

    @Test fun publicListUsesFullTitlesAndDoesNotMixTheOtherColumn() {
        val splitDate = """<span class="news_year">2026</span><span class="news_day">02.03</span>"""
        val first = row("测试公告 &amp; 附件", splitDate)
        val second = row("链接", "2026-02-01", "/_redirect?articleId=1")
        val other = row("其他栏目", "2026-01-01", "/other")
        val html = """
            <div class="col_news_list">
                <ul class="news_list">$first $first $second</ul>
                <ul class="wp_paging"><li><a class="next" href="/xwgg/list2.htm">下一页</a></li></ul>
            </div>
            <ul class="news_list">$other</ul>
        """
        val result = NoticeParser.published(page(html))
        assertEquals(listOf("测试公告 & 附件", "链接"), result.items.map { it.title })
        assertEquals("2026-02-03", result.items.first().date)
        assertEquals("https://www.sdju.edu.cn/xwgg/list2.htm", result.next)
        assertEquals("2026-02-01", result.items.last().date)
        assertNull(result.append(result).next)
    }

    @Test fun articlePreservesRichContentAndResolvesFilesWithoutExecutingScripts() {
        val item = Headline("列表标题", "昨天", "https://www.sdju.edu.cn/a/page.htm")
        val html = """
            <h1 class="arti_title">完整标题</h1><span class="arti_update">发布时间</span>
            <div class="wp_articlecontent">
              <p onclick="test()">正文</p><img src="../a.jpg" onerror="bad()">
              <script>alert(1)</script><iframe src="https://example.com"></iframe>
              <table><tr><td colspan="2">单元格</td></tr></table>
              <span pdfsrc="/upload/test.pdf"></span><a href="../doc.docx">文件</a>
              <a href="javascript:bad()">保留文字</a>
            </div><p>其他内容</p>
        """
        val result = NoticeParser.article(page(html, item.url), item)
        assertEquals("完整标题", result.heading)
        assertEquals("发布时间", result.meta)
        assertEquals("https://www.sdju.edu.cn/upload/test.pdf", result.pdf)
        listOf("正文", "https://www.sdju.edu.cn/a.jpg", "<table", "单元格", "https://www.sdju.edu.cn/doc.docx", "保留文字")
            .forEach { assertTrue(it, result.body.contains(it)) }
        listOf("javascript:", "onclick", "onerror", "iframe", "alert", "其他内容")
            .forEach { assertFalse(it, result.body.contains(it)) }
    }

    @Test fun portalUsesZeroBasedPagesAndConvertsTimestampsInShanghai() {
        val portal = page("""<script>var test={"portalContext":{"site":"sample"}}</script>""", NoticeCategory.Campus.url)
        val endpoint = NoticeParser.campusEndpoint(portal, 0).toHttpUrl()
        assertEquals("0", endpoint.queryParameter("beginIndex"))
        assertEquals("50", endpoint.queryParameter("columnId"))
        assertEquals("sample", endpoint.queryParameter("_p"))
        val data = """{"data":{"count":9,"articles":[{"title":"<b>通知</b>","publishOrgName":"测试部门",
            "publishTimestamp":1735660800000,"articleUrl":"http://mnews.sdju.edu.cn/_s2/one/page.psp"}]}}"""
        val rows = NoticeParser.campus("notice($data);", 0)
        assertEquals("1", rows.next)
        assertNull(NoticeParser.campus(data, 1).next)
        assertEquals(Headline("通知", "2025-01-01", "https://mnews.sdju.edu.cn/_s2/one/page.psp", "测试部门"), rows.items.single())
    }

    @Test fun rejectLoginPagesAndNonSchoolLinksInsteadOfReplacingCache() {
        assertThrows(NoticeError::class.java) { NoticeParser.published(page("<form>登录</form>")) }
        assertThrows(NoticeError::class.java) { NoticeParser.campusEndpoint(page("登录"), 0) }
        val invalid = row("外部链接", "", "https://www.sdju.edu.cn.example.org/path")
        assertThrows(NoticeError::class.java) {
            NoticeParser.published(page("""<div class="col_news_list"><ul class="news_list">$invalid</ul></div>"""))
        }
        assertFalse("https://u@ehall.sdju.edu.cn/".toHttpUrl().isNoticeUrl())
        assertFalse("http://www.sdju.edu.cn/".toHttpUrl().isNoticeUrl())
    }
}
