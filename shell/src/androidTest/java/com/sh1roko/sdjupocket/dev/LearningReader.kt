package com.sh1roko.sdjupocket.dev

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Independent, test-only page. It can request a summary but never invoke the native account API. */
internal fun learningReader(): Preview {
    val manifest = """{"format":6,"kind":"extension","id":"fixture.reader","name":"读取测试","version":"1.0.0",
        "execution":"page@1","entry":"main.js","permissions":["chaoxing.records.read"],"provides":[],
        "dependencies":{},"requests":[],"requires":["$CHAOXING_RECORDS"],"settings":[],"samples":[],
        "inputs":[{"capability":"$CHAOXING_RECORDS","title":"学习记录"}]}"""
    val script = """
        export async function invoke(input, exchange) {
          const payload = JSON.stringify({section:"summary", offset:0})
          const reply = JSON.parse(exchange(JSON.stringify({op:"call",capability:"$CHAOXING_RECORDS",payload})))
          const summary = JSON.parse(reply.value)
          const nodes = [{id:"count", type:"text", label:"课程 " + summary.courses.count}]
          exchange(JSON.stringify({op:"render", state:"", sections:[{id:"all", title:"", nodes}]}))
          return "rendered"
        }
    """
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, content) in listOf("manifest.json" to manifest, "main.js" to script)) {
            val bytes = content.encodeToByteArray()
            zip.putNextEntry(ZipEntry(name).apply {
                method = ZipEntry.STORED
                size = bytes.size.toLong()
                crc = CRC32().apply { update(bytes) }.value
            })
            zip.write(bytes)
            zip.closeEntry()
        }
    }
    return Preview.parse(out.toByteArray())
}
