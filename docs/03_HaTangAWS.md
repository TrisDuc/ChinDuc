# XỔ SỐ CHÍN ĐỨC — Hạ tầng AWS

*AWS Resources • CloudFormation • Lambda • EventBridge Scheduler • S3 • CloudFront • Cost Management*

**BỘ TÀI LIỆU BÀN GIAO KỸ THUẬT**
- Phiên bản tài liệu: `1.1` | Ngày cập nhật: `07/12/2026`

---

## 1. Thông tin stack hiện tại

| Output key | Value | Ghi chú |
|---|---|---|
| **BucketName** | `xoso-chinduc-sitebucket-u5pob4ibc8ld` | Bucket lưu website và trạng thái publish (`_state/`). |
| **DistributionId** | `E3J3FIVNK1X6H5` | CloudFront distribution. |
| **PublishFunctionName** | `xoso-chinduc-publish` | Tên Lambda publisher. |
| **SiteUrl** | `https://d176j7zoydaa00.cloudfront.net` | URL mặc định của CloudFront (domain chính: `https://vesochinduc.com`). |

Stack name: `xoso-chinduc` | Region: `ap-southeast-1`.

## 2. Cấu hình CloudFormation / SAM

| Parameter | Giá trị trong `template.yaml` / `samconfig.toml` |
|---|---|
| `SchedulesState` | `DISABLED` (trong repo; kiểm tra stack thực tế bằng `describe-stacks`) |
| `PollMinutes` | `3` (cho phép `3`, `5`, `10`) |
| `WindowSouth` | `16:10-17:30` |
| `WindowCentral` | `17:10-18:30` |
| `WindowNorth` | `18:10-19:30` |
| `CloudFrontPriceClass` | `PriceClass_200` |

## 3. Amazon S3 (`SiteBucket`)

- Mã hóa mặc định: SSE-S3 (`AES256`).
- Block Public Access: bật cả 4 cờ; `DeletionPolicy` & `UpdateReplacePolicy`: `Retain`.
- Lifecycle rule `ExpireOldState`: xóa `_state/` sau 30 ngày.
- Bucket policy: cho phép CloudFront OAC `s3:GetObject` (trừ `_state/*`) và `s3:ListBucket` (để object thiếu trả 404 qua custom error page `/404.html`).

## 4. Amazon CloudFront (`SiteDistribution`)

| Thuộc tính | Cấu hình trong `template.yaml` (đã cập nhật) |
|---|---|
| **Origin** | Regional S3 bucket domain (`site-s3`), Origin Access Control (`sigv4`). |
| **Default root object** | `index.html` |
| **Viewer protocol** | `redirect-to-https` |
| **Allowed/cached methods** | `GET`, `HEAD` |
| **Compression / HTTP / IPv6** | Enabled (Gzip + Brotli), `http2and3`, IPv6 Enabled. |
| **Cache policy** | `XoSoChinDuc-Revalidation` (`b8a6eec1-841f-45aa-b7ba-785bb85e4417`): `MinTTL=0`, `DefaultTTL=0`, `MaxTTL=31536000`, **QueryStringsConfig: whitelist `["v"]`**, `HeadersConfig: none`, `CookiesConfig: none`. |
| **Custom error 403 / 404** | Trả `/404.html`, HTTP status `404`, `ErrorCachingMinTTL=10`. |

> **Lưu ý chuyển đổi**: Trước ngày `07/12/2026`, distribution đang dùng `Managed-CachingOptimized` (`658327ea-f89d-4fab-a63d-7e88639e58f6`, `QueryStringBehavior: none`). Cần chạy lệnh `update-cache-policy` (bổ sung whitelist `v`) và `update-distribution` (hoặc `sam deploy`) để gắn `b8a6eec1-841f-45aa-b7ba-785bb85e4417` lên production.

## 5. AWS Lambda Publisher (`PublishFunction`)

- Function: `xoso-chinduc-publish` | Runtime: `java21` | Arch: `arm64` | Memory: `1024 MB` | Timeout: `180s` | Retry: `0`.
- Handler: `com.xoso.chinduc.xosochinduc.publish.LotteryPublishHandler::handleRequest`.
- Environment variables: `SITE_BUCKET`, `WINDOW_SOUTH`, `WINDOW_CENTRAL`, `WINDOW_NORTH`, `CACHE_CONTROL_SHORT`, `CACHE_CONTROL_LONG` (cả hai đặt `'no-cache, max-age=0, must-revalidate'`).

## 6. EventBridge Scheduler

| Schedule | Cron expression (`Asia/Ho_Chi_Minh`) | Input | Window Lambda kiểm tra |
|---|---|---|---|
| `SouthSchedule` | `cron(0/${PollMinutes} 16-17 * * ? *)` | `{"type":"SOUTH"}` | `16:10–17:30` |
| `CentralSchedule` | `cron(1/${PollMinutes} 17-18 * * ? *)` | `{"type":"CENTRAL"}` | `17:10–18:30` |
| `NorthSchedule` | `cron(2/${PollMinutes} 18-19 * * ? *)` | `{"type":"NORTH"}` | `18:10–19:30` |

## 7. Chính sách Cache (Đã chuẩn hóa)

| Loại object | `Cache-Control` | Hành vi tại Browser & CloudFront |
|---|---|---|
| **HTML** (`*.html`) | `no-cache, max-age=0, must-revalidate` | Luôn revalidate (`If-None-Match`); trả `304` khi không đổi, `200` ngay khi có bản mới chứa `?v=<hash>` mới. |
| **CSS & JS có version** (`css/*.css?v=...`, `js/*.js?v=...`) | `public, max-age=31536000, immutable` | Lưu trong memory/disk cache 1 năm, không reload lại khi chuyển trang; URL đổi khi nội dung đổi. |
| **Images & Fonts** (`images/*`, `fonts/*`) | `public, max-age=86400` | Cache 1 ngày. |
| **State object** (`_state/*`) | `no-store` | Không cache; chỉ nội bộ Lambda đọc/ghi. |

## 8. Quản lý chi phí & Lệnh kiểm tra stack

Các thành phần phát sinh chi phí: Lambda invocations/duration, EventBridge Scheduler, S3 requests (`GET`/`PUT`/`HEAD`) & storage, CloudFront requests & data transfer out, CloudWatch Logs.

```powershell
aws cloudformation describe-stacks `
  --stack-name xoso-chinduc `
  --region ap-southeast-1 `
  --query "Stacks[0].Outputs" `
  --output table

aws cloudformation describe-stacks `
  --stack-name xoso-chinduc `
  --region ap-southeast-1 `
  --query "Stacks[0].Parameters" `
  --output table

aws lambda get-function-configuration `
  --function-name xoso-chinduc-publish `
  --region ap-southeast-1
```
