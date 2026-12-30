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

    @Test fun chaoxingProviderCanBeDisabledAndRestoredWithoutRemovingThePage() {
        val shelf = ExtensionShelf(dir.root)
        val chaoxing = sample("demo.chaoxing-page")
        val provider = sample("demo.chaoxing-source")
        val id = chaoxing.entry.spec.id
        assertFalse(shelf.install(chaoxing).resolution.getValue(id).ready)
        val installed = shelf.install(provider)
        assertTrue(installed.resolution.getValue(id).ready)
        assertEquals(listOf(chaoxing.entry), installed.affectedBy(provider.entry))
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
        val example = sample("demo.chaoxing-source")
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

    private val service = "demo.tasks.read@1"

    @Test fun changesSurviveReloadAndResetDoesNotLoseServiceChoice() {
        val shelf = ExtensionShelf(dir.root)
        val owner = sample("demo.tasks").also { shelf.install(it) }.entry
        val campus = sample("demo.campus").also { shelf.install(it) }.entry
        val personal = sample("demo.personal").also { shelf.install(it) }.entry
        val values = mapOf("show_done" to "true", "heading" to "待办", "limit" to "25", "sort" to "课程名称")
        for ((key, value) in values) shelf.setValue(owner, key, value)
        shelf.select(owner, service, campus)
        val result = ExtensionShelf(dir.root).load()
        assertEquals(values, result.config(owner).overrides)
        assertTrue(result.config(owner).sources.getValue(service).matches(campus))
        assertNotEquals(result.sample(owner, service, campus), result.sample(owner, service, personal))
        assertNull(result.sample(owner, "other", campus))
        shelf.select(owner, service, personal)
        val reset = shelf.reset(owner)
        assertTrue(reset.config(owner).overrides.isEmpty())
        assertTrue(reset.config(owner).sources.getValue(service).matches(personal))
        assertTrue(shelf.select(owner, service, null).config(owner).sources.isEmpty())
        assertTrue(shelf.load().config(owner).sources.isEmpty())
    }

    @Test fun unavailableOrReplacedProviderCannotSilentlyReadFromAnotherSource() {
        val shelf = ExtensionShelf(dir.root)
        val owner = sample("demo.tasks").also { shelf.install(it) }.entry
        val campus = sample("demo.campus").also { shelf.install(it) }.entry
        val personal = sample("demo.personal").also { shelf.install(it) }.entry
        shelf.select(owner, service, campus)
        val off = shelf.toggle(campus)
        assertFalse(off.resolution.getValue(owner.spec.id).ready)
        assertNull(off.sample(owner, service, campus))
        assertThrows(IllegalArgumentException::class.java) { shelf.select(owner, service, campus) }
        assertTrue(shelf.load().config(owner).sources.getValue(service).matches(campus))
        assertTrue(shelf.toggle(campus.copy(enabled = false)).resolution.getValue(owner.spec.id).ready)
        val gone = shelf.remove(campus.fileName)
        assertFalse(gone.resolution.getValue(owner.spec.id).ready)
        val replaced = Inventory(gone.entries + campus.copy(digest = "0".repeat(64)), emptyList(),
            mapOf(owner.digest to gone.config(owner)))
        assertFalse(replaced.resolution.getValue(owner.spec.id).ready)
        assertTrue(shelf.select(owner, service, personal).resolution.getValue(owner.spec.id).ready)
        shelf.remove(owner.fileName)
        assertTrue(shelf.install(sample("demo.tasks")).config(owner).sources.isEmpty())
    }

    @Test fun malformedOrInterruptedChangesCannotOverwriteValidStateOrLeakAcrossPackages() {
        val shelf = ExtensionShelf(dir.root)
        val owner = sample("demo.tasks").also { shelf.install(it) }.entry
        val campus = sample("demo.campus").also { shelf.install(it) }.entry
        shelf.setValue(owner, "limit", "20")
        assertThrows(IllegalArgumentException::class.java) { shelf.setValue(owner, "limit", "21") }
        val duplicate = owner.copy(enabled = false)
        File(dir.root, owner.fileName).copyTo(File(dir.root, duplicate.fileName))
        val damaged = shelf.load().damaged.single()
        val after = shelf.remove(damaged)
        assertEquals("20", after.config(owner).overrides["limit"])
        assertTrue(after.config(campus).overrides.isEmpty())
        val surviving = after.byId.getValue(owner.spec.id)
        if (!surviving.enabled) shelf.toggle(surviving)
        File(dir.root, "${owner.digest}.config").writeBytes(byteArrayOf(1, 0))
        val broken = shelf.load()
        assertTrue(broken.config(owner).damaged)
        assertFalse(broken.resolution.getValue(owner.spec.id).ready)
        assertThrows(IllegalArgumentException::class.java) { shelf.setValue(owner, "limit", "15") }
        assertTrue(shelf.reset(owner).resolution.getValue(owner.spec.id).ready)
        assertFalse(shelf.load().config(owner).damaged)
    }

    @Test fun computationRequiresActiveRevalidatedPackageAndReadsOnlyItsPreferences() {
        val shelf = ExtensionShelf(dir.root)
        val plugin = sample("demo.focus")
        val entry = plugin.entry
        assertThrows(java.io.IOException::class.java) { shelf.prepare(entry) }
        shelf.install(plugin)
        val legacy = sample("demo.tasks").also { shelf.install(it) }.entry
        val older = sample("demo.chaoxing-source").also { shelf.install(it) }.entry
        assertThrows(IllegalArgumentException::class.java) { shelf.prepare(legacy) }
        assertThrows(IllegalArgumentException::class.java) { shelf.prepare(older) }
        shelf.setValue(legacy, "heading", "private")
        shelf.setValue(entry, "rounds", "7")
        val computation = shelf.prepare(entry)
        assertTrue(computation.source.decodeToString().contains("export function compute"))
        assertEquals("""{"minutes":"25","rounds":"7","pause":"5"}""", computation.preferences.decodeToString())
        val disabled = shelf.toggle(entry).byId.getValue(entry.spec.id)
        assertThrows(IllegalArgumentException::class.java) { shelf.prepare(disabled) }
        assertThrows(java.io.IOException::class.java) { shelf.prepare(entry) }
        shelf.toggle(disabled)
        sample("demo.campus").write(File(dir.root, entry.fileName))
        assertThrows(IllegalArgumentException::class.java) { shelf.prepare(entry) }
    }

    @Test fun repliesAreBoundedStrictUtf8AndPlainText() {
        val invalid = ComputeResult.Failure.CONTRACT
        for (raw in listOf(byteArrayOf(), byteArrayOf(0), byteArrayOf(0, -1),
            byteArrayOf(0, 0), byteArrayOf(0) + "a\u202eb".encodeToByteArray(), ByteArray(4098))) {
            assertEquals(invalid, ComputeResult.decode(raw))
        }
        val text = "中文 🎓\n12"
        assertEquals(ComputeResult.Text(text), ComputeResult.decode(byteArrayOf(0) + text.encodeToByteArray()))
        assertEquals(invalid, ComputeResult.decode(byteArrayOf(1, 65)))
        assertEquals(invalid, ComputeResult.decode(byteArrayOf(77)))
        assertEquals(ComputeResult.Failure.SCRIPT, ComputeResult.decode(byteArrayOf(1)))
    }
}
