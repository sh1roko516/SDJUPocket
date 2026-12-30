package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.extensions.CatalogKind
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginDirectory
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.skipKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginReleasePlanTest {
    private val kind = CatalogKind.Community
    private val stable = CatalogEntry(
        "test.day", "Day", "test.source", "Author", "2.0.0", "day.sdplugin", "a".repeat(64),
        "stable", "1.0.0", "active", "", "Study", "Exams", "Changes",
        1, 1, 500, 42L, setOf(PluginCodec.EXAMS_READ), emptySet(), "proof",
    )
    private val prior = stable.copy(version = "1.0.0", sha256 = "b".repeat(64))
    private val installed = InstalledPlugin(
        PluginPackage(prior.id, prior.name, prior.version, prior.source, prior.permissions, emptyList(), prior.sha256),
        false, emptySet(), false, channel = "stable", catalogKind = kind,
    )

    private fun snapshot(vararg entries: CatalogEntry) = CatalogSnapshot(
        stable.source, "", "", "", 3, 0, 1000, entries.toList(), null, emptySet(), null, "hash",
    )

    @Test fun renewalIgnoresProofAndTimeButSurfacesPolicyOrPermissionChanges() {
        val old = snapshot(stable)
        assertTrue(snapshot(stable.copy(signature = "other", updatedAtMillis = 99L)).changesSince(old).isEmpty())
        val next = stable.copy(minSafeVersion = "2.0.0", revokedVersions = setOf("1.1.0"))
        val preview = stable.copy(channel = "preview")
        val changes = snapshot(next, preview).changesSince(old)
        assertEquals(2, changes.size)
        assertEquals(stable, changes.first().before)
        assertTrue(changes.first().changes.any { "2.0.0" in it })
        assertTrue(changes.first().changes.any { "1.1.0" in it })
        assertNull(changes.last().before)
        val changed = stable.copy(version = "3.0.0", permissions = setOf(PluginCodec.WEEK_READ), apiMin = 6, apiMax = 6)
        assertTrue("权限变动" in snapshot(changed).changesSince(old).single().changes)
    }

    @Test fun bothChannelsConstrainRecoveryWithoutOverridingTheSelectedUpdate() {
        val preview = stable.copy(channel = "preview", minSafeVersion = "1.5.0", revokedVersions = setOf("1.7.0"))
        val newIndex = snapshot(stable, preview)
        val state = PluginState(
            listOf(installed.copy(blocked = true)),
            directories = mapOf(kind to PluginDirectory(newIndex, skipped = setOf(stable.skipKey))),
        )
        val item = state.versions(kind, true).single()
        assertTrue(item.attention)
        assertEquals(stable, item.update!!.entry)
        assertFalse(item.update.skipped)
        assertEquals("1.5.0", item.update.minimum)
        assertEquals(listOf("1.7.0"), item.update.withdrawn)
        assertTrue("1.5.0" in newIndex.withdrawalNotice(stable.id, "1.0.0").orEmpty())
        assertTrue("预览版" in newIndex.withdrawalNotice(stable.id, "1.7.0").orEmpty())
        assertNull(newIndex.withdrawalNotice(stable.id, "2.0.0"))
        assertNull(state.versions(kind, false).single().update)
    }

    @Test fun withdrawingTheDirectoryReleaseDoesNotLabelTheInstalledVersionAsWithdrawn() {
        val removed = stable.copy(status = "revoked", revokedVersions = setOf("2.0.0"), reason = "fault")
        val state = PluginState(listOf(installed), directories = mapOf(kind to PluginDirectory(snapshot(removed))))
        val item = state.versions(kind, true).single()
        assertEquals("目录 2.0.0 · 安全撤回", item.directoryStatus)
        assertFalse(item.attention)
        assertNull(item.update)
        assertNull(state.versions(kind, false).single().directoryStatus)
    }

    @Test fun localAndOtherDirectoryEntriesWithAnIdenticalIdCannotOfferAnUpgrade() {
        val local = installed.copy(catalogKind = null, channel = null)
        val state = PluginState(listOf(local), directories = mapOf(kind to PluginDirectory(snapshot(stable))))
        assertNull(state.versions(null, true).single().listing)
        assertFalse(state.listings(kind).single().upgrade)
        assertTrue(state.versions(kind, true).isEmpty())
        val other = state.copy(plugins = listOf(installed.copy(catalogKind = CatalogKind.Official)))
        assertFalse(other.listings(kind).single().upgrade)
        assertNull(other.versions(CatalogKind.Official, true).single().update)
    }

    @Test fun anotherCommunityIsAnExplicitSwitchEvenForIdenticalBytes() {
        val target = CatalogKind.communities.last()
        val state = PluginState(
            listOf(installed),
            directories = mapOf(kind to PluginDirectory(snapshot(stable)), target to PluginDirectory(snapshot(prior))),
        )
        val offer = state.listings(target).single()
        assertEquals("可换源", offer.label)
        assertEquals(kind, offer.switchFrom)
        assertFalse(offer.upgrade || offer.skipped)
        assertEquals(stable, state.updateFor(installed))
        assertTrue(state.versions(target, true).isEmpty())
        val preview = PluginPage.Preview(installed.pkg, prior, kind = target)
        assertEquals(kind, preview.switchFrom(installed))
        assertNull(preview.blockedReason(installed, false, true))
        assertTrue(preview.blockedReason(installed, false, false) != null)
        assertTrue(preview.blockedReason(installed, true, true) != null)
        for (protected in listOf(installed.copy(catalogKind = CatalogKind.Official), installed.copy(channel = null, catalogKind = null))) {
            assertNull(preview.switchFrom(protected))
            assertTrue(preview.blockedReason(protected, false, true) != null)
        }
        assertEquals("普通下架", Listing(prior.copy(status = "delisted"), target, state).label)
    }

    @Test fun selectionSurvivesMissingNeighboursAndRestoresToABoundSource() {
        val second = CatalogKind.communities[1]
        val last = CatalogKind.communities.last()
        val state = PluginState(
            listOf(installed.copy(catalogKind = last)),
            directories = mapOf(second to PluginDirectory(catalogDamaged = true), last to PluginDirectory(snapshot(stable))),
        )
        assertEquals(ExtensionSection.Community, state.initialSection())
        assertEquals(ExtensionSection.Community, ExtensionSection.forKind(last))
        val selected = state.selectedCommunity(null)
        assertEquals(last, selected)
        assertEquals(last, state.copy(plugins = emptyList()).selectedCommunity(selected.slot))
        assertEquals(last, state.selectedCommunity(1))
        assertEquals(second, state.selectedCommunity(second.slot))
        assertEquals(last, ExtensionSection.Community.source(last))
        assertEquals(CatalogKind.Official, ExtensionSection.Official.source(last))
        assertNull(ExtensionSection.Local.source(last))
        assertEquals(kind, state.availableSource)
        assertEquals(ExtensionSection.Community, state.copy(plugins = emptyList()).initialSection())
    }

    @Test fun outdatedHostAndPermissionMismatchHaveDifferentRemedies() {
        val future = stable.copy(apiMin = PluginCodec.API + 1, apiMax = PluginCodec.API + 1)
        val invalid = stable.copy(permissions = setOf(PluginCodec.WEEK_READ))
        val unknown = stable.copy(permissions = setOf("example.read"))
        assertTrue("API ${PluginCodec.API + 1}" in future.incompatibility())
        assertTrue("API 6" in invalid.incompatibility())
        assertTrue("example.read" in unknown.incompatibility())
        assertTrue(listOf(future, invalid, unknown).none { it.compatible })
    }
}
