# Hướng dẫn Build & Cài đặt ScanPDF A4 cho iOS (iPhone / iPad)

Dự án trong thư mục `ios/` là phiên bản **Native iOS (Swift + SwiftUI + VisionKit + PDFKit)** đầy đủ tính năng tương đương bản Android **v1.4.0**:
- **Quét thông minh VisionKit (`VNDocumentCameraViewController`)**: Trình quét tài liệu gốc của Apple — tự động bắt viền, nắn thẳng góc nghiêng, khử bóng và giữ nguyên độ phân giải cao.
- **Chụp nét cao & Nhập ảnh Thư viện (`PhotosPicker`)**: Tự động nhận diện khung giấy bằng Apple **Vision AI (`VNDetectRectanglesRequest`)** kết hợp thuật toán phân tách giấy/nền bàn 3 bước.
- **Cắt & Lọc ảnh trực quan**: Kéo 4 góc hoặc 4 cạnh với lưới căn lề 3×3, xoay 90°, bộ lọc **Ảnh gốc / Tăng nét / Đen trắng** bằng `CoreImage`.
- **Đóng gói PDF chuẩn khổ A4 (`UIGraphicsPDFRenderer`)**: Kích thước chuẩn ISO 216 A4 (`595.2 × 841.8 pt` / `210 × 297 mm`), độ phân giải ảnh lên tới `4096px` (~350+ DPI), tùy chọn lề `20pt` hoặc tràn lề `0pt`, tự động xoay ngang A4.
- **Kho Tài liệu & Đồng bộ ứng dụng Tệp (Files)**: Xem trước mượt mà bằng `PDFKit` (hỗ trợ zoom 2 ngón tay), đổi tên, xóa, chia sẻ qua AirDrop / Zalo / Mail, và tự động hiển thị trong ứng dụng **Tệp (Files) > Trên iPhone của tôi > ScanPDF A4**.

---

## Cách 1: Build file `.ipa` từ máy Windows qua GitHub Actions (Không cần máy Mac)

Vì Apple chỉ cho phép biên dịch iOS bằng Xcode trên macOS, dự án đã cấu hình sẵn workflow [`.github/workflows/build-ios.yml`](../.github/workflows/build-ios.yml) để máy chủ macOS miễn phí của GitHub tự động build ra file `.ipa`.

### Bước 1: Đẩy dự án lên GitHub
Chạy các lệnh sau trong thư mục gốc của dự án (`e:\0.Antigravity\APK scanPDF`):

```powershell
git init
git add .
git commit -m "Add Android and iOS ScanPDF A4 apps"
git branch -M main
git remote add origin https://github.com/<TEN_TAI_KHOAN>/<TEN_REPO>.git
git push -u origin main
```

*(Mẹo: Tạo repository chế độ **Public** trên GitHub để được dùng máy chủ `macos-15` hoàn toàn miễn phí không giới hạn phút build).*

### Bước 2: Tải file `ScanPDF-A4-iOS-v1.4.0.ipa`
1. Mở trang GitHub repository của bạn → vào tab **Actions**.
2. Chọn workflow **Build iOS IPA (ScanPDF A4)** (hoặc bấm **Run workflow**).
3. Chờ khoảng 2–3 phút để GitHub build xong → kéo xuống mục **Artifacts** → tải **`ScanPDF-A4-iOS-IPA`** về máy và giải nén lấy file `ScanPDF-A4-iOS-v1.4.0.ipa`.

### Bước 3: Cài file `.ipa` lên iPhone ngay trên Windows (Miễn phí bằng Sideloadly / AltStore)
1. Cài **iTunes** và **iCloud** (bản tải trực tiếp từ trang chủ Apple, không phải bản Microsoft Store) trên Windows, rồi cài công cụ **[Sideloadly](https://sideloadly.io/)**.
2. Cắm cáp nối iPhone vào máy tính Windows (bấm *Tin cậy / Trust* trên iPhone).
3. Mở **Sideloadly**:
   - Kéo thả file `ScanPDF-A4-iOS-v1.4.0.ipa` vào ô **IPA**.
   - Nhập **Apple ID** cá nhân miễn phí của bạn (Sideloadly dùng Apple ID này để ký chứng chỉ cá nhân 7 ngày của Apple).
   - Bấm **Start** để cài ứng dụng lên iPhone.
4. Trên iPhone, vào **Cài đặt > Cài đặt chung > Quản lý VPN & Thiết bị** → chọn Apple ID của bạn → bấm **Tin cậy (Trust)**.
   *(Trên iOS 16+, bật thêm **Chế độ nhà phát triển / Developer Mode** tại **Cài đặt > Quyền riêng tư & Bảo mật > Chế độ nhà phát triển**).*

---

## Cách 2: Mở và chạy trực tiếp trên máy Mac bằng Xcode

Nếu bạn có máy Mac cài sẵn Xcode 15 hoặc Xcode 16:

```bash
cd ios
brew install xcodegen
xcodegen generate
open ScanPDFA4.xcodeproj
```

Trong Xcode, chọn tab **Signing & Capabilities** → chọn **Team** (Apple ID cá nhân của bạn) → cắm iPhone vào và bấm **Run (⌘R)**.
