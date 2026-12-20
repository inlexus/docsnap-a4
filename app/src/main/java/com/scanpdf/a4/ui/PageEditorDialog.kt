package com.scanpdf.a4.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import com.scanpdf.a4.model.DocumentFilter
import com.scanpdf.a4.model.NormalizedCropRect
import com.scanpdf.a4.model.ScannedPage
import com.scanpdf.a4.pdf.A4PdfGenerator
import com.scanpdf.a4.pdf.DocumentAutoCropper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

private enum class DragHandle {
    TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT,
    LEFT_EDGE, RIGHT_EDGE, TOP_EDGE, BOTTOM_EDGE
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEditorDialog(
    page: ScannedPage,
    onDismiss: () -> Unit,
    onSave: (NormalizedCropRect, DocumentFilter, Int) -> Unit
) {
    BackHandler(onBack = onDismiss)

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var currentRotation by remember(page.id) { mutableIntStateOf(page.rotationDegrees) }
    var left by remember(page.id) { mutableFloatStateOf(page.cropRect.left) }
    var top by remember(page.id) { mutableFloatStateOf(page.cropRect.top) }
    var right by remember(page.id) { mutableFloatStateOf(page.cropRect.right) }
    var bottom by remember(page.id) { mutableFloatStateOf(page.cropRect.bottom) }
    var selectedFilter by remember(page.id) { mutableStateOf(page.filter) }
    var activeHandle by remember { mutableStateOf<DragHandle?>(null) }

    val basePreviewBitmap by produceState<Bitmap?>(
        initialValue = null,
        page.id,
        page.uri,
        currentRotation
    ) {
        value = withContext(Dispatchers.IO) {
            loadPreviewBitmap(context, page.uri, currentRotation)
        }
    }

    // Real asynchronous zero-halo shadow-removal + unsharp-mask preview
    val displayBitmap by produceState<Bitmap?>(
        initialValue = null,
        basePreviewBitmap,
        selectedFilter
    ) {
        val base = basePreviewBitmap
        value = when {
            base == null -> null
            selectedFilter == DocumentFilter.ORIGINAL -> base
            else -> withContext(Dispatchers.Default) {
                A4PdfGenerator.applyDocumentFilter(base, selectedFilter, recycleSource = false)
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Cắt & Lọc",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Hủy")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val rotatedRect = NormalizedCropRect(left, top, right, bottom).rotated90Clockwise()
                            currentRotation = (currentRotation + 90) % 360
                            left = rotatedRect.left
                            top = rotatedRect.top
                            right = rotatedRect.right
                            bottom = rotatedRect.bottom
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.RotateRight,
                            contentDescription = "Xoay 90°"
                        )
                    }
                    TextButton(
                        onClick = {
                            onSave(
                                NormalizedCropRect(left, top, right, bottom),
                                selectedFilter,
                                currentRotation
                            )
                        }
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Xong", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 4.dp, shadowElevation = 8.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                coroutineScope.launch {
                                    var rotated = DocumentAutoCropper.detectDocumentBounds(context, page.uri)
                                    val steps = ((currentRotation % 360) + 360) % 360 / 90
                                    repeat(steps) { rotated = rotated.rotated90Clockwise() }
                                    left = rotated.left
                                    top = rotated.top
                                    right = rotated.right
                                    bottom = rotated.bottom
                                }
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoFixHigh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Tự động cắt",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                left = 0f
                                top = 0f
                                right = 1f
                                bottom = 1f
                                selectedFilter = DocumentFilter.ORIGINAL
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Đặt lại", maxLines = 1)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DocumentFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = selectedFilter == filter,
                                onClick = { selectedFilter = filter },
                                label = {
                                    Text(
                                        text = filter.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0F172A))
                .padding(innerPadding)
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            val shown = displayBitmap ?: basePreviewBitmap
            if (shown != null) {
                val aspect = shown.width.toFloat() / shown.height.toFloat()
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    val maxW = maxWidth
                    val maxH = maxHeight
                    val boxModifier = if (maxW / maxH > aspect) {
                        Modifier
                            .fillMaxSize()
                            .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(aspect, matchHeightConstraintsFirst = false)
                    }

                    Box(modifier = boxModifier) {
                        Image(
                            bitmap = shown.asImageBitmap(),
                            contentDescription = "Ảnh cần cắt",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )

                        val touchThresholdPx = with(LocalDensity.current) { 38.dp.toPx() }

                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(currentRotation) {
                                    detectDragGestures(
                                        onDragStart = { startOffset ->
                                            val w = size.width.toFloat()
                                            val h = size.height.toFloat()
                                            val lx = left * w
                                            val rx = right * w
                                            val ty = top * h
                                            val by = bottom * h

                                            val corners = listOf(
                                                DragHandle.TOP_LEFT to Offset(lx, ty),
                                                DragHandle.TOP_RIGHT to Offset(rx, ty),
                                                DragHandle.BOTTOM_LEFT to Offset(lx, by),
                                                DragHandle.BOTTOM_RIGHT to Offset(rx, by)
                                            )
                                            val closestCorner = corners.minByOrNull { (_, pt) ->
                                                hypot(pt.x - startOffset.x, pt.y - startOffset.y)
                                            }
                                            if (closestCorner != null &&
                                                hypot(
                                                    closestCorner.second.x - startOffset.x,
                                                    closestCorner.second.y - startOffset.y
                                                ) <= touchThresholdPx * 1.35f
                                            ) {
                                                activeHandle = closestCorner.first
                                            } else {
                                                val nearLeft = abs(startOffset.x - lx) <= touchThresholdPx && startOffset.y in ty..by
                                                val nearRight = abs(startOffset.x - rx) <= touchThresholdPx && startOffset.y in ty..by
                                                val nearTop = abs(startOffset.y - ty) <= touchThresholdPx && startOffset.x in lx..rx
                                                val nearBottom = abs(startOffset.y - by) <= touchThresholdPx && startOffset.x in lx..rx

                                                activeHandle = when {
                                                    nearLeft -> DragHandle.LEFT_EDGE
                                                    nearRight -> DragHandle.RIGHT_EDGE
                                                    nearTop -> DragHandle.TOP_EDGE
                                                    nearBottom -> DragHandle.BOTTOM_EDGE
                                                    else -> null
                                                }
                                            }
                                        },
                                        onDragEnd = { activeHandle = null },
                                        onDragCancel = { activeHandle = null },
                                        onDrag = { change, dragAmount ->
                                            if (activeHandle == null) return@detectDragGestures
                                            change.consume()
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            val h = size.height.toFloat().coerceAtLeast(1f)
                                            val dx = dragAmount.x / w
                                            val dy = dragAmount.y / h
                                            val minGap = 0.08f
                                            when (activeHandle) {
                                                DragHandle.TOP_LEFT -> {
                                                    left = (left + dx).coerceIn(0f, right - minGap)
                                                    top = (top + dy).coerceIn(0f, bottom - minGap)
                                                }
                                                DragHandle.TOP_RIGHT -> {
                                                    right = (right + dx).coerceIn(left + minGap, 1f)
                                                    top = (top + dy).coerceIn(0f, bottom - minGap)
                                                }
                                                DragHandle.BOTTOM_LEFT -> {
                                                    left = (left + dx).coerceIn(0f, right - minGap)
                                                    bottom = (bottom + dy).coerceIn(top + minGap, 1f)
                                                }
                                                DragHandle.BOTTOM_RIGHT -> {
                                                    right = (right + dx).coerceIn(left + minGap, 1f)
                                                    bottom = (bottom + dy).coerceIn(top + minGap, 1f)
                                                }
                                                DragHandle.LEFT_EDGE -> {
                                                    left = (left + dx).coerceIn(0f, right - minGap)
                                                }
                                                DragHandle.RIGHT_EDGE -> {
                                                    right = (right + dx).coerceIn(left + minGap, 1f)
                                                }
                                                DragHandle.TOP_EDGE -> {
                                                    top = (top + dy).coerceIn(0f, bottom - minGap)
                                                }
                                                DragHandle.BOTTOM_EDGE -> {
                                                    bottom = (bottom + dy).coerceIn(top + minGap, 1f)
                                                }
                                                null -> Unit
                                            }
                                        }
                                    )
                                }
                        ) {
                            val l = left * size.width
                            val t = top * size.height
                            val r = right * size.width
                            val b = bottom * size.height
                            val cw = r - l
                            val ch = b - t

                            val shade = Color.Black.copy(alpha = 0.58f)
                            drawRect(shade, Offset.Zero, Size(size.width, t))
                            drawRect(shade, Offset(0f, b), Size(size.width, size.height - b))
                            drawRect(shade, Offset(0f, t), Size(l, ch))
                            drawRect(shade, Offset(r, t), Size(size.width - r, ch))

                            // Rule-of-thirds grid
                            val gridColor = Color.White.copy(alpha = 0.30f)
                            for (step in 1..2) {
                                val gx = l + cw * (step / 3f)
                                val gy = t + ch * (step / 3f)
                                drawLine(gridColor, Offset(gx, t), Offset(gx, b), strokeWidth = 1.dp.toPx())
                                drawLine(gridColor, Offset(l, gy), Offset(r, gy), strokeWidth = 1.dp.toPx())
                            }

                            drawRect(
                                color = Color(0xFF38BDF8),
                                topLeft = Offset(l, t),
                                size = Size(cw, ch),
                                style = Stroke(width = 2.5.dp.toPx())
                            )

                            // Visible rounded pill bars on the 4 straight edges
                            val pillLong = 32.dp.toPx()
                            val pillThick = 6.dp.toPx()
                            val pillRadius = CornerRadius(pillThick / 2f, pillThick / 2f)
                            val midX = (l + r) * 0.5f
                            val midY = (t + b) * 0.5f

                            fun drawEdgePill(cx: Float, cy: Float, horizontal: Boolean, active: Boolean) {
                                val pw = if (horizontal) pillLong else pillThick
                                val ph = if (horizontal) pillThick else pillLong
                                val topLeft = Offset(cx - pw / 2f, cy - ph / 2f)
                                drawRoundRect(
                                    color = if (active) Color(0xFF38BDF8) else Color.White,
                                    topLeft = topLeft,
                                    size = Size(pw, ph),
                                    cornerRadius = pillRadius
                                )
                                drawRoundRect(
                                    color = Color(0xFF1D4ED8),
                                    topLeft = Offset(topLeft.x + 1.dp.toPx(), topLeft.y + 1.dp.toPx()),
                                    size = Size(pw - 2.dp.toPx(), ph - 2.dp.toPx()),
                                    cornerRadius = pillRadius,
                                    style = Stroke(width = 1.dp.toPx())
                                )
                            }

                            drawEdgePill(midX, t, horizontal = true, active = activeHandle == DragHandle.TOP_EDGE)
                            drawEdgePill(midX, b, horizontal = true, active = activeHandle == DragHandle.BOTTOM_EDGE)
                            drawEdgePill(l, midY, horizontal = false, active = activeHandle == DragHandle.LEFT_EDGE)
                            drawEdgePill(r, midY, horizontal = false, active = activeHandle == DragHandle.RIGHT_EDGE)

                            // 4 corner handles
                            val handleRadius = 11.dp.toPx()
                            listOf(
                                DragHandle.TOP_LEFT to Offset(l, t),
                                DragHandle.TOP_RIGHT to Offset(r, t),
                                DragHandle.BOTTOM_LEFT to Offset(l, b),
                                DragHandle.BOTTOM_RIGHT to Offset(r, b)
                            ).forEach { (hKey, center) ->
                                if (activeHandle == hKey) {
                                    drawCircle(
                                        color = Color(0xAA38BDF8),
                                        radius = 15.dp.toPx(),
                                        center = center
                                    )
                                }
                                drawCircle(color = Color.White, radius = handleRadius, center = center)
                                drawCircle(color = Color(0xFF1D4ED8), radius = handleRadius - 3.dp.toPx(), center = center)
                            }
                        }
                    }
                }
            } else {
                CircularProgressIndicator(color = Color(0xFF38BDF8))
            }
        }
    }
}

private fun loadPreviewBitmap(
    context: android.content.Context,
    uri: android.net.Uri,
    rotationDegrees: Int
): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide / sample > 1400) sample *= 2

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

        val totalRot = ((exifRot + rotationDegrees) % 360 + 360) % 360
        if (totalRot == 0) return decoded

        val m = Matrix().apply { postRotate(totalRot.toFloat()) }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        if (rotated !== decoded) decoded.recycle()
        rotated
    } catch (_: Exception) {
        null
    }
}
