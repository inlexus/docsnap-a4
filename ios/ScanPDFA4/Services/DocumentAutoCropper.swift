import UIKit
import Vision

/// Automatic document boundary detector for iOS.
/// Uses Apple's hardware-accelerated `Vision` (`VNDetectRectanglesRequest`) first,
/// and falls back to adaptive Center-vs-Border luminance/saturation 3-pass projection.
enum DocumentAutoCropper {
    private static let analysisMaxSide: CGFloat = 400.0

    static func detectDocumentBounds(at imageURL: URL) async -> NormalizedCropRect {
        await Task.detached(priority: .userInitiated) {
            guard let data = try? Data(contentsOf: imageURL),
                  let rawImage = UIImage(data: data),
                  let image = rawImage.normalizedUpImage(),
                  let cgImage = image.cgImage else {
                return NormalizedCropRect()
            }

            if let visionRect = detectWithVision(cgImage: cgImage) {
                return visionRect
            }

            return detectWithColorProjection(image: image)
        }.value
    }

    private static func detectWithVision(cgImage: CGImage) -> NormalizedCropRect? {
        let request = VNDetectRectanglesRequest()
        request.minimumConfidence = 0.65
        request.minimumAspectRatio = 0.35
        request.maximumAspectRatio = 1.0
        request.minimumSize = 0.25
        request.maximumObservations = 1

        let handler = VNImageRequestHandler(cgImage: cgImage, orientation: .up, options: [:])
        do {
            try handler.perform([request])
            guard let obs = request.results?.first else { return nil }

            // Convert Vision bottom-left origin to UIKit/SwiftUI top-left origin
            let box = obs.boundingBox
            let pad: CGFloat = 0.008
            let left = max(0.0, min(0.9, box.minX - pad))
            let top = max(0.0, min(0.9, (1.0 - box.maxY) - pad))
            let right = max(left + 0.1, min(1.0, box.maxX + pad))
            let bottom = max(top + 0.1, min(1.0, (1.0 - box.minY) + pad))

            let area = (right - left) * (bottom - top)
            guard area >= 0.20 && area <= 0.95 else { return nil }

            return NormalizedCropRect(left: left, top: top, right: right, bottom: bottom)
        } catch {
            return nil
        }
    }

    private static func detectWithColorProjection(image: UIImage) -> NormalizedCropRect {
        let origSize = image.size
        guard origSize.width >= 40, origSize.height >= 40 else { return NormalizedCropRect() }

        let maxSide = max(origSize.width, origSize.height)
        let scale = min(1.0, analysisMaxSide / maxSide)
        let w = max(40, Int((origSize.width * scale).rounded()))
        let h = max(40, Int((origSize.height * scale).rounded()))

        let bytesPerPixel = 4
        let bytesPerRow = w * bytesPerPixel
        var rawBytes = [UInt8](repeating: 0, count: h * bytesPerRow)

        guard let colorSpace = CGColorSpace(name: CGColorSpace.sRGB),
              let cgImage = image.cgImage else {
            return NormalizedCropRect()
        }

        let drawn = rawBytes.withUnsafeMutableBytes { ptr -> Bool in
            guard let baseAddress = ptr.baseAddress,
                  let ctx = CGContext(
                      data: baseAddress,
                      width: w,
                      height: h,
                      bitsPerComponent: 8,
                      bytesPerRow: bytesPerRow,
                      space: colorSpace,
                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
                  ) else {
                return false
            }
            ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        guard drawn else { return NormalizedCropRect() }

        let count = w * h
        var lum = [Int](repeating: 0, count: count)
        var sat = [Int](repeating: 0, count: count)

        for i in 0..<count {
            let off = i * 4
            let r = Int(rawBytes[off])
            let g = Int(rawBytes[off + 1])
            let b = Int(rawBytes[off + 2])
            lum[i] = (r * 299 + g * 587 + b * 114) / 1000
            sat[i] = max(r, max(g, b)) - min(r, min(g, b))
        }

        let bx = max(2, Int(Double(w) * 0.03))
        let by = max(2, Int(Double(h) * 0.03))
        var borderLums: [Int] = []
        var borderSats: [Int] = []
        var bgRSum = 0, bgGSum = 0, bgBSum = 0, bgCount = 0

        for y in 0..<h {
            let rowOff = y * w
            for x in 0..<w {
                if x < bx || x >= w - bx || y < by || y >= h - by {
                    let idx = rowOff + x
                    borderLums.append(lum[idx])
                    borderSats.append(sat[idx])
                    let off = idx * 4
                    bgRSum += Int(rawBytes[off])
                    bgGSum += Int(rawBytes[off + 1])
                    bgBSum += Int(rawBytes[off + 2])
                    bgCount += 1
                }
            }
        }
        guard bgCount > 0 else { return NormalizedCropRect() }

        borderLums.sort()
        borderSats.sort()
        let bgLumMedian = borderLums[borderLums.count / 2]
        let bgSatMedian = borderSats[borderSats.count / 2]
        let bgR = bgRSum / bgCount
        let bgG = bgGSum / bgCount
        let bgB = bgBSum / bgCount

        let cx0 = Int(Double(w) * 0.32), cx1 = Int(Double(w) * 0.68)
        let cy0 = Int(Double(h) * 0.32), cy1 = Int(Double(h) * 0.68)
        var centerLums: [Int] = []
        var centerSats: [Int] = []
        for y in cy0..<cy1 {
            let rowOff = y * w
            for x in cx0..<cx1 {
                let idx = rowOff + x
                centerLums.append(lum[idx])
                centerSats.append(sat[idx])
            }
        }
        guard !centerLums.isEmpty else { return NormalizedCropRect() }
        centerLums.sort()
        centerSats.sort()
        let paperLum = centerLums[min(centerLums.count - 1, Int(Double(centerLums.count) * 0.65))]
        let paperSat = centerSats[centerSats.count / 2]

        var isPaper = [Bool](repeating: false, count: count)
        let paperIsBrighterNeutral = (paperLum > bgLumMedian + 18) && (paperSat + 10 < bgSatMedian || bgSatMedian > 22)

        if paperIsBrighterNeutral {
            let lumThresh = bgLumMedian + Int(Double(paperLum - bgLumMedian) * 0.42)
            let satThresh = min(55, max(22, max(paperSat + 18, (paperSat + bgSatMedian) / 2 + 4)))
            for i in 0..<count {
                let neutralEnough = sat[i] <= satThresh
                let brightEnough = lum[i] >= lumThresh
                let isDarkInk = lum[i] < lumThresh && sat[i] <= paperSat + 14 && lum[i] < bgLumMedian - 15
                isPaper[i] = (neutralEnough && brightEnough) || isDarkInk
            }
        } else {
            for i in 0..<count {
                let off = i * 4
                let diff = abs(Int(rawBytes[off]) - bgR)
                    + abs(Int(rawBytes[off + 1]) - bgG)
                    + abs(Int(rawBytes[off + 2]) - bgB)
                isPaper[i] = diff > 65
            }
        }

        // 3-pass projection
        let midX0 = Int(Double(w) * 0.2), midX1 = Int(Double(w) * 0.8)
        let midSpanW = max(1, midX1 - midX0)
        var top1 = 0
        while top1 < h {
            var cnt = 0
            let rowOff = top1 * w
            for x in midX0..<midX1 where isPaper[rowOff + x] { cnt += 1 }
            if Double(cnt) >= Double(midSpanW) * 0.45 { break }
            top1 += 1
        }
        var bottom1 = h - 1
        while bottom1 > top1 {
            var cnt = 0
            let rowOff = bottom1 * w
            for x in midX0..<midX1 where isPaper[rowOff + x] { cnt += 1 }
            if Double(cnt) >= Double(midSpanW) * 0.45 { break }
            bottom1 -= 1
        }
        guard Double(bottom1 - top1) >= Double(h) * 0.2 else { return NormalizedCropRect() }

        let spanH = max(1, bottom1 - top1 + 1)
        var leftIdx = 0
        while leftIdx < w {
            var cnt = 0
            for y in top1...bottom1 where isPaper[y * w + leftIdx] { cnt += 1 }
            if Double(cnt) >= Double(spanH) * 0.50 { break }
            leftIdx += 1
        }
        var rightIdx = w - 1
        while rightIdx > leftIdx {
            var cnt = 0
            for y in top1...bottom1 where isPaper[y * w + rightIdx] { cnt += 1 }
            if Double(cnt) >= Double(spanH) * 0.50 { break }
            rightIdx -= 1
        }
        guard Double(rightIdx - leftIdx) >= Double(w) * 0.2 else { return NormalizedCropRect() }

        let spanW = max(1, rightIdx - leftIdx + 1)
        var topIdx = 0
        while topIdx < h {
            var cnt = 0
            let rowOff = topIdx * w
            for x in leftIdx...rightIdx where isPaper[rowOff + x] { cnt += 1 }
            if Double(cnt) >= Double(spanW) * 0.50 { break }
            topIdx += 1
        }
        var bottomIdx = h - 1
        while bottomIdx > topIdx {
            var cnt = 0
            let rowOff = bottomIdx * w
            for x in leftIdx...rightIdx where isPaper[rowOff + x] { cnt += 1 }
            if Double(cnt) >= Double(spanW) * 0.50 { break }
            bottomIdx -= 1
        }
        guard rightIdx > leftIdx, bottomIdx > topIdx else { return NormalizedCropRect() }

        let pad: CGFloat = 0.008
        let normLeft = max(0.0, min(0.9, CGFloat(leftIdx) / CGFloat(w) - pad))
        let normTop = max(0.0, min(0.9, CGFloat(topIdx) / CGFloat(h) - pad))
        let normRight = max(normLeft + 0.1, min(1.0, CGFloat(rightIdx + 1) / CGFloat(w) + pad))
        let normBottom = max(normTop + 0.1, min(1.0, CGFloat(bottomIdx + 1) / CGFloat(h) + pad))

        let area = (normRight - normLeft) * (normBottom - normTop)
        guard area >= 0.20 && area <= 0.95 else { return NormalizedCropRect() }

        return NormalizedCropRect(left: normLeft, top: normTop, right: normRight, bottom: normBottom)
    }
}

extension UIImage {
    /// Normalizes EXIF imageOrientation to `.up` so pixel operations match displayed coordinates.
    func normalizedUpImage() -> UIImage? {
        if imageOrientation == .up { return self }
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1.0
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: size, format: format)
        return renderer.image { _ in
            draw(in: CGRect(origin: .zero, size: size))
        }
    }
}
