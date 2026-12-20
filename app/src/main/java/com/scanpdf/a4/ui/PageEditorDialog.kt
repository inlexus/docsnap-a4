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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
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
import com.scanpdf.a4.model.NormalizedPoint
import com.scanpdf.a4.model.NormalizedQuad
import com.scanpdf.a4.model.ScannedPage
import com.scanpdf.a4.pdf.A4PdfGenerator
import com.scanpdf.a4.pdf.DocumentAutoCropper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max

private enum class DragHandle {
    TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT,
    TOP_EDGE, RIGHT_EDGE, BOTTOM_EDGE, LEFT_EDGE
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageEditorDialog(
    page: ScannedPage,
    onDismiss: () -> Unit,
    onSave: (NormalizedQuad, DocumentFilter, Int) -> Unit
) {
    BackHandler(onBack = onDismiss)

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var currentRotation by remember(page.id) { mutableIntStateOf(page.rotationDegrees) }
    var quad by remember(page.id) { mutableStateOf(page.cropQuad) }
    var selectedFilter by remember(page.id) { mutableStateOf(page.filter) }
    var activeHandle by remember { mutableStateOf<DragHandle?>(null) }

    // Load base oriented bitmap asynchronously; never manually recycle bitmaps exposed to Compose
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

    // Apply real Local Illumination Normalization / Shadow Removal asynchronously for WYSIWYG preview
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
                        text = "Nắn 4 góc & Lọc",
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
                            quad = quad.rotated90Clockwise()
                            currentRotation = (currentRotation + 90) % 360
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.RotateRight,
                            contentDescription = "Xoay 90°"
                        )
                    }
                    TextButton(
                        onClick = {
                            onSave(quad, selectedFilter, currentRotation)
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
                                    var detected = DocumentAutoCropper.detectDocumentQuad(context, page.uri)
                                    val steps = ((currentRotation % 360) + 360) % 360 / 90
                                    repeat(steps) { detected = detected.rotated90Clockwise() }
                                    quad = detected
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
                                text = "Tự động nắn",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                quad = NormalizedQuad.FULL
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
                            contentDescription = "Ảnh cần nắn 4 góc",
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
                                            val tl = Offset(quad.topLeft.x * w, quad.topLeft.y * h)
                                            val tr = Offset(quad.topRight.x * w, quad.topRight.y * h)
                                            val br = Offset(quad.bottomRight.x * w, quad.bottomRight.y * h)
                                            val bl = Offset(quad.bottomLeft.x * w, quad.bottomLeft.y * h)

                                            val corners = listOf(
                                                DragHandle.TOP_LEFT to tl,
                                                DragHandle.TOP_RIGHT to tr,
                                                DragHandle.BOTTOM_RIGHT to br,
                                                DragHandle.BOTTOM_LEFT to bl
                                            )
                                            val closestCorner = corners.minByOrNull { (_, pt) ->
                                                hypot(pt.x - startOffset.x, pt.y - startOffset.y)
                                            }
                                            val closestCornerDist = closestCorner?.let { (_, pt) ->
                                                hypot(pt.x - startOffset.x, pt.y - startOffset.y)
                                            } ?: Float.MAX_VALUE

                                            if (closestCorner != null && closestCornerDist <= touchThresholdPx * 1.45f) {
                                                activeHandle = closestCorner.first
                                            } else {
                                                val edges = listOf(
                                                    DragHandle.TOP_EDGE to midpoint(tl, tr),
                                                    DragHandle.RIGHT_EDGE to midpoint(tr, br),
                                                    DragHandle.BOTTOM_EDGE to midpoint(bl, br),
                                                    DragHandle.LEFT_EDGE to midpoint(tl, bl)
                                                )
                                                val closestEdge = edges.minByOrNull { (_, pt) ->
                                                    hypot(pt.x - startOffset.x, pt.y - startOffset.y)
                                                }
                                                val closestEdgeDist = closestEdge?.let { (_, pt) ->
                                                    hypot(pt.x - startOffset.x, pt.y - startOffset.y)
                                                } ?: Float.MAX_VALUE

                                                activeHandle = if (closestEdge != null && closestEdgeDist <= touchThresholdPx * 1.25f) {
                                                    closestEdge.first
                                                } else {
                                                    null
                                                }
                                            }
                                        },
                                        onDragEnd = { activeHandle = null },
                                        onDragCancel = { activeHandle = null },
                                        onDrag = { change, dragAmount ->
                                            val handle = activeHandle ?: return@detectDragGestures
                                            change.consume()
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            val h = size.height.toFloat().coerceAtLeast(1f)
                                            val dx = dragAmount.x / w
                                            val dy = dragAmount.y / h

                                            quad = applyQuadDrag(quad, handle, dx, dy)
                                        }
                                    )
                                }
                        ) {
                            val w = size.width
                            val h = size.height
                            val tl = Offset(quad.topLeft.x * w, quad.topLeft.y * h)
                            val tr = Offset(quad.topRight.x * w, quad.topRight.y * h)
                            val br = Offset(quad.bottomRight.x * w, quad.bottomRight.y * h)
                            val bl = Offset(quad.bottomLeft.x * w, quad.bottomLeft.y * h)

                            // Darken region outside the 4-corner polygon using EvenOdd path
                            val maskPath = Path().apply {
                                fillType = PathFillType.EvenOdd
                                addRect(Rect(0f, 0f, w, h))
                                moveTo(tl.x, tl.y)
                                lineTo(tr.x, tr.y)
                                lineTo(br.x, br.y)
                                lineTo(bl.x, bl.y)
                                close()
                            }
                            drawPath(path = maskPath, color = Color.Black.copy(alpha = 0.58f))

                            // Perspective-interpolated 3x3 alignment grid inside the polygon
                            val gridColor = Color.White.copy(alpha = 0.34f)
                            val gridStroke = 1.dp.toPx()
                            for (step in 1..2) {
                                val t = step / 3f
                                drawLine(
                                    color = gridColor,
                                    start = lerpOffset(tl, tr, t),
                                    end = lerpOffset(bl, br, t),
                                    strokeWidth = gridStroke
                                )
                                drawLine(
                                    color = gridColor,
                                    start = lerpOffset(tl, bl, t),
                                    end = lerpOffset(tr, br, t),
                                    strokeWidth = gridStroke
                                )
                            }

                            // Crisp polygon border
                            val borderPath = Path().apply {
                                moveTo(tl.x, tl.y)
                                lineTo(tr.x, tr.y)
                                lineTo(br.x, br.y)
                                lineTo(bl.x, bl.y)
                                close()
                            }
                            drawPath(
                                path = borderPath,
                                color = Color(0xFF38BDF8),
                                style = Stroke(width = 2.5.dp.toPx())
                            )

                            // 4 smaller edge-midpoint handles
                            val edgeRadius = 6.dp.toPx()
                            val edgePoints = listOf(
                                DragHandle.TOP_EDGE to midpoint(tl, tr),
                                DragHandle.RIGHT_EDGE to midpoint(tr, br),
                                DragHandle.BOTTOM_EDGE to midpoint(bl, br),
                                DragHandle.LEFT_EDGE to midpoint(tl, bl)
                            )
                            edgePoints.forEach { (hKey, pt) ->
                                val isActive = activeHandle == hKey
                                drawCircle(
                                    color = Color.White,
                                    radius = if (isActive) edgeRadius + 2.dp.toPx() else edgeRadius,
                                    center = pt
                                )
                                drawCircle(
                                    color = Color(0xFF0284C7),
                                    radius = (if (isActive) edgeRadius + 2.dp.toPx() else edgeRadius) - 2.dp.toPx(),
                                    center = pt
                                )
                            }

                            // 4 primary corner handles
                            val handleRadius = 12.dp.toPx()
                            val cornerPoints = listOf(
                                DragHandle.TOP_LEFT to tl,
                                DragHandle.TOP_RIGHT to tr,
                                DragHandle.BOTTOM_RIGHT to br,
                                DragHandle.BOTTOM_LEFT to bl
                            )
                            cornerPoints.forEach { (hKey, center) ->
                                if (activeHandle == hKey) {
                                    drawCircle(
                                        color = Color(0xAA38BDF8),
                                        radius = 16.dp.toPx(),
                                        center = center
                                    )
                                }
                                drawCircle(
                                    color = Color.White,
                                    radius = handleRadius,
                                    center = center
                                )
                                drawCircle(
                                    color = Color(0xFF1D4ED8),
                                    radius = 9.dp.toPx(),
                                    center = center
                                )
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

private fun midpoint(a: Offset, b: Offset): Offset = Offset((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f)

private fun lerpOffset(a: Offset, b: Offset, t: Float): Offset =
    Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

private fun isValidConvexQuad(q: NormalizedQuad): Boolean {
    val pts = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
    for (p in pts) {
        if (p.x !in 0f..1f || p.y !in 0f..1f) return false
    }
    for (i in 0 until 4) {
        val a = pts[i]
        val b = pts[(i + 1) % 4]
        val c = pts[(i + 2) % 4]
        val edgeLen = hypot(b.x - a.x, b.y - a.y)
        if (edgeLen < 0.08f) return false
        val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
        if (cross <= 0.008f) return false
    }
    return true
}

private fun applyQuadDrag(
    current: NormalizedQuad,
    handle: DragHandle,
    dx: Float,
    dy: Float
): NormalizedQuad {
    fun moveCorner(
        buildCandidate: (NormalizedPoint) -> NormalizedQuad,
        origin: NormalizedPoint
    ): NormalizedQuad {
        val both = NormalizedPoint((origin.x + dx).coerceIn(0f, 1f), (origin.y + dy).coerceIn(0f, 1f))
        val cBoth = buildCandidate(both)
        if (isValidConvexQuad(cBoth)) return cBoth

        val xOnly = NormalizedPoint((origin.x + dx).coerceIn(0f, 1f), origin.y)
        val cX = buildCandidate(xOnly)
        if (isValidConvexQuad(cX)) return cX

        val yOnly = NormalizedPoint(origin.x, (origin.y + dy).coerceIn(0f, 1f))
        val cY = buildCandidate(yOnly)
        if (isValidConvexQuad(cY)) return cY

        return current
    }

    fun shift(p: NormalizedPoint): NormalizedPoint =
        NormalizedPoint((p.x + dx).coerceIn(0f, 1f), (p.y + dy).coerceIn(0f, 1f))

    return when (handle) {
        DragHandle.TOP_LEFT -> moveCorner({ current.copy(topLeft = it) }, current.topLeft)
        DragHandle.TOP_RIGHT -> moveCorner({ current.copy(topRight = it) }, current.topRight)
        DragHandle.BOTTOM_RIGHT -> moveCorner({ current.copy(bottomRight = it) }, current.bottomRight)
        DragHandle.BOTTOM_LEFT -> moveCorner({ current.copy(bottomLeft = it) }, current.bottomLeft)
        DragHandle.TOP_EDGE -> {
            val cand = current.copy(topLeft = shift(current.topLeft), topRight = shift(current.topRight))
            if (isValidConvexQuad(cand)) cand else current
        }
        DragHandle.RIGHT_EDGE -> {
            val cand = current.copy(topRight = shift(current.topRight), bottomRight = shift(current.bottomRight))
            if (isValidConvexQuad(cand)) cand else current
        }
        DragHandle.BOTTOM_EDGE -> {
            val cand = current.copy(bottomLeft = shift(current.bottomLeft), bottomRight = shift(current.bottomRight))
            if (isValidConvexQuad(cand)) cand else current
        }
        DragHandle.LEFT_EDGE -> {
            val cand = current.copy(topLeft = shift(current.topLeft), bottomLeft = shift(current.bottomLeft))
            if (isValidConvexQuad(cand)) cand else current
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
