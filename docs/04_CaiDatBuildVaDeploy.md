# XỔ SỐ CHÍN ĐỨC — Cài đặt, build và triển khai

*Prerequisites • Local Setup • Maven Lambda Package • SAM Deploy • S3 Static Assets • CloudFront Cache*

**BỘ TÀI LIỆU BÀN GIAO KỸ THUẬT**
- Phiên bản tài liệu: `1.1` | Ngày cập nhật: `07/12/2026`

> **Nguồn sự thật của quy trình**: Các bước trong tài liệu này được xây dựng từ `pom.xml`, `src/assembly/lambda-zip.xml`, `template.yaml`, `samconfig.toml`, `scripts/deploy-static-assets.ps1` và các lớp Java hiện tại. `DEPLOY.md` là tài liệu cũ không còn sử dụng.

---

## 1. Phạm vi quy trình

Quy trình triển khai gồm hai phần phối hợp với nhau:
1. **Lambda & Hạ tầng SAM** (`mvn -Plambda package` + `sam deploy`): Cập nhật mã Java, template Thymeleaf, cấu hình `CACHE_CONTROL_*` và CloudFront distribution.
2. **Static HTML & Assets lên S3** (`StaticSiteMinhNgocGenerator` + `scripts/deploy-static-assets.ps1`): Render toàn bộ site kèm `?v=<hash>` mới, upload CSS/JS với `immutable`, HTML với `no-cache`, và invalidate có chọn lọc các HTML entrypoints.

## 2. Công cụ cần có

| Công cụ | Yêu cầu | Lệnh kiểm tra |
|---|---|---|
| **JDK 21** | `java.version = 21`, runtime Lambda `java21` | `java -version` |
| **Apache Maven / `mvnw.cmd`** | Build artifact và chạy JUnit tests | `mvn -version` |
| **AWS CLI v2** | Kiểm tra account, S3 metadata, CloudFront | `aws --version` |
| **AWS SAM CLI** | Validate và deploy `template.yaml` | `sam --version` |
| **PowerShell** | Chạy các lệnh và `scripts/deploy-static-assets.ps1` | `$PSVersionTable.PSVersion` |

## 3. Xác nhận AWS account và stack hiện tại

```powershell
cd E:\TriVD\Personal\XoSoChinDuc
aws sts get-caller-identity --profile default --region ap-southeast-1
aws cloudformation describe-stacks `
  --stack-name xoso-chinduc `
  --region ap-southeast-1 `
  --query "Stacks[0].Outputs" `
  --output table
```

## 4. Build ZIP Lambda và chạy test

```powershell
# Chạy toàn bộ unit tests (bao gồm AssetVersionTest) và đóng gói target/xosochinduc-lambda.zip
.\mvnw.cmd -Plambda package

# Xác nhận artifact vừa tạo
Get-Item .\target\xosochinduc-lambda.zip | Select-Object FullName, Length, LastWriteTime
```

`src/assembly/lambda-zip.xml` giữ lại `static/css/**` và `static/js/**` (~35 KB nén) trong ZIP để `AssetVersion` tính ra mã SHA-256 giống hệt local, đồng thời loại bỏ Tomcat embedded, DevTools, Lombok, `static/images/**` và `static/fonts/**`.

## 5. Deploy SAM / CloudFormation

```powershell
sam validate --template-file template.yaml
sam deploy
```

> Lưu ý `samconfig.toml` đang đặt `SchedulesState="DISABLED"`. Chỉ chuyển sang `"ENABLED"` khi đã kiểm tra và chủ động muốn EventBridge tự gọi Lambda định kỳ.

## 6. Quy trình phát hành CSS/JS & HTML lên S3 (Chuẩn mới)

Thay vì upload thủ công từng file với `Cache-Control` mặc định, sử dụng script **`scripts/deploy-static-assets.ps1`** sau khi render `output/`:

```powershell
# Bước 1: Chạy StaticSiteMinhNgocGenerator (từ IDE hoặc Maven) để sinh output/ với ?v=<hash> mới
# Bước 2: Chạy thử kiểm tra (DryRun)
.\scripts\deploy-static-assets.ps1 -DryRun

# Bước 3: Upload thật lên S3 và invalidate HTML entrypoints
.\scripts\deploy-static-assets.ps1
```

Script thực hiện đúng 4 bước an toàn:
1. Upload `css/` và `js/` với `Cache-Control: public, max-age=31536000, immutable` và `Content-Type` chuẩn (`text/css; charset=utf-8`, `application/javascript; charset=utf-8`).
2. Upload `images/` và `fonts/` với `Cache-Control: public, max-age=86400`.
3. Upload toàn bộ `*.html` với `Cache-Control: no-cache, max-age=0, must-revalidate` và `Content-Type: text/html; charset=utf-8`.
4. Tạo CloudFront invalidation **chỉ cho các HTML entrypoints** (`"/"`, `"/index.html"`, `"/xsmb/index.html"`, `"/xsmt/index.html"`, `"/xsmn/index.html"`, `"/cai-dat-in.html"`, `"/404.html"`), **không** invalidate `/*`.

## 7. Cập nhật Cache Metadata CSS/JS hiện có trên S3 (không cần upload lại)

Nếu muốn đổi ngay `Cache-Control` của các file `css/` và `js/` đang nằm trên S3 thành `immutable` (để trình duyệt dùng memory/disk cache mà không reload):

```powershell
$Bucket = "xoso-chinduc-sitebucket-u5pob4ibc8ld"
$Profile = "default"

aws s3 cp "s3://$Bucket/css/" "s3://$Bucket/css/" --recursive --profile $Profile `
  --metadata-directive REPLACE --cache-control "public, max-age=31536000, immutable" --content-type "text/css; charset=utf-8"

aws s3 cp "s3://$Bucket/js/" "s3://$Bucket/js/" --recursive --profile $Profile `
  --metadata-directive REPLACE --cache-control "public, max-age=31536000, immutable" --content-type "application/javascript; charset=utf-8"
```

## 8. Kiểm tra sau triển khai

```powershell
aws s3api head-object --bucket xoso-chinduc-sitebucket-u5pob4ibc8ld --key index.html --profile default
aws s3api head-object --bucket xoso-chinduc-sitebucket-u5pob4ibc8ld --key js/app.js --profile default
curl.exe -sI https://vesochinduc.com/index.html
curl.exe -sI "https://vesochinduc.com/js/app.js?v=<hash>"
```
