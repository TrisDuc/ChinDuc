package com.xoso.chinduc.xosochinduc.publish;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocClient;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.LocalDate;
import java.util.Map;

/**
 * Điểm vào của AWS Lambda. Sự kiện (EventBridge Scheduler hoặc test thủ công) là JSON:
 * <pre>
 *   {"type": "SOUTH" | "CENTRAL" | "NORTH"}
 *   {"type": "SOUTH", "date": "2026-11-09", "force": true}     // chạy thử thủ công
 * </pre>
 * {@code date} mặc định là hôm nay theo giờ Việt Nam. Handler là
 * {@code com.xoso.chinduc.xosochinduc.publish.LotteryPublishHandler::handleRequest}.
 */
public class LotteryPublishHandler implements RequestHandler<Map<String, Object>, String> {

    private static final Logger log = LoggerFactory.getLogger(LotteryPublishHandler.class);

    private final PublishService service;

    /** Lambda gọi constructor này: dựng client AWS từ biến môi trường (một lần mỗi cold start). */
    public LotteryPublishHandler() {
        this(buildService(PublishConfig.fromEnv()));
    }

    LotteryPublishHandler(PublishService service) {
        this.service = service;
    }

    @Override
    public String handleRequest(Map<String, Object> event, Context context) {
        PublishTask task = PublishTask.parse(event == null ? null : event.get("type"));
        Object rawDate = event.get("date");
        LocalDate date = rawDate == null ? PublishService.todayInVietnam() : LocalDate.parse(rawDate.toString());
        boolean force = Boolean.parseBoolean(String.valueOf(event.get("force")));
        try {
            String result = service.run(task, date, force);
            log.info("Kết quả {} {}: {}", task, date, result);
            return result;
        } catch (RuntimeException e) {
            log.error("Thất bại {} {}: {}", task, date, e.toString(), e);
            throw e;        // để Lambda ghi nhận lỗi; trạng thái đã publish không bị thay đổi
        }
    }

    private static PublishService buildService(PublishConfig config) {
        S3Client s3 = S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();                                           // vùng lấy từ AWS_REGION của Lambda
        SitemapUpdater sitemap = config.siteBaseUrl() == null ? null
                : new SitemapUpdater(s3, config.bucket(), config.siteBaseUrl(), config.shortCacheControl());
        return new PublishService(config,
                new SiteS3Publisher(s3, config.bucket(), config.shortCacheControl(), config.longCacheControl()),
                new StateStore(s3, config.bucket()),
                () -> new MinhNgocResultProvider(new MinhNgocClient(), true),   // true: bắt buộc xác minh ngày trong response
                sitemap);
    }
}
