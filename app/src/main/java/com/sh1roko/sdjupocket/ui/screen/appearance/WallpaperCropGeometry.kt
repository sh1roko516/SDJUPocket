package com.sh1roko.sdjupocket.ui.screen.appearance

import com.sh1roko.sdjupocket.data.local.WallpaperCropRect
import kotlin.math.max

/** 图片在裁剪框里的位置：[zoom] 是相对「刚好铺满裁剪框」的放大倍数，偏移是图片左上角相对裁剪框左上角的像素。 */
internal data class WallpaperCropState(
    val zoom: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

/**
 * 壁纸裁剪的几何关系（纯计算，不含 Compose）。
 * 图片先按「铺满裁剪框」缩放，再乘以 [WallpaperCropState.zoom]，并始终完全盖住裁剪框；
 * 裁剪框对应的原图区域由 [cropRect] 给出。
 */
internal class WallpaperCropGeometry(
    private val imageWidth: Float,
    private val imageHeight: Float,
    val frameWidth: Float,
    val frameHeight: Float,
) {
    /** 刚好铺满裁剪框时的缩放 */
    private val coverScale = max(frameWidth / imageWidth, frameHeight / imageHeight)

    /** 刚好铺满裁剪框、居中对齐 */
    val initial: WallpaperCropState = WallpaperCropState(
        zoom = 1f,
        offsetX = (frameWidth - imageWidth * coverScale) / 2f,
        offsetY = (frameHeight - imageHeight * coverScale) / 2f,
    )

    /** 图片的显示缩放（相对原图像素） */
    fun displayScale(state: WallpaperCropState): Float = coverScale * state.zoom

    /**
     * 以 [pivot]（相对裁剪框左上角）为中心缩放 [zoomChange] 倍，再平移 [panX] / [panY]。
     * 缩放收敛到 1..[MAX_ZOOM]，位置收敛到「图片完全盖住裁剪框」的范围。
     */
    fun transform(
        state: WallpaperCropState,
        zoomChange: Float,
        panX: Float,
        panY: Float,
        pivotX: Float,
        pivotY: Float,
    ): WallpaperCropState {
        val zoom = (state.zoom * (zoomChange.takeIf { it.isFinite() && it > 0f } ?: 1f)).coerceIn(1f, MAX_ZOOM)
        // 手势中心指向的图片点保持不动
        val ratio = zoom / state.zoom
        val x = pivotX - (pivotX - state.offsetX) * ratio + panX
        val y = pivotY - (pivotY - state.offsetY) * ratio + panY
        val scale = coverScale * zoom
        return WallpaperCropState(
            zoom = zoom,
            offsetX = x.coerceIn(minOf(0f, frameWidth - imageWidth * scale), 0f),
            offsetY = y.coerceIn(minOf(0f, frameHeight - imageHeight * scale), 0f),
        )
    }

    /** 裁剪框对应的原图区域（相对转正后原图宽、高的比例） */
    fun cropRect(state: WallpaperCropState): WallpaperCropRect {
        val width = imageWidth * displayScale(state)
        val height = imageHeight * displayScale(state)
        return WallpaperCropRect(
            left = (-state.offsetX / width).coerceIn(0f, 1f),
            top = (-state.offsetY / height).coerceIn(0f, 1f),
            right = ((frameWidth - state.offsetX) / width).coerceIn(0f, 1f),
            bottom = ((frameHeight - state.offsetY) / height).coerceIn(0f, 1f),
        )
    }

    companion object {
        const val MAX_ZOOM = 8f
    }
}
