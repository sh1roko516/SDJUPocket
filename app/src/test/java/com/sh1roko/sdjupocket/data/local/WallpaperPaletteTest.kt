package com.sh1roko.sdjupocket.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WallpaperPaletteTest {
    @Test fun opaqueColorsAndEmptyPalettesRoundTrip() {
        for (seed in listOf(0xff000000.toInt(), 0xffffffff.toInt(), 0xff953040.toInt(), null)) {
            val record = WallpaperPalette(54L, 390L, seed)
            assertEquals(record, WallpaperPalette.decode(record.encode(), 54L, 390L))
        }
    }

    @Test fun changedImageInvalidatesTheSeed() {
        val encoded = WallpaperPalette(54L, 390L, -1).encode()
        assertNull(WallpaperPalette.decode(encoded, 55L, 390L))
        assertNull(WallpaperPalette.decode(encoded, 54L, 391L))
    }

    @Test fun brokenOrUnknownRecordsAreCacheMisses() {
        for (record in listOf("", "v1:54:390:", "v1:54:390:12", "v1:54:390:red", "v2:54:390:-1")) {
            assertNull(WallpaperPalette.decode(record, 54L, 390L))
        }
    }
}
