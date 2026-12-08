package com.scanpdf.a4.pdf

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.scanpdf.a4.model.DocumentFilter
import com.scanpdf.a4.model.NormalizedCropRect
import com.scanpdf.a4.model.ScannedPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class A4MarginMode(val label: String, val marginPt: Float) {
    WITH_MARGIN("Có lề chuẩn (20pt)", 20f),
    FULL_BLEED("Tràn lề A4 (0pt)", 0f)
}

data class GeneratedPdf(
    val file: File,
    val displayName: String,
    val savedLocationLabel: String,
    val publicUri: Uri?,
    val pageCount: Int,
    val fileSizeBytes: Long
)

data class SavedPdfItem(
    val file: File,
    val displayName: String,
    val lastModifiedMillis: Long,
    val fileSizeBytes: Long,
    val pageCount: Int
)

object A4PdfGenerator {
    // Standard ISO 216 A4 size in PostScript points (72 DPI): 210mm x 297mm
    const val A4_WIDTH_PT = 595
    const val A4_HEIGHT_PT = 842

    // Keep up to ~4096px on the longest side (~350+ DPI on A4) for crisp document text
    private const val MAX_BITMAP_SIDE_PX = 4096

    private fun getPdfStorageDir(context: Context): File {
        return File(context.filesDir, "pdfs").apply { mkdirs() }
    }

    suspend fun generateA4Pdf(
        context: Context,
        pages: List<ScannedPage>,
        rawFileName: String,
        marginMode: A4MarginMode,
        autoLandscape: Boolean
    ): Result<GeneratedPdf> = withContext(Dispatchers.IO) {
        runCatching {
            require(pages.isNotEmpty()) { "Chưa có trang nào để đóng gói PDF." }

            val cleanBaseName = sanitizeFileName(rawFileName)
            val finalFileName = if (cleanBaseName.endsWith(".pdf", ignoreCase = true)) {
                cleanBaseName
            } else {
                "$cleanBaseName.pdf"
            }

            val pdfDocument = PdfDocument()

            try {
                pages.forEachIndexed { index, scannedPage ->
                    val bitmap = loadProcessedBitmap(
                        context = context,
                        uri = scannedPage.uri,
                        userRotationDegrees = scannedPage.rotationDegrees,
                        cropRect = scannedPage.cropRect
                    ) ?: throw IllegalStateException("Không thể đọc ảnh trang ${index + 1}")

                    try {
                        val useLandscape = autoLandscape && bitmap.width > bitmap.height
                        val pageWidth = if (useLandscape) A4_HEIGHT_PT else A4_WIDTH_PT
                        val pageHeight = if (useLandscape) A4_WIDTH_PT else A4_HEIGHT_PT

                        val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, index + 1).create()
                        val page = pdfDocument.startPage(pageInfo)

                        val canvas = page.canvas
                        canvas.drawColor(Color.WHITE)

                        val margin = marginMode.marginPt
                        val contentWidth = (pageWidth - margin * 2f).coerceAtLeast(1f)
                        val contentHeight = (pageHeight - margin * 2f).coerceAtLeast(1f)

                        val scale = min(
                            contentWidth / bitmap.width.toFloat(),
                            contentHeight / bitmap.height.toFloat()
                        )
                        val drawnWidth = bitmap.width * scale
                        val drawnHeight = bitmap.height * scale
                        val left = (pageWidth - drawnWidth) / 2f
                        val top = (pageHeight - drawnHeight) / 2f
                        val destRect = RectF(left, top, left + drawnWidth, top + drawnHeight)

                        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                            colorFilter = createColorFilter(scannedPage.filter)
                        }

                        canvas.drawBitmap(bitmap, null, destRect, drawPaint)
                        pdfDocument.finishPage(page)
                    } finally {
                        bitmap.recycle()
                    }
                }

                val storageDir = getPdfStorageDir(context)
                val targetFile = uniqueFile(storageDir, finalFileName)
                FileOutputStream(targetFile).use { out ->
                    pdfDocument.writeTo(out)
                }

                val (publicUri, locationLabel) = saveToDocuments(context, targetFile, targetFile.name)

                GeneratedPdf(
                    file = targetFile,
                    displayName = targetFile.name,
                    savedLocationLabel = locationLabel,
                    publicUri = publicUri,
                    pageCount = pages.size,
                    fileSizeBytes = targetFile.length()
                )
            } finally {
                pdfDocument.close()
            }
        }
    }

    suspend fun listSavedPdfs(context: Context): List<SavedPdfItem> = withContext(Dispatchers.IO) {
        val dir = getPdfStorageDir(context)
        val files = dir.listFiles { file ->
            file.isFile && file.extension.equals("pdf", ignoreCase = true)
        } ?: return@withContext emptyList()

        files.sortedByDescending { it.lastModified() }.map { file ->
            val pageCount = readPdfPageCount(file)
            SavedPdfItem(
                file = file,
                displayName = file.name,
                lastModifiedMillis = file.lastModified(),
                fileSizeBytes = file.length(),
                pageCount = pageCount
            )
        }
    }

    suspend fun deleteSavedPdf(file: File): Boolean = withContext(Dispatchers.IO) {
        runCatching { file.delete() }.getOrDefault(false)
    }

    suspend fun renameSavedPdf(file: File, newRawName: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = sanitizeFileName(newRawName).replace(Regex("(?i)\\.pdf$"), "")
            require(clean.isNotBlank()) { "Tên file không hợp lệ." }
            val desiredName = "$clean.pdf"
            if (file.name.equals(desiredName, ignoreCase = true)) return@runCatching file
            val dest = uniqueFile(file.parentFile ?: getPdfStorageDirFallback(file), desiredName)
            check(file.renameTo(dest)) { "Không thể đổi tên file." }
            dest
        }
    }

    private fun getPdfStorageDirFallback(file: File): File = file.parentFile ?: File(".")

    suspend fun renderFirstPageThumbnail(
        file: File,
        targetWidth: Int = 360
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return@withContext null
                    renderer.openPage(0).use { page ->
                        val scale = targetWidth.toFloat() / page.width.toFloat()
                        val targetHeight = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun loadCardThumbnailBitmap(
        context: Context,
        page: ScannedPage,
        maxSidePx: Int = 700
    ): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            loadProcessedBitmapWithLimit(
                context = context,
                uri = page.uri,
                userRotationDegrees = page.rotationDegrees,
                cropRect = page.cropRect,
                maxSideLimit = maxSidePx
            )
        }.getOrNull()
    }

    private fun readPdfPageCount(file: File): Int {
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer -> renderer.pageCount }
            }
        } catch (_: Exception) {
            0
        }
    }

    suspend fun renderPdfPreviewPages(
        file: File,
        maxPages: Int = 20
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        val bitmaps = mutableListOf<Bitmap>()
        if (!file.exists()) return@withContext bitmaps

        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = min(renderer.pageCount, maxPages)
                    for (i in 0 until count) {
                        renderer.openPage(i).use { page ->
                            val targetWidth = 1400
                            val scale = targetWidth.toFloat() / page.width.toFloat()
                            val targetHeight = (page.height * scale).toInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(bitmap)
                            canvas.drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bitmaps.add(bitmap)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Return whatever pages rendered cleanly
        }
        bitmaps
    }

    fun filterMatrixValues(filter: DocumentFilter): FloatArray? {
        return when (filter) {
            DocumentFilter.ORIGINAL -> null
            DocumentFilter.ENHANCED -> {
                val contrast = 1.35f
                val brightness = -25f
                floatArrayOf(
                    contrast, 0f, 0f, 0f, brightness,
                    0f, contrast, 0f, 0f, brightness,
                    0f, 0f, contrast, 0f, brightness,
                    0f, 0f, 0f, 1f, 0f
                )
            }
            DocumentFilter.BLACK_AND_WHITE -> {
                val gray = ColorMatrix().apply { setSaturation(0f) }
                val contrast = 1.6f
                val brightness = -45f
                val contrastMatrix = ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, brightness,
                        0f, contrast, 0f, 0f, brightness,
                        0f, 0f, contrast, 0f, brightness,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                gray.postConcat(contrastMatrix)
                gray.array
            }
        }
    }

    fun createColorFilter(filter: DocumentFilter): ColorMatrixColorFilter? {
        val values = filterMatrixValues(filter) ?: return null
        return ColorMatrixColorFilter(ColorMatrix(values))
    }

    private fun loadProcessedBitmap(
        context: Context,
        uri: Uri,
        userRotationDegrees: Int,
        cropRect: NormalizedCropRect
    ): Bitmap? = loadProcessedBitmapWithLimit(
        context = context,
        uri = uri,
        userRotationDegrees = userRotationDegrees,
        cropRect = cropRect,
        maxSideLimit = MAX_BITMAP_SIDE_PX
    )

    private fun loadProcessedBitmapWithLimit(
        context: Context,
        uri: Uri,
        userRotationDegrees: Int,
        cropRect: NormalizedCropRect,
        maxSideLimit: Int
    ): Bitmap? {
        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        }
        if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) return null

        val maxSide = max(boundsOptions.outWidth, boundsOptions.outHeight)
        var sampleSize = 1
        while (maxSide / sampleSize > maxSideLimit) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: return null

        val exifRotation = context.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0

        val totalRotation = ((exifRotation + userRotationDegrees) % 360 + 360) % 360
        val oriented = if (totalRotation == 0) {
            decoded
        } else {
            val matrix = Matrix().apply { postRotate(totalRotation.toFloat()) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated !== decoded) decoded.recycle()
            rotated
        }

        if (cropRect.isFull) return oriented

        val x = (cropRect.left.coerceIn(0f, 0.95f) * oriented.width).roundToInt()
        val y = (cropRect.top.coerceIn(0f, 0.95f) * oriented.height).roundToInt()
        val right = (cropRect.right.coerceIn(cropRect.left + 0.05f, 1f) * oriented.width).roundToInt()
        val bottom = (cropRect.bottom.coerceIn(cropRect.top + 0.05f, 1f) * oriented.height).roundToInt()
        val w = (right - x).coerceIn(1, oriented.width - x)
        val h = (bottom - y).coerceIn(1, oriented.height - y)

        val cropped = Bitmap.createBitmap(oriented, x, y, w, h)
        if (cropped !== oriented) oriented.recycle()
        return cropped
    }

    private fun saveToDocuments(
        context: Context,
        sourceFile: File,
        fileName: String
    ): Pair<Uri?, String> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOCUMENTS}/ScanPDF"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceFile.inputStream().use { input -> input.copyTo(out) }
                    }
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    uri to "Documents/ScanPDF/$fileName"
                } else {
                    null to "Thư viện trong ứng dụng"
                }
            } else {
                @Suppress("DEPRECATION")
                val docsDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                    "ScanPDF"
                )
                if (!docsDir.exists()) docsDir.mkdirs()
                val destFile = File(docsDir, fileName)
                sourceFile.copyTo(destFile, overwrite = true)
                Uri.fromFile(destFile) to "Documents/ScanPDF/$fileName"
            }
        } catch (_: Exception) {
            null to "Thư viện trong ứng dụng"
        }
    }

    private fun uniqueFile(dir: File, desiredName: String): File {
        var candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate
        val base = desiredName.replace(Regex("(?i)\\.pdf$"), "")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$counter.pdf")
            counter++
        }
        return candidate
    }

    private fun sanitizeFileName(raw: String): String {
        val trimmed = raw.trim().ifEmpty { "ScanPDF_${System.currentTimeMillis()}" }
        return trimmed.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    }
}
