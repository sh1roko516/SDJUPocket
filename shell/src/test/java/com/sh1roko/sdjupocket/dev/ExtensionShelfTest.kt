package com.sh1roko.sdjupocket.dev

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExtensionShelfTest {
    @get:Rule val dir = TemporaryFolder()

    private fun sample(id: String): Preview {
        val file = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
        return file.inputStream().use(Preview::read).also { assertEquals(id, it.entry.spec.id) }
    }

    @Test fun studyProviderCanBeDisabledAndRestoredWithoutRemovingThePage() {
        val shelf = ExtensionShelf(dir.root)
        val study = sample("demo.study-page")
        val provider = sample("demo.chaoxing")
        val id = study.entry.spec.id
        assertFalse(shelf.install(study).resolution.getValue(id).ready)
        val installed = shelf.install(provider)
        assertTrue(installed.resolution.getValue(id).ready)
        assertEquals(listOf(study.entry), installed.affectedBy(provider.entry))
        shelf.toggle(provider.entry)
        val restarted = ExtensionShelf(dir.root)
        val saved = restarted.load()
        assertFalse(saved.resolution.getValue(id).ready)
        val active = restarted.toggle(saved.byId.getValue(provider.entry.spec.id))
        assertTrue(active.resolution.getValue(id).ready)
        assertFalse(restarted.remove(provider.entry.fileName).resolution.getValue(id).ready)
    }

    @Test fun exactSchoolAndServiceAreBothRequiredAndDuplicateInstallNeverReplaces() {
        val shelf = ExtensionShelf(dir.root)
        val page = sample("demo.course-selection")
        val school = sample("school.sdju")
        val id = page.entry.spec.id
        assertEquals(2, shelf.install(page).resolution.getValue(id).issues.size)
        assertTrue(shelf.install(school).resolution.getValue(id).ready)
        shelf.toggle(school.entry)
        assertThrows(IllegalArgumentException::class.java) { shelf.install(school) }
        assertFalse(shelf.load().resolution.getValue(id).ready)
    }

    @Test fun invalidInputAndInterruptedWritesDoNotDisplaceInstalledPackages() {
        val shelf = ExtensionShelf(dir.root)
        val example = sample("demo.chaoxing")
        shelf.install(example)
        File(dir.root, "import.pending").writeText("interrupted")
        assertThrows(IllegalArgumentException::class.java) { Preview.read(ByteArray(256 * 1024 + 1).inputStream()) }
        assertThrows(IllegalArgumentException::class.java) { shelf.remove("../dummy") }
        assertEquals(listOf(example.entry), shelf.load().entries)
        File(dir.root, example.entry.fileName).writeText("broken")
        val actual = shelf.load()
        assertTrue(actual.entries.isEmpty())
        assertEquals(example.entry.fileName, actual.damaged.single())
        assertTrue(shelf.remove(actual.damaged.single()).damaged.isEmpty())
    }
}
