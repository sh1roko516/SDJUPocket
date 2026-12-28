package com.sh1roko.sdjupocket.extensions

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class Api1StabilityTest {
    @Test fun sdk010ExamplesKeepTheirIdentityPermissionsAndCardContents() {
        val packages = JSONObject(resource("packages.json").decodeToString())
        val expectedCards = mapOf(
            "hello-world" to PluginCard("community.hello/welcome", "Hello World", PluginNode.Group(listOf(
                PluginNode.Title("Hello World"),
                PluginNode.Text("你好，口袋电机！"),
                PluginNode.Progress("已就绪", 100),
            ))),
            "exam-countdown" to PluginCard("community.examcountdown/next", "下一场考试", PluginNode.Group(listOf(
                PluginNode.Title("考试倒计时"),
                PluginNode.NextExam,
                PluginNode.Button("查看考试安排"),
            ))),
            "gpa-summary" to PluginCard("community.gpa/sample", "GPA 摘要（合成样例）", PluginNode.Items(listOf(
                PluginNode.Title("GPA 3.70"),
                PluginNode.Text("计入 2 门 · 5 学分"),
                PluginNode.Status("合成样例 · 未读取个人成绩"),
            ))),
        )
        assertEquals(expectedCards.keys, packages.keys().asSequence().toSet())
        for ((name, card) in expectedCards) {
            val sample = packages.getJSONObject(name)
            val expected = sample.getJSONObject("inspect")
            val bytes = sdk010Archive(name, sample)
            assertEquals(name, expected.getInt("bytes"), bytes.size)
            val parsed = PluginCodec.parse(PluginCodec.read(bytes.inputStream()))
            assertEquals(name, expected.getString("sha256"), parsed.sha256)
            assertEquals(name, expected.getString("id"), parsed.id)
            assertEquals(name, expected.getString("version"), parsed.version)
            assertEquals(name, expected.getString("source"), parsed.source)
            assertEquals(name, expected.getJSONObject("api").getInt("min"), parsed.apiMin)
            assertEquals(name, expected.getJSONObject("api").getInt("max"), parsed.apiMax)
            val permissions = expected.getJSONArray("permissions")
            assertEquals(name, (0 until permissions.length()).map { permissions.getString(it) }.toSet(), parsed.permissions)
            assertEquals(name, listOf(card), parsed.cards)
        }
    }

    @Test fun versionWindowsAndPermissionPairingAgreeWithTheSdk() {
        val cases = JSONObject(resource("schema.json").decodeToString())
            .getJSONObject("x-compatibility").getJSONObject("examRanges")
        val name = "examples/exam-countdown"
        val manifest = resource("$name/manifest.json").decodeToString()
        fun accepts(change: (JSONObject) -> Unit): Boolean {
            val next = JSONObject(manifest).apply(change)
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(next.toString().toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("views/next.json"))
                zip.write(resource("$name/views/next.json"))
                zip.closeEntry()
            }
            return try {
                PluginCodec.parse(out.toByteArray())
                true
            } catch (_: IllegalArgumentException) {
                false
            }
        }
        for (range in cases.keys()) {
            assertEquals(range, cases.getString(range) == "ok", accepts {
                it.getJSONObject("requires").put("academic.exams", range)
            })
        }
        assertEquals(true, accepts { it.getJSONObject("api").put("max", 2) })
        assertEquals(true, accepts { it.getJSONObject("api").put("min", 2).put("max", 2) })
        assertEquals(true, accepts { it.getJSONObject("api").put("min", 3).put("max", 3) })
        assertEquals(false, accepts { it.getJSONObject("api").put("min", PluginCodec.API + 1).put("max", PluginCodec.API + 1) })
        assertEquals(false, accepts { it.put("permissions", org.json.JSONArray()) })
        assertEquals(false, accepts { it.put("requires", JSONObject()) })
        assertEquals(false, accepts { it.put("permissions", org.json.JSONArray()).put("requires", JSONObject()) })
    }

    private fun resource(path: String) =
        requireNotNull(javaClass.getResourceAsStream("/api1/$path")) { path }.use { it.readBytes() }

    // Reproduce the historical ZIP_STORED profile from text fixtures. Java's ZipOutputStream
    // emits different version, encoding and Unix attribute fields, changing the package digest.
    private fun sdk010Archive(name: String, sample: JSONObject): ByteArray {
        val paths = sample.getJSONArray("files")
        val size = sample.getJSONObject("inspect").getInt("bytes")
        val body = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        val directory = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        for (index in 0 until paths.length()) {
            val path = paths.getString(index)
            val file = path.toByteArray()
            val data = resource("examples/$name/$path")
            val header = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(20).putShort(0).putShort(0) // ZIP 2.0, no flags, stored
                putShort(0).putShort(33) // 1980-01-01 00:00 DOS time and date
                putInt(CRC32().apply { update(data) }.value.toInt())
                putInt(data.size).putInt(data.size).putShort(file.size.toShort()).putShort(0)
            }.array()
            directory.putInt(0x02014b50).putShort(0x0314).put(header)
                .putShort(0).putShort(0).putShort(0)
                .putInt(0x81a4 shl 16).putInt(body.position()).put(file) // Unix regular file, mode 0644
            body.putInt(0x04034b50).put(header).put(file).put(data)
        }
        val offset = body.position()
        val count = paths.length().toShort()
        body.put(directory.array(), 0, directory.position())
        body.putInt(0x06054b50).putInt(0).putShort(count).putShort(count)
            .putInt(directory.position()).putInt(offset).putShort(0)
        return body.array().copyOf(body.position())
    }
}
