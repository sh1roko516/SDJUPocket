package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginExample
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginImportTest {
    private val note = PluginExample.Note
    private val bytes = checkNotNull(javaClass.getResourceAsStream("/${note.path}")).use(PluginCodec::read)
    private val pkg = note.preview(bytes)
    private val installed = InstalledPlugin(pkg, enabled = true, grants = emptySet(), canRollback = false)
    private val signed = installed.copy(channel = "stable")
    private val earlier = installed.copy(pkg = pkg.copy(version = "0.0.1", sha256 = "1".repeat(64)))
    private val entry = CatalogEntry(
        pkg.id, pkg.name, pkg.source, "author", pkg.version, "sample.sdplugin", pkg.sha256, "stable",
        "0.0.1", "active", "", "", "", "", pkg.apiMin, pkg.apiMax, bytes.size, 0, pkg.permissions, emptySet(), "",
    )

    @Test fun onlyTheSameLocalBytesOpenInstalledDetailsFromAnExample() {
        val preview = PluginPage.Preview(pkg, null, note)
        assertNull(preview.blockedReason(null, quarantined = false, fresh = false))
        assertNotNull(preview.blockedReason(null, quarantined = true, fresh = true))
        assertTrue(preview.matchesExample(installed))
        for (other in listOf(earlier, signed, installed.copy(pkg = pkg.copy(sha256 = "a".repeat(64))))) {
            assertFalse(preview.matchesExample(other))
            assertNotNull(preview.blockedReason(other, quarantined = false, fresh = true))
        }
        assertThrows(IllegalArgumentException::class.java) { PluginPage.Preview(pkg, entry, note) }
    }

    @Test fun pickedFilesAndCatalogPackagesKeepTheirOriginalVerificationRules() {
        val local = PluginPage.Preview(pkg, null)
        assertFalse(local.matchesExample(installed))
        assertNull(local.blockedReason(earlier, false, false))
        assertNotNull(local.blockedReason(installed, false, true))
        assertNotNull(local.blockedReason(earlier.copy(channel = "stable"), false, true))
        assertNotNull(local.blockedReason(earlier.copy(pkg = earlier.pkg.copy(source = "other")), false, true))
        val catalog = PluginPage.Preview(pkg, entry)
        assertNotNull(catalog.blockedReason(null, false, false))
        assertNotNull(catalog.blockedReason(earlier, false, true))
        assertNull(catalog.blockedReason(earlier.copy(channel = "stable"), false, true))
    }
}
