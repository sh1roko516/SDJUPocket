package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BundledOfficialTest {
    @get:Rule val folder = TemporaryFolder()
    private val index = resource(BundledOfficial.INDEX_PATH)
    private val archive = resource(BundledOfficial.PACKAGE_PATH)
    private val bundle = BundledOfficial.verify(index, archive)
    private val afterExpiry = bundle.index.expiresAtMillis + 1

    private fun resource(name: String) =
        requireNotNull(javaClass.getResourceAsStream("/" + name.substringAfterLast('/'))).use { it.readBytes() }

    private fun store() = PluginStore(folder.root, nowMillis = { afterExpiry })

    @Test fun expiredFeedCannotBeImportedButTheApkCopyWorksOfflineAndSurvivesRestart() {
        assertThrows(IllegalArgumentException::class.java) { CatalogVerifier.verify(index, nowMillis = afterExpiry) }
        assertThrows(IllegalArgumentException::class.java) {
            CatalogVerifier.verifyPackage(bundle.index, bundle.entry, archive, afterExpiry)
        }
        val writer = store()
        val state = writer.observe("first")
        assertNull(bundle.restriction(state.value))
        var commits = 0
        writer.change("first", state.value, PluginChange.InstallBundled(bundle)) { commits++; it() }
        assertEquals(1, commits)
        val loaded = store().observe("first").value
        val item = loaded.plugins.single()
        assertEquals(CatalogKind.Official, item.catalogKind)
        assertEquals(bundle.pkg, item.pkg)
        assertFalse(item.enabled || item.blocked || item.canRollback)
        assertTrue(item.grants.isEmpty())
        assertFalse(loaded.directory(CatalogKind.Official).catalogDamaged)
        assertTrue(store().observe("other").value.plugins.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            writer.change("first", state.value, PluginChange.InstallBundled(bundle))
        }
    }

    @Test fun rejectedCommitAndQuotaLeaveNoCatalogOrInstallation() {
        val writer = store()
        val state = writer.observe("first")
        val before = state.value
        assertThrows(IllegalStateException::class.java) {
            writer.change("first", before, PluginChange.InstallBundled(bundle)) { error("account replaced") }
        }
        assertSame(before, state.value)
        val small = PluginStore(folder.root, quotaBytes = 1)
        assertThrows(IllegalArgumentException::class.java) {
            small.change("first", small.observe("first").value, PluginChange.InstallBundled(bundle))
        }
        val loaded = store().observe("first").value
        assertNull(loaded.directory(CatalogKind.Official).catalog)
        assertTrue(loaded.plugins.isEmpty() && loaded.quarantined.isEmpty())
    }

    @Test fun embeddedCopyCannotOverrideAnIdenticalLocalPackage() {
        val writer = store()
        val state = writer.observe("local")
        writer.change("local", state.value, PluginChange.Install(archive))
        val before = state.value
        assertThrows(IllegalArgumentException::class.java) {
            writer.change("local", before, PluginChange.InstallBundled(bundle, bundle.pkg.sha256))
        }
        assertSame(before, state.value)
        assertNull(before.plugins.single().catalogKind)
        assertNull(before.directory(CatalogKind.Official).catalog)
    }

    @Test fun changingEitherPinnedAssetIsRejectedAndReturnedCopiesAreIndependent() {
        assertThrows(IllegalArgumentException::class.java) { BundledOfficial.verify(index + 0, archive) }
        assertThrows(IllegalArgumentException::class.java) { BundledOfficial.verify(index, archive + 0) }
        bundle.bytes.fill(0)
        assertTrue(bundle.bytes.contentEquals(archive))
    }

    @Test fun newerDecisionsOutliveExpiryAndDoNotAllowConflictingCopies() {
        val old = bundle.index
        fun blocked(entry: CatalogEntry): Boolean {
            val later = CatalogSnapshot(
                old.source, old.fingerprint, old.contact, old.review, old.sequence + 1,
                old.issuedAtMillis + 1, old.expiresAtMillis, listOf(entry), old.key, emptySet(), null, "later",
            )
            assertFalse(later.isFresh(afterExpiry))
            return bundle.restriction(PluginState(directories = mapOf(CatalogKind.Official to PluginDirectory(catalog = later)))) != null
        }
        val next = bundle.entry.copy(version = "0.1.2")
        assertFalse(blocked(next))
        assertTrue(blocked(next.copy(revokedVersions = setOf(BundledOfficial.VERSION))))
        assertTrue(blocked(next.copy(minSafeVersion = next.version)))
        assertTrue(blocked(next.copy(status = "delisted")))
        assertTrue(blocked(bundle.entry.copy(sha256 = "0".repeat(64))))
    }

    @Test fun damagedOfficialHistoryCannotBeResetByTheEmbeddedCopy() {
        val writer = store()
        writer.change("me", writer.observe("me").value, PluginChange.InstallBundled(bundle))
        val slots = folder.root.walkTopDown().filter { it.name.startsWith("catalog-official") }.toList()
        assertEquals(2, slots.size)
        slots.forEach { it.writeText("unreadable") }
        val fresh = store()
        val state = fresh.observe("me").value
        assertTrue(state.directory(CatalogKind.Official).catalogDamaged)
        assertThrows(IllegalArgumentException::class.java) {
            fresh.change("me", state, PluginChange.InstallBundled(bundle, bundle.pkg.sha256))
        }
    }
}
