package com.sh1roko.sdjupocket.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginExampleTest {
    @get:Rule val folder = TemporaryFolder()

    private fun bytes(sample: PluginExample) =
        checkNotNull(javaClass.getResourceAsStream("/${sample.path}")).use(PluginCodec::read)

    @Test fun bundledArchivesMatchThePromisedPermissionsAndDoNotActivateOnInstall() {
        val owner = "sample/owner"
        val store = PluginStore(folder.root)
        val state = store.observe(owner)
        for (sample in PluginExample.entries) {
            val raw = bytes(sample)
            val pkg = sample.preview(raw)
            store.change(owner, state.value, PluginChange.Install(raw))
            val item = state.value.plugins.single { it.pkg.id == pkg.id }
            assertEquals(pkg, item.pkg)
            assertFalse(item.enabled)
            assertTrue(item.grants.isEmpty())
            assertEquals(sample == PluginExample.Note, item.ready)
            assertTrue(store.observe("sample/other").value.plugins.isEmpty())
        }
        assertEquals(PluginExample.entries.size, PluginStore(folder.root).observe(owner).value.plugins.size)
    }

    @Test fun noteIsEditableAndExamplesCannotBeInterchanged() {
        val note = PluginExample.Note
        val data = note.preview(bytes(note))
        val card = data.cards.single()
        assertEquals(PluginNode.SettingText("memo"), card.root)
        assertEquals(1, checkNotNull(card.settings).version)
        assertTrue(data.pages.isEmpty())
        for (sample in PluginExample.entries - note) {
            assertThrows(IllegalArgumentException::class.java) { note.preview(bytes(sample)) }
        }
    }
}
