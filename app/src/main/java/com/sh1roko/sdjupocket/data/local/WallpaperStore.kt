package com.sh1roko.sdjupocket.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/** Publish both values together so a new crop never appears with the previous accent. */
data class WallpaperImage(val bitmap: Bitmap, val seed: Int?)

/** 裁剪区域，取值是相对转正后原图宽、高的比例（0..1）。 */
data class WallpaperCropRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * 正在裁剪的图片。[reusesSource] 为 true 表示在调整当前壁纸：原图就是已保存的那份，取消后什么都不变。
 * 否则 [preview] 来自刚选的图，取消时要连同暂存文件一起丢弃。
 */
data class WallpaperCropSession(
    val preview: Bitmap,
    val reusesSource: Boolean,
)

/**
 * Keeps one resized copy in private storage so the picker URI is needed only during import.
 *
 * 选图后先进入裁剪：原图暂存在缓存目录，用户圈定区域后才解码该区域并写入 [current]。
 * 原图另存一份（[source]），之后可以不重新选图直接再调整区域。
 */
class WallpaperStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = AtomicFile(File(appContext.noBackupFilesDir, "wallpaper"))
    private val palette = AtomicFile(File(appContext.noBackupFilesDir, "wallpaper_palette"))
    private val source = AtomicFile(File(appContext.noBackupFilesDir, "wallpaper_source"))
    private val lock = Mutex()
    private var loaded = false
    private val current = MutableStateFlow<WallpaperImage?>(null)
    val image = current.asStateFlow()

    private val _crop = MutableStateFlow<WallpaperCropSession?>(null)
    val crop = _crop.asStateFlow()

    /** 当前壁纸的原图是否还在（旧版本设置的壁纸没有保存原图，只能重新选图） */
    private val _hasSource = MutableStateFlow(false)
    val hasSource = _hasSource.asStateFlow()

    private var pending: File? = null

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!loaded) {
                current.value = try {
                    file.openRead().use { BitmapFactory.decodeStream(it) }?.let { bitmap ->
                        bitmap.prepareToDraw()
                        WallpaperImage(bitmap, loadSeed(bitmap))
                    }
                } catch (_: IOException) {
                    null
                }
                loaded = true
                // 上次没走完的裁剪（进程被杀等）会留下暂存图，启动时清掉
                appContext.cacheDir.listFiles { entry -> entry.name.startsWith(PENDING_PREFIX) }
                    ?.forEach { it.delete() }
                _hasSource.value = source.baseFile.exists()
            }
        }
    }

    // The cache is disposable. Existing installations and incomplete writes recompute it once.
    private fun loadSeed(bitmap: Bitmap): Int? {
        val cached = try {
            WallpaperPalette.decode(
                palette.readFully().decodeToString(), file.baseFile.lastModified(), file.baseFile.length(),
            )
        } catch (_: IOException) {
            null
        }
        if (cached != null) return cached.seed
        return wallpaperSeedColor(bitmap).also(::saveSeed)
    }

    private fun saveSeed(seed: Int?) {
        val record = WallpaperPalette(file.baseFile.lastModified(), file.baseFile.length(), seed)
        try {
            write(palette) { it.write(record.encode().encodeToByteArray()) }
        } catch (_: IOException) {
            // The image is already valid, even if caching its palette failed.
        }
    }

    /** 暂存选中的图片并进入裁剪；此时不改动当前壁纸。 */
    suspend fun import(uri: Uri) = withContext(Dispatchers.IO) {
        lock.withLock {
            val staged = File.createTempFile(PENDING_PREFIX, ".image", appContext.cacheDir)
            try {
                val stream = appContext.contentResolver.openInputStream(uri)
                    ?: throw IOException("图片文件不可读")
                stream.use { input ->
                    staged.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var copied = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            copied += count
                            if (copied > MAX_SOURCE_BYTES) throw ImageTooLargeException()
                            output.write(buffer, 0, count)
                        }
                    }
                }
                coroutineContext.ensureActive()
                val preview = decodeUpright(staged, PREVIEW_MAX_EDGE)
                discardCropLocked()
                pending = staged
                _crop.value = WallpaperCropSession(preview = preview, reusesSource = false)
            } catch (error: Exception) {
                staged.delete()
                throw error
            }
        }
    }

    /** 用当前壁纸的原图重新进入裁剪；没有原图时抛 [IOException]。 */
    suspend fun startRecrop() = withContext(Dispatchers.IO) {
        lock.withLock {
            val original = source.baseFile
            if (!original.exists()) throw IOException("当前壁纸没有保存原图")
            val preview = decodeUpright(original, PREVIEW_MAX_EDGE)
            discardCropLocked()
            _crop.value = WallpaperCropSession(preview = preview, reusesSource = true)
        }
    }

    suspend fun cancelCrop() = withContext(Dispatchers.IO) {
        lock.withLock { discardCropLocked() }
    }

    /** 按区域解码并设为壁纸。[rect] 相对转正后的原图；成功后结束裁剪。 */
    suspend fun applyCrop(rect: WallpaperCropRect) = withContext(Dispatchers.IO) {
        lock.withLock {
            val session = _crop.value ?: return@withLock
            val input = if (session.reusesSource) source.baseFile else pending ?: throw IOException("原图不存在")
            val bitmap = decodeCrop(input, rect)
            val seed = wallpaperSeedColor(bitmap)
            coroutineContext.ensureActive()
            // Invalidate first, even if two crops have the same encoded size and timestamp.
            palette.delete()
            write(file) { output ->
                val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                if (!bitmap.compress(format, 92, output)) throw IOException("无法保存壁纸")
            }
            saveSeed(seed)
            bitmap.prepareToDraw()
            if (!session.reusesSource) {
                // 结果已生效：原图存不下来就撤掉旧的，避免之后按另一张图调整区域
                val promoted = try {
                    write(source) { output -> input.inputStream().use { it.copyTo(output) } }
                    true
                } catch (_: IOException) {
                    runCatching { source.delete() }
                    false
                }
                _hasSource.value = promoted
                pending?.delete()
                pending = null
            }
            current.value = WallpaperImage(bitmap, seed)
            loaded = true
            _crop.value = null
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        lock.withLock {
            discardCropLocked()
            file.delete()
            palette.delete()
            source.delete()
            if (file.baseFile.exists()) throw IOException("无法移除壁纸")
            current.value = null
            loaded = true
            _hasSource.value = false
        }
    }

    private fun discardCropLocked() {
        _crop.value = null
        pending?.delete()
        pending = null
    }

    private inline fun write(target: AtomicFile, block: (output: java.io.FileOutputStream) -> Unit) {
        val output = target.startWrite()
        var success = false
        try {
            block(output)
            target.finishWrite(output)
            success = true
        } finally {
            if (!success) target.failWrite(output)
        }
    }

    /**
     * 解码 [rect] 对应的区域。整图按「裁剪区域长边约为 [OUTPUT_MAX_EDGE] 像素」选择解码尺寸，
     * 所以放大很多倍时也尽量取到原图的真实分辨率；解码尺寸上限 [DECODE_MAX_EDGE] 用来限制内存。
     * [targetLongEdge] 是期望的解码长边（像素），图片本身比它小时不放大。
     */
    private fun decodeCrop(sourceFile: File, rect: WallpaperCropRect): Bitmap {
        val fraction = max(rect.width, rect.height).coerceIn(MIN_CROP_FRACTION, 1f).toDouble()
        val target = (OUTPUT_MAX_EDGE / fraction).coerceAtMost(DECODE_MAX_EDGE.toDouble())
        val full = decode(sourceFile, target)
        val left = (rect.left * full.width).roundToInt().coerceIn(0, full.width - 1)
        val top = (rect.top * full.height).roundToInt().coerceIn(0, full.height - 1)
        val width = (rect.width * full.width).roundToInt().coerceIn(1, full.width - left)
        val height = (rect.height * full.height).roundToInt().coerceIn(1, full.height - top)
        val result = Bitmap.createBitmap(full, left, top, width, height)
        if (result !== full) full.recycle()
        return result
    }

    /** 解码整张图（转正方向），长边不超过 [maxEdge]；超过时等比缩小。 */
    private fun decodeUpright(sourceFile: File, maxEdge: Int): Bitmap = decode(sourceFile, maxEdge.toDouble())

    /**
     * 按 [targetLongEdge]（期望的解码长边，像素）解码整张图并转正方向。
     * API 28+ 用 ImageDecoder（会按 EXIF 自动转正）；更低版本用 BitmapFactory + Matrix。
     */
    private fun decode(sourceFile: File, targetLongEdge: Double): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(sourceFile)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                val width = info.size.width
                val height = info.size.height
                val scale = minOf(1.0, targetLongEdge / maxOf(width, height))
                if (scale < 1.0) {
                    decoder.setTargetSize(
                        (width * scale).roundToInt().coerceAtLeast(1),
                        (height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.path, bounds)
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        if (longEdge <= 0) throw IOException("无法读取图片")
        var sampleSize = 1
        // 逐级降采样，直到再降一级就会低于期望的分辨率
        while (longEdge / (sampleSize * 2) >= targetLongEdge) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = BitmapFactory.decodeFile(sourceFile.path, options) ?: throw IOException("无法读取图片")
        val orientation = try {
            ExifInterface(sourceFile.path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
            )
        } catch (_: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val transform = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            }
        }
        return if (transform.isIdentity) bitmap else Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, transform, true,
        ).also { bitmap.recycle() }
    }

    class ImageTooLargeException : IOException()

    private companion object {
        const val OUTPUT_MAX_EDGE = 2560
        const val DECODE_MAX_EDGE = 4096
        const val PREVIEW_MAX_EDGE = 1440
        const val MAX_SOURCE_BYTES = 64L * 1024 * 1024
        const val MIN_CROP_FRACTION = 0.01f
        const val PENDING_PREFIX = "wallpaper-pending-"
    }
}
