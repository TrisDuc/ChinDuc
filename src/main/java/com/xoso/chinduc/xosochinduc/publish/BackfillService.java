package com.xoso.chinduc.xosochinduc.publish;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Backfill lịch sử, lùi dần từ HÔM QUA về {@code minDate}. Không có logic riêng về dữ liệu: mỗi (ngày, miền) đi qua đúng
 * {@link PublishService#run} như cập nhật hằng ngày, nên giữ nguyên quy tắc theo TỪNG ĐÀI:
 * đọc trạng thái trên S3 → so với danh sách đài dự kiến của ngày đó → miền đủ thì BỎ QUA API → thiếu thì chỉ gọi API cho phần
 * thiếu, kiểm tra, gộp với dữ liệu hợp lệ đã có, lưu, rồi mới upload HTML theo ngày. Chạy lại bao nhiêu lần cũng không trùng
 * lặp hay ghi đè dữ liệu đã đủ. Backfill CHỈ ghi trang theo ngày, không bao giờ ghi đè trang "mới nhất".
 *
 * <p>Ngày nào API lỗi (không phải "chưa có kết quả") được thử lại ở lần chạy sau, tối đa {@link #MAX_DAY_FAILURES} lần rồi mới
 * bỏ qua và ghi metric {@code BackfillIncompleteDay}. Ngày mà lịch hiện tại không khớp thực tế (đài khác thời xưa) sẽ không bao giờ
 * "đủ": được ghi log + metric và con trỏ vẫn đi tiếp, không kẹt.
 */
public class BackfillService {

    private static final Logger log = LoggerFactory.getLogger(BackfillService.class);

    /** Thứ tự xử lý các miền trong một ngày. */
    static final List<PublishTask> ORDER = List.of(PublishTask.NORTH, PublishTask.CENTRAL, PublishTask.SOUTH);
    static final int MAX_DAY_FAILURES = 3;
    /** Không bắt đầu một ngày mới khi Lambda còn ít hơn ngần này thời gian. */
    static final long MIN_REMAINING_MILLIS = 90_000;

    private static final PublishService.RunOptions BACKFILL = new PublishService.RunOptions(false, true, false);

    /** Kết quả của một ngày. */
    record DayResult(String summary, boolean apiError, boolean incomplete) {
    }

    private final PublishService publish;
    private final BackfillCursor cursor;
    private final LocalDate minDate;
    private final int daysPerRun;

    public BackfillService(PublishService publish, BackfillCursor cursor, LocalDate minDate, int daysPerRun) {
        this.publish = publish;
        this.cursor = cursor;
        this.minDate = minDate;
        this.daysPerRun = Math.max(1, daysPerRun);
    }

    /** Chạy theo con trỏ trên S3: xử lý tối đa {@code daysPerRun} ngày rồi lùi con trỏ. */
    public String runFromCursor(LongSupplier remainingMillis) {
        LocalDate yesterday = PublishService.todayInVietnam().minusDays(1);
        BackfillCursor.Loaded loaded = cursor.load();
        LocalDate next = loaded.date() == null || loaded.date().isAfter(yesterday) ? yesterday : loaded.date();
        int failures = loaded.date() == null ? 0 : loaded.failures();
        String etag = loaded.etag();

        List<String> summary = new ArrayList<>();
        for (int i = 0; i < daysPerRun; i++) {
            if (next.isBefore(minDate)) {
                log.info("Backfill đã chạm mốc cũ nhất {} (con trỏ {})", minDate, next);
                summary.add("BACKFILL_COMPLETE");
                break;
            }
            if (remainingMillis.getAsLong() < MIN_REMAINING_MILLIS) {
                summary.add("STOPPED_LOW_TIME");
                break;
            }
            DayResult day = processDay(next);
            summary.add(next + " " + day.summary());
            if (day.apiError() && failures + 1 < MAX_DAY_FAILURES) {
                failures++;
                etag = cursor.save(next, failures, etag);             // giữ nguyên ngày này, lần chạy sau thử lại
                summary.add("RETRY_LATER(" + failures + "/" + MAX_DAY_FAILURES + ")");
                break;
            }
            if (day.apiError() || day.incomplete()) {
                Metrics.count("BackfillIncompleteDay", "BACKFILL", 1);
                log.warn("Backfill {}: KHÔNG đủ dữ liệu ({}) — bỏ qua và đi tiếp.", next, day.summary());
            } else {
                Metrics.count("BackfillDaysDone", "BACKFILL", 1);
            }
            next = next.minusDays(1);
            failures = 0;
            etag = cursor.save(next, 0, etag);
        }
        return String.join("; ", summary) + " | NEXT=" + next;
    }

    /** Chạy thủ công một đoạn: {@code days} ngày bắt đầu từ {@code from} lùi về trước. Không đụng tới con trỏ. */
    public String runExplicit(LocalDate from, int days, LongSupplier remainingMillis) {
        if (!from.isBefore(PublishService.todayInVietnam())) {
            return "REJECTED_NOT_PAST";                                // hôm nay và tương lai thuộc về cập nhật hằng ngày
        }
        List<String> summary = new ArrayList<>();
        LocalDate d = from;
        for (int i = 0; i < Math.max(1, days) && !d.isBefore(minDate); i++) {
            if (remainingMillis.getAsLong() < MIN_REMAINING_MILLIS) {
                summary.add("STOPPED_LOW_TIME");
                break;
            }
            summary.add(d + " " + processDay(d).summary());
            d = d.minusDays(1);
        }
        return String.join("; ", summary) + " | NEXT=" + d;
    }

    private DayResult processDay(LocalDate date) {
        StringBuilder sb = new StringBuilder();
        boolean apiError = false;
        boolean incomplete = false;
        for (PublishTask task : ORDER) {
            String result = publish.run(task, date, BACKFILL);
            sb.append(task.name().charAt(0)).append(':').append(shorten(result)).append(' ');
            if (result.startsWith("API_ERROR")) {
                apiError = true;
            }
            if (!isComplete(result)) {
                incomplete = true;
            }
        }
        return new DayResult(sb.toString().trim(), apiError, incomplete);
    }

    /** Kết quả của PublishService cho biết miền đã đủ (hoặc ngày đó không có lịch quay). */
    static boolean isComplete(String result) {
        return result.equals("REGION_COMPLETE") || result.endsWith(":REGION_COMPLETE") || result.equals("NO_SCHEDULE");
    }

    private static String shorten(String result) {
        return result.startsWith("PUBLISHED:") ? (result.endsWith(":REGION_COMPLETE") ? "PUBLISHED:REGION_COMPLETE" : "PUBLISHED:PARTIAL") : result;
    }
}
