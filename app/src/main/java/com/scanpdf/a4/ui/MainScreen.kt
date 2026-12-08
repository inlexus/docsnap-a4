package com.scanpdf.a4.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scanpdf.a4.model.DocumentFilter
import com.scanpdf.a4.model.NormalizedCropRect
import com.scanpdf.a4.model.ScannedPage
import com.scanpdf.a4.pdf.A4MarginMode
import com.scanpdf.a4.pdf.A4PdfGenerator
import com.scanpdf.a4.pdf.GeneratedPdf
import com.scanpdf.a4.pdf.SavedPdfItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    uiState: ScanPdfUiState,
    onSelectTab: (MainTab) -> Unit,
    onHighResCameraClick: () -> Unit,
    onScanDocumentClick: () -> Unit,
    onPickImagesClick: () -> Unit,
    onRemovePage: (String) -> Unit,
    onMovePage: (Int, Int) -> Unit,
    onRotatePage: (String) -> Unit,
    onEditPage: (String) -> Unit,
    onDismissPageEditor: () -> Unit,
    onSavePageEdit: (String, NormalizedCropRect, DocumentFilter, Int) -> Unit,
    onClearAll: () -> Unit,
    onOpenExportSheet: () -> Unit,
    onDismissExportSheet: () -> Unit,
    onFileNameChange: (String) -> Unit,
    onMarginModeChange: (A4MarginMode) -> Unit,
    onAutoLandscapeChange: (Boolean) -> Unit,
    onGeneratePdfClick: () -> Unit,
    onPreviewSavedPdf: (SavedPdfItem) -> Unit,
    onRenameSavedPdf: (File, String) -> Unit,
    onDeleteSavedPdf: (File) -> Unit,
    onDismissError: () -> Unit,
    onDismissGeneratedPdf: () -> Unit,
    onSharePdf: (File) -> Unit,
    onOpenPdf: (File) -> Unit
) {
    // Exclusive full-screen views so underlying Scaffold never intercepts touches or insets
    val editingPage = uiState.pages.firstOrNull { it.id == uiState.editingPageId }
    if (editingPage != null) {
        PageEditorDialog(
            page = editingPage,
            onDismiss = onDismissPageEditor,
            onSave = { cropRect, filter, rotation ->
                onSavePageEdit(editingPage.id, cropRect, filter, rotation)
            }
        )
        return
    }

    val generatedPdf = uiState.generatedPdf
    if (generatedPdf != null) {
        PdfResultPreviewDialog(
            generatedPdf = generatedPdf,
            previewBitmaps = uiState.previewBitmaps,
            isLoadingPreview = uiState.isLoadingPreview,
            hasWorkspacePages = uiState.pages.isNotEmpty(),
            onDismiss = onDismissGeneratedPdf,
            onStartNewDocument = {
                onDismissGeneratedPdf()
                onClearAll()
            },
            onShare = { onSharePdf(generatedPdf.file) },
            onOpen = { onOpenPdf(generatedPdf.file) }
        )
        return
    }

    val snackbarHostState = remember { SnackbarHostState() }
    var showResetWorkspaceDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.errorMessage) {
        uiState.errorMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            onDismissError()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF1E3A8A), Color(0xFF2563EB), Color(0xFF0284C7))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PictureAsPdf,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "ScanPDF A4",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Text(
                                text = if (uiState.currentTab == MainTab.SCANNER) {
                                    if (uiState.pages.isEmpty()) " Chuẩn in ấn 210 × 297 mm".trim()
                                    else "Đang soạn ${uiState.pages.size} trang A4"
                                } else {
                                    "Kho lưu trữ (${uiState.savedPdfs.size} tài liệu)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                },
                actions = {
                    if (uiState.currentTab == MainTab.SCANNER && uiState.pages.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = { showResetWorkspaceDialog = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Làm mới",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp
            ) {
                NavigationBarItem(
                    selected = uiState.currentTab == MainTab.SCANNER,
                    onClick = { onSelectTab(MainTab.SCANNER) },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (uiState.pages.isNotEmpty()) {
                                    Badge { Text("${uiState.pages.size}") }
                                }
                            }
                        ) {
                            Icon(Icons.Default.DocumentScanner, contentDescription = null)
                        }
                    },
                    label = { Text("Tạo PDF", maxLines = 1) }
                )
                NavigationBarItem(
                    selected = uiState.currentTab == MainTab.HISTORY,
                    onClick = { onSelectTab(MainTab.HISTORY) },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (uiState.savedPdfs.isNotEmpty()) {
                                    Badge { Text("${uiState.savedPdfs.size}") }
                                }
                            }
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null)
                        }
                    },
                    label = { Text("Tài liệu", maxLines = 1) }
                )
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        when (uiState.currentTab) {
            MainTab.SCANNER -> {
                if (uiState.pages.isEmpty()) {
                    EmptyScannerView(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        onHighResCameraClick = onHighResCameraClick,
                        onScanDocumentClick = onScanDocumentClick,
                        onPickImagesClick = onPickImagesClick
                    )
                } else {
                    ScannerWorkspaceView(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        pages = uiState.pages,
                        onHighResCameraClick = onHighResCameraClick,
                        onScanDocumentClick = onScanDocumentClick,
                        onPickImagesClick = onPickImagesClick,
                        onMovePage = onMovePage,
                        onRotatePage = onRotatePage,
                        onEditPage = onEditPage,
                        onRemovePage = onRemovePage,
                        onOpenExportSheet = onOpenExportSheet
                    )
                }
            }
            MainTab.HISTORY -> {
                SavedPdfsHistoryView(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    savedPdfs = uiState.savedPdfs,
                    onPreviewPdf = onPreviewSavedPdf,
                    onRenamePdf = onRenameSavedPdf,
                    onSharePdf = onSharePdf,
                    onOpenPdf = onOpenPdf,
                    onDeletePdf = onDeleteSavedPdf,
                    onGoToScanner = { onSelectTab(MainTab.SCANNER) }
                )
            }
        }
    }

    if (showResetWorkspaceDialog) {
        AlertDialog(
            onDismissRequest = { showResetWorkspaceDialog = false },
            title = { Text("Bắt đầu tài liệu mới?") },
            text = {
                Text("Bỏ ${uiState.pages.size} trang đang soạn hiện tại để tạo bản quét mới? (Các file PDF đã lưu trong mục Tài liệu không bị ảnh hưởng).")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetWorkspaceDialog = false
                        onClearAll()
                    }
                ) {
                    Text("Làm mới", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetWorkspaceDialog = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    if (uiState.showExportSheet) {
        ExportPdfBottomSheet(
            uiState = uiState,
            onDismiss = onDismissExportSheet,
            onFileNameChange = onFileNameChange,
            onMarginModeChange = onMarginModeChange,
            onAutoLandscapeChange = onAutoLandscapeChange,
            onGeneratePdfClick = onGeneratePdfClick
        )
    }
}

@Composable
private fun EmptyScannerView(
    modifier: Modifier = Modifier,
    onHighResCameraClick: () -> Unit,
    onScanDocumentClick: () -> Unit,
    onPickImagesClick: () -> Unit
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Gradient Hero Banner
        Card(
            shape = RoundedCornerShape(22.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF1E3A8A),
                                Color(0xFF1D4ED8),
                                Color(0xFF0284C7)
                            )
                        )
                    )
                    .padding(20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color.White.copy(alpha = 0.18f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.HighQuality,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "CHUẨN A4 • ĐỘ NÉT CAO 350+ DPI",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }

                    Text(
                        text = "Quét & Đóng gói tài liệu PDF A4",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    Text(
                        text = "Chụp nhiều trang bằng camera gốc sắc nét, tự động cắt viền, lọc trắng giấy và xuất ra 1 file PDF chuẩn khổ in A4.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.9f)
                    )
                }
            }
        }

        Text(
            text = "Chọn phương thức thêm trang",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, start = 4.dp)
        )

        // Primary Option Card: High-Res Camera
        ActionMethodCard(
            icon = Icons.Default.CameraAlt,
            title = "Chụp nét cao (Khuyên dùng)",
            subtitle = "Dùng Camera gốc độ phân giải tối đa + tự động cắt viền giấy",
            isPrimary = true,
            onClick = onHighResCameraClick
        )

        // Secondary Option Card: ML Kit AI Scanner
        ActionMethodCard(
            icon = Icons.Default.AutoAwesome,
            title = "Quét AI tự nắn thẳng",
            subtitle = "Tự động nhận diện góc nghiêng & làm phẳng tài liệu (ML Kit)",
            isPrimary = false,
            onClick = onScanDocumentClick
        )

        // Tertiary Option Card: Photo Gallery
        ActionMethodCard(
            icon = Icons.Default.PhotoLibrary,
            title = "Chọn ảnh từ Thư viện",
            subtitle = "Ghép nhiều ảnh tài liệu có sẵn trong máy thành 1 file PDF A4",
            isPrimary = false,
            onClick = onPickImagesClick
        )
    }
}

@Composable
private fun ActionMethodCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isPrimary: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isPrimary) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (isPrimary) 1.5.dp else 1.dp,
            color = if (isPrimary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isPrimary) 2.dp else 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isPrimary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(50.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isPrimary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(25.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ScannerWorkspaceView(
    modifier: Modifier = Modifier,
    pages: List<ScannedPage>,
    onHighResCameraClick: () -> Unit,
    onScanDocumentClick: () -> Unit,
    onPickImagesClick: () -> Unit,
    onMovePage: (Int, Int) -> Unit,
    onRotatePage: (String) -> Unit,
    onEditPage: (String) -> Unit,
    onRemovePage: (String) -> Unit,
    onOpenExportSheet: () -> Unit
) {
    Column(modifier = modifier) {
        // Sleek quick-add toolbar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 1.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onHighResCameraClick,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AddAPhoto,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Chụp thêm", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = onScanDocumentClick,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Quét AI", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onPickImagesClick,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = "Chọn từ thư viện",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(
                items = pages,
                key = { _, page -> page.id }
            ) { index, page ->
                PageGridCard(
                    index = index,
                    totalCount = pages.size,
                    page = page,
                    onMoveLeft = { onMovePage(index, -1) },
                    onMoveRight = { onMovePage(index, 1) },
                    onRotate = { onRotatePage(page.id) },
                    onEdit = { onEditPage(page.id) },
                    onDelete = { onRemovePage(page.id) }
                )
            }
        }

        // Bottom Export CTA Bar
        Surface(
            tonalElevation = 4.dp,
            shadowElevation = 10.dp,
            color = MaterialTheme.colorScheme.surface
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Button(
                    onClick = onOpenExportSheet,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(imageVector = Icons.Default.PictureAsPdf, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Xuất PDF A4 (${pages.size} trang)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun PageGridCard(
    index: Int,
    totalCount: Int,
    page: ScannedPage,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onRotate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val previewColorFilter = remember(page.filter) {
        A4PdfGenerator.filterMatrixValues(page.filter)?.let { ColorFilter.colorMatrix(ColorMatrix(it)) }
    }

    // Load actual cropped & rotated bitmap so the card thumbnail accurately reflects edits
    val processedThumb by produceState<Bitmap?>(
        initialValue = null,
        page.uri,
        page.rotationDegrees,
        page.cropRect
    ) {
        value = A4PdfGenerator.loadCardThumbnailBitmap(context, page)
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column {
            // A4 sheet preview stage
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.74f)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onEdit)
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = processedThumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Trang ${index + 1}",
                        contentScale = ContentScale.Fit,
                        colorFilter = previewColorFilter,
                        modifier = Modifier
                            .fillMaxSize()
                            .shadow(3.dp, RoundedCornerShape(4.dp))
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.White)
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp
                    )
                }

                // Page number pill
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .size(26.dp)
                        .align(Alignment.TopStart)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }

                // Status tag (Cropped / Filter)
                if (page.filter != DocumentFilter.ORIGINAL || !page.cropRect.isFull) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xCC0F172A),
                        modifier = Modifier.align(Alignment.TopEnd)
                    ) {
                        Text(
                            text = buildString {
                                if (!page.cropRect.isFull) append("Đã cắt")
                                if (!page.cropRect.isFull && page.filter != DocumentFilter.ORIGINAL) append(" • ")
                                if (page.filter != DocumentFilter.ORIGINAL) append(page.filter.label)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Default.Crop,
                        contentDescription = "Cắt & Lọc",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onRotate, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.RotateRight,
                        contentDescription = "Xoay 90°",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onMoveLeft,
                    enabled = index > 0,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = "Lùi",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onMoveRight,
                    enabled = index < totalCount - 1,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Tiến",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Xóa trang",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportPdfBottomSheet(
    uiState: ScanPdfUiState,
    onDismiss: () -> Unit,
    onFileNameChange: (String) -> Unit,
    onMarginModeChange: (A4MarginMode) -> Unit,
    onAutoLandscapeChange: (Boolean) -> Unit,
    onGeneratePdfClick: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Đóng gói file PDF cỡ A4",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = uiState.fileName,
                onValueChange = onFileNameChange,
                label = { Text("Tên file PDF") },
                suffix = { Text(".pdf") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Căn lề trang A4 (210 × 297 mm)",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    A4MarginMode.entries.forEach { mode ->
                        FilterChip(
                            selected = uiState.marginMode == mode,
                            onClick = { onMarginModeChange(mode) },
                            label = { Text(mode.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tự động xoay ngang A4",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Dùng khổ A4 ngang nếu ảnh chụp nằm ngang",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = uiState.autoLandscape,
                    onCheckedChange = onAutoLandscapeChange
                )
            }

            Button(
                onClick = onGeneratePdfClick,
                enabled = !uiState.isGenerating,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (uiState.isGenerating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Đang đóng gói PDF A4...")
                } else {
                    Icon(imageVector = Icons.Default.PictureAsPdf, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Tạo PDF A4 (${uiState.pages.size} trang)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedPdfsHistoryView(
    modifier: Modifier = Modifier,
    savedPdfs: List<SavedPdfItem>,
    onPreviewPdf: (SavedPdfItem) -> Unit,
    onRenamePdf: (File, String) -> Unit,
    onSharePdf: (File) -> Unit,
    onOpenPdf: (File) -> Unit,
    onDeletePdf: (File) -> Unit,
    onGoToScanner: () -> Unit
) {
    var pendingDeleteItem by remember { mutableStateOf<SavedPdfItem?>(null) }
    var pendingRenameItem by remember { mutableStateOf<SavedPdfItem?>(null) }
    var renameInput by remember { mutableStateOf("") }

    if (savedPdfs.isEmpty()) {
        Column(
            modifier = modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                modifier = Modifier.size(84.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(42.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Chưa có tài liệu PDF nào",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Các file PDF A4 bạn tạo sẽ tự động lưu tại đây kèm ảnh thu nhỏ trang đầu để dễ dàng tìm, đổi tên hoặc chia sẻ.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(22.dp))
            Button(
                onClick = onGoToScanner,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.height(48.dp)
            ) {
                Icon(Icons.Default.CameraAlt, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Tạo file PDF đầu tiên")
            }
        }
    } else {
        val totalBytes = remember(savedPdfs) { savedPdfs.sumOf { it.fileSizeBytes } }

        LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${savedPdfs.size} tài liệu PDF A4",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Tổng ${formatBytes(totalBytes)} • Documents/ScanPDF",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            items(items = savedPdfs, key = { it.file.absolutePath }) { item ->
                SavedPdfCard(
                    item = item,
                    onPreview = { onPreviewPdf(item) },
                    onRename = {
                        renameInput = item.displayName.replace(Regex("(?i)\\.pdf$"), "")
                        pendingRenameItem = item
                    },
                    onShare = { onSharePdf(item.file) },
                    onOpen = { onOpenPdf(item.file) },
                    onDelete = { pendingDeleteItem = item }
                )
            }
        }
    }

    pendingRenameItem?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRenameItem = null },
            title = { Text("Đổi tên file PDF") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = { Text("Tên mới") },
                    suffix = { Text(".pdf") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRenamePdf(target.file, renameInput)
                        pendingRenameItem = null
                    }
                ) {
                    Text("Lưu", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRenameItem = null }) {
                    Text("Hủy")
                }
            }
        )
    }

    pendingDeleteItem?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            title = { Text("Xóa file PDF?") },
            text = { Text("Bạn có chắc muốn xóa \"${target.displayName}\" khỏi kho tài liệu trong ứng dụng?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeletePdf(target.file)
                        pendingDeleteItem = null
                    }
                ) {
                    Text("Xóa", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteItem = null }) {
                    Text("Hủy")
                }
            }
        )
    }
}

@Composable
private fun SavedPdfCard(
    item: SavedPdfItem,
    onPreview: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val firstPageThumb by produceState<Bitmap?>(initialValue = null, item.file.absolutePath, item.lastModifiedMillis) {
        value = A4PdfGenerator.renderFirstPageThumbnail(item.file)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPreview),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Miniature A4 Page-1 preview thumbnail
                Box(
                    modifier = Modifier
                        .size(width = 56.dp, height = 78.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = firstPageThumb
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = item.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.PictureAsPdf,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "${item.pageCount} trang A4",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = formatBytes(item.fileSizeBytes),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = formatDate(item.lastModifiedMillis),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onPreview,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Xem", maxLines = 1)
                }
                TextButton(
                    onClick = onShare,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Chia sẻ", maxLines = 1)
                }
                TextButton(
                    onClick = onOpen,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Mở", maxLines = 1)
                }
                Row {
                    IconButton(onClick = onRename, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Đổi tên",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Xóa file",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfResultPreviewDialog(
    generatedPdf: GeneratedPdf,
    previewBitmaps: List<Bitmap>,
    isLoadingPreview: Boolean,
    hasWorkspacePages: Boolean,
    onDismiss: () -> Unit,
    onStartNewDocument: () -> Unit,
    onShare: () -> Unit,
    onOpen: () -> Unit
) {
    BackHandler(onBack = onDismiss)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = generatedPdf.displayName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${generatedPdf.pageCount} trang A4 • ${formatBytes(generatedPdf.fileSizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "Đóng")
                    }
                },
                actions = {
                    if (hasWorkspacePages) {
                        TextButton(onClick = onStartNewDocument) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.NoteAdd,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Bản mới", fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 4.dp, shadowElevation = 8.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpen,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Mở PDF", maxLines = 1)
                    }
                    Button(
                        onClick = onShare,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(imageVector = Icons.Default.Share, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Chia sẻ", maxLines = 1)
                    }
                }
            }
        }
    ) { innerPadding ->
        if (isLoadingPreview) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "File PDF chuẩn A4 sẵn sàng",
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "Vị trí lưu: ${generatedPdf.savedLocationLabel}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }

                itemsIndexed(previewBitmaps) { index, bitmap ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Trang ${index + 1} / ${generatedPdf.pageCount} (A4)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                        Surface(
                            shadowElevation = 4.dp,
                            shape = RoundedCornerShape(4.dp),
                            color = Color.White,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "Xem trước trang ${index + 1}",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(bitmap.width.toFloat() / bitmap.height.toFloat())
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.getDefault(), "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.getDefault(), "%.2f MB", mb)
}

private fun formatDate(millis: Long): String {
    val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
    return sdf.format(Date(millis))
}
