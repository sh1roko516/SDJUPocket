package com.sh1roko.sdjupocket.modules

import com.sh1roko.sdjupocket.contracts.notice.NoticeCategory
import com.sh1roko.sdjupocket.contracts.notice.NoticeSections
import com.sh1roko.sdjupocket.features.notice.NoticeRegistration
import com.sh1roko.sdjupocket.ui.screen.Destination
import com.sh1roko.sdjupocket.ui.screen.workspaceLabel
import com.sh1roko.sdjupocket.workspace.WorkspaceCodec
import org.junit.Assert.*
import org.junit.Test

class NoticeRegistrationTest {
    @Test fun descriptionsFollowTheActiveDirectoryAndItsOrder() {
        val single = NoticeSections(NoticeCategory.Week to "校历周报")
        assertEquals("校历周报", NoticeRegistration.subtitle(single))
        val reordered = NoticeSections(NoticeCategory.Week to "本周", NoticeCategory.School to "公告")
        assertEquals("本周与公告", NoticeRegistration.subtitle(reordered))
    }

    // Deliberately independent of the new declaration. These names already exist on users' devices.
    private val page = "official.notice/inbox"
    private val action = "official.notice/open"
    private val entry = "official.notice/entry.inbox"

    @Test fun managementMoreAndWorkspaceDescribeTheSamePageWithoutAnAccount() {
        val snapshot = ModuleSnapshot()
        val owner = snapshot.owner(Destination.Notices)
        val row = snapshot.more.getValue("学校事务").single { it.id == entry }
        assertSame(Builtin.Notice, owner)
        assertEquals("official.notice", owner.id)
        assertEquals("资讯通知", owner.title)
        assertEquals("校务公告、一周安排与校内通知", owner.summary)
        assertEquals(owner.title, row.title)
        assertSame(owner.icon, row.icon)
        assertSame(NoticeRegistration.inbox.icon, row.icon)
        assertSame(NoticeRegistration.reader, NoticeRegistration.inbox.reader)
        assertEquals(owner.id, NoticeRegistration.reader.module.descriptor.id)
        assertEquals(owner.summary, row.subtitle)
        assertEquals(owner.title, workspaceLabel(action))
        assertEquals(listOf(page), owner.pages.map { it.id })
        assertEquals(listOf(action), owner.actions.map { it.id })
        assertEquals(listOf(entry), owner.settings.map { it.id })
        assertEquals(listOf("campus.notice.read"), owner.services.map { it.id })
        assertEquals("资讯列表与正文", owner.services.single().title)
        assertEquals(Destination.Notices, row.destination)
        listOf(page, "Notices").forEach { assertEquals(row.destination, snapshot.resolveDestination(it)) }
        listOf(action, "Notices").forEach { assertEquals(row.destination, snapshot.resolveAction(it)) }
        assertNotNull(snapshot.detail(row.destination))
        assertNull(snapshot.resolveAction(page))
        assertNull(snapshot.resolveDestination(action))
        assertNull(snapshot.resolveDestination(entry))
        assertNull(snapshot.resolveAction(entry))
    }

    @Test fun oldShortcutSurvivesDisablingRestartAndReactivation() {
        val original = ModuleSnapshot()
        val paused = ModuleStore.decode("v1\nofficial.notice\nend")
        val template = """
            {
              "schema": 1, "name": "公告", "tabs": ["host.home", "host.more"],
              "start": "host.home", "cards": [], "actions": ["official.notice/open"]
            }
        """.trimIndent()
        val workspace = WorkspaceCodec.importTemplate(template)
        assertFalse(workspace.usesPlugins())
        assertEquals(listOf(action), workspace.missing(paused))
        assertNull(paused.detail(Destination.Notices))
        assertTrue(paused.more.values.flatten().none { it.id == entry })
        for (key in listOf("Notices", action, page)) {
            assertNull(paused.resolveDestination(key))
            assertNull(paused.resolveAction(key))
        }
        val restored = paused.changed(Builtin.Notice, true)
        val roundTrip = WorkspaceCodec.importTemplate(WorkspaceCodec.exportTemplate(workspace))
        assertEquals(listOf(action), roundTrip.actions)
        assertTrue(roundTrip.missing(restored).isEmpty())
        assertEquals(Destination.Notices, restored.resolveAction(roundTrip.actions.single()))
        assertNotSame(paused.activation(Builtin.Notice), restored.activation(Builtin.Notice))
        assertEquals(original.more, restored.more)
        assertSame(original.detail(Destination.Notices), restored.detail(Destination.Notices))
    }
}
