package com.scanpdf.a4.model

import android.net.Uri
import java.util.UUID

enum class DocumentFilter(val label: String) {
    ORIGINAL("Ảnh gốc"),
    ENHANCED("Tăng nét"),
    BLACK_AND_WHITE("Đen trắng")
}

data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val isFull: Boolean
        get() = left <= 0.001f && top <= 0.001f && right >= 0.999f && bottom >= 0.999f

    fun rotated90Clockwise(): NormalizedCropRect {
        return NormalizedCropRect(
            left = 1f - bottom,
            top = left,
            right = 1f - top,
            bottom = right
        )
    }
}

data class ScannedPage(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val rotationDegrees: Int = 0,
    val filter: DocumentFilter = DocumentFilter.ORIGINAL,
    val cropRect: NormalizedCropRect = NormalizedCropRect()
)
