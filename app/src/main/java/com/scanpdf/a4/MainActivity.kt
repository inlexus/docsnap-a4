package com.scanpdf.a4

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.scanpdf.a4.ui.MainScreen
import com.scanpdf.a4.ui.ScanPdfViewModel
import com.scanpdf.a4.ui.theme.ScanPdfTheme
import java.io.File

class MainActivity : ComponentActivity() {
    private val viewModel: ScanPdfViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val scannerOptions = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(50)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        val scannerClient = GmsDocumentScanning.getClient(scannerOptions)

        setContent {
            ScanPdfTheme {
                val uiState by viewModel.uiState.collectAsState()
                var pendingCameraUriString by rememberSaveable { mutableStateOf<String?>(null) }

                LaunchedEffect(Unit) {
                    viewModel.refreshSavedPdfs(this@MainActivity)
                }

                val cameraLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.TakePicture()
                ) { success ->
                    val capturedUri = pendingCameraUriString?.let(Uri::parse)
                    pendingCameraUriString = null
                    if (success && capturedUri != null) {
                        viewModel.addHighResCapturedPages(this@MainActivity, listOf(capturedUri))
                    }
                }

                val scannerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartIntentSenderForResult()
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK) {
                        val scanningResult =
                            GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                        val uris = scanningResult?.pages?.map { it.imageUri }.orEmpty()
                        viewModel.addPages(uris)
                    }
                }

                val galleryLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50)
                ) { uris ->
                    viewModel.addHighResCapturedPages(this@MainActivity, uris)
                }

                MainScreen(
                    uiState = uiState,
                    onSelectTab = { tab -> viewModel.selectTab(tab, this@MainActivity) },
                    onHighResCameraClick = {
                        val uri = createTempCaptureUri()
                        pendingCameraUriString = uri.toString()
                        cameraLauncher.launch(uri)
                    },
                    onScanDocumentClick = {
                        scannerClient.getStartScanIntent(this@MainActivity)
                            .addOnSuccessListener { intentSender ->
                                scannerLauncher.launch(
                                    IntentSenderRequest.Builder(intentSender).build()
                                )
                            }
                            .addOnFailureListener { e ->
                                viewModel.showError(
                                    e.localizedMessage
                                        ?: "Không thể mở trình quét tài liệu (cần Google Play Services)."
                                )
                            }
                    },
                    onPickImagesClick = {
                        galleryLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onRemovePage = viewModel::removePage,
                    onMovePage = viewModel::movePage,
                    onRotatePage = viewModel::rotatePage,
                    onEditPage = viewModel::openPageEditor,
                    onDismissPageEditor = viewModel::dismissPageEditor,
                    onSavePageEdit = viewModel::updatePageCropAndFilter,
                    onClearAll = viewModel::clearAllPages,
                    onOpenExportSheet = viewModel::openExportSheet,
                    onDismissExportSheet = viewModel::dismissExportSheet,
                    onFileNameChange = viewModel::updateFileName,
                    onMarginModeChange = viewModel::updateMarginMode,
                    onAutoLandscapeChange = viewModel::updateAutoLandscape,
                    onGeneratePdfClick = { viewModel.generatePdf(this@MainActivity) },
                    onPreviewSavedPdf = viewModel::previewSavedPdf,
                    onRenameSavedPdf = { file, newName ->
                        viewModel.renameSavedPdf(this@MainActivity, file, newName)
                    },
                    onDeleteSavedPdf = { file -> viewModel.deleteSavedPdf(this@MainActivity, file) },
                    onDismissError = viewModel::dismissError,
                    onDismissGeneratedPdf = viewModel::dismissGeneratedPdf,
                    onSharePdf = ::sharePdfFile,
                    onOpenPdf = ::openPdfFile
                )
            }
        }
    }

    private fun createTempCaptureUri(): Uri {
        val scansDir = File(cacheDir, "scans").apply { mkdirs() }
        val photoFile = File(scansDir, "capture_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            photoFile
        )
    }

    private fun sharePdfFile(file: File) {
        val uri = FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Chia sẻ file PDF A4"))
    }

    private fun openPdfFile(file: File) {
        val uri = FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/pdf")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, "Mở bằng ứng dụng PDF"))
        } catch (_: Exception) {
            viewModel.showError("Không tìm thấy ứng dụng đọc PDF trên thiết bị.")
        }
    }
}
