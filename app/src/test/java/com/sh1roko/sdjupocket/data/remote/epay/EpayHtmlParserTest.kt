package com.sh1roko.sdjupocket.data.remote.epay

import com.sh1roko.sdjupocket.adapters.sdju.card.SdjuCardSource
import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.features.card.CardHistoryBackfill
import com.sh1roko.sdjupocket.features.card.CardHistoryCursor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class EpayHtmlParserTest {
    private val row = """
        <tr><td><div>2026.12.19</div><div class="span_2">093012</div></td>
        <td><a href="/epay/consume/tradedetail?billno=123" class="span_1">消费</a></td>
        <td>&nbsp;示例餐厅</td><td>&nbsp;6.80</td></tr>
    """.trimIndent()

    @Test fun unrecognizedOrPartialRowsAreNotShortFinalPages() {
        for (broken in listOf(
            row.replace("6.80", "未知"),
            row.replace("6.80", "6.80?"),
            row.replace("2026.12.19", "2026.02.30"),
            row.replace("093012", "256000"),
            row.replace("billno=123", "billno="),
        )) {
            assertThrows(EpayException::class.java) { EpayHtmlParser.parseTransactions(row + broken) }
        }
        for (page in listOf(
            "<h1>服务维护中</h1>",
            "<div hidden>暂无数据</div>",
            "<template><p>暂无数据</p></template>",
            "<p style='display: none'>暂无数据</p>",
            "<div>暂无数据</div><h1>服务维护中</h1>",
            "<div>余额：42.50元</div>",
            "<a href='/epay/consume/query'>交易记录</a><div>服务维护中</div>",
            "<script>const placeholder = '暂无交易记录'</script><div>服务维护中</div>",
            "<div>暂无交易服务</div>",
        )) {
            assertThrows(EpayException::class.java) { EpayHtmlParser.parseTransactions(page) }
        }
        assertEquals(0, EpayHtmlParser.parseTransactions("<td>暂无交易记录</td>").size)
        assertEquals(0, EpayHtmlParser.parseTransactions("<table><tr><td>无数据</td></tr></table>").size)
        assertEquals("093012", EpayHtmlParser.parseTransactions(row.replace("093012", "93012")).single().time)
    }

    @Test fun amountComesFromTheWholeAmountCellEvenForNumericMerchantNames() {
        for (name in listOf("1.23餐厅", "1.23")) {
            val html = row.replace("示例餐厅", name)
            val item = EpayHtmlParser.parseTransactions(html).single()
            assertEquals(name, item.peer)
            assertEquals(6.8, item.amount, 0.001)
            assertThrows(EpayException::class.java) { EpayHtmlParser.parseTransactions(html.replace("6.80", "6.80?")) }
        }
    }

    @Test fun failedTransactionStopsBackfillWithoutAdvancingOrDiscardingBalance() = runBlocking {
        var cursor = CardHistoryCursor(nextPage = 4)
        var html = row.replace("</tr>", """<td><span class="label">未付款</span></td></tr>""")
        val source = SdjuCardSource(20, { 19.5 }, { EpayHtmlParser.parseTransactions(html) })
        assertEquals(19.5, source.fetch().balance, 0.001)
        val saved = mutableListOf<String>()
        val backfill = CardHistoryBackfill(
            pageSize = 20,
            loadCursor = { cursor },
            saveCursor = { cursor = it },
            fetchPage = source::fetchPage,
            store = { rows -> saved.addAll(rows.map { it.time }); rows.size },
        )
        assertEquals(CardHistoryBackfill.Outcome.FAILED, backfill.run())
        assertEquals(4, cursor.nextPage)
        assertEquals(emptyList<String>(), saved)
        html = html.replace("未付款", "交易成功").replace("093012", "93012")
        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, backfill.run())
        assertEquals(listOf("2026-12-19 09:30"), saved)
    }

    @Test fun failedParsingKeepsTheSamePageRetryable() = runBlocking {
        var cursor = CardHistoryCursor(nextPage = 7)
        val valid = (1..19).joinToString("") { row.replace("billno=123", "billno=$it") }
        val missingLink = row.replace(Regex("<a .*?</a>"), "")
        var html = valid + missingLink
        val backfill = CardHistoryBackfill(
            pageSize = 20,
            loadCursor = { cursor },
            saveCursor = { cursor = it },
            fetchPage = { EpayHtmlParser.parseTransactions(html) },
            store = { it.size },
        )
        assertEquals(CardHistoryBackfill.Outcome.FAILED, backfill.run())
        assertEquals(CardHistoryCursor(errors = 1, nextPage = 7), cursor)
        html = valid + "<h1>服务维护中</h1>"
        assertEquals(CardHistoryBackfill.Outcome.FAILED, backfill.run())
        assertEquals(CardHistoryCursor(errors = 2, nextPage = 7), cursor)
        html = row + "<div hidden>服务维护中</div>"
        assertEquals(CardHistoryBackfill.Outcome.COMPLETE, backfill.run())
        assertEquals(CardHistoryCursor(done = true), cursor)
    }

    @Test fun missingOrNonFinitePowerBalancesDoNotMasqueradeAsValidReadings() {
        fun balance(value: String) = EpayHtmlParser.parseElectric(
            """{"retcode":0,"elecRoomData":[{"restElecDegree":"$value"}]}""",
        ).restDegree
        assertNull(balance("NaN"))
        assertNull(balance("Infinity"))
        assertEquals(0.0, balance("0")!!, 0.0)
    }
}
