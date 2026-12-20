package com.scanpdf.a4.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.scanpdf.a4.model.NormalizedCropRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Optional shadow-tolerant rectangular document boundary detector.
 * Invoked manually when the user taps "Tự động cắt" in the editor.
 * Uses adaptive Center-vs-Border luminance & saturation profiling + 3-pass projection
 * with a slight inward trim so wooden desk strips are cleanly excluded.
 */
object DocumentAutoCropper {
    private const val ANALYSIS_MAX_SIDE = 400

    suspend fun detectDocumentBounds(
        context: Context,
        uri: Uri
    ): NormalizedCropRect = withContext(Dispatchers.Default) {
        val bitmap = loadOrientedAnalysisBitmap(context, uri) ?: return@withContext NormalizedCropRect()
        try {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 40 || h < 40) return@withContext NormalizedCropRect()

            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

            val lum = IntArray(w * h)
            val sat = IntArray(w * h)
            for (i in pixels.indices) {
                val c = pixels[i]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                lum[i] = (r * 299 + g * 587 + b * 114) / 1000
                sat[i] = max(r, max(g, b)) - min(r, min(g, b))
            }

            // 1. Sample outer 3% border (assumed background desk/table)
            val bx = max(2, (w * 0.03f).toInt())
            val by = max(2, (h * 0.03f).toInt())
            val borderLums = ArrayList<Int>(w * by * 2 + h * bx * 2)
            val borderSats = ArrayList<Int>(w * by * 2 + h * bx * 2)
            var bgRSum = 0L
            var bgGSum = 0L
            var bgBSum = 0L
            var bgCount = 0L

            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    if (x < bx || x >= w - bx || y < by || y >= h - by) {
                        val idx = rowOff + x
                        borderLums.add(lum[idx])
                        borderSats.add(sat[idx])
                        val c = pixels[idx]
                        bgRSum += Color.red(c)
                        bgGSum += Color.green(c)
                        bgBSum += Color.blue(c)
                        bgCount++
                    }
                }
            }
            if (bgCount == 0L) return@withContext NormalizedCropRect()

            borderLums.sort()
            borderSats.sort()
            val bgLumMedian = borderLums[borderLums.size / 2]
            val bgSatMedian = borderSats[borderSats.size / 2]
            val bgR = (bgRSum / bgCount).toInt()
            val bgG = (bgGSum / bgCount).toInt()
            val bgB = (bgBSum / bgCount).toInt()

            // 2. Sample center 36% x 36% (assumed document paper interior)
            val cx0 = (w * 0.32f).toInt()
            val cx1 = (w * 0.68f).toInt()
            val cy0 = (h * 0.32f).toInt()
            val cy1 = (h * 0.68f).toInt()
            val centerLums = ArrayList<Int>((cx1 - cx0) * (cy1 - cy0))
            val centerSats = ArrayList<Int>((cx1 - cx0) * (cy1 - cy0))
            for (y in cy0 until cy1) {
                val rowOff = y * w
                for (x in cx0 until cx1) {
                    val idx = rowOff + x
                    centerLums.add(lum[idx])
                    centerSats.add(sat[idx])
                }
            }
            centerLums.sort()
            centerSats.sort()
            val paperLum = centerLums[(centerLums.size * 0.65f).toInt().coerceIn(0, centerLums.lastIndex)]
            val paperSat = centerSats[centerSats.size / 2]

            // 3. Build binary document mask (shadow-tolerant on warm/colored desks)
            val isPaper = BooleanArray(w * h)
            val paperIsBrighterNeutral = (paperLum > bgLumMedian + 18) && (paperSat + 10 < bgSatMedian || bgSatMedian > 22)

            if (paperIsBrighterNeutral) {
                val lumThresh = (bgLumMedian + (paperLum - bgLumMedian) * 0.42f).toInt()
                val satThresh = max(paperSat + 18, (paperSat + bgSatMedian) / 2 + 4).coerceIn(22, 55)
                val shadowSatMax = min(satThresh, paperSat + 12)
                val shadowLumMin = (bgLumMedian * 0.72f).toInt()
                val checkColoredDeskShadow = bgSatMedian > 22
                for (i in pixels.indices) {
                    val neutralEnough = sat[i] <= satThresh
                    val brightEnough = lum[i] >= lumThresh
                    val isDarkInk = lum[i] < lumThresh && sat[i] <= paperSat + 14 && lum[i] < bgLumMedian - 15
                    val isShadowedPaper = checkColoredDeskShadow &&
                        sat[i] <= shadowSatMax &&
                        lum[i] >= shadowLumMin
                    isPaper[i] = (neutralEnough && brightEnough) || isDarkInk || isShadowedPaper
                }
            } else {
                for (i in pixels.indices) {
                    val c = pixels[i]
                    val diff = abs(Color.red(c) - bgR) + abs(Color.green(c) - bgG) + abs(Color.blue(c) - bgB)
                    isPaper[i] = diff > 65
                }
            }

            // 4. Pass 1: Find vertical span [top1..bottom1] across the middle 60% width
            val midX0 = (w * 0.2f).toInt()
            val midX1 = (w * 0.8f).toInt()
            val midSpanW = (midX1 - midX0).coerceAtLeast(1)
            var top1 = 0
            while (top1 < h) {
                var cnt = 0
                val rowOff = top1 * w
                for (x in midX0 until midX1) if (isPaper[rowOff + x]) cnt++
                if (cnt >= midSpanW * 0.45f) break
                top1++
            }
            var bottom1 = h - 1
            while (bottom1 > top1) {
                var cnt = 0
                val rowOff = bottom1 * w
                for (x in midX0 until midX1) if (isPaper[rowOff + x]) cnt++
                if (cnt >= midSpanW * 0.45f) break
                bottom1--
            }
            if (bottom1 - top1 < h * 0.2f) return@withContext NormalizedCropRect()

            // 5. Pass 2: Find horizontal span [left..right] ONLY inside [top1..bottom1] (50% density)
            val spanH = (bottom1 - top1 + 1).coerceAtLeast(1)
            var leftIdx = 0
            while (leftIdx < w) {
                var cnt = 0
                for (y in top1..bottom1) if (isPaper[y * w + leftIdx]) cnt++
                if (cnt >= spanH * 0.50f) break
                leftIdx++
            }
            var rightIdx = w - 1
            while (rightIdx > leftIdx) {
                var cnt = 0
                for (y in top1..bottom1) if (isPaper[y * w + rightIdx]) cnt++
                if (cnt >= spanH * 0.50f) break
                rightIdx--
            }
            if (rightIdx - leftIdx < w * 0.2f) return@withContext NormalizedCropRect()

            // 6. Pass 3: Refine [top..bottom] ONLY inside [leftIdx..rightIdx] (50% density)
            val spanW = (rightIdx - leftIdx + 1).coerceAtLeast(1)
            var topIdx = 0
            while (topIdx < h) {
                var cnt = 0
                val rowOff = topIdx * w
                for (x in leftIdx..rightIdx) if (isPaper[rowOff + x]) cnt++
                if (cnt >= spanW * 0.50f) break
                topIdx++
            }
            var bottomIdx = h - 1
            while (bottomIdx > topIdx) {
                var cnt = 0
                val rowOff = bottomIdx * w
                for (x in leftIdx..rightIdx) if (isPaper[rowOff + x]) cnt++
                if (cnt >= spanW * 0.50f) break
                bottomIdx--
            }

            if (rightIdx <= leftIdx || bottomIdx <= topIdx) {
                return@withContext NormalizedCropRect()
            }

            // Slight inward trim to exclude wooden desk slivers around the sheet edge
            val inset = 0.004f
            val normLeft = (leftIdx.toFloat() / w + inset).coerceIn(0f, 0.9f)
            val normTop = (topIdx.toFloat() / h + inset).coerceIn(0f, 0.9f)
            val normRight = ((rightIdx + 1).toFloat() / w - inset).coerceIn(normLeft + 0.1f, 1f)
            val normBottom = ((bottomIdx + 1).toFloat() / h - inset).coerceIn(normTop + 0.1f, 1f)

            val areaRatio = (normRight - normLeft) * (normBottom - normTop)
            if (areaRatio < 0.20f || areaRatio > 0.95f) {
                return@withContext NormalizedCropRect()
            }

            NormalizedCropRect(
                left = normLeft,
                top = normTop,
                right = normRight,
                bottom = normBottom
            )
        } finally {
            bitmap.recycle()
        }
    }

    private fun loadOrientedAnalysisBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val maxSide = max(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxSide / sample > ANALYSIS_MAX_SIDE) sample *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null

            val exifRot = context.contentResolver.openInputStream(uri)?.use {
                val exif = ExifInterface(it)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0

            if (exifRot == 0) return decoded

            val m = Matrix().apply { postRotate(exifRot.toFloat()) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
            if (rotated !== decoded) decoded.recycle()
            rotated
        } catch (_: Exception) {
            null
        }
    }
}
