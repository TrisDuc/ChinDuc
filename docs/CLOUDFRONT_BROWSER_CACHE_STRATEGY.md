# Chiến Lược Cache CloudFront & Trình Duyệt – XoSoChinDuc

Tài liệu này mô tả nguyên nhân gốc rễ, kiến trúc cache mới sau khi sửa và quy trình phát hành chuẩn cho **XoSoChinDuc** (`https://vesochinduc.com`, CloudFront `E3J3FIVNK1X6H5`, S3 `xoso-chinduc-sitebucket-u5pob4ibc8ld`, Lambda Java 21).

---

## 1. Nguyên Nhân Gốc Rễ (Trước Khi Sửa)

Người dùng điện thoại vẫn chạy JS/CSS cũ sau khi deploy do **3 nguyên nhân cộng hưởng**:

1. **CloudFront bỏ qua query string `?v=`**: `DefaultCacheBehavior` trước đây dùng `Managed-CachingOptimized` (`658327ea-f89d-4fab-a63d-7e88639e58f6`) với `QueryStringBehavior = none` và `DefaultTTL = 86400`. Khi HTML đổi từ `?v=1` sang `?v=2`, CloudFront vẫn coi `/js/app.js?v=1` và `/js/app.js?v=2` là **cùng một cache key** và trả bản cũ tại Edge.
2. **Version asset khai báo thủ công**: `fragments/layout.html` trước đây hardcode `assetVersion='1'` / `'2'`. Nếu sửa JS/CSS mà quên tăng version, URL không đổi nên trình duyệt di động dùng lại bản cũ trong HTTP cache.
3. **`Cache-Control` cũ cho phép giữ bản cũ quá lâu**:
   - JS/CSS từng được upload với `Cache-Control: public, max-age=3600` (trình duyệt giữ fresh 1 giờ, không gửi request lên CloudFront).
   - `CACHE_CONTROL_LONG` (`public, max-age=300, s-maxage=3600`) cho phép trình duyệt giữ HTML cũ 5 phút và CloudFront giữ 1 giờ.

---

## 2. Phân Biệt Browser Cache & CloudFront Cache

| Cơ chế | Hành vi thực tế | Hệ quả & Giới hạn |
|---|---|---|
| **Memory Cache** | Trình duyệt giữ JS/CSS trong RAM trong cùng phiên/tab. | Rất nhanh; dùng lại ngay khi chuyển trang nếu cùng URL (`?v=<hash>`) và `max-age` còn hạn / `immutable`. |
| **Disk Cache** | Trình duyệt lưu file trên bộ nhớ máy qua các lần đóng/mở app (phổ biến trên iOS Safari / Android Chrome). | Nếu `age < max-age`, trình duyệt **không gửi request** tới CloudFront. |
| **`200 OK` từ CloudFront** | Có thể là Edge hit (`X-Cache: Hit from cloudfront`) hoặc lấy từ S3 (`Miss` / `RefreshHit`). | `200 OK` không đồng nghĩa file mới nếu Edge TTL chưa hết. |
| **`304 Not Modified`** | Trình duyệt (hoặc CloudFront) gửi `If-None-Match` (ETag) và nhận xác nhận nội dung chưa đổi. | **Không phải lỗi** — đây là cơ chế revalidate chuẩn cho HTML. |
| **Service Worker** | Chặn `fetch()` trước HTTP cache. | Dự án **không sử dụng** Service Worker. |
| **HTML cũ trỏ URL JS cũ** | Nếu HTML còn nằm trong cache với `app.js?v=1`, dù S3 đã có `app.js?v=2` trình duyệt vẫn tải `v=1`. | Bắt buộc HTML phải `no-cache` để luôn nhận `?v=<hash>` mới nhất. |

> **Giới hạn thực tế**: Không server hay CloudFront invalidation nào có thể xóa từ xa các response còn hạn (`age < max-age`) đã lưu trên điện thoại người dùng trước đó. Sau khi các thiết bị hết hạn `max-age` cũ và tải HTML `no-cache` mới, tình trạng kẹt cache sẽ chấm dứt hoàn toàn cho mọi lần phát hành sau.

---

## 3. Kiến Trúc Cache Hiện Tại (Đã Triển Khai Trong Repo)

### 3.1. Tự động đánh dấu phiên bản CSS/JS (`AssetVersion`)
- **`AssetVersion.java`** (`src/main/java/com/xoso/chinduc/xosochinduc/render/AssetVersion.java`):
  - Tự động tính mã băm **SHA-256 (10 ký tự hex)** trên toàn bộ file `.css` và `.js` (`css/styles.css`, `js/app.js`, `js/calendar.js`, `js/print-core.js`, `js/print.js`, `js/print-settings.js`).
  - Hỗ trợ biến môi trường tùy chọn `ASSET_VERSION` nếu cần ghi đè thủ công.
  - Được gọi trong `commonVars()` của cả `StaticSiteMinhNgocGenerator` và `StaticSiteGenerator` → **mọi trang HTML trong cùng một bản phát hành dùng chung đúng một `assetVersion`** (ví dụ `?v=a1b2c3d4e5`).
- **`fragments/layout.html`**: Fragment `asset(path)` đọc `${assetVersion} ?: '1'`. Mọi thẻ `<link>` và `<script>` nội bộ (kể cả `js/print-settings.js` ở `cai-dat-in.html` và `404.html`) đều đi qua fragment này.
- **`src/assembly/lambda-zip.xml`**: Giữ lại `static/css/**` và `static/js/**` (~35 KB nén) trong gói Lambda (chỉ loại `static/images/**` và `static/fonts/**`) để Lambda luôn tính ra cùng một hash với bản build local.

### 3.2. `Cache-Control` Theo Nhóm File

| Nhóm file | `Cache-Control` | Mục đích |
|---|---|---|
| **HTML** (`*.html`) | `no-cache, max-age=0, must-revalidate` | Trình duyệt luôn revalidate (`304` khi không đổi, `200` ngay khi deploy mới) để nhận ngay `?v=<hash>` mới nhất. |
| **CSS & JS có version** (`css/*.css?v=...`, `js/*.js?v=...`) | `public, max-age=31536000, immutable` | Trình duyệt giữ trong **memory/disk cache** 1 năm, **không reload hay revalidate lại** khi chuyển trang. Khi code đổi, `?v=<hash>` đổi thành URL mới. |
| **Ảnh & Font** (`images/*`, `fonts/*`) | `public, max-age=86400` | Giữ cache 1 ngày cho tài nguyên tĩnh không đổi thường xuyên. |

Cấu hình HTML được đồng bộ tại:
- `template.yaml` (`CACHE_CONTROL_SHORT` & `CACHE_CONTROL_LONG`)
- `PublishConfig.java` (giá trị fallback mặc định)
- `scripts/deploy-static-assets.ps1` (script upload S3 chuẩn hóa metadata)

### 3.3. CloudFront Cache Policy (`XoSoChinDuc-Revalidation`)
- **Policy ID**: `b8a6eec1-841f-45aa-b7ba-785bb85e4417`
- **MinTTL / DefaultTTL / MaxTTL**: `0` / `0` / `31536000` (tôn trọng `Cache-Control` từ S3 origin).
- **Compression**: Gzip = `true`, Brotli = `true`.
- **QueryStringsConfig**: `whitelist` với danh sách `["v"]` — bắt buộc để CloudFront tách cache key giữa `?v=<hash1>` và `?v=<hash2>`.
- **HeadersConfig / CookiesConfig**: `none`.

---

## 4. Lệnh Cập Nhật Cache Metadata Cho CSS & JS Trên S3 (Memory / Immutable Cache)

Nếu trên S3 đã có sẵn các file `css/` và `js/` với `Cache-Control` cũ (ví dụ `max-age=3600`) và bạn muốn cập nhật ngay thành `public, max-age=31536000, immutable` để trình duyệt dùng **memory/disk cache** mà không phải reload lại:

```powershell
$Bucket = "xoso-chinduc-sitebucket-u5pob4ibc8ld"
$Profile = "default"
$DistributionId = "E3J3FIVNK1X6H5"

# 1. Cập nhật metadata cho toàn bộ CSS trên S3 (không cần upload lại từ local)
aws s3 cp "s3://$Bucket/css/" "s3://$Bucket/css/" `
    --recursive `
    --profile $Profile `
    --metadata-directive REPLACE `
    --cache-control "public, max-age=31536000, immutable" `
    --content-type "text/css; charset=utf-8"

# 2. Cập nhật metadata cho toàn bộ JS trên S3
aws s3 cp "s3://$Bucket/js/" "s3://$Bucket/js/" `
    --recursive `
    --profile $Profile `
    --metadata-directive REPLACE `
    --cache-control "public, max-age=31536000, immutable" `
    --content-type "application/javascript; charset=utf-8"

# 3. (Tùy chọn - chạy 1 lần nếu CloudFront đang giữ header cũ cho ?v= hiện tại)
aws cloudfront create-invalidation `
    --profile $Profile `
    --distribution-id $DistributionId `
    --paths "/css/*" "/js/*"
```

---

## 5. Quy Trình Phát Hành Chuẩn (Khi Có Thay Đổi Code / CSS / JS)

1. **Chạy test & đóng gói Lambda**:
   ```powershell
   .\mvnw.cmd -Plambda package
   ```
2. **Render static HTML** vào `output/` bằng `StaticSiteMinhNgocGenerator` (tự sinh `?v=<hash>` mới cho toàn bộ trang).
3. **Upload lên S3 & invalidate có chọn lọc HTML**:
   ```powershell
   .\scripts\deploy-static-assets.ps1
   ```
   *(Script tự đặt `immutable` cho CSS/JS, `86400` cho images/fonts, `no-cache, max-age=0, must-revalidate` cho HTML, và chỉ invalidate các HTML entrypoints — không dùng `/*`.)*
4. **Deploy Lambda** (nếu sửa Java/template/SAM):
   ```powershell
   sam deploy
   ```

---

## 6. Kiểm Chứng Sau Deploy

```powershell
# Kiểm tra S3 metadata
aws s3api head-object --bucket xoso-chinduc-sitebucket-u5pob4ibc8ld --key index.html --profile default
aws s3api head-object --bucket xoso-chinduc-sitebucket-u5pob4ibc8ld --key js/app.js --profile default

# Kiểm tra HTTP response từ CloudFront
curl.exe -sI https://vesochinduc.com/index.html
curl.exe -sI "https://vesochinduc.com/js/app.js?v=<hash>"
```

Kỳ vọng:
- `index.html`: `Cache-Control: no-cache, max-age=0, must-revalidate`
- `js/*.js?v=<hash>` và `css/*.css?v=<hash>`: `Cache-Control: public, max-age=31536000, immutable`
- Khi chuyển trang trên trình duyệt (không bật Disable Cache), CSS/JS có cùng `?v=<hash>` được lấy từ `memory cache` / `disk cache` (không tốn request tải lại); khi có release mới, `?v=<hash>` đổi và trình duyệt tự tải bản mới ngay.
