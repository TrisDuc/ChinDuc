package com.xoso.chinduc.xosochinduc.publish;

import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/**
 * Con trỏ backfill trên S3 ({@code _state/backfill-cursor.txt}): ngày TIẾP THEO cần xử lý (lùi dần về quá khứ) và số lần ngày đó
 * đã thất bại vì API lỗi. Ghi có điều kiện (If-Match theo ETag) nên hai lần backfill chạy chồng nhau không giẫm lên nhau.
 * Tương thích file cũ chỉ chứa một dòng ngày {@code yyyy-MM-dd}.
 *
 * <pre>
 *   date=2026-11-30
 *   failures=0
 * </pre>
 */
public class BackfillCursor {

    static final String KEY = "_state/backfill-cursor.txt";

    /** @param date null nếu chưa có con trỏ; @param etag null nếu chưa có file */
    public record Loaded(LocalDate date, int failures, String etag) {
    }

    private final S3Client s3;
    private final String bucket;

    public BackfillCursor(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    public Loaded load() {
        try {
            ResponseBytes<GetObjectResponse> object = s3.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(bucket).key(KEY).build());
            Loaded parsed = parse(object.asUtf8String());
            return new Loaded(parsed.date(), parsed.failures(), object.response().eTag());
        } catch (NoSuchKeyException e) {
            return new Loaded(null, 0, null);
        }
    }

    static Loaded parse(String text) {
        LocalDate date = null;
        int failures = 0;
        for (String raw : text.lines().toList()) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("failures=")) {
                failures = Integer.parseInt(line.substring("failures=".length()).trim());
            } else if (line.startsWith("date=")) {
                date = LocalDate.parse(line.substring("date=".length()).trim());
            } else {
                date = LocalDate.parse(line);                    // file cũ: chỉ có một dòng ngày
            }
        }
        return new Loaded(date, failures, null);
    }

    static String serialize(LocalDate date, int failures) {
        return "date=" + date + "\nfailures=" + failures + "\n";
    }

    /**
     * @return ETag mới của con trỏ, dùng cho lần ghi kế tiếp
     * @throws StateConflictException nếu con trỏ đã bị lần chạy khác thay đổi
     */
    public String save(LocalDate date, int failures, String expectedEtag) {
        PutObjectRequest.Builder request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(KEY)
                .contentType("text/plain; charset=utf-8")
                .cacheControl("no-store");
        if (expectedEtag == null) {
            request.ifNoneMatch("*");
        } else {
            request.ifMatch(expectedEtag);
        }
        try {
            PutObjectResponse response = s3.putObject(request.build(),
                    RequestBody.fromString(serialize(date, failures), StandardCharsets.UTF_8));
            return response.eTag();
        } catch (S3Exception e) {
            if (e.statusCode() == 412 || e.statusCode() == 409) {
                throw new StateConflictException("Con trỏ backfill đã bị lần chạy khác thay đổi", e);
            }
            throw e;
        }
    }
}
