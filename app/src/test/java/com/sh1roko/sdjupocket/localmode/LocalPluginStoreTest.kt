package com.sh1roko.sdjupocket.localmode

import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginExample
import com.sh1roko.sdjupocket.extensions.PluginStore
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalPluginStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val root get() = folder.root.resolve("local-mode/extensions")
    private fun bytes(example: PluginExample) =
        checkNotNull(javaClass.getResourceAsStream("/${example.path}")).use(PluginCodec::read)
    private val archive by lazy { bytes(PluginExample.Note) }
    private val note by lazy { PluginExample.Note.preview(archive) }
    private val card get() = note.cards.single()
    private fun LocalPluginStore.state() = observe().value

    private fun LocalPluginStore.addNote() {
        install(state(), note, archive)
        val settings = checkNotNull(card.settings)
        val preferences = SavedCardPreferences(
            state().enabled.single().settingsOrigin,
            settings.save(settings.defaults + ("memo" to "提交实验报告")),
        )
        configure(state(), card.id, preferences)
    }

    @Test fun admissionRejectsPermissionsAndMismatchedPreviewsWithoutChangingTheStore() {
        val store = LocalPluginStore(root)
        val before = store.state()
        for (sample in PluginExample.entries - PluginExample.Note) {
            val restricted = bytes(sample)
            assertThrows(IllegalArgumentException::class.java) { store.install(before, sample.preview(restricted), restricted) }
            assertThrows(IllegalArgumentException::class.java) { store.install(before, sample.preview(restricted), archive) }
            assertThrows(IllegalArgumentException::class.java) { store.install(before, note, restricted) }
        }
        assertSame(before, store.state())
        assertTrue(LocalPluginStore(root).state().state.plugins.isEmpty())
    }

    @Test fun localNotesSurviveReopenAndPauseButNeverReachAnAccountOrANewInstallation() {
        LocalPluginStore(root).addNote()
        val store = LocalPluginStore(root)
        val state = store.state()
        assertTrue(state.enabled.single().grants.isEmpty())
        assertTrue(PluginStore(folder.root.resolve("plugins-v1")).observe("device").value.plugins.isEmpty())
        assertEquals("提交实验报告", state.settings.getValue(card.id).choices.values.getValue("memo").value)
        assertThrows(IllegalArgumentException::class.java) { store.install(state, note, archive) }
        store.enable(state, note.id, false)
        assertTrue(store.state().enabled.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { store.configure(state, card.id, null) }
        store.enable(store.state(), note.id, true)
        assertEquals(state.settings, store.state().settings)
        store.remove(store.state(), note.id)
        assertTrue(store.state().settings.isEmpty())
        store.install(store.state(), note, archive)
        assertTrue(store.state().settings.isEmpty())
    }

    @Test fun damagedPreferencesOrPointerDoNotExposeNotesAndRemainRemovable() {
        LocalPluginStore(root).addNote()
        val file = root.listFiles()!!.single { it.extension == "json" }
        file.writeText("broken")
        val damaged = LocalPluginStore(root).state()
        assertTrue(damaged.enabled.isEmpty())
        assertEquals(setOf(note.id), damaged.damaged)
        assertEquals("broken", file.readText())
        root.walk().single { it.extension == "ptr" }.writeText("broken")
        val isolated = LocalPluginStore(root)
        assertEquals(setOf(note.id), isolated.state().state.quarantined)
        isolated.remove(isolated.state(), note.id)
        assertFalse(file.exists())
        assertTrue(isolated.state().state.quarantined.isEmpty())
    }
}
