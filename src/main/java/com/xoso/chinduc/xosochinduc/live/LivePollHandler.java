package com.xoso.chinduc.xosochinduc.live;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocClient;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider;
import com.xoso.chinduc.xosochinduc.publish.CloudFrontInvalidator;
import com.xoso.chinduc.xosochinduc.publish.PublishConfig;
import com.xoso.chinduc.xosochinduc.publish.PublishService;
import com.xoso.chinduc.xosochinduc.publish.PublishTask;
import com.xoso.chinduc.xosochinduc.publish.SiteS3Publisher;
import com.xoso.chinduc.xosochinduc.publish.SitemapUpdater;
import com.xoso.chinduc.xosochinduc.publish.StateStore;
import com.xoso.chinduc.xosochinduc.render.SiteUrls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudfront.CloudFrontClient;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Điểm vào AWS Lambda {@code LivePollFunction}.
 *
 * <p>EventBridge Scheduler kích hoạt mỗi 1 phút trong khung giờ mở thưởng:
 * <pre>
 *   {"type": "SOUTH"} | {"type": "CENTRAL"} | {"type": "NORTH"}
 *   {"type": "SOUTH", "date": "2026-12-26", "force": true}
 * </pre>
 */
public class LivePollHandler implements RequestHandler<Map<String, Object>, String> {

    private static final Logger log = LoggerFactory.getLogger(LivePollHandler.class);

    private final LivePollService service;

    public LivePollHandler() {
        this(buildService(LivePollConfig.fromEnv()));
    }

    LivePollHandler(LivePollService service) {
        this.service = service;
    }

    @Override
    public String handleRequest(Map<String, Object> event, Context context) {
        PublishTask task = PublishTask.parse(event == null ? null : event.get("type"));
        Object rawDate = event == null ? null : event.get("date");
        LocalDate date = rawDate == null ? PublishService.todayInVietnam() : LocalDate.parse(rawDate.toString());
        boolean force = event != null && Boolean.parseBoolean(String.valueOf(event.get("force")));
        try {
            String result = service.run(task, date, force);
            log.info("LivePoll {} {}: {}", task, date, result);
            return result;
        } catch (RuntimeException e) {
            log.error("LivePoll thất bại {} {}: {}", task, date, e.toString(), e);
            throw e;
        }
    }

    private static LivePollService buildService(LivePollConfig config) {
        S3Client s3 = S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();

        long minIntervalMs = Math.max(MinhNgocLiveSource.DEFAULT_MIN_INTERVAL_MS,
                config.pollIntervalSeconds() * 1000L);
        int apiAttempts = parseIntEnv("MINHNGOC_MAX_ATTEMPTS", 2);
        List<LiveResultSource> sources = List.of(
                new MinhNgocLiveSource(
                        new MinhNgocLiveFeed(),
                        new MinhNgocClient(MinhNgocClient.DEFAULT_BASE_URL, 15_000, apiAttempts),
                        minIntervalMs,
                        Clock.systemUTC()),
                new SecondaryHttpLiveSource(config.secondarySourceUrl(), config.secondarySourceApiKey()),
                new S3OverrideLiveSource(s3, config.bucket())
        );

        Map<PublishTask, PublishConfig.TimeWindow> publishWindows = new EnumMap<>(PublishTask.class);
        config.windows().forEach((k, w) -> publishWindows.put(k, new PublishConfig.TimeWindow(w.start(), w.end())));
        String cfDistributionId = System.getenv("CF_DISTRIBUTION_ID");
        String normalizedCfId = cfDistributionId == null || cfDistributionId.isBlank() ? null : cfDistributionId.trim();
        PublishConfig publishConfig = new PublishConfig(
                config.bucket(),
                config.outputDir(),
                publishWindows,
                config.shortCacheControl(),
                config.longCacheControl(),
                config.siteBaseUrl(),
                10,                                                   // WINDOW_GRACE_MINUTES: mặc định như template
                normalizedCfId,
                apiAttempts
        );
        SitemapUpdater sitemap = config.siteBaseUrl() == null ? null
                : new SitemapUpdater(s3, config.bucket(), config.siteBaseUrl(), config.shortCacheControl());
        CloudFrontInvalidator invalidator = normalizedCfId == null ? null
                : new CloudFrontInvalidator(CloudFrontClient.builder()
                        .region(Region.AWS_GLOBAL)
                        .httpClientBuilder(UrlConnectionHttpClient.builder())
                        .build(), normalizedCfId, SiteUrls.cleanUrlsEnabled());
        PublishService publishService = new PublishService(
                publishConfig,
                new SiteS3Publisher(s3, config.bucket(), config.shortCacheControl(), config.longCacheControl()),
                new StateStore(s3, config.bucket()),
                () -> new MinhNgocResultProvider(new MinhNgocClient(MinhNgocClient.DEFAULT_BASE_URL, 15_000, apiAttempts), true),
                sitemap,
                invalidator
        );

        return new LivePollService(
                config,
                new LiveStateStore(s3, config.bucket()),
                new MultiSourceLiveProvider(sources),
                publishService
        );
    }

    private static int parseIntEnv(String name, int fallback) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}