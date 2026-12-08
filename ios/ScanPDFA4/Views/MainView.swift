import SwiftUI
import PhotosUI

struct MainView: View {
    @StateObject private var viewModel = ScanPdfViewModel()

    @State private var showVisionScanner = false
    @State private var showHighResCamera = false
    @State private var showPhotoLibrary = false
    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    @State private var showResetConfirm = false
    @State private var shareFileURL: IdentifiableURL? = nil

    var body: some View {
        TabView(selection: $viewModel.currentTab) {
            scannerTab
                .tabItem {
                    Label("Tạo PDF", systemImage: "doc.viewfinder")
                }
                .badge(viewModel.pages.count)
                .tag(MainTab.scanner)

            historyTab
                .tabItem {
                    Label("Tài liệu", systemImage: "folder")
                }
                .badge(viewModel.savedPdfs.count)
                .tag(MainTab.history)
        }
        .tint(Color(red: 0.11, green: 0.31, blue: 0.85))
        .onAppear {
            viewModel.refreshSavedPdfs()
        }
        .onChange(of: viewModel.currentTab) { newTab in
            if newTab == .history {
                viewModel.refreshSavedPdfs()
            }
        }
        .photosPicker(
            isPresented: $showPhotoLibrary,
            selection: $selectedPhotoItems,
            maxSelectionCount: 50,
            matching: .images
        )
        .onChange(of: selectedPhotoItems) { newItems in
            guard !newItems.isEmpty else { return }
            Task {
                var loadedImages: [UIImage] = []
                for item in newItems {
                    if let data = try? await item.loadTransferable(type: Data.self),
                       let img = UIImage(data: data) {
                        loadedImages.append(img)
                    }
                }
                selectedPhotoItems = []
                viewModel.addCapturedOrPickedImages(loadedImages)
            }
        }
        .fullScreenCover(isPresented: $showVisionScanner) {
            DocumentCameraScannerView(
                onCompleted: { images in
                    showVisionScanner = false
                    viewModel.addVisionScannedImages(images)
                },
                onCancel: {
                    showVisionScanner = false
                },
                onError: { msg in
                    showVisionScanner = false
                    viewModel.errorMessage = msg
                }
            )
            .ignoresSafeArea()
        }
        .fullScreenCover(isPresented: $showHighResCamera) {
            HighResCameraPickerView(
                onCaptured: { image in
                    showHighResCamera = false
                    viewModel.addCapturedOrPickedImages([image])
                },
                onCancel: {
                    showHighResCamera = false
                }
            )
            .ignoresSafeArea()
        }
        .fullScreenCover(
            isPresented: Binding(
                get: { viewModel.editingPage != nil },
                set: { if !$0 { viewModel.editingPageID = nil } }
            )
        ) {
            if let page = viewModel.editingPage {
                PageEditorView(
                    page: page,
                    onDismiss: { viewModel.editingPageID = nil },
                    onSave: { crop, filter, rot in
                        viewModel.updatePageEdit(
                            id: page.id,
                            cropRect: crop,
                            filter: filter,
                            rotationDegrees: rot
                        )
                    }
                )
            }
        }
        .fullScreenCover(item: $viewModel.generatedPdf) { pdf in
            PdfPreviewView(
                generatedPdf: pdf,
                hasWorkspacePages: !viewModel.pages.isEmpty,
                onDismiss: { viewModel.generatedPdf = nil },
                onStartNewDocument: {
                    viewModel.generatedPdf = nil
                    viewModel.clearAllPages()
                }
            )
        }
        .sheet(isPresented: $viewModel.showExportSheet) {
            ExportPdfSheetView(viewModel: viewModel)
                .presentationDetents([.medium, .large])
        }
        .sheet(item: $shareFileURL) { wrapper in
            ShareSheetView(activityItems: [wrapper.url])
        }
        .alert(
            "Thông báo",
            isPresented: Binding(
                get: { viewModel.errorMessage != nil },
                set: { if !$0 { viewModel.errorMessage = nil } }
            )
        ) {
            Button("Đóng", role: .cancel) {
                viewModel.errorMessage = nil
            }
        } message: {
            Text(viewModel.errorMessage ?? "")
        }
        .alert("Bắt đầu tài liệu mới?", isPresented: $showResetConfirm) {
            Button("Làm mới", role: .destructive) {
                viewModel.clearAllPages()
            }
            Button("Hủy", role: .cancel) {}
        } message: {
            Text("Bỏ \(viewModel.pages.count) trang đang soạn hiện tại để tạo bản quét mới? (Các file PDF đã lưu trong mục Tài liệu không bị ảnh hưởng).")
        }
    }

    private var scannerTab: some View {
        NavigationStack {
            Group {
                if viewModel.pages.isEmpty {
                    emptyScannerContent
                } else {
                    workspaceContent
                }
            }
            .background(Color(UIColor.systemGroupedBackground))
            .navigationTitle("ScanPDF A4")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if !viewModel.pages.isEmpty {
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Button {
                            showResetConfirm = true
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "arrow.counterclockwise")
                                Text("Làm mới")
                            }
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Capsule().fill(Color.blue.opacity(0.14)))
                        }
                    }
                }
            }
        }
    }

    private var emptyScannerContent: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                // Hero Gradient Banner
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 6) {
                        Image(systemName: "sparkles")
                            .font(.caption.bold())
                        Text("CHUẨN A4 • ĐỘ NÉT CAO 350+ DPI")
                            .font(.caption2.bold())
                    }
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Capsule().fill(Color.white.opacity(0.18)))

                    Text("Quét & Đóng gói tài liệu PDF A4")
                        .font(.title2.bold())
                        .foregroundStyle(.white)

                    Text("Quét nhiều trang bằng VisionKit sắc nét của iOS, tự động cắt viền, lọc trắng giấy và đóng gói thành 1 file PDF chuẩn khổ in A4 (210 × 297 mm).")
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.92))
                }
                .padding(20)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    RoundedRectangle(cornerRadius: 22)
                        .fill(
                            LinearGradient(
                                colors: [
                                    Color(red: 0.12, green: 0.23, blue: 0.54),
                                    Color(red: 0.11, green: 0.31, blue: 0.85),
                                    Color(red: 0.01, green: 0.52, blue: 0.78)
                                ],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                )
                .shadow(color: Color.blue.opacity(0.22), radius: 8, y: 4)

                Text("Chọn phương thức thêm trang")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(.secondary)
                    .padding(.top, 4)
                    .padding(.leading, 4)

                ActionMethodButton(
                    icon: "doc.viewfinder.fill",
                    title: "Quét thông minh VisionKit (Khuyên dùng)",
                    subtitle: "Trình quét gốc của Apple tự cắt viền, nắn thẳng góc nghiêng & giữ độ nét tối đa",
                    isPrimary: true
                ) {
                    launchVisionScanner()
                }

                ActionMethodButton(
                    icon: "camera.fill",
                    title: "Chụp nét cao (Camera gốc)",
                    subtitle: "Chụp ảnh gốc full độ phân giải + tự động nhận diện viền giấy bằng Vision AI",
                    isPrimary: false
                ) {
                    launchHighResCamera()
                }

                ActionMethodButton(
                    icon: "photo.on.rectangle.angled",
                    title: "Chọn ảnh từ Thư viện",
                    subtitle: "Ghép nhiều ảnh tài liệu có sẵn trong máy thành 1 file PDF A4",
                    isPrimary: false
                ) {
                    showPhotoLibrary = true
                }
            }
            .padding(18)
        }
    }

    private var workspaceContent: some View {
        VStack(spacing: 0) {
            // Quick-add toolbar
            HStack(spacing: 8) {
                Button {
                    launchVisionScanner()
                } label: {
                    Label("Quét thêm", systemImage: "doc.viewfinder")
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .tint(Color(red: 0.11, green: 0.31, blue: 0.85))

                Button {
                    launchHighResCamera()
                } label: {
                    Label("Chụp ảnh", systemImage: "camera")
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                }
                .buttonStyle(.bordered)

                Button {
                    showPhotoLibrary = true
                } label: {
                    Image(systemName: "photo.on.rectangle")
                        .font(.subheadline)
                }
                .buttonStyle(.bordered)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .background(Color(UIColor.systemBackground))

            Divider()

            ScrollView {
                LazyVGrid(
                    columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)],
                    spacing: 12
                ) {
                    ForEach(Array(viewModel.pages.enumerated()), id: \.element.id) { index, page in
                        PageGridCardView(
                            index: index,
                            totalCount: viewModel.pages.count,
                            page: page,
                            onEdit: { viewModel.editingPageID = page.id },
                            onRotate: { viewModel.rotatePage(id: page.id) },
                            onMoveLeft: { viewModel.movePage(at: index, delta: -1) },
                            onMoveRight: { viewModel.movePage(at: index, delta: 1) },
                            onDelete: { viewModel.removePage(id: page.id) }
                        )
                    }
                }
                .padding(12)
            }

            Divider()

            // Compact Export CTA bar
            Button {
                viewModel.openExportSheet()
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "doc.richtext.fill")
                    Text("Xuất PDF A4 (\(viewModel.pages.count) trang)")
                        .fontWeight(.bold)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
            }
            .buttonStyle(.borderedProminent)
            .tint(Color(red: 0.11, green: 0.31, blue: 0.85))
            .controlSize(.large)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(Color(UIColor.systemBackground))
        }
    }

    private var historyTab: some View {
        NavigationStack {
            SavedPdfsHistoryView(
                savedPdfs: viewModel.savedPdfs,
                onPreview: { viewModel.previewSavedPdf($0) },
                onShare: { shareFileURL = IdentifiableURL(url: $0.url) },
                onRename: { item, newName in viewModel.renameSavedPdf(url: item.url, newName: newName) },
                onDelete: { viewModel.deleteSavedPdf(url: $0.url) },
                onGoToScanner: { viewModel.currentTab = .scanner }
            )
            .background(Color(UIColor.systemGroupedBackground))
            .navigationTitle("Tài liệu đã tạo")
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private func launchVisionScanner() {
        if DocumentCameraScannerView.isSupported {
            showVisionScanner = true
        } else {
            launchHighResCamera()
        }
    }

    private func launchHighResCamera() {
        if HighResCameraPickerView.isCameraAvailable {
            showHighResCamera = true
        } else {
            viewModel.errorMessage = "Thiết bị này không có Camera (ví dụ Simulator). Vui lòng chọn ảnh từ Thư viện."
        }
    }
}

private struct IdentifiableURL: Identifiable {
    var id: String { url.path }
    let url: URL
}

private struct ActionMethodButton: View {
    let icon: String
    let title: String
    let subtitle: String
    let isPrimary: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                ZStack {
                    RoundedRectangle(cornerRadius: 14)
                        .fill(isPrimary ? Color(red: 0.11, green: 0.31, blue: 0.85) : Color(UIColor.secondarySystemFill))
                        .frame(width: 50, height: 50)
                    Image(systemName: icon)
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(isPrimary ? Color.white : Color(red: 0.11, green: 0.31, blue: 0.85))
                }

                VStack(alignment: .leading, spacing: 3) {
                    Text(title)
                        .font(.headline)
                        .foregroundStyle(Color.primary)
                        .multilineTextAlignment(.leading)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
            }
            .padding(15)
            .background(
                RoundedRectangle(cornerRadius: 18)
                    .fill(isPrimary ? Color.blue.opacity(0.08) : Color(UIColor.secondarySystemGroupedBackground))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 18)
                    .stroke(
                        isPrimary ? Color(red: 0.11, green: 0.31, blue: 0.85) : Color(UIColor.separator).opacity(0.35),
                        lineWidth: isPrimary ? 1.5 : 1.0
                    )
            )
        }
        .buttonStyle(.plain)
    }
}

private struct PageGridCardView: View {
    let index: Int
    let totalCount: Int
    let page: ScannedPage
    var onEdit: () -> Void
    var onRotate: () -> Void
    var onMoveLeft: () -> Void
    var onMoveRight: () -> Void
    var onDelete: () -> Void

    @State private var thumbnail: UIImage? = nil

    var body: some View {
        VStack(spacing: 0) {
            ZStack {
                Color(UIColor.secondarySystemFill)

                if let thumb = thumbnail {
                    Image(uiImage: thumb)
                        .resizable()
                        .scaledToFit()
                        .background(Color.white)
                        .clipShape(RoundedRectangle(cornerRadius: 4))
                        .shadow(color: .black.opacity(0.14), radius: 3, y: 1)
                        .padding(8)
                } else {
                    ProgressView()
                }

                // Top-left page number badge + Top-right filter/crop tag
                VStack {
                    HStack {
                        Text("\(index + 1)")
                            .font(.caption.bold())
                            .foregroundStyle(.white)
                            .frame(width: 25, height: 25)
                            .background(Circle().fill(Color(red: 0.11, green: 0.31, blue: 0.85)))

                        Spacer()

                        if !page.cropRect.isFull || page.filter != .original {
                            Text(statusText)
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 3)
                                .background(
                                    RoundedRectangle(cornerRadius: 7)
                                        .fill(Color.black.opacity(0.68))
                                )
                        }
                    }
                    Spacer()
                }
                .padding(8)
            }
            .aspectRatio(0.74, contentMode: .fit)
            .contentShape(Rectangle())
            .onTapGesture(perform: onEdit)

            Divider()

            HStack {
                Button(action: onEdit) {
                    Image(systemName: "crop")
                        .foregroundStyle(Color(red: 0.11, green: 0.31, blue: 0.85))
                }
                Spacer()
                Button(action: onRotate) {
                    Image(systemName: "rotate.right")
                }
                Spacer()
                Button(action: onMoveLeft) {
                    Image(systemName: "chevron.left")
                }
                .disabled(index == 0)
                Spacer()
                Button(action: onMoveRight) {
                    Image(systemName: "chevron.right")
                }
                .disabled(index >= totalCount - 1)
                Spacer()
                Button(role: .destructive, action: onDelete) {
                    Image(systemName: "trash")
                }
            }
            .font(.subheadline)
            .padding(.horizontal, 10)
            .padding(.vertical, 9)
            .background(Color(UIColor.secondarySystemGroupedBackground))
        }
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .overlay(
            RoundedRectangle(cornerRadius: 16)
                .stroke(Color(UIColor.separator).opacity(0.35), lineWidth: 1)
        )
        .task(id: "\(page.id)-\(page.rotationDegrees)-\(page.filter.rawValue)-\(page.cropRect.hashValue)") {
            thumbnail = await A4PdfGenerator.loadCardThumbnail(for: page)
        }
    }

    private var statusText: String {
        var parts: [String] = []
        if !page.cropRect.isFull { parts.append("Đã cắt") }
        if page.filter != .original { parts.append(page.filter.label) }
        return parts.joined(separator: " • ")
    }
}

private struct ExportPdfSheetView: View {
    @ObservedObject var viewModel: ScanPdfViewModel

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Tên file PDF")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.secondary)
                        HStack {
                            TextField("Nhập tên file", text: $viewModel.fileName)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                            Text(".pdf")
                                .foregroundStyle(.secondary)
                        }
                        .padding(12)
                        .background(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(Color(UIColor.separator), lineWidth: 1)
                        )
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        Text("Căn lề trang A4 (210 × 297 mm)")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.secondary)
                        Picker("Căn lề", selection: $viewModel.marginMode) {
                            ForEach(A4MarginMode.allCases) { mode in
                                Text(mode.label).tag(mode)
                            }
                        }
                        .pickerStyle(.segmented)
                    }

                    Toggle(isOn: $viewModel.autoLandscape) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Tự động xoay ngang A4")
                                .font(.body.weight(.medium))
                            Text("Dùng khổ A4 ngang nếu ảnh chụp nằm ngang")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }

                    Button {
                        viewModel.generatePdf()
                    } label: {
                        HStack(spacing: 8) {
                            if viewModel.isGenerating {
                                ProgressView().tint(.white)
                                Text("Đang đóng gói PDF A4...")
                            } else {
                                Image(systemName: "doc.richtext.fill")
                                Text("Tạo PDF A4 (\(viewModel.pages.count) trang)")
                                    .fontWeight(.bold)
                            }
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Color(red: 0.11, green: 0.31, blue: 0.85))
                    .controlSize(.large)
                    .disabled(viewModel.isGenerating)
                }
                .padding(20)
            }
            .navigationTitle("Đóng gói PDF cỡ A4")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Đóng") {
                        if !viewModel.isGenerating {
                            viewModel.showExportSheet = false
                        }
                    }
                }
            }
        }
    }
}

private struct SavedPdfsHistoryView: View {
    let savedPdfs: [SavedPdfItem]
    var onPreview: (SavedPdfItem) -> Void
    var onShare: (SavedPdfItem) -> Void
    var onRename: (SavedPdfItem, String) -> Void
    var onDelete: (SavedPdfItem) -> Void
    var onGoToScanner: () -> Void

    @State private var pendingDelete: SavedPdfItem? = nil
    @State private var pendingRename: SavedPdfItem? = nil
    @State private var renameText: String = ""

    var body: some View {
        Group {
            if savedPdfs.isEmpty {
                VStack(spacing: 16) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 22)
                            .fill(Color.blue.opacity(0.12))
                            .frame(width: 82, height: 82)
                        Image(systemName: "folder.fill")
                            .font(.system(size: 36))
                            .foregroundStyle(Color(red: 0.11, green: 0.31, blue: 0.85))
                    }
                    Text("Chưa có tài liệu PDF nào")
                        .font(.title3.bold())
                    Text("Các file PDF A4 tạo xong sẽ lưu tại đây và tự động đồng bộ vào ứng dụng Tệp (Files) trên iPhone.")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 24)
                    Button(action: onGoToScanner) {
                        Label("Tạo file PDF đầu tiên", systemImage: "camera.fill")
                            .fontWeight(.semibold)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Color(red: 0.11, green: 0.31, blue: 0.85))
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                let totalBytes = savedPdfs.reduce(Int64(0)) { $0 + $1.fileSizeBytes }

                ScrollView {
                    LazyVStack(spacing: 12) {
                        HStack {
                            Text("\(savedPdfs.count) tài liệu PDF A4")
                                .font(.footnote.bold())
                            Spacer()
                            Text("Tổng \(FormatHelpers.formatBytes(totalBytes)) • Ứng dụng Tệp")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .background(
                            RoundedRectangle(cornerRadius: 12)
                                .fill(Color.blue.opacity(0.1))
                        )

                        ForEach(savedPdfs) { item in
                            SavedPdfCardRow(
                                item: item,
                                onPreview: { onPreview(item) },
                                onShare: { onShare(item) },
                                onRename: {
                                    var base = item.displayName
                                    if base.lowercased().hasSuffix(".pdf") {
                                        base = String(base.dropLast(4))
                                    }
                                    renameText = base
                                    pendingRename = item
                                },
                                onDelete: { pendingDelete = item }
                            )
                        }
                    }
                    .padding(16)
                }
            }
        }
        .alert(
            "Đổi tên file PDF",
            isPresented: Binding(
                get: { pendingRename != nil },
                set: { if !$0 { pendingRename = nil } }
            )
        ) {
            TextField("Tên mới", text: $renameText)
            Button("Lưu") {
                if let target = pendingRename {
                    onRename(target, renameText)
                }
                pendingRename = nil
            }
            Button("Hủy", role: .cancel) {
                pendingRename = nil
            }
        }
        .alert(
            "Xóa file PDF?",
            isPresented: Binding(
                get: { pendingDelete != nil },
                set: { if !$0 { pendingDelete = nil } }
            )
        ) {
            Button("Xóa", role: .destructive) {
                if let target = pendingDelete {
                    onDelete(target)
                }
                pendingDelete = nil
            }
            Button("Hủy", role: .cancel) {
                pendingDelete = nil
            }
        } message: {
            Text("Bạn có chắc muốn xóa \"\(pendingDelete?.displayName ?? "")\"?")
        }
    }
}

private struct SavedPdfCardRow: View {
    let item: SavedPdfItem
    var onPreview: () -> Void
    var onShare: () -> Void
    var onRename: () -> Void
    var onDelete: () -> Void

    @State private var firstPageThumb: UIImage? = nil

    var body: some View {
        VStack(spacing: 10) {
            HStack(spacing: 12) {
                ZStack {
                    RoundedRectangle(cornerRadius: 8)
                        .fill(Color(UIColor.secondarySystemFill))
                    if let thumb = firstPageThumb {
                        Image(uiImage: thumb)
                            .resizable()
                            .scaledToFill()
                            .frame(width: 56, height: 78)
                            .clipped()
                            .clipShape(RoundedRectangle(cornerRadius: 8))
                    } else {
                        Image(systemName: "doc.richtext.fill")
                            .font(.title2)
                            .foregroundStyle(Color(red: 0.11, green: 0.31, blue: 0.85))
                    }
                }
                .frame(width: 56, height: 78)
                .overlay(
                    RoundedRectangle(cornerRadius: 8)
                        .stroke(Color(UIColor.separator).opacity(0.4), lineWidth: 1)
                )

                VStack(alignment: .leading, spacing: 5) {
                    Text(item.displayName)
                        .font(.headline)
                        .lineLimit(1)

                    HStack(spacing: 6) {
                        Text("\(item.pageCount) trang A4")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(Color(red: 0.11, green: 0.31, blue: 0.85))
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(
                                RoundedRectangle(cornerRadius: 6)
                                    .fill(Color.blue.opacity(0.12))
                            )
                        Text(FormatHelpers.formatBytes(item.fileSizeBytes))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }

                    Text(FormatHelpers.formatDate(item.lastModified))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
            }
            .contentShape(Rectangle())
            .onTapGesture(perform: onPreview)

            Divider()

            HStack {
                Button(action: onPreview) {
                    Label("Xem", systemImage: "eye")
                        .font(.footnote.weight(.medium))
                }
                Spacer()
                Button(action: onShare) {
                    Label("Chia sẻ", systemImage: "square.and.arrow.up")
                        .font(.footnote.weight(.medium))
                }
                Spacer()
                Button(action: onRename) {
                    Image(systemName: "pencil")
                        .font(.subheadline)
                }
                .padding(.trailing, 8)
                Button(role: .destructive, action: onDelete) {
                    Image(systemName: "trash")
                        .font(.subheadline)
                }
            }
        }
        .padding(13)
        .background(
            RoundedRectangle(cornerRadius: 16)
                .fill(Color(UIColor.secondarySystemGroupedBackground))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16)
                .stroke(Color(UIColor.separator).opacity(0.35), lineWidth: 1)
        )
        .task(id: "\(item.url.path)-\(item.lastModified.timeIntervalSince1970)") {
            firstPageThumb = await A4PdfGenerator.renderFirstPageThumbnail(at: item.url)
        }
    }
}
