package com.scanpdf.a4.pdf

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import androidx.exifinterface.media.ExifInterface
import com.scanpdf.a4.model.DocumentFilter
import com.scanpdf.a4.model.NormalizedCropRect
import com.scanpdf.a4.model.ScannedPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class A4MarginMode(val label: String, val marginPt: Float) {
    WITH_MARGIN("Có lề chuẩn (20pt)", 20f),
    FULL_BLEED("Tràn lề A4 (0pt)", 0f)
}

enum class PdfQualityPreset(
    val label: String,
    val subtitle: String,
    val maxSidePx: Int,
    val jpegQuality: Int
) {
    LIGHT("Nhẹ", "150 DPI", 1754, 68),
    STANDARD("Tiêu chuẩn", "240 DPI", 2806, 82),
    HIGH("Nét cao", "300 DPI", 3508, 86)
}

enum class PdfStorageSource {
    SAF_TREE,
    MEDIA_STORE,
    LEGACY_PUBLIC_FILE
}

data class GeneratedPdf(
    val uri: Uri,
    val displayName: String,
    val savedLocationLabel: String,
    val pageCount: Int,
    val fileSizeBytes: Long
)

data class SavedPdfItem(
    val uri: Uri,
    val displayName: String,
    val lastModifiedMillis: Long,
    val fileSizeBytes: Long,
    val pageCount: Int,
    val storageSource: PdfStorageSource
)

private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
    var count: Long = 0L
        private set

    override fun write(b: Int) {
        delegate.write(b)
        count++
    }

    override fun write(b: ByteArray) {
        delegate.write(b)
        count += b.size
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        delegate.write(b, off, len)
        count += len
    }

    override fun flush() {
        delegate.flush()
    }
}

object A4PdfGenerator {
    // Standard ISO 216 A4 size in PostScript points (72 DPI): 210mm x 297mm
    const val A4_WIDTH_PT = 595.28f
    const val A4_HEIGHT_PT = 841.89f

    private const val PREFS_NAME = "scanpdf_prefs"
    private const val KEY_SAF_TREE_URI = "saf_tree_uri"
    private const val RELATIVE_DOCS_SUBDIR = "Documents/ScanPDF"

    private data class EncodedJpegPage(
        val jpegBytes: ByteArray,
        val width: Int,
        val height: Int
    )

    // ---------------- SAF Folder Linking ----------------

    fun getLinkedFolderUri(context: Context): Uri? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SAF_TREE_URI, null) ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val hasPerm = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!hasPerm) return null
        val treeDoc = DocumentFile.fromTreeUri(context, uri) ?: return null
        return if (treeDoc.exists() && treeDoc.canWrite()) uri else null
    }

    fun saveLinkedFolderUri(context: Context, treeUri: Uri): Boolean {
        return try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SAF_TREE_URI, treeUri.toString())
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun initialDocumentsScanPdfUri(): Uri {
        return Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADocuments%2FScanPDF")
    }

    // ---------------- PDF Generation (Single-Copy in Documents/ScanPDF/) ----------------

    suspend fun generateA4Pdf(
        context: Context,
        pages: List<ScannedPage>,
        rawFileName: String,
        marginMode: A4MarginMode,
        qualityPreset: PdfQualityPreset,
        autoLandscape: Boolean
    ): Result<GeneratedPdf> = withContext(Dispatchers.IO) {
        runCatching {
            require(pages.isNotEmpty()) { "Chưa có trang nào để đóng gói PDF." }

            val cleanBaseName = sanitizeFileName(rawFileName).replace(Regex("(?i)\\.pdf$"), "")
            val desiredFileName = "${cleanBaseName.ifBlank { "ScanPDF_${System.currentTimeMillis()}" }}.pdf"

            val encodedPages = mutableListOf<EncodedJpegPage>()
            pages.forEachIndexed { index, scannedPage ->
                val rawBitmap = loadProcessedBitmapWithLimit(
                    context = context,
                    uri = scannedPage.uri,
                    userRotationDegrees = scannedPage.rotationDegrees,
                    cropRect = scannedPage.cropRect,
                    maxSideLimit = qualityPreset.maxSidePx
                ) ?: throw IllegalStateException("Không thể đọc ảnh trang ${index + 1}")

                val scaledBitmap = scaleDownIfNeeded(rawBitmap, qualityPreset.maxSidePx)
                val finalBitmap = if (scannedPage.filter != DocumentFilter.ORIGINAL) {
                    applyDocumentFilter(scaledBitmap, scannedPage.filter, recycleSource = true)
                } else {
                    scaledBitmap
                }

                try {
                    val jpegBytes = ByteArrayOutputStream().use { baos ->
                        val ok = finalBitmap.compress(
                            Bitmap.CompressFormat.JPEG,
                            qualityPreset.jpegQuality,
                            baos
                        )
                        check(ok) { "Không thể nén ảnh JPEG ở trang ${index + 1}" }
                        baos.toByteArray()
                    }
                    encodedPages.add(
                        EncodedJpegPage(
                            jpegBytes = jpegBytes,
                            width = finalBitmap.width,
                            height = finalBitmap.height
                        )
                    )
                } finally {
                    finalBitmap.recycle()
                }
            }

            writeSingleCopyToPublicStorage(context, desiredFileName) { outputStream ->
                writeJpegA4PdfToStream(
                    outputStream = outputStream,
                    encodedPages = encodedPages,
                    marginPt = marginMode.marginPt,
                    autoLandscape = autoLandscape
                )
            }.copy(pageCount = encodedPages.size)
        }
    }

    private fun writeJpegA4PdfToStream(
        outputStream: OutputStream,
        encodedPages: List<EncodedJpegPage>,
        marginPt: Float,
        autoLandscape: Boolean
    ) {
        val out = CountingOutputStream(outputStream)
        fun writeAscii(text: String) {
            out.write(text.toByteArray(Charsets.ISO_8859_1))
        }

        val pageCount = encodedPages.size
        val totalObjects = 2 + pageCount * 3
        val offsets = LongArray(totalObjects + 1)

        // PDF 1.4 header + binary marker
        writeAscii("%PDF-1.4\n")
        out.write(byteArrayOf(0x25, 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), 0x0A))

        // 1 0 obj: Catalog
        offsets[1] = out.count
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        // 2 0 obj: Pages
        val kids = (0 until pageCount).joinToString(" ") { "${5 + it * 3} 0 R" }
        offsets[2] = out.count
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [ $kids ] /Count $pageCount >>\nendobj\n")

        for (i in 0 until pageCount) {
            val page = encodedPages[i]
            val imgObj = 3 + i * 3
            val contentObj = 4 + i * 3
            val pageObj = 5 + i * 3

            val useLandscape = autoLandscape && page.width > page.height
            val pageW = if (useLandscape) A4_HEIGHT_PT else A4_WIDTH_PT
            val pageH = if (useLandscape) A4_WIDTH_PT else A4_HEIGHT_PT

            val contentW = (pageW - marginPt * 2f).coerceAtLeast(1f)
            val contentH = (pageH - marginPt * 2f).coerceAtLeast(1f)
            val scale = min(contentW / page.width.toFloat(), contentH / page.height.toFloat())
            val drawnW = page.width * scale
            val drawnH = page.height * scale
            val xPt = (pageW - drawnW) / 2f
            val yPt = (pageH - drawnH) / 2f

            // Image XObject (embedded JPEG stream via /DCTDecode)
            offsets[imgObj] = out.count
            writeAscii(
                "$imgObj 0 obj\n" +
                    "<< /Type /XObject /Subtype /Image /Width ${page.width} /Height ${page.height} " +
                    "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${page.jpegBytes.size} >>\n" +
                    "stream\n"
            )
            out.write(page.jpegBytes)
            writeAscii("\nendstream\nendobj\n")

            // Page content stream (ALWAYS Locale.US for PDF decimal points!)
            val streamCommands = String.format(
                Locale.US,
                "q\n1 1 1 rg\n0 0 %.2f %.2f re f\n%.3f 0 0 %.3f %.3f %.3f cm\n/Im0 Do\nQ\n",
                pageW,
                pageH,
                drawnW,
                drawnH,
                xPt,
                yPt
            )
            val streamBytes = streamCommands.toByteArray(Charsets.ISO_8859_1)

            offsets[contentObj] = out.count
            writeAscii("$contentObj 0 obj\n<< /Length ${streamBytes.size} >>\nstream\n")
            out.write(streamBytes)
            writeAscii("\nendstream\nendobj\n")

            // Page object
            val mediaBox = String.format(Locale.US, "0 0 %.2f %.2f", pageW, pageH)
            offsets[pageObj] = out.count
            writeAscii(
                "$pageObj 0 obj\n" +
                    "<< /Type /Page /Parent 2 0 R /MediaBox [ $mediaBox ] " +
                    "/Resources << /XObject << /Im0 $imgObj 0 R >> >> /Contents $contentObj 0 R >>\n" +
                    "endobj\n"
            )
        }

        val xrefOffset = out.count
        writeAscii("xref\n0 ${totalObjects + 1}\n")
        writeAscii("0000000000 65535 f \r\n")
        for (id in 1..totalObjects) {
            writeAscii(String.format(Locale.US, "%010d 00000 n \r\n", offsets[id]))
        }
        writeAscii("trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        out.flush()
    }

    private fun writeSingleCopyToPublicStorage(
        context: Context,
        desiredFileName: String,
        writer: (OutputStream) -> Unit
    ): GeneratedPdf {
        // Priority 1: Linked SAF folder (Documents/ScanPDF)
        val safTreeUri = getLinkedFolderUri(context)
        if (safTreeUri != null) {
            val treeDoc = DocumentFile.fromTreeUri(context, safTreeUri)
            if (treeDoc != null && treeDoc.canWrite()) {
                val existingNames = treeDoc.listFiles()
                    .mapNotNull { it.name?.lowercase(Locale.US) }
                    .toSet()
                val uniqueName = pickUniqueName(existingNames, desiredFileName)
                val newDoc = treeDoc.createFile("application/pdf", uniqueName)
                    ?: throw IllegalStateException("Không thể tạo file trong thư mục đã liên kết.")
                try {
                    val out = context.contentResolver.openOutputStream(newDoc.uri, "wt")
                        ?: throw IllegalStateException("Không thể ghi dữ liệu vào file PDF.")
                    out.use(writer)
                    val finalSize = queryUriSize(context, newDoc.uri)
                    return GeneratedPdf(
                        uri = newDoc.uri,
                        displayName = newDoc.name ?: uniqueName,
                        savedLocationLabel = "$RELATIVE_DOCS_SUBDIR/${newDoc.name ?: uniqueName}",
                        pageCount = 0,
                        fileSizeBytes = finalSize
                    )
                } catch (e: Exception) {
                    runCatching { newDoc.delete() }
                    throw e
                }
            }
        }

        // Priority 2: Android 10+ MediaStore (Documents/ScanPDF/)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val existingNames = queryMediaStoreNames(context)
            val uniqueName = pickUniqueName(existingNames, desiredFileName)

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, uniqueName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DOCS_SUBDIR)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val insertedUri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Không thể tạo file PDF trong $RELATIVE_DOCS_SUBDIR.")
            try {
                val out = resolver.openOutputStream(insertedUri)
                    ?: throw IllegalStateException("Không thể mở luồng ghi PDF.")
                out.use(writer)

                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(insertedUri, doneValues, null, null)

                val finalSize = queryUriSize(context, insertedUri)
                return GeneratedPdf(
                    uri = insertedUri,
                    displayName = uniqueName,
                    savedLocationLabel = "$RELATIVE_DOCS_SUBDIR/$uniqueName",
                    pageCount = 0,
                    fileSizeBytes = finalSize
                )
            } catch (e: Exception) {
                runCatching { resolver.delete(insertedUri, null, null) }
                throw e
            }
        }

        // Priority 3: Android 7-9 public Documents/ScanPDF/
        @Suppress("DEPRECATION")
        val docsDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "ScanPDF"
        ).apply { mkdirs() }
        val existingNames = docsDir.listFiles().orEmpty()
            .map { it.name.lowercase(Locale.US) }
            .toSet()
        val uniqueName = pickUniqueName(existingNames, desiredFileName)
        val destFile = File(docsDir, uniqueName)
        try {
            FileOutputStream(destFile).use(writer)
            return GeneratedPdf(
                uri = Uri.fromFile(destFile),
                displayName = destFile.name,
                savedLocationLabel = "$RELATIVE_DOCS_SUBDIR/${destFile.name}",
                pageCount = 0,
                fileSizeBytes = destFile.length()
            )
        } catch (e: Exception) {
            runCatching { destFile.delete() }
            throw e
        }
    }

    // ---------------- Legacy Internal Storage Migration ----------------

    private fun migrateLegacyInternalPdfs(context: Context) {
        val legacyDir = File(context.filesDir, "pdfs")
        if (!legacyDir.exists()) return
        val legacyFiles = legacyDir.listFiles { f ->
            f.isFile && f.extension.equals("pdf", ignoreCase = true)
        }.orEmpty()
        if (legacyFiles.isEmpty()) {
            runCatching { legacyDir.delete() }
            return
        }

        val existingNames = listExistingPublicNames(context)
        for (file in legacyFiles) {
            try {
                if (file.name.lowercase(Locale.US) !in existingNames) {
                    writeSingleCopyToPublicStorage(context, file.name) { out ->
                        file.inputStream().use { input -> input.copyTo(out) }
                    }
                }
                file.delete()
            } catch (_: Exception) {
                // Keep legacy file intact if migration fails so no data is ever lost
            }
        }
        if (legacyDir.listFiles().isNullOrEmpty()) {
            runCatching { legacyDir.delete() }
        }
    }

    private fun listExistingPublicNames(context: Context): Set<String> {
        val safUri = getLinkedFolderUri(context)
        if (safUri != null) {
            return DocumentFile.fromTreeUri(context, safUri)
                ?.listFiles()
                ?.mapNotNull { it.name?.lowercase(Locale.US) }
                ?.toSet()
                ?: emptySet()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return queryMediaStoreNames(context)
        }
        @Suppress("DEPRECATION")
        val docsDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "ScanPDF"
        )
        return docsDir.listFiles().orEmpty()
            .map { it.name.lowercase(Locale.US) }
            .toSet()
    }

    private fun queryMediaStoreNames(context: Context): Set<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptySet()
        val names = mutableSetOf<String>()
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
        val selection = "${MediaStore.MediaColumns.MIME_TYPE} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("application/pdf", "%Documents/ScanPDF%")
        runCatching {
            context.contentResolver.query(collection, projection, selection, args, null)?.use { cursor ->
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    cursor.getString(nameCol)?.let { names.add(it.lowercase(Locale.US)) }
                }
            }
        }
        return names
    }

    // ---------------- Unified History Listing, Rename & Delete ----------------

    suspend fun listSavedPdfs(context: Context): List<SavedPdfItem> = withContext(Dispatchers.IO) {
        migrateLegacyInternalPdfs(context)

        // Priority 1: SAF Tree (sees ALL files in Documents/ScanPDF even after uninstall/reinstall)
        val safUri = getLinkedFolderUri(context)
        if (safUri != null) {
            val treeDoc = DocumentFile.fromTreeUri(context, safUri)
            if (treeDoc != null && treeDoc.exists()) {
                return@withContext treeDoc.listFiles()
                    .filter { f ->
                        f.isFile && (f.name?.endsWith(".pdf", ignoreCase = true) == true ||
                            f.type == "application/pdf")
                    }
                    .sortedByDescending { it.lastModified() }
                    .map { doc ->
                        SavedPdfItem(
                            uri = doc.uri,
                            displayName = doc.name ?: "TaiLieu.pdf",
                            lastModifiedMillis = doc.lastModified(),
                            fileSizeBytes = doc.length(),
                            pageCount = readPdfPageCount(context, doc.uri),
                            storageSource = PdfStorageSource.SAF_TREE
                        )
                    }
            }
        }

        // Priority 2: Android 10+ MediaStore (Documents/ScanPDF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val items = mutableListOf<SavedPdfItem>()
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.SIZE
            )
            val selection =
                "${MediaStore.MediaColumns.MIME_TYPE} = ? AND " +
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
                    "${MediaStore.MediaColumns.IS_PENDING} = 0"
            val args = arrayOf("application/pdf", "%Documents/ScanPDF%")
            val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"

            runCatching {
                context.contentResolver.query(collection, projection, selection, args, sortOrder)?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val modCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val name = cursor.getString(nameCol) ?: "TaiLieu.pdf"
                        val modSeconds = cursor.getLong(modCol)
                        val size = cursor.getLong(sizeCol)
                        val itemUri = ContentUris.withAppendedId(collection, id)
                        items.add(
                            SavedPdfItem(
                                uri = itemUri,
                                displayName = name,
                                lastModifiedMillis = modSeconds * 1000L,
                                fileSizeBytes = if (size > 0) size else queryUriSize(context, itemUri),
                                pageCount = readPdfPageCount(context, itemUri),
                                storageSource = PdfStorageSource.MEDIA_STORE
                            )
                        )
                    }
                }
            }
            return@withContext items
        }

        // Priority 3: Android 7-9 public Documents/ScanPDF
        @Suppress("DEPRECATION")
        val docsDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "ScanPDF"
        )
        val files = docsDir.listFiles { f ->
            f.isFile && f.extension.equals("pdf", ignoreCase = true)
        } ?: return@withContext emptyList()

        files.sortedByDescending { it.lastModified() }.map { file ->
            val fileUri = Uri.fromFile(file)
            SavedPdfItem(
                uri = fileUri,
                displayName = file.name,
                lastModifiedMillis = file.lastModified(),
                fileSizeBytes = file.length(),
                pageCount = readPdfPageCount(context, fileUri),
                storageSource = PdfStorageSource.LEGACY_PUBLIC_FILE
            )
        }
    }

    suspend fun renameSavedPdf(
        context: Context,
        item: SavedPdfItem,
        newRawName: String
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = sanitizeFileName(newRawName).replace(Regex("(?i)\\.pdf$"), "")
            require(clean.isNotBlank()) { "Tên file không hợp lệ." }
            val desiredName = "$clean.pdf"
            if (item.displayName.equals(desiredName, ignoreCase = true)) {
                return@runCatching item.uri
            }

            when (item.storageSource) {
                PdfStorageSource.SAF_TREE -> {
                    val doc = DocumentFile.fromSingleUri(context, item.uri)
                        ?: throw IllegalStateException("Không tìm thấy file để đổi tên.")
                    val ok = doc.renameTo(desiredName)
                    check(ok) { "Không thể đổi tên file (có thể trùng tên)." }
                    doc.uri
                }
                PdfStorageSource.MEDIA_STORE -> {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, desiredName)
                    }
                    val updated = context.contentResolver.update(item.uri, values, null, null)
                    check(updated > 0) { "Không thể đổi tên file." }
                    item.uri
                }
                PdfStorageSource.LEGACY_PUBLIC_FILE -> {
                    val path = item.uri.path ?: throw IllegalStateException("Đường dẫn file không hợp lệ.")
                    val src = File(path)
                    val dest = File(src.parentFile ?: src, desiredName)
                    check(!dest.exists()) { "Tên file đã tồn tại." }
                    check(src.renameTo(dest)) { "Không thể đổi tên file." }
                    Uri.fromFile(dest)
                }
            }
        }
    }

    suspend fun deleteSavedPdfs(
        context: Context,
        items: List<SavedPdfItem>
    ): Int = withContext(Dispatchers.IO) {
        var deletedCount = 0
        for (item in items) {
            val ok = runCatching {
                when (item.storageSource) {
                    PdfStorageSource.SAF_TREE -> {
                        DocumentFile.fromSingleUri(context, item.uri)?.delete() == true
                    }
                    PdfStorageSource.MEDIA_STORE -> {
                        context.contentResolver.delete(item.uri, null, null) > 0
                    }
                    PdfStorageSource.LEGACY_PUBLIC_FILE -> {
                        item.uri.path?.let { File(it).delete() } == true
                    }
                }
            }.getOrDefault(false)
            if (ok) deletedCount++
        }
        deletedCount
    }

    // ---------------- Temp Camera Capture Cleanup ----------------

    suspend fun cleanupTempScans(context: Context, keepUris: Set<Uri>) = withContext(Dispatchers.IO) {
        runCatching {
            val scansDir = File(context.cacheDir, "scans")
            if (!scansDir.exists()) return@runCatching
            val authority = "${context.packageName}.fileprovider"
            val files = scansDir.listFiles().orEmpty()
            for (file in files) {
                val uri = runCatching {
                    FileProvider.getUriForFile(context, authority, file)
                }.getOrNull()
                if (uri == null || uri !in keepUris) {
                    file.delete()
                }
            }
        }
    }

    // ---------------- PDF Rendering via Uri ----------------

    private fun readPdfPageCount(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer -> renderer.pageCount }
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    suspend fun renderFirstPageThumbnail(
        context: Context,
        uri: Uri,
        targetWidth: Int = 360
    ): Bitmap? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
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

    suspend fun renderPdfPreviewPages(
        context: Context,
        uri: Uri,
        maxPages: Int = 20
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        val bitmaps = mutableListOf<Bitmap>()
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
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

    // ---------------- Image Loading & Filters ----------------

    suspend fun loadCardThumbnailBitmap(
        context: Context,
        page: ScannedPage,
        maxSidePx: Int = 700
    ): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val raw = loadProcessedBitmapWithLimit(
                context = context,
                uri = page.uri,
                userRotationDegrees = page.rotationDegrees,
                cropRect = page.cropRect,
                maxSideLimit = maxSidePx
            ) ?: return@runCatching null
            if (page.filter != DocumentFilter.ORIGINAL) {
                applyDocumentFilter(raw, page.filter, recycleSource = true)
            } else {
                raw
            }
        }.getOrNull()
    }

    /**
     * Zero-halo Local Illumination Normalization (Morphological Closing: Dilate -> Erode -> Blur)
     * + deeper black point LUT + 3-row Unsharp Mask for razor-sharp text on pure white paper.
     */
    fun applyDocumentFilter(
        source: Bitmap,
        filter: DocumentFilter,
        recycleSource: Boolean = true
    ): Bitmap {
        if (filter == DocumentFilter.ORIGINAL) return source

        val w = source.width
        val h = source.height
        val longest = max(w, h).coerceAtLeast(1)

        // 1. Estimate smooth local illumination background at 144px max side
        val bgScale = 144f / longest.toFloat()
        val bgW = (w * bgScale).roundToInt().coerceIn(min(16, w), w)
        val bgH = (h * bgScale).roundToInt().coerceIn(min(16, h), h)

        val downscaled = Bitmap.createScaledBitmap(source, bgW, bgH, true)
        val rawSmall = IntArray(bgW * bgH)
        downscaled.getPixels(rawSmall, 0, bgW, 0, 0, bgW, bgH)
        if (downscaled !== source) {
            downscaled.recycle()
        }

        // Pass 1: 3x3 per-channel maximum (dilation erases dark ink, lines, and stamps)
        val dilated = IntArray(bgW * bgH)
        for (y in 0 until bgH) {
            val y0 = (y - 1).coerceAtLeast(0)
            val y1 = (y + 1).coerceAtMost(bgH - 1)
            for (x in 0 until bgW) {
                val x0 = (x - 1).coerceAtLeast(0)
                val x1 = (x + 1).coerceAtMost(bgW - 1)
                var maxR = 0
                var maxG = 0
                var maxB = 0
                for (ny in y0..y1) {
                    val rowOff = ny * bgW
                    for (nx in x0..x1) {
                        val c = rawSmall[rowOff + nx]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        if (r > maxR) maxR = r
                        if (g > maxG) maxG = g
                        if (b > maxB) maxB = b
                    }
                }
                dilated[y * bgW + x] = Color.rgb(maxR, maxG, maxB)
            }
        }

        // Pass 2: 3x3 per-channel minimum (erosion closes back to exact shadow boundary -> ZERO HALO!)
        val eroded = IntArray(bgW * bgH)
        for (y in 0 until bgH) {
            val y0 = (y - 1).coerceAtLeast(0)
            val y1 = (y + 1).coerceAtMost(bgH - 1)
            for (x in 0 until bgW) {
                val x0 = (x - 1).coerceAtLeast(0)
                val x1 = (x + 1).coerceAtMost(bgW - 1)
                var minR = 255
                var minG = 255
                var minB = 255
                for (ny in y0..y1) {
                    val rowOff = ny * bgW
                    for (nx in x0..x1) {
                        val c = dilated[rowOff + nx]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        if (r < minR) minR = r
                        if (g < minG) minG = g
                        if (b < minB) minB = b
                    }
                }
                eroded[y * bgW + x] = Color.rgb(minR, minG, minB)
            }
        }

        // Pass 3: 3x3 box blur for smooth lighting transitions
        val smoothed = IntArray(bgW * bgH)
        for (y in 0 until bgH) {
            val y0 = (y - 1).coerceAtLeast(0)
            val y1 = (y + 1).coerceAtMost(bgH - 1)
            for (x in 0 until bgW) {
                val x0 = (x - 1).coerceAtLeast(0)
                val x1 = (x + 1).coerceAtMost(bgW - 1)
                var sumR = 0
                var sumG = 0
                var sumB = 0
                var cnt = 0
                for (ny in y0..y1) {
                    val rowOff = ny * bgW
                    for (nx in x0..x1) {
                        val c = eroded[rowOff + nx]
                        sumR += (c shr 16) and 0xFF
                        sumG += (c shr 8) and 0xFF
                        sumB += c and 0xFF
                        cnt++
                    }
                }
                smoothed[y * bgW + x] = Color.rgb(sumR / cnt, sumG / cnt, sumB / cnt)
            }
        }

        val bgSmall = Bitmap.createBitmap(bgW, bgH, Bitmap.Config.ARGB_8888)
        bgSmall.setPixels(smoothed, 0, bgW, 0, 0, bgW, bgH)
        val bgFull = Bitmap.createScaledBitmap(bgSmall, w, h, true)
        if (bgFull !== bgSmall) {
            bgSmall.recycle()
        }

        // 2. Precompute deeper black-point tone-curve LUT
        val lut = IntArray(256)
        when (filter) {
            DocumentFilter.ENHANCED -> {
                for (v in 0..255) {
                    lut[v] = when {
                        v >= 224 -> 255
                        v <= 52 -> 0
                        else -> {
                            val t = (v - 52f) / 172f
                            (t.pow(1.22f) * 255f).roundToInt().coerceIn(0, 255)
                        }
                    }
                }
            }
            DocumentFilter.BLACK_AND_WHITE -> {
                for (v in 0..255) {
                    lut[v] = when {
                        v >= 210 -> 255
                        v <= 72 -> 0
                        else -> {
                            val t = (v - 72f) / 138f
                            (t.pow(1.30f) * 255f).roundToInt().coerceIn(0, 255)
                        }
                    }
                }
            }
            DocumentFilter.ORIGINAL -> Unit
        }

        // 3. Divide source pixels by local illumination background in 128-row bands
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val bandHeight = 128
        val srcRow = IntArray(w * min(bandHeight, h))
        val bgRow = IntArray(w * min(bandHeight, h))
        val isBw = filter == DocumentFilter.BLACK_AND_WHITE

        var y = 0
        while (y < h) {
            val rows = min(bandHeight, h - y)
            val count = w * rows
            source.getPixels(srcRow, 0, w, 0, y, w, rows)
            bgFull.getPixels(bgRow, 0, w, 0, y, w, rows)

            for (i in 0 until count) {
                val sc = srcRow[i]
                val bc = bgRow[i]
                val r = (sc shr 16) and 0xFF
                val g = (sc shr 8) and 0xFF
                val b = sc and 0xFF

                val br = max((bc shr 16) and 0xFF, 44)
                val bg = max((bc shr 8) and 0xFF, 44)
                val bb = max(bc and 0xFF, 44)

                val nr = (r * 255 / br).coerceAtMost(255)
                val ng = (g * 255 / bg).coerceAtMost(255)
                val nb = (b * 255 / bb).coerceAtMost(255)

                srcRow[i] = if (isBw) {
                    val gray = (nr * 299 + ng * 587 + nb * 114) / 1000
                    val v = lut[gray]
                    (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                } else {
                    (0xFF shl 24) or (lut[nr] shl 16) or (lut[ng] shl 8) or lut[nb]
                }
            }
            out.setPixels(srcRow, 0, w, 0, y, w, rows)
            y += rows
        }

        bgFull.recycle()
        if (recycleSource) {
            source.recycle()
        }

        // 4. Lightweight 3-row Unsharp Mask for razor-sharp Vietnamese text strokes
        applyTextUnsharpInPlace(out)
        return out
    }

    private fun applyTextUnsharpInPlace(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3) return

        var prevRow = IntArray(w)
        var currRow = IntArray(w)
        var nextRow = IntArray(w)
        val outRow = IntArray(w)

        bitmap.getPixels(prevRow, 0, w, 0, 0, w, 1)
        bitmap.getPixels(currRow, 0, w, 0, 1, w, 1)

        for (y in 1 until h - 1) {
            bitmap.getPixels(nextRow, 0, w, 0, y + 1, w, 1)
            outRow[0] = currRow[0]
            outRow[w - 1] = currRow[w - 1]

            for (x in 1 until w - 1) {
                val c = currRow[x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF

                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (dx in -1..1) {
                    val p0 = prevRow[x + dx]
                    val p1 = currRow[x + dx]
                    val p2 = nextRow[x + dx]
                    sumR += ((p0 shr 16) and 0xFF) + ((p1 shr 16) and 0xFF) + ((p2 shr 16) and 0xFF)
                    sumG += ((p0 shr 8) and 0xFF) + ((p1 shr 8) and 0xFF) + ((p2 shr 8) and 0xFF)
                    sumB += (p0 and 0xFF) + (p1 and 0xFF) + (p2 and 0xFF)
                }

                val dr = r - (sumR / 9)
                val dg = g - (sumG / 9)
                val db = b - (sumB / 9)

                val nr = if (abs(dr) >= 4) (r + (dr * 55) / 100).coerceIn(0, 255) else r
                val ng = if (abs(dg) >= 4) (g + (dg * 55) / 100).coerceIn(0, 255) else g
                val nb = if (abs(db) >= 4) (b + (db * 55) / 100).coerceIn(0, 255) else b
                outRow[x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }

            bitmap.setPixels(outRow, 0, w, 0, y, w, 1)

            // Rotate row buffers without copying
            val recycled = prevRow
            prevRow = currRow
            currRow = nextRow
            nextRow = recycled
        }
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxSidePx: Int): Bitmap {
        val longest = max(source.width, source.height)
        if (longest <= maxSidePx) return source
        val scale = maxSidePx.toFloat() / longest.toFloat()
        val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
        if (scaled !== source) {
            source.recycle()
        }
        return scaled
    }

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
        while (maxSide / (sampleSize * 2) >= maxSideLimit) {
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

        // Lossless 1:1 pixel crop (no projective resampling blur)
        val x = (cropRect.left.coerceIn(0f, 0.95f) * oriented.width).roundToInt()
        val y = (cropRect.top.coerceIn(0f, 0.95f) * oriented.height).roundToInt()
        val right = (cropRect.right.coerceIn(cropRect.left + 0.05f, 1f) * oriented.width).roundToInt()
        val bottom = (cropRect.bottom.coerceIn(cropRect.top + 0.05f, 1f) * oriented.height).roundToInt()
        val cw = (right - x).coerceIn(1, oriented.width - x)
        val ch = (bottom - y).coerceIn(1, oriented.height - y)

        val cropped = Bitmap.createBitmap(oriented, x, y, cw, ch)
        if (cropped !== oriented) oriented.recycle()
        return cropped
    }

    private fun queryUriSize(context: Context, uri: Uri): Long {
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize.coerceAtLeast(0L) } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    private fun pickUniqueName(existingLowercase: Set<String>, desiredName: String): String {
        if (desiredName.lowercase(Locale.US) !in existingLowercase) return desiredName
        val base = desiredName.replace(Regex("(?i)\\.pdf$"), "")
        var counter = 1
        var candidate = "${base}_$counter.pdf"
        while (candidate.lowercase(Locale.US) in existingLowercase) {
            counter++
            candidate = "${base}_$counter.pdf"
        }
        return candidate
    }

    private fun sanitizeFileName(raw: String): String {
        val trimmed = raw.trim().ifEmpty { "ScanPDF_${System.currentTimeMillis()}" }
        return trimmed.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    }
}
