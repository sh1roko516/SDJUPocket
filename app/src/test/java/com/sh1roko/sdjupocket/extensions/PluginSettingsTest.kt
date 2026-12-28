package com.sh1roko.sdjupocket.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSettingsTest {
    private val toggle = SettingField("show", SettingKind.Toggle, "显示课程", "on")
    private val text = SettingField("note", SettingKind.Text, "备注", "默认提醒")
    private val mode = SettingField("mode", SettingKind.Choice, "排版", "a", mapOf("a" to "两行", "b" to "一行"))
    private val schema = PluginSettings(1, listOf(toggle, text, mode))
    private val saved = schema.save(mapOf("show" to "off", "note" to "自定义", "mode" to "b"))
    private val root = PluginNode.Group(listOf(
        PluginNode.Items(listOf(PluginNode.IfSetting("show", "on", listOf(PluginNode.NextCourse)))),
        PluginNode.SettingText("note"),
    ))
    private val card = PluginCard("test.pkg/card", "示例", root, schema)

    @Test fun orderedDefaultsAndHiddenGroupsResolveWithoutChangingTemplate() {
        val before = card.display()
        assertEquals(PluginNode.Group(listOf(PluginNode.Text("自定义"))), card.display(saved).root)
        assertFalse(saved.toString().contains("自定义"))
        assertFalse(schema.resolve(saved).toString().contains("自定义"))
        assertEquals(root, card.root)
        assertEquals(before, card.display())
        assertEquals(2, (before.root as PluginNode.Group).children.size)
        val empty = card.copy(root = root.children.first()).display(saved)
        assertNull(empty.root)
        assertFalse(empty.review)
    }

    @Test fun migrationUsesMatchingKeysAndKindsEvenWithNewLabelsAndOrder() {
        val next = PluginSettings(2, listOf(
            text.copy(label = "新标题"), mode, toggle, toggle.copy(id = "later", label = "更多"),
        ))
        val selected = next.resolve(saved)
        assertFalse(selected.review)
        assertEquals(mapOf("note" to "自定义", "mode" to "b", "show" to "off", "later" to "on"), selected.values)
        assertEquals(2, next.save(selected.values).version)
        assertTrue(next.copy(version = 1).resolve(saved).review)
    }

    @Test fun incompatibleValuesNeedConfirmationAndNeverOpenABranch() {
        val cases = listOf(
            card.copy(settings = schema.copy(fields = listOf(toggle, text))),
            card.copy(settings = schema.copy(fields = listOf(text, toggle, text.copy(id = "mode")))),
            card.copy(settings = schema.copy(fields = listOf(toggle, text, mode.copy(options = mapOf("a" to "A"))))),
            card.copy(settings = null),
        )
        cases.forEach {
            assertEquals(PluginDisplay(null, review = true), it.display(saved))
        }
        assertTrue(card.display(saved.copy(version = 2)).review)
        val changed = schema.copy(version = 2, fields = listOf(toggle, text, mode.copy(options = mapOf("a" to "A"))))
        val choice = changed.resolve(saved)
        assertEquals("a", choice.values["mode"])
        assertEquals("自定义", choice.values["note"])
    }

    @Test fun valuesAreBoundedAndTypedBeforeSaving() {
        assertThrows(IllegalArgumentException::class.java) { schema.save(emptyMap()) }
        assertThrows(IllegalArgumentException::class.java) { schema.save(schema.defaults + ("extra" to "on")) }
        for ((key, value) in listOf("show" to "true", "mode" to "c", "note" to "  ", "note" to "a\nb",
            "note" to "<html>", "note" to "📚".repeat(41), "note" to "\u202e", "note" to "\ud800")) {
            assertThrows(IllegalArgumentException::class.java) { schema.save(schema.defaults + (key to value)) }
        }
        schema.save(schema.defaults + ("note" to "📚".repeat(40)))
    }
}
