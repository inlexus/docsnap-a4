import Foundation
import CoreGraphics

enum DocumentFilter: String, CaseIterable, Identifiable, Equatable {
    case original
    case enhanced
    case blackAndWhite

    var id: String { rawValue }

    var label: String {
        switch self {
        case .original:
            return "Ảnh gốc"
        case .enhanced:
            return "Tăng nét"
        case .blackAndWhite:
            return "Đen trắng"
        }
    }
}

enum A4MarginMode: String, CaseIterable, Identifiable, Equatable {
    case withMargin
    case fullBleed

    var id: String { rawValue }

    var label: String {
        switch self {
        case .withMargin:
            return "Có lề chuẩn (20pt)"
        case .fullBleed:
            return "Tràn lề A4 (0pt)"
        }
    }

    var marginPt: CGFloat {
        switch self {
        case .withMargin:
            return 20.0
        case .fullBleed:
            return 0.0
        }
    }
}

struct NormalizedCropRect: Equatable, Hashable {
    var left: CGFloat = 0.0
    var top: CGFloat = 0.0
    var right: CGFloat = 1.0
    var bottom: CGFloat = 1.0

    var isFull: Bool {
        left <= 0.001 && top <= 0.001 && right >= 0.999 && bottom >= 0.999
    }

    func rotated90Clockwise() -> NormalizedCropRect {
        NormalizedCropRect(
            left: 1.0 - bottom,
            top: left,
            right: 1.0 - top,
            bottom: right
        )
    }
}

struct ScannedPage: Identifiable, Equatable {
    let id: UUID
    let imageURL: URL
    var rotationDegrees: Int
    var filter: DocumentFilter
    var cropRect: NormalizedCropRect

    init(
        id: UUID = UUID(),
        imageURL: URL,
        rotationDegrees: Int = 0,
        filter: DocumentFilter = .original,
        cropRect: NormalizedCropRect = NormalizedCropRect()
    ) {
        self.id = id
        self.imageURL = imageURL
        self.rotationDegrees = rotationDegrees
        self.filter = filter
        self.cropRect = cropRect
    }
}

struct GeneratedPdf: Identifiable, Equatable {
    var id: String { url.path }
    let url: URL
    let displayName: String
    let savedLocationLabel: String
    let pageCount: Int
    let fileSizeBytes: Int64
}

struct SavedPdfItem: Identifiable, Equatable {
    var id: String { url.path }
    let url: URL
    let displayName: String
    let lastModified: Date
    let fileSizeBytes: Int64
    let pageCount: Int
}
