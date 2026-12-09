package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Manages the custom lock-screen wallpaper safely inside app-private internal storage.
 * Uses bounded decoding (max 1440px edge) + EXIF auto-rotation + in-memory ImageBitmap caching
 * so opening a locked app renders custom backgrounds instantaneously with zero storage permissions.
 */
class LockBackgroundManager(private val context: Context) {

    companion object {
        private const val WALLPAPER_FILE_NAME = "lock_screen_wallpaper.jpg"
        private const val WALLPAPER_TEMP_NAME = "lock_screen_wallpaper.tmp"
        private const val MAX_EDGE_PX = 1440
    }

    private val wallpaperFile: File
        get() = File(context.filesDir, WALLPAPER_FILE_NAME)

    private val _customWallpaper = MutableStateFlow<ImageBitmap?>(null)
    val customWallpaper: StateFlow<ImageBitmap?> = _customWallpaper.asStateFlow()

    suspend fun loadSavedWallpaper() {
        val loaded = withContext(Dispatchers.IO) {
            val file = wallpaperFile
            if (!file.exists() || !file.isFile) return@withContext null
            runCatching {
                BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
            }.getOrNull()
        }
        _customWallpaper.value = loaded
    }

    suspend fun decodePreviewFromUri(uri: Uri): ImageBitmap? {
        return withContext(Dispatchers.IO) {
            decodeBoundedBitmap(uri)?.asImageBitmap()
        }
    }

    suspend fun saveWallpaperFromUri(uri: Uri): Boolean {
        return withContext(Dispatchers.IO) {
            val bitmap = decodeBoundedBitmap(uri) ?: return@withContext false
            val tempFile = File(context.filesDir, WALLPAPER_TEMP_NAME)
            val saved = runCatching {
                FileOutputStream(tempFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
                if (wallpaperFile.exists()) wallpaperFile.delete()
                tempFile.renameTo(wallpaperFile)
            }.getOrDefault(false)

            if (saved) {
                _customWallpaper.value = bitmap.asImageBitmap()
            } else {
                tempFile.delete()
                bitmap.recycle()
            }
            saved
        }
    }

    suspend fun clearSavedWallpaper() {
        withContext(Dispatchers.IO) {
            runCatching {
                if (wallpaperFile.exists()) wallpaperFile.delete()
            }
        }
        _customWallpaper.value = null
    }

    private fun decodeBoundedBitmap(uri: Uri): Bitmap? {
        val resolver = context.contentResolver

        // 1. Read image dimensions without allocating pixel memory
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
        }
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        // 2. Compute safe power-of-two sample size to prevent OOM on high-MP phone photos
        var sampleSize = 1
        while ((rawW / sampleSize) > MAX_EDGE_PX || (rawH / sampleSize) > MAX_EDGE_PX) {
            sampleSize *= 2
        }

        // 3. Read EXIF orientation so portrait photos never display rotated
        val rotationDegrees = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (
                    exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)

        // 4. Decode downsampled bitmap
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            }
        }.getOrNull() ?: return null

        if (rotationDegrees == 0f) return decoded

        val matrix = Matrix().apply { postRotate(rotationDegrees) }
        val rotated = runCatching {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        }.getOrNull()
        if (rotated != null && rotated !== decoded) {
            decoded.recycle()
            return rotated
        }
        return decoded
    }
}
