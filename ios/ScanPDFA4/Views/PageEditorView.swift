import SwiftUI
import UIKit

private enum CropDragTarget {
    case topLeft, topRight, bottomLeft, bottomRight
    case leftEdge, rightEdge, topEdge, bottomEdge
}

struct PageEditorView: View {
    let page: ScannedPage
    var onDismiss: () -> Void
    var onSave: (NormalizedCropRect, DocumentFilter, Int) -> Void

    @State private var currentRotation: Int
    @State private var left: CGFloat
    @State private var top: CGFloat
    @State private var right: CGFloat
    @State private var bottom: CGFloat
    @State private var selectedFilter: DocumentFilter
    @State private var basePreviewImage: UIImage? = nil
    @State private var displayedImage: UIImage? = nil
    @State private var activeDragTarget: CropDragTarget? = nil
    @State private var dragStartRect: NormalizedCropRect? = nil

    init(
        page: ScannedPage,
        onDismiss: @escaping () -> Void,
        onSave: @escaping (NormalizedCropRect, DocumentFilter, Int) -> Void
    ) {
        self.page = page
        self.onDismiss = onDismiss
        self.onSave = onSave
        _currentRotation = State(initialValue: page.rotationDegrees)
        _left = State(initialValue: page.cropRect.left)
        _top = State(initialValue: page.cropRect.top)
        _right = State(initialValue: page.cropRect.right)
        _bottom = State(initialValue: page.cropRect.bottom)
        _selectedFilter = State(initialValue: page.filter)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                GeometryReader { outerGeo in
                    ZStack {
                        Color(red: 0.06, green: 0.09, blue: 0.16)
                            .ignoresSafeArea()

                        if let img = displayedImage {
                            let imgAspect = max(0.1, img.size.width / max(1.0, img.size.height))
                            let availW = max(40.0, outerGeo.size.width - 32.0)
                            let availH = max(40.0, outerGeo.size.height - 32.0)
                            let fitSize: CGSize = {
                                if availW / availH > imgAspect {
                                    let h = availH
                                    return CGSize(width: h * imgAspect, height: h)
                                } else {
                                    let w = availW
                                    return CGSize(width: w, height: w / imgAspect)
                                }
                            }()

                            ZStack {
                                Image(uiImage: img)
                                    .resizable()
                                    .frame(width: fitSize.width, height: fitSize.height)

                                cropOverlayCanvas(size: fitSize)
                            }
                            .frame(width: fitSize.width, height: fitSize.height)
                        } else {
                            ProgressView()
                                .tint(.white)
                        }
                    }
                }

                // Bottom toolbar (safe-area aware on all iPhones)
                VStack(spacing: 10) {
                    HStack(spacing: 10) {
                        Button {
                            Task {
                                let detected = await DocumentAutoCropper.detectDocumentBounds(at: page.imageURL)
                                var rotated = detected
                                let steps = (((currentRotation % 360) + 360) % 360) / 90
                                for _ in 0..<steps {
                                    rotated = rotated.rotated90Clockwise()
                                }
                                left = rotated.left
                                top = rotated.top
                                right = rotated.right
                                bottom = rotated.bottom
                            }
                        } label: {
                            Label("Tự động cắt", systemImage: "wand.and.stars")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Color.blue.opacity(0.18))
                        .foregroundStyle(Color.blue)

                        Button {
                            left = 0.0
                            top = 0.0
                            right = 1.0
                            bottom = 1.0
                            selectedFilter = .original
                        } label: {
                            Label("Đặt lại", systemImage: "arrow.counterclockwise")
                                .font(.subheadline.weight(.medium))
                        }
                        .buttonStyle(.bordered)
                    }

                    HStack(spacing: 8) {
                        ForEach(DocumentFilter.allCases) { filter in
                            let isSelected = (selectedFilter == filter)
                            Button {
                                selectedFilter = filter
                            } label: {
                                Text(filter.label)
                                    .font(.caption.weight(isSelected ? .bold : .medium))
                                    .lineLimit(1)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 9)
                                    .background(
                                        RoundedRectangle(cornerRadius: 10)
                                            .fill(isSelected ? Color.blue : Color(UIColor.secondarySystemFill))
                                    )
                                    .foregroundStyle(isSelected ? Color.white : Color.primary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(Color(UIColor.systemBackground))
            }
            .navigationTitle("Cắt & Lọc")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(action: onDismiss) {
                        Image(systemName: "xmark")
                    }
                }
                ToolbarItemGroup(placement: .confirmationAction) {
                    Button {
                        let rotated = NormalizedCropRect(left: left, top: top, right: right, bottom: bottom)
                            .rotated90Clockwise()
                        currentRotation = (currentRotation + 90) % 360
                        left = rotated.left
                        top = rotated.top
                        right = rotated.right
                        bottom = rotated.bottom
                    } label: {
                        Image(systemName: "rotate.right")
                    }

                    Button {
                        onSave(
                            NormalizedCropRect(left: left, top: top, right: right, bottom: bottom),
                            selectedFilter,
                            currentRotation
                        )
                    } label: {
                        Text("Xong")
                            .fontWeight(.bold)
                    }
                }
            }
        }
        .task(id: currentRotation) {
            let loaded = await A4PdfGenerator.loadEditorPreviewImage(
                url: page.imageURL,
                rotationDegrees: currentRotation
            )
            basePreviewImage = loaded
            if let loaded {
                displayedImage = A4PdfGenerator.applyFilter(selectedFilter, to: loaded)
            }
        }
        .onChange(of: selectedFilter) { newFilter in
            if let base = basePreviewImage {
                displayedImage = A4PdfGenerator.applyFilter(newFilter, to: base)
            }
        }
    }

    @ViewBuilder
    private func cropOverlayCanvas(size: CGSize) -> some View {
        Canvas { context, canvasSize in
            let l = left * canvasSize.width
            let t = top * canvasSize.height
            let r = right * canvasSize.width
            let b = bottom * canvasSize.height
            let cw = max(1.0, r - l)
            let ch = max(1.0, b - t)

            let shade = Color.black.opacity(0.58)
            context.fill(Path(CGRect(x: 0, y: 0, width: canvasSize.width, height: t)), with: .color(shade))
            context.fill(Path(CGRect(x: 0, y: b, width: canvasSize.width, height: canvasSize.height - b)), with: .color(shade))
            context.fill(Path(CGRect(x: 0, y: t, width: l, height: ch)), with: .color(shade))
            context.fill(Path(CGRect(x: r, y: t, width: canvasSize.width - r, height: ch)), with: .color(shade))

            // 3x3 Rule-of-thirds alignment grid
            var gridPath = Path()
            for step in 1...2 {
                let gx = l + cw * (CGFloat(step) / 3.0)
                let gy = t + ch * (CGFloat(step) / 3.0)
                gridPath.move(to: CGPoint(x: gx, y: t))
                gridPath.addLine(to: CGPoint(x: gx, y: b))
                gridPath.move(to: CGPoint(x: l, y: gy))
                gridPath.addLine(to: CGPoint(x: r, y: gy))
            }
            context.stroke(gridPath, with: .color(.white.opacity(0.28)), lineWidth: 1.0)

            // Crop rectangle border
            let cropRect = CGRect(x: l, y: t, width: cw, height: ch)
            context.stroke(
                Path(cropRect),
                with: .color(Color(red: 0.22, green: 0.74, blue: 0.97)),
                lineWidth: 2.5
            )

            // 4 corner handles
            let corners = [
                CGPoint(x: l, y: t),
                CGPoint(x: r, y: t),
                CGPoint(x: l, y: b),
                CGPoint(x: r, y: b)
            ]
            for pt in corners {
                let outer = CGRect(x: pt.x - 11, y: pt.y - 11, width: 22, height: 22)
                let inner = CGRect(x: pt.x - 8, y: pt.y - 8, width: 16, height: 16)
                context.fill(Path(ellipseIn: outer), with: .color(.white))
                context.fill(Path(ellipseIn: inner), with: .color(Color(red: 0.11, green: 0.31, blue: 0.85)))
            }
        }
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { value in
                    let w = max(1.0, size.width)
                    let h = max(1.0, size.height)

                    if activeDragTarget == nil {
                        dragStartRect = NormalizedCropRect(left: left, top: top, right: right, bottom: bottom)
                        activeDragTarget = resolveDragTarget(start: value.startLocation, width: w, height: h)
                    }
                    guard let startRect = dragStartRect, let target = activeDragTarget else { return }

                    let dx = value.translation.width / w
                    let dy = value.translation.height / h
                    let minGap: CGFloat = 0.08

                    switch target {
                    case .topLeft:
                        left = min(startRect.right - minGap, max(0.0, startRect.left + dx))
                        top = min(startRect.bottom - minGap, max(0.0, startRect.top + dy))
                    case .topRight:
                        right = max(startRect.left + minGap, min(1.0, startRect.right + dx))
                        top = min(startRect.bottom - minGap, max(0.0, startRect.top + dy))
                    case .bottomLeft:
                        left = min(startRect.right - minGap, max(0.0, startRect.left + dx))
                        bottom = max(startRect.top + minGap, min(1.0, startRect.bottom + dy))
                    case .bottomRight:
                        right = max(startRect.left + minGap, min(1.0, startRect.right + dx))
                        bottom = max(startRect.top + minGap, min(1.0, startRect.bottom + dy))
                    case .leftEdge:
                        left = min(startRect.right - minGap, max(0.0, startRect.left + dx))
                    case .rightEdge:
                        right = max(startRect.left + minGap, min(1.0, startRect.right + dx))
                    case .topEdge:
                        top = min(startRect.bottom - minGap, max(0.0, startRect.top + dy))
                    case .bottomEdge:
                        bottom = max(startRect.top + minGap, min(1.0, startRect.bottom + dy))
                    }
                }
                .onEnded { _ in
                    activeDragTarget = nil
                    dragStartRect = nil
                }
        )
    }

    private func resolveDragTarget(start: CGPoint, width: CGFloat, height: CGFloat) -> CropDragTarget? {
        let lx = left * width
        let rx = right * width
        let ty = top * height
        let by = bottom * height
        let threshold: CGFloat = 38.0

        let corners: [(CropDragTarget, CGPoint)] = [
            (.topLeft, CGPoint(x: lx, y: ty)),
            (.topRight, CGPoint(x: rx, y: ty)),
            (.bottomLeft, CGPoint(x: lx, y: by)),
            (.bottomRight, CGPoint(x: rx, y: by))
        ]
        if let closest = corners.min(by: { hypot($0.1.x - start.x, $0.1.y - start.y) < hypot($1.1.x - start.x, $1.1.y - start.y) }),
           hypot(closest.1.x - start.x, closest.1.y - start.y) <= threshold * 1.4 {
            return closest.0
        }

        if abs(start.x - lx) <= threshold && (ty...by).contains(start.y) { return .leftEdge }
        if abs(start.x - rx) <= threshold && (ty...by).contains(start.y) { return .rightEdge }
        if abs(start.y - ty) <= threshold && (lx...rx).contains(start.x) { return .topEdge }
        if abs(start.y - by) <= threshold && (lx...rx).contains(start.x) { return .bottomEdge }
        return nil
    }
}
