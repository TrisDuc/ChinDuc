# XỔ SỐ CHÍN ĐỨC — Danh mục và phạm vi bộ tài liệu

Mục lục, cách sử dụng, phạm vi nội dung đã được giữ lại và các điểm cần lưu ý khi đối chiếu source.

**BỘ TÀI LIỆU BÀN GIAO KỸ THUẬT**
- Cơ sở biên soạn: source XoSoChinDuc, các file cấu hình trong repository, CloudFormation Outputs (`02/12/2026`), và bản cập nhật chiến lược cache + asset versioning (`07/12/2026`).
- Phiên bản tài liệu: `1.1` | Ngày cập nhật: `07/12/2026`

---

## 1. Mục đích bộ tài liệu

Bộ tài liệu này mô tả **XoSoChinDuc** dựa trên source code và cấu hình hiện có trong repository. Mục tiêu là giúp developer tiếp nhận hiểu sản phẩm, kiến trúc, các thành phần chính, cấu hình AWS, cơ chế cache CloudFront/trình duyệt và quy trình build/deploy.

## 2. Danh sách tài liệu

| Mã | Tên file | Nội dung chính |
|---|---|---|
| **DOC-00** | `00_DanhMucVaPhamVi.md` | Mục lục, cơ sở biên soạn, giới hạn và điểm chưa xác minh. |
| **DOC-01** | `01_TongQuanVaYeuCau.md` | Tổng quan dự án, phạm vi, yêu cầu chức năng/phi chức năng, quy tắc nghiệp vụ và thuật ngữ. |
| **DOC-02** | `02_KienTrucVaKyThuat.md` | Kiến trúc ứng dụng, công nghệ, cấu trúc source, nguồn dữ liệu, parser, sinh static site, `AssetVersion` và luồng publish. |
| **DOC-03** | `03_HaTangAWS.md` | CloudFormation stack, S3, CloudFront, Lambda, EventBridge, chính sách cache, state và chi phí. |
| **DOC-04** | `04_CaiDatBuildVaDeploy.md` | Prerequisites, thiết lập local, build Lambda, deploy SAM, cập nhật static asset (`deploy-static-assets.ps1`) và invalidation. |
| **DOC-05** | `CLOUDFRONT_BROWSER_CACHE_STRATEGY.md` | Chi tiết nguyên nhân gốc rễ cache mobile, phân biệt browser/CloudFront cache và lệnh cập nhật metadata S3. |

## 3. Phạm vi đã giữ lại

- Tổng quan dự án, mục tiêu, phạm vi và bảng thuật ngữ.
- Yêu cầu chức năng/phi chức năng và quy tắc nghiệp vụ ở mức hệ thống.
- Kiến trúc hệ thống, kiến trúc ứng dụng, kiến trúc AWS và luồng dữ liệu.
- Tài liệu công nghệ, cấu trúc source, frontend/backend, static generation, data source, data validation và asset versioning (`AssetVersion`).
- Tài liệu AWS resources, CloudFormation, Lambda, EventBridge Scheduler, S3, CloudFront (`XoSoChinDuc-Revalidation`) và Cost Management.
- Prerequisites, local setup, build, deployment, static asset deployment (`scripts/deploy-static-assets.ps1`) và CloudFront invalidation.

## 4. Phạm vi đã loại theo yêu cầu

Bản tài liệu bàn giao này không triển khai riêng các nội dung sau: domain/DNS; IAM và phân quyền chi tiết; quy trình seed dữ liệu ban đầu; tài liệu mô tả chi tiết từng tính năng; vận hành/runbook và xử lý sự cố; kiểm thử, bảo mật và hiệu năng chi tiết; hồ sơ bàn giao/ownership/roadmap; bộ sơ đồ riêng.

## 5. Cơ sở kiểm tra source

| Nguồn đã đọc | Vai trò khi biên soạn |
|---|---|
| `pom.xml` | Xác định Java, Spring Boot, Thymeleaf, AWS SDK và profile đóng gói Lambda. |
| `src/assembly/lambda-zip.xml` | Xác định thành phần đóng gói vào `target/xosochinduc-lambda.zip` (giữ `static/css/**` và `static/js/**` để tính `AssetVersion`, loại `images/` và `fonts/`). |
| `template.yaml` | Xác định resource AWS, tham số, EventBridge, cấu hình S3/CloudFront/Lambda và biến `CACHE_CONTROL_*`. |
| `samconfig.toml` | Xác định stack name, region, parameter overrides hiện lưu trong source. |
| `src/main/java/...` | Đọc handler, publish service, state store, data source, parser, `AssetVersion`, generator và lịch đài. |
| `src/main/resources/templates` và `static` | Xác định tổ chức template (`fragments/layout.html` dùng `${assetVersion}`), CSS và JavaScript. |
| `scripts/deploy-static-assets.ps1` | Xác định quy trình upload CSS/JS (`immutable`), images/fonts và HTML (`no-cache`) lên S3. |

## 6. Các điểm cần đọc cẩn thận

- **Tách biệt source và trạng thái AWS**: Source repository cho biết cấu hình và logic có thể triển khai; khi cập nhật code (`AssetVersion`, `PublishConfig`, `template.yaml`), cần build lại `target/xosochinduc-lambda.zip`, chạy `sam deploy`, cập nhật CloudFront Cache Policy `XoSoChinDuc-Revalidation` và upload static/HTML lên S3 để production đồng bộ với source.
- **Tài liệu deploy cũ**: File `DEPLOY.md` trong repository là bản cũ và không còn đúng logic hiện tại; không dùng làm căn cứ.
- **Trạng thái Scheduler**: `samconfig.toml` lưu `SchedulesState="DISABLED"`. Cần đọc Parameters/Events của stack đang chạy để xác nhận trạng thái thực tế.
- **Nguồn điện toán**: Code có danh mục và lịch cho sáu game điện toán, nhưng `MinhNgocResultProvider` không override `getDienToan()` (trả `null`).
- **XoSoAPI**: Package `api/` dùng cho batch downloader (`DownloadYearMain`), tách biệt với luồng Lambda dùng `MinhNgocClient`.

## 7. Quy ước khi đọc tài liệu

- **"Đã xác nhận từ source"**: Nội dung có thể đối chiếu trực tiếp trong file Java, template, `pom.xml`, `template.yaml` hoặc script được liệt kê.
- **"Chưa xác minh trên AWS live"**: Thay đổi mới trong repo cần được deploy (`sam deploy`, `update-cache-policy`, `update-distribution`, `deploy-static-assets.ps1`) và kiểm tra bằng AWS CLI trước khi coi là đang chạy trên production.
- Các lệnh trong tài liệu dùng **PowerShell** trên Windows nếu không ghi chú khác.
