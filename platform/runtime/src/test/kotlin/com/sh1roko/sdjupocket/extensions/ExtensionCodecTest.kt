package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.platform.runtime.SessionRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExtensionCodecTest {
    private val manifest = """
        {"format":1,"kind":"extension","id":"demo.study-page","name":"学习📖","version":"1.0.0",
        "provides":["demo.study.page@1"],"requires":["campus.study.read@1"],
        "dependencies":{"official.study":"0.2.1"},"permissions":["study.read"],"entry":"main.js"}
    """.trimIndent()

    private fun pack(
        json: String = manifest,
        script: ByteArray = "throw Error('must not run')".toByteArray(),
        path: String = "main.js",
        extra: Boolean = false,
    ) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { zip ->
            fun add(name: String, content: ByteArray) {
                zip.putNextEntry(ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = content.size.toLong()
                    crc = CRC32().apply { update(content) }.value
                })
                zip.write(content)
                zip.closeEntry()
            }
            add("manifest.json", json.toByteArray())
            add(path, script)
            if (extra) add("views/", byteArrayOf())
        }
    }.toByteArray()

    private fun reject(bytes: ByteArray) {
        assertThrows(IllegalArgumentException::class.java) { ExtensionCodec.decode(bytes) }
    }

    @Test fun learningPagesAreSeparateReadOnlyRoles() {
        val adapter = """{"format":6,"kind":"extension","id":"example.adapter","name":"学习","version":"1.0.0",
            "provides":["chaoxing.records.read@1"],"requires":[],"inputs":[],"dependencies":{},
            "samples":[{"capability":"chaoxing.records.read@1","preview":"预览"}],"settings":[],
            "permissions":["chaoxing.account.read"],"entry":"main.js","execution":"page@1","requests":[]}"""
        val reader = adapter.replace("chaoxing.account.read", "chaoxing.records.read")
            .replace("provides", "tmp").replace("requires", "provides").replace("tmp", "requires")
            .replace("inputs", "tmp").replace("samples", "inputs").replace("tmp", "samples")
            .replace("preview", "title")
        for ((json, permission) in listOf(adapter to "chaoxing.account.read", reader to "chaoxing.records.read")) {
            assertEquals(listOf(permission), ExtensionCodec.decode(pack(json)).permissions)
            reject(pack(json.replace("\"$permission\"", "\"local.storage\"")))
            reject(pack(json.replace("\"$permission\"", "\"$permission\",\"local.events\"")))
            reject(pack(json.replace("chaoxing.records.read@1", "other.records.read@1")))
            reject(pack(json.replace("\"dependencies\":{}", """"dependencies":{"demo.chaoxing":"1.0.0"}""")))
        }
    }

    private val toggle = """{"key":"compact","title":"紧凑","type":"toggle","default":"true"}"""
    private val choice = """{"key":"sort","title":"排序","type":"choice","options":["时间","名称"],"default":"名称"}"""
    private val range = """{"key":"items","title":"数量","type":"range","min":5,"max":505,"step":5,"default":"25"}"""
    private val text = """{"key":"note","title":"备注","type":"text","default":""}"""
    private val input = """{"capability":"campus.study.read@1","title":"学习来源"}"""
    private val sample = """{"capability":"demo.study.page@1","preview":"模拟作业"}"""

    private fun format2(settings: String = "", inputs: String = "", samples: String = "") =
        manifest.replaceFirst(
            """"format":1""",
            """"format":2,"settings":[$settings],"inputs":[$inputs],"samples":[$samples]""",
        )

    private val compute = """
        {"format":3,"kind":"extension","id":"demo.focus","name":"专注计划","version":"1.0.0",
        "entry":"main.js","execution":"compute@1","provides":[],"requires":[],"permissions":[],
        "dependencies":{},"inputs":[],"samples":[],"settings":[$range]}
    """.trimIndent()

    private val service = format2(toggle, input, sample)
        .replace("\"format\":2", "\"format\":4,\"execution\":\"service@1\"")
        .replace("\"study.read\"", "\"local.storage\",\"local.events\"")

    private val sessionRequest =
        """{"provider":"school.sdju","session":"sdju.jwgl.session@1","operation":"demo.enrolments.read"}"""
    private fun query(rows: String = sessionRequest) = service
        .replace("\"format\":4", """"format":5,"requests":[$rows]""")
        .replace("official.study", "school.sdju")
        .replace("\"local.storage\"", "\"school.query\",\"local.storage\"")

    @Test fun sourceModesAreExplicitPerInputAndNeverInferredForLegacyConsumers() {
        val single = input.replace("}", ""","mode":"single"}""")
        val second = single.replace("read@", "notes@").replace("single", "multiple")
        val local = service.replace(",\"local.events\"", "").replace(input, single)
        val both = local.replace(single, "$single,$second").replace(
            """["campus.study.read@1"]""", """["campus.study.read@1","campus.study.notes@1"]""",
        )
        val page = local.replace("\"format\":4", """"format":6,"requests":[]""")
            .replace("service@1", "page@1").replace("\"local.storage\"", "")
        assertEquals(mapOf("campus.study.read@1" to "single"), ExtensionCodec.decode(pack(page)).sourceModes)
        val modes = mapOf("campus.study.read@1" to "single", "campus.study.notes@1" to "multiple")
        assertEquals(modes, ExtensionCodec.decode(pack(both)).sourceModes)
        for (legacy in listOf(format2(inputs = input), service, query())) {
            assertTrue(ExtensionCodec.decode(pack(legacy)).sourceModes.isEmpty())
        }
        for (invalid in listOf(
            format2(inputs = single).replace("\"study.read\"", ""),
            service.replace(input, single),
            query().replace(input, single).replace(",\"local.events\"", ""),
            both.replace(single, input),
            local.replace("single", "fallback"),
            local.replace("\"single\"", "1"),
            local.replace(single, "$single,$single"),
            local.replace(sample, sample.replace("}", ""","mode":"single"}""")),
        )) reject(pack(invalid))
    }

    @Test fun schoolActionsNeedAnIndependentPageAndAQueryForTheSameSession() {
        val read = sessionRequest.replace("enrolments", "selection")
        val add = read.replace(".read", ".add").replace("}", ""","mode":"action"}""")
        val page = """
            {"format":6,"kind":"extension","id":"page.selection","name":"模拟选课","version":"1.0.0",
            "entry":"main.js","execution":"page@1","dependencies":{"school.sdju":"1.0.0"},
            "permissions":["school.query","school.action"],"requests":[$read,$add],
            "provides":[],"requires":[],"settings":[],"inputs":[],"samples":[]}
        """.trimIndent()
        val preview = SessionRequest("school.sdju", "sdju.jwgl.session@1", "demo.selection.read")
        val expected = listOf(preview, preview.copy(operation = "demo.selection.add", mode = "action"))
        assertEquals(expected, ExtensionCodec.decode(pack(page)).requests)
        val explicit = read.replace("}", ""","mode":"query"}""")
        assertEquals(expected, ExtensionCodec.decode(pack(page.replace(read, explicit))).requests)
        for (bad in listOf(
            page.replace(",\"school.action\"", ""),
            page.replace("\"school.query\",", ""),
            page.replace(",$add", ""),
            page.replace("$read,", "").replace("\"school.query\",", ""),
            page.replace(add, add.replace("session@1", "session@2")),
            page.replace(".add", ".read"),
            page.replace("\"action\"", "\"submit\""),
            page.replace("\"action\"", "1"),
            page.replace("\"school.action\"", "\"school.action\",\"local.storage\""),
            page.replace("\"school.action\"", "\"school.action\",\"local.events\""),
            page.replace("\"format\":6", "\"format\":5").replace("page@1", "service@1"),
            page.replace("\"provides\":[]", """"provides":["demo.study.page@1"]""")
                .replace("\"samples\":[]", """"samples":[$sample]"""),
            page.replace("\"requires\":[]", """"requires":["campus.study.read@1"]""")
                .replace("\"inputs\":[]", """"inputs":[$input]"""),
        )) reject(pack(bad))
    }

    @Test fun nativePageIsExplicitAndRetainsTheGrantRulesForServices() {
        fun asPage(value: String) = value.replace("\"format\":5", "\"format\":6").replace("service@1", "page@1")
        val linked = asPage(query())
        val local = asPage(query("")).replace("\"school.query\",", "")
        val parsed = ExtensionCodec.decode(pack(local))
        assertEquals("page@1", parsed.execution)
        assertTrue(parsed.requests.isEmpty())
        assertEquals(ExtensionCodec.decode(pack(service)).inputs, parsed.inputs)
        assertEquals(ExtensionCodec.decode(pack(query())).requests, ExtensionCodec.decode(pack(linked)).requests)
        for (bad in listOf(
            local.replace("page@1", "service@1"), local.replace("page@1", "page@2"),
            local.replace("\"requests\":[],", ""), local.replace("\"requests\":[]", "\"requests\":{}"),
            local.replace(input, ""), local.replace(sample, ""),
            local.replace("local.events", "school.query"), linked.replace("\"school.query\",", ""),
            linked.replace("local.storage", "network.request"), linked.replace(".read\"", ".Read\""),
            asPage(query("$sessionRequest,$sessionRequest")),
            query().replace("service@1", "page@1"), service.replace("service@1", "page@1"),
        )) reject(pack(bad))
    }

    @Test fun scopedRequestsMustUseTheDeclaredAdapterAndRemainSeparateFromServices() {
        assertTrue(ExtensionCodec.decode(pack(service)).requests.isEmpty())
        val request = SessionRequest("school.sdju", "sdju.jwgl.session@1", "demo.enrolments.read")
        assertEquals(listOf(request), ExtensionCodec.decode(pack(query())).requests)
        val eight = (1..8).joinToString { sessionRequest.replace(".read", ".read$it") }
        assertEquals(8, ExtensionCodec.decode(pack(query(eight))).requests.size)
        for (invalid in listOf(
            query(""), query("0"), query("$eight,$sessionRequest"), query("$sessionRequest,$sessionRequest"),
            query(sessionRequest.replace("school.sdju", "another.adapter")),
            query(sessionRequest.replace("session@1", "session@01")),
            query(sessionRequest.replace("sdju.jwgl.session@1", "campus.study.read@1")),
            query(sessionRequest.replace("sdju.jwgl.session@1", "demo.study.page@1")),
            query(sessionRequest.replace(".read", ".Read")),
            query(sessionRequest.replace("}", ""","url":"https://example.invalid"}""")),
            query(sessionRequest.replace("\"provider\":", "\"extra\":")),
            query().replace("school.query", "school.submit"),
            query().replace("local.events", "network.request"),
            query().replace("service@1", "compute@1"),
            query().replace("\"format\":5", "\"format\":4"),
            service.replace("local.storage", "school.query"),
        )) reject(pack(invalid))
        val alternative = sessionRequest.replace("school.sdju", "another.adapter").replace(".read", ".other")
        reject(pack(query("$sessionRequest,$alternative").replace(
            """"dependencies":{""", """"dependencies":{"another.adapter":"1.0.0",""",
        )))
    }

    @Test fun asyncServiceDeclaresBothSidesButCannotUseOtherPermissions() {
        val spec = ExtensionCodec.decode(pack(service))
        assertEquals("service@1", spec.execution)
        assertEquals(listOf("local.storage", "local.events"), spec.permissions)
        assertEquals(spec.provides.toSet(), spec.samples.keys)
        assertEquals(spec.requires.toSet(), spec.inputs.keys)
        assertEquals(mapOf("official.study" to "0.2.1"), spec.dependencies)
        for (permissions in listOf("", "\"local.storage\"", "\"local.events\"")) {
            ExtensionCodec.decode(pack(service.replace("\"local.storage\",\"local.events\"", permissions)))
        }
        for (invalid in listOf(
            service.replace("service@1", "compute@1"), service.replace("service@1", "service@2"),
            service.replace("\"execution\":\"service@1\",", ""),
            service.replace("\"format\":4", "\"format\":3"),
            service.replace("local.storage", "network.fetch"),
            service.replace("local.events", "local.storage"),
            service.replace(input, ""), service.replace(sample, ""),
            service.replace(input, "$input,$input"), service.replace(sample, "$sample,$sample"),
            service.replace("\"format\":4", "\"format\":5"),
        )) reject(pack(invalid))
        reject(pack(service, script = "x\u0000y".toByteArray()))
    }

    @Test fun onlyExplicitFormatThreeDeclaresComputationWithoutEvaluatingSource() {
        // pack() deliberately supplies a script that throws if executed.
        val spec = ExtensionCodec.decode(pack(compute))
        assertEquals("compute@1", spec.execution)
        assertEquals("25", spec.settings.single().default)
        assertEquals(null, ExtensionCodec.decode(pack()).execution)
        assertEquals(null, ExtensionCodec.decode(pack(format2())).execution)
        for (base in listOf(manifest, format2())) {
            reject(pack(base.replaceFirst("{", """{"execution":"compute@1",""")))
        }
        for (field in listOf("execution", "inputs", "samples")) {
            val value = if (field == "execution") "\"compute@1\"" else "[]"
            reject(pack(compute.replace("\"$field\":$value,", "")))
        }
        for (invalid in listOf("null", "true", "1", "{}", "\"compute@2\"", "\"compute@1 \"")) {
            reject(pack(compute.replace("\"compute@1\"", invalid)))
        }
        reject(pack(compute.replace("25", "27")))
        reject(pack(compute.replaceFirst("3", "4")))
    }

    @Test fun rawNulIsRejectedOnlyInExecutableSource() {
        val raw = "const value = '\u0000'".toByteArray()
        reject(pack(compute, script = raw))
        for (base in listOf(manifest, format2())) {
            assertEquals(null, ExtensionCodec.decode(pack(base, script = raw)).execution)
        }
        val escaped = "const value = '\\u0000'".toByteArray()
        assertEquals("compute@1", ExtensionCodec.decode(pack(compute, script = escaped)).execution)
    }

    @Test fun computeRejectsPermissionsDependenciesAndServiceRoles() {
        for (invalid in listOf(
            compute.replace("\"permissions\":[]", """"permissions":["study.read"]"""),
            compute.replace("\"dependencies\":{}", """"dependencies":{"demo.source":"1.0.0"}"""),
            compute.replace("\"requires\":[]", """"requires":["campus.study.read@1"]"""),
            compute.replace("\"provides\":[]", """"provides":["demo.study.page@1"]"""),
            compute.replace("\"inputs\":[]", """"inputs":[$input]"""),
            compute.replace("\"samples\":[]", """"samples":[$sample]"""),
            compute.replace("\"requires\":[]", "\"requires\":false"),
        )) reject(pack(invalid))
    }

    @Test fun preservesFormatOneAndRequiresAllThreeNewFieldsInFormatTwo() {
        assertEquals(ExtensionCodec.decode(pack()), ExtensionCodec.decode(pack(format2())))
        reject(pack(manifest.replaceFirst("1", "2")))
        reject(pack(format2().replaceFirst("2", "1")))
        reject(pack(format2().replaceFirst("2", "3")))
        for (field in listOf("settings", "inputs", "samples")) {
            reject(pack(format2().replace("\"$field\":[],", "")))
            reject(pack(format2().replace("\"$field\":[]", "\"$field\":[1]")))
        }
    }

    @Test fun settingRulesApplyToSavedValuesAsWellAsTheManifest() {
        val spec = ExtensionCodec.decode(pack(format2("$toggle,$choice,$range,$text", input, sample)))
        assertEquals(mapOf("campus.study.read@1" to "学习来源"), spec.inputs)
        assertEquals(mapOf("demo.study.page@1" to "模拟作业"), spec.samples)
        assertEquals(listOf("compact", "sort", "items", "note"), spec.settings.map { it.key })
        assertTrue(spec.settings.all { it.accepts(it.default) })
        val (compact, sort, items, note) = spec.settings
        assertTrue(compact.accepts("false"))
        assertFalse(compact.accepts("True"))
        assertTrue(sort.accepts("时间"))
        assertFalse(sort.accepts("0"))
        assertTrue(items.accepts("5") && items.accepts("505"))
        for (invalid in listOf("0", "510", "7", "05", "+5", "５", " 5", "5.0")) {
            assertFalse(items.accepts(invalid))
        }
        assertTrue(note.accepts("📖".repeat(40)))
        assertFalse(note.accepts("📖".repeat(41)))
        assertFalse(note.accepts("abc\u202edef"))
    }

    @Test fun rejectsInvalidSettingsAndOutOfRangeDefaults() {
        for (invalid in listOf(
            "$toggle,$toggle", text.replace("note", "Bad"), text.replace("note", "a".repeat(33)),
            text.replace("备注", " 备注"), text.replace("text", "url"),
            toggle.replace("\"true\"", "1"), toggle.replace("true", "yes"),
            toggle.replace("}", ""","options":[]}"""),
            choice.replace("时间", "名称"), choice.replace("时间", ""), choice.replace("\"时间\"", "2"),
            choice.replaceFirst("\"时间\",", ""), choice.replaceFirst("名称", "课程"),
            range.replace("505", "507"), range.replace("505", "510"), range.replace("505", "5"),
            range.replace("505", "10005"), range.replace("505", "\"505\""),
            range.replace("step\":5", "step\":0"), range.replace("25", "025"), range.replace("25", "26"),
        )) reject(pack(format2(invalid)))
        val sixteen = (1..16).joinToString { text.replace("note", "note_$it") }
        assertEquals(16, ExtensionCodec.decode(pack(format2(sixteen))).settings.size)
        reject(pack(format2("$sixteen,$text")))
    }

    @Test fun inputsAndSamplesMustReferenceTheCorrectVersionAndSideOfTheContract() {
        reject(pack(format2(inputs = "$input,$input")))
        reject(pack(format2(samples = "$sample,$sample")))
        reject(pack(format2(inputs = input.replace("@1", "@2"))))
        reject(pack(format2(inputs = input.replace("campus.study.read", "demo.study.page"))))
        reject(pack(format2(samples = sample.replace("demo.study.page", "campus.study.read"))))
        reject(pack(format2(samples = sample.replace("模拟作业", "例".repeat(121)))))
        reject(pack(format2(inputs = input.replace("学习来源", "例".repeat(49)))))
        reject(pack(format2(inputs = input.replace("}", ""","extra":1}"""))))
        val nine = (1..9).joinToString { input.replace("read@", "read$it@") }
        val contracts = (1..9).joinToString { "\"campus.study.read$it@1\"" }
        reject(pack(format2(inputs = nine).replace("[\"campus.study.read@1\"]", "[$contracts]")))
    }

    @Test fun readsDeclarationsOnlyAndKeepsLegacyPackagesScriptFree() {
        val bytes = pack()
        val spec = ExtensionCodec.decode(bytes)
        assertEquals("demo.study-page", spec.id)
        assertEquals("学习📖", spec.name)
        assertEquals("1.0.0", spec.version)
        assertEquals(listOf("demo.study.page@1"), spec.provides)
        assertEquals(listOf("campus.study.read@1"), spec.requires)
        assertEquals(mapOf("official.study" to "0.2.1"), spec.dependencies)
        assertEquals(listOf("study.read"), spec.permissions)
        assertThrows(IllegalArgumentException::class.java) { PluginArchive(bytes).files() }
    }

    @Test fun rejectsUnknownDuplicateMissingAndMistypedFields() {
        reject(pack(manifest.replaceFirst("{", """{"unknown":1,""")))
        reject(pack(manifest.replaceFirst("{", """{"fo\u0072mat":1,""")))
        reject(pack(manifest.replace("""{"official.study":""", """{"official.study":"1.0.0","official.study":""")))
        reject(pack(manifest.replace("\"version\":\"1.0.0\",", "")))
        reject(pack(manifest.replace("\"format\":1", "\"format\":\"1\"")))
        reject(pack(manifest.replace("[\"study.read\"]", "[1]")))
    }

    @Test fun validatesSymbolsVersionsAndDependencyBoundaries() {
        for (id in listOf("host.fake", "official.fake", "demo", "Demo.test", "test..demo", "a." + "x".repeat(79))) {
            reject(pack(manifest.replace("demo.study-page", id)))
        }
        for (capability in listOf("a.b", "a.b@0", "a.b@01", "a.b@1@2", "x.y@10000", "demo.study.page@1")) {
            reject(pack(manifest.replace("campus.study.read@1", capability)))
        }
        reject(pack(manifest.replace("official.study", "demo.study-page")))
        reject(pack(manifest.replace("0.2.1", "0.02.1")))
        reject(pack(manifest.replace("1.0.0", "10000.0.0")))
        reject(pack(manifest.replace("[\"study.read\"]", """["study.read","study.read"]""")))
        reject(pack(manifest.replace("\"study.read\"", (1..33).joinToString { "\"study.r$it\"" })))
        reject(pack(manifest.replace("\"official.study\":\"0.2.1\"", (1..17).joinToString { "\"d.p$it\":\"0.0.0\"" })))
    }

    @Test fun validatesUtf16NamesIncludingEscapedSurrogatesAndSupplementaryCharacters() {
        for (bad in listOf(" 前", "后 ", "a\\nb", "a\\u202eb", "\\ud800", "\\udc00", "📖".repeat(25))) {
            reject(pack(manifest.replace("学习📖", bad)))
        }
        val max = "📖".repeat(24)
        assertEquals(max, ExtensionCodec.decode(pack(manifest.replace("学习📖", max))).name)
    }

    @Test fun acceptsOnlyTheExactTwoFilesWithinSizeAndEncodingLimits() {
        reject(pack(path = "views/foo.json"))
        reject(pack(path = "../main.js"))
        reject(pack(extra = true))
        reject(pack("\uFEFF$manifest"))
        reject(pack(" ".repeat(64 * 1024) + manifest))
        reject(pack(script = byteArrayOf(0xFF.toByte())))
        reject(pack(script = "\uFEFFx".toByteArray()))
        reject(pack(script = " \n\t".toByteArray()))
        reject(pack(script = ByteArray(128 * 1024 + 1) { 'x'.code.toByte() }))
    }
}
