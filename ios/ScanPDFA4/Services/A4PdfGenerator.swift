import UIKit
import PDFKit
import CoreImage
import CoreImage.CIFilterBuiltins

enum PdfGenerationError: LocalizedError {
    case emptyPages
    case imageLoadFailed(Int)
    case invalidFileName
    case renameFailed

    var errorDescription: String? {
        switch self {
        case .emptyPages:
            return "Chưa có trang nào để đóng gói PDF."
        case .imageLoadFailed(let page):
            return "Không thể đọc dữ liệu ảnh ở trang \(page)."
        case .invalidFileName:
            return "Tên file PDF không hợp lệ."
        case .renameFailed:
            return "Không thể đổi tên file PDF."
        }
    }
}

enum A4PdfGenerator {
    // Standard ISO 216 A4 size in PostScript points (72 DPI): 210mm x 297mm
    static let a4WidthPt: CGFloat = 595.2
    static let a4HeightPt: CGFloat = 841.8
    private static let maxBitmapSidePx: CGFloat = 4096.0
    private static let ciContext = CIContext(options: [.useSoftwareRenderer: false])

    static func pdfStorageDirectory() -> URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: docs, withIntermediateDirectories: true)
        return docs
    }

    static func tempScansDirectory() -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("scans", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    /// Saves a newly captured/imported UIImage to temporary disk storage normalized to `.up` at high JPEG quality.
    static func persistCapturedImage(_ image: UIImage) -> URL? {
        guard let normalized = image.normalizedUpImage(),
              let data = normalized.jpegData(compressionQuality: 0.95) else {
            return nil
        }
        let url = tempScansDirectory().appendingPathComponent("scan_\(UUID().uuidString).jpg")
        do {
            try data.write(to: url, options: .atomic)
            return url
        } catch {
            return nil
        }
    }

    static func generateA4Pdf(
        pages: [ScannedPage],
        rawFileName: String,
        marginMode: A4MarginMode,
        autoLandscape: Bool
    ) async throws -> GeneratedPdf {
        guard !pages.isEmpty else { throw PdfGenerationError.emptyPages }

        return try await Task.detached(priority: .userInitiated) {
            let cleanBase = sanitizeFileName(rawFileName)
            let desiredName: String
            if cleanBase.lowercased().hasSuffix(".pdf") {
                desiredName = cleanBase
            } else {
                desiredName = "\(cleanBase).pdf"
            }

            let storageDir = pdfStorageDirectory()
            let targetURL = uniqueFileURL(in: storageDir, desiredName: desiredName)

            let pdfMeta: [CFString: Any] = [
                kCGPDFContextCreator: "ScanPDF A4 iOS",
                kCGPDFContextTitle: targetURL.deletingPathExtension().lastPathComponent
            ]
            let format = UIGraphicsPDFRendererFormat()
            format.documentInfo = pdfMeta as [String: Any]

            let defaultBounds = CGRect(x: 0, y: 0, width: a4WidthPt, height: a4HeightPt)
            let renderer = UIGraphicsPDFRenderer(bounds: defaultBounds, format: format)

            var pageRenderError: Error? = nil

            try renderer.writePDF(to: targetURL) { context in
                for (index, page) in pages.enumerated() {
                    if pageRenderError != nil { break }
                    autoreleasepool {
                        guard let processed = loadProcessedImage(
                            page: page,
                            maxSideLimit: maxBitmapSidePx,
                            applyFilter: true
                        ) else {
                            pageRenderError = PdfGenerationError.imageLoadFailed(index + 1)
                            return
                        }

                        let imgSize = processed.size
                        let useLandscape = autoLandscape && imgSize.width > imgSize.height
                        let pageW = useLandscape ? a4HeightPt : a4WidthPt
                        let pageH = useLandscape ? a4WidthPt : a4HeightPt
                        let pageBounds = CGRect(x: 0, y: 0, width: pageW, height: pageH)

                        context.beginPage(withBounds: pageBounds, pageInfo: [:])

                        let cgCtx = context.cgContext
                        cgCtx.setFillColor(UIColor.white.cgColor)
                        cgCtx.fill(pageBounds)
                        cgCtx.interpolationQuality = .high

                        let margin = marginMode.marginPt
                        let contentW = max(1.0, pageW - margin * 2.0)
                        let contentH = max(1.0, pageH - margin * 2.0)

                        let scale = min(contentW / imgSize.width, contentH / imgSize.height)
                        let drawnW = imgSize.width * scale
                        let drawnH = imgSize.height * scale
                        let destRect = CGRect(
                            x: (pageW - drawnW) / 2.0,
                            y: (pageH - drawnH) / 2.0,
                            width: drawnW,
                            height: drawnH
                        )

                        processed.draw(in: destRect)
                    }
                }
            }

            if let err = pageRenderError {
                try? FileManager.default.removeItem(at: targetURL)
                throw err
            }

            let attrs = try? FileManager.default.attributesOfItem(atPath: targetURL.path)
            let fileSize = (attrs?[.size] as? NSNumber)?.int64Value ?? 0

            return GeneratedPdf(
                url: targetURL,
                displayName: targetURL.lastPathComponent,
                savedLocationLabel: "Tệp > Trên iPhone của tôi > ScanPDF A4",
                pageCount: pages.count,
                fileSizeBytes: fileSize
            )
        }.value
    }

    static func listSavedPdfs() async -> [SavedPdfItem] {
        await Task.detached(priority: .utility) {
            let dir = pdfStorageDirectory()
            guard let urls = try? FileManager.default.contentsOfDirectory(
                at: dir,
                includingPropertiesForKeys: [.contentModificationDateKey, .fileSizeKey],
                options: [.skipsHiddenFiles]
            ) else {
                return []
            }

            let pdfURLs = urls.filter { $0.pathExtension.lowercased() == "pdf" }
            let items: [SavedPdfItem] = pdfURLs.map { url in
                let res = try? url.resourceValues(forKeys: [.contentModificationDateKey, .fileSizeKey])
                let modDate = res?.contentModificationDate ?? Date.distantPast
                let size = Int64(res?.fileSize ?? 0)
                let count = PDFDocument(url: url)?.pageCount ?? 0
                return SavedPdfItem(
                    url: url,
                    displayName: url.lastPathComponent,
                    lastModified: modDate,
                    fileSizeBytes: size,
                    pageCount: count
                )
            }
            return items.sorted { $0.lastModified > $1.lastModified }
        }.value
    }

    static func deleteSavedPdf(at url: URL) async -> Bool {
        await Task.detached(priority: .utility) {
            (try? FileManager.default.removeItem(at: url)) != nil
        }.value
    }

    static func renameSavedPdf(at url: URL, newRawName: String) async throws -> URL {
        try await Task.detached(priority: .userInitiated) {
            var clean = sanitizeFileName(newRawName)
            if clean.lowercased().hasSuffix(".pdf") {
                clean = String(clean.dropLast(4))
            }
            guard !clean.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                throw PdfGenerationError.invalidFileName
            }
            let desiredName = "\(clean).pdf"
            if url.lastPathComponent.caseInsensitiveCompare(desiredName) == .orderedSame {
                return url
            }
            let dest = uniqueFileURL(in: url.deletingLastPathComponent(), desiredName: desiredName)
            do {
                try FileManager.default.moveItem(at: url, to: dest)
                return dest
            } catch {
                throw PdfGenerationError.renameFailed
            }
        }.value
    }

    static func renderFirstPageThumbnail(at url: URL, targetWidth: CGFloat = 240.0) async -> UIImage? {
        await Task.detached(priority: .utility) {
            guard let doc = PDFDocument(url: url),
                  let page = doc.page(at: 0) else {
                return nil
            }
            let rect = page.bounds(for: .mediaBox)
            guard rect.width > 0, rect.height > 0 else { return nil }
            let scale = targetWidth / rect.width
            let size = CGSize(width: targetWidth, height: max(1.0, rect.height * scale))
            return page.thumbnail(of: size, for: .mediaBox)
        }.value
    }

    static func loadCardThumbnail(for page: ScannedPage, maxSide: CGFloat = 700.0) async -> UIImage? {
        await Task.detached(priority: .userInitiated) {
            loadProcessedImage(page: page, maxSideLimit: maxSide, applyFilter: true)
        }.value
    }

    static func loadEditorPreviewImage(url: URL, rotationDegrees: Int, maxSide: CGFloat = 1600.0) async -> UIImage? {
        await Task.detached(priority: .userInitiated) {
            let tempPage = ScannedPage(
                imageURL: url,
                rotationDegrees: rotationDegrees,
                filter: .original,
                cropRect: NormalizedCropRect()
            )
            return loadProcessedImage(page: tempPage, maxSideLimit: maxSide, applyFilter: false)
        }.value
    }

    static func applyFilter(_ filter: DocumentFilter, to image: UIImage) -> UIImage {
        guard filter != .original, let cgImg = image.cgImage else { return image }
        let ciInput = CIImage(cgImage: cgImg)
        let controls = CIFilter.colorControls()
        controls.inputImage = ciInput

        switch filter {
        case .original:
            return image
        case .enhanced:
            controls.saturation = 1.02
            controls.contrast = 1.32
            controls.brightness = 0.04
        case .blackAndWhite:
            controls.saturation = 0.0
            controls.contrast = 1.58
            controls.brightness = 0.06
        }

        guard let output = controls.outputImage,
              let outCG = ciContext.createCGImage(output, from: ciInput.extent) else {
            return image
        }
        return UIImage(cgImage: outCG, scale: 1.0, orientation: .up)
    }

    private static func loadProcessedImage(
        page: ScannedPage,
        maxSideLimit: CGFloat,
        applyFilter: Bool
    ) -> UIImage? {
        guard let data = try? Data(contentsOf: page.imageURL),
              let raw = UIImage(data: data),
              let upImage = raw.normalizedUpImage() else {
            return nil
        }

        // Downscale if larger than maxSideLimit
        let baseImage: UIImage
        let longest = max(upImage.size.width, upImage.size.height)
        if longest > maxSideLimit {
            let ratio = maxSideLimit / longest
            let newSize = CGSize(
                width: max(1.0, (upImage.size.width * ratio).rounded()),
                height: max(1.0, (upImage.size.height * ratio).rounded())
            )
            let fmt = UIGraphicsImageRendererFormat.default()
            fmt.scale = 1.0
            fmt.opaque = true
            baseImage = UIGraphicsImageRenderer(size: newSize, format: fmt).image { _ in
                upImage.draw(in: CGRect(origin: .zero, size: newSize))
            }
        } else {
            baseImage = upImage
        }

        // Apply user rotation
        let rot = ((page.rotationDegrees % 360) + 360) % 360
        let oriented = rotateImage(baseImage, degrees: rot)

        // Apply normalized crop rect
        let cropped: UIImage
        if page.cropRect.isFull || oriented.cgImage == nil {
            cropped = oriented
        } else if let cg = oriented.cgImage {
            let imgW = CGFloat(cg.width)
            let imgH = CGFloat(cg.height)
            let l = max(0.0, min(0.95, page.cropRect.left))
            let t = max(0.0, min(0.95, page.cropRect.top))
            let r = max(l + 0.05, min(1.0, page.cropRect.right))
            let b = max(t + 0.05, min(1.0, page.cropRect.bottom))

            let cropRectPx = CGRect(
                x: (l * imgW).rounded(),
                y: (t * imgH).rounded(),
                width: max(1.0, ((r - l) * imgW).rounded()),
                height: max(1.0, ((b - t) * imgH).rounded())
            ).intersection(CGRect(x: 0, y: 0, width: imgW, height: imgH))

            if let cutCG = cg.cropping(to: cropRectPx) {
                cropped = UIImage(cgImage: cutCG, scale: 1.0, orientation: .up)
            } else {
                cropped = oriented
            }
        } else {
            cropped = oriented
        }

        return applyFilter ? self.applyFilter(page.filter, to: cropped) : cropped
    }

    private static func rotateImage(_ image: UIImage, degrees: Int) -> UIImage {
        guard degrees != 0 else { return image }
        let radians = CGFloat(degrees) * .pi / 180.0
        let swapAxes = (degrees == 90 || degrees == 270)
        let newSize = swapAxes
            ? CGSize(width: image.size.height, height: image.size.width)
            : image.size

        let fmt = UIGraphicsImageRendererFormat.default()
        fmt.scale = 1.0
        fmt.opaque = true
        return UIGraphicsImageRenderer(size: newSize, format: fmt).image { ctx in
            let cg = ctx.cgContext
            cg.translateBy(x: newSize.width / 2.0, y: newSize.height / 2.0)
            cg.rotate(by: radians)
            image.draw(
                in: CGRect(
                    x: -image.size.width / 2.0,
                    y: -image.size.height / 2.0,
                    width: image.size.width,
                    height: image.size.height
                )
            )
        }
    }

    private static func uniqueFileURL(in dir: URL, desiredName: String) -> URL {
        var candidate = dir.appendingPathComponent(desiredName)
        if !FileManager.default.fileExists(atPath: candidate.path) {
            return candidate
        }
        let base: String
        if desiredName.lowercased().hasSuffix(".pdf") {
            base = String(desiredName.dropLast(4))
        } else {
            base = desiredName
        }
        var counter = 1
        while FileManager.default.fileExists(atPath: candidate.path) {
            candidate = dir.appendingPathComponent("\(base)_\(counter).pdf")
            counter += 1
        }
        return candidate
    }

    private static func sanitizeFileName(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let fallback: String
        if trimmed.isEmpty {
            let fmt = DateFormatter()
            fmt.dateFormat = "yyyyMMdd_HHmmss"
            fallback = "TaiLieu_\(fmt.string(from: Date()))"
        } else {
            fallback = trimmed
        }
        let invalid = CharacterSet(charactersIn: "\\/:*?\"<>|")
        return fallback.components(separatedBy: invalid).joined(separator: "_")
    }
}
