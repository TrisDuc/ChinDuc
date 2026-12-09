package com.xoso.chinduc.xosochinduc.publish;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocClient;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider;
import com.xoso.chinduc.xosochinduc.render.StaticSiteMinhNgocGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Lambda backfill lịch sử: mỗi lần chạy (mặc định mỗi 10 phút trong khung 00:00–06:00 giờ Việt Nam)
 * lấy 1 ngày theo con trỏ {@code _state/backfill-cursor.txt}, render archive-only và upload lên S3,
 * rồi lùi con trỏ về ngày hôm trước cho tới mốc cũ nhất {@code 2008-01-01}.
 */
//public class BackfillPublishHandler implements RequestHandler<Map<String, Object>, String> {
//
//    private static final Logger log = LoggerFactory.getLogger(BackfillPublishHandler.class);
//    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
//    private static final String CURSOR_KEY = "_state/backfill-cursor.txt";
//    private static final LocalDate DEFAULT_MIN_DATE = LocalDate.of(2008, 1, 1);
//
//    private final S3Client s3;
//    private final PublishConfig config;
//    private final SiteS3Publisher publisher;
//    private final SitemapUpdater sitemap;
//    private final PublishConfig.TimeWindow window;
//    private final LocalDate minDate;
//
//    public BackfillPublishHandler() {
//        this.config = PublishConfig.fromEnv();
//        this.s3 = S3Client.builder()
//                .httpClientBuilder(UrlConnectionHttpClient.builder())
//                .build();
//        this.publisher = new SiteS3Publisher(s3, config.bucket(), config.shortCacheControl(), config.longCacheControl());
//        this.sitemap = config.siteBaseUrl() == null ? null
//                : new SitemapUpdater(s3, config.bucket(), config.siteBaseUrl(), config.shortCacheControl());
//        String win = System.getenv("WINDOW_BACKFILL");
//        this.window = PublishConfig.TimeWindow.parse(win == null || win.isBlank() ? "00:00-06:00" : win);
//        String min = System.getenv("BACKFILL_MIN_DATE");
//        this.minDate = (min == null || min.isBlank()) ? DEFAULT_MIN_DATE : LocalDate.parse(min.trim());
//    }
//
//    @Override
//    public String handleRequest(Map<String, Object> event, Context context) {
//        boolean force = event != null && Boolean.parseBoolean(String.valueOf(event.get("force")));
//        if (!force && !window.contains(ZonedDateTime.now(VN).toLocalTime())) {
//            return "SKIPPED_OUTSIDE_WINDOW";
//        }
//
//        LocalDate targetDate = (event != null && event.get("date") != null)
//                ? LocalDate.parse(event.get("date").toString())
//                : readCursorOrDefault();
//
//        if (targetDate.isBefore(minDate)) {
//            log.info("Backfill đã chạm mốc cũ nhất {} (cursor={})", minDate, targetDate);
//            return "BACKFILL_COMPLETE";
//        }
//
//        Path outDir = config.outputDir().resolve("backfill-" + targetDate);
//        try {
//            MinhNgocResultProvider provider = new MinhNgocResultProvider(new MinhNgocClient(), true);
//            StaticSiteMinhNgocGenerator generator = new StaticSiteMinhNgocGenerator(
//                    provider, outDir, Path.of("static-not-used"), config.siteBaseUrl());
//            generator.generateArchiveOnly(targetDate);
//
//            List<String> uploaded = publisher.uploadAll(outDir, key -> true);
//            if (sitemap != null) {
//                try {
//                    sitemap.update(uploaded, ZonedDateTime.now(VN));
//                } catch (RuntimeException e) {
//                    log.warn("Cập nhật sitemap khi backfill {} thất bại: {}", targetDate, e.toString());
//                }
//            }
//
//            LocalDate nextDate = targetDate.minusDays(1);
//            if (event == null || event.get("date") == null) {
//                writeCursor(nextDate);
//            }
//            log.info("Backfill {} xong ({} file), con trỏ tiếp theo: {}", targetDate, uploaded.size(), nextDate);
//            return "BACKFILLED " + targetDate + " (" + uploaded.size() + " files)";
//        } catch (IOException e) {
//            throw new UncheckedIOException("Lỗi render backfill ngày " + targetDate, e);
//        } finally {
//            deleteQuietly(outDir);
//        }
//    }
//
//    private LocalDate readCursorOrDefault() {
//        try {
//            String raw = s3.getObjectAsBytes(GetObjectRequest.builder()
//                    .bucket(config.bucket())
//                    .key(CURSOR_KEY)
//                    .build()).asUtf8String().trim();
//            return raw.isEmpty() ? LocalDate.now(VN).minusDays(1) : LocalDate.parse(raw);
//        } catch (NoSuchKeyException e) {
//            return LocalDate.now(VN).minusDays(1);
//        }
//    }
//
//    private void writeCursor(LocalDate nextDate) {
//        s3.putObject(PutObjectRequest.builder()
//                .bucket(config.bucket())
//                .key(CURSOR_KEY)
//                .contentType("text/plain; charset=utf-8")
//                .cacheControl("no-store")
//                .build(), RequestBody.fromString(nextDate.toString(), StandardCharsets.UTF_8));
//    }
//
//    private static void deleteQuietly(Path dir) {
//        if (dir == null || !Files.exists(dir)) {
//            return;
//        }
//        try (Stream<Path> walk = Files.walk(dir)) {
//            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
//                try {
//                    Files.deleteIfExists(p);
//                } catch (IOException ignored) {
//                }
//            });
//        } catch (IOException ignored) {
//        }
//    }
//}
