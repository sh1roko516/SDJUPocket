package com.sh1roko.sdjupocket.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
