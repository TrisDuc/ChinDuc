package com.xoso.chinduc.xosochinduc.live;

import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocClient;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocLotteryParser;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocSource;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocStationSlugs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Nguồn 1: Adapter đọc kết quả live từ {@link MinhNgocSource} ({@link MinhNgocClient}).
 *
 * <p>Bảo vệ rate-limit nội bộ: giữ khoảng cách tối thiểu {@code minIntervalMillis} (mặc định 6.000 ms)
 * giữa hai đợt gọi liên tiếp cho cùng một miền để tuyệt đối không gây quá tải lên nguồn ngoài.
 * Hỗ trợ trích xuất giải đang ra dở (từng slot lẻ) và bắt buộc xác minh ngày khớp {@code date}.
 */
public final class MinhNgocLiveSource implements LiveResultSource {

    private static final Logger log = LoggerFactory.getLogger(MinhNgocLiveSource.class);
    public static final long DEFAULT_MIN_INTERVAL_MS = 6_000L;

    private final MinhNgocLiveFeed liveFeed;
    private final MinhNgocSource source;
    private final long minIntervalMillis;
    private final Clock clock;
    private long lastFetchEpochMs = Long.MIN_VALUE;
    private Map<String, Map<String, List<String>>> lastSnapshot = Map.of();

    public MinhNgocLiveSource(MinhNgocSource source) {
        this(null, source, DEFAULT_MIN_INTERVAL_MS, Clock.systemUTC());
    }

    public MinhNgocLiveSource(MinhNgocSource source, long minIntervalMillis, Clock clock) {
        this(null, source, minIntervalMillis, clock);
    }

    public MinhNgocLiveSource(MinhNgocLiveFeed liveFeed, MinhNgocSource source, long minIntervalMillis, Clock clock) {
        this.liveFeed = liveFeed;
        this.source = Objects.requireNonNull(source, "source");
        this.minIntervalMillis = Math.max(0L, minIntervalMillis);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public String name() {
        return "minh-ngoc";
    }

    @Override
    public synchronized Map<String, Map<String, List<String>>> fetch(String region, LocalDate date, List<String> stations) {
        long nowMs = clock.millis();
        if (lastFetchEpochMs != Long.MIN_VALUE && (nowMs - lastFetchEpochMs) < minIntervalMillis) {
            log.debug("Rate-limit guard ({}): chưa đủ {}ms từ lần gọi trước, trả snapshot gần nhất.",
                    name(), minIntervalMillis);
            return lastSnapshot;
        }
        lastFetchEpochMs = nowMs;

        if (liveFeed != null) {
            try {
                Map<String, Map<String, List<String>>> fromFeed = liveFeed.fetch(region, date, stations);
                if (!fromFeed.isEmpty()) {
                    lastSnapshot = fromFeed;
                    return fromFeed;
                }
            } catch (RuntimeException e) {
                log.warn("Minh Ngọc live feed lỗi cho {} {} (fallback sang /getkqxs/): {}",
                        region, date, e.getMessage());
            }
        }

        boolean mb = LivePrizeSpec.isMienBac(region);
        Map<String, Map<String, List<String>>> result = new LinkedHashMap<>();
        int errors = 0;

        if (mb) {
            try {
                String raw = source.fetchMienBac(date);
                Map<String, List<String>> prizes = parseAndVerify(raw, date, "MB", "Miền Bắc");
                if (!prizes.isEmpty()) {
                    String stationKey = (stations != null && !stations.isEmpty()) ? stations.get(0) : "MB";
                    result.put(stationKey, prizes);
                }
            } catch (RuntimeException e) {
                throw e; // để MultiSourceLiveProvider ghi nhận lỗi và failover sang nguồn 2
            }
        } else {
            for (String station : stations) {
                String slug = MinhNgocStationSlugs.slugOf(station);
                if (slug == null) {
                    log.warn("Không có slug Minh Ngọc cho đài \"{}\" — bỏ qua.", station);
                    continue;
                }
                try {
                    String raw = source.fetchStation(slug, date);
                    Map<String, List<String>> prizes = parseAndVerify(raw, date, region, station);
                    if (!prizes.isEmpty()) {
                        result.put(station, prizes);
                    }
                } catch (RuntimeException e) {
                    errors++;
                    log.warn("Lỗi lấy {} đài {} từ Minh Ngọc: {}", region, station, e.getMessage());
                }
            }
            if (errors > 0 && errors == stations.size()) {
                throw new IllegalStateException("Minh Ngọc lỗi toàn bộ " + errors + " đài của miền " + region);
            }
        }

        lastSnapshot = result;
        return result;
    }

    private Map<String, List<String>> parseAndVerify(String raw, LocalDate expectedDate, String region, String label) {
        MinhNgocLotteryParser.Parsed parsed = MinhNgocLotteryParser.parse(raw);
        if (parsed.prizes().isEmpty()) {
            return Map.of();
        }
        if (parsed.drawDate() == null) {
            log.warn("Minh Ngọc {} {} [{}]: response thiếu ô ngày — bỏ qua để tránh lẫn ngày.", region, label, expectedDate);
            return Map.of();
        }
        if (!expectedDate.equals(parsed.drawDate())) {
            log.warn("Minh Ngọc {} {} [{}]: ngày response {} khác ngày yêu cầu — bỏ qua.",
                    region, label, expectedDate, parsed.drawDate());
            return Map.of();
        }
        boolean mb = LivePrizeSpec.isMienBac(region);
        Map<String, List<String>> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : parsed.prizes().entrySet()) {
            String code = e.getKey();
            if (LivePrizeSpec.specOf(mb, code) == null) {
                continue;
            }
            List<String> slots = LivePrizeSpec.normalizeSlots(mb, code, e.getValue());
            if (LivePrizeSpec.countFilled(mb, code, slots) > 0) {
                normalized.put(code, slots);
            }
        }
        return normalized;
    }

    public static MinhNgocLiveSource defaultInstance() {
        return new MinhNgocLiveSource(new MinhNgocLiveFeed(), new MinhNgocClient(), DEFAULT_MIN_INTERVAL_MS, Clock.systemUTC());
    }
}
