package com.xoso.chinduc.xosochinduc.publish;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Upload các file HTML vừa sinh lên S3 và xác nhận từng object đã nằm trên S3 với đúng kích thước.
 * Chỉ làm việc với S3 — không biết gì về trạng thái publish hay cách sinh trang.
 *
 * <p>Trước khi ghi, so sánh MD5 nội dung với ETag của object hiện có: nếu nội dung và Cache-Control đều giống thì KHÔNG ghi lại
 * (tiết kiệm PUT và để sitemap không báo lastmod sai). Khi bucket mã hoá bằng SSE-KMS, ETag không phải MD5 nên phép so sánh
 * luôn "khác" và hành vi quay về như cũ (luôn ghi).
 */
public class SiteS3Publisher {

    private static final Logger log = LoggerFactory.getLogger(SiteS3Publisher.class);

    // URL mới nhất được dùng lại mỗi kỳ nên trình duyệt phải xác thực lại với CDN.
    private static final String LATEST_CACHE = "public, max-age=0, s-maxage=86400, must-revalidate";

    String cacheFor(String key, boolean complete) {
        if (!complete) return shortCacheControl;
        if (isArchive(key)) return longCacheControl;
        return key.endsWith("index.html") ? LATEST_CACHE : shortCacheControl;
    }

    boolean needsInvalidation(String previous) {
        return !Objects.equals(previous, shortCacheControl);
    }

    /** Trang lưu theo ngày, ví dụ xsmn/2026/11/09/index.html. Các trang còn lại là trang "mới nhất". */
    private static final Pattern ARCHIVE_KEY = Pattern.compile(".*\\d{4}/\\d{2}/\\d{2}/index\\.html$");

    /**
     * Kết quả một lần upload.
     *
     * @param keys             mọi S3 key của lần sinh này (đã có mặt trên S3 với đúng nội dung)
     * @param changed          các key có NỘI DUNG mới hoặc mới tạo (dùng cho lastmod của sitemap)
     * @param overwrittenFinal các key đổi nội dung hoặc chính sách cache khi bản cũ có TTL dài
     */
    public record UploadResult(List<String> keys, List<String> changed, List<String> overwrittenFinal) {
    }

    private final S3Client s3;
    private final String bucket;
    private final String shortCacheControl;
    private final String longCacheControl;

    /**
     * @param shortCacheControl cho trang còn đang được cập nhật (CloudFront giữ rất ngắn nên người dùng tải lại là thấy bản mới)
     * @param longCacheControl  cho trang theo ngày đã hoàn tất
     */
    public SiteS3Publisher(S3Client s3, String bucket, String shortCacheControl, String longCacheControl) {
        this.s3 = s3;
        this.bucket = bucket;
        this.shortCacheControl = shortCacheControl;
        this.longCacheControl = longCacheControl;
    }

    /** Các file gốc của site không do bộ sinh trang tạo ra mà nằm trong resources/static; luôn phải có mặt ở gốc bucket. */
    private static final List<String> ROOT_STATIC_FILES = List.of("ads.txt");
    private static final String ROOT_FILE_CACHE_CONTROL = "public, max-age=3600";

    /**
     * Bảo đảm các file gốc (hiện là {@code ads.txt} cho Google AdSense) tồn tại trên S3 với đúng nội dung của bản đóng gói trong
     * Lambda: thiếu thì tạo lại, khác nội dung thì cập nhật, giống hệt thì không ghi. Nhờ vậy file bị xóa nhầm (vd. do
     * {@code aws s3 sync --delete}) sẽ tự được khôi phục ở lần publish kế tiếp.
     *
     * @return danh sách file vừa được tạo lại hoặc cập nhật
     */
    public List<String> ensureRootFiles() {
        List<String> written = new ArrayList<>();
        for (String name : ROOT_STATIC_FILES) {
            byte[] bytes = readClasspath("/static/" + name);
            if (bytes == null) {
                log.warn("Không tìm thấy /static/{} trong gói Lambda — bỏ qua.", name);
                continue;
            }
            HeadObjectResponse head = headOrNull(name);
            boolean same = head != null && head.contentLength() != null && head.contentLength() == bytes.length
                    && md5Hex(bytes).equalsIgnoreCase(stripQuotes(head.eTag()))
                    && Objects.equals(head.cacheControl(), ROOT_FILE_CACHE_CONTROL);
            if (!same) {
                log.warn("{} {} trên s3://{} — ghi lại từ bản đóng gói.", name, head == null ? "đang THIẾU" : "khác bản chuẩn", bucket);
                upload(bytes, name, ROOT_FILE_CACHE_CONTROL);
                written.add(name);
            }
        }
        return written;
    }

    private static byte[] readClasspath(String resource) {
        try (java.io.InputStream in = SiteS3Publisher.class.getResourceAsStream(resource)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được resource " + resource, e);
        }
    }

    /** Như {@link #publish} nhưng chỉ trả danh sách S3 key (giữ cho nơi gọi cũ). */
    public List<String> uploadAll(Path root, Predicate<String> finalPage) {
        return publish(root, finalPage).keys();
    }

    /**
     * Upload mọi file dưới {@code root}. Trang theo ngày được upload TRƯỚC, trang "mới nhất" sau cùng.
     * Ném exception nếu bất kỳ upload hoặc bước xác nhận nào thất bại (caller sẽ không ghi trạng thái publish).
     *
     * @param finalPage xác định trang đã đủ kết quả để cache theo loại URL
     */
    public UploadResult publish(Path root, Predicate<String> finalPage) {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing((Path p) -> !isArchive(keyOf(root, p))).thenComparing(Path::toString))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được thư mục output " + root, e);
        }
        if (files.isEmpty()) {
            throw new IllegalStateException("Không có file nào để upload trong " + root);
        }
        List<String> keys = new ArrayList<>(files.size());
        List<String> changed = new ArrayList<>();
        List<String> overwrittenFinal = new ArrayList<>();
        int written = 0;
        for (Path file : files) {
            String key = keyOf(root, file);
            String cacheControl = cacheFor(key, finalPage.test(key));
            Outcome outcome = uploadIfNeeded(file, key, cacheControl);
            keys.add(key);
            if (outcome.bodyChanged()) {
                changed.add(key);
            }
            if (outcome.previousWasLongCached()) {
                overwrittenFinal.add(key);
            }
            if (outcome.written()) {
                written++;
            }
        }
        log.info("Đã xác nhận {} object trên s3://{} (ghi mới/đổi {}, nội dung đổi {})", keys.size(), bucket, written, changed.size());
        return new UploadResult(keys, changed, overwrittenFinal);
    }

    private record Outcome(boolean written, boolean bodyChanged, boolean previousWasLongCached) {
    }

    private Outcome uploadIfNeeded(Path file, String key, String cacheControl) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được " + file, e);
        }
        HeadObjectResponse head = headOrNull(key);
        boolean sameBody = head != null && head.contentLength() != null && head.contentLength() == bytes.length
                && md5Hex(bytes).equalsIgnoreCase(stripQuotes(head.eTag()));
        boolean sameCache = head != null && Objects.equals(head.cacheControl(), cacheControl);
        boolean previousWasLong = head != null && needsInvalidation(head.cacheControl());
        if (sameBody && sameCache) {
            return new Outcome(false, false, false);                // giống hệt: khỏi ghi lại
        }
        upload(bytes, key, cacheControl);
        return new Outcome(true, !sameBody, previousWasLong);
    }

    private HeadObjectResponse headOrNull(String key) {
        try {
            return s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (NoSuchKeyException e) {
            return null;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return null;
            }
            throw e;
        }
    }

    private void upload(byte[] bytes, String key, String cacheControl) {
        s3.putObject(PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(contentTypeOf(key))
                .cacheControl(cacheControl)
                .build(), RequestBody.fromBytes(bytes));

        long remote = s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build()).contentLength();
        if (remote != bytes.length) {
            throw new IllegalStateException("Sau upload s3://" + bucket + "/" + key + " có " + remote
                    + " byte, mong đợi " + bytes.length);
        }
    }

    static boolean isArchive(String key) {
        return ARCHIVE_KEY.matcher(key).matches();
    }

    private static String stripQuotes(String etag) {
        return etag == null ? "" : etag.replace("\"", "");
    }

    private static String md5Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 không khả dụng", e);
        }
    }

    private static String keyOf(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private static String contentTypeOf(String key) {
        if (key.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (key.endsWith(".txt")) {
            return "text/plain; charset=utf-8";          // ads.txt, robots.txt
        }
        try {
            String probed = Files.probeContentType(Path.of(key));
            return probed != null ? probed : "application/octet-stream";
        } catch (IOException e) {
            return "application/octet-stream";
        }
    }
}
