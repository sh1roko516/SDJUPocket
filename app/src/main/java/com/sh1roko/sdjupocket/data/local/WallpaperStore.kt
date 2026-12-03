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
import kotlin.math.roundToInt

/** Keeps one resized copy in private storage so the picker URI is needed only during import. */
class WallpaperStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = AtomicFile(File(appContext.noBackupFilesDir, "wallpaper"))
    private val lock = Mutex()
    private var loaded = false
    private val current = MutableStateFlow<Bitmap?>(null)
    val image = current.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!loaded) {
                current.value = try {
                    file.openRead().use { BitmapFactory.decodeStream(it) }
                } catch (_: IOException) {
                    null
                }
                loaded = true
            }
        }
    }

    suspend fun import(uri: Uri) = withContext(Dispatchers.IO) {
        lock.withLock {
            val source = File.createTempFile("wallpaper-", ".image", appContext.cacheDir)
            try {
                val stream = appContext.contentResolver.openInputStream(uri)
                    ?: throw IOException("图片文件不可读")
                stream.use { input ->
                    source.outputStream().use { output ->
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
                val bitmap = decode(source)
                coroutineContext.ensureActive()
                val output = file.startWrite()
                var success = false
                try {
                    val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    if (!bitmap.compress(format, 92, output)) throw IOException("无法保存壁纸")
                    file.finishWrite(output)
                    success = true
                } finally {
                    if (!success) file.failWrite(output)
                }
                current.value = bitmap
                loaded = true
            } finally {
                source.delete()
            }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        lock.withLock {
            file.delete()
            if (file.baseFile.exists()) throw IOException("无法移除壁纸")
            current.value = null
            loaded = true
        }
    }

    private fun decode(source: File): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                val width = info.size.width
                val height = info.size.height
                val scale = MAX_EDGE.toDouble() / maxOf(width, height)
                if (scale < 1.0) {
                    decoder.setTargetSize(
                        (width * scale).roundToInt().coerceAtLeast(1),
                        (height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        if (longEdge <= 0) throw IOException("无法读取图片")
        var sampleSize = 1
        while (longEdge / sampleSize > MAX_EDGE) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = BitmapFactory.decodeFile(source.path, options) ?: throw IOException("无法读取图片")
        val orientation = try {
            ExifInterface(source.path).getAttributeInt(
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
        const val MAX_EDGE = 2560
        const val MAX_SOURCE_BYTES = 64L * 1024 * 1024
    }
}
