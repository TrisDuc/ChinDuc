package com.xoso.chinduc.xosochinduc.data.minhngoc;

import com.xoso.chinduc.xosochinduc.data.LotteryResultProvider;
import com.xoso.chinduc.xosochinduc.model.Prize;
import com.xoso.chinduc.xosochinduc.model.PrizeRow;
import com.xoso.chinduc.xosochinduc.schedule.WeekdayStationSchedule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementation {@link LotteryResultProvider} lấy dữ liệu từ Minh Ngọc.
 *
 * <p>Luồng:
 * <ol>
 *   <li>{@link MinhNgocSource} (thật: {@link MinhNgocClient}) GET script JS</li>
 *   <li>{@link MinhNgocLotteryParser#parse} → ngày quay + các giải (một lần quét)</li>
 *   <li>Validation tối thiểu (ngày khớp)</li>
 * </ol>
 *
 * <p>Cache theo khóa {@code region/slug/ngày} trong suốt vòng đời của provider (một lần chạy): trang tổng hợp,
 * trang chi tiết đài và {@link #getStatus} dùng chung một kết quả. Kết quả lỗi / rỗng cũng được nhớ, nên một
 * endpoint không bao giờ bị gọi hai lần trong cùng một lần chạy.
 *
 * <p>Mỗi miền / đài lỗi được ghi log (ngày, đài, endpoint, HTTP status) và trả rỗng — không làm hỏng toàn bộ lần
 * chạy. StaticSiteGenerator hiển thị trạng thái chờ (GIF) khi dữ liệu rỗng. Không bao giờ lấy dữ liệu của ngày khác.
 * Lớp này không thread-safe (generator chạy tuần tự).
 */
public class MinhNgocResultProvider implements LotteryResultProvider {

    private static final Logger log = LoggerFactory.getLogger(MinhNgocResultProvider.class);
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter UPDATED = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    /** Số lượng số tối thiểu để coi miền Bắc đã hoàn tất (ĐB + G7). */
    private static final int MB_MIN_PRIZES_WITH_NUMBERS = 6;

    private static final String MB_REGION = "MB";
    private static final String MB_SLUG = "mien-bac";

    private final MinhNgocSource source;

    /**
     * true: response PHẢI có ô ngày và ngày đó PHẢI trùng ngày yêu cầu (dùng khi publish — không bao giờ tin response không
     * xác định được ngày). false (mặc định, hành vi cũ): response không có ô ngày vẫn được chấp nhận.
     */
    private final boolean requireDrawDate;

    /** key "region/slug/ngày" → các giải đã parse (map rỗng = chưa có kết quả / lỗi / sai ngày). */
    private final Map<String, Map<String, List<String>>> cache = new HashMap<>();
    private int httpRequests;
    private int cacheHits;
    /** Số request lỗi thật sự (mạng/timeout/5xx/429/lỗi parse; 404 không tính) — để phân biệt "API hỏng" với "chưa có kết quả". */
    private int errorCount;

    public MinhNgocResultProvider() {
        this(new MinhNgocClient());
    }

    public MinhNgocResultProvider(MinhNgocSource source) {
        this(source, false);
    }

    public MinhNgocResultProvider(MinhNgocSource source, boolean requireDrawDate) {
        this.source = source;
        this.requireDrawDate = requireDrawDate;
    }

    /** Các giải (mã DB, G1…) đã parse của miền Bắc ngày {@code date}; rỗng nếu lỗi / sai ngày / chưa có. Dùng cache. */
    public Map<String, List<String>> mienBacPrizes(LocalDate date) {
        return cachedOrFetch(MB_REGION, MB_SLUG, "Miền Bắc", date,
                () -> source.fetchMienBac(date), MinhNgocClient.mienBacPath(date));
    }

    /**
     * Các giải đã parse của MỘT đài ({@code regionCode} MT/MN) ngày {@code date}; rỗng nếu lỗi / sai ngày / chưa có / đài không
     * mở thưởng ngày đó (khi đó không gọi API). Dùng cache.
     */
    public Map<String, List<String>> stationPrizes(String regionCode, String stationName, LocalDate date) {
        String slug = MinhNgocStationSlugs.slugOf(stationName);
        if (slug == null) {
            log.warn("{} {}: không có slug Minh Ngọc cho đài \"{}\" — bỏ qua.", regionCode, date, stationName);
            return Map.of();
        }
        if (!isScheduled(regionCode, stationName, date)) {
            log.warn("{} {}: đài \"{}\" không có lịch mở thưởng ngày này — không gọi API.", regionCode, date, stationName);
            return Map.of();
        }
        return cachedOrFetch(regionCode, slug, stationName, date,
                () -> source.fetchStation(slug, date), MinhNgocClient.stationPath(slug, date));
    }

    /** Số request thực sự gửi tới Minh Ngọc (kể cả request lỗi) kể từ khi tạo provider. */
    public int getRequestCount() {
        return httpRequests;
    }

    /** Số request lỗi kể từ khi tạo provider (xem {@link #errorCount}). 0 nghĩa là mọi request đều trả lời được. */
    public int getErrorCount() {
        return errorCount;
    }

    /** Số lần một lời gọi được trả lời từ cache (không tốn request). */
    public int getCacheHitCount() {
        return cacheHits;
    }

    @Override
    public List<Prize> getMienBac(LocalDate date) {
        Map<String, List<String>> prizes = cachedOrFetch(MB_REGION, MB_SLUG, "Miền Bắc", date,
                () -> source.fetchMienBac(date), MinhNgocClient.mienBacPath(date));
        if (prizes.isEmpty()) {
            return List.of();
        }
        return MinhNgocLotteryParser.toMienBacPrizes(prizes);
    }

    @Override
    public List<PrizeRow> getMienTrung(LocalDate date, List<String> stations) {
        return fetchMulti(date, stations, "MT");
    }

    @Override
    public List<PrizeRow> getMienNam(LocalDate date, List<String> stations) {
        return fetchMulti(date, stations, "MN");
    }

    @Override
    public String getStatus(LocalDate date, String regionCode) {
        if (MB_REGION.equals(regionCode)) {
            // Dùng lại kết quả đã có trong cache — không gọi lại API chỉ để xác định trạng thái.
            Map<String, List<String>> prizes = cachedOrFetch(MB_REGION, MB_SLUG, "Miền Bắc", date,
                    () -> source.fetchMienBac(date), MinhNgocClient.mienBacPath(date));
            long filled = prizes.values().stream().filter(n -> n != null && !n.isEmpty()).count();
            return filled >= MB_MIN_PRIZES_WITH_NUMBERS ? "COMPLETED" : "PENDING";
        }
        // Trung / Nam: giữ nguyên hành vi cũ (luôn PENDING) — interface không nhận danh sách đài.
        return "PENDING";
    }

    @Override
    public String getUpdatedAtDisplay(LocalDate date, String regionCode) {
        // Minh Ngọc không trả timestamp cập nhật rõ ràng trong script mini.
        // Dùng thời điểm lấy dữ liệu hiện tại (giờ VN) khi đã có kết quả.
        return LocalDateTime.now(VN).format(UPDATED);
    }

    @Override
    public boolean isDemo() {
        return false;
    }

    /**
     * Miền {@code regionCode} (MB / MT / MN) đã quay xong ngày {@code date} chưa — mọi đài mở thưởng hôm đó đều đủ giải.
     * Dùng cache nên các lời gọi {@link #getMienBac}/{@link #getMienTrung}/{@link #getMienNam} sau đó không tốn thêm request.
     */
    public boolean isRegionComplete(String regionCode, LocalDate date) {
        if (MB_REGION.equals(regionCode)) {
            return PrizeCompleteness.isMienBacComplete(cachedOrFetch(MB_REGION, MB_SLUG, "Miền Bắc", date,
                    () -> source.fetchMienBac(date), MinhNgocClient.mienBacPath(date)));
        }
        List<String> scheduled = scheduledStations(regionCode, date);
        if (scheduled.isEmpty()) {
            return false;
        }
        for (String stationName : scheduled) {
            String slug = MinhNgocStationSlugs.slugOf(stationName);
            if (slug == null) {
                log.warn("{} {}: không có slug Minh Ngọc cho đài \"{}\" — coi như chưa đủ.", regionCode, date, stationName);
                return false;
            }
            Map<String, List<String>> prizes = cachedOrFetch(regionCode, slug, stationName, date,
                    () -> source.fetchStation(slug, date), MinhNgocClient.stationPath(slug, date));
            if (!PrizeCompleteness.isStationComplete(prizes)) {
                log.info("{} {}: đài \"{}\" chưa đủ kết quả.", regionCode, date, stationName);
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ multi-station

    private List<PrizeRow> fetchMulti(LocalDate date, List<String> stations, String regionLabel) {
        if (stations == null || stations.isEmpty()) {
            return List.of();
        }
        List<Map<String, List<String>>> stationMaps = new ArrayList<>(stations.size());
        int ok = 0;

        for (String stationName : stations) {
            String slug = MinhNgocStationSlugs.slugOf(stationName);
            if (slug == null) {
                log.warn("{} {}: không có slug Minh Ngọc cho đài \"{}\" — bỏ qua đài này.",
                        regionLabel, date, stationName);
                stationMaps.add(Map.of());
                continue;
            }
            if (!isScheduled(regionLabel, stationName, date)) {
                // Chặn từ gốc: không gọi API cho đài không mở thưởng vào ngày này.
                log.warn("{} {}: đài \"{}\" không có lịch mở thưởng ngày này — không gọi API.",
                        regionLabel, date, stationName);
                stationMaps.add(Map.of());
                continue;
            }
            Map<String, List<String>> prizes = cachedOrFetch(regionLabel, slug, stationName, date,
                    () -> source.fetchStation(slug, date), MinhNgocClient.stationPath(slug, date));
            if (!prizes.isEmpty()) {
                ok++;
            }
            stationMaps.add(prizes);
        }

        if (ok == 0) {
            log.info("{} {}: không có đài nào trả kết quả hợp lệ.", regionLabel, date);
            return List.of();
        }
        return MinhNgocLotteryParser.toPrizeRows(stationMaps);
    }

    /** date == null nghĩa là "ngày mới nhất" (endpoint không có ngày) — không kiểm tra lịch. */
    private static boolean isScheduled(String regionLabel, String stationName, LocalDate date) {
        if (date == null) {
            return true;
        }
        return scheduledStations(regionLabel, date).contains(stationName);
    }

    private static List<String> scheduledStations(String regionLabel, LocalDate date) {
        List<String> scheduled = "MT".equals(regionLabel)
                ? WeekdayStationSchedule.mienTrungStations(date.getDayOfWeek())
                : WeekdayStationSchedule.mienNamStations(date.getDayOfWeek());
        return scheduled == null ? List.of() : scheduled;
    }

    // ------------------------------------------------------------------ cache + fetch

    @FunctionalInterface
    private interface RawCall {
        String get();
    }

    /**
     * Trả các giải của (region, slug, date): từ cache nếu đã có, nếu không thì gọi API đúng MỘT lần, parse, kiểm tra
     * ngày rồi nhớ kết quả (kể cả khi lỗi/rỗng). Không bao giờ ném exception ra ngoài cho lỗi dữ liệu/HTTP.
     */
    private Map<String, List<String>> cachedOrFetch(String region, String slug, String label, LocalDate date,
                                                    RawCall call, String endpoint) {
        String key = region + "/" + slug + "/" + (date == null ? "latest" : date);
        Map<String, List<String>> hit = cache.get(key);
        if (hit != null) {
            cacheHits++;
            return hit;
        }
        Map<String, List<String>> result = fetchAndValidate(region, label, date, call, endpoint);
        cache.put(key, result);
        return result;
    }

    private Map<String, List<String>> fetchAndValidate(String region, String label, LocalDate date,
                                                       RawCall call, String endpoint) {
        httpRequests++;
        try {
            String raw = call.get();
            MinhNgocLotteryParser.Parsed parsed = MinhNgocLotteryParser.parse(raw);
            if (requireDrawDate && date != null && parsed.drawDate() == null && !parsed.prizes().isEmpty()) {
                log.warn("{} {} [{}]: response không có ô ngày nên không xác minh được ngày — bỏ qua (endpoint {}).",
                        region, label, date, endpoint);
                return Map.of();
            }
            if (parsed.drawDate() != null && date != null && !parsed.drawDate().equals(date)) {
                log.warn("{} {} [{}]: response ngày {} khác ngày yêu cầu {} — bỏ qua (endpoint {}).",
                        region, label, date, parsed.drawDate(), date, endpoint);
                return Map.of();
            }
            if (parsed.prizes().isEmpty()) {
                log.info("{} {} [{}]: chưa có bảng kết quả trong response (endpoint {}).",
                        region, label, date, endpoint);
            }
            return parsed.prizes();
        } catch (MinhNgocClientException e) {
            if (e.getStatusCode() != 404) {
                errorCount++;
            }
            log.error("{} {} [{}]: HTTP status={} endpoint={} — {}",
                    region, label, date, e.getStatusCode(), endpoint, e.getMessage());
            return Map.of();
        } catch (RuntimeException e) {
            errorCount++;
            log.error("{} {} [{}]: lỗi parse endpoint={} — {}", region, label, date, endpoint, e.getMessage(), e);
            return Map.of();
        }
    }
}
