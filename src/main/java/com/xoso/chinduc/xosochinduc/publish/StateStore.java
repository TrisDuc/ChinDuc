package com.xoso.chinduc.xosochinduc.publish;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/**
 * Lưu {@link DayState} của từng ngày dưới dạng một object S3 ({@code _state/yyyy-MM-dd.txt}); không cần DynamoDB hay KVS.
 * Thư mục {@code _state/} không được CloudFront phục vụ (xem bucket policy trong template.yaml).
 *
 * <p>Ghi có điều kiện (If-Match theo ETag / If-None-Match khi tạo mới): nếu hai lần chạy trùng nhau, lần ghi sau bị từ chối
 * thay vì ghi đè mất dữ liệu của lần trước.
 */
public class StateStore {

    private static final Logger log = LoggerFactory.getLogger(StateStore.class);

    /** Trạng thái đã đọc cùng ETag của nó (null nếu chưa có file → lần ghi đầu tiên là tạo mới). */
    public record Loaded(DayState state, String etag) {
    }

    private final S3Client s3;
    private final String bucket;

    public StateStore(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    static String keyOf(LocalDate date) {
        return "_state/" + date + ".txt";
    }

    public Loaded load(LocalDate date) {
        try {
            ResponseBytes<GetObjectResponse> object = s3.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(bucket).key(keyOf(date)).build());
            DayState state = DayState.parse(object.asUtf8String());
            if (!date.equals(state.date())) {
                throw new IllegalStateException("File trạng thái " + keyOf(date) + " thuộc ngày " + state.date());
            }
            return new Loaded(state, object.response().eTag());
        } catch (NoSuchKeyException e) {
            log.info("Chưa có trạng thái cho ngày {} — bắt đầu ngày mới.", date);
            return new Loaded(new DayState(date), null);
        }
    }

    /**
     * Ghi trạng thái MỚI. Chỉ gọi sau khi toàn bộ HTML đã upload và xác nhận xong.
     *
     * @throws StateConflictException nếu trong lúc đó trạng thái đã bị lần chạy khác thay đổi
     */
    public void save(DayState state, String expectedEtag) {
        PutObjectRequest.Builder request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(keyOf(state.date()))
                .contentType("text/plain; charset=utf-8")
                .cacheControl("no-store");
        if (expectedEtag == null) {
            request.ifNoneMatch("*");
        } else {
            request.ifMatch(expectedEtag);
        }
        try {
            s3.putObject(request.build(), RequestBody.fromBytes(state.serialize().getBytes(StandardCharsets.UTF_8)));
        } catch (S3Exception e) {
            if (e.statusCode() == 412 || e.statusCode() == 409) {
                throw new StateConflictException("Trạng thái ngày " + state.date() + " đã bị thay đổi bởi lần chạy khác", e);
            }
            throw e;
        }
    }
}
