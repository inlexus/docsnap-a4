package com.scanpdf.a4.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.scanpdf.a4.model.NormalizedPoint
import com.scanpdf.a4.model.NormalizedQuad
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Automatic shadow-tolerant 4-corner document boundary detector for full-resolution photos.
 * Uses adaptive Center-vs-Border luminance & saturation profiling, contiguous BFS flood-fill
 * from the center sheet, extreme-corner extraction, and 3-pass projection fallback.
 */
object DocumentAutoCropper {
    private const val ANALYSIS_MAX_SIDE = 400

    suspend fun detectDocumentQuad(
        context: Context,
        uri: Uri
    ): NormalizedQuad = withContext(Dispatchers.Default) {
        val bitmap = loadOrientedAnalysisBitmap(context, uri) ?: return@withContext NormalizedQuad.FULL
        try {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 40 || h < 40) return@withContext NormalizedQuad.FULL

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
            if (bgCount == 0L) return@withContext NormalizedQuad.FULL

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
            // Use 65th percentile for luminance (ignores dark printed text lines inside paper)
            val paperLum = centerLums[(centerLums.size * 0.65f).toInt().coerceIn(0, centerLums.lastIndex)]
            val paperSat = centerSats[centerSats.size / 2]

            // 3. Build binary document mask
            val isPaper = BooleanArray(w * h)
            val paperIsBrighterNeutral = (paperLum > bgLumMedian + 18) && (paperSat + 10 < bgSatMedian || bgSatMedian > 22)

            if (paperIsBrighterNeutral) {
                // Classic white/light paper on darker or colored desk (wood, fabric, etc.)
                val lumThresh = (bgLumMedian + (paperLum - bgLumMedian) * 0.42f).toInt()
                val satThresh = max(paperSat + 18, (paperSat + bgSatMedian) / 2 + 4).coerceIn(22, 55)
                val shadowSatMax = min(satThresh, paperSat + 12)
                val shadowLumMin = (bgLumMedian * 0.72f).toInt()
                val checkColoredDeskShadow = bgSatMedian > 22
                for (i in pixels.indices) {
                    val neutralEnough = sat[i] <= satThresh
                    val brightEnough = lum[i] >= lumThresh
                    // Dark ink inside paper also has low saturation
                    val isDarkInk = lum[i] < lumThresh && sat[i] <= paperSat + 14 && lum[i] < bgLumMedian - 15
                    // Phone/hand shadow on neutral white paper over a warm/colored desk
                    val isShadowedPaper = checkColoredDeskShadow &&
                        sat[i] <= shadowSatMax &&
                        lum[i] >= shadowLumMin
                    isPaper[i] = (neutralEnough && brightEnough) || isDarkInk || isShadowedPaper
                }
            } else {
                // Fallback: color distance from border background
                for (i in pixels.indices) {
                    val c = pixels[i]
                    val diff = abs(Color.red(c) - bgR) + abs(Color.green(c) - bgG) + abs(Color.blue(c) - bgB)
                    isPaper[i] = diff > 65
                }
            }

            // 4. Try contiguous BFS flood-fill from center paper sheet to extract 4 extreme corners
            val quadFromMask = extractQuadFromCenterFloodFill(isPaper, w, h)
            if (quadFromMask != null) {
                return@withContext quadFromMask
            }

            // 5. Fallback: 3-pass projection bounding box
            return@withContext detectBoundingBoxFallback(isPaper, w, h)
        } finally {
            bitmap.recycle()
        }
    }

    private fun extractQuadFromCenterFloodFill(
        isPaper: BooleanArray,
        w: Int,
        h: Int
    ): NormalizedQuad? {
        val total = w * h
        val docMask = BooleanArray(total)
        val queue = ArrayDeque<Int>(4096)

        val sx0 = (w * 0.35f).toInt()
        val sx1 = (w * 0.65f).toInt()
        val sy0 = (h * 0.35f).toInt()
        val sy1 = (h * 0.65f).toInt()

        for (y in sy0 until sy1) {
            val rowOff = y * w
            for (x in sx0 until sx1) {
                val idx = rowOff + x
                if (isPaper[idx] && !docMask[idx]) {
                    docMask[idx] = true
                    queue.add(idx)
                }
            }
        }
        if (queue.isEmpty()) return null

        var count = queue.size
        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            val x = idx % w
            val y = idx / w
            if (x > 0) {
                val n = idx - 1
                if (isPaper[n] && !docMask[n]) {
                    docMask[n] = true
                    queue.add(n)
                    count++
                }
            }
            if (x < w - 1) {
                val n = idx + 1
                if (isPaper[n] && !docMask[n]) {
                    docMask[n] = true
                    queue.add(n)
                    count++
                }
            }
            if (y > 0) {
                val n = idx - w
                if (isPaper[n] && !docMask[n]) {
                    docMask[n] = true
                    queue.add(n)
                    count++
                }
            }
            if (y < h - 1) {
                val n = idx + w
                if (isPaper[n] && !docMask[n]) {
                    docMask[n] = true
                    queue.add(n)
                    count++
                }
            }
        }

        val maskRatio = count.toFloat() / total.toFloat()
        if (maskRatio < 0.15f || maskRatio > 0.96f) return null

        var minSum = Int.MAX_VALUE
        var maxSum = Int.MIN_VALUE
        var maxDiff = Int.MIN_VALUE
        var minDiff = Int.MAX_VALUE

        var tlX = 0; var tlY = 0
        var trX = w - 1; var trY = 0
        var brX = w - 1; var brY = h - 1
        var blX = 0; var blY = h - 1

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                if (!docMask[rowOff + x]) continue
                val sum = x + y
                val diff = x - y
                if (sum < minSum) {
                    minSum = sum
                    tlX = x; tlY = y
                }
                if (diff > maxDiff) {
                    maxDiff = diff
                    trX = x; trY = y
                }
                if (sum > maxSum) {
                    maxSum = sum
                    brX = x; brY = y
                }
                if (diff < minDiff) {
                    minDiff = diff
                    blX = x; blY = y
                }
            }
        }

        val wf = w.toFloat()
        val hf = h.toFloat()
        val rawTl = NormalizedPoint(tlX / wf, tlY / hf)
        val rawTr = NormalizedPoint((trX + 1) / wf, trY / hf)
        val rawBr = NormalizedPoint((brX + 1) / wf, (brY + 1) / hf)
        val rawBl = NormalizedPoint(blX / wf, (blY + 1) / hf)

        // Apply tiny outward padding away from centroid
        val cx = (rawTl.x + rawTr.x + rawBr.x + rawBl.x) * 0.25f
        val cy = (rawTl.y + rawTr.y + rawBr.y + rawBl.y) * 0.25f
        val pad = 0.005f
        fun padPoint(p: NormalizedPoint): NormalizedPoint {
            val vx = p.x - cx
            val vy = p.y - cy
            val len = hypot(vx, vy).coerceAtLeast(1e-4f)
            return NormalizedPoint(
                x = (p.x + (vx / len) * pad).coerceIn(0f, 1f),
                y = (p.y + (vy / len) * pad).coerceIn(0f, 1f)
            )
        }

        val candidate = NormalizedQuad(
            topLeft = padPoint(rawTl),
            topRight = padPoint(rawTr),
            bottomRight = padPoint(rawBr),
            bottomLeft = padPoint(rawBl)
        )

        return if (isValidDetectedQuad(candidate)) candidate else null
    }

    private fun isValidDetectedQuad(q: NormalizedQuad): Boolean {
        val pts = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val edgeLen = hypot(b.x - a.x, b.y - a.y)
            if (edgeLen < 0.15f) return false
            // Cross product for clockwise winding in screen coords (y down)
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (cross <= 0.008f) return false
        }
        // Shoelace area
        var sum = 0f
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            sum += a.x * b.y - b.x * a.y
        }
        val area = abs(sum) * 0.5f
        return area in 0.18f..0.96f
    }

    private fun detectBoundingBoxFallback(
        isPaper: BooleanArray,
        w: Int,
        h: Int
    ): NormalizedQuad {
        // Pass 1: Find vertical span [top1..bottom1] across the middle 60% width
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
        if (bottom1 - top1 < h * 0.2f) return NormalizedQuad.FULL

        // Pass 2: Find horizontal span [left..right] ONLY inside [top1..bottom1] (50% density)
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
        if (rightIdx - leftIdx < w * 0.2f) return NormalizedQuad.FULL

        // Pass 3: Refine [top..bottom] ONLY inside [leftIdx..rightIdx] (50% density)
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
            return NormalizedQuad.FULL
        }

        val pad = 0.008f
        val normLeft = (leftIdx.toFloat() / w - pad).coerceIn(0f, 0.9f)
        val normTop = (topIdx.toFloat() / h - pad).coerceIn(0f, 0.9f)
        val normRight = ((rightIdx + 1).toFloat() / w + pad).coerceIn(normLeft + 0.1f, 1f)
        val normBottom = ((bottomIdx + 1).toFloat() / h + pad).coerceIn(normTop + 0.1f, 1f)

        val areaRatio = (normRight - normLeft) * (normBottom - normTop)
        if (areaRatio < 0.20f || areaRatio > 0.95f) {
            return NormalizedQuad.FULL
        }

        return NormalizedQuad.fromRect(normLeft, normTop, normRight, normBottom)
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
