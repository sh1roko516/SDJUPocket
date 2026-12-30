package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.extensions.PluginChange.Enable
import com.sh1roko.sdjupocket.extensions.PluginChange.Grant
import com.sh1roko.sdjupocket.extensions.PluginChange.Install
import com.sh1roko.sdjupocket.extensions.PluginChange.Pause
import com.sh1roko.sdjupocket.extensions.PluginChange.Remove
import com.sh1roko.sdjupocket.extensions.PluginChange.Rollback
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val root get() = folder.root
    private val accountDir get() = root.listFiles()!!.single()
    private val pointer get() = accountDir.resolve("p-$ID.ptr")
    private val archives get() = accountDir.listFiles()!!.filter { it.extension == "sdplugin" }
    private fun open() = PluginStore(root)
    private fun PluginStore.state(owner: String = A) = observe(owner).value
    private fun PluginStore.single() = state().plugins.single()
    private fun PluginStore.apply(change: PluginChange, owner: String = A) = change(owner, state(owner), change)
    private fun PluginStore.reject(change: PluginChange) {
        val before = state()
        assertThrows(IllegalArgumentException::class.java) { apply(change) }
        assertSame(before, state())
    }

    private fun PluginStore.installEnabled() {
        apply(Install(pack()))
        apply(Grant(ID, READ, true))
        apply(Enable(ID, true))
    }

    @Test fun accountChangeBeforePublishDropsStagedArchiveAndPreservesPreviousGrant() {
        val store = open()
        val before = store.state()
        assertThrows(IllegalStateException::class.java) {
            store.change(A, before, Install(pack())) { error("account changed") }
        }
        assertTrue(archives.isEmpty())
        assertSame(before, store.state())
        store.installEnabled()
        val enabled = store.state()
        for (change in listOf(Remove(ID), Pause(true), Grant(ID, READ, false))) {
            assertThrows(IllegalStateException::class.java) {
                store.change(A, enabled, change) { error("account changed") }
            }
            assertSame(enabled, store.state())
            assertEquals(enabled.plugins, open().state().plugins)
            assertFalse(open().state().paused)
        }
    }

    @Test fun grantsAreBoundToAccountPackageCapabilityAndRevision() {
        val store = open()
        val flow = store.observe(A)
        val bytes = pack()
        store.apply(Install(bytes))
        val pkg = store.single().pkg
        assertEquals(InstalledPlugin(pkg, false, emptySet(), false), store.single())
        store.reject(Enable(ID, true))
        store.apply(Grant(ID, READ, true))
        assertFalse(flow.value.allows(pkg, READ))
        store.apply(Enable(ID, true))
        val running = flow.value
        store.apply(Enable(ID, true))
        assertSame(running, flow.value)
        assertTrue(running.allows(pkg, READ))
        assertFalse(running.allows(pkg, "undeclared.read"))
        assertFalse(running.allows(pkg.copy(sha256 = "0".repeat(64)), READ))
        store.apply(Install(bytes), B)
        assertFalse(store.state(B).allows(pkg, READ))
        assertThrows(IllegalArgumentException::class.java) { store.change(B, running, Grant(ID, READ, true)) }
        store.apply(Grant(ID, READ, false))
        assertFalse(flow.value.allows(pkg, READ))
        assertFalse(store.single().enabled)
        store.apply(Grant(ID, READ, true))
        store.apply(Enable(ID, true))
        assertTrue(flow.value.allows(pkg, READ))
        assertFalse(flow.value.allows(pkg, READ, running.revision))
        assertThrows(IllegalArgumentException::class.java) { store.change(A, running, Remove(ID)) }
        store.apply(Enable(ID, false))
        assertTrue(open().single().grants.isEmpty())
        store.apply(Grant(ID, READ, true))
        store.apply(Enable(ID, false))
        assertTrue(open().single().grants.isEmpty())
        store.apply(Remove(ID))
        assertTrue(open().state().plugins.isEmpty())
        assertEquals(pkg, open().state(B).plugins.single().pkg)
    }

    @Test fun upgradingAnExamPluginDoesNotGrantCoursesAndPartialGrantsSurviveRestart() {
        val store = open()
        store.installEnabled()
        val original = store.single().pkg
        assertEquals("11", pointer.readText().split(' ')[3])
        store.reject(Grant(ID, COURSE, true))
        store.apply(Install(pack(version = "2.0.0", course = true), original.sha256))
        assertTrue(open().single().grants.isEmpty())
        store.apply(Grant(ID, READ, true))
        store.reject(Enable(ID, true))
        val next = open()
        assertEquals(setOf(READ), next.single().grants)
        next.apply(Grant(ID, COURSE, true))
        next.apply(Enable(ID, true))
        val running = open().state()
        val pkg = running.plugins.single().pkg
        assertTrue(running.allows(pkg, COURSE) && running.allows(pkg, READ))
        next.apply(Grant(ID, READ, false))
        val revoked = open()
        assertEquals(setOf(COURSE), revoked.single().grants)
        assertFalse(revoked.state().allows(pkg, COURSE))
        revoked.reject(Enable(ID, true))
        revoked.apply(Grant(ID, READ, true))
        revoked.apply(Enable(ID, true))
        assertFalse(revoked.state().allows(pkg, COURSE, running.revision))
        revoked.apply(Grant(ID, COURSE, false))
        assertEquals(setOf(READ), open().single().grants)
        assertFalse(revoked.state().allows(pkg, READ))
        revoked.apply(Rollback(ID))
        assertEquals(InstalledPlugin(original, false, emptySet(), false), open().single())
        assertEquals("00", pointer.readText().split(' ')[3])
    }

    @Test fun courseOnlyGrantsNeverAuthorizeExamActionsOrAnotherAccount() {
        val store = open()
        val bytes = pack(exams = false, course = true)
        store.apply(Install(bytes))
        store.reject(Grant(ID, READ, true))
        store.apply(Grant(ID, COURSE, true))
        store.apply(Enable(ID, true))
        val pkg = store.single().pkg
        assertTrue(open().state().allows(pkg, COURSE))
        assertFalse(store.state().allows(pkg, READ))
        store.apply(Install(bytes), B)
        assertFalse(store.state(B).allows(pkg, COURSE))
        store.apply(Pause(true))
        assertFalse(open().state().allows(pkg, COURSE))
        store.apply(Pause(false))
        store.apply(Enable(ID, false))
        assertTrue(open().single().grants.isEmpty())
    }

    @Test fun safeModeSurvivesRestartAndResumingInvalidatesOldRequests() {
        val store = open()
        store.installEnabled()
        val pkg = store.single().pkg
        val revision = store.state().revision
        store.apply(Pause(true))
        assertTrue(store.single().enabled && store.single().grants.isNotEmpty())
        assertFalse(store.state().allows(pkg, READ))
        assertFalse(store.state(B).paused)
        val next = open()
        assertTrue(next.state().paused)
        assertFalse(next.state().allows(pkg, READ))
        next.apply(Pause(false))
        assertTrue(next.state().allows(pkg, READ))
        assertFalse(next.state().allows(pkg, READ, revision))
        next.apply(Pause(true))
        next.apply(Grant(ID, READ, false))
        next.apply(Pause(false))
        assertFalse(next.state().allows(pkg, READ))
    }

    @Test fun localReplacementRequiresExplicitConfirmationAndResetsGrantsInBothDirections() {
        val store = open()
        store.installEnabled()
        val before = store.single()
        val digest = before.pkg.sha256
        val update = pack("1.10.0")
        store.reject(Install(update))
        store.reject(Install(update, "a".repeat(64)))
        store.reject(Install(pack("1.10.0", source = "changed"), digest))
        store.reject(Install(pack("1.2.0"), digest))
        store.reject(Install(pack("1.1.0"), digest))
        store.reject(Install(update.copyOf(16), digest))
        assertEquals(before, open().single())
        assertEquals(1, archives.size)
        store.apply(Install(update, digest))
        val next = open()
        assertEquals(InstalledPlugin(PluginCodec.parse(update), false, emptySet(), true, rollbackVersion = before.pkg.version), next.single())
        assertEquals(2, archives.size)
        next.apply(Grant(ID, READ, true))
        next.apply(Enable(ID, true))
        next.apply(Rollback(ID))
        assertEquals(before.copy(enabled = false, grants = emptySet()), open().single())
        next.reject(Rollback(ID))
        assertEquals(1, archives.size)
        next.apply(Remove(ID))
        assertTrue(accountDir.listFiles()!!.isEmpty())
    }

    @Test fun updatesRetainJustOneArchiveAndBrokenRollbackCannotDisplaceActiveVersion() {
        val store = open()
        store.installEnabled()
        val pkg = store.single().pkg
        store.apply(Install(pack("2.0.0"), pkg.sha256))
        val second = store.single().pkg
        store.apply(Install(pack("3.0.0"), second.sha256))
        assertEquals(2, archives.size)
        assertFalse(archives.any { pkg.sha256 in it.name })
        archives.single { second.sha256 in it.name }.writeBytes(pack("1.5.0"))
        store.reject(Rollback(ID))
        val reopened = open()
        assertFalse(reopened.single().canRollback)
        assertEquals("3.0.0", reopened.single().pkg.version)
        reopened.apply(Grant(ID, READ, true))
        reopened.apply(Enable(ID, true))
        assertTrue(open().single().enabled)
    }

    @Test fun interruptionQuotaAndDiskFailurePreserveCommittedPackageAndAccess() {
        val store = open()
        store.installEnabled()
        val original = store.single()
        val update = pack("1.3.0")
        val quota = PluginStore(root, archives.single().length())
        quota.reject(Install(update, original.pkg.sha256))
        val staging = accountDir.resolve("staging")
        assertTrue(staging.mkdir())
        val failure = assertThrows(IllegalArgumentException::class.java) { store.apply(Grant(ID, READ, false)) }
        assertFalse(failure.message.orEmpty().contains(root.path))
        assertEquals(original, store.single())
        // Simulate termination after writing the new blob but before committing the pointer.
        val archive = accountDir.resolve("p-$ID.${PluginCodec.parse(update).sha256}.sdplugin")
        archive.writeBytes(update)
        staging.writeText("incomplete pointer")
        val next = open()
        assertEquals(original, next.single())
        assertFalse(staging.exists())
        assertFalse(archive.exists())
        assertEquals(1, archives.size)
    }

    @Test fun damagedActiveArchiveIsIsolatedUntilRemovedWithoutAffectingOtherCards() {
        val store = open()
        store.installEnabled()
        archives.single().writeBytes(pack("1.9.0"))
        store.apply(Install(pack(id = OTHER, exams = false)))
        store.apply(Enable(OTHER, true))
        val next = open()
        assertEquals(setOf(ID), next.state().quarantined)
        assertEquals(OTHER, next.single().pkg.id)
        assertTrue(next.single().enabled)
        next.reject(Grant(OTHER, READ, true))
        next.reject(Grant(ID, READ, true))
        next.reject(Enable(ID, true))
        next.reject(Rollback(ID))
        next.reject(Install(pack("2.0.0")))
        next.apply(Remove(ID))
        assertTrue(open().state().quarantined.isEmpty())
        assertEquals(1, archives.size)
        assertTrue(open().single().enabled)
    }

    @Test fun legacyManualInstallCannotRetainAnOfficialIdOrGrantsAfterUpgrade() {
        val bytes = pack(id = "pocket.components.legacy")
        val pkg = PluginCodec.parse(bytes)
        val directory = root.resolve(MessageDigest.getInstance("SHA-256").digest(A.toByteArray()).toHexString())
        // Pre-upgrade builds let a manual package use this ID, without any catalog signature.
        PluginFiles(directory, 1_000_000).save(
            null, PluginRecord(pkg, enabled = true, grants = pkg.permissions), bytes,
        ) { it() }

        val pointer = directory.resolve("p-${pkg.id}.ptr")
        val payload = pointer.readText().substringBeforeLast(" ")
        val binding = "${directory.name} ${pkg.id} $payload".toByteArray()
        val checksum = MessageDigest.getInstance("SHA-256").digest(binding).toHexString()
        pointer.writeText("$payload $checksum")

        val store = open()
        assertTrue(store.state().plugins.isEmpty())
        assertEquals(setOf(pkg.id), store.state().quarantined)
        assertFalse(store.state().allows(pkg, READ))
        store.apply(Remove(pkg.id))
        assertTrue(archives.isEmpty())
    }

    @Test fun unknownHostProvenanceCannotBeClaimedByLocalMetadata() {
        val store = open()
        store.installEnabled()
        val digest = store.single().pkg.sha256
        val payload = pointer.readText().substringBeforeLast(" ").replaceFirst("local-v1", "catalog-v1")
        val binding = "${accountDir.name} $ID $payload".toByteArray()
        val checksum = MessageDigest.getInstance("SHA-256").digest(binding).toHexString()
        pointer.writeText("$payload $checksum")
        val next = open()
        assertEquals(setOf(ID), next.state().quarantined)
        next.reject(Install(pack("2.0.0"), digest))
        assertEquals("$payload $checksum", pointer.readText())
        next.apply(Remove(ID))
        assertTrue(archives.isEmpty())
    }

    @Test fun corruptedMetadataCannotRestoreOrTransferGrants() {
        val store = open()
        store.installEnabled()
        val original = pointer.readBytes()
        val a = accountDir
        val bytes = archives.single().readBytes()
        store.apply(Install(bytes), B)
        val b = root.listFiles()!!.single { it != a }
        assertFalse(a.name.contains(A))
        b.resolve("p-$ID.ptr").writeBytes(original)
        a.resolve("p-$ID.ptr").writeBytes(ByteArray(513))
        val next = open()
        assertEquals(setOf(ID), next.state().quarantined)
        assertEquals(setOf(ID), next.state(B).quarantined)
    }

    @Test fun namesFromActionsCannotSelectPathsAndCountLimitIncludesQuarantine() {
        val store = open()
        assertThrows(IllegalArgumentException::class.java) { store.observe(" ") }
        store.reject(Remove("../other"))
        repeat(16) { store.apply(Install(pack(id = "test.pkg$it", exams = false))) }
        accountDir.resolve("p-test.pkg0.ptr").writeText("broken")
        val next = open()
        next.reject(Install(pack()))
        assertEquals(15, next.state().plugins.size)
        next.apply(Remove("test.pkg0"))
        next.apply(Install(pack()))
        assertEquals(16, open().state().plugins.size)
    }

    @Test fun configurationIdentityFollowsConfirmedUpdatesButNotAnUnrelatedReinstall() {
        val store = open()
        val first = pack(version = "1.0.0", exams = false, settings = true)
        val second = pack(version = "1.1.0", exams = false, settings = true)
        val third = pack(version = "1.2.0", exams = false, settings = true)
        store.apply(Install(first))
        val original = store.single().settingsOrigin
        original.validate()
        store.apply(Install(second, original.digest))
        val upgraded = open().single().settingsOrigin
        assertTrue(upgraded.accepts(original))
        store.apply(Install(third, upgraded.digest))
        assertTrue(open().single().settingsOrigin.accepts(original))
        store.apply(Rollback(ID))
        assertTrue(open().single().settingsOrigin.accepts(original))
        store.apply(Remove(ID))
        store.apply(Install(second))
        val restored = open().single().settingsOrigin
        assertTrue(restored.accepts(upgraded))
        assertFalse(restored.accepts(original))
        assertFalse(restored.accepts(restored.copy(source = "different")))
        store.apply(Install(third, restored.digest))
        val afterRestore = open().single().settingsOrigin
        assertTrue(afterRestore.accepts(upgraded))
        assertFalse(afterRestore.accepts(original))
        assertFalse(afterRestore.accepts(upgraded.copy(issuer = "catalog:" + "b".repeat(64))))
        val publisher = restored.copy(issuer = "catalog:" + "a".repeat(64))
        assertFalse(restored.accepts(publisher))
        assertFalse(publisher.accepts(publisher.copy(issuer = "catalog:" + "b".repeat(64))))
        assertTrue(publisher.accepts(publisher.copy(digest = original.digest)))
    }

    @Test fun assignmentPermissionIsIndependentAcrossUpgradeReopenAndRollback() {
        val store = open()
        store.apply(Install(pack(course = true)))
        store.apply(Grant(ID, READ, true))
        store.apply(Grant(ID, COURSE, true))
        store.apply(Enable(ID, true))
        assertEquals("111", pointer.readText().split(' ')[3])
        val before = store.single().pkg
        store.reject(Grant(ID, ASSIGNMENTS, true))
        store.apply(Install(pack(version = "2.0.0", course = true, assignments = true), before.sha256))
        assertEquals("0000", pointer.readText().split(' ')[3])
        store.apply(Grant(ID, COURSE, true))
        store.apply(Grant(ID, READ, true))
        store.reject(Enable(ID, true))
        val upgraded = open()
        assertEquals(setOf(COURSE, READ), upgraded.single().grants)
        upgraded.apply(Grant(ID, ASSIGNMENTS, true))
        upgraded.apply(Enable(ID, true))
        assertEquals("1111", pointer.readText().split(' ')[3])
        assertTrue(open().state().allows(upgraded.single().pkg, ASSIGNMENTS))
        upgraded.apply(Grant(ID, ASSIGNMENTS, false))
        assertEquals(setOf(READ, COURSE), open().single().grants)
        assertFalse(open().single().enabled)
        upgraded.apply(Rollback(ID))
        assertEquals("000", pointer.readText().split(' ')[3])
        assertEquals(InstalledPlugin(before, false, emptySet(), false), open().single())
    }

    @Test fun assignmentOnlyReaderCannotAccidentallyGrantExamOrCourse() {
        val store = open()
        store.apply(Install(pack(exams = false, assignments = true)))
        store.reject(Grant(ID, COURSE, true))
        store.reject(Grant(ID, READ, true))
        store.apply(Grant(ID, ASSIGNMENTS, true))
        store.apply(Enable(ID, true))
        assertEquals("1001", pointer.readText().split(' ')[3])
        val restored = open().single()
        assertEquals(setOf(ASSIGNMENTS), restored.grants)
        assertTrue(open().state().allows(restored.pkg, ASSIGNMENTS))
        assertFalse(open().state(B).allows(restored.pkg, ASSIGNMENTS))
        store.apply(Enable(ID, false))
        assertEquals("0000", pointer.readText().split(' ')[3])
    }

    @Test fun extraWeekFlagOnAnOlderRecordIsQuarantinedInsteadOfGrantingOrCrashing() {
        val store = open()
        store.installEnabled()
        val raw = pointer.readText()
        pointer.writeText(raw.replace(" 11 ", " 11001 "))
        assertEquals(setOf(ID), open().state().quarantined)
    }

    @Test fun weekDoesNotInheritPreviousPermissionsOrSurviveRollback() {
        val store = open()
        store.apply(Install(pack(course = true, assignments = true)))
        for (permission in listOf(READ, COURSE, ASSIGNMENTS)) store.apply(Grant(ID, permission, true))
        store.apply(Enable(ID, true))
        val legacy = store.single().pkg
        assertEquals("1111", pointer.readText().split(' ')[3])
        assertFalse(open().state().allows(legacy, WEEK))
        store.reject(Grant(ID, WEEK, true))
        store.apply(Install(pack(version = "2.0.0", course = true, assignments = true, week = true), legacy.sha256))
        assertEquals("00000", pointer.readText().split(' ')[3])
        for (permission in listOf(READ, COURSE, ASSIGNMENTS)) store.apply(Grant(ID, permission, true))
        store.reject(Enable(ID, true))
        val next = open()
        assertEquals(legacy.permissions, next.single().grants)
        next.apply(Grant(ID, WEEK, true))
        next.apply(Enable(ID, true))
        val expanded = next.single().pkg
        assertTrue(open().state().allows(expanded, WEEK))
        next.apply(Rollback(ID))
        assertEquals(InstalledPlugin(legacy, false, emptySet(), false), open().single())
        assertEquals("0000", pointer.readText().split(' ')[3])
        next.reject(Grant(ID, WEEK, true))
    }

    @Test fun weekRemainsIndependentAndOldReadsCannotReturnAfterRegrant() {
        val store = open()
        val bytes = pack(exams = false, week = true)
        store.apply(Install(bytes))
        store.reject(Grant(ID, COURSE, true))
        store.apply(Grant(ID, WEEK, true))
        store.apply(Enable(ID, true))
        assertEquals("10001", pointer.readText().split(' ')[3])
        val pkg = store.single().pkg
        assertTrue(open().state().allows(pkg, WEEK))
        assertFalse(store.state().allows(pkg, COURSE))
        val issued = store.state()
        store.apply(Grant(ID, WEEK, false))
        assertFalse(open().single().enabled)
        assertEquals("00000", pointer.readText().split(' ')[3])
        store.apply(Grant(ID, WEEK, true))
        store.apply(Enable(ID, true))
        assertTrue(store.state().allows(pkg, WEEK))
        assertFalse(store.state().allows(pkg, WEEK, issued.revision))
        store.apply(Install(bytes), B)
        assertFalse(store.state(B).allows(pkg, WEEK))
        store.apply(Enable(ID, false))
        assertTrue(open().single().grants.isEmpty())
    }

    @Test fun examSummaryUsesANewGrantBitWithoutExtendingExistingExamAccess() {
        val store = open()
        store.apply(Install(pack(course = true, assignments = true, week = true)))
        val legacy = store.single().pkg
        for (permission in legacy.permissions) store.apply(Grant(ID, permission, true))
        store.apply(Enable(ID, true))
        assertEquals("11111", pointer.readText().split(' ')[3])
        assertFalse(open().state().allows(legacy, SUMMARY))
        store.reject(Grant(ID, SUMMARY, true))

        val update = pack("2.0.0", course = true, assignments = true, week = true, examSummary = true)
        store.apply(Install(update, legacy.sha256))
        assertEquals("000000", pointer.readText().split(' ')[3])
        val current = store.single().pkg
        for (permission in legacy.permissions) store.apply(Grant(ID, permission, true))
        store.reject(Enable(ID, true))
        assertFalse(open().state().allows(current, SUMMARY))
        store.apply(Grant(ID, SUMMARY, true))
        store.apply(Enable(ID, true))
        assertEquals("111111", pointer.readText().split(' ')[3])
        assertTrue(open().state().allows(current, SUMMARY))
        val revision = store.state().revision
        store.apply(Grant(ID, SUMMARY, false))
        assertFalse(open().state().allows(current, READ))
        store.apply(Grant(ID, SUMMARY, true))
        store.apply(Enable(ID, true))
        assertFalse(store.state().allows(current, SUMMARY, revision))
        store.apply(Rollback(ID))
        assertEquals(InstalledPlugin(legacy, false, emptySet(), false), open().single())
        assertEquals("00000", pointer.readText().split(' ')[3])
        store.reject(Grant(ID, SUMMARY, true))
    }

    @Test fun localExamSummarySelectionSurvivesConfirmedUpgradeButNotFreshInstall() {
        val store = open()
        store.apply(Install(pack(exams = false, examSummary = true)))
        val first = store.single()
        store.reject(Grant(ID, READ, true))
        store.apply(Grant(ID, SUMMARY, true))
        store.apply(Enable(ID, true))
        assertEquals("100001", pointer.readText().split(' ')[3])
        assertTrue(open().state().allows(first.pkg, SUMMARY))
        assertFalse(store.state().allows(first.pkg, READ))
        val update = pack("2.0.0", exams = false, examSummary = true)
        store.apply(Install(update, first.pkg.sha256))
        val upgraded = open().single()
        assertTrue(upgraded.settingsOrigin.accepts(first.settingsOrigin))
        assertTrue(upgraded.grants.isEmpty())
        assertFalse(upgraded.enabled)
        store.apply(Remove(ID))
        store.apply(Install(update))
        assertFalse(open().single().settingsOrigin.accepts(first.settingsOrigin))
    }

    @Test fun aLocalWeekPageRetainsItsIdentityOnlyAcrossConfirmedUpdates() {
        val store = open()
        val first = pack(exams = false, week = true, page = true)
        val next = pack("2.0.0", exams = false, week = true, page = true)
        store.apply(Install(first))
        val origin = store.single().settingsOrigin
        store.apply(Grant(ID, WEEK, true))
        store.apply(Enable(ID, true))
        store.apply(Install(next, origin.digest))
        val updated = open().single()
        assertTrue(updated.settingsOrigin.accepts(origin))
        assertFalse(updated.enabled)
        assertTrue(updated.grants.isEmpty())
        store.apply(Rollback(ID))
        assertEquals(origin, open().single().settingsOrigin)
        store.apply(Remove(ID))
        store.apply(Install(next))
        assertFalse(open().single().settingsOrigin.accepts(origin))
    }

    private fun pack(
        version: String = "1.2.0",
        source: String = "test.author",
        id: String = ID,
        exams: Boolean = true,
        course: Boolean = false,
        settings: Boolean = false,
        assignments: Boolean = false,
        week: Boolean = false,
        page: Boolean = false,
        examSummary: Boolean = false,
    ): ByteArray {
        val api = if (examSummary) 7 else if (week) 6 else if (assignments) 5 else if (settings) 4 else if (course) 2 else 1
        val fields = if (settings) ""","settings":{"version":1,"fields":[{"type":"text","id":"note","label":"备注","default":"test"}]}""" else ""
        val capabilities = buildList {
            if (exams) add("academic.exams")
            if (course) add("schedule.next")
            if (assignments) add("study.assignments")
            if (week) add("schedule.week")
            if (examSummary) add("academic.exams.summary")
        }
        val requires = capabilities.joinToString(",", "{", "}") { """"$it":">=1.0.0 <2.0.0"""" }
        val permissions = capabilities.joinToString(",", "[", "]") { """"$it.read"""" }
        val pages = if (page) ""","pages":[{"id":"week","title":"Week","cards":["one"]}]""" else ""
        val summary = if (examSummary) """,{"id":"summary","view":"views/summary.json"}""" else ""
        val manifest = """
            {"id":"$id","version":"$version","source":"$source","kind":"declarative","api":{"min":$api,"max":$api},
             "requires":$requires,"permissions":$permissions,"network":[],"cards":[{"id":"one","view":"views/one.json"$fields}$summary]$pages}
        """.trimIndent()
        val view = when {
            settings -> """{"type":"settingText","field":"note"}"""
            exams || course || assignments || week -> {
                val nodes = buildList {
                    if (exams) add("""{"type":"nextExam"}""")
                    if (course) add("""{"type":"nextCourse"}""")
                    if (assignments) add("""{"type":"nextAssignment"}""")
                    if (week) add("""{"type":"scheduleWeek"}""")
                }
                nodes.singleOrNull() ?: nodes.joinToString(",", """{"type":"list","children":[""", "]}")
            }
            else -> """{"type":"text","text":"test"}"""
        }
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            val files = buildList {
                add("manifest.json" to manifest)
                add("views/one.json" to view)
                if (examSummary) add("views/summary.json" to
                    """{"type":"examSummary","details":[["place","seat"],["type","count"]]}""")
            }
            for ((name, text) in files) {
                zip.putNextEntry(ZipEntry(name).apply { time = 0 })
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private companion object {
        const val A = "example/a"
        const val B = "example/b"
        const val ID = "test.exams"
        const val OTHER = "test.hello"
        const val READ = PluginCodec.EXAMS_READ
        const val COURSE = PluginCodec.COURSE_READ
        const val ASSIGNMENTS = PluginCodec.ASSIGNMENTS_READ
        const val WEEK = PluginCodec.WEEK_READ
        const val SUMMARY = PluginCodec.EXAM_SUMMARY_READ
    }
}
