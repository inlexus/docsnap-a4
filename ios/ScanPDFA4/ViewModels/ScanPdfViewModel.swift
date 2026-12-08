import Foundation
import UIKit
import SwiftUI

enum MainTab: Hashable {
    case scanner
    case history
}

@MainActor
final class ScanPdfViewModel: ObservableObject {
    @Published var currentTab: MainTab = .scanner
    @Published var pages: [ScannedPage] = []
    @Published var fileName: String = ScanPdfViewModel.defaultPdfName()
    @Published var marginMode: A4MarginMode = .withMargin
    @Published var autoLandscape: Bool = false
    @Published var showExportSheet: Bool = false
    @Published var isGenerating: Bool = false
    @Published var generatedPdf: GeneratedPdf? = nil
    @Published var savedPdfs: [SavedPdfItem] = []
    @Published var editingPageID: UUID? = nil
    @Published var errorMessage: String? = nil

    static func defaultPdfName() -> String {
        let fmt = DateFormatter()
        fmt.dateFormat = "yyyyMMdd_HHmmss"
        return "TaiLieu_\(fmt.string(from: Date()))"
    }

    var editingPage: ScannedPage? {
        guard let id = editingPageID else { return nil }
        return pages.first(where: { $0.id == id })
    }

    func refreshSavedPdfs() {
        Task {
            let items = await A4PdfGenerator.listSavedPdfs()
            self.savedPdfs = items
        }
    }

    /// VisionKit scanner already crops & perspective-corrects each scanned sheet at high resolution.
    func addVisionScannedImages(_ images: [UIImage]) {
        guard !images.isEmpty else { return }
        Task {
            var added: [ScannedPage] = []
            for img in images {
                if let url = A4PdfGenerator.persistCapturedImage(img) {
                    added.append(ScannedPage(imageURL: url))
                }
            }
            if !added.isEmpty {
                self.currentTab = .scanner
                self.pages.append(contentsOf: added)
            }
        }
    }

    /// Camera photos and library photos run automatic document edge detection (`Vision` + color projection).
    func addCapturedOrPickedImages(_ images: [UIImage]) {
        guard !images.isEmpty else { return }
        Task {
            var added: [ScannedPage] = []
            for img in images {
                if let url = A4PdfGenerator.persistCapturedImage(img) {
                    let crop = await DocumentAutoCropper.detectDocumentBounds(at: url)
                    added.append(ScannedPage(imageURL: url, cropRect: crop))
                }
            }
            if !added.isEmpty {
                self.currentTab = .scanner
                self.pages.append(contentsOf: added)
            }
        }
    }

    func removePage(id: UUID) {
        pages.removeAll { $0.id == id }
    }

    func movePage(at index: Int, delta: Int) {
        let target = index + delta
        guard pages.indices.contains(index), pages.indices.contains(target) else { return }
        let item = pages.remove(at: index)
        pages.insert(item, at: target)
    }

    func rotatePage(id: UUID) {
        guard let idx = pages.firstIndex(where: { $0.id == id }) else { return }
        pages[idx].rotationDegrees = (pages[idx].rotationDegrees + 90) % 360
        pages[idx].cropRect = pages[idx].cropRect.rotated90Clockwise()
    }

    func updatePageEdit(
        id: UUID,
        cropRect: NormalizedCropRect,
        filter: DocumentFilter,
        rotationDegrees: Int
    ) {
        if let idx = pages.firstIndex(where: { $0.id == id }) {
            pages[idx].cropRect = cropRect
            pages[idx].filter = filter
            pages[idx].rotationDegrees = rotationDegrees
        }
        editingPageID = nil
    }

    func clearAllPages() {
        pages.removeAll()
        fileName = Self.defaultPdfName()
        showExportSheet = false
    }

    func openExportSheet() {
        if fileName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            fileName = Self.defaultPdfName()
        }
        showExportSheet = true
    }

    func generatePdf() {
        guard !pages.isEmpty, !isGenerating else { return }
        isGenerating = true
        let pagesSnapshot = pages
        let rawName = fileName
        let mode = marginMode
        let landscape = autoLandscape

        Task {
            do {
                let result = try await A4PdfGenerator.generateA4Pdf(
                    pages: pagesSnapshot,
                    rawFileName: rawName,
                    marginMode: mode,
                    autoLandscape: landscape
                )
                let updatedHistory = await A4PdfGenerator.listSavedPdfs()
                self.isGenerating = false
                self.showExportSheet = false
                self.savedPdfs = updatedHistory
                self.generatedPdf = result
                self.fileName = Self.defaultPdfName()
            } catch {
                self.isGenerating = false
                self.errorMessage = error.localizedDescription
            }
        }
    }

    func previewSavedPdf(_ item: SavedPdfItem) {
        generatedPdf = GeneratedPdf(
            url: item.url,
            displayName: item.displayName,
            savedLocationLabel: "Tệp > Trên iPhone của tôi > ScanPDF A4",
            pageCount: item.pageCount,
            fileSizeBytes: item.fileSizeBytes
        )
    }

    func renameSavedPdf(url: URL, newName: String) {
        Task {
            do {
                _ = try await A4PdfGenerator.renameSavedPdf(at: url, newRawName: newName)
                let items = await A4PdfGenerator.listSavedPdfs()
                self.savedPdfs = items
            } catch {
                self.errorMessage = error.localizedDescription
            }
        }
    }

    func deleteSavedPdf(url: URL) {
        Task {
            _ = await A4PdfGenerator.deleteSavedPdf(at: url)
            let items = await A4PdfGenerator.listSavedPdfs()
            self.savedPdfs = items
        }
    }
}
