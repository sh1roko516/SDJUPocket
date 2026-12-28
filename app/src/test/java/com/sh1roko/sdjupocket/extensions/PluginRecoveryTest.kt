package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.data.session.AccountLifetime
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.screen.PluginSurface
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginRecoveryTest {
    @get:Rule val folder = TemporaryFolder()
    private val original = archive("1.0.0")
    private val pkg = PluginCodec.parse(original)
    private fun open() = PluginStore(folder.root)
    private fun PluginStore.apply(owner: String, action: PluginChange) =
        change(owner, observe(owner).value, action)

    private fun PluginStore.activate(owner: String) {
        apply(owner, PluginChange.Install(original))
        apply(owner, PluginChange.Grant(pkg.id, PluginCodec.EXAMS_READ, true))
        apply(owner, PluginChange.Enable(pkg.id, true))
    }

    @Test fun returningToSameOwnerDuringUpdateCancelsPublicationAndInvalidatesTheOldCard() {
        val accounts = AccountLifetime()
        val generation = accounts.generation
        val store = open()
        store.activate("A")
        val observed = store.observe("A")
        val before = observed.value
        val modules = ModuleSnapshot()
        val surface = PluginSurface(before, { modules }) { observed.value === before && accounts.generation == generation }
        val binding = surface.cards.values.single()
        assertTrue(surface.readsExams(binding, modules))
        val update = PluginChange.Install(archive("2.0.0"), pkg.sha256)
        assertThrows(CancellationException::class.java) {
            store.change("A", before, update) { publish ->
                val other = accounts.rotate(generation) {}
                accounts.rotate(other) {}
                accounts.commit(generation, publish)
            }
        }
        assertSame(before, observed.value)
        assertFalse(surface.readsExams(binding, modules))
        assertEquals(1, folder.root.walkTopDown().count { it.extension == "sdplugin" })
        val restarted = open()
        assertTrue(restarted.observe("B").value.plugins.isEmpty())
        assertTrue(restarted.observe("A").value.allows(pkg, PluginCodec.EXAMS_READ))
    }

    @Test fun quarantineAndReinstallWhilePausedNeverTransferGrantsEvenForIdenticalBytes() {
        val store = open()
        store.activate("A")
        val dir = folder.root.listFiles()!!.single()
        store.activate("B")
        store.apply("A", PluginChange.Pause(true))
        dir.listFiles()!!.single { it.extension == "sdplugin" }.writeBytes(byteArrayOf(0))

        val restarted = open()
        val state = restarted.observe("A")
        assertTrue(state.value.paused)
        assertEquals(setOf(pkg.id), state.value.quarantined)
        assertTrue(restarted.observe("B").value.allows(pkg, PluginCodec.EXAMS_READ))
        restarted.apply("A", PluginChange.Remove(pkg.id))
        restarted.apply("A", PluginChange.Install(original))
        restarted.apply("A", PluginChange.Pause(false))
        val recovered = open()
        assertEquals(InstalledPlugin(pkg, false, emptySet(), false), recovered.observe("A").value.plugins.single())
        assertTrue(recovered.observe("B").value.allows(pkg, PluginCodec.EXAMS_READ))
    }

    private fun archive(version: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for (path in listOf("manifest.json", "views/next.json")) {
                val input = requireNotNull(javaClass.getResourceAsStream("/plugins/exam-countdown/$path"))
                val text = input.bufferedReader().use { it.readText() }
                val body = if (path == "manifest.json") JSONObject(text).put("version", version).toString() else text
                zip.putNextEntry(ZipEntry(path).apply { time = 0L })
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
