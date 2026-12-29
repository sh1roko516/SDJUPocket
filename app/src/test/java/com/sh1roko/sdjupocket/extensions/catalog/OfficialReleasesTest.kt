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

class OfficialReleasesTest {
    private val tag = "https://github.com/sh1roko516/SDJUPocket-Components/releases/download/catalog-3/"
    private val cdn = "https://release-assets.githubusercontent.com/github-production-release-asset/" +
        "1516596032/d412ba0b-61aa-4693-9b9f-142741807693?sig=example%2Fonly"
    private val payload = byteArrayOf(1, 2, 3)
    private val ok = Reply(200, Headers.Builder().build(), payload, false)
    private val missing = ok.copy(status = 404)
    private val entry = CatalogEntry(
        "test.note", "Note", "test", "Example", "1.0.0", "note-1.sdplugin",
        "a".repeat(64), "stable", "1.0.0", "active", "", "Notes", "Local", "First",
        1, 1, payload.size, 1L, emptySet(), emptySet(), "",
    )

    private fun redirect(location: String) = Reply(
        302, Headers.Builder().add("Location", location).build(), byteArrayOf(), true,
    )

    private fun refuses(action: suspend () -> Unit) =
        assertThrows(IllegalArgumentException::class.java) { runBlocking { action() } }

    @Test fun discoversAnIndexOnceAndPinsTheArchiveToItsSequence() = runBlocking {
        val requests = mutableListOf<Pair<String, Int>>()
        val releases = OfficialReleases(Transport { request, limit ->
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
            assertNull(request.header("Referer"))
            requests.add(request.url.toString() to limit)
            when (request.url.toString()) {
                OfficialReleases.LATEST -> redirect(tag + "index.json")
                tag + "index.json", tag + entry.file -> redirect(cdn)
                cdn -> ok
                else -> error("unexpected URL")
            }
        })
        val result = releases.index()
        result.checkSequence(3)
        assertThrows(IllegalArgumentException::class.java) { result.checkSequence(4) }
        assertArrayEquals(payload, result.bytes)
        assertArrayEquals(payload, releases.download(3, entry))
        val limit = CatalogVerifier.MAX_INDEX_BYTES
        assertEquals(
            listOf(
                OfficialReleases.LATEST to limit, tag + "index.json" to limit, cdn to limit,
                tag + entry.file to entry.size, cdn to entry.size,
            ), requests,
        )
    }

    @Test fun onlyMissingLatestFallsBackToTheLegacyFeed() = runBlocking {
        val urls = mutableListOf<String>()
        val releases = OfficialReleases(Transport { request, _ ->
            urls.add(request.url.toString())
            if (request.url.toString() == OfficialReleases.LATEST) missing else ok
        })
        val index = releases.index()
        index.checkSequence(2)
        assertThrows(IllegalArgumentException::class.java) { index.checkSequence(3) }
        assertArrayEquals(payload, releases.download(2, entry))
        assertEquals(
            listOf(OfficialReleases.LATEST, OfficialReleases.PREVIEW,
                OfficialReleases.PREVIEW.substringBeforeLast('/') + "/" + entry.file), urls,
        )
    }

    @Test fun rejectsCrossRepoRebasingAndNonHttpsTargetsWithoutFollowingThem() {
        for (url in listOf(
            tag.replace("catalog-3", "catalog-2") + "index.json",
            tag.replace("catalog-3", "catalog-03") + "index.json",
            tag.replace("sh1roko516", "other") + "index.json",
            tag + "../catalog-3/index.json", tag + "other.json", tag + "index.json?secret=1",
            cdn.replace("1516596032", "1"), cdn.replace("https:", "http:"),
            cdn.replace("https://", "https://user@"), cdn.replace(".com/", ".com.evil/"),
            cdn.replace(".com/", ".com:8443/"), cdn.replace(".com/", ".com/%2e%2e/"),
            cdn + "#anchor", "//127.0.0.1/path", OfficialReleases.LATEST,
        )) {
            var count = 0
            val releases = OfficialReleases(Transport { _, _ -> count++; redirect(url) })
            val error = refuses { releases.index() }
            assertFalse(error.message.orEmpty().contains("sig="))
            assertEquals(1, count)
        }
    }

    @Test fun neverFallsBackFromFailedOrRepeatedHops() {
        for (chain in listOf(
            listOf(ok.copy(status = 429)),
            listOf(redirect(tag + "index.json"), missing),
            listOf(redirect(tag + "index.json"), redirect(tag + "index.json")),
            listOf(redirect(tag + "index.json"), redirect(cdn), redirect(cdn)),
            listOf(redirect(cdn), ok.copy(bytes = ByteArray(CatalogVerifier.MAX_INDEX_BYTES + 1))),
        )) {
            var count = 0
            val releases = OfficialReleases(Transport { _, _ -> chain[count++] })
            refuses { releases.index() }
            assertEquals(chain.size, count)
        }
    }

    @Test fun rejectsChangedArchiveNamesSizesAndLeakedUrls() {
        val releases = OfficialReleases(Transport { _, _ -> ok })
        refuses { releases.download(3, entry.copy(size = 2)) }
        refuses { releases.download(3, entry.copy(file = "../other.sdplugin")) }
        refuses { releases.download(3, entry.copy(file = "file.sdplugin?key=1")) }
        val failure = refuses {
            OfficialReleases(Transport { _, _ -> throw IOException(cdn) }).index()
        }
        assertFalse(failure.message.orEmpty().contains("sig="))
    }

    @Test fun communityFeedsCannotOptIntoTheReleasePolicy() {
        val source = Transport { _, _ -> redirect(tag + "index.json") }
        refuses { CatalogRemote.fetch(OfficialReleases.LATEST, null, source) }
        val synthetic = InetAddress.getByAddress(byteArrayOf(198.toByte(), 18, 1, 42))
        val dns = object : Dns {
            override fun lookup(hostname: String) = listOf(synthetic)
        }
        val official = CatalogDns(dns, official = true)
        assertEquals(listOf(synthetic), official.lookup("github.com"))
        assertEquals(listOf(synthetic), official.lookup("release-assets.githubusercontent.com"))
        assertThrows(IOException::class.java) { official.lookup("github.com.example.org") }
        assertThrows(IOException::class.java) { CatalogDns(dns).lookup("github.com") }
    }
}
