package com.sh1roko.sdjupocket.extensions

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SdkCompatibilityTest {
    @Test fun sharedFixturesAgreeWithApiOne() {
        val cases = javaClass.getResourceAsStream("/cases.json")!!.bufferedReader().use { JSONArray(it.readText()) }
        assertTrue(cases.length() >= 26)
        val names = (0 until cases.length()).map { cases.getJSONObject(it).getString("name") }.toSet()
        assertEquals(cases.length(), names.size)
        assertTrue(names.containsAll(listOf("button-only-authorized-manifest", "button-only-missing-permission")))
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            val files = case.getJSONObject("files")
            val output = ByteArrayOutputStream()
            ZipOutputStream(output).use { zip ->
                files.keys().forEach { name ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(files.getString(name).toByteArray())
                    zip.closeEntry()
                }
            }
            val valid = try {
                PluginCodec.parse(output.toByteArray())
                true
            } catch (_: IllegalArgumentException) {
                false
            }
            assertEquals(case.getString("name"), case.getBoolean("valid"), valid)
        }
    }
}
