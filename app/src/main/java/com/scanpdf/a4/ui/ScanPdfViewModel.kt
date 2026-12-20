package com.scanpdf.a4.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scanpdf.a4.model.DocumentFilter
import com.scanpdf.a4.model.NormalizedQuad
import com.scanpdf.a4.model.ScannedPage
import com.scanpdf.a4.pdf.A4MarginMode
import com.scanpdf.a4.pdf.A4PdfGenerator
import com.scanpdf.a4.pdf.DocumentAutoCropper
import com.scanpdf.a4.pdf.GeneratedPdf
import com.scanpdf.a4.pdf.PdfQualityPreset
import com.scanpdf.a4.pdf.SavedPdfItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    val qualityPreset: PdfQualityPreset = PdfQualityPreset.STANDARD,
    val autoLandscape: Boolean = false,
    val showExportSheet: Boolean = false,
    val isGenerating: Boolean = false,
    val generatedPdf: GeneratedPdf? = null,
    val previewBitmaps: List<Bitmap> = emptyList(),
    val isLoadingPreview: Boolean = false,
    val savedPdfs: List<SavedPdfItem> = emptyList(),
    val isSafFolderLinked: Boolean = false,
    val isSelectionMode: Boolean = false,
    val selectedPdfUris: Set<Uri> = emptySet(),
    val editingPageId: String? = null,
    val errorMessage: String? = null,
    val infoMessage: String? = null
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
        _uiState.update {
            it.copy(
                currentTab = tab,
                isSelectionMode = if (tab == MainTab.HISTORY) it.isSelectionMode else false,
                selectedPdfUris = if (tab == MainTab.HISTORY) it.selectedPdfUris else emptySet()
            )
        }
        if (tab == MainTab.HISTORY) {
            refreshSavedPdfs(context)
        }
    }

    fun refreshSavedPdfs(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val linked = A4PdfGenerator.getLinkedFolderUri(appContext) != null
            val list = A4PdfGenerator.listSavedPdfs(appContext)
            _uiState.update { state ->
                val validSelection = state.selectedPdfUris.intersect(list.map { it.uri }.toSet())
                state.copy(
                    savedPdfs = list,
                    isSafFolderLinked = linked,
                    selectedPdfUris = validSelection,
                    isSelectionMode = if (list.isEmpty()) false else state.isSelectionMode
                )
            }
        }
    }

    fun onSafFolderLinked(context: Context, treeUri: Uri) {
        val appContext = context.applicationContext
        val ok = A4PdfGenerator.saveLinkedFolderUri(appContext, treeUri)
        if (ok) {
            refreshSavedPdfs(appContext)
            _uiState.update { it.copy(infoMessage = "Đã liên kết thư mục Documents/ScanPDF") }
        } else {
            showError("Không thể lưu quyền truy cập thư mục đã chọn.")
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
                val autoQuad = DocumentAutoCropper.detectDocumentQuad(appContext, uri)
                ScannedPage(
                    uri = uri,
                    cropQuad = autoQuad,
                    filter = DocumentFilter.ENHANCED
                )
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

    fun removePage(context: Context, id: String) {
        var remainingUris: Set<Uri> = emptySet()
        _uiState.update { state ->
            val updated = state.pages.filterNot { it.id == id }
            remainingUris = updated.map { it.uri }.toSet()
            state.copy(pages = updated)
        }
        val appContext = context.applicationContext
        viewModelScope.launch {
            A4PdfGenerator.cleanupTempScans(appContext, remainingUris)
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
                            cropQuad = page.cropQuad.rotated90Clockwise()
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
        cropQuad: NormalizedQuad,
        filter: DocumentFilter,
        rotationDegrees: Int
    ) {
        _uiState.update { state ->
            state.copy(
                pages = state.pages.map { page ->
                    if (page.id == id) {
                        page.copy(
                            cropQuad = cropQuad,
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

    fun clearAllPages(context: Context) {
        _uiState.update {
            it.copy(
                pages = emptyList(),
                fileName = ScanPdfUiState.defaultPdfName(),
                showExportSheet = false,
                errorMessage = null
            )
        }
        val appContext = context.applicationContext
        viewModelScope.launch {
            A4PdfGenerator.cleanupTempScans(appContext, emptySet())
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

    fun updateQualityPreset(preset: PdfQualityPreset) {
        _uiState.update { it.copy(qualityPreset = preset) }
    }

    fun updateAutoLandscape(enabled: Boolean) {
        _uiState.update { it.copy(autoLandscape = enabled) }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun dismissInfo() {
        _uiState.update { it.copy(infoMessage = null) }
    }

    fun showError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun dismissGeneratedPdf() {
        _uiState.update { state ->
            state.copy(generatedPdf = null, previewBitmaps = emptyList(), isLoadingPreview = false)
        }
    }

    // ---------------- Multi-select & Bulk Delete ----------------

    fun toggleSelectionMode() {
        _uiState.update { state ->
            val next = !state.isSelectionMode
            state.copy(
                isSelectionMode = next,
                selectedPdfUris = if (next) state.selectedPdfUris else emptySet()
            )
        }
    }

    fun togglePdfSelection(uri: Uri) {
        _uiState.update { state ->
            val updated = if (uri in state.selectedPdfUris) {
                state.selectedPdfUris - uri
            } else {
                state.selectedPdfUris + uri
            }
            state.copy(
                isSelectionMode = true,
                selectedPdfUris = updated
            )
        }
    }

    fun selectAllPdfs() {
        _uiState.update { state ->
            val allUris = state.savedPdfs.map { it.uri }.toSet()
            val allSelected = allUris.isNotEmpty() && state.selectedPdfUris.size == allUris.size
            state.copy(
                isSelectionMode = true,
                selectedPdfUris = if (allSelected) emptySet() else allUris
            )
        }
    }

    fun deleteSavedPdf(context: Context, item: SavedPdfItem) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val count = A4PdfGenerator.deleteSavedPdfs(appContext, listOf(item))
            refreshSavedPdfs(appContext)
            if (count > 0) {
                _uiState.update { it.copy(infoMessage = "Đã xóa ${item.displayName}") }
            } else {
                showError("Không thể xóa file (có thể cần liên kết thư mục Documents/ScanPDF).")
            }
        }
    }

    fun deleteSelectedPdfs(context: Context) {
        val state = _uiState.value
        val targets = state.savedPdfs.filter { it.uri in state.selectedPdfUris }
        if (targets.isEmpty()) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            val count = A4PdfGenerator.deleteSavedPdfs(appContext, targets)
            _uiState.update {
                it.copy(
                    isSelectionMode = false,
                    selectedPdfUris = emptySet(),
                    infoMessage = "Đã xóa $count/${targets.size} file PDF"
                )
            }
            refreshSavedPdfs(appContext)
        }
    }

    fun deleteAllPdfs(context: Context) {
        val targets = _uiState.value.savedPdfs
        if (targets.isEmpty()) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            val count = A4PdfGenerator.deleteSavedPdfs(appContext, targets)
            _uiState.update {
                it.copy(
                    isSelectionMode = false,
                    selectedPdfUris = emptySet(),
                    infoMessage = "Đã xóa $count/${targets.size} file PDF"
                )
            }
            refreshSavedPdfs(appContext)
        }
    }

    fun previewSavedPdf(context: Context, item: SavedPdfItem) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isLoadingPreview = true,
                    generatedPdf = GeneratedPdf(
                        uri = item.uri,
                        displayName = item.displayName,
                        savedLocationLabel = "Documents/ScanPDF/${item.displayName}",
                        pageCount = item.pageCount,
                        fileSizeBytes = item.fileSizeBytes
                    ),
                    previewBitmaps = emptyList()
                )
            }
            val previews = A4PdfGenerator.renderPdfPreviewPages(appContext, item.uri)
            _uiState.update { it.copy(isLoadingPreview = false, previewBitmaps = previews) }
        }
    }

    fun renameSavedPdf(context: Context, item: SavedPdfItem, newName: String) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            A4PdfGenerator.renameSavedPdf(appContext, item, newName)
                .onSuccess {
                    refreshSavedPdfs(appContext)
                    _uiState.update { it.copy(infoMessage = "Đã đổi tên file PDF") }
                }
                .onFailure { e -> showError(e.localizedMessage ?: "Không thể đổi tên file PDF.") }
        }
    }

    fun generatePdf(context: Context) {
        val snapshot = _uiState.value
        if (snapshot.pages.isEmpty() || snapshot.isGenerating) return
        val appContext = context.applicationContext

        viewModelScope.launch {
            _uiState.update { it.copy(isGenerating = true, errorMessage = null) }
            val result = A4PdfGenerator.generateA4Pdf(
                context = appContext,
                pages = snapshot.pages,
                rawFileName = snapshot.fileName,
                marginMode = snapshot.marginMode,
                qualityPreset = snapshot.qualityPreset,
                autoLandscape = snapshot.autoLandscape
            )

            result.fold(
                onSuccess = { generated ->
                    val previews = A4PdfGenerator.renderPdfPreviewPages(appContext, generated.uri)
                    val updatedList = A4PdfGenerator.listSavedPdfs(appContext)
                    val linked = A4PdfGenerator.getLinkedFolderUri(appContext) != null
                    _uiState.update {
                        it.copy(
                            isGenerating = false,
                            showExportSheet = false,
                            generatedPdf = generated,
                            previewBitmaps = previews,
                            savedPdfs = updatedList,
                            isSafFolderLinked = linked,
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
