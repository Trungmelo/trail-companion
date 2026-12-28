# TrailCompanion VN — Ứng dụng Android Đồng Hành Đi Cung, Chia Sẻ Vị Trí Nhóm & Bảo Vệ An Toàn (Kotlin)

Ứng dụng Android viết bằng **100% Kotlin + Jetpack Compose** đáp ứng đầy đủ 7 yêu cầu thực tế cho chạy xe theo đoàn / phượt / trekking tại Việt Nam, tối ưu cho cả máy Android cấu hình yếu lẫn máy mạnh.

---

## Tổng quan 7 tính năng đã tích hợp

1. **Đọc bản đồ `GPX`, `KML`, `KMZ` (`parser/TrailFileParser.kt`)**:
   - Đọc trực tiếp cả 3 định dạng `.gpx`, `.kml` và file nén `.kmz` (có chống lỗi Zip-Slip / quá tải bộ nhớ).
   - Hỗ trợ bấm mở trực tiếp file từ Zalo / Trình quản lý tệp hoặc chọn file ngay trong app.
   - Tích hợp sẵn cung mẫu **Đèo Prenn – Đà Lạt** (`assets/sample_deo_prenn_dalat.gpx`) để mở app là test ngay được cao độ và khúc cua gắt.
2. **Chia sẻ vị trí nhóm theo "Tạo phòng / Mã chạy chung" & Danh bạ (`sync/`)**:
   - Tạo mã phòng ngẫu nhiên (VD: `VN-8K4P`) + mã PIN tùy chọn.
   - Truyền tọa độ thời gian thực qua **MQTT TLS** với **mã hóa đầu-cuối `AES-256-GCM`** (`AesGcmCrypto.kt`).
   - Lưu **hàng đợi Offline SQLite** khi mất sóng và bật cờ `Retained` giữ vị trí cuối cùng của đồng đội.
   - Chọn bạn bè từ **Danh bạ điện thoại (Contacts)** để gửi lời mời kèm link vào phòng nhanh qua SMS / Zalo.
   - Có công tắc **Demo 2 đồng đội giả lập** chạy cùng trên cung đường để test trên 1 máy.
3. **Báo vị trí chạy, ước đoán quãng đường, cao độ & chướng ngại vật (`core/util/GeoMath.kt`, `map/osmdroid/`)**:
   - Bản đồ **OpenStreetMap (`osmdroid`)** tự lưu cache offline (250MB), chuyển nhanh giữa 2 lớp **Đường phố** và **Địa hình OpenTopoMap**.
   - **Phân màu cao độ đơn giản 4 bậc** ngay trên vạch đường đi kèm lát cắt cao độ dễ nhìn:
     - Xanh lá (`< 400m`): Thấp / Đường bằng
     - Vàng (`400m – 900m`): Trung du / Đồi
     - Cam (`900m – 1.400m`): Đèo cao
     - Đỏ (`> 1.400m` hoặc dốc `>= 14%`): Đỉnh cao / Dốc gắt
   - Tự động dự đoán **khúc cua gắt (>= 85°)**, **đèo dốc cao (> 10.5%)**, điểm rủi ro trong Waypoint + cho phép thành viên bấm ghim báo *Sạt lở, Ổ gà, Ngập suối, Cây đổ* cho cả phòng.
4. **Chụp hình gắn Vị trí, Thời gian, Cao độ & AI dự đoán vật thể (`camera/`)**:
   - Dùng **CameraX** chụp ảnh ngay trong app, tự ghi thẻ EXIF GPS/Altitude và đóng dấu dải thông tin (Tọa độ, Giờ chụp, Cao độ) lên ảnh.
   - Dùng **Google ML Kit On-Device Image Labeling** chạy **100% offline không cần mạng** để dự đoán sơ bộ các vật thể trong ảnh bằng tiếng Việt (*Núi/Đèo cao, Đường bộ, Cây cối/Rừng, Xe máy, Sông/Suối, Sương mù...*) và ghim điểm `📷` lên bản đồ.
5. **Module chừa sẵn cho OBD-II Xe máy / Ô tô (`obd/ObdModuleContract.kt`)**:
   - Đã tách sẵn giao diện chuẩn `ObdModuleContract` (RPM, Tốc độ ECU, Nhiệt độ nước mát, Điện áp ắc-quy, Mã lỗi DTC) và `PlaceholderObdModule` để gắn module Bluetooth ELM327 ở bản update v2 mà không cần sửa UI.
6. **Gọi điện thoại khẩn cấp & Cảm biến Gyroscope phát hiện tai nạn (`safety/GyroCrashDetector.kt`)**:
   - Kết hợp **Con quay hồi chuyển (`TYPE_GYROSCOPE`)** và **Gia tốc kế (`TYPE_ACCELEROMETER`)** để phân loại độ rung của xe (*Đứng yên / Chạy êm / Đường xóc / Chấn động mạnh*) và theo dõi tương tác chạm màn hình của người dùng.
   - Khi phát hiện va chạm hoặc lật/đổ xe bất thường mà không có tương tác, bật **màn hình đỏ đếm ngược 30 giây kèm còi báo động & rung**. Hết 30 giây không hủy sẽ tự động phát tín hiệu **SOS + tọa độ GPS** cho cả phòng và **quay số gọi thẳng số khẩn cấp** (`115` hoặc số người thân).
7. **Khung Popup CỰC TO báo Hết Pin hoặc Mất Sóng (`ui/components/GiantAlertPopups.kt`)**:
   - Khi Pin `<= 20%` (nhắc lại ở `<= 10%`) hoặc khi mất sóng di động / mất mạng, tự bật **Popup toàn chiều ngang chữ cực lớn, viền cảnh báo tương phản cao** dễ đọc ngay khi gắn điện thoại trên ghi-đông xe.

---

## Chừa sẵn Module `MapLibre 3D SDK` để cân đối máy mạnh / yếu

- Trong tab **An toàn**, mục **Engine Bản đồ & Đo cấu hình máy Android** sẽ tự kiểm tra `RAM`, `Số nhân CPU` và `OpenGL ES` của điện thoại đang chạy để đưa ra khuyến nghị thực tế.
- Khi cần bật song song `MapLibre 3D` để test đối chiếu với `osmdroid 2D`:
  1. Mở `app/build.gradle.kts`, bỏ comment dòng `implementation("org.maplibre.gl:android-sdk:11.5.1")`.
  2. Gắn `MapView` của MapLibre vào khung `map/maplibre/MapLibreEngineSlot.kt` (toàn bộ dữ liệu tọa độ, bậc màu cao độ, thành viên nhóm và chướng ngại vật đã truyền sẵn qua `RideMapRenderState`).

---

## Hướng dẫn đóng gói (Pack) ra file `.apk` cài đặt lên Android

### Cách 1: Đóng gói bằng Android Studio trên máy tính
1. Cài đặt **Android Studio** (bản Koala / Ladybug trở lên, đi kèm sẵn JDK 17 và Android SDK 34).
2. Chọn **File -> Open** và trỏ tới thư mục `trail-companion` này.
3. Chờ Android Studio tự tải Gradle `8.9` và đồng bộ thư viện (khoảng 1–3 phút lần đầu).
4. Vào menu **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**.
5. File `.apk` xuất ra nằm tại:
   - Bản thử nghiệm nhanh: `app/build/outputs/apk/debug/app-debug.apk`
   - Bản tối ưu dung lượng: `app/build/outputs/apk/release/app-release.apk`

### Cách 2: Đóng gói tự động trên Cloud bằng GitHub Actions (không cần cài Android Studio)
1. Đẩy thư mục `trail-companion` này lên một repository trên GitHub (nhánh `main`).
2. File cấu hình `.github/workflows/build-apk.yml` đã được viết sẵn sẽ tự động chạy Unit Test và đóng gói cả 2 file `app-debug.apk` và `app-release.apk`.
3. Vào tab **Actions** trên GitHub -> bấm vào lần chạy mới nhất -> tải file APK ở mục **Artifacts** về cài thẳng lên điện thoại Android.
