package com.xoso.chinduc.xosochinduc.publish;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Upload các file HTML vừa sinh lên S3 và xác nhận từng object đã nằm trên S3 với đúng kích thước.
 * Chỉ làm việc với S3 — không biết gì về trạng thái publish hay cách sinh trang.
 */
public class SiteS3Publisher {

    private static final Logger log = LoggerFactory.getLogger(SiteS3Publisher.class);

    /** Trang lưu theo ngày, ví dụ xsmn/2026/11/09/index.html. Các trang còn lại là trang "mới nhất". */
    private static final Pattern ARCHIVE_KEY = Pattern.compile(".*\\d{4}/\\d{2}/\\d{2}/index\\.html$");

    private final S3Client s3;
    private final String bucket;
    private final String shortCacheControl;
    private final String longCacheControl;

    /**
     * @param shortCacheControl cho trang còn đang được cập nhật (CloudFront giữ rất ngắn nên người dùng tải lại là thấy bản mới)
     * @param longCacheControl  cho trang theo ngày đã hoàn tất (không còn thay đổi)
     */
    public SiteS3Publisher(S3Client s3, String bucket, String shortCacheControl, String longCacheControl) {
        this.s3 = s3;
        this.bucket = bucket;
        this.shortCacheControl = shortCacheControl;
        this.longCacheControl = longCacheControl;
    }

    /**
     * Upload mọi file dưới {@code root}. Trang theo ngày được upload TRƯỚC, trang "mới nhất" sau cùng.
     * Ném exception nếu bất kỳ upload hoặc bước xác nhận nào thất bại (caller sẽ không ghi trạng thái publish).
     *
     * @param finalPage cho biết một trang theo ngày (key) đã hoàn tất, được dùng Cache-Control dài; trang chưa hoàn tất và
     *                  mọi trang "mới nhất" dùng Cache-Control ngắn
     * @return danh sách S3 key đã upload
     */
    public List<String> uploadAll(Path root, Predicate<String> finalPage) {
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
        for (Path file : files) {
            String key = keyOf(root, file);
            upload(file, key, isArchive(key) && finalPage.test(key) ? longCacheControl : shortCacheControl);
            keys.add(key);
        }
        log.info("Đã upload và xác nhận {} object lên s3://{}", keys.size(), bucket);
        return keys;
    }

    private void upload(Path file, String key, String cacheControl) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được " + file, e);
        }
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

    private static String keyOf(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private static String contentTypeOf(String key) {
        if (key.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        try {
            String probed = Files.probeContentType(Path.of(key));
            return probed != null ? probed : "application/octet-stream";
        } catch (IOException e) {
            return "application/octet-stream";
        }
    }
}
