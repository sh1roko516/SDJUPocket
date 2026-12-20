package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.EpayTransaction
import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.data.remote.epay.EpayHtmlParser
import java.time.Instant
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardReceiptMonitorTest {
    private val start = Instant.parse("2026-12-18T15:59:59.400Z").toEpochMilli()
    private val monitor = CardReceiptMonitor(start)
    private val row = EpayTransaction("123", "2026.12.19", "000002", "POS消费", "示例餐厅", 9.8, "校园卡", "交易成功")

    @Test fun onlyNewSuccessfulChargesInShanghaiTime() {
        val rejected = listOf(
            row.copy(date = "2026.12.18", time = "235959"), row.copy(time = "010101"),
            row.copy(time = "253030"), row.copy(time = ""), row.copy(date = "2026.11.31"),
            row.copy(amount = Double.NaN), row.copy(amount = 0.0), row.copy(billNo = ""),
            row.copy(type = "消费冲正"), row.copy(type = "消费退款"), row.copy(type = "微信充值"),
            row.copy(status = "交易失败"), row.copy(status = ""), row.copy(status = "处理中"),
        )
        assertTrue(monitor.accept(rejected, start + 5000).isEmpty())
        assertEquals(listOf(row), monitor.accept(listOf(row, row), start + 5000))
        assertTrue(monitor.accept(listOf(row), start + 10000).isEmpty())
    }

    @Test fun epayRowsAreRecognizedWithoutConvertingInvalidBalanceToZero() {
        val html = """
            <tr><td><div>2026.12.19</div><div class="span_2">000002</div></td>
            <td><a href="/epay/consume/tradedetail?billno=123" class="span_1">POS消费</a></td>
            <td>&nbsp;模拟商户</td><td>&nbsp;9.80</td><td><span class="label ok">交易成功</span></td></tr>
        """.trimIndent()
        val charge = monitor.accept(EpayHtmlParser.parseTransactions(html), start + 5000).single()
        assertEquals("模拟商户", charge.peer)
        assertEquals(9.8, charge.amount, 0.001)
        assertEquals(0.0, EpayHtmlParser.parseBalance("余额：0.00元").balance, 0.001)
        assertThrows(EpayException::class.java) { EpayHtmlParser.parseBalance("余额：..元") }
    }

    @Test fun queuedInOrderAndNotRepeatedAfterPageChanges() {
        val next = row.copy(time = "000003", billNo = "124")
        assertEquals(listOf(row, next), monitor.accept(listOf(next, row), start + 5000))
        monitor.accept(emptyList(), start + 5500)
        assertTrue(monitor.accept(listOf(next), start + 6000).isEmpty())
        assertTrue(CardReceiptMonitor(start + 5000).accept(listOf(row), start + 6000).isEmpty())
    }
}
