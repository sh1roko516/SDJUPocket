package com.sh1roko.sdjupocket.data.remote.elec

import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.data.remote.epay.EpayHtmlParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MiniCardParserTest {
    private fun response(data: JSONObject) = JSONObject().put("retcode", "0").put("data", data)
    private fun notice(status: String, content: String = "") = MiniCardParser.notice(
        response(JSONObject().put("data", JSONObject().put("notifyStatus", status).put("notifyContent", content))),
    )

    @Test fun accountBoundBalanceUsesFenAndAcceptsZero() {
        val account = JSONObject().put("stuempno", "demo").put("balance", 1234)
        assertEquals(12.34, MiniCardParser.balance(response(account), "demo"), 0.001)
        assertThrows(ElecException::class.java) { MiniCardParser.balance(response(account), "other") }
        account.put("balance", "0")
        assertEquals(0.0, MiniCardParser.balance(response(account), "demo"), 0.001)
        account.remove("balance")
        assertThrows(ElecException::class.java) { MiniCardParser.balance(response(account), "demo") }
    }

    @Test fun onlyValidCodesAreAccepted() {
        val data = JSONObject().put("qrcode", "example")
        assertEquals("example", MiniCardParser.code(response(data)))
        assertThrows(ElecException::class.java) { MiniCardParser.code(response(data).put("retcode", 1)) }
        assertThrows(ElecException::class.java) { MiniCardParser.code(response(JSONObject())) }
        assertThrows(ElecException::class.java) { MiniCardParser.code(response(data.put("qrcode", JSONObject.NULL))) }
    }

    @Test fun notificationNeverTreatsPendingOrUnknownAsPaid() {
        for (value in listOf(JSONObject.NULL, JSONObject(), "", "{}")) {
            assertEquals(CodeNotice.Waiting, MiniCardParser.notice(response(JSONObject().put("data", value))))
        }
        assertEquals(CodeNotice.Processing, notice("wip"))
        assertEquals(CodeNotice.Result(false, null), notice("failed", "支付10元"))
        assertThrows(ElecException::class.java) { notice("unexpected") }
        assertThrows(ElecException::class.java) { MiniCardParser.notice(JSONObject()) }
    }

    @Test fun paymentAmountIsOptionalAndMustBeExplicit() {
        assertEquals(CodeNotice.Result(true, 9.8), notice("success", "消费成功，9.80元，余额20元"))
        assertEquals(CodeNotice.Result(true, 4.2), notice("success", "支付金额：4.2元"))
        assertEquals(CodeNotice.Result(true, null), notice("success", "支付成功，余额22元"))
        assertEquals(CodeNotice.Result(true, null), notice("success", "消费3元，支付2元"))
    }

    @Test fun expiredSessionIsNotAZeroBalanceOrEmptyHistory() {
        val challenge = "<html><body><script>/* sdp session verify location */</script></body></html>"
        assertThrows(EpayException::class.java) { EpayHtmlParser.parseTransactions(challenge) }
        assertThrows(EpayException::class.java) { EpayHtmlParser.parseBalance(challenge) }
        val normal = challenge.replace("<body>", "<body><div>余额：42.50元</div>")
        assertEquals(42.50, EpayHtmlParser.parseBalance(normal).balance, 0.001)
        assertThrows(EpayException::class.java) { EpayHtmlParser.parseTransactions(normal) }
    }
}
