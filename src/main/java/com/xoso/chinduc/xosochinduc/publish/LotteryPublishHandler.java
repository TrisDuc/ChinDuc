package com.xoso.chinduc.xosochinduc.publish;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocClient;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider;
import com.xoso.chinduc.xosochinduc.render.SiteUrls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudfront.CloudFrontClient;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.LocalDate;
import java.util.Map;

/**
 * Điểm vào của AWS Lambda. Sự kiện (EventBridge Scheduler hoặc test thủ công) là JSON:
 * <pre>
 *   {"type": "SOUTH" | "CENTRAL" | "NORTH"}                                   // chạy theo lịch: hôm nay, trong khung giờ
 *   {"type": "SOUTH", "force": true}                                           // hôm nay, bỏ qua khung giờ và "miền đã hoàn tất"
 *   {"type": "SOUTH", "date": "2026-11-09", "allowPast": true}                // ngày quá khứ: CHỈ ghi trang theo ngày
 *   {"type": "SOUTH", "date": "2026-11-09", "allowPast": true,
 *    "repair": true, "confirm": "2026-11-09"}                                  // sửa kết quả đã publish (có xác nhận ngày)
 * </pre>
 * {@code date} mặc định là hôm nay theo giờ Việt Nam. Ngày ở tương lai luôn bị từ chối; ngày quá khứ không có
 * {@code allowPast} cũng bị từ chối (tránh ghi đè trang chủ bằng dữ liệu cũ). Handler là
 * {@code com.xoso.chinduc.xosochinduc.publish.LotteryPublishHandler::handleRequest}.
 */
public class LotteryPublishHandler implements RequestHandler<Map<String, Object>, String> {

    private static final Logger log = LoggerFactory.getLogger(LotteryPublishHandler.class);

    private final PublishService service;

    /** Lambda gọi constructor này: dựng client AWS từ biến môi trường (một lần mỗi cold start). */
    public LotteryPublishHandler() {
        this(buildService(PublishConfig.fromEnv(), newS3Client()));
    }

    LotteryPublishHandler(PublishService service) {
        this.service = service;
    }

    @Override
    public String handleRequest(Map<String, Object> event, Context context) {
        if (event == null) {
            throw new IllegalArgumentException("Sự kiện rỗng: cần ít nhất {\"type\": \"SOUTH\" | \"CENTRAL\" | \"NORTH\"}");
        }
        PublishTask task = PublishTask.parse(event.get("type"));
        Object rawDate = event.get("date");
        LocalDate date = rawDate == null ? PublishService.todayInVietnam() : LocalDate.parse(rawDate.toString().trim());
        boolean repair = flag(event, "repair");
        if (repair) {
            Object confirm = event.get("confirm");
            if (confirm == null || !date.toString().equals(confirm.toString().trim())) {
                throw new IllegalArgumentException("Chế độ repair cần \"confirm\": \"" + date + "\" (nhắc lại đúng ngày cần sửa)");
            }
        }
        PublishService.RunOptions options = new PublishService.RunOptions(flag(event, "force"), flag(event, "allowPast"), repair);
        try {
            String result = service.run(task, date, options);
            if (result.startsWith("API_ERROR")) {
                log.error("Kết quả {} {}: {} — API Minh Ngọc lỗi, chưa lấy được dữ liệu.", task, date, result);
            } else {
                log.info("Kết quả {} {}: {}", task, date, result);
            }
            return result;
        } catch (RuntimeException e) {
            log.error("Thất bại {} {}: {}", task, date, e.toString(), e);
            throw e;        // để Lambda ghi nhận lỗi; trạng thái đã publish không bị thay đổi
        }
    }

    private static boolean flag(Map<String, Object> event, String name) {
        Object v = event.get(name);
        return v != null && Boolean.parseBoolean(v.toString().trim());
    }

    static S3Client newS3Client() {
        return S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();                                           // vùng lấy từ AWS_REGION của Lambda
    }

    static PublishService buildService(PublishConfig config, S3Client s3) {
        SitemapUpdater sitemap = config.siteBaseUrl() == null ? null
                : new SitemapUpdater(s3, config.bucket(), config.siteBaseUrl(), config.shortCacheControl());
        CloudFrontInvalidator invalidator = config.cloudFrontDistributionId() == null ? null
                : new CloudFrontInvalidator(CloudFrontClient.builder()
                        .region(Region.AWS_GLOBAL)
                        .httpClientBuilder(UrlConnectionHttpClient.builder())
                        .build(), config.cloudFrontDistributionId(), SiteUrls.cleanUrlsEnabled());
        return buildService(config, s3, sitemap, invalidator);
    }

    // Backfill must not construct CloudFront or sitemap clients, even with legacy environment variables.
    static PublishService buildArchiveService(PublishConfig config, S3Client s3) {
        return buildService(config, s3, null, null);
    }

    private static PublishService buildService(PublishConfig config, S3Client s3,
                                               SitemapUpdater sitemap, CloudFrontInvalidator invalidator) {
        int attempts = config.apiMaxAttempts();
        return new PublishService(config,
                new SiteS3Publisher(s3, config.bucket(), config.shortCacheControl(), config.longCacheControl()),
                new StateStore(s3, config.bucket()),
                // true: bắt buộc xác minh ngày trong response
                () -> new MinhNgocResultProvider(new MinhNgocClient(MinhNgocClient.DEFAULT_BASE_URL, 15_000, attempts), true),
                sitemap,
                invalidator);
    }
}
