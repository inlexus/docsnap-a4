package com.scanpdf.a4.model

import android.net.Uri
import java.util.UUID

enum class DocumentFilter(val label: String) {
    ORIGINAL("Ảnh gốc"),
    ENHANCED("Làm sạch"),
    BLACK_AND_WHITE("Đen trắng")
}

data class NormalizedPoint(
    val x: Float,
    val y: Float
) {
    fun rotated90Clockwise(): NormalizedPoint = NormalizedPoint(
        x = 1f - y,
        y = x
    )
}

data class NormalizedQuad(
    val topLeft: NormalizedPoint = NormalizedPoint(0f, 0f),
    val topRight: NormalizedPoint = NormalizedPoint(1f, 0f),
    val bottomRight: NormalizedPoint = NormalizedPoint(1f, 1f),
    val bottomLeft: NormalizedPoint = NormalizedPoint(0f, 1f)
) {
    val isFull: Boolean
        get() = kotlin.math.abs(topLeft.x) <= 0.002f &&
            kotlin.math.abs(topLeft.y) <= 0.002f &&
            kotlin.math.abs(topRight.x - 1f) <= 0.002f &&
            kotlin.math.abs(topRight.y) <= 0.002f &&
            kotlin.math.abs(bottomRight.x - 1f) <= 0.002f &&
            kotlin.math.abs(bottomRight.y - 1f) <= 0.002f &&
            kotlin.math.abs(bottomLeft.x) <= 0.002f &&
            kotlin.math.abs(bottomLeft.y - 1f) <= 0.002f

    fun rotated90Clockwise(): NormalizedQuad = NormalizedQuad(
        topLeft = bottomLeft.rotated90Clockwise(),
        topRight = topLeft.rotated90Clockwise(),
        bottomRight = topRight.rotated90Clockwise(),
        bottomLeft = bottomRight.rotated90Clockwise()
    )

    companion object {
        val FULL = NormalizedQuad()

        fun fromRect(left: Float, top: Float, right: Float, bottom: Float): NormalizedQuad =
            NormalizedQuad(
                topLeft = NormalizedPoint(left, top),
                topRight = NormalizedPoint(right, top),
                bottomRight = NormalizedPoint(right, bottom),
                bottomLeft = NormalizedPoint(left, bottom)
            )
    }
}

data class ScannedPage(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val rotationDegrees: Int = 0,
    val filter: DocumentFilter = DocumentFilter.ORIGINAL,
    val cropQuad: NormalizedQuad = NormalizedQuad.FULL
)
