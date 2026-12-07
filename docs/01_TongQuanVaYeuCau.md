# XỔ SỐ CHÍN ĐỨC — Tổng quan dự án và yêu cầu

*Project Overview • Project Scope • Requirements • Business Rules • Glossary*

**BỘ TÀI LIỆU BÀN GIAO KỸ THUẬT**
- Phiên bản tài liệu: `1.1` | Ngày cập nhật: `07/12/2026`

---

## 1. Thông tin chung

| Thuộc tính | Giá trị |
|---|---|
| **Tên dự án** | XoSoChinDuc / Xổ Số Chín Đức |
| **Mục đích** | Website tĩnh hiển thị và tra cứu kết quả xổ số ba miền; nội dung được tạo thành HTML và phân phối qua CDN. |
| **Mô hình triển khai** | AWS Lambda + EventBridge Scheduler + Amazon S3 + Amazon CloudFront. |
| **Nguồn kết quả đang nối vào publish** | Minh Ngọc (`https://www.minhngoc.net.vn` theo `MinhNgocClient` trong source). |
| **AWS Region** | `ap-southeast-1` (Singapore). |
| **Domain production** | `https://vesochinduc.com` (CloudFront domain: `https://d176j7zoydaa00.cloudfront.net`). |
| **Stack name** | `xoso-chinduc` |
| **Bucket S3 / Distribution ID** | `xoso-chinduc-sitebucket-u5pob4ibc8ld` / `E3J3FIVNK1X6H5` |

## 2. Mục tiêu sản phẩm

- Cung cấp website công khai tải nội dung kết quả xổ số dưới dạng HTML tĩnh.
- Tổ chức nội dung theo ba miền: Bắc, Trung và Nam; miền Trung/Nam hiển thị theo các đài mở thưởng trong ngày.
- Cho phép truy cập trang mới nhất và trang lưu trữ theo ngày; các liên kết ngày/tuần được tạo từ lịch dữ liệu trong source.
- Tự động kiểm tra nguồn dữ liệu theo khung giờ từng miền, sau đó cập nhật các giải đã hợp lệ lên website.
- Đảm bảo trình duyệt (đặc biệt trên điện thoại) luôn nhận được phiên bản CSS/JS mới ngay sau mỗi lần phát hành mà không cần xóa cache hay hard reload thủ công.

## 3. Phạm vi dự án theo source snapshot

### 3.1. Thành phần nằm trong phạm vi
- Trang chủ và các trang kết quả miền Bắc, miền Trung, miền Nam.
- Trang tổng hợp miền Trung/Nam theo danh sách đài mở thưởng trong ngày.
- Trang kết quả riêng từng đài (ngày tham chiếu và 3 tuần trước cùng thứ).
- Các trang lịch sử theo ngày, navigation, calendar và station picker.
- Template cài đặt vé dò (`cai-dat-in.html` + `print-settings.js`), trang `404.html`, stylesheet (`styles.css`) và các JavaScript tĩnh (`app.js`, `calendar.js`, `print-core.js`, `print.js`).
- Cơ chế đánh dấu phiên bản tự động `AssetVersion` (`?v=<hash>`) cho CSS/JS nội bộ.
- Luồng cập nhật theo lịch qua EventBridge và Lambda cho `SOUTH`, `CENTRAL`, `NORTH`.

### 3.2. Thành phần có trong repository nhưng không thuộc luồng publish tự động hiện tại
- `DienToanGame` / `DienToanSchedule` định nghĩa 6 game và lịch quay, nhưng `LotteryResultProvider.getDienToan()` mặc định trả `null` và `MinhNgocResultProvider` không override.
- Package `api/` (`XoSoApiClient`, `DownloadYearMain`) tải dữ liệu JSON từ `xosoapi.online`; Lambda không khởi tạo client này.
- `StaticSiteGenerator` là generator đời cũ trong repository; `StaticSiteMinhNgocGenerator` và `PublishService` là nhánh được dùng trong luồng hiện tại (cả hai đều đã được gắn `AssetVersion`).

## 4. Yêu cầu chức năng mức hệ thống

| ID | Yêu cầu | Mô tả / tiêu chí ở mức hệ thống |
|---|---|---|
| **FR-01** | Tạo trang chủ | Generator tạo trang chủ tổng hợp và các liên kết điều hướng miền. |
| **FR-02** | Hiển thị ba miền | Sinh trang XSMB, XSMT, XSMN theo model dữ liệu tương ứng. |
| **FR-03** | Hiển thị nhiều đài | Miền Trung/Nam nhận danh sách đài theo `WeekdayStationSchedule`; mỗi đài là một cột trong bảng. |
| **FR-04** | Trang mới nhất và lịch sử | Sinh đường dẫn latest cố định và archive theo ngày; không lấy ngày khác thay thế ngày thiếu dữ liệu. |
| **FR-05** | Cập nhật dữ liệu theo giải | Lambda hợp nhất các giải hợp lệ mới vào trạng thái đã publish; không chờ toàn miền mới công bố. |
| **FR-06** | Lưu trạng thái xuất bản | Lưu trạng thái theo ngày trong S3 (`_state/`) để biết giải đã công bố và phục hồi dữ liệu khi API trả thiếu. |
| **FR-07** | Điều hướng ngày và đài | Generator tạo metadata lịch, tuần và picker để template render liên kết. |
| **FR-08** | Tài nguyên giao diện & versioning | Website dùng CSS/JS/font/image tĩnh; mọi CSS/JS nội bộ gắn `?v=<assetVersion>` tự động theo SHA-256 nội dung. |
| **FR-09** | Trang cấu hình vé dò | `cai-dat-in.html` và `print-settings.js` (cấu hình lưu trên trình duyệt và chia sẻ qua URL). |
| **FR-10** | Trang không tồn tại | Generator tạo `404.html`; CloudFront ánh xạ lỗi 403/404 về `/404.html` và trả HTTP 404. |

## 5. Yêu cầu phi chức năng

| Nhóm | Thiết kế trong source | Ghi chú |
|---|---|---|
| **Hiệu suất phân phối** | CloudFront bật Compress (Gzip/Brotli), HTTP/2 + HTTP/3; CSS/JS versioned cache `immutable` 1 năm trên memory/disk cache. | HTML dùng `no-cache, max-age=0, must-revalidate` để kiểm tra phiên bản mới nhanh qua `304`. |
| **Khả dụng khi truy cập** | Trang là static object trên S3, không gọi Lambda cho mỗi lượt xem. | — |
| **Bảo toàn dữ liệu** | Số xổ số dùng `String`; `PrizeCompleteness` kiểm tra định dạng; giải đã publish không bị ghi đè/xóa. | Nếu kết quả đã publish sai, xử lý trạng thái thủ công. |
| **Tính nhất quán publish** | Upload HTML và `HEAD` xác nhận kích thước trước khi ghi state có điều kiện theo ETag. | — |
| **Mở rộng & bảo trì** | Thêm đài qua lịch và slug catalog; tách riêng template, CSS, JS và Java package. | `AssetVersion` tự cập nhật hash khi CSS/JS đổi. |

## 6. Quy tắc nghiệp vụ và dữ liệu

### 6.1. Lịch đài theo thứ (`WeekdayStationSchedule`)

| Ngày | Đài Miền Trung | Đài Miền Nam |
|---|---|---|
| **Thứ Hai** | Huế; Phú Yên | TP.HCM; Đồng Tháp; Cà Mau |
| **Thứ Ba** | Đắk Lắk; Quảng Nam | Bến Tre; Vũng Tàu; Bạc Liêu |
| **Thứ Tư** | Đà Nẵng; Khánh Hòa | Đồng Nai; Cần Thơ; Sóc Trăng |
| **Thứ Năm** | Bình Định; Quảng Trị; Quảng Bình | Tây Ninh; An Giang; Bình Thuận |
| **Thứ Sáu** | Gia Lai; Ninh Thuận | Vĩnh Long; Bình Dương; Trà Vinh |
| **Thứ Bảy** | Đà Nẵng; Quảng Ngãi; Đắk Nông | TP.HCM; Long An; Bình Phước; Hậu Giang |
| **Chủ Nhật** | Khánh Hòa; Kon Tum; Huế | Tiền Giang; Kiên Giang; Đà Lạt |

### 6.2. Cấu trúc giải và điều kiện hợp lệ (`PrizeCompleteness`)

| Miền Bắc | Số dãy × độ dài | Miền Trung/Nam – từng đài | Số dãy × độ dài |
|---|---|---|---|
| **ĐB** | 1 × 5 | **G8** | 1 × 2 |
| **G1** | 1 × 5 | **G7** | 1 × 3 |
| **G2** | 2 × 5 | **G6** | 3 × 4 |
| **G3** | 6 × 5 | **G5** | 1 × 4 |
| **G4** | 4 × 4 | **G4** | 7 × 5 |
| **G5** | 6 × 4 | **G3** | 2 × 5 |
| **G6** | 3 × 3 | **G2** | 1 × 5 |
| **G7** | 4 × 2 | **G1** | 1 × 5 |
| | | **ĐB** | 1 × 6 |

### 6.3. Quy tắc kiểm tra response
- Khi publish theo ngày, provider chạy với `requireDrawDate=true`: thiếu hoặc sai ngày quay sẽ loại response.
- Đài không nằm trong lịch ngày đó thì không gọi endpoint.
- Response rỗng, lỗi HTTP/parse trả về rỗng cho lần kiểm tra; trạng thái đã publish không bị xóa.
- Giải đã publish được giữ nguyên; nếu API trả giá trị khác vẫn hợp lệ thì ghi cảnh báo và không ghi đè.

## 7. Thuật ngữ

| Thuật ngữ | Ý nghĩa trong dự án |
|---|---|
| **Static generation** | Render template thành file HTML tĩnh trên filesystem. |
| **Latest page** | Trang dùng đường dẫn cố định (`index.html`, `xsmb/index.html`, …) đại diện nội dung mới nhất. |
| **Archive page** | Trang lưu theo ngày trong đường dẫn `yyyy/MM/dd/index.html`. |
| **AssetVersion** | Mã băm SHA-256 (10 ký tự hex) của toàn bộ CSS/JS nội bộ, gắn qua `?v=<hash>`. |
| **Publish state** | Dữ liệu đã công bố, lưu trong S3 object `_state/yyyy-MM-dd.txt`. |
| **ETag conditional write** | Ghi object state có điều kiện (`If-Match` / `If-None-Match`) để tránh ghi đè đồng thời. |
| **CloudFront invalidation** | Yêu cầu CDN xóa object đang cache ở Edge (chỉ dùng cho HTML entrypoints hoặc khi cần làm mới URL cố định). |
