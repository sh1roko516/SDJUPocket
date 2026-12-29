package com.sh1roko.sdjupocket.data.map

import com.sh1roko.sdjupocket.adapters.sdju.map.SdjuMapSource
import com.sh1roko.sdjupocket.contracts.map.MapResource
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MapAccessTest {
    @Test fun bothCampusesStayInsidePublicLayerBudgets() = runBlocking {
        val seen = mutableSetOf<String>()
        val source = SdjuMapSource { url, limit ->
            val checked = MapAccess.checkedUrl(url, limit)
            assertEquals(url, checked.toString())
            seen += url
            for (bad in listOf(
                url.replace("https:", "http:"), url.replace(".cn/", ".cn:8443/"),
                url.replace(".cn/", ".cn.example.org/"), url.replace("https://", "https://name@"),
                url.replace("/cm", "/other/cm"), "$url&ticket=unexpected", "$url#fragment",
            )) assertThrows(IOException::class.java) { MapAccess.checkedUrl(bad, limit) }
            assertThrows(IOException::class.java) { MapAccess.checkedUrl(url, limit + 1) }
            """{"status":true,"data":[]}""".toByteArray()
        }
        for (campus in Campus.entries) for (layer in MapResource.entries) source.download(campus, layer)
        assertEquals(4, seen.size)
    }
}
