package com.xoso.chinduc.xosochinduc.publish;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.cloudfront.CloudFrontClient;
import software.amazon.awssdk.services.cloudfront.model.CreateInvalidationRequest;
import software.amazon.awssdk.services.cloudfront.model.InvalidationBatch;
import software.amazon.awssdk.services.cloudfront.model.Paths;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Xoá cache CloudFront cho các trang đã thay đổi SAU KHI từng được phục vụ với Cache-Control dài (trang theo ngày đã hoàn tất)
 * hoặc khi chạy chế độ sửa kết quả. Lỗi ở đây chỉ cảnh báo: dữ liệu đã nằm trên S3, tối đa cache hết hạn theo TTL.
 * Cần quyền IAM {@code cloudfront:CreateInvalidation} cho distribution.
 */
public class CloudFrontInvalidator {

    private static final Logger log = LoggerFactory.getLogger(CloudFrontInvalidator.class);
    /** Giới hạn của CloudFront cho một lần invalidation là 3.000 đường dẫn. */
    private static final int MAX_PATHS_PER_REQUEST = 3_000;

    private final CloudFrontClient cloudFront;
    private final String distributionId;
    private final boolean cleanUrls;

    public CloudFrontInvalidator(CloudFrontClient cloudFront, String distributionId, boolean cleanUrls) {
        this.cloudFront = cloudFront;
        this.distributionId = distributionId;
        this.cleanUrls = cleanUrls;
    }

    /** Đường dẫn cần invalidate cho một S3 key: "/key"; khi bật URL sạch thêm cả dạng thư mục "/dir/". */
    static List<String> pathsOf(String key, boolean cleanUrls) {
        List<String> paths = new ArrayList<>(2);
        paths.add("/" + key);
        if (cleanUrls && key.endsWith("index.html")) {
            paths.add("/" + key.substring(0, key.length() - "index.html".length()));
        }
        return paths;
    }

    public void invalidate(Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        Set<String> paths = new LinkedHashSet<>();
        for (String key : keys) {
            paths.addAll(pathsOf(key, cleanUrls));
        }
        List<String> all = new ArrayList<>(paths);
        try {
            for (int from = 0; from < all.size(); from += MAX_PATHS_PER_REQUEST) {
                List<String> chunk = all.subList(from, Math.min(all.size(), from + MAX_PATHS_PER_REQUEST));
                cloudFront.createInvalidation(CreateInvalidationRequest.builder()
                        .distributionId(distributionId)
                        .invalidationBatch(InvalidationBatch.builder()
                                .callerReference("publish-" + System.currentTimeMillis() + "-" + from)
                                .paths(Paths.builder().quantity(chunk.size()).items(chunk).build())
                                .build())
                        .build());
            }
            log.info("Đã gửi invalidation CloudFront cho {} đường dẫn", all.size());
        } catch (RuntimeException e) {
            log.warn("Không invalidate được CloudFront (bỏ qua, cache sẽ hết hạn theo TTL): {}", e.toString());
        }
    }
}
