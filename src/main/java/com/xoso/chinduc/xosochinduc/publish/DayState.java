package com.xoso.chinduc.xosochinduc.publish;

import com.xoso.chinduc.xosochinduc.data.minhngoc.PrizeCompleteness;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Trạng thái ĐÃ PUBLISH của một ngày mở thưởng, theo cấu trúc  Miền → Đài → Giải → các dãy số.
 *
 * <p>Đây vừa là "bộ nhớ" để biết giải nào đã publish (không bao giờ mất khi API tạm thời thiếu dữ liệu), vừa là nguồn dữ liệu
 * để render HTML (xem {@link StatefulResultProvider}). Chỉ chứa giải HỢP LỆ (đủ số lượng, đúng định dạng) của ĐÚNG ngày này.
 * Số trúng luôn là String để giữ số 0 đứng đầu.
 *
 * <p>{@code history} là bộ nhớ đệm các bảng "cùng thứ tuần trước" (đã quay xong, không bao giờ đổi) để mỗi lần render không
 * phải gọi lại API cho các tuần trước.
 *
 * <p>Định dạng file text (UTF-8, mỗi dòng một giải, sắp xếp cố định):
 * <pre>
 *   date=2026-11-10
 *   updatedAt=10/11/2026 17:23
 *   L|MN|Cà Mau|G8=05
 *   L|MN|Cà Mau|G6=1111,2222,3333
 *   H|MN|Cà Mau|2026-11-03|G8=05
 * </pre>
 */
public final class DayState {

    private static final Logger log = LoggerFactory.getLogger(DayState.class);

    private final LocalDate date;
    private String updatedAt;
    /** miền → đài → giải → số. Miền Bắc dùng miền "MB" và đài "MB". */
    private final Map<String, Map<String, Map<String, List<String>>>> live = new TreeMap<>();
    /** "miền|đài|yyyy-MM-dd" → giải → số (các ngày trước, chỉ lưu khi đã đủ giải). */
    private final Map<String, Map<String, List<String>>> history = new TreeMap<>();
    /** Các miền đã chốt sổ FINALIZED (khóa cứng bất biến, không cho đính chính thêm). */
    private final Set<String> finalizedRegions = new TreeSet<>();

    public DayState(LocalDate date) {
        this.date = date;
    }

    public LocalDate date() {
        return date;
    }

    /** Thời điểm publish gần nhất, dạng hiển thị dd/MM/yyyy HH:mm (null nếu chưa publish lần nào). */
    public String updatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(String updatedAt) {
        this.updatedAt = updatedAt;
    }

    public DayState copy() {
        DayState c = new DayState(date);
        c.updatedAt = updatedAt;
        live.forEach((region, stations) -> stations.forEach((station, prizes) ->
                prizes.forEach((code, nums) -> c.put(c.live, region, station, code, nums))));
        history.forEach((k, prizes) -> c.history.put(k, deepCopy(prizes)));
        c.finalizedRegions.addAll(finalizedRegions);
        return c;
    }

    /** Miền đã chốt sổ (FINALIZED) — khóa cứng không cho phép đính chính nữa. */
    public boolean isRegionFinalized(String region) {
        return region != null && finalizedRegions.contains(region.toUpperCase());
    }

    /** Đánh dấu miền đã chốt sổ (FINALIZED). */
    public void markRegionFinalized(String region) {
        if (region != null && !region.isBlank()) {
            finalizedRegions.add(region.toUpperCase());
        }
    }

    // ------------------------------------------------------------------ đọc

    /** Các giải đã publish của một đài (rỗng nếu chưa có). Không bao giờ null. */
    public Map<String, List<String>> prizes(String region, String station) {
        Map<String, Map<String, List<String>>> stations = live.get(region);
        Map<String, List<String>> prizes = stations == null ? null : stations.get(station);
        return prizes == null ? Map.of() : Collections.unmodifiableMap(prizes);
    }

    /** Miền đã có ít nhất một giải được publish. */
    public boolean hasAny(String region) {
        Map<String, Map<String, List<String>>> stations = live.get(region);
        return stations != null && stations.values().stream().anyMatch(p -> !p.isEmpty());
    }

    /** Tất cả đài {@code stations} của miền đều đã có đủ mọi giải hợp lệ. */
    public boolean isRegionComplete(String region, List<String> stations) {
        if (stations == null || stations.isEmpty()) {
            return false;
        }
        boolean mienBac = "MB".equals(region);
        for (String station : stations) {
            Map<String, List<String>> prizes = prizes(region, station);
            for (String code : PrizeCompleteness.codes(mienBac)) {
                if (!PrizeCompleteness.isValidPrize(mienBac, code, prizes.get(code))) {
                    return false;
                }
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ gộp dữ liệu API vào trạng thái

    /**
     * Gộp các giải API vừa trả về cho một đài. Trước khi miền chuyển sang {@code FINALIZED},
     * cho phép đính chính nếu nguồn trả về giá trị hợp lệ mới khác giá trị cũ. Khi miền đã
     * {@code FINALIZED}, kết quả bị khóa cứng (immutable).
     *
     * @return danh sách giải mới hoặc vừa đính chính, dạng "MN/Cà Mau/G8"; rỗng nếu không có gì thay đổi
     */
    public List<String> merge(String region, String station, Map<String, List<String>> fromApi) {
        return merge(region, station, fromApi, !isRegionFinalized(region));
    }

    /**
     * Gộp các giải cho một đài với tùy chọn cho phép đính chính ({@code allowCorrection}).
     * Nếu miền đã {@link #isRegionFinalized(String)}, luôn khóa cứng bất kể {@code allowCorrection}.
     */
    public List<String> merge(String region, String station, Map<String, List<String>> fromApi, boolean allowCorrection) {
        boolean mienBac = "MB".equals(region);
        boolean canOverride = allowCorrection && !isRegionFinalized(region);
        List<String> changed = new ArrayList<>();
        Map<String, List<String>> published = prizes(region, station);
        for (String code : PrizeCompleteness.codes(mienBac)) {
            List<String> candidate = fromApi == null ? null : fromApi.get(code);
            boolean valid = PrizeCompleteness.isValidPrize(mienBac, code, candidate);
            List<String> existing = published.get(code);
            if (existing != null) {
                if (valid && !existing.equals(candidate)) {
                    if (canOverride) {
                        log.warn("{}/{}/{} {}: đính chính giải trước FINALIZED ({} → {}).",
                                region, station, code, date, existing, candidate);
                        put(live, region, station, code, candidate);
                        changed.add(region + "/" + station + "/" + code);
                    } else {
                        log.warn("{}/{}/{} {}: miền đã khóa FINALIZED, bỏ qua thay đổi ({} → {}).",
                                region, station, code, date, existing, candidate);
                    }
                }
                continue;
            }
            if (valid) {
                put(live, region, station, code, candidate);
                changed.add(region + "/" + station + "/" + code);
            } else if (candidate != null && !candidate.isEmpty()) {
                log.info("{}/{}/{} {}: bỏ qua giá trị chưa hợp lệ {}", region, station, code, date, abbreviate(candidate));
            }
        }
        return changed;
    }

    /**
     * CHẾ ĐỘ SỬA (do người vận hành chủ động bật, xem {@link PublishService.RunOptions#repair()}): khác {@link #merge}, giá trị
     * hợp lệ mà API trả về SẼ thay giá trị đã publish nếu hai giá trị khác nhau. Giá trị không hợp lệ/thiếu vẫn bị bỏ qua nên
     * không bao giờ xóa hay làm hỏng dữ liệu đã có. Mỗi thay đổi được ghi WARN với giá trị cũ → mới để truy vết.
     *
     * @return danh sách giải được thêm hoặc bị thay, dạng "MN/Cà Mau/G8"
     */
    public List<String> repair(String region, String station, Map<String, List<String>> fromApi) {
        boolean mienBac = "MB".equals(region);
        List<String> changed = new ArrayList<>();
        for (String code : PrizeCompleteness.codes(mienBac)) {
            List<String> candidate = fromApi == null ? null : fromApi.get(code);
            if (!PrizeCompleteness.isValidPrize(mienBac, code, candidate)) {
                continue;
            }
            List<String> existing = prizes(region, station).get(code);
            if (existing != null && existing.equals(candidate)) {
                continue;
            }
            log.warn("REPAIR {}/{}/{} {}: {} → {}", region, station, code, date, existing, candidate);
            put(live, region, station, code, candidate);
            changed.add(region + "/" + station + "/" + code);
        }
        return changed;
    }

    // ------------------------------------------------------------------ bảng các tuần trước

    public Map<String, List<String>> history(String region, String station, LocalDate day) {
        Map<String, List<String>> h = history.get(historyKey(region, station, day));
        return h == null ? Map.of() : Collections.unmodifiableMap(h);
    }

    /** Lưu bảng của một ngày trước nếu đã đủ giải (ngày chưa đủ thì không lưu để lần sau lấy lại). */
    public void putHistoryIfComplete(String region, String station, LocalDate day, Map<String, List<String>> prizes) {
        boolean mienBac = "MB".equals(region);
        for (String code : PrizeCompleteness.codes(mienBac)) {
            if (!PrizeCompleteness.isValidPrize(mienBac, code, prizes.get(code))) {
                return;
            }
        }
        history.put(historyKey(region, station, day), deepCopy(prizes));
    }

    // ------------------------------------------------------------------ chuyển đổi text

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        sb.append("date=").append(date).append('\n');
        if (updatedAt != null) {
            sb.append("updatedAt=").append(updatedAt).append('\n');
        }
        live.forEach((region, stations) -> stations.forEach((station, prizes) -> prizes.forEach((code, nums) ->
                sb.append("L|").append(region).append('|').append(station).append('|').append(code).append('=')
                        .append(String.join(",", nums)).append('\n'))));
        history.forEach((key, prizes) -> prizes.forEach((code, nums) ->
                sb.append("H|").append(key).append('|').append(code).append('=')
                        .append(String.join(",", nums)).append('\n')));
        for (String region : finalizedRegions) {
            sb.append("F|").append(region).append("=true\n");
        }
        return sb.toString();
    }

    public static DayState parse(String text) {
        LocalDate date = null;
        String updatedAt = null;
        List<String> lines = text.lines().toList();
        for (String line : lines) {
            if (line.startsWith("date=")) {
                date = LocalDate.parse(line.substring(5).trim());
            } else if (line.startsWith("updatedAt=")) {
                updatedAt = line.substring(10).trim();
            }
        }
        if (date == null) {
            throw new IllegalArgumentException("File trạng thái thiếu dòng date=");
        }
        DayState state = new DayState(date);
        state.updatedAt = updatedAt;
        for (String line : lines) {
            if (line.startsWith("L|")) {
                String[] p = line.substring(2).split("\\|", 3);      // miền | đài | giải=số,số
                String[] kv = p[2].split("=", 2);
                state.put(state.live, p[0], p[1], kv[0], split(kv[1]));
            } else if (line.startsWith("H|")) {
                String[] p = line.substring(2).split("\\|", 4);      // miền | đài | ngày | giải=số,số
                String[] kv = p[3].split("=", 2);
                state.history.computeIfAbsent(p[0] + "|" + p[1] + "|" + p[2], k -> new TreeMap<>())
                        .put(kv[0], split(kv[1]));
            } else if (line.startsWith("F|")) {
                String[] kv = line.substring(2).split("=", 2);
                if (kv.length == 2 && "true".equalsIgnoreCase(kv[1].trim())) {
                    state.markRegionFinalized(kv[0].trim());
                }
            }
        }
        return state;
    }

    /** Hai trạng thái có cùng dữ liệu đã publish (không tính bộ nhớ đệm tuần trước và thời điểm cập nhật). */
    public boolean sameLiveData(DayState other) {
        return live.equals(other.live);
    }

    // ------------------------------------------------------------------ nội bộ

    private void put(Map<String, Map<String, Map<String, List<String>>>> target,
                     String region, String station, String code, List<String> nums) {
        target.computeIfAbsent(region, k -> new TreeMap<>())
                .computeIfAbsent(station, k -> new TreeMap<>())
                .put(code, List.copyOf(nums));
    }

    private static List<String> split(String csv) {
        return csv.isEmpty() ? List.of() : List.of(csv.split(",", -1));
    }

    private static Map<String, List<String>> deepCopy(Map<String, List<String>> src) {
        Map<String, List<String>> out = new TreeMap<>();
        src.forEach((k, v) -> out.put(k, List.copyOf(v)));
        return out;
    }

    private static String historyKey(String region, String station, LocalDate day) {
        return region + "|" + station + "|" + day;
    }

    private static String abbreviate(List<String> nums) {
        String s = nums.toString();
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }
}
