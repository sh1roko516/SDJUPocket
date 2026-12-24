package com.sh1roko.sdjupocket.data.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeLoginChannelsTest {
    private fun channel(
        id: String,
        enabled: Boolean = true,
        available: Boolean = true,
        autoRefresh: Boolean = true,
        isDefault: Boolean = false,
    ) = """{"id":"$id","name":"$id","enabled":$enabled,"available":$available,
        "supportsAutoRefresh":$autoRefresh,"isDefault":$isDefault}"""

    private fun listing(default: String, vararg channels: String) =
        """{"ok":true,"default_channel":"$default","channels":[${channels.joinToString(",")}]}"""

    @Test fun choosesTheRuntimeDefaultBeforeOtherEnabledChannels() {
        val raw = listing(
            "qbbrowser",
            channel("pcmgr", isDefault = false),
            channel("qbbrowser", isDefault = true),
        )
        assertEquals(listOf("qbbrowser", "pcmgr"), RuntimeLoginChannels.candidates(raw))
        assertEquals("qbbrowser", RuntimeLoginChannels.parseDocument(raw)?.first)
        assertTrue(RuntimeLoginChannels.isSelectable(raw, "pcmgr"))
        assertFalse(RuntimeLoginChannels.isSelectable(raw, "gameassist"))
    }

    @Test fun skipsDisabledAndUnavailableChannels() {
        val raw = listing(
            "gameassist",
            channel("pcmgr", available = false),
            channel("gameassist", enabled = false),
            channel("qbbrowser", autoRefresh = true),
            channel("wgc", autoRefresh = false),
            channel("appstore", enabled = false),
        )
        // A disabled default falls through to the enabled channels; auto-refresh capable
        // channels are preferred for the host's background token renewal.
        assertEquals(listOf("qbbrowser", "wgc"), RuntimeLoginChannels.candidates(raw))
        assertFalse(RuntimeLoginChannels.isSelectable(raw, "gameassist"))
        assertTrue(RuntimeLoginChannels.isSelectable(raw, "wgc"))
    }

    @Test fun fallsBackToKnownChannelOrderWhenMetadataIsMissing() {
        for (raw in listOf(null, "", "not json", "{}", """{"ok":false,"channels":[]}""")) {
            assertEquals(listOf("pcmgr", "qbbrowser"), RuntimeLoginChannels.candidates(raw))
        }
    }

    @Test fun anExplicitlyEmptyChannelListIsNotTreatedAsParseFailure() {
        val raw = listing("pcmgr", channel("pcmgr", available = false), channel("qbbrowser", enabled = false))
        assertEquals(emptyList<String>(), RuntimeLoginChannels.candidates(raw))
    }
}
