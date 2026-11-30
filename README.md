# ParkGuard AI

**Ứng dụng Android hỗ trợ nhận diện biển số xe bằng AI on-device và quản lý vi phạm đỗ xe trong khuôn viên Trường Đại học Cửu Long.**

[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20(API%2029--36)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Language](https://img.shields.io/badge/Language-Java%2011-007396?style=flat-square&logo=openjdk&logoColor=white)](https://openjdk.org/)
[![AI](https://img.shields.io/badge/AI-YOLO11n%20TFLite%20%2B%20ML%20Kit%20OCR-E86A24?style=flat-square)](docs/06-AI-PIPELINE.md)
[![Backend](https://img.shields.io/badge/Backend-Firebase%20%2B%20Cloudinary-FFCA28?style=flat-square&logo=firebase&logoColor=black)](docs/04-DATABASE-DESIGN.md)
[![Map](https://img.shields.io/badge/Map-MapLibre%20GL%20%2B%20OpenFreeMap-0B3B78?style=flat-square)](https://maplibre.org/)

---

## Mục lục

- [Tổng quan & Nguyên tắc nghiệp vụ](#tổng-quan--nguyên-tắc-nghiệp-vụ)
- [Kiến trúc hệ thống](#kiến-trúc-hệ-thống)
- [Chức năng theo 3 phân hệ vai trò](#chức-năng-theo-3-phân-hệ-vai-trò)
- [Pipeline AI & Thông số mô hình](#pipeline-ai--thông-số-mô-hình)
- [Công nghệ & Thư viện sử dụng](#công-nghệ--thư-viện-sử-dụng)
- [Bảo mật & Phân quyền dữ liệu](#bảo-mật--phân-quyền-dữ-liệu)
- [Cấu trúc dự án & Tài liệu kỹ thuật](#cấu-trúc-dự-án--tài-liệu-kỹ-thuật)
- [Hướng dẫn cài đặt, biên dịch & kiểm thử](#hướng-dẫn-cài-đặt-biên-dịch--kiểm-thử)
- [Thông tin đồ án](#thông-tin-đồ-án)

---

## Tổng quan & Nguyên tắc nghiệp vụ

**ParkGuard AI** số hóa quy trình tuần tra, phát hiện biển số và ghi nhận vi phạm đỗ xe ngay trên điện thoại Android cho ba nhóm người dùng (`STUDENT`, `SECURITY_GUARD`, `ADMIN`) trong phạm vi khuôn viên Trường Đại học Cửu Long.

> [!IMPORTANT]
> **Nguyên tắc Human-in-the-loop:** Mô hình YOLO11n chỉ định vị vùng biển số và Google ML Kit OCR chỉ gợi ý chuỗi ký tự. **Nhân viên bảo vệ** luôn là người kiểm tra ảnh cắt, chỉnh sửa ký tự nếu cần, chọn loại vi phạm và xác nhận hồ sơ cuối cùng. Hệ thống không tự suy luận hành vi đỗ sai chỉ từ hình ảnh và không dùng biển số thô làm căn cứ tự động gắn chủ sở hữu.

---

## Kiến trúc hệ thống

Ứng dụng được xây dựng trên nền tảng **Java 11 + XML/ViewBinding** theo hướng **MVVM + Repository**, kết hợp xử lý AI trực tiếp trên thiết bị (on-device) và đồng bộ thời gian thực qua Firebase và Cloudinary.

```mermaid
flowchart LR
  subgraph Users["Người dùng (3 vai trò)"]
    S["Sinh viên (STUDENT)"]
    G["Bảo vệ (SECURITY_GUARD)"]
    A["Quản trị viên (ADMIN)"]
  end

  subgraph App["Ứng dụng Android ParkGuard AI (Java 11 / MVVM)"]
    UI["Fragment XML + Navigation Component"]
    CAM["CameraX + CropSelectionView"]
    AI["PlateDetector (YOLO11n TFLite) + PlateTextReader (ML Kit)"]
    LOC["CaptureLocationSource (FusedLocationProvider)"]
    MAP["CampusMapHelper (MapLibre GL)"]
    SEC["BiometricAuthHelper (AES-256-GCM)"]
  end

  subgraph Cloud["Dịch vụ Đám mây"]
    AUTH["Firebase Authentication"]
    DB["Cloud Firestore + firestore.rules"]
    CDN["Cloudinary (HTTPS Image Storage)"]
  end

  S --> UI
  G --> UI
  A --> UI
  UI --> CAM --> AI
  UI --> LOC
  UI --> MAP
  UI --> SEC
  UI <--> AUTH
  UI <--> DB
  UI <--> CDN
```

---

## Chức năng theo 3 phân hệ vai trò

| Phân hệ | Chức năng chính đã triển khai | Thành phần tiêu biểu |
|---|---|---|
| **Bảo vệ (`SECURITY_GUARD`)** | Quét AI 1 xe & nhiều xe (`CameraX` + `YOLO11n` + `ML Kit OCR`), cắt vùng biển số, nhập biển số thủ công dự phòng, lưu bản nháp | `GuardCameraFragment`, `GuardMultiVehicleScanFragment`, `GuardReviewFragment`, `CropSelectionView`, `GuardDraftStore` |
| **Bảo vệ — Hiện trường & Bản đồ** | Khóa tọa độ GPS lúc chụp (`CaptureLocationSource`), lập biên bản kèm ảnh hiện trường + ảnh cắt, theo dõi bản đồ ĐH Cửu Long realtime (Vector / Vệ tinh), cảnh báo quét lặp & bổ sung lượt ra (`EXIT`), cảnh báo an ninh | `GuardViolationFormFragment`, `GuardMapFragment`, `CampusMapHelper`, `GuardRescanAlertFragment`, `GuardAlertsFragment` |
| **Sinh viên (`STUDENT`)** | Đăng ký & xác minh email, hoàn tất onboarding xe đầu tiên, quản lý nhiều phương tiện (`MOTORBIKE`, `ELECTRIC_BIKE`, `CAR`), xem trạng thái duyệt và lịch sử vào/ra | `StudentOnboardingFragment`, `StudentHomeFragment`, `StudentVehiclesFragment`, `StudentAddVehicleFragment`, `StudentParkingHistoryFragment` |
| **Sinh viên — Vi phạm & Thông báo** | Tra cứu biên bản vi phạm của xe đã xác minh kèm ảnh bằng chứng & vị trí bản đồ, gửi khiếu nại (`APPEALED`), nhận thông báo đẩy realtime & xác nhận an ninh (`SUSPICIOUS_ENTRY`) | `StudentViolationsFragment`, `StudentViolationDetailFragment`, `StudentNotificationsFragment`, `ViolationNotificationHelper` |
| **Quản trị viên (`ADMIN`)** | Bảng điều khiển KPI realtime & biểu đồ 7 ngày, thẩm định duyệt/từ chối phương tiện, xử lý/hủy biên bản, quản lý danh mục lỗi, tạo/phân ca Bảo vệ theo khu vực, cấu hình quy tắc quét lặp (`ScanRuleConfig`) & xem nhật ký kiểm toán | `AdminDashboardFragment`, `AdminVerificationQueueFragment`, `AdminViolationsFragment`, `AdminUsersFragment`, `AdminCreateGuardFragment`, `AdminMoreFragment`, `AdminAuditLogFragment` |

---

## Pipeline AI & Thông số mô hình

### Quy trình xử lý on-device

1. **Chụp ảnh & khóa GPS:** `CameraX` ghi nhận ảnh hiện trường; `CaptureLocationSource` yêu cầu fix `PRIORITY_HIGH_ACCURACY` (kiểm tra tuổi fix ≤ 10 giây, chênh lệch so với thời điểm chụp ≤ 5 giây, sai số ngang ≤ 30 m).
2. **Phát hiện vùng biển số:** `PlateDetector` kiểm tra checksum SHA-256 qua `PlateModelContract`, letterbox ảnh về `640×640` (`[1, 3, 640, 640]`, `FLOAT32`), suy luận mô hình `parkguard_yolo11n_best.tflite` (`[1, 5, 8400]`) và lọc NMS.
3. **Cắt vùng biển số:** Cắt vùng bao biển số từ ảnh gốc (hoặc khung do bảo vệ điều chỉnh qua `CropSelectionView`).
4. **Nhận dạng & chuẩn hóa ký tự:** `PlateTextReader` (ML Kit Text Recognition v2 Latin bundled) đọc chuỗi thô; `PlateParser` ghép biển xe máy 2 dòng (ví dụ `79-H1 179.79`) và ô tô 1 dòng (ví dụ `69A-123.45`), loại bỏ tên hãng xe và xử lý các cặp ký tự dễ nhầm.
5. **Xác nhận & lưu trữ:** Bảo vệ rà soát hoặc nhập tay, chọn hành vi vi phạm; `GuardImageProcessor` nén ảnh gốc & ảnh cắt tải lên Cloudinary và đồng bộ hồ sơ qua `ViolationRepository`.

### Bộ dữ liệu & Kết quả đánh giá mô hình phát hiện biển số

- **Bộ dữ liệu:** *Vietnamese License Plate* (Roboflow Universe) gồm **8.357 ảnh** (~8.548 bounding box, 1 lớp `license_plate`): **Train 5.845** (69,94%) | **Validation 1.680** (20,10%) | **Test 832** (9,96%).
- **Huấn luyện:** Fine-tuning `YOLO11n`, 20 epoch, `imgsz=640`, `batch=16` trên Google Colab (GPU NVIDIA Tesla T4).

| Phiên bản mô hình | Tập đánh giá | Precision | Recall | mAP@0.50 | mAP@0.50:0.95 |
|---|---|---|---|---|---|
| PyTorch (`parkguard_yolo11n_best.pt`, ~5,5 MB) | Test (832 ảnh) | `99,14%` | `99,06%` | `99,49%` | `70,49%` |
| TFLite (`parkguard_yolo11n_best.tflite`, ~10,1 MB) | Test (832 ảnh, CPU) | `99,29%` | `98,94%` | `99,46%` | `70,59%` |

> [!NOTE]
> Các chỉ số trên phản ánh nhiệm vụ **phát hiện vùng biển số** trên tập dữ liệu tham khảo từ Roboflow, không đại diện cho tỷ lệ đọc đúng toàn chuỗi OCR hay độ chính xác thực địa trong mọi điều kiện ánh sáng, mưa hoặc góc nghiêng tại khuôn viên trường.

---

## Công nghệ & Thư viện sử dụng

| Hạng mục | Công nghệ / Thư viện | Phiên bản (`libs.versions.toml`) |
|---|---|---|
| Nền tảng Android | Android Gradle Plugin / Java | AGP `9.1.1`, Java `11`, `minSdk 29`, `targetSdk 36` |
| Giao diện & Điều hướng | Material 3, ConstraintLayout, Navigation Component | Material `1.14.0`, Navigation `2.9.7`, ViewBinding |
| AI & Thị giác máy tính | TensorFlow Lite, ML Kit Text Recognition, CameraX | TFLite `2.17.0`, ML Kit `16.0.1`, CameraX `1.6.2` |
| Định vị & Bản đồ | Google Play Services Location, MapLibre Native Android | Location `21.4.0`, MapLibre `11.8.0` (OpenFreeMap / Esri Satellite) |
| Xác thực, CSDL & Ảnh | Firebase Auth, Cloud Firestore, Cloudinary Android SDK | Firebase BOM `34.19.0`, Cloudinary `3.1.2` |
| Bảo mật thiết bị | AndroidX Biometric + Android Keystore (`AES-256-GCM`) | Biometric `1.1.0` |
| Kiểm thử đơn vị & UI | JUnit, AndroidX Test JUnit, Espresso | JUnit `4.13.2`, Ext JUnit `1.3.0`, Espresso `3.7.0` |

---

## Bảo mật & Phân quyền dữ liệu

- **Kiểm soát truy cập phía máy chủ (`firestore.rules`):** Mặc định từ chối toàn bộ (`allow read, write: if false`). Mọi thao tác đọc/ghi kiểm tra phiên `email_verified`, vai trò và phạm vi `guardScopes` từ `accessGrants/{uid}`.
- **Toàn vẹn hồ sơ & vị trí GPS:** Khi bảo vệ tạo `violations/{violationId}`, Rules kiểm tra `guardUid == request.auth.uid`, `guardInScope(scopeId)`, sai số `locationAccuracy <= 30`, độ lệch `locationAt` so với `capturedAt` trong vòng `±5` giây, mã băm ảnh `sha256` đúng 64 ký tự hex và bắt buộc tồn tại bằng chứng gốc `{violationId}_primary` khớp vị trí.
- **Nhật ký kiểm toán (`auditLogs`):** Chỉ cho phép tạo mới từ Bảo vệ hoặc Quản trị viên hoạt động, cấm chỉnh sửa và xóa (`allow update, delete: if false`).
- **Bảo vệ khóa & Sinh trắc học:** `app/google-services.json`, `local.properties` và keystore nằm trong `.gitignore`. `BiometricAuthHelper` mã hóa thông tin đăng nhập bằng khóa phần cứng `AndroidKeyStore` (`AES/GCM/NoPadding`).

---

## Cấu trúc dự án & Tài liệu kỹ thuật

```text
ParkGuardAI/
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── assets/parkguard_yolo11n_best.tflite
│       │   ├── java/com/example/parkguardai/
│       │   │   ├── ai/         (PlateDetector, PlateModelContract, PlateParser, PlateTextReader)
│       │   │   ├── data/       (model, datasource, repository)
│       │   │   └── ui/         (auth, student, guard, admin, common)
│       │   └── res/            (layout, menu, navigation/nav_graph.xml, values)
│       └── test/               (PlateParserTest, ViolationRepositoryHelperTest)
├── docs/                       (Tài liệu phân tích, thiết kế & hướng dẫn vận hành)
├── firestore.rules             (Quy tắc phân quyền & kiểm tra toàn vẹn dữ liệu)
├── firestore.indexes.json
└── gradle/libs.versions.toml
```

| Tài liệu | Nội dung |
|---|---|
| [00-PROJECT-OVERVIEW.md](docs/00-PROJECT-OVERVIEW.md) | Tổng quan đề tài, phạm vi sản phẩm và công nghệ |
| [01-PRODUCT-REQUIREMENTS.md](docs/01-PRODUCT-REQUIREMENTS.md) | Đặc tả yêu cầu chức năng và phi chức năng |
| [02-USER-ROLES-PERMISSIONS.md](docs/02-USER-ROLES-PERMISSIONS.md) | Ma trận phân quyền 3 vai trò và ánh xạ Firestore |
| [03-USER-FLOWS.md](docs/03-USER-FLOWS.md) | Luồng nghiệp vụ Sinh viên, Bảo vệ, Quản trị và xử lý ngoại lệ |
| [04-DATABASE-DESIGN.md](docs/04-DATABASE-DESIGN.md) | Thiết kế thực thể, collection Cloud Firestore và chuyển trạng thái |
| [05-SYSTEM-ARCHITECTURE.md](docs/05-SYSTEM-ARCHITECTURE.md) | Kiến trúc MVVM, ranh giới tin cậy và kiểm tra độ mới GPS |
| [06-AI-PIPELINE.md](docs/06-AI-PIPELINE.md) | Đặc tả CameraX, tensor YOLO11n TFLite và ML Kit OCR |
| [09-SECURITY-PRIVACY.md](docs/09-SECURITY-PRIVACY.md) | Kiểm soát bảo mật, quyền riêng tư và lưu trữ ảnh |
| [11-TESTING-STRATEGY.md](docs/11-TESTING-STRATEGY.md) | Chiến lược kiểm thử unit, Rules, AI và thiết bị thực tế |
| [22-DEVICE-SETUP-AND-RUN-GUIDE.md](docs/22-DEVICE-SETUP-AND-RUN-GUIDE.md) | Hướng dẫn cài đặt, chạy app và đọc log qua ADB trên Windows |

---

## Hướng dẫn cài đặt, biên dịch & kiểm thử

### 1. Chuẩn bị môi trường

- Android Studio (hỗ trợ AGP `9.1.1`) và **JDK 11+**.
- Android SDK với **Platform 36** (`minSdk 29` — Android 10 trở lên).
- Tệp `app/google-services.json` từ Firebase Console của dự án (tệp này bị bỏ qua trong `.gitignore`, không đẩy lên Git).
- Nếu chưa thiết lập biến môi trường `ANDROID_HOME`, cấu hình `sdk.dir` trong tệp `local.properties` tại thư mục gốc.

### 2. Chạy kiểm thử và đóng gói APK (PowerShell)

```powershell
# Chạy kiểm thử đơn vị (Unit Tests)
.\gradlew.bat testDebugUnitTest --no-daemon

# Biên dịch bản Debug APK
.\gradlew.bat assembleDebug

# Cài đặt lên điện thoại Android qua ADB và khởi chạy
adb install -r -d app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.example.parkguardai/.MainActivity
```

Chi tiết xử lý kết nối thiết bị thật và theo dõi logcat xem tại [docs/22-DEVICE-SETUP-AND-RUN-GUIDE.md](docs/22-DEVICE-SETUP-AND-RUN-GUIDE.md).

---

## Thông tin đồ án

- **Đơn vị:** Trường Đại học Cửu Long — Khoa Công nghệ Thông tin – Trí tuệ Nhân tạo
- **Đề tài:** Xây dựng ứng dụng Android hỗ trợ nhận diện biển số xe và quản lý vi phạm đỗ xe trong khuôn viên Trường Đại học Cửu Long
- **Sinh viên thực hiện:** Nguyễn Chí Vinh (MSSV: `2411020071`)
- **Giảng viên hướng dẫn:** ThS. Nguyễn Chí Hiếu
- **Địa điểm & Thời gian:** Vĩnh Long – 2026
