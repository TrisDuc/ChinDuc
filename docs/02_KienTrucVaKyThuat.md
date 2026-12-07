# XỔ SỐ CHÍN ĐỨC — Kiến trúc và tài liệu kỹ thuật

*System Architecture • Application Architecture • Data Flow • Technology Stack • Source Structure*

**BỘ TÀI LIỆU BÀN GIAO KỸ THUẬT**
- Phiên bản tài liệu: `1.1` | Ngày cập nhật: `07/12/2026`

---

## 1. Tổng quan kiến trúc

Kiến trúc production là website tĩnh trên **Amazon S3**, phân phối qua **CloudFront** (`https://vesochinduc.com`). **EventBridge Scheduler** kích hoạt **AWS Lambda** theo miền; Lambda lấy dữ liệu Minh Ngọc, kiểm tra từng giải, sinh HTML (kèm `assetVersion` SHA-256) và upload lên S3. Trình duyệt tải nội dung từ CloudFront; luồng truy cập thông thường không gọi Lambda.

| Luồng | Thành phần | Trách nhiệm |
|---|---|---|
| **Phục vụ website** | Browser → CloudFront → S3 | CloudFront đọc object từ S3 OAC; chuyển HTTP sang HTTPS; cache và nén Gzip/Brotli; tách cache key theo `?v=`. |
| **Cập nhật tự động** | EventBridge Scheduler → Lambda | Gửi event `SOUTH`/`CENTRAL`/`NORTH` theo lịch (`Asia/Ho_Chi_Minh`). |
| **Lấy dữ liệu** | Lambda → `MinhNgocClient` → Minh Ngọc | GET script JavaScript có HTML nhúng; không thực thi JavaScript. |
| **Chuẩn hóa** | `MinhNgocLotteryParser` → `PrizeCompleteness` | Trích ô giải, ngày quay, chuẩn hóa chuỗi số; kiểm tra số lượng/độ dài. |
| **Lưu trạng thái** | `DayState` ↔ `StateStore` ↔ S3 `_state/` | Đọc trạng thái ngày, gộp giải mới và ghi có điều kiện theo ETag. |
| **Tạo website** | `StatefulResultProvider` → `StaticSiteMinhNgocGenerator` + `AssetVersion` | Render các trang miền, trang đài, trang chủ kèm `?v=<hash>` đồng bộ. |
| **Publish** | `SiteS3Publisher` → S3 | PUT trang HTML với `Cache-Control: no-cache, max-age=0, must-revalidate`, `HEAD` xác nhận kích thước, rồi ghi state. |

## 2. Công nghệ và phiên bản

| Hạng mục | Phiên bản / thông tin từ source | Vai trò |
|---|---|---|
| **Java** | `21` | Source/target và runtime Lambda (`arm64`). |
| **Spring Boot** | `4.1.1` | Parent Maven; application class có thể khởi động Spring Boot. |
| **Thymeleaf** | `spring-boot-starter-thymeleaf` | Render HTML template (chạy bằng `Context` thuần). |
| **Spring Web / RestClient** | `spring-boot-starter-web`; `RestClient` | HTTP client gọi nguồn Minh Ngọc và XoSoAPI. |
| **AWS SDK for Java v2** | `2.55.3` | `S3Client` (`PutObject`, `GetObject`, `HeadObject`). |
| **AWS Lambda Java Core** | `1.2.3` | `RequestHandler` entrypoint. |
| **AWS SAM CLI** | `samconfig.toml` | Triển khai `template.yaml` tới `ap-southeast-1`. |

> **Lưu ý assembly Lambda**: `src/assembly/lambda-zip.xml` loại Tomcat embedded, DevTools, Lombok, `static/images/**` và `static/fonts/**`, nhưng **giữ lại `static/css/**` và `static/js/**`** (~35 KB nén) để `AssetVersion` trong Lambda tính ra đúng SHA-256 giống hệt bản build local.

## 3. Cấu trúc repository

| Đường dẫn | Nội dung / trách nhiệm |
|---|---|
| `pom.xml` | Maven project, dependencies, Java 21 và profile `lambda`. |
| `src/assembly/lambda-zip.xml` | Cấu hình đóng gói `target/xosochinduc-lambda.zip`. |
| `template.yaml` | AWS SAM/CloudFormation: S3, CloudFront, Lambda, EventBridge Scheduler. |
| `samconfig.toml` | Thông số deploy mặc định: stack `xoso-chinduc`, region `ap-southeast-1`. |
| `scripts/deploy-static-assets.ps1` | Script PowerShell upload CSS/JS (`immutable`), images/fonts, HTML (`no-cache`) và invalidation HTML entrypoints. |
| `docs/` | Bộ tài liệu bàn giao kỹ thuật (`00`–`04`) và `CLOUDFRONT_BROWSER_CACHE_STRATEGY.md`. |
| `src/main/java/.../api/` | `XoSoApiClient`, `RequestBudget`, `RawResponseStore`, `DownloadYearMain`. |
| `src/main/java/.../data/` | `LotteryResultProvider`, `SampleResultProvider`, `MinhNgoc*`. |
| `src/main/java/.../model/` | `Prize`, `PrizeRow`, `Station`, `DienToanResult`. |
| `src/main/java/.../publish/` | `LotteryPublishHandler`, `PublishService`, `PublishConfig`, `SiteS3Publisher`, `StateStore`, `DayState`. |
| `src/main/java/.../render/` | `StaticSiteMinhNgocGenerator`, `StaticSiteGenerator`, `AssetVersion`, `SiteCalendar`, `SiteUrls`, `SiteInfo`. |
| `src/main/java/.../schedule/` | `WeekdayStationSchedule`, `StationCatalog`, `DienToanSchedule`. |
| `src/main/resources/templates/` | 12 template HTML (trang chủ, miền, đài, cài đặt in, 404 và fragments). |
| `src/main/resources/static/` | `css/styles.css`, `js/*.js`, `fonts/`, `images/`. |
| `src/test/` | JUnit tests (`AssetVersionTest`, `StaticSiteMinhNgocGeneratorTest`, …) và Python/JS tests. |

## 4. Các lớp quan trọng

### 4.1. Data layer
- `LotteryResultProvider`: Interface dữ liệu tách generator khỏi nguồn cụ thể.
- `MinhNgocClient` / `MinhNgocLotteryParser` / `MinhNgocStationSlugs`: Tải script JS từ `https://www.minhngoc.net.vn`, trích HTML từ `.append('...')`, parse ngày và các ô giải.
- `PrizeCompleteness`: Kiểm tra số lượng và độ dài từng giải (giữ nguyên chuỗi số dạng `String`).

### 4.2. Publish layer
- `LotteryPublishHandler`: Entrypoint Lambda; dựng `S3Client` và `PublishService`.
- `PublishConfig`: Đọc `SITE_BUCKET`, `WINDOW_*`, `CACHE_CONTROL_SHORT`, `CACHE_CONTROL_LONG` (mặc định `no-cache, max-age=0, must-revalidate`), `SITE_BASE_URL`.
- `PublishService`: Kiểm tra khung giờ, lấy dữ liệu, `merge`, render scope miền + `HOME`, upload S3, xác nhận `HEAD`, cập nhật state với `If-Match`/`If-None-Match` (tối đa 3 lần retry khi conflict 409/412).
- `SiteS3Publisher`: Upload archive trước, latest page sau; gán `Cache-Control` theo `PublishConfig`.

### 4.3. Render layer & Asset Versioning
- `StaticSiteMinhNgocGenerator`: Sinh HTML cho `ALL`, `SOUTH`, `CENTRAL`, `NORTH`, `FINALIZE`, `HOME`.
- `AssetVersion`: Tính mã băm SHA-256 (10 ký tự hex) của toàn bộ `.css` và `.js` theo thứ tự ưu tiên: biến môi trường `ASSET_VERSION` → thư mục `staticDir` trên ổ đĩa → classpath `static/css/**` & `static/js/**` → fallback `"1"`.
- `commonVars()` trong cả `StaticSiteMinhNgocGenerator` và `StaticSiteGenerator` đặt `assetVersion` vào model để mọi trang trong cùng release dùng chung đúng một `?v=<hash>`.

## 5. Luồng dữ liệu publish & dữ liệu trạng thái S3
- `StateStore` lưu `_state/yyyy-MM-dd.txt` (`text/plain; charset=utf-8`, `Cache-Control: no-store`), giữ dữ liệu live và bảng lịch sử 3 tuần trước.
- Bucket policy chặn CloudFront đọc `_state/*`; lifecycle rule `ExpireOldState` tự xóa sau 30 ngày.

## 6. Sinh static site, cấu trúc URL và Frontend

| Loại trang | Mẫu đường dẫn |
|---|---|
| **Trang chủ theo ngày / mới nhất** | `ngay/yyyy/MM/dd/index.html` và `index.html` |
| **Miền Bắc / Trung / Nam** | `xsmb\|xsmt\|xsmn/yyyy/MM/dd/index.html` và `xsmb\|xsmt\|xsmn/index.html` |
| **Trang từng đài** | `xsmt\|xsmn/<slug-dai>/yyyy/MM/dd/index.html` và `.../index.html` |
| **Cài đặt in / 404** | `cai-dat-in.html` và `404.html` (root-relative `/`) |

Mọi CSS/JS nội bộ (`css/styles.css`, `js/app.js`, `js/calendar.js`, `js/print-core.js`, `js/print.js`, `js/print-settings.js`) đều được nhúng thông qua fragment `fragments/layout :: asset(path)` để tự động gắn `?v=${assetVersion}`.

> **Lưu ý triển khai static assets**: Lambda (`SOUTH`/`CENTRAL`/`NORTH`/`HOME`) chỉ render và upload HTML. Khi có thay đổi CSS/JS/images/fonts, phải upload static assets lên S3 bằng `scripts/deploy-static-assets.ps1` (hoặc `aws s3 sync`) **và** deploy lại Lambda (`mvn -Plambda package` + `sam deploy`) để HTML do Lambda sinh ra mang `?v=<hash>` mới.
