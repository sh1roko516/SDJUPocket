package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.EpayException
import com.sh1roko.sdjupocket.data.remote.cas.casFailureMessage
import com.sh1roko.sdjupocket.data.remote.epay.EpayHtmlParser
import java.net.UnknownHostException
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorMessagesTest {
    @Test fun diagnosticsFromLibrariesDoNotReachTheScreen() {
        assertEquals("加载失败，请稍后重试", ErrorMessages.friendly(java.io.IOException("ticket=private-field")))
        assertEquals("网络不可用，请检查网络后重试", ErrorMessages.friendly(java.io.IOException("timeout?ticket=x")))
    }

    @Test fun loginFailuresExposeOnlyKnownReasonsAndAnOptionalNumericCount() {
        val data = JSONObject().put("code", "PASSERROR").put("data", "3")
        assertEquals("学号或密码错误（已失败 3 次）", casFailureMessage(data))
        assertEquals("学号或密码错误", casFailureMessage(data.put("data", "private-field")))
        assertFalse(casFailureMessage(data.put("code", "private-field")).contains("private-field"))
    }

    @Test fun responsesAndParserDiagnosticsStayOffscreen() {
        val diagnostic = "private-field"
        assertFalse(ErrorMessages.friendly(JSONException(diagnostic)).orEmpty().contains(diagnostic))
        for (body in listOf("<html>$diagnostic</html>", """{"retcode":99,"retmsg":"$diagnostic"}""")) {
            val error = assertThrows(EpayException::class.java) { EpayHtmlParser.parseElectric(body) }
            assertFalse(error.message.orEmpty().contains(diagnostic))
        }
        val expired = assertThrows(EpayException::class.java) {
            EpayHtmlParser.parseElectric("""{"retcode":99,"retmsg":"会话失效 $diagnostic"}""")
        }
        assertEquals("电费会话已过期", expired.message)
    }

    @Test fun onlyOfflineFallbacksClaimToShowCachedData() {
        val error = UnknownHostException("example.invalid")
        assertFalse(ErrorMessages.friendly(error).orEmpty().contains("缓存"))
        assertTrue(ErrorMessages.friendly(error, cached = true).orEmpty().contains("缓存"))
    }
}
