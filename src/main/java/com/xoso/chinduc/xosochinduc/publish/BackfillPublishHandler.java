package com.xoso.chinduc.xosochinduc.publish;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Lambda backfill lịch sử. Mặc định mỗi lần chạy (EventBridge, ví dụ mỗi 10 phút trong khung 00:00–06:00 giờ Việt Nam) xử lý
 * {@code BACKFILL_DAYS_PER_RUN} ngày (mặc định 1) theo con trỏ {@code _state/backfill-cursor.txt}, lùi dần từ hôm qua tới
 * {@code BACKFILL_MIN_DATE} (mặc định 2008-01-01). Logic dữ liệu theo từng đài nằm trong {@link BackfillService}/{@link PublishService}.
 *
 * <pre>
 *   {}                                                   // theo con trỏ, chỉ trong khung WINDOW_BACKFILL (mặc định 00:00-06:00)
 *   {"force": true}                                      // theo con trỏ, bỏ qua khung giờ
 *   {"date": "2026-11-09", "days": 3}                   // thủ công: 09/11, 08/11, 07/11; không đụng tới con trỏ
 * </pre>
 * Handler: {@code com.xoso.chinduc.xosochinduc.publish.BackfillPublishHandler::handleRequest}.
 * Nên đặt reserved concurrency = 1 cho hàm này.
 */
public class BackfillPublishHandler implements RequestHandler<Map<String, Object>, String> {

    private static final Logger log = LoggerFactory.getLogger(BackfillPublishHandler.class);
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDate DEFAULT_MIN_DATE = LocalDate.of(2008, 1, 1);

    private final BackfillService service;
    private final PublishConfig.TimeWindow window;

    public BackfillPublishHandler() {
        PublishConfig config = PublishConfig.fromEnv();
        S3Client s3 = LotteryPublishHandler.newS3Client();
        PublishService publish = LotteryPublishHandler.buildService(config, s3);
        LocalDate minDate = parseDate(System.getenv("BACKFILL_MIN_DATE"), DEFAULT_MIN_DATE);
        int daysPerRun = parseInt(System.getenv("BACKFILL_DAYS_PER_RUN"), 1);
        this.service = new BackfillService(publish, new BackfillCursor(s3, config.bucket()), minDate, daysPerRun);
        String win = System.getenv("WINDOW_BACKFILL");
        this.window = PublishConfig.TimeWindow.parse(win == null || win.isBlank() ? "00:00-06:00" : win);
    }

    BackfillPublishHandler(BackfillService service, PublishConfig.TimeWindow window) {
        this.service = service;
        this.window = window;
    }

    @Override
    public String handleRequest(Map<String, Object> event, Context context) {
        boolean force = event != null && Boolean.parseBoolean(String.valueOf(event.get("force")));
        Object rawDate = event == null ? null : event.get("date");
        if (!force && rawDate == null && !window.contains(ZonedDateTime.now(VN).toLocalTime())) {
            return "SKIPPED_OUTSIDE_WINDOW";
        }
        LongSupplier remaining = context == null ? () -> Long.MAX_VALUE : context::getRemainingTimeInMillis;
        try {
            String result;
            if (rawDate != null) {
                int days = parseInt(String.valueOf(event.get("days")), 1);
                result = service.runExplicit(LocalDate.parse(rawDate.toString().trim()), days, remaining);
            } else {
                result = service.runFromCursor(remaining);
            }
            log.info("Backfill: {}", result);
            return result;
        } catch (RuntimeException e) {
            log.error("Backfill thất bại: {}", e.toString(), e);
            throw e;
        }
    }

    private static LocalDate parseDate(String text, LocalDate fallback) {
        return text == null || text.isBlank() ? fallback : LocalDate.parse(text.trim());
    }

    private static int parseInt(String text, int fallback) {
        if (text == null || text.isBlank() || "null".equals(text)) {
            return fallback;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
