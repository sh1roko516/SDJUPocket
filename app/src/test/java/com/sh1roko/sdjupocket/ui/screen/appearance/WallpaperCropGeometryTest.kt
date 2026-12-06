package com.sh1roko.sdjupocket.ui.screen.appearance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperCropGeometryTest {

    private val tolerance = 1e-4f

    /** 竖屏照片 3000×4000，放在 20:9 的裁剪框里 */
    private fun portraitPhoto() = WallpaperCropGeometry(
        imageWidth = 3000f,
        imageHeight = 4000f,
        frameWidth = 1200f,
        frameHeight = 2608f,
    )

    @Test
    fun initialCropCoversTheFullHeightAndCentersTheWidth() {
        val geometry = portraitPhoto()
        val rect = geometry.cropRect(geometry.initial)

        assertEquals(0f, rect.top, tolerance)
        assertEquals(1f, rect.bottom, tolerance)
        assertEquals(rect.left, 1f - rect.right, tolerance)
        // 裁剪框宽 1200，图片显示宽 = 3000 * (2608 / 4000)
        assertEquals(1200f / (3000f * (2608f / 4000f)), rect.width, tolerance)
    }

    @Test
    fun cropKeepsTheFrameAspectRatioInImagePixels() {
        val geometry = portraitPhoto()
        val state = geometry.transform(geometry.initial, 2.5f, 40f, -70f, 300f, 900f)
        val rect = geometry.cropRect(state)

        assertEquals(1200f / 2608f, rect.width * 3000f / (rect.height * 4000f), tolerance)
    }

    @Test
    fun zoomKeepsTheImagePointUnderThePivot() {
        val geometry = portraitPhoto()
        val pivotX = 400f
        val pivotY = 1000f
        val before = geometry.initial
        val after = geometry.transform(before, 2f, 0f, 0f, pivotX, pivotY)

        assertEquals(2f, after.zoom, tolerance)
        assertEquals(
            (pivotX - before.offsetX) / geometry.displayScale(before),
            (pivotX - after.offsetX) / geometry.displayScale(after),
            tolerance,
        )
        assertEquals(
            (pivotY - before.offsetY) / geometry.displayScale(before),
            (pivotY - after.offsetY) / geometry.displayScale(after),
            tolerance,
        )
    }

    @Test
    fun imageAlwaysCoversTheFrameAfterDraggingPastTheEdges() {
        val geometry = portraitPhoto()
        val pushedLeftUp = geometry.transform(geometry.initial, 1f, 5000f, 5000f, 0f, 0f)
        val pushedRightDown = geometry.transform(geometry.initial, 1f, -5000f, -5000f, 0f, 0f)

        assertEquals(0f, pushedLeftUp.offsetX, tolerance)
        assertEquals(0f, pushedLeftUp.offsetY, tolerance)
        val topLeft = geometry.cropRect(pushedLeftUp)
        assertEquals(0f, topLeft.left, tolerance)
        assertEquals(0f, topLeft.top, tolerance)

        val bottomRight = geometry.cropRect(pushedRightDown)
        assertEquals(1f, bottomRight.right, tolerance)
        assertEquals(1f, bottomRight.bottom, tolerance)
        assertTrue(bottomRight.left >= 0f && bottomRight.left <= 1f)
    }

    @Test
    fun zoomIsClampedToItsLimits() {
        val geometry = portraitPhoto()

        assertEquals(WallpaperCropGeometry.MAX_ZOOM, geometry.transform(geometry.initial, 100f, 0f, 0f, 0f, 0f).zoom, tolerance)
        assertEquals(1f, geometry.transform(geometry.initial, 0.001f, 0f, 0f, 0f, 0f).zoom, tolerance)
        assertEquals(1f, geometry.transform(geometry.initial, Float.NaN, 0f, 0f, 0f, 0f).zoom, tolerance)
        assertEquals(1f, geometry.transform(geometry.initial, 0f, 0f, 0f, 0f, 0f).zoom, tolerance)
    }

    @Test
    fun landscapePhotoInTallFrameUsesTheFullHeight() {
        // 横图放进竖长的裁剪框：铺满的是高度，宽度取居中一段
        val geometry = WallpaperCropGeometry(imageWidth = 4000f, imageHeight = 3000f, frameWidth = 1200f, frameHeight = 2608f)
        val rect = geometry.cropRect(geometry.initial)

        assertEquals(0f, rect.top, tolerance)
        assertEquals(1f, rect.bottom, tolerance)
        assertEquals(rect.left, 1f - rect.right, tolerance)
        assertEquals(1200f / (4000f * (2608f / 3000f)), rect.width, tolerance)
    }

    @Test
    fun imageMatchingTheFrameIsUsedEntirely() {
        val geometry = WallpaperCropGeometry(imageWidth = 1200f, imageHeight = 2608f, frameWidth = 600f, frameHeight = 1304f)
        val rect = geometry.cropRect(geometry.initial)

        assertEquals(0f, rect.left, tolerance)
        assertEquals(0f, rect.top, tolerance)
        assertEquals(1f, rect.right, tolerance)
        assertEquals(1f, rect.bottom, tolerance)
    }

    @Test
    fun zoomedCropStaysInsideTheImage() {
        val geometry = portraitPhoto()
        var state = geometry.initial
        for (step in 0 until 20) {
            state = geometry.transform(state, 1.3f, 37f * step, -53f * step, 600f, 1304f)
        }
        val rect = geometry.cropRect(state)

        assertTrue(rect.left >= 0f && rect.left <= 1f)
        assertTrue(rect.top >= 0f && rect.top <= 1f)
        assertTrue(rect.right >= 0f && rect.right <= 1f)
        assertTrue(rect.bottom >= 0f && rect.bottom <= 1f)
        assertTrue(rect.right > rect.left && rect.bottom > rect.top)
    }
}
