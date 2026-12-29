package com.sh1roko.sdjupocket.extensions.catalog

import com.sh1roko.sdjupocket.core.network.Reply
import com.sh1roko.sdjupocket.core.network.Transport
import java.io.IOException
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.Headers
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class CatalogRemoteTest {
    private val url = "https://example.org/addons/index.json"
    private val entry = CatalogEntry(
        "test.note", "Note", "test", "Example", "1.0.0", "note-1.sdplugin",
        "a".repeat(64), "stable", "1.0.0", "active", "", "Notes", "Local", "First",
        1, 1, 3, 1L, emptySet(), emptySet(), "",
    )
    private val reply = Reply(200, Headers.Builder().build(), byteArrayOf(1, 2, 3), false)

    @Test fun validatesWithoutFetchingOrNormalizingTraversal() {
        assertEquals(url, CatalogRemote.validateIndexUrl("HTTPS://EXAMPLE.ORG:443/addons/index.json"))
        assertEquals(CatalogRemote.OFFICIAL_INDEX, CatalogRemote.validateIndexUrl(CatalogRemote.OFFICIAL_INDEX))
        for (invalid in listOf(
            "http://example.org/index", "https://example.org/", "https://a:b@example.org/i",
            "https://@example.org/i", "$url?secret=1", "$url#", "$url/../i", "$url/%2e%2e/i",
            "$url/%252e%252e/i", "$url/%2fother", "$url\\other", "$url%5cother",
            "https://localhost/i", "https://test.local/i", "https://192.168.5.9/i", "https://127.1/i",
            "https://[::1]/i", "https://[fc00::1]/i", "https://[::ffff:127.0.0.1]/i",
        )) {
            assertThrows(IllegalArgumentException::class.java) { CatalogRemote.validateIndexUrl(invalid) }
        }
    }

    @Test fun gitHubSyntheticDnsIsScopedToThatHttpsHost() {
        val vpn = InetAddress.getByAddress(byteArrayOf(198.toByte(), 18, 0, 2))
        val addresses = listOf(vpn)
        val dns = CatalogDns(object : Dns {
            override fun lookup(hostname: String) = addresses
        })
        assertEquals(addresses, dns.lookup("raw.githubusercontent.com"))
        assertThrows(IOException::class.java) { dns.lookup("raw.githubusercontent.com.example.org") }
        assertThrows(IllegalArgumentException::class.java) {
            CatalogRemote.validateIndexUrl("https://198.18.0.2/index.json")
        }
    }

    @Test fun refusesAnEntireMixedDnsAnswer() {
        val public = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
        val local = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))
        val fake = object : Dns {
            override fun lookup(hostname: String) = listOf(public, local)
        }
        assertThrows(IOException::class.java) { CatalogDns(fake).lookup("example.org") }
    }

    @Test fun readsOnlyTheBoundedIndexAndItsSiblingWithoutCredentials() = runBlocking {
        val targets = mutableListOf<Pair<String, Int>>()
        val transport = Transport { request, limit ->
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            targets.add(request.url.toString() to limit)
            reply
        }
        assertArrayEquals(reply.bytes, CatalogRemote.fetch(url, null, transport))
        assertArrayEquals(reply.bytes, CatalogRemote.fetch(url, entry, transport))
        assertEquals(
            listOf(url to CatalogVerifier.MAX_INDEX_BYTES, "https://example.org/addons/note-1.sdplugin" to 3),
            targets,
        )
    }

    @Test fun rejectsRebasingRedirectsWrongSizesAndSensitiveFailureDetails() {
        fun rejects(row: CatalogEntry, transport: Transport) =
            assertThrows(IllegalArgumentException::class.java) { runBlocking { CatalogRemote.fetch(url, row, transport) } }
        rejects(entry.copy(file = "../other.sdplugin"), Transport { _, _ -> error("unexpected fetch") })
        rejects(entry, Transport { _, _ -> reply.copy(status = 302, redirect = true) })
        rejects(entry, Transport { _, _ -> reply.copy(bytes = byteArrayOf(1)) })
        val failure = rejects(entry, Transport { _, _ -> throw IOException("Unexpected response from $url") })
        assertFalse(failure.message.orEmpty().contains("example.org"))
    }
}
