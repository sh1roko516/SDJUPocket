package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.extensions.PluginArchive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SignedPageUpdateTest {
    @get:Rule val folder = TemporaryFolder()
    private val root get() = folder.root
    private val shelf by lazy { ExtensionShelf(root) }
    private val store by lazy { ServiceStore(root) }
    private val author = keys()
    private fun keys() = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private fun example(id: String) = File(System.getProperty("shell.examples"), "examples/$id.sdplugin").readBytes()

    private fun packageBytes(version: String, id: String = "demo.checklist"): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, value) in PluginArchive(example(id)).files(extension = true)) {
                zip.putNextEntry(ZipEntry(name))
                val content = if (name != "manifest.json") value else {
                    val manifest = value.replace(Regex(""""version":\s*"[^"]+""""), """"version":"$version"""")
                        .replace("service@1", "page@1")
                    manifest.replace(""""format": 4""", """"format": 6,"requests":[]""")
                        .replace(""""format": 5""", """"format": 6""")
                }
                zip.write(content.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun signed(zip: ByteArray, key: KeyPair = author): ByteArray {
        val prefix = "SDPAGES1".encodeToByteArray() + key.public.encoded
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(key.private)
            update(prefix)
            update(zip)
        }.sign()
        return prefix + byteArrayOf(0, signature.size.toByte()) + signature + zip
    }

    private fun read(bytes: ByteArray) = bytes.inputStream().use(Preview::read)
    private fun page(version: String, id: String = "demo.checklist") = read(signed(packageBytes(version, id)))
    private fun set(entry: Entry, value: String) = store.begin().apply { set(entry.digest, "key", value) }.commit()
    private fun get(entry: Entry) = store.begin().get(entry.digest, "key")

    @Test fun checkEntirePayloadAndRestrictSignedFormat() {
        val zip = packageBytes("1.0.0")
        val bytes = signed(zip)
        val preview = read(bytes)
        assertEquals(author.public.encoded.sha256(), preview.entry.signer)
        assertEquals(bytes.sha256(), preview.entry.digest)
        val script = PluginArchive(zip).files(extension = true).getValue("main.js")
        assertEquals(script, preview.serviceInput(PluginConfig(), "", "").source.decodeToString())
        for (invalid in listOf(bytes.copyOf(8), bytes.copyOf(100), bytes.copyOf(bytes.size - 1),
            bytes + byteArrayOf(0), bytes.clone().apply { this[99] = 1 },
            bytes.clone().apply { this[8] = 0 }, signed(example("demo.library")))) {
            assertThrows(IllegalArgumentException::class.java) { read(invalid) }
        }
    }

    @Test fun updateRequiresSignedSameIdSamePublisherAndNewerNumericVersion() {
        val old = page("1.9.0")
        shelf.install(old)
        val blocked = listOf(page("1.9.0"), page("1.8.0"), read(signed(packageBytes("1.10.0"), keys())),
            read(packageBytes("1.10.0")), page("1.10.0", "demo.library"))
        for (candidate in blocked) {
            assertThrows(IllegalArgumentException::class.java) { shelf.update(old.entry, candidate) }
            assertEquals(old.entry, shelf.load().entries.single())
        }
        val next = page("1.10.0")
        assertEquals(next.entry, shelf.update(old.entry, next).entries.single())
        assertThrows(IllegalArgumentException::class.java) { shelf.toggle(old.entry) }
        assertThrows(IllegalArgumentException::class.java) { shelf.remove(old.entry.fileName, old.entry) }
        assertThrows(IllegalArgumentException::class.java) { shelf.update(old.entry, next) }
        assertEquals(next.entry, shelf.load().entries.single())
        val unsigned = read(packageBytes("1.0.0"))
        assertNotNull(unsigned.entry.updateBlocker(next.entry))
    }

    @Test fun dataIsIsolatedAndRollbackRestoresOnlyTheOldRevision() {
        val first = page("1.0.0")
        val second = page("2.0.0")
        shelf.install(first)
        set(first.entry, "before")
        val session = shelf.snapshot(first.entry)
        val result = shelf.update(first.entry, second)
        assertFalse(shelf.isCurrent(session))
        assertEquals(first.entry, result.previous.values.single())
        assertNull(get(second.entry))
        set(second.entry, "after")
        val restarted = ExtensionShelf(root)
        val restored = restarted.rollback(second.entry, first.entry)
        assertEquals(first.entry, restored.entries.single())
        assertTrue(restored.previous.isEmpty())
        assertEquals("before", get(first.entry))
        assertNull(get(second.entry))
        assertThrows(IllegalArgumentException::class.java) { restarted.rollback(second.entry, first.entry) }
        restarted.update(first.entry, second)
        assertNull(get(second.entry))
        assertEquals(ExtensionShelf.revisions.value + 1, restarted.clearData(second.entry).revision)
        assertNull(get(first.entry))
    }

    @Test fun preserveDisabledStatusAndKeepOnePreviousVersionAcrossRestarts() {
        val first = page("1.0.0")
        val second = page("1.1.0")
        val third = page("2.0.0")
        shelf.install(first)
        set(first.entry, "one")
        val disabled = shelf.toggle(first.entry).entries.single()
        val next = shelf.update(disabled, second).entries.single()
        assertFalse(next.enabled)
        set(next, "two")
        val current = shelf.update(next, third).entries.single()
        assertFalse(current.enabled)
        assertNull(get(first.entry))
        val reread = ExtensionShelf(root).load()
        assertEquals(next.digest, reread.previous.values.single().digest)
        assertThrows(IllegalArgumentException::class.java) { shelf.rollback(current, first.entry) }
        assertTrue(shelf.remove(current.fileName, current).entries.isEmpty())
        assertNull(get(next))
    }

    @Test fun rollbackDoesNotResurrectSourceBindingsOrQueuedEvents() {
        val provider = page("1.0.0", "demo.library")
        val consumer = read(example("demo.planner"))
        val key = "demo.books.read@1"
        shelf.install(provider)
        shelf.install(consumer)
        shelf.setValue(provider.entry, "title", "计算机网络")
        shelf.select(consumer.entry, key, provider.entry)
        store.begin().apply { emit(provider.entry.digest, consumer.entry.digest, key, "topic", "old") }.commit()
        val newer = page("1.1.0", "demo.library")
        val updated = shelf.update(provider.entry, newer)
        assertEquals(key, updated.missingSource(consumer.entry))
        assertTrue(updated.config(newer.entry).overrides.isEmpty())
        val restored = shelf.rollback(newer.entry, provider.entry)
        assertEquals(key, restored.missingSource(consumer.entry))
        assertEquals("计算机网络", restored.config(provider.entry).overrides["title"])
        assertNull(store.begin().poll(provider.entry.digest, consumer.entry.digest, key, "topic"))
    }

    @Test fun accountPermissionMustBeRenewedAfterEachSwitch() {
        val adapter = read(example(DEMO_ADAPTER))
        val active = ExtensionShelf(root, adapterDigest = adapter.entry.digest)
        active.install(adapter)
        val first = page("1.0.0", "demo.enrolments")
        val second = page("1.1.0", "demo.enrolments")
        active.install(first)
        val session = active.useAccount("a").school.sessionId
        active.allowQuery(first.entry, enrolments, true, session)
        val updated = active.update(first.entry, second)
        assertEquals(SchoolStatus.GRANT, updated.schoolStatus(second.entry))
        active.allowQuery(second.entry, enrolments, true, session)
        val restored = active.rollback(second.entry, first.entry)
        assertEquals(SchoolStatus.GRANT, restored.schoolStatus(first.entry))
        assertTrue(restored.school.approvals.isEmpty())
    }

    @Test fun staleConfirmationsAndSettingsCannotTargetANewInstallation() {
        val first = page("1.0.0")
        val second = page("1.1.0")
        val seen = shelf.install(first)
        val otherWindow = ExtensionShelf(root)
        otherWindow.remove(first.entry.fileName, first.entry)
        otherWindow.install(first)
        assertThrows(IllegalArgumentException::class.java) { shelf.update(first.entry, second, seen.revision) }
        assertThrows(IllegalArgumentException::class.java) {
            shelf.remove(first.entry.fileName, first.entry, seen.revision)
        }
        val updated = otherWindow.update(first.entry, second)
        val index = SettingsPage.Index()
        val previous = SettingsPage.Plugin(first.entry.spec.id)
        val stale = ShellState(inventory = updated, pages = listOf(index, previous))
        assertEquals(listOf(index), stale.reconciledWith(seen).pages)
        assertNull(stale.copy(selected = first.entry).reconciledWith(seen).selected)
        otherWindow.clearData(second.entry)
        assertThrows(IllegalArgumentException::class.java) {
            shelf.rollback(second.entry, first.entry, updated.revision)
        }
    }

    @Test fun retiredVersionsSurviveInterruptedMovesAndTransientReadErrors() {
        val first = page("1.0.0")
        val second = page("1.1.0")
        shelf.install(first)
        set(first.entry, "keep")
        val marker = File(root, "retire-" + first.entry.digest)
        marker.createNewFile()
        ExtensionShelf(root).load()
        assertEquals("keep", get(first.entry))
        shelf.update(first.entry, second)
        marker.createNewFile()
        val live = File(root, first.entry.fileName)
        val bytes = live.readBytes()
        // Simulate an inaccessible slot with the correct name. Never reclaim an ambiguous record.
        live.writeBytes(byteArrayOf(0))
        assertTrue(ExtensionShelf(root).load().damaged.isNotEmpty())
        assertTrue(marker.exists())
        assertEquals("keep", get(first.entry))
        live.writeBytes(bytes)
        val reloaded = ExtensionShelf(root).load()
        assertEquals(first.entry, reloaded.previous.values.single())
        assertFalse(marker.exists())
        assertEquals("keep", get(first.entry))
        live.writeBytes(byteArrayOf(0))
        shelf.remove(live.name)
        assertNull(get(first.entry))
    }

    @Test fun consumerRollbackRequiresExplicitReselection() {
        val library = read(example("demo.library"))
        val first = page("1.0.0", "demo.planner")
        val second = page("2.0.0", "demo.planner")
        shelf.install(library)
        shelf.install(first)
        val capability = "demo.books.read@1"
        shelf.select(first.entry, capability, library.entry)
        val next = shelf.update(first.entry, second)
        assertEquals(capability, next.missingSource(second.entry))
        val back = shelf.rollback(second.entry, first.entry)
        assertEquals(capability, back.missingSource(first.entry))
    }

    @Test fun interruptedStagingAndDamagedBackupNeverReplaceAWorkingVersion() {
        val first = page("1.0.0")
        val second = page("1.1.0")
        shelf.install(first)
        set(first.entry, "intact")
        val pending = File(root, "page.pending")
        pending.mkdir()
        assertThrows(IOException::class.java) { shelf.update(first.entry, second) }
        assertEquals(first.entry, ExtensionShelf(root).load().entries.single())
        assertEquals("intact", get(first.entry))
        shelf.update(first.entry, second)
        val path = File(root, second.entry.fileName)
        val bytes = path.readBytes()
        bytes[bytes.lastIndex] = 1
        path.writeBytes(bytes)
        val restart = ExtensionShelf(root)
        assertTrue(restart.load().previous.isEmpty())
        assertNull(get(first.entry))
        assertThrows(IllegalArgumentException::class.java) { restart.rollback(second.entry, first.entry) }
        assertEquals(second.entry, restart.load().entries.single())
    }
}
