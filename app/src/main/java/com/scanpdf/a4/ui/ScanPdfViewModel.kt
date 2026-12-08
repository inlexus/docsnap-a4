package com.scanpdf.a4.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scanpdf.a4.model.DocumentFilter
import com.scanpdf.a4.model.NormalizedCropRect
import com.scanpdf.a4.model.ScannedPage
import com.scanpdf.a4.pdf.A4MarginMode
import com.scanpdf.a4.pdf.A4PdfGenerator
import com.scanpdf.a4.pdf.DocumentAutoCropper
import com.scanpdf.a4.pdf.GeneratedPdf
import com.scanpdf.a4.pdf.SavedPdfItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class MainTab {
    SCANNER,
    HISTORY
}

data class ScanPdfUiState(
    val currentTab: MainTab = MainTab.SCANNER,
    val pages: List<ScannedPage> = emptyList(),
    val fileName: String = defaultPdfName(),
    val marginMode: A4MarginMode = A4MarginMode.WITH_MARGIN,
    val autoLandscape: Boolean = false,
    val showExportSheet: Boolean = false,
    val isGenerating: Boolean = false,
    val generatedPdf: GeneratedPdf? = null,
    val previewBitmaps: List<Bitmap> = emptyList(),
    val isLoadingPreview: Boolean = false,
    val savedPdfs: List<SavedPdfItem> = emptyList(),
    val editingPageId: String? = null,
    val errorMessage: String? = null
) {
    companion object {
        fun defaultPdfName(): String {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            return "TaiLieu_$stamp"
        }
    }
}

class ScanPdfViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(ScanPdfUiState())
    val uiState: StateFlow<ScanPdfUiState> = _uiState.asStateFlow()

    fun selectTab(tab: MainTab, context: Context) {
        _uiState.update { it.copy(currentTab = tab) }
        if (tab == MainTab.HISTORY) {
            refreshSavedPdfs(context)
        }
    }

    fun refreshSavedPdfs(context: Context) {
        viewModelScope.launch {
            val list = A4PdfGenerator.listSavedPdfs(context.applicationContext)
            _uiState.update { it.copy(savedPdfs = list) }
        }
    }

    fun addPages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                currentTab = MainTab.SCANNER,
                pages = state.pages + uris.map { ScannedPage(uri = it) },
                errorMessage = null
            )
        }
    }

    fun addHighResCapturedPages(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            val newPages = uris.map { uri ->
                val autoCrop = DocumentAutoCropper.detectDocumentBounds(appContext, uri)
                ScannedPage(uri = uri, cropRect = autoCrop)
            }
            _uiState.update { state ->
                state.copy(
                    currentTab = MainTab.SCANNER,
                    pages = state.pages + newPages,
                    errorMessage = null
                )
            }
        }
    }

    fun removePage(id: String) {
        _uiState.update { state ->
            state.copy(pages = state.pages.filterNot { it.id == id })
        }
    }

    fun movePage(index: Int, delta: Int) {
        _uiState.update { state ->
            val target = index + delta
            if (index !in state.pages.indices || target !in state.pages.indices) {
                return@update state
            }
            val mutable = state.pages.toMutableList()
            val item = mutable.removeAt(index)
            mutable.add(target, item)
            state.copy(pages = mutable)
        }
    }

    fun rotatePage(id: String) {
        _uiState.update { state ->
            state.copy(
                pages = state.pages.map { page ->
                    if (page.id == id) {
                        page.copy(
                            rotationDegrees = (page.rotationDegrees + 90) % 360,
                            cropRect = page.cropRect.rotated90Clockwise()
                        )
                    } else {
                        page
                    }
                }
            )
        }
    }

    fun openPageEditor(id: String) {
        _uiState.update { it.copy(editingPageId = id) }
    }

    fun dismissPageEditor() {
        _uiState.update { it.copy(editingPageId = null) }
    }

    fun updatePageCropAndFilter(
        id: String,
        cropRect: NormalizedCropRect,
        filter: DocumentFilter,
        rotationDegrees: Int
    ) {
        _uiState.update { state ->
            state.copy(
                pages = state.pages.map { page ->
                    if (page.id == id) {
                        page.copy(
                            cropRect = cropRect,
                            filter = filter,
                            rotationDegrees = rotationDegrees
                        )
                    } else {
                        page
                    }
                },
                editingPageId = null
            )
        }
    }

    fun clearAllPages() {
        _uiState.update {
            it.copy(
                pages = emptyList(),
                fileName = ScanPdfUiState.defaultPdfName(),
                showExportSheet = false,
                errorMessage = null
            )
        }
    }

    fun openExportSheet() {
        _uiState.update {
            it.copy(
                showExportSheet = true,
                fileName = it.fileName.ifBlank { ScanPdfUiState.defaultPdfName() }
            )
        }
    }

    fun dismissExportSheet() {
        if (!_uiState.value.isGenerating) {
            _uiState.update { it.copy(showExportSheet = false) }
        }
    }

    fun updateFileName(value: String) {
        _uiState.update { it.copy(fileName = value) }
    }

    fun updateMarginMode(mode: A4MarginMode) {
        _uiState.update { it.copy(marginMode = mode) }
    }

    fun updateAutoLandscape(enabled: Boolean) {
        _uiState.update { it.copy(autoLandscape = enabled) }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun showError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun dismissGeneratedPdf() {
        _uiState.update { state ->
            state.copy(generatedPdf = null, previewBitmaps = emptyList(), isLoadingPreview = false)
        }
    }

    fun previewSavedPdf(item: SavedPdfItem) {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isLoadingPreview = true,
                    generatedPdf = GeneratedPdf(
                        file = item.file,
                        displayName = item.displayName,
                        savedLocationLabel = "Documents/ScanPDF/${item.displayName}",
                        publicUri = null,
                        pageCount = item.pageCount,
                        fileSizeBytes = item.fileSizeBytes
                    ),
                    previewBitmaps = emptyList()
                )
            }
            val previews = A4PdfGenerator.renderPdfPreviewPages(item.file)
            _uiState.update { it.copy(isLoadingPreview = false, previewBitmaps = previews) }
        }
    }

    fun deleteSavedPdf(context: Context, file: File) {
        viewModelScope.launch {
            A4PdfGenerator.deleteSavedPdf(file)
            refreshSavedPdfs(context)
        }
    }

    fun renameSavedPdf(context: Context, file: File, newName: String) {
        viewModelScope.launch {
            A4PdfGenerator.renameSavedPdf(file, newName)
                .onSuccess { refreshSavedPdfs(context) }
                .onFailure { e -> showError(e.localizedMessage ?: "Không thể đổi tên file PDF.") }
        }
    }

    fun generatePdf(context: Context) {
        val snapshot = _uiState.value
        if (snapshot.pages.isEmpty() || snapshot.isGenerating) return

        viewModelScope.launch {
            _uiState.update { it.copy(isGenerating = true, errorMessage = null) }
            val result = A4PdfGenerator.generateA4Pdf(
                context = context.applicationContext,
                pages = snapshot.pages,
                rawFileName = snapshot.fileName,
                marginMode = snapshot.marginMode,
                autoLandscape = snapshot.autoLandscape
            )

            result.fold(
                onSuccess = { generated ->
                    val previews = A4PdfGenerator.renderPdfPreviewPages(generated.file)
                    val updatedList = A4PdfGenerator.listSavedPdfs(context.applicationContext)
                    _uiState.update {
                        it.copy(
                            isGenerating = false,
                            showExportSheet = false,
                            generatedPdf = generated,
                            previewBitmaps = previews,
                            savedPdfs = updatedList,
                            fileName = ScanPdfUiState.defaultPdfName()
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isGenerating = false,
                            errorMessage = error.localizedMessage ?: "Lỗi khi tạo file PDF A4"
                        )
                    }
                }
            )
        }
    }
}
