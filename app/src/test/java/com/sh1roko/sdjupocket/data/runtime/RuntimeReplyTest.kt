package com.sh1roko.sdjupocket.data.runtime

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuntimeReplyTest {
    @Test fun rejectsBrokenChallengesBeforeChoosingAChannel() {
        val reply = JSONObject("""{"session_id":"s","qr_b64":"test","expires_in":60}""")
        assertEquals(61_000L, RuntimeReply.challenge(reply, false, 1000)?.expiresAtMillis)
        assertNull(RuntimeReply.challenge(reply, true))
        reply.put("ok", true)
        assertEquals("s", RuntimeReply.challenge(reply, true)?.id)
        for (value in listOf(0, -1, 601, JSONObject.NULL)) {
            assertNull(RuntimeReply.challenge(reply.put("expires_in", value), true))
        }
        reply.put("expires_in", 60)
        assertNull(RuntimeReply.challenge(reply.put("qr_b64", JSONObject.NULL), true))
        assertNull(RuntimeReply.challenge(reply.put("qr_b64", "a".repeat(500_000)), true))
        assertNull(RuntimeReply.challenge(reply.put("qr_b64", "test").put("session_id", "null"), true))
    }

    @Test fun codeMustBeAStringInASuccessfulResponse() {
        val obj = JSONObject("""{"ret":0,"code":"example"}""")
        assertEquals("example", RuntimeReply.loginCode(obj))
        assertNull(RuntimeReply.loginCode(obj.put("ret", 0.5)))
        obj.put("ret", 0)
        for (code in listOf(0, "null", " ", JSONObject.NULL)) assertNull(RuntimeReply.loginCode(obj.put("code", code)))
    }

    @Test fun ambiguousAccountsCannotBeUsedForRenewal() {
        val obj = JSONObject("""{"current":null,"accounts":[{"id":"a","current":true}]}""")
        assertEquals("a", RuntimeReply.currentAccount(obj))
        assertNull(RuntimeReply.currentAccount(obj.put("current", "b")))
        obj.put("current", "a")
        obj.getJSONArray("accounts").put(JSONObject("""{"id":"b","current":true}"""))
        assertNull(RuntimeReply.currentAccount(obj))
        assertNull(RuntimeReply.currentAccount(JSONObject("""{"current":null}""")))
    }
}
