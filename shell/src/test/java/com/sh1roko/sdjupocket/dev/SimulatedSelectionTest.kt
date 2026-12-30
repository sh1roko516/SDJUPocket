package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.ComputeResult.Failure
import com.sh1roko.sdjupocket.dev.ComputeResult.Page
import com.sh1roko.sdjupocket.dev.ComputeResult.Text
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.SessionRequest
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SimulatedSelectionTest {
    @get:Rule val dir = TemporaryFolder()
    private lateinit var shelf: ExtensionShelf
    private lateinit var page: Entry
    private var now = 42_000L

    @Before fun prepare() {
        fun example(id: String) = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
            .inputStream().use(Preview::read)
        val adapter = example(DEMO_ADAPTER)
        shelf = ExtensionShelf(dir.root, adapter.entry.digest, clock = { now },
            transport = SchoolTransport { _, _, _ -> throw AssertionError("Selection must stay offline") })
        shelf.install(adapter)
        page = shelf.install(example("page.selection")).byId.getValue("page.selection")
        signIn("a")
    }

    private fun allow(request: SessionRequest, granted: Boolean = true) {
        shelf.allowQuery(page, request, granted, shelf.load().school.sessionId)
    }

    private fun signIn(account: String) {
        shelf.useAccount(account)
        allow(selectionRead)
    }

    private fun catalog() = runBlocking {
        shelf.query(shelf.snapshot(page), page, selectionRead, emptyMap())
    }

    private fun propose(id: String = "M101", request: SessionRequest = selectionAdd) =
        shelf.propose(shelf.snapshot(page), page, request, mapOf("id" to id))

    private fun reject(proposal: SchoolProposal) {
        assertThrows(IllegalArgumentException::class.java) { shelf.confirm(proposal) }
    }

    @Test fun grantingAnActionNeverSubmitsAPreviousProposalOrGrantsTheReverseAction() {
        val original = catalog()
        val denied = propose()
        assertTrue(denied.needsGrant)
        reject(denied)
        val waiting = propose()
        allow(selectionAdd)
        reject(waiting)
        val add = propose()
        assertFalse(add.needsGrant)
        assertNull(add.problem)
        assertEquals("高等数学", add.course.name)
        assertEquals(original, catalog())
        shelf.confirm(add)
        reject(add)
        val enrolled = catalog()
        assertTrue(enrolled.contains(""""remaining":2,"selected":true,"conflict":false"""))
        assertTrue(enrolled.contains(""""selected":false,"conflict":true"""))
        val deniedDrop = propose(request = selectionDrop)
        assertTrue(deniedDrop.needsGrant)
        reject(deniedDrop)
        assertEquals(enrolled, catalog())
        allow(selectionDrop)
        shelf.confirm(propose(request = selectionDrop))
        assertEquals(original, catalog())
    }

    @Test fun cancellationRevocationAndCompetingConfirmationsInvalidatePendingWork() {
        allow(selectionAdd)
        val original = catalog()
        val cancelled = propose()
        cancelled.discard()
        reject(cancelled)
        val stale = propose()
        val snapshot = shelf.snapshot(page)
        allow(selectionAdd, false)
        allow(selectionAdd)
        reject(stale)
        assertThrows(SchoolFailure::class.java) {
            shelf.propose(snapshot, page, selectionAdd, mapOf("id" to "M101"))
        }
        assertEquals(original, catalog())
        val secondWindow = propose("L105")
        shelf.confirm(propose())
        val enrolled = catalog()
        reject(secondWindow)
        assertEquals(enrolled, catalog())
        assertNull(propose("L105").problem)
    }

    @Test fun bothTheConfirmationAndTheUnderlyingSessionMustStillBeFresh() {
        allow(selectionAdd)
        val original = catalog()
        val expired = propose()
        now += SchoolProposal.VALID_MS
        reject(expired)
        val rolledBack = propose()
        now--
        reject(rolledBack)
        now = shelf.load().school.expiresAt - 1
        val lastMoment = propose()
        now++
        assertThrows(SchoolFailure::class.java) { shelf.confirm(lastMoment) }
        assertTrue(shelf.load().school.expired)
        signIn("a")
        assertEquals(original, catalog())
    }

    @Test fun duplicateFullConflictingOverLimitAndMissingCoursesCannotBeCommitted() {
        allow(selectionAdd)
        allow(selectionDrop)
        shelf.confirm(propose())
        val enrolled = catalog()
        for ((proposal, reason) in listOf(
            propose() to "已经选择了这门课",
            propose("C103") to "这门课已满员",
            propose("P102") to "与已选课程时间冲突",
            propose("D104") to "超过 6 学分上限",
            propose("L105", selectionDrop) to "还未选择这门课",
        )) {
            assertEquals(reason, proposal.problem)
            reject(proposal)
        }
        assertEquals(enrolled, catalog())
    }

    @Test fun coursesPersistPerAccountButPendingActionsDoNotSurviveSwitchingBack() {
        allow(selectionAdd)
        val empty = catalog()
        shelf.confirm(propose())
        val first = catalog()
        val old = propose("L105")
        signIn("b")
        assertEquals(empty, catalog())
        assertTrue(propose().needsGrant)
        allow(selectionAdd)
        shelf.confirm(propose("D104"))
        val second = catalog()
        assertNotEquals(first, second)
        signIn("a")
        allow(selectionAdd)
        reject(old)
        assertEquals(first, catalog())
        signIn("b")
        assertEquals(second, catalog())
    }

    @Test fun damagedRecordsRequireAnExplicitResetForTheReviewedAccount() {
        val empty = catalog()
        val damaged = File(dir.root, "selection-v1-a")
        for (rows in listOf("UNKNOWN", "M101\nP102", "M101\nM101", "C103", "M101\nD104")) {
            damaged.writeText(rows)
            val failure = assertThrows(SchoolFailure::class.java) { catalog() }
            assertEquals(SchoolError.SELECTION_DAMAGED, failure.reason)
            assertEquals(rows, damaged.readText())
        }
        val previous = shelf.load()
        signIn("b")
        allow(selectionAdd)
        shelf.confirm(propose())
        val enrolled = catalog()
        assertThrows(IllegalArgumentException::class.java) { shelf.resetSelection(previous) }
        assertEquals(enrolled, catalog())
        signIn("a")
        assertThrows(IllegalArgumentException::class.java) { shelf.resetSelection(previous) }
        assertTrue(damaged.exists())
        shelf.resetSelection(shelf.load())
        assertEquals(empty, catalog())
        signIn("b")
        assertEquals(enrolled, catalog())
    }

    @Test fun finalValidationFailurePreservesPreviousCoursesAndDiscardsTheStagedFile() {
        allow(selectionAdd)
        shelf.confirm(propose())
        val enrolled = catalog()
        val next = propose("L105")
        assertThrows(IllegalStateException::class.java) {
            SimulatedSelection(dir.root).apply(next) { error("session expired before publication") }
        }
        assertEquals(enrolled, catalog())
        assertFalse(File(dir.root, "selection-v1-a.pending").exists())
    }

    @Test fun onlyOneProposalFromAButtonCanReachHostConfirmation() {
        allow(selectionAdd)
        val original = catalog()
        val render = """{"op":"render","state":"0","sections":[{"id":"main","title":"","nodes":[
            {"id":"tab","type":"tabs","label":"模拟选课","options":["选课","已选"],"selected":0},
            {"id":"add_m101","type":"button","label":"选课"}]}]}""".encodeToByteArray()
        val add = """{"op":"propose","session":"sdju.jwgl.session@1","operation":"demo.selection.add","params":"{\"id\":\"M101\"}"}"""
        fun invoke(event: PageInteraction?, vararg messages: String) = runBlocking {
            ServiceRuntime(shelf) { _, _, exchange ->
                for (message in messages) exchange(message.encodeToByteArray())
                exchange(render)
                Text("rendered")
            }.run(page, event)
        }

        assertEquals(Failure.SCHOOL_DENIED, invoke(null, add))
        val first = invoke(null) as Page
        assertEquals(Failure.SCHOOL_DENIED, invoke(PageInteraction(first, PageEvent("tab", "1")), add))
        val click = PageEvent("add_m101", "")
        val button = PageInteraction(first, click)
        assertEquals(Failure.SCHOOL_DENIED, invoke(button, add, add))
        for (invalid in listOf(
            add.replace("propose", "query"),
            add.replace("selection.add", "selection.read"),
            add.replace("M101", "UNKNOWN"),
            add.replace("""\"M101\"""", """\"M101\",\"account\":\"b\""""),
        )) assertEquals(Failure.SCHOOL_DENIED, invoke(button, invalid))
        val pending = invoke(button, add) as Page
        assertEquals(Failure.STALE, invoke(PageInteraction(pending, click), add))
        assertEquals(original, catalog())
        val proposal = requireNotNull(pending.proposal)
        assertEquals(selectionAdd, proposal.request)
        assertEquals("M101", proposal.course.id)
        shelf.confirm(proposal)
        assertEquals(Failure.STALE, invoke(button, add))
    }
}
