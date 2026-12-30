package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.ComputeResult.Failure
import com.sh1roko.sdjupocket.dev.ComputeResult.Text
import com.sh1roko.sdjupocket.extensions.PluginArchive
import com.sh1roko.sdjupocket.extensions.PluginJson
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private typealias TrialBridge = suspend (ByteArray) -> ByteArray
private suspend fun TrialBridge.send(request: String) = invoke(request.encodeToByteArray()).decodeToString()

/** Only the isolated interpreter is simulated. The shelf loads the packaged manifests and
 * routes every bridge request through the same snapshot, grants and storage used on device. */
class SourceTrialTest {
    @get:Rule val dir = TemporaryFolder()
    private val source = "schedule.source@1"
    private val merged = "schedule.workspace@1"
    private lateinit var shelf: ExtensionShelf
    private lateinit var local: Entry
    private lateinit var school: Entry
    private lateinit var service: Entry
    private lateinit var page: Entry
    private val unexpected = ServiceInterpreter { _, _, _ -> throw AssertionError("Unexpected execution") }

    private fun example(id: String) = File(System.getProperty("shell.examples"), "examples/$id.sdplugin")
    private fun read(id: String) = example(id).inputStream().use(Preview::read)
    private fun install(id: String) = shelf.install(read(id)).byId.getValue(id)

    @Before fun installExamples() {
        val adapter = read(DEMO_ADAPTER)
        shelf = ExtensionShelf(dir.root, adapterDigest = adapter.entry.digest)
        shelf.install(adapter)
        local = install("schedule.local")
        school = install("schedule.sdju")
        service = install("schedule.service")
        page = install("page.schedule")
    }

    private fun authorizeSchool() {
        val session = shelf.useAccount("a").school.sessionId
        shelf.allowQuery(school, scheduleRead, true, session)
    }

    private fun request(provider: Entry) = if (provider == service) {
        SourceTrial(page, merged, service, shelf.load().revision)
    } else SourceTrial(service, source, provider, shelf.load().revision)

    private fun call(key: String, token: String? = null): String {
        val field = if (token == null) "" else ""","source":"$token""""
        return """{"op":"call","capability":"$key","payload":"week-1"$field}"""
    }

    private fun ok(value: String) = """{"ok":true,"value":${quoteJson(value)}}"""

    private suspend fun TrialBridge.checkSources(key: String, vararg providers: Entry) {
        val actual = send("""{"op":"sources","capability":"$key"}""")
        val expected = providers.joinToString(prefix = "[", postfix = "]") { quoteJson(it.digest) }
        assertEquals(ok(expected), actual)
    }

    private suspend fun reject(operation: suspend () -> Unit) {
        try {
            operation()
            fail("Expected rejection")
        } catch (_: IllegalArgumentException) {
            // The host rejects the operation before persisting a grant.
        }
    }

    private suspend fun preview(provider: Entry, summary: String = "已试读"): TrialReceipt {
        val trial = request(provider)
        return ServiceRuntime(shelf) { input, depth, bridge ->
            val args = PluginJson(input.preferences.decodeToString()).parse()
            assertEquals(trial.capability, args.string("capability"))
            if (depth == 0) {
                assertEquals("trial", args.string("kind"))
                bridge.checkSources(trial.capability, provider)
                assertEquals(ok("result"), bridge.send(call(trial.capability, provider.digest)))
                Text(summary)
            } else {
                assertEquals(1, depth)
                assertEquals("call", args.string("kind"))
                assertEquals("week-1", args.string("payload"))
                Text("result")
            }
        }.trial(trial)
    }

    private suspend fun bind(provider: Entry, append: Boolean = false) = shelf.acceptTrial(preview(provider), append)

    @Test fun revisionFollowsProviderSettingsAndOrderWithoutChangingTheProfile() = runBlocking {
        bind(local)
        bind(service)
        fun key(s: ExtensionShelf = shelf): String = s.sourceRevision(s.snapshot(page), service, source)
        val first = key()
        assertTrue(first.matches(Regex("[0-9a-f]{64}")))
        assertEquals(first, key(ExtensionShelf(dir.root)))
        shelf.setValue(local, "room", "A101")
        assertNotEquals(first, key())
        assertNull(shelf.snapshot(page).account)
        authorizeSchool()
        assertEquals("a", shelf.snapshot(page).account)
        bind(school, append = true)
        assertEquals("a", shelf.snapshot(page).account)
        val pair = key()
        val given = shelf.load()
        shelf.reviseSources(service, source, listOf(school.ref(), local.ref()), given.revision)
        assertNotEquals(pair, key())
        shelf.reviseSources(service, source, listOf(local.ref()), shelf.load().revision)
        assertEquals("a", shelf.snapshot(page).account)
        shelf.useAccount("b")
        assertEquals("b", shelf.snapshot(page).account)
        shelf.useAccount(null)
        assertNull(shelf.snapshot(page).account)
    }

    @Test fun editConsentIsExplicitAndCannotBeGrantedByAReorder() = runBlocking {
        bind(local)
        val readOnly = bind(service)
        val edit = service.ref().copy(actions = true)
        reject { shelf.reviseSources(page, merged, listOf(edit), readOnly.revision) }
        val after = shelf.allowActions(page, merged, service, true, readOnly.revision)
        assertEquals(edit, ExtensionShelf(dir.root).load().config(page).sources[merged])
        reject { shelf.allowActions(service, source, local, true, after.revision) }
        val revoked = shelf.allowActions(page, merged, service, false, after.revision)
        assertEquals(service.ref(), revoked.config(page).sources[merged])
        reject { shelf.allowActions(page, merged, service, true, readOnly.revision) }
        assertEquals(service, revoked.serviceProvider(page, merged))
    }

    @Test fun discoveryAndSuccessfulTrialNeverReplaceConfirmation() = runBlocking {
        val initial = shelf.load()
        assertNotNull(initial.sample(service, source, local))
        assertTrue(initial.resolution.getValue(page.spec.id).ready)
        val blocked = ServiceRuntime(shelf, unexpected)
        reject { blocked.trial(request(service)) }
        reject { shelf.select(service, source, local) }
        reject { shelf.reviseSources(service, source, listOf(local.ref()), initial.revision) }
        val receipt = preview(local)
        assertEquals("已试读", receipt.summary)
        assertEquals(initial.revision, shelf.load().revision)
        assertEquals(Failure.SOURCE, blocked.run(service))
        val accepted = shelf.acceptTrial(receipt, append = false)
        assertEquals(listOf(local), accepted.serviceProviders(service, source))
        assertEquals(SourceGap(page, merged), accepted.sourceGap(page))
        reject { shelf.acceptTrial(receipt, append = false) }
        val single = preview(service)
        reject { shelf.acceptTrial(single, append = true) }
        assertNull(shelf.acceptTrial(single, append = false).sourceGap(page))
        val revoked = shelf.reviseSources(service, source, emptyList(), shelf.load().revision)
        assertEquals(SourceGap(service, source), revoked.sourceGap(page))
        assertEquals(Failure.SOURCE, blocked.run(page))
        assertNull(bind(local).sourceGap(page))
    }

    @Test fun aSummaryRequiresASuccessfulCandidateCallAndSafeDisplayText() = runBlocking {
        val trial = request(local)
        val noCall = ServiceRuntime(shelf) { _, _, bridge ->
            bridge.checkSources(source, local)
            Text("伪造结果")
        }
        reject { noCall.trial(trial) }
        val failed = ServiceRuntime(shelf) { _, depth, bridge ->
            if (depth == 0) {
                assertTrue(bridge.send(call(source)).contains("service_failed"))
                Text("伪造结果")
            } else Failure.SCRIPT
        }
        reject { failed.trial(trial) }
        for (summary in listOf("", " 结果", "多\n行", "隐藏\u202e名称", "课".repeat(121))) {
            reject { preview(local, summary) }
        }
        assertTrue(shelf.load().config(service).bindings.isEmpty())
    }

    @Test fun evenAnAuthorizedStorageOwnerCannotReadOrMutateDataInANestedTrial() = runBlocking {
        // Give this test provider a real storage permission, otherwise the ordinary
        // permission check would also deny the write and conceal a broken trial guard.
        val archive = PluginArchive(example(local.spec.id).readBytes()).files(extension = true)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, contents) in archive) {
                val data = if (name != "manifest.json") contents else contents
                    .replace("schedule.local", "test.writable")
                    .replace(Regex(""""permissions"\s*:\s*\[\s*]"""), """"permissions":["local.storage"]""")
                zip.putNextEntry(ZipEntry(name))
                zip.write(data.encodeToByteArray())
                zip.closeEntry()
            }
        }
        val provider = shelf.install(Preview.parse(bytes.toByteArray())).byId.getValue("test.writable")
        assertEquals(listOf("local.storage"), provider.spec.permissions)
        bind(provider)
        val store = ServiceStore(dir.root)
        store.begin().apply {
            set(provider.digest, "course", "private")
            commit()
        }
        for (operation in listOf(
            """{"op":"set","key":"course","value":"changed"}""",
            """{"op":"get","key":"course"}""",
            """{"op":"remove","key":"course"}""",
        )) {
            val depths = mutableListOf<Int>()
            val runtime = ServiceRuntime(shelf) { _, depth, bridge ->
                depths += depth
                when (depth) {
                    0 -> assertTrue(bridge.send(call(merged, service.digest)).contains("service_failed"))
                    1 -> assertTrue(bridge.send(call(source, provider.digest)).contains("service_failed"))
                    2 -> assertTrue(bridge.send(operation).contains("rejected"))
                }
                Text("ignored")
            }
            reject { runtime.trial(request(service)) }
            assertEquals(listOf(0, 1, 2), depths)
            assertEquals("private", store.begin().get(provider.digest, "course"))
            assertTrue(shelf.load().config(page).bindings.isEmpty())
        }
    }

    @Test fun oldSingleSourceFilesRemainReadableButCannotAuthorizeNewModes() {
        val planner = install("demo.planner")
        val library = install("demo.library")
        val files = ConfigFiles(dir.root)
        fun write(owner: Entry, version: Int, vararg refs: SourceRef) {
            DataOutputStream(File(dir.root, "${owner.digest}.config").outputStream()).use { data ->
                data.writeInt(version)
                data.writeByte(0)
                data.writeByte(1)
                data.writeUTF(owner.spec.inputs.keys.single())
                if (version == 2) data.writeByte(refs.size)
                for (ref in refs) {
                    data.writeUTF(ref.id)
                    data.writeUTF(ref.digest)
                }
            }
        }
        write(planner, 1, library.ref())
        assertEquals(library, shelf.load().serviceProvider(planner, planner.spec.inputs.keys.single()))
        write(service, 1, local.ref())
        assertTrue(files.read(service).damaged)
        write(page, 2, service.ref(), local.ref())
        assertTrue(files.read(page).damaged)
        for (invalid in listOf(
            emptyList(),
            listOf(local.ref(), school.ref().copy(id = local.spec.id)),
            listOf(local.ref(), school.ref().copy(digest = local.digest)),
            listOf(local.ref(), school.ref(), planner.ref(), library.ref()),
        )) {
            write(service, 2, *invalid.toTypedArray())
            assertTrue(files.read(service).damaged)
        }
        write(service, 2, local.ref(), school.ref())
        assertEquals(listOf(local.ref(), school.ref()), files.read(service).bindings[source])
    }

    @Test fun changesBeforeDuringAndAfterTheReadInvalidateTheTrial() = runBlocking {
        val obsolete = request(local)
        shelf.setValue(local, "room", "A101")
        reject { ServiceRuntime(shelf, unexpected).trial(obsolete) }
        val changed = ServiceRuntime(shelf) { input, depth, bridge ->
            if (depth == 0) {
                assertEquals(ok("A101"), bridge.send(call(source)))
                shelf.setValue(local, "room", "B202")
                Text("A101")
            } else Text(PluginJson(input.preferences.decodeToString()).parse().obj("settings").string("room"))
        }
        reject { changed.trial(request(local)) }
        val stale = preview(local)
        shelf.setValue(service, "merge", "false")
        reject { shelf.acceptTrial(stale, append = false) }
        assertTrue(shelf.load().config(service).bindings.isEmpty())
    }

    @Test fun schoolTrialUsesOnlyTheCandidateAndCannotOutliveItsQueryGrant() = runBlocking {
        bind(local)
        reject { ServiceRuntime(shelf, unexpected).trial(request(school)) }
        authorizeSchool()
        val query = """{"op":"query","session":"sdju.jwgl.session@1","operation":"demo.schedule.read","params":"{\"week\":\"1\"}"}"""
        val trial = ServiceRuntime(shelf) { _, depth, bridge ->
            if (depth == 0) {
                bridge.checkSources(source, school)
                assertEquals(ok("模拟课程"), bridge.send(call(source)))
                Text("预览成功")
            } else {
                assertTrue(bridge.send(query).contains("高等数学"))
                Text("模拟课程")
            }
        }.trial(request(school))
        assertEquals(listOf(local), shelf.load().serviceProviders(service, source))
        shelf.allowQuery(school, scheduleRead, false, shelf.load().school.sessionId)
        reject { shelf.acceptTrial(trial, append = false) }
        assertEquals(listOf(local), shelf.load().serviceProviders(service, source))
    }

    @Test fun grantsKeepTheirOrderAndRemovedTokensCannotReachOtherProviders() = runBlocking {
        authorizeSchool()
        bind(local)
        val pair = bind(school, append = true)
        assertEquals(listOf(local, school), pair.serviceProviders(service, source))
        reject { bind(local, append = true) }
        reject { shelf.reviseSources(service, source, listOf(school.ref(), school.ref()), pair.revision) }
        shelf.reviseSources(service, source, listOf(school.ref(), local.ref()), pair.revision)
        reject { shelf.reviseSources(service, source, emptyList(), pair.revision) }
        val restored = ExtensionShelf(dir.root, adapterDigest = read(DEMO_ADAPTER).entry.digest).load()
        assertEquals(listOf(school, local), restored.serviceProviders(service, source))
        val runtime = ServiceRuntime(shelf) { input, depth, bridge ->
            if (depth == 0) {
                bridge.checkSources(source, school, local)
                assertEquals(ok("school"), bridge.send(call(source)))
                assertEquals(ok("local"), bridge.send(call(source, local.digest)))
                Text("merged")
            } else {
                val settings = PluginJson(input.preferences.decodeToString()).parse().obj("settings")
                Text(if ("room" in settings) "local" else "school")
            }
        }
        assertEquals(Text("merged"), runtime.run(service))
        shelf.reviseSources(service, source, listOf(local.ref()), restored.revision)
        val denied = ServiceRuntime(shelf) { _, depth, bridge ->
            assertEquals(0, depth)
            assertTrue(bridge.send(call(source, school.digest)).contains("rejected"))
            Text("ignored")
        }
        assertEquals(Failure.SERVICE, denied.run(service))
        reject { denied.trial(request(local)) }
        assertEquals(listOf(local), shelf.load().serviceProviders(service, source))
    }

    @Test fun missingSiblingInputDoesNotBlockAnIndependentTrial() = runBlocking {
        val archive = PluginArchive(example(service.spec.id).readBytes()).files(extension = true)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, contents) in archive) {
                val data = if (name != "manifest.json") contents else contents
                    .replace("schedule.service", "test.dual")
                    .replace(""""requires": [""", """"requires": ["test.other@1",""")
                    .replace(""""inputs": [""", """"inputs": [{"capability":"test.other@1","title":"另一项","mode":"single"},""")
                zip.putNextEntry(ZipEntry(name))
                zip.write(data.encodeToByteArray())
                zip.closeEntry()
            }
        }
        service = shelf.install(Preview.parse(bytes.toByteArray())).byId.getValue("test.dual")
        val installed = bind(local)
        assertEquals(local, installed.serviceProvider(service, source))
        assertEquals(SourceGap(service, "test.other@1"), installed.sourceGap(service))
        assertEquals(Failure.SOURCE, ServiceRuntime(shelf, unexpected).run(service))
    }

    @Test fun reinstallDoesNotReviveGrantsMissedDuringUninstall() = runBlocking {
        bind(local)
        val file = File(dir.root, service.fileName)
        val original = file.readBytes()
        file.writeText("temporarily unreadable")
        shelf.remove(local.fileName)
        file.writeBytes(original)
        install(local.spec.id)
        assertTrue(shelf.load().config(service).bindings.isEmpty())
    }

    @Test fun consumerRestoredOnlyAfterReinstallKeepsPreferencesButLosesOldAuthorization() = runBlocking {
        shelf.setValue(service, "merge", "false")
        bind(local)
        val file = File(dir.root, service.fileName)
        val original = file.readBytes()
        file.writeText("temporarily unreadable")
        shelf.remove(local.fileName)
        install(local.spec.id)
        file.writeBytes(original)
        val recovered = ExtensionShelf(dir.root).load().config(service)
        assertFalse(recovered.damaged)
        assertEquals("false", recovered.overrides["merge"])
        assertTrue(recovered.bindings.isEmpty())
    }

    @Test fun revokingOneGroupCannotMakeOtherGrantsInADamagedSnapshotValid() {
        val files = ConfigFiles(dir.root)
        files.write(page, PluginConfig(bindings = mapOf(
            merged to listOf(service.ref()),
            source to listOf(local.ref()), // Not declared by the page.
        )))
        assertTrue(files.read(page).damaged)
        shelf.remove(local.fileName)
        assertTrue(files.read(page).damaged)
        assertNull(shelf.load().serviceProvider(page, merged))
    }

    @Test fun lossOfASecondarySourceBlocksTheWholeChainUntilExplicitRepair() = runBlocking {
        authorizeSchool()
        bind(school)
        bind(local, append = true)
        val ready = bind(service)
        assertNull(ready.sourceGap(page))
        assertEquals(setOf(page, service), ready.affectedBy(local).toSet())
        val off = shelf.toggle(local)
        assertEquals(listOf(school.ref(), local.ref()), off.config(service).bindings[source])
        assertEquals(SourceGap(service, source), off.sourceGap(page))
        assertNull(off.serviceProvider(service, source))
        assertEquals(Failure.SOURCE, ServiceRuntime(shelf, unexpected).run(page))
        val restored = shelf.toggle(off.byId.getValue(local.spec.id))
        assertNull(restored.sourceGap(page))
        shelf.remove(local.fileName, local, restored.revision)
        install(local.spec.id)
        assertTrue(shelf.load().config(service).bindings.isEmpty())
        assertEquals(SourceGap(service, source), shelf.load().sourceGap(page))
        assertNull(bind(school).sourceGap(page))
    }
}
