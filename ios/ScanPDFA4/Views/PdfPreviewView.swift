import SwiftUI

struct PdfPreviewView: View {
    let generatedPdf: GeneratedPdf
    let hasWorkspacePages: Bool
    var onDismiss: () -> Void
    var onStartNewDocument: () -> Void

    @State private var showShareSheet = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                // Status banner
                HStack(spacing: 10) {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundStyle(Color.blue)
                        .font(.title3)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("File PDF chuẩn A4 sẵn sàng (\(generatedPdf.pageCount) trang • \(FormatHelpers.formatBytes(generatedPdf.fileSizeBytes)))")
                            .font(.caption.weight(.semibold))
                        Text("Lưu tại: \(generatedPdf.savedLocationLabel)")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(Color.blue.opacity(0.1))

                // Native PDFKit viewer (supports pinch-to-zoom & page shadows)
                NativePdfKitView(url: generatedPdf.url)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                // Safe-area bottom action bar
                HStack(spacing: 12) {
                    Button {
                        showShareSheet = true
                    } label: {
                        Label("Chia sẻ / Lưu vào Tệp", systemImage: "square.and.arrow.up")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Color(red: 0.11, green: 0.31, blue: 0.85))
                }
                .padding(16)
                .background(Color(UIColor.systemBackground))
            }
            .navigationTitle(generatedPdf.displayName)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(action: onDismiss) {
                        Image(systemName: "xmark")
                    }
                }
                if hasWorkspacePages {
                    ToolbarItem(placement: .confirmationAction) {
                        Button(action: onStartNewDocument) {
                            Label("Bản mới", systemImage: "doc.badge.plus")
                        }
                    }
                }
            }
            .sheet(isPresented: $showShareSheet) {
                ShareSheetView(activityItems: [generatedPdf.url])
            }
        }
    }
}

enum FormatHelpers {
    static func formatBytes(_ bytes: Int64) -> String {
        if bytes < 1024 { return "\(bytes) B" }
        let kb = Double(bytes) / 1024.0
        if kb < 1024.0 { return String(format: "%.1f KB", kb) }
        let mb = kb / 1024.0
        return String(format: "%.2f MB", mb)
    }

    static func formatDate(_ date: Date) -> String {
        let fmt = DateFormatter()
        fmt.dateFormat = "dd/MM/yyyy HH:mm"
        return fmt.string(from: date)
    }
}
