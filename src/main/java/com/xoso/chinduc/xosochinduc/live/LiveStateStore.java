package com.xoso.chinduc.xosochinduc.live;

import com.xoso.chinduc.xosochinduc.publish.StateConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.List;
import java.util.Locale;

/**
 * Lưu trạng thái nội bộ theo miền ({@code _state/live-{region}-{date}.json}) với conditional write (ETag)
 * và xuất file JSON live công khai ({@code live/mn.json}, {@code live/mt.json}, {@code live/mb.json})
 * kèm header {@code Cache-Control} ngắn tối ưu cho CloudFront Edge Cache.
 */
public class LiveStateStore {

    private static final Logger log = LoggerFactory.getLogger(LiveStateStore.class);

    public static final String LIVE_JSON_CACHE_CONTROL = "public, max-age=2, s-maxage=3, stale-while-revalidate=5";
    public static final String LIVE_JSON_CONTENT_TYPE = "application/json; charset=utf-8";

    public record Loaded(LiveRegionState state, String etag, boolean existed) {
    }

    private final S3Client s3;
    private final String bucket;

    public LiveStateStore(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    public static String stateKey(String region, LocalDate date) {
        return "_state/live-" + region.toLowerCase(Locale.ROOT) + "-" + date + ".json";
    }

    public static String publicJsonKey(String region) {
        return "live/" + region.toLowerCase(Locale.ROOT) + ".json";
    }

    public Loaded load(String region, LocalDate date, List<String> scheduledStations) {
        String key = stateKey(region, date);
        try {
            ResponseBytes<GetObjectResponse> object = s3.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(bucket).key(key).build());
            LiveRegionState state = LiveRegionState.fromInternalJson(object.asUtf8String());
            if (!date.equals(state.date()) || !region.equalsIgnoreCase(state.region())) {
                throw new IllegalStateException("File live state " + key + " không khớp ngày/miền.");
            }
            return new Loaded(state, object.response().eTag(), true);
        } catch (NoSuchKeyException e) {
            log.info("Chưa có live state {} ngày {} — khởi tạo trạng thái WAITING.", region, date);
            return new Loaded(new LiveRegionState(date, region, scheduledStations), null, false);
        }
    }

    /**
     * Ghi trạng thái nội bộ với ghi có điều kiện (If-Match / If-None-Match) để tránh ghi đè khi 2 invocation chồng nhau.
     *
     * @return ETag mới sau khi ghi thành công
     */
    public String saveState(LiveRegionState state, String expectedEtag) {
        String key = stateKey(state.region(), state.date());
        PutObjectRequest.Builder req = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(LIVE_JSON_CONTENT_TYPE)
                .cacheControl("no-store");
        if (expectedEtag == null) {
            req.ifNoneMatch("*");
        } else {
            req.ifMatch(expectedEtag);
        }
        try {
            PutObjectResponse resp = s3.putObject(
                    req.build(),
                    RequestBody.fromBytes(state.toInternalJson().getBytes(StandardCharsets.UTF_8)));
            return resp.eTag();
        } catch (S3Exception e) {
            if (e.statusCode() == 412 || e.statusCode() == 409) {
                throw new StateConflictException("Live state " + key + " đã bị invocation khác cập nhật.", e);
            }
            throw e;
        }
    }

    /**
     * Upload file {@code live/{mn|mt|mb}.json} công khai lên S3.
     * Caller chỉ gọi hàm này khi payload thực sự thay đổi so với lần ghi trước.
     */
    public void publishPublicJson(LiveRegionState state) {
        String key = publicJsonKey(state.region());
        byte[] bytes = state.toPublicJson().getBytes(StandardCharsets.UTF_8);
        s3.putObject(PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(LIVE_JSON_CONTENT_TYPE)
                .cacheControl(LIVE_JSON_CACHE_CONTROL)
                .build(), RequestBody.fromBytes(bytes));
        log.info("Published s3://{}/{} (rev={}, phase={}, {}/{} slots, {} bytes)",
                bucket, key, state.revision(), state.phase(), state.filledSlots(), state.totalSlots(), bytes.length);
    }
}
