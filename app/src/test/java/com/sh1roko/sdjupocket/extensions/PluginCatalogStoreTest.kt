package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.extensions.PluginChange.Enable
import com.sh1roko.sdjupocket.extensions.PluginChange.Grant
import com.sh1roko.sdjupocket.extensions.PluginChange.ImportCatalog
import com.sh1roko.sdjupocket.extensions.PluginChange.Install
import com.sh1roko.sdjupocket.extensions.PluginChange.InstallFromCatalog
import com.sh1roko.sdjupocket.extensions.PluginChange.Remove
import com.sh1roko.sdjupocket.extensions.PluginChange.Rollback
import com.sh1roko.sdjupocket.extensions.PluginChange.SelectChannel
import com.sh1roko.sdjupocket.extensions.PluginChange.SkipVersion
import com.sh1roko.sdjupocket.extensions.PluginCodec.WEEK_READ
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier
import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginCatalogStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = NOW
    private val signer = key()
    private val first = archive(1)
    private val second = archive(2)
    private val third = archive(3)
    private val accountDir get() = folder.root.resolve(hash(ACCOUNT.toByteArray()))
    private val cache get() = accountDir.resolve("catalog-v1.bin")
    private fun open() = PluginStore(folder.root, nowMillis = { now })
    private fun PluginStore.state(owner: String = ACCOUNT) = observe(owner).value
    private fun PluginStore.plugin(id: String = ID) = state().plugins.single { it.pkg.id == id }
    private fun PluginStore.entry(id: String = ID, kind: CatalogKind = CatalogKind.Community) =
        state().directory(kind).run { catalog!!.entries.single { it.id == id && it.channel == channel } }
    private fun PluginStore.apply(action: PluginChange, owner: String = ACCOUNT) = change(owner, state(owner), action)
    private fun PluginStore.reject(action: PluginChange) {
        val before = state()
        assertThrows(IllegalArgumentException::class.java) { apply(action) }
        assertSame(before, state())
    }

    private fun PluginStore.installEnabled() {
        apply(index(1))
        apply(InstallFromCatalog(first, entry()))
        apply(Grant(ID, READ, true))
        apply(Enable(ID, true))
    }

    @Test fun namesDoNotConferOfficialStatusOrRestrictOtherChannels() {
        val store = open()
        val id = "pocket.components.exams"
        val source = "pocket.components"
        val bytes = archive(1, id, source)
        val draft = index(1, row(bytes), source)
        store.reject(draft.copy(kind = CatalogKind.Official))
        store.apply(draft)
        store.apply(InstallFromCatalog(bytes, store.entry(id)))
        val installed = open().state().plugins.single()
        assertEquals(CatalogKind.Community, installed.catalogKind)
        store.reject(Install(archive(2, id, source), installed.pkg.sha256))
        store.apply(Remove(id))
        store.apply(Install(bytes))
        assertNull(open().state().plugins.single().catalogKind)
    }

    @Test fun signedWeekPackageRequiresConsentOnInstallUpdateAndRollback() {
        val original = weekPackage()
        val store = open()
        val draft = index(1, row(original, minimum = "0.1.0"), COMPONENTS)
        // Even a correctly signed copy from a test publisher cannot claim the official identity.
        store.reject(draft.copy(kind = CatalogKind.Official))
        store.apply(draft)
        assertTrue(store.state().catalog!!.signed)
        store.apply(InstallFromCatalog(original, store.entry(WEEK)))
        val installed = store.state().plugins.single()
        assertEquals(CatalogKind.Community, installed.catalogKind)
        assertFalse(installed.enabled || installed.grants.isNotEmpty())
        val pkg = installed.pkg
        assertEquals(hash(original), pkg.sha256)
        assertEquals("一周课程", pkg.name)
        assertEquals("0.1.0", pkg.version)
        assertEquals(6, pkg.apiMin)
        assertEquals(6, pkg.apiMax)
        assertEquals(setOf(WEEK_READ), pkg.permissions)
        val card = pkg.cards.single()
        assertEquals("$WEEK/week", card.id)
        assertEquals(PluginNode.Group(listOf(PluginNode.ScheduleWeek)), card.display().root)
        assertEquals("$WEEK/page.timetable", pkg.pages.single().id)
        assertEquals(listOf(card.id), pkg.pages.single().cardIds)

        store.reject(Enable(WEEK, true))
        store.reject(Grant(WEEK, PluginCodec.COURSE_READ, true))
        store.apply(Grant(WEEK, WEEK_READ, true))
        assertFalse(store.state().allows(pkg, WEEK_READ))
        store.apply(Enable(WEEK, true))
        val enabled = store.state()
        assertTrue(enabled.allows(pkg, WEEK_READ))
        assertFalse(enabled.allows(pkg, PluginCodec.COURSE_READ))
        assertTrue(open().state().allows(pkg, WEEK_READ))
        store.apply(Grant(WEEK, WEEK_READ, false))
        assertFalse(open().state().allows(pkg, WEEK_READ))
        store.reject(Enable(WEEK, true))
        store.apply(Grant(WEEK, WEEK_READ, true))
        store.apply(Enable(WEEK, true))
        assertFalse(store.state().allows(pkg, WEEK_READ, enabled.revision))

        val next = weekArchive("0.1.1")
        store.apply(index(2, row(next, minimum = "0.1.0"), COMPONENTS))
        store.apply(InstallFromCatalog(next, store.entry(WEEK), pkg.sha256))
        val restored = open()
        val updated = restored.plugin(WEEK)
        assertEquals("0.1.1", updated.pkg.version)
        assertEquals("0.1.0", updated.rollbackVersion)
        assertFalse(updated.enabled || updated.grants.isNotEmpty())
        restored.apply(Grant(WEEK, WEEK_READ, true))
        restored.apply(Enable(WEEK, true))
        assertTrue(restored.state().allows(updated.pkg, WEEK_READ))
        assertFalse(restored.state().allows(pkg, WEEK_READ))
        restored.apply(Rollback(WEEK))
        assertEquals(installed, open().plugin(WEEK))
        restored.reject(Enable(WEEK, true))
    }

    @Test fun weekSafetyFloorAndRevocationSurviveRestartWithoutDisablingStudyDay() {
        val original = weekPackage()
        val next = weekArchive("0.1.1")
        val day = BundledOfficial.ID
        val resource = "/" + BundledOfficial.PACKAGE_PATH.substringAfterLast('/')
        val study = requireNotNull(javaClass.getResourceAsStream(resource)).use(PluginCodec::read)
        val peer = row(study, minimum = "0.1.0")
        fun catalog(sequence: Int, week: ByteArray, minimum: String = "0.1.0", status: String = "active") =
            index(sequence, peer + "," + row(week, minimum = minimum, status = status), COMPONENTS)

        val store = open()
        store.apply(catalog(1, original))
        store.apply(InstallFromCatalog(study, store.entry(day)))
        val studyPkg = store.plugin(day).pkg
        for (permission in studyPkg.permissions) store.apply(Grant(day, permission, true))
        store.apply(Enable(day, true))
        store.apply(InstallFromCatalog(original, store.entry(WEEK)))
        store.apply(catalog(2, next))
        store.apply(InstallFromCatalog(next, store.entry(WEEK), hash(original)))
        store.apply(Grant(WEEK, WEEK_READ, true))
        store.apply(Enable(WEEK, true))
        val current = store.plugin(WEEK)
        assertTrue(current.canRollback)
        store.apply(catalog(3, next, minimum = "0.1.1"))
        val restored = open()
        assertTrue(restored.state().allows(current.pkg, WEEK_READ))
        assertFalse(restored.plugin(WEEK).canRollback)
        restored.reject(Rollback(WEEK))
        restored.reject(catalog(4, next, minimum = "0.1.0"))
        restored.apply(catalog(4, next, minimum = "0.1.1", status = "revoked"))
        val revoked = open()
        assertTrue(revoked.plugin(WEEK).blocked)
        assertFalse(revoked.state().allows(current.pkg, WEEK_READ))
        revoked.reject(Grant(WEEK, WEEK_READ, true))
        revoked.reject(Enable(WEEK, true))
        revoked.reject(Rollback(WEEK))
        assertTrue(revoked.state().allows(studyPkg, PluginCodec.COURSE_READ))
        assertFalse(revoked.state().allows(studyPkg, WEEK_READ))
    }

    @Test fun unsignedCommunityBindsUrlAndExactPackageWithoutTakingOverExistingTrust() {
        val url = "https://example.org/catalog/index.json"
        val store = open()
        val initial = plainIndex(1, first, url)
        assertThrows(IllegalArgumentException::class.java) { CatalogVerifier.verify(initial.bytes, nowMillis = now) }
        store.reject(initial.copy(kind = CatalogKind.Official, indexUrl = null))
        store.reject(initial.copy(indexUrl = "http://example.org/unsafe.json"))
        store.reject(initial.copy(bytes = plainIndex(1, second, url).bytes))
        store.apply(initial)
        val restored = open()
        val directory = restored.state().directory(CatalogKind.Community)
        assertTrue(directory.matchesIndex(initial.bytes))
        assertFalse(directory.catalog!!.signed)
        assertEquals(url, directory.indexUrl)
        restored.reject(InstallFromCatalog(second, restored.entry()))
        restored.apply(InstallFromCatalog(first, restored.entry()))
        restored.apply(Grant(ID, READ, true))
        restored.apply(Enable(ID, true))
        val old = restored.plugin()
        assertTrue(open().plugin().enabled)
        old.settingsOrigin.validate()
        assertFalse(old.settingsOrigin.accepts(SettingsOrigin(old.pkg.source, old.pkg.sha256)))
        restored.reject(plainIndex(2, second))
        restored.reject(plainIndex(2, second, "https://example.org/other.json"))
        restored.reject(index(2, row(second)).copy(indexUrl = url))
        restored.apply(plainIndex(2, second, url))
        restored.apply(InstallFromCatalog(second, restored.entry(), old.pkg.sha256))
        assertFalse(restored.plugin().settingsOrigin.accepts(old.settingsOrigin))
        assertFalse(restored.plugin().enabled)
        val afterUpdate = open()
        afterUpdate.apply(Rollback(ID))
        assertEquals(old.settingsOrigin, afterUpdate.plugin().settingsOrigin)
        assertTrue(afterUpdate.plugin().grants.isEmpty())
        afterUpdate.apply(Remove(ID))
        afterUpdate.apply(PluginChange.ForgetDirectory(CatalogKind.Community))
        afterUpdate.apply(initial)
        afterUpdate.apply(InstallFromCatalog(first, afterUpdate.entry()))
        assertFalse(afterUpdate.plugin().settingsOrigin.accepts(old.settingsOrigin))
    }

    @Test fun signedCommunityCannotDowngradeAndFileUpdatesKeepTrustedUrl() {
        val store = open()
        val url = "https://example.org/catalog/index.json"
        store.apply(index(1).copy(indexUrl = url))
        store.reject(plainIndex(2, second, url))
        store.reject(index(2).copy(indexUrl = "https://example.org/other.json"))
        store.apply(index(2, row(second)))
        assertEquals(url, open().state().directory(CatalogKind.Community).indexUrl)
    }

    @Test fun communityChoicesDoNotFallThroughToTheOfficialDirectory() {
        val store = open()
        val official = CatalogKind.Official
        store.installEnabled()
        store.apply(index(2, row(first) + "," + row(second, channel = "preview")))
        store.apply(SelectChannel("preview"))
        val preview = store.entry()
        store.apply(SkipVersion(preview, true))
        val restored = open()
        assertEquals(CatalogKind.Community, restored.plugin().catalogKind)
        assertEquals("preview", restored.state().directory(CatalogKind.Community).channel)
        assertTrue(restored.state().isSkipped(preview))
        assertEquals(PluginDirectory(), restored.state().directory(official))
        restored.reject(SelectChannel("preview", official))
        restored.reject(SkipVersion(preview, false, official))
        restored.reject(InstallFromCatalog(second, preview, restored.plugin().pkg.sha256, official))
        restored.reject(PluginChange.ForgetDirectory(official))
    }

    @Test fun copiedCatalogIsIsolatedAndDoesNotBreakRollbackInItsOriginalDirectory() {
        val store = open()
        store.installEnabled()
        store.apply(index(2, row(second)))
        store.apply(InstallFromCatalog(second, store.entry(), store.plugin().pkg.sha256))
        cache.copyTo(accountDir.resolve("catalog-official-v1.bin"))
        val restored = open()
        val official = CatalogKind.Official
        assertTrue(restored.state().directory(official).catalogDamaged)
        assertNull(restored.state().directory(official).catalog)
        assertFalse(restored.state("other").directory(official).catalogDamaged)
        assertFalse(restored.state().catalogDamaged)
        restored.reject(PluginChange.ForgetDirectory(official))
        assertEquals("1.0.0", restored.plugin().rollbackVersion)
        restored.apply(Rollback(ID))
        assertEquals(CatalogKind.Community, open().plugin().catalogKind)
        assertEquals("1.0.0", open().plugin().pkg.version)
    }

    @Test fun pinsOnePublisherPerDirectoryAndRetainsRotationAndSequenceAfterRestart() {
        val store = open()
        val draft = index(1)
        store.reject(draft.copy(fingerprint = "0".repeat(64)))
        store.reject(draft.copy(sequence = 2))
        store.installEnabled()
        val next = key()
        val other = index(2, source = "test.other", publisher = next)
        store.reject(other)
        store.reject(index(2, source = "test.other"))
        store.reject(index(2, publisher = next))
        store.apply(other, "another")
        assertEquals("test.other", store.state("another").catalog!!.source)
        assertTrue(store.state("another").plugins.isEmpty())
        store.apply(index(2, publisher = next, previous = signer))
        val restored = open()
        assertEquals(hash(next.public.encoded), restored.state().catalog!!.fingerprint)
        assertTrue(restored.plugin().enabled)
        restored.reject(draft)
        restored.reject(index(2, publisher = next, previous = signer))
        restored.reject(index(3))
        assertEquals(2, open().state().catalog!!.sequence)
        val foreign = folder.root.resolve(hash("another".toByteArray())).resolve(cache.name)
        cache.copyTo(foreign, overwrite = true)
        assertTrue(open().state("another").catalogDamaged)
        assertFalse(open().state().catalogDamaged)
    }

    @Test fun legacyDirectoryAndNewCommunityHaveIndependentChannelsSkipsAndWithdrawals() {
        val other = CatalogKind.communities[1]
        val peer = key()
        val otherId = "test.other"
        val original = archive(1, otherId)
        val update = archive(2, otherId)
        val rows = row(original, peer) + "," + row(update, peer, channel = "preview")
        fun catalog(n: Int, status: String) =
            index(n, rows + "," + row(first, peer, status = status), publisher = peer)
                .copy(kind = other, indexUrl = "https://other.example.org/index.json")

        val store = open()
        store.installEnabled()
        store.apply(index(10, row(second)).copy(indexUrl = "https://primary.example.org/index.json"))
        store.apply(SkipVersion(store.entry(), true))
        val bytes = cache.readBytes()
        store.apply(catalog(1, "active"))
        store.apply(InstallFromCatalog(original, store.entry(otherId, other), kind = other))
        store.apply(SelectChannel("preview", other))
        store.apply(SkipVersion(store.entry(otherId, other), true, other))
        store.apply(catalog(2, "revoked"))
        store.reject(catalog(1, "active"))

        val restored = open()
        val state = restored.state()
        val secondary = state.directory(other)
        assertEquals(10, state.catalog!!.sequence)
        assertEquals("stable", state.channel)
        assertTrue(state.isSkipped(restored.entry()))
        assertEquals(2, secondary.catalog!!.sequence)
        assertEquals("preview", secondary.channel)
        assertTrue(secondary.isSkipped(restored.entry(otherId, other)))
        assertTrue(secondary.catalog.blocks(ID, "1.0.0"))
        assertTrue(state.allows(restored.plugin().pkg, READ))
        assertEquals(other, restored.plugin(otherId).installKind)
        assertNull(restored.state("other-account").directory(other).catalog)
        restored.reject(PluginChange.ForgetDirectory(other))
        restored.apply(Remove(otherId))
        restored.apply(PluginChange.ForgetDirectory(other))
        assertEquals(PluginDirectory(), open().state().directory(other))
        assertTrue(bytes.contentEquals(cache.readBytes()))
        assertTrue(open().plugin().enabled)
    }

    @Test fun duplicateBindingChecksAddressAndPublisherOrOfflineIdentityWithinTheAccount() {
        val store = open()
        val other = CatalogKind.communities[1]
        val url = "https://one.example.org/index.json"
        val otherUrl = "https://two.example.org/index.json"
        val peer = key()
        val initial = index(1).copy(indexUrl = url)
        store.apply(initial)
        store.reject(index(2).copy(kind = other, indexUrl = otherUrl))
        store.reject(index(1, row(first, peer), publisher = peer).copy(kind = other, indexUrl = url))
        store.apply(initial.copy(kind = other), "another")
        store.apply(PluginChange.ForgetCatalog)
        store.apply(plainIndex(1, first))
        store.reject(plainIndex(2, second).copy(kind = other))
        store.apply(PluginChange.ForgetCatalog)
        store.apply(plainIndex(1, first, url))
        store.reject(plainIndex(2, second, "https://ONE.example.org:443/index.json").copy(kind = other))
        store.apply(plainIndex(1, second, otherUrl).copy(kind = other))
        assertEquals(otherUrl, open().state().directory(other).indexUrl)
    }

    @Test fun reusingAMiddleSlotDoesNotRenumberLaterSourcesOrTheirRollbackRecords() {
        val kinds = CatalogKind.communities
        val last = kinds.last()
        val store = open()
        fun catalog(n: Int, bytes: ByteArray, kind: CatalogKind, host: String) =
            plainIndex(n, bytes, "https://$host.example.org/index.json").copy(kind = kind)
        kinds.forEachIndexed { i, kind -> store.apply(catalog(i + 1, first, kind, "source$i")) }
        store.apply(InstallFromCatalog(first, store.entry(kind = last), kind = last))
        store.apply(catalog(kinds.size + 1, second, last, "source${kinds.lastIndex}"))
        store.apply(InstallFromCatalog(second, store.entry(kind = last), hash(first), last))
        store.apply(PluginChange.ForgetDirectory(kinds[1]))
        store.apply(catalog(1, third, kinds[1], "replacement"))

        val restored = open()
        assertEquals(last, restored.plugin().installKind)
        assertEquals("https://replacement.example.org/index.json", restored.state().directory(kinds[1]).indexUrl)
        restored.apply(Rollback(ID))
        val original = open().plugin()
        assertEquals(last, original.installKind)
        assertEquals(hash(first), original.pkg.sha256)
        assertFalse(original.blocked)
    }

    @Test fun sameArchiveSwitchRequiresExactConsentAndCancellationPreservesTheInstalledAndPreviousBytes() {
        val other = CatalogKind.communities[1]
        val peer = key()
        val store = open()
        store.installEnabled()
        store.apply(index(2, row(second)).copy(indexUrl = "https://one.example.org/index.json"))
        store.apply(InstallFromCatalog(second, store.entry(), hash(first)))
        store.apply(Grant(ID, READ, true))
        store.apply(Enable(ID, true))
        store.apply(index(1, row(second, peer), publisher = peer)
            .copy(kind = other, indexUrl = "https://two.example.org/index.json"))
        val old = store.plugin()
        assertTrue(old.enabled && old.canRollback)
        val change = InstallFromCatalog(second, store.entry(kind = other), hash(second), other,
            switchFrom = CatalogKind.Community)
        store.reject(change.copy(switchFrom = null))
        store.reject(change.copy(switchFrom = other))
        store.reject(change.copy(switchFrom = CatalogKind.communities[2]))
        store.reject(change.copy(replaceDigest = hash(first)))
        val before = store.state()
        assertThrows(IllegalStateException::class.java) {
            store.change(ACCOUNT, before, change) { error("account changed") }
        }
        assertSame(before, store.state())
        assertEquals(old, open().plugin())
        store.apply(change)
        val restored = open()
        val switched = restored.plugin()
        assertEquals(other, switched.installKind)
        assertEquals(old.pkg, switched.pkg)
        assertFalse(switched.enabled || switched.canRollback || switched.grants.isNotEmpty())
        assertFalse(switched.settingsOrigin.accepts(old.settingsOrigin))
        assertFalse(restored.state().allows(old.pkg, READ, before.revision))
        restored.reject(Rollback(ID))
        restored.reject(Enable(ID, true))
        assertEquals(2, restored.state().catalog!!.sequence)
        restored.apply(PluginChange.ForgetCatalog)
        assertEquals(switched, open().plugin())
        assertEquals(1, accountDir.listFiles()!!.count { it.extension == "sdplugin" })
    }

    @Test fun damagedSourceCannotBeReboundOrSwitchedPastMissingWithdrawalHistory() {
        val other = CatalogKind.communities[1]
        val peer = key()
        val store = open()
        store.installEnabled()
        store.apply(index(2, row(second, minimum = "2.0.0")))
        assertTrue(store.plugin().blocked)
        cache.writeBytes(byteArrayOf(1))
        val broken = open()
        broken.reject(index(1).copy(kind = other))
        broken.reject(index(3, row(first, peer), publisher = peer, previous = signer).copy(kind = other))
        broken.apply(index(1, row(first, peer), publisher = peer).copy(kind = other))
        broken.reject(InstallFromCatalog(first, broken.entry(kind = other), hash(first), other, CatalogKind.Community))
        assertTrue(open().plugin().blocked)
        broken.apply(PluginChange.Remove(ID))
        broken.apply(PluginChange.ForgetCatalog)
        broken.apply(InstallFromCatalog(first, broken.entry(kind = other), kind = other))
        assertEquals(other, open().plugin().installKind)
    }

    @Test fun switchingCannotTakeOverAnOfficialOrManualInstallation() {
        fun resource(path: String) =
            requireNotNull(javaClass.getResourceAsStream("/" + path.substringAfterLast('/'))).use { it.readBytes() }
        val bundle = BundledOfficial.verify(resource(BundledOfficial.INDEX_PATH), resource(BundledOfficial.PACKAGE_PATH))
        val other = CatalogKind.communities[1]
        val store = open()
        store.apply(PluginChange.InstallBundled(bundle))
        store.apply(index(1, row(bundle.bytes, minimum = "0.1.0"), COMPONENTS).copy(kind = other))
        val change = InstallFromCatalog(bundle.bytes, store.entry(bundle.pkg.id, other), bundle.pkg.sha256,
            other, switchFrom = CatalogKind.Official)
        store.reject(change)
        store.reject(change.copy(switchFrom = CatalogKind.Community))
        store.apply(Remove(bundle.pkg.id))
        store.reject(change.copy(replaceDigest = null, switchFrom = CatalogKind.Community))
        store.apply(Install(bundle.bytes))
        store.reject(change.copy(switchFrom = CatalogKind.Community))
        assertNull(open().plugin(bundle.pkg.id).installKind)
    }

    @Test fun rechecksArchiveMetadataPermissionsAndProvenanceWithoutDisturbingCurrentGrants() {
        val store = open()
        store.installEnabled()
        val old = store.plugin()
        val digest = old.pkg.sha256
        val stale = store.entry()
        store.reject(Install(second, digest))
        store.apply(index(2, row(second, permissions = "[]")))
        store.reject(InstallFromCatalog(second, store.entry(), digest))
        store.apply(index(3, row(second, signer = key())))
        store.reject(InstallFromCatalog(second, store.entry(), digest))
        store.apply(index(4, row(second)))
        val row = store.entry()
        store.reject(InstallFromCatalog(second, row, null))
        store.reject(InstallFromCatalog(second, stale, digest))
        store.reject(InstallFromCatalog(second, row.copy(author = "Changed"), digest))
        store.reject(InstallFromCatalog(second.copyOf().apply { this[0] = 0 }, row, digest))
        val full = PluginStore(folder.root, first.size.toLong()) { now }
        full.reject(InstallFromCatalog(second, full.entry(), digest))
        assertEquals(old, open().plugin())
        store.apply(Remove(ID))
        store.apply(Install(first))
        store.reject(InstallFromCatalog(second, row, digest))
        assertNull(open().plugin().channel)
    }

    @Test fun channelAndVersionPreferencesSurviveRestartAndRollbackKeepsOriginalProvenance() {
        val store = open()
        store.installEnabled()
        val old = store.plugin()
        val rows = row(second) + "," + row(third, channel = "preview")
        store.apply(index(2, rows))
        val stable = store.entry()
        store.apply(SkipVersion(stable, true))
        assertTrue(open().state().isSkipped(stable))
        store.apply(SkipVersion(stable, false))
        assertFalse(store.state().isSkipped(stable))
        store.apply(SelectChannel("preview"))
        store.reject(SelectChannel("unknown"))
        store.reject(SkipVersion(stable, true))
        store.reject(InstallFromCatalog(second, stable, old.pkg.sha256))
        store.apply(SkipVersion(store.entry(), true))
        store.apply(index(3, rows))
        val next = open()
        assertEquals("preview", next.state().channel)
        assertTrue(next.state().isSkipped(next.entry()))
        assertFalse(next.state().isSkipped(stable))
        next.apply(InstallFromCatalog(third, next.entry(), old.pkg.sha256))
        val updated = open()
        assertEquals("preview", updated.plugin().channel)
        assertTrue(updated.plugin().canRollback)
        assertFalse(updated.plugin().enabled || updated.plugin().grants.isNotEmpty())
        updated.apply(Rollback(ID))
        assertEquals(old.copy(enabled = false, grants = emptySet()), open().plugin())
        updated.reject(Install(second, old.pkg.sha256))
    }

    @Test fun expiredSnapshotStaysReadableAndRevocationsPreventUseAndUnsafeRollback() {
        val store = open()
        store.installEnabled()
        val pkg = store.plugin().pkg
        store.apply(index(2, row(first, status = "delisted")))
        assertTrue(store.state().allows(pkg, READ))
        store.reject(InstallFromCatalog(first, store.entry(), pkg.sha256))
        store.apply(index(3, row(first, status = "revoked")))
        assertFalse(store.state().allows(pkg, READ))
        assertTrue(store.plugin().blocked)
        assertFalse(store.plugin().enabled || store.plugin().grants.isNotEmpty())
        store.reject(Grant(ID, READ, true))
        store.reject(Enable(ID, true))
        store.reject(index(4, row(second)))
        store.apply(index(4, row(second, minimum = "2.0.0")))
        now = EXPIRES
        val expired = open()
        assertEquals(NOW, expired.state().catalogImportedAtMillis)
        assertFalse(expired.state().catalog!!.isFresh(now))
        assertTrue(expired.plugin().blocked)
        expired.reject(InstallFromCatalog(second, expired.entry(), pkg.sha256))
        expired.reject(index(5, row(second, minimum = "2.0.0")))
        expired.apply(index(5, row(second, minimum = "2.0.0"), expires = EXPIRES + 1000))
        expired.apply(InstallFromCatalog(second, expired.entry(), pkg.sha256))
        val recovered = open()
        assertFalse(recovered.plugin().blocked || recovered.plugin().canRollback)
        recovered.reject(Rollback(ID))
        assertEquals("2.0.0", open().plugin().pkg.version)
    }

    @Test fun confirmedIndexCannotBeExchangedForAnotherWithTheSameKeyAndSequence() {
        val store = open()
        val approved = index(1)
        store.reject(approved.copy(bytes = index(1, row(second)).bytes))
        store.apply(approved)
        assertEquals("1.0.0", store.entry().version)
    }

    @Test fun withdrawalInAnotherChannelRestoresThePreviouslySkippedRecovery() {
        val store = open()
        store.installEnabled()
        store.apply(index(2, row(second) + "," + row(first, channel = "preview")))
        store.apply(SkipVersion(store.entry(), true))
        store.apply(index(3, row(second) + "," + row(first, channel = "preview", status = "revoked")))
        val reopened = open()
        assertTrue(reopened.plugin().blocked)
        assertFalse(reopened.state().isSkipped(reopened.entry()))
        reopened.reject(SkipVersion(reopened.entry(), true))
        reopened.apply(InstallFromCatalog(second, reopened.entry(), hash(first)))
        val fixed = open().plugin()
        assertFalse(fixed.enabled || fixed.blocked || fixed.canRollback)
        assertEquals(RollbackIssue.Withdrawn, fixed.rollbackIssue)
    }

    @Test fun expirationDuringSkipDoesNotPersistThePreference() {
        val store = open()
        store.installEnabled()
        store.apply(index(2, row(second)))
        assertThrows(IllegalArgumentException::class.java) {
            store.change(ACCOUNT, store.state(), SkipVersion(store.entry(), true)) { commit ->
                now = EXPIRES
                commit()
            }
        }
        assertFalse(open().state().isSkipped(store.entry()))
    }

    @Test fun previewWithdrawalAllowsSafeStableRollbackEvenWhenIndexExpires() {
        val store = open()
        store.installEnabled()
        val old = store.plugin()
        store.apply(index(2, row(first) + "," + row(second, channel = "preview")))
        store.apply(SelectChannel("preview"))
        store.apply(InstallFromCatalog(second, store.entry(), old.pkg.sha256))
        store.apply(index(3, row(first) + "," + row(second, channel = "preview", status = "revoked")))
        now = EXPIRES
        val expired = open()
        assertTrue(expired.plugin().blocked && expired.plugin().canRollback)
        assertEquals("stable", expired.plugin().rollbackChannel)
        assertNull(expired.plugin().rollbackIssue)
        expired.apply(Rollback(ID))
        assertEquals(old.copy(enabled = false, grants = emptySet()), expired.plugin())
        expired.apply(Grant(ID, READ, true))
        expired.apply(Enable(ID, true))
        assertTrue(open().state().allows(old.pkg, READ))
    }

    @Test fun interruptedAccountOrExpiryDuringCommitLeavesSnapshotAndInstallationIntact() {
        val store = open()
        store.installEnabled()
        val old = store.state()
        val update = index(2, row(second))
        assertThrows(IllegalStateException::class.java) {
            store.change(ACCOUNT, old, update) { error("account changed") }
        }
        assertSame(old, store.state())
        assertEquals(1, open().state().catalog!!.sequence)
        store.apply(update)
        val before = store.state()
        val install = InstallFromCatalog(second, store.entry(), store.plugin().pkg.sha256)
        assertThrows(IllegalStateException::class.java) {
            store.change(ACCOUNT, before, install) { error("account changed") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.change(ACCOUNT, before, install) { commit ->
                now = EXPIRES
                commit()
            }
        }
        assertSame(before, store.state())
        assertEquals(before.plugins, open().state().plugins)
        assertEquals(1, accountDir.listFiles()!!.count { it.extension == "sdplugin" })
        assertFalse(accountDir.resolve("staging").exists())
    }

    @Test fun promotionAcrossChannelsCannotSubstituteAnotherPackageWithTheSameVersion() {
        val store = open()
        store.apply(index(1, row(first) + "," + row(second, channel = "preview")))
        val conflict = row(second).replace(hash(second), hash(third))
        val preview = row(third, channel = "preview")
        store.reject(index(2, "$conflict,$preview"))
        store.apply(SelectChannel("preview"))
        store.apply(InstallFromCatalog(second, store.entry()))
        store.apply(index(2, row(first) + "," + preview))
        store.reject(index(3, "$conflict,$preview"))
        store.apply(index(3, row(second) + "," + preview))
    }

    @Test fun forgettingRequiresRemovalAndConfirmsTheExactAccountRevision() {
        val store = open()
        store.installEnabled()
        store.reject(PluginChange.ForgetCatalog)
        val before = store.state()
        store.apply(PluginChange.Remove(ID))
        assertThrows(IllegalArgumentException::class.java) { store.change(ACCOUNT, before, PluginChange.ForgetCatalog) }
        cache.writeBytes(byteArrayOf(1))
        val restored = open()
        assertTrue(restored.state().catalogDamaged)
        restored.apply(PluginChange.ForgetCatalog)
        assertFalse(restored.state().catalogDamaged)
        assertFalse(cache.exists())
        assertNull(open().state().catalog)
    }

    @Test fun damagedOrMissingCatalogBlocksOnlyItsOwnInstallationsAndCannotRebindSource() {
        val store = open()
        store.installEnabled()
        store.apply(index(2, row(second)))
        store.apply(InstallFromCatalog(second, store.entry(), store.plugin().pkg.sha256))
        store.apply(Grant(ID, READ, true))
        store.apply(Enable(ID, true))
        store.apply(Install(archive(1, "test.local")))
        store.apply(Grant("test.local", READ, true))
        store.apply(Enable("test.local", true))
        val observed = store.observe(ACCOUNT)
        val prior = observed.value
        cache.writeBytes(cache.readBytes().dropLast(1).toByteArray())
        assertThrows(IllegalArgumentException::class.java) { store.change(ACCOUNT, prior, index(3, row(third))) }
        assertTrue(observed.value.catalogDamaged)
        assertTrue(observed.value.plugins.single { it.pkg.id == ID }.blocked)
        assertFalse(observed.value.allows(store.plugin().pkg, READ))
        for (missing in listOf(false, true)) {
            if (missing) assertTrue(cache.delete())
            val broken = open()
            assertTrue(broken.state().catalogDamaged)
            assertNull(broken.state().catalog)
            assertTrue(broken.plugin().blocked)
            assertFalse(broken.plugin().canRollback)
            assertFalse(broken.state().allows(broken.plugin().pkg, READ))
            broken.reject(Enable(ID, true))
            broken.reject(Grant(ID, READ, true))
            broken.reject(Rollback(ID))
            broken.reject(index(3, row(third)))
            broken.reject(Install(third, broken.plugin().pkg.sha256))
            val local = broken.state().plugins.single { it.channel == null }
            assertTrue(broken.state().allows(local.pkg, READ))
        }
        open().apply(Remove(ID))
        assertEquals("test.local", open().state().plugins.single().pkg.id)
    }

    private fun key() = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
    private fun signature(key: KeyPair, kind: String, bytes: ByteArray): String {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(key.private)
        signature.update("SDJUPocket $kind v1\n".toByteArray())
        signature.update(bytes)
        return b64(signature.sign())
    }

    private fun plainIndex(sequence: Int, bytes: ByteArray, url: String? = null): ImportCatalog {
        val entry = row(bytes, signer = null)
        val body = """
            {"schema":1,"source":"test.source","contact":"Test","review":"Test","sequence":$sequence,
             "issuedAtMillis":"$NOW","expiresAtMillis":"$EXPIRES","entries":[$entry]}
        """.trimIndent().toByteArray()
        val snapshot = CatalogVerifier.verify(body, nowMillis = now, allowUnsigned = true)
        return ImportCatalog(body, snapshot.fingerprint, sequence, indexUrl = url)
    }

    private fun index(
        sequence: Int,
        entries: String = row(first),
        source: String = "test.source",
        publisher: KeyPair = signer,
        previous: KeyPair? = null,
        expires: Long = EXPIRES,
    ): ImportCatalog {
        val old = previous?.let { """"previousKey":"${b64(it.public.encoded)}",""" }.orEmpty()
        val retired = previous?.let { "\"${hash(it.public.encoded)}\"" }.orEmpty()
        val body = """
            {"schema":1,"publicKey":"${b64(publisher.public.encoded)}",$old"retiredKeys":[$retired],
             "source":"$source","contact":"Test","review":"Test","sequence":$sequence,
             "issuedAtMillis":"$NOW","expiresAtMillis":"$expires","entries":[$entries]}
        """.trimIndent().toByteArray()
        val chunks = b64(body).chunked(512).joinToString(",") { "\"$it\"" }
        val rotation = previous?.let { ""","rotation":"${signature(it, "catalog rotation", body)}"""" }.orEmpty()
        val raw = """{"payload":[$chunks],"signature":"${signature(publisher, "catalog", body)}"$rotation}"""
        return ImportCatalog(raw.toByteArray(), hash(publisher.public.encoded), sequence)
    }

    private fun row(
        bytes: ByteArray,
        signer: KeyPair? = this.signer,
        permissions: String? = null,
        channel: String = "stable",
        status: String = "active",
        minimum: String = "1.0.0",
    ): String {
        val pkg = PluginCodec.parse(bytes)
        val reads = permissions ?: pkg.permissions.joinToString(",", "[", "]") { "\"$it\"" }
        val proof = signer?.let { ""","signature":"${signature(it, "plugin", bytes)}"""" }.orEmpty()
        return """
            {"id":"${pkg.id}","name":"${pkg.name}","author":"Publisher","version":"${pkg.version}",
             "file":"${pkg.id}-$channel.sdplugin","sha256":"${hash(bytes)}"$proof,
             "channel":"$channel","minSafeVersion":"$minimum","status":"$status","reason":"Details",
             "category":"Study","dataUse":"Study","changes":"Update","apiMin":${pkg.apiMin},"apiMax":${pkg.apiMax},
             "size":${bytes.size},"updatedAtMillis":"$NOW","permissions":$reads,"revokedVersions":[]}
        """.trimIndent()
    }

    private fun archive(major: Int, id: String = ID, source: String = "test.source"): ByteArray {
        val manifest = """
            {"id":"$id","version":"$major.0.0","source":"$source","kind":"declarative","api":{"min":1,"max":1},
             "requires":{"academic.exams":">=1.0.0 <2.0.0"},"permissions":["$READ"],"network":[],
             "cards":[{"id":"one","view":"views/one.json"}]}
        """.trimIndent()
        return archive(manifest, """{"type":"nextExam"}""")
    }

    private fun weekPackage(): ByteArray {
        val file = System.getProperty("officialWeekPackage") ?: return weekArchive("0.1.0")
        val bytes = java.io.File(file).inputStream().use(PluginCodec::read)
        val settings = requireNotNull(PluginCodec.parse(bytes).cards.single().settings)
        assertEquals(setOf("memo", "note"), settings.defaults.keys)
        return bytes
    }

    private fun weekArchive(version: String) = archive(
        """
            {"id":"$WEEK","name":"一周课程","version":"$version","source":"$COMPONENTS",
             "kind":"declarative","api":{"min":6,"max":6},"requires":{"schedule.week":">=1.0.0 <2.0.0"},
             "permissions":["$WEEK_READ"],"network":[],"cards":[{"id":"week","view":"views/one.json"}],
             "pages":[{"id":"timetable","title":"一周课程","cards":["week"]}]}
        """.trimIndent(),
        """{"type":"group","children":[{"type":"scheduleWeek"}]}""",
    )

    private fun archive(manifest: String, view: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((path, text) in listOf("manifest.json" to manifest, "views/one.json" to view)) {
                zip.putNextEntry(ZipEntry(path).apply { time = 0L })
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val EXPIRES = NOW + 1000
        const val ACCOUNT = "account"
        const val ID = "test.exams"
        const val READ = PluginCodec.EXAMS_READ
        const val COMPONENTS = "pocket.components"
        const val WEEK = "$COMPONENTS.weekview"
    }
}
