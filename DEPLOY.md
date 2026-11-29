# Triển khai: cập nhật kết quả xổ số THEO TỪNG GIẢI (Static HTML → S3 → CloudFront)

> Trạng thái: **mới chỉnh sửa source code và cấu hình. Chưa build bằng Maven, chưa deploy lên AWS.**
> Vùng dùng cho Lambda và S3: `ap-southeast-1` (Singapore).
> Bản này **thay thế** thiết kế trước (CloudFront Function + KeyValueStore + redirect `/`). Không còn redirect, không còn KVS.

## 1. Cách hoạt động

```
EventBridge Scheduler (giờ VN, mỗi PollMinutes phút trong khung giờ của từng miền)
  → Lambda (Java 21), sự kiện: SOUTH | CENTRAL | NORTH
     1. Ngoài khung giờ? → thoát.   Đọc trạng thái đã publish của ngày (S3: _state/yyyy-MM-dd.txt).
     2. Miền đã đủ mọi giải của mọi đài? → thoát, không gọi API.
     3. Gọi API Minh Ngọc cho từng đài mở thưởng hôm nay (miền Bắc: một endpoint).
     4. Kiểm tra TỪNG GIẢI: đủ số lượng, đúng độ dài, toàn chữ số, response đúng ngày. Giải hợp lệ MỚI → gộp vào trạng thái.
        Giải đã publish không bao giờ bị ghi đè hay xóa (API trả thiếu/rỗng/lỗi thì giữ nguyên).
     5. Không có giải mới? → thoát (không render, không upload).
     6. Có giải mới → render các trang bị ảnh hưởng: trang tổng hợp miền, các trang đài của miền, trang chủ.
        Ô giải chưa có kết quả vẫn là animation loading như hiện tại (template tự xử lý khi danh sách số rỗng).
     7. Upload HTML lên S3, HeadObject xác nhận từng file.
     8. CHỈ SAU ĐÓ mới ghi trạng thái mới (ghi có điều kiện If-Match: hai lần chạy trùng nhau không ghi đè nhau).
```

Phân biệt rõ:
- **Dữ liệu cho HTML** = trạng thái đã publish + giải mới hợp lệ (không phải response thô của API).
- **Trạng thái theo dõi độc lập** Ngày → Miền → Đài → Giải; miền "hoàn tất" chỉ để dừng việc kiểm tra, không quyết định giải lẻ có được publish hay không.
- Nhiều đài miền Nam/Trung mỗi ngày: mỗi đài một cột, theo dõi riêng (một đài xong không có nghĩa cả miền xong).
- Các bảng "cùng thứ tuần trước" của trang đài được lấy một lần rồi lưu trong trạng thái, các lần kiểm tra sau không gọi lại.

## 2. File đã sửa / tạo (so với bản trước)

| File | Việc |
|---|---|
| `data/minhngoc/PrizeCompleteness.java` | Viết lại: kiểm tra TỪNG GIẢI (số lượng + độ dài + chữ số) |
| `data/minhngoc/MinhNgocResultProvider.java` | Thêm `mienBacPrizes()`, `stationPrizes()` và chế độ bắt buộc có ngày trong response |
| `render/StaticSiteMinhNgocGenerator.java` | Thêm `Scope.HOME` (chỉ trang chủ) |
| `publish/DayState.java` (mới) | Trạng thái đã publish + quy tắc gộp bảo vệ dữ liệu |
| `publish/StateStore.java`, `StateConflictException.java` (mới) | Lưu trạng thái ở S3, ghi có điều kiện |
| `publish/StatefulResultProvider.java` (mới) | Đưa trạng thái vào generator hiện có (không viết lại generator) |
| `publish/PublishService.java`, `PublishTask.java`, `PublishConfig.java`, `SiteS3Publisher.java`, `LotteryPublishHandler.java` | Viết lại theo luồng trên; bỏ tác vụ FINALIZE |
| `publish/KvsPublisher.java` | **Xóa** |
| `pom.xml` | Bỏ `cloudfrontkeyvaluestore` và `http-auth-aws-crt` |
| `template.yaml` | Bỏ KVS và CloudFront Function; chặn CloudFront đọc `_state/`; lifecycle xóa trạng thái sau 30 ngày; lịch 3 miền |

Không đổi: template HTML, CSS, JavaScript, animation loading, cấu trúc HTML, Vietlott/Điện toán, URL public, nguồn API và cách chuẩn hóa dữ liệu.

## 3. Cache (tiêu chí 9)

- Trang chưa hoàn tất (kể cả trang theo ngày đang cập nhật và mọi trang "mới nhất"): `Cache-Control: public, max-age=0, s-maxage=30` → tải lại trang sau tối đa khoảng 30 giây là thấy bản mới.
- Trang của một miền khi miền đó đã hoàn tất: `public, max-age=300, s-maxage=3600`. Trang chủ chỉ chuyển sang cache dài khi cả ba miền xong.
- Không dùng invalidation. Cache policy CloudFront là `CachingOptimized` (Minimum TTL 1 giây nên `s-maxage` được tôn trọng). CSS/JS cache theo bước nạp ban đầu (1 ngày).

## 4. Biến môi trường của Lambda (đã khai báo trong `template.yaml`)

| Biến | Ý nghĩa | Mặc định |
|---|---|---|
| `SITE_BUCKET` | Tự điền từ template | – |
| `WINDOW_SOUTH/CENTRAL/NORTH` | Khung giờ VN cho phép kiểm tra (`HH:mm-HH:mm`) | `16:10-17:30`, `17:10-18:30`, `18:10-19:30` |
| `CACHE_CONTROL_SHORT/LONG` | Cache-Control cho trang đang cập nhật / đã hoàn tất | xem mục 3 |
| `OUTPUT_DIR` | Thư mục tạm | `/tmp/site` |

Chu kỳ kiểm tra là tham số `PollMinutes` của template (3, 5 hoặc 10; mặc định 3).

## 5. Các bước triển khai (Windows)

### Bước 0 – Cài công cụ (một lần)
JDK 21, Maven, AWS CLI v2, AWS SAM CLI. Kiểm tra: `java -version`, `mvn -v`, `aws --version`, `sam --version`. Đăng nhập: `aws configure` (region `ap-southeast-1`), kiểm tra `aws sts get-caller-identity`.

### Bước 1 – Đóng gói Lambda
```
mvn -Plambda -DskipTests package
```
Kết quả: `target/xosochinduc-lambda.zip`. Nếu Maven báo lỗi tên hàm AWS SDK (đặc biệt `ifMatch` / `ifNoneMatch` của `PutObjectRequest`), gửi mình nguyên văn lỗi.

### Bước 2 – Tạo hạ tầng
```
sam deploy --guided
```
Stack Name `xoso-chinduc`, Region `ap-southeast-1`, giữ mặc định (**SchedulesState=DISABLED**), cho phép tạo IAM role, lưu `samconfig.toml`. Chờ 5–10 phút. Ghi lại `SiteUrl` và `BucketName` ở phần Outputs.

### Bước 3 – Nạp trang ban đầu (một lần)
1. Chạy `StaticSiteMinhNgocGenerator` (IntelliJ: Run). Thư mục `output/` được tạo.
2. Đẩy lên S3 (thay `BUCKET`):
```
aws s3 sync output s3://BUCKET --exclude "*.html" --cache-control "public, max-age=86400"
aws s3 sync output s3://BUCKET --exclude "*" --include "*.html" --cache-control "public, max-age=0, s-maxage=30" --content-type "text/html; charset=utf-8"
```
3. Mở `SiteUrl` kiểm tra trang chủ.

### Bước 4 – Chạy thử thủ công (chưa bật lịch)
Lambda Console → `xoso-chinduc-publish` → *Test* → event:
```json
{"type":"SOUTH","date":"2026-11-09","force":true}
```
Dùng ngày đã có kết quả đầy đủ. Kết quả mong đợi: `PUBLISHED:...` ở lần đầu, `REGION_COMPLETE` hoặc `NO_CHANGE` ở lần sau (không upload thêm). Kiểm tra S3 có `xsmn/2026/11/09/index.html`, `ngay/2026/11/09/index.html` và `_state/2026-11-09.txt`; mở trang đài xem đủ 4 bảng. Thử `NORTH` và `CENTRAL` tương tự.
Lưu ý: `force` bỏ qua khung giờ và bỏ qua "miền đã hoàn tất", nhưng vẫn áp dụng đầy đủ quy tắc kiểm tra dữ liệu.

### Bước 5 – Bật lịch tự động
```
sam deploy --parameter-overrides SchedulesState=ENABLED
```
Ngày đầu theo dõi CloudWatch Logs. Các kết quả bình thường: `SKIPPED_OUTSIDE_WINDOW`, `NO_CHANGE`, `REGION_COMPLETE`, `NO_SCHEDULE`, `PUBLISHED:<giải>[:REGION_COMPLETE]`. Log cũng ghi giá trị bị bỏ qua vì chưa hợp lệ.

### Quay lại / dừng
- Dừng cập nhật: `sam deploy --parameter-overrides SchedulesState=DISABLED`.
- Làm lại một ngày: xóa `_state/yyyy-MM-dd.txt` trong S3 rồi chạy thử lại. HTML đã publish không bị xóa.

## 6. Chi phí AWS phát sinh (chưa có usage nên không tính số tiền)
- Lambda: khoảng 3 miền × khung giờ ÷ chu kỳ lần/ngày (mặc định 3 phút), phần lớn thoát sớm (chưa có giải mới, ngoài giờ, đã hoàn tất).
- EventBridge Scheduler: mỗi lần kích hoạt là một invocation.
- S3: mỗi lần kiểm tra có 1 GET trạng thái; mỗi lần có giải mới có khoảng 10–12 PUT, HEAD tương ứng và 1 PUT trạng thái. GET từ CloudFront.
- CloudFront: request và truyền dữ liệu. Không có CloudFront Function, KVS hay invalidation.
- Gọi API Minh Ngọc: mỗi lần kiểm tra gọi 1 endpoint cho mỗi đài mở thưởng (miền Nam ≤ 4, Trung ≤ 3, Bắc 1), dừng khi miền hoàn tất.
- CloudWatch Logs. Tra bảng giá và free tier theo vùng trước khi ước tính.

## 7. Rủi ro và điều chưa xác minh được
1. **Chưa build Maven, chưa deploy.** Đã làm: biên dịch toàn bộ Java với bản giả của AWS SDK, mô phỏng toàn luồng với S3 giả (có ETag, ghi có điều kiện), `cfn-lint` cho `template.yaml` (không lỗi), 15 test cũ đạt. Tên phương thức AWS SDK Java (`ifMatch`, `ifNoneMatch`, `getObjectAsBytes`…) chưa biên dịch với thư viện thật.
2. **Định dạng response Minh Ngọc khi đang quay dở chưa được kiểm chứng.** Mình giả định ô chưa quay là ô trống hoặc không có chữ số; ô đã quay chứa đúng các dãy số. Nếu ô chưa quay chứa ký tự/chữ số giữ chỗ, hoặc ô đã quay có thẻ lồng nhau (parser hiện chỉ đọc chữ trực tiếp trong `<td>`), giải sẽ bị bỏ qua hoặc nhận nhầm. Cách kiểm chứng: lưu nguyên nội dung `https://xosominhngoc.com/getkqxs/<slug>/<dd-MM-yyyy>.js` vài lần trong lúc đang quay rồi gửi mình.
3. **Độ dài số của từng giải** theo thể lệ chuẩn (miền Bắc: ĐB/G1/G2/G3 5 số, G4/G5 4 số, G6 3 số, G7 2 số; miền Trung/Nam: G8 2, G7 3, G6 4, G5 4, G4..G1 5, ĐB 6). Nếu Minh Ngọc hiển thị khác, giải đó sẽ không bao giờ được publish; log có ghi giá trị bị từ chối.
4. **Một giải đã publish không bao giờ bị sửa.** Nếu API sau đó trả giá trị hợp lệ khác, chỉ ghi cảnh báo trong log; sửa tay bằng cách xóa file trạng thái của ngày đó.
5. Mỗi lần có giải mới, cả trang miền và toàn bộ trang đài của miền đó được upload lại (không chỉ ô thay đổi), vì đây là HTML tĩnh.
6. Trang hiển thị một giải nhiều số (G3, G4…) chỉ khi giải đó đủ toàn bộ số; chưa hiện từng số lẻ.
7. Giờ chạy: EventBridge Scheduler (hỗ trợ múi giờ VN). Phút chạy lệch 0/1/2 giữa ba miền, nên các lần chạy hiếm khi trùng; nếu trùng, ghi có điều kiện làm lần sau đọc lại và gộp lại.
8. Chưa có tên miền riêng, canonical, sitemap, robots (trong source ban đầu cũng chưa có).
