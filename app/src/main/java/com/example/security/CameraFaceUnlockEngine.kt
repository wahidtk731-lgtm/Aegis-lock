package com.example.security

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.media.FaceDetector
import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 100% offline, on-device front-camera Face Unlock engine using Android SDK FaceDetector
 * and lighting-normalized structural gradient descriptors.
 * Never persists raw images — stores only compact mathematical unit vectors.
 */
object CameraFaceUnlockEngine {

    private const val PATCH_SIZE = 24
    private const val MIN_FACE_CONFIDENCE = 0.42f
    private const val MATCH_MAX_THRESHOLD = 0.78f
    private const val MATCH_AVG_THRESHOLD = 0.71f

    data class FaceSample(
        val descriptor: FloatArray,
        val confidence: Float
    )

    /**
     * Extracts a normalized facial descriptor from a CameraX YUV_420_888 front-camera frame.
     * Returns null if no clear face is centered in the frame.
     */
    fun extractDescriptor(imageProxy: ImageProxy): FaceSample? {
        val grayscaleBitmap = yuvLumaToUprightRgb565(imageProxy) ?: return null
        return try {
            detectAndDescribe(grayscaleBitmap)
        } finally {
            grayscaleBitmap.recycle()
        }
    }

    fun encodeTemplates(samples: List<FloatArray>): String {
        return samples.joinToString(separator = ";") { vector ->
            vector.joinToString(separator = ",") { value ->
                ((value * 10_000f).roundToInt()).toString()
            }
        }
    }

    fun decodeTemplates(encoded: String?): List<FloatArray> {
        if (encoded.isNullOrBlank()) return emptyList()
        return encoded.split(';').mapNotNull { row ->
            val parts = row.split(',')
            if (parts.size < 32) return@mapNotNull null
            val arr = FloatArray(parts.size)
            for (i in parts.indices) {
                val parsed = parts[i].toIntOrNull() ?: return@mapNotNull null
                arr[i] = parsed / 10_000f
            }
            l2Normalize(arr)
            arr
        }
    }

    fun isMatch(candidate: FloatArray, enrolledTemplates: List<FloatArray>): Boolean {
        if (enrolledTemplates.isEmpty()) return false
        var best = -1f
        var sum = 0f
        for (template in enrolledTemplates) {
            if (template.size != candidate.size) continue
            val sim = cosineSimilarity(candidate, template)
            if (sim > best) best = sim
            sum += sim
        }
        val avg = sum / enrolledTemplates.size.coerceAtLeast(1)
        return best >= MATCH_MAX_THRESHOLD && avg >= MATCH_AVG_THRESHOLD
    }

    private fun detectAndDescribe(bitmap: Bitmap): FaceSample? {
        // FaceDetector requires even width
        val safeWidth = bitmap.width and 1.inv()
        val safeHeight = bitmap.height
        if (safeWidth < 64 || safeHeight < 64) return null

        val working = if (safeWidth == bitmap.width) {
            bitmap
        } else {
            Bitmap.createBitmap(bitmap, 0, 0, safeWidth, safeHeight)
        }

        val faces = arrayOfNulls<FaceDetector.Face>(1)
        val detector = FaceDetector(working.width, working.height, 1)
        val found = detector.findFaces(working, faces)
        val face = if (found > 0) faces[0] else null

        if (face == null || face.confidence() < MIN_FACE_CONFIDENCE) {
            if (working !== bitmap) working.recycle()
            return null
        }

        val eyeDistance = face.eyesDistance()
        if (eyeDistance < working.width * 0.12f) {
            if (working !== bitmap) working.recycle()
            return null
        }

        val midpoint = PointF()
        face.getMidPoint(midpoint)

        // Crop face box tightly aligned around eyes, nose, and mouth
        val halfW = (eyeDistance * 1.15f).roundToInt()
        val topOffset = (eyeDistance * 0.85f).roundToInt()
        val bottomOffset = (eyeDistance * 1.65f).roundToInt()

        val left = (midpoint.x - halfW).roundToInt().coerceIn(0, working.width - 16)
        val top = (midpoint.y - topOffset).roundToInt().coerceIn(0, working.height - 16)
        val right = (midpoint.x + halfW).roundToInt().coerceIn(left + 16, working.width)
        val bottom = (midpoint.y + bottomOffset).roundToInt().coerceIn(top + 16, working.height)

        val cropped = Bitmap.createBitmap(working, left, top, right - left, bottom - top)
        val scaled = Bitmap.createScaledBitmap(cropped, PATCH_SIZE, PATCH_SIZE, true)
        cropped.recycle()
        if (working !== bitmap) working.recycle()

        val descriptor = buildNormalizedDescriptor(scaled)
        scaled.recycle()

        return descriptor?.let { FaceSample(it, face.confidence()) }
    }

    /**
     * Combines illumination-normalized intensity grid (8x8 = 64) + horizontal & vertical
     * Sobel gradient histograms across 4x4 cells (16 * 8 = 128) = 192-dim unit vector.
     */
    private fun buildNormalizedDescriptor(patch: Bitmap): FloatArray? {
        val pixels = IntArray(PATCH_SIZE * PATCH_SIZE)
        patch.getPixels(pixels, 0, PATCH_SIZE, 0, 0, PATCH_SIZE, PATCH_SIZE)

        val gray = FloatArray(pixels.size)
        var sum = 0f
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            gray[i] = lum
            sum += lum
        }
        val mean = sum / gray.size
        var variance = 0f
        for (v in gray) {
            val d = v - mean
            variance += d * d
        }
        val std = sqrt(variance / gray.size)
        // Reject completely dark, covered, or uniform lens frames
        if (std < 10f) return null

        for (i in gray.indices) {
            gray[i] = ((gray[i] - mean) / std).coerceIn(-3f, 3f)
        }

        // 1. 8x8 pooled illumination-normalized structure (64 dims)
        val descriptor = FloatArray(64 + 128)
        val cell = PATCH_SIZE / 8 // 3x3 pixels per cell
        var idx = 0
        for (gy in 0 until 8) {
            for (gx in 0 until 8) {
                var acc = 0f
                for (dy in 0 until cell) {
                    val row = (gy * cell + dy) * PATCH_SIZE
                    for (dx in 0 until cell) {
                        acc += gray[row + gx * cell + dx]
                    }
                }
                descriptor[idx++] = acc / (cell * cell)
            }
        }

        // 2. 4x4 cell edge-orientation gradients (16 cells * 8 directional/signed bins = 128 dims)
        val gradCell = PATCH_SIZE / 4 // 6x6 pixels
        for (cy in 0 until 4) {
            for (cx in 0 until 4) {
                val base = 64 + (cy * 4 + cx) * 8
                for (dy in 0 until gradCell) {
                    val y = (cy * gradCell + dy).coerceIn(1, PATCH_SIZE - 2)
                    for (dx in 0 until gradCell) {
                        val x = (cx * gradCell + dx).coerceIn(1, PATCH_SIZE - 2)
                        val gxVal = gray[y * PATCH_SIZE + (x + 1)] - gray[y * PATCH_SIZE + (x - 1)]
                        val gyVal = gray[(y + 1) * PATCH_SIZE + x] - gray[(y - 1) * PATCH_SIZE + x]
                        val mag = hypot(gxVal.toDouble(), gyVal.toDouble()).toFloat()
                        val bin = when {
                            abs(gxVal) >= abs(gyVal) && gxVal >= 0 && gyVal >= 0 -> 0
                            abs(gxVal) >= abs(gyVal) && gxVal >= 0 && gyVal < 0 -> 1
                            abs(gxVal) >= abs(gyVal) && gxVal < 0 && gyVal >= 0 -> 2
                            abs(gxVal) >= abs(gyVal) && gxVal < 0 && gyVal < 0 -> 3
                            gyVal >= 0 && gxVal >= 0 -> 4
                            gyVal >= 0 && gxVal < 0 -> 5
                            gyVal < 0 && gxVal >= 0 -> 6
                            else -> 7
                        }
                        descriptor[base + bin] += mag
                    }
                }
            }
        }

        l2Normalize(descriptor)
        return descriptor
    }

    private fun yuvLumaToUprightRgb565(imageProxy: ImageProxy): Bitmap? {
        val plane = imageProxy.planes.firstOrNull() ?: return null
        val srcW = imageProxy.width
        val srcH = imageProxy.height
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val buffer = plane.buffer

        val step = maxOf(1, minOf(srcW, srcH) / 180)
        val outW = (srcW / step).coerceAtLeast(1)
        val outH = (srcH / step).coerceAtLeast(1)
        val pixels = IntArray(outW * outH)

        var pIdx = 0
        for (y in 0 until outH) {
            val rowOffset = (y * step) * rowStride
            for (x in 0 until outW) {
                val offset = rowOffset + (x * step) * pixelStride
                val yVal = if (offset in 0 until buffer.limit()) {
                    buffer.get(offset).toInt() and 0xFF
                } else {
                    0
                }
                pixels[pIdx++] = (0xFF shl 24) or (yVal shl 16) or (yVal shl 8) or yVal
            }
        }

        val raw = Bitmap.createBitmap(outW, outH, Bitmap.Config.RGB_565)
        raw.setPixels(pixels, 0, outW, 0, 0, outW, outH)

        val rotation = imageProxy.imageInfo.rotationDegrees
        if (rotation == 0) return raw

        val matrix = Matrix().apply {
            postRotate(rotation.toFloat())
            // Front camera mirror so orientation stays consistent
            postScale(-1f, 1f)
        }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, false)
        raw.recycle()
        return rotated
    }

    private fun l2Normalize(vec: FloatArray) {
        var normSq = 0f
        for (v in vec) normSq += v * v
        val norm = sqrt(normSq)
        if (norm > 1e-6f) {
            for (i in vec.indices) vec[i] /= norm
        }
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return dot
    }
}
