package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.platform.runtime.ExtensionSpec
import com.sh1roko.sdjupocket.platform.runtime.SessionRequest
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.CRC32
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SchoolActionGrantsTest {
    @get:Rule val dir = TemporaryFolder()
    private var now = 42_000L
    private val adapter = Entry(
        ExtensionSpec(DEMO_ADAPTER, "模拟教务", "1.0.0", listOf(selectionRead.session), emptyList(),
            emptyMap(), emptyList()), "a".repeat(64),
    )
    private val page = Entry(
        ExtensionSpec("test.selection", "模拟选课", "1.0.0", emptyList(), emptyList(),
            mapOf(DEMO_ADAPTER to "1.0.0"), listOf("school.query", "school.action"), execution = "page@1",
            requests = listOf(selectionRead, selectionAdd, selectionDrop)), "b".repeat(64),
    )
    private fun open(pin: String? = adapter.digest) = SchoolSessions(dir.root, pin) { now }
    private fun status(owner: Entry = page) =
        Inventory(listOf(adapter, owner), emptyList(), school = open().read()).schoolStatus(owner)
    private fun allow(request: SessionRequest, allowed: Boolean = true, owner: Entry = page) =
        open().allow(open().read(), owner, request, allowed)

    @Before fun login() = open().useAccount("a")

    @Test fun queryAloneIsReadyAndRevokingOneActionKeepsTheOther() {
        assertEquals(SchoolStatus.GRANT, status())
        assertThrows(IllegalArgumentException::class.java) { allow(selectionAdd) }
        allow(selectionRead)
        assertEquals(SchoolStatus.READY, status())
        assertFalse(open().read().granted(page, selectionDrop))
        allow(selectionAdd)
        assertTrue(open().read().granted(page, selectionAdd))
        assertFalse(open().read().granted(page, selectionDrop))
        allow(selectionDrop)
        allow(selectionAdd, false)
        val state = open().read()
        assertFalse(state.granted(page, selectionAdd))
        assertTrue(state.granted(page, selectionDrop))
        assertTrue(state.granted(page, selectionRead))
        assertEquals(SchoolStatus.READY, status())
        allow(selectionDrop, false)
        assertFalse(open().read().granted(page, selectionDrop))
        assertEquals(SchoolStatus.READY, status())
    }

    @Test fun revokingARequiredQueryClearsActionsAndTheyNeverReturnOnRegrant() {
        val owner = page.copy(spec = page.spec.copy(requests = page.spec.requests + enrolments))
        allow(selectionRead, owner = owner)
        assertEquals(SchoolStatus.GRANT, status(owner))
        assertThrows(IllegalArgumentException::class.java) { allow(selectionAdd, owner = owner) }
        allow(enrolments, owner = owner)
        allow(selectionAdd, owner = owner)
        allow(selectionDrop, owner = owner)
        val previous = open().read()
        allow(selectionRead, false, owner)
        assertEquals(SchoolStatus.GRANT, status(owner))
        assertTrue(open().read().granted(owner, enrolments))
        assertThrows(IllegalArgumentException::class.java) { open().allow(previous, owner, selectionDrop, true) }
        allow(selectionRead, owner = owner)
        assertEquals(SchoolStatus.READY, status(owner))
        assertFalse(open().read().granted(owner, selectionAdd))
        assertFalse(open().read().granted(owner, selectionDrop))
    }

    @Test fun undeclaredReclassifiedAndUnrelatedRequestsAreDenied() {
        allow(selectionRead)
        val readOnly = page.copy(spec = page.spec.copy(requests = listOf(selectionRead)))
        assertThrows(IllegalArgumentException::class.java) { allow(selectionDrop, owner = readOnly) }
        for (invalid in listOf(selectionAdd.copy(mode = "query"), selectionRead.copy(mode = "action"),
            selectionAdd.copy(provider = "other.school"), selectionDrop.copy(session = "sdju.jwgl.session@2"))) {
            val owner = page.copy(spec = page.spec.copy(requests = listOf(selectionRead, invalid)))
            assertEquals(SchoolStatus.UNSUPPORTED, status(owner))
            assertThrows(IllegalArgumentException::class.java) { allow(invalid, owner = owner) }
        }
        val noPreview = page.copy(spec = page.spec.copy(requests = listOf(enrolments, selectionDrop)))
        assertEquals(SchoolStatus.UNSUPPORTED, status(noPreview))
        assertThrows(IllegalArgumentException::class.java) { allow(selectionDrop, owner = noPreview) }
    }

    @Test fun grantsBelongToOnePackageAndOneTrustedAdapter() {
        val other = page.copy(digest = "c".repeat(64))
        allow(selectionRead)
        allow(selectionDrop)
        assertFalse(open().read().granted(other, selectionDrop))
        assertFalse(open().read().granted(page.copy(enabled = false), selectionDrop))
        allow(selectionRead, owner = other)
        allow(selectionAdd, owner = other)
        open().forget(page.digest)
        assertEquals(SchoolStatus.GRANT, status())
        assertTrue(open().read().granted(other, selectionAdd))
        open().forget(adapter.digest)
        assertTrue(open().read().approvals.isEmpty())
        allow(selectionRead)
        allow(selectionAdd)
        assertTrue(open("d".repeat(64)).read().approvals.isEmpty())
        assertTrue(open().read().approvals.isEmpty())
    }

    @Test fun returningToSameAccountOrRollingClockBackDoesNotRestoreActionRights() {
        allow(selectionRead)
        allow(selectionAdd)
        val previous = open().read()
        open().useAccount("b")
        open().useAccount("a")
        assertNotEquals(previous.sessionId, open().read().sessionId)
        assertThrows(IllegalArgumentException::class.java) { open().allow(previous, page, selectionDrop, true) }
        assertTrue(open().read().approvals.isEmpty())
        allow(selectionRead)
        allow(selectionDrop)
        now += SESSION_DURATION
        assertTrue(open().read().expired)
        now -= SESSION_DURATION
        assertTrue(open().read().approvals.isEmpty())
        assertEquals(SchoolStatus.SIGN_IN, status())
    }

    @Test fun oldDigestListMigratesOnlyTheExactEnrolmentsQuery() {
        val generation = UUID.randomUUID()
        val owner = page.copy(spec = page.spec.copy(requests = page.spec.requests + enrolments))
        val file = File(dir.root, "demo-school-v1.bin")
        for (legacy in listOf(enrolments, selectionRead, selectionAdd, enrolments.copy(session = "other@1"))) {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use { out ->
                out.writeInt(1)
                out.writeUTF("b")
                out.writeLong(generation.mostSignificantBits)
                out.writeLong(generation.leastSignificantBits)
                out.writeLong(now - 100)
                out.writeUTF(adapter.digest)
                out.writeUTF(legacy.operation)
                out.writeUTF(legacy.session)
                out.writeByte(1)
                out.writeUTF(owner.digest)
                out.writeInt(CRC32().apply { update(bytes.toByteArray()) }.value.toInt())
            }
            file.writeBytes(bytes.toByteArray())
            val state = open().read()
            assertEquals("b", state.account)
            assertEquals(generation.toString(), state.sessionId)
            assertEquals(now - 100, state.issuedAt)
            assertEquals(legacy == enrolments, state.granted(owner, enrolments))
            assertTrue(page.spec.requests.none { state.granted(owner, it) })
            assertFalse(bytes.toByteArray().contentEquals(file.readBytes()))
            assertEquals(state, open().read())
        }
    }
}
