package com.xoso.chinduc.xosochinduc.live;

import com.xoso.chinduc.xosochinduc.schedule.StationCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Máy trạng thái 4 pha cho 1 miền trong 1 ngày ({@code MN | MT | MB}).
 *
 * <p>Quản lý:
 * <ul>
 *   <li>Số trúng theo từng slot lẻ ({@code null} = chưa quay, {@code String} = đã có số hợp lệ).</li>
 *   <li>Chuyển pha {@code WAITING → LIVE → VERIFYING → FINALIZED}.</li>
 *   <li>Đính chính số trong pha {@code LIVE} / {@code VERIFYING}, ghi nhận {@link LiveCorrection} và log {@code WARN}.</li>
 *   <li>Khóa cứng bất biến sau khi sang {@code FINALIZED}.</li>
 *   <li>Tạo JSON public ({@code live/mn.json}, {@code live/mt.json}, {@code live/mb.json}) gọn nhẹ ~1–3 KB và JSON nội bộ
 *       ({_state/live-{region}-{date}.json}) để bền vững qua các invocation của Lambda.</li>
 * </ul>
 */
public final class LiveRegionState {

    private static final Logger log = LoggerFactory.getLogger(LiveRegionState.class);
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter TIME_HMS = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter ISO_OFFSET = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String[] WEEKDAY_VI = {
            "Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy", "Chủ Nhật"
    };

    public static final int SCHEMA_VERSION = 1;

    private final LocalDate date;
    private final String region;
    private final List<String> stationNames;
    private int revision;
    private LivePhase phase;
    private String updatedAt;
    private String updatedAtDisplay;
    /** Epoch giây thời điểm bắt đầu vào pha VERIFYING (reset nếu có đính chính trong lúc rà soát). */
    private Long verifyingSinceEpochSec;
    /** stationName -> prizeCode -> List<String> (có thể chứa phần tử null). */
    private final Map<String, Map<String, List<String>>> stations = new LinkedHashMap<>();
    private final List<LiveCorrection> corrections = new ArrayList<>();

    public record UpdateOutcome(
            boolean changed,
            boolean phaseChanged,
            int addedSlots,
            int correctedSlots,
            boolean newlyCompletedPrize,
            boolean correctedCompletedPrize) {
        public boolean shouldSyncHtml() {
            return newlyCompletedPrize || correctedCompletedPrize || phaseChanged;
        }
    }

    public LiveRegionState(LocalDate date, String region, List<String> stationNames) {
        this.date = Objects.requireNonNull(date, "date");
        this.region = Objects.requireNonNull(region, "region").toUpperCase();
        this.stationNames = List.copyOf(Objects.requireNonNull(stationNames, "stationNames"));
        this.revision = 0;
        this.phase = LivePhase.WAITING;
        initEmptyStations();
    }

    private void initEmptyStations() {
        boolean mb = LivePrizeSpec.isMienBac(region);
        for (String name : stationNames) {
            Map<String, List<String>> prizeMap = new LinkedHashMap<>();
            for (String code : LivePrizeSpec.displayOrder(mb)) {
                prizeMap.put(code, new ArrayList<>(LivePrizeSpec.emptySlots(mb, code)));
            }
            stations.put(name, prizeMap);
        }
    }

    public LocalDate date() { return date; }
    public String region() { return region; }
    public List<String> stationNames() { return stationNames; }
    public int revision() { return revision; }
    public LivePhase phase() { return phase; }
    public String updatedAt() { return updatedAt; }
    public String updatedAtDisplay() { return updatedAtDisplay; }
    public Long verifyingSinceEpochSec() { return verifyingSinceEpochSec; }
    public List<LiveCorrection> corrections() { return List.copyOf(corrections); }

    public int totalSlots() {
        return stationNames.size() * LivePrizeSpec.totalSlotsPerStation(LivePrizeSpec.isMienBac(region));
    }

    public int filledSlots() {
        boolean mb = LivePrizeSpec.isMienBac(region);
        int count = 0;
        for (String station : stationNames) {
            Map<String, List<String>> prizeMap = stations.get(station);
            if (prizeMap == null) {
                continue;
            }
            for (String code : LivePrizeSpec.displayOrder(mb)) {
                count += LivePrizeSpec.countFilled(mb, code, prizeMap.get(code));
            }
        }
        return count;
    }

    public boolean isAllSlotsFilled() {
        int total = totalSlots();
        return total > 0 && filledSlots() >= total;
    }

    public Map<String, List<String>> stationSlots(String stationName) {
        Map<String, List<String>> map = stations.get(stationName);
        if (map == null) {
            return Map.of();
        }
        Map<String, List<String>> copy = new LinkedHashMap<>();
        map.forEach((k, v) -> copy.put(k, new ArrayList<>(v)));
        return copy;
    }

    /**
     * Trích chỉ các GIẢI ĐÃ ĐỦ 100% số hợp lệ của từng đài (dùng để đồng bộ sang {@code DayState} / HTML tĩnh).
     * Giải còn thiếu số (chứa null) sẽ không nằm trong map trả về.
     */
    public Map<String, Map<String, List<String>>> completedPrizesByStation() {
        boolean mb = LivePrizeSpec.isMienBac(region);
        Map<String, Map<String, List<String>>> out = new LinkedHashMap<>();
        for (String station : stationNames) {
            Map<String, List<String>> prizeMap = stations.get(station);
            Map<String, List<String>> completed = new LinkedHashMap<>();
            if (prizeMap != null) {
                for (String code : LivePrizeSpec.displayOrder(mb)) {
                    List<String> slots = prizeMap.get(code);
                    if (LivePrizeSpec.isPrizeComplete(mb, code, slots)) {
                        completed.put(code, List.copyOf(slots));
                    }
                }
            }
            out.put(station, completed);
        }
        return out;
    }

    /**
     * Áp dụng snapshot mới nhất từ tầng đa nguồn vào máy trạng thái 4 pha.
     *
     * @param incomingByStation   dữ liệu slot từ {@link MultiSourceLiveProvider}: station -> prizeCode -> List (có thể chứa null)
     * @param inDrawWindow        true nếu thời điểm hiện tại đang nằm trong khung giờ quay thưởng
     * @param allSourcesMatched   true nếu có >=2 nguồn độc lập trả về dữ liệu khớp nhau 100% ở tất cả slot
     * @param now                 thời điểm hiện tại (UTC Instant, sẽ đổi sang giờ VN khi hiển thị)
     * @param verifyGraceSeconds  thời gian rà soát tối thiểu ở pha VERIFYING trước khi chốt FINALIZED
     */
    public UpdateOutcome applySnapshot(
            Map<String, Map<String, List<String>>> incomingByStation,
            boolean inDrawWindow,
            boolean allSourcesMatched,
            Instant now,
            long verifyGraceSeconds) {

        if (phase == LivePhase.FINALIZED) {
            warnIfIncomingDiffersWhenFinalized(incomingByStation);
            return new UpdateOutcome(false, false, 0, 0, false, false);
        }

        boolean mb = LivePrizeSpec.isMienBac(region);
        ZonedDateTime vnNow = now.atZone(VN).truncatedTo(ChronoUnit.SECONDS);
        String atHms = vnNow.format(TIME_HMS);

        LivePhase oldPhase = this.phase;
        int addedSlots = 0;
        int correctedSlots = 0;
        boolean newlyCompletedPrize = false;
        boolean correctedCompletedPrize = false;

        if (incomingByStation != null) {
            for (String station : stationNames) {
                Map<String, List<String>> incomingPrizes = incomingByStation.get(station);
                if (incomingPrizes == null || incomingPrizes.isEmpty()) {
                    continue;
                }
                Map<String, List<String>> currentPrizes = stations.get(station);
                for (String code : LivePrizeSpec.displayOrder(mb)) {
                    if (!incomingPrizes.containsKey(code)) {
                        continue;
                    }
                    List<String> incomingSlots = LivePrizeSpec.normalizeSlots(mb, code, incomingPrizes.get(code));
                    List<String> currentSlots = currentPrizes.get(code);
                    boolean wasComplete = LivePrizeSpec.isPrizeComplete(mb, code, currentSlots);
                    boolean prizeHadCorrection = false;

                    for (int i = 0; i < currentSlots.size(); i++) {
                        String oldVal = currentSlots.get(i);
                        String newVal = i < incomingSlots.size() ? incomingSlots.get(i) : null;
                        if (newVal == null) {
                            // Không bao giờ xóa ngược số đã quay nếu nguồn tạm thời trả thiếu/rỗng
                            continue;
                        }
                        if (oldVal == null) {
                            currentSlots.set(i, newVal);
                            addedSlots++;
                        } else if (!oldVal.equals(newVal)) {
                            currentSlots.set(i, newVal);
                            correctedSlots++;
                            prizeHadCorrection = true;
                            LiveCorrection corr = new LiveCorrection(station, code, i + 1, oldVal, newVal, atHms);
                            corrections.add(corr);
                            log.warn("LIVE CORRECTION {}/{}/{} slot #{} ngày {} [{}]: {} -> {} (at {})",
                                    region, station, code, i + 1, date, phase, oldVal, newVal, atHms);
                        }
                    }

                    boolean isNowComplete = LivePrizeSpec.isPrizeComplete(mb, code, currentSlots);
                    if (!wasComplete && isNowComplete) {
                        newlyCompletedPrize = true;
                    } else if (wasComplete && isNowComplete && prizeHadCorrection) {
                        correctedCompletedPrize = true;
                    }
                }
            }
        }

        // Chuyển pha theo 4 trạng thái
        int filled = filledSlots();
        int total = totalSlots();
        long nowSec = now.getEpochSecond();

        if (total > 0 && filled >= total) {
            if (phase != LivePhase.VERIFYING) {
                phase = LivePhase.VERIFYING;
                verifyingSinceEpochSec = nowSec;
            } else if (correctedSlots > 0) {
                // Có đính chính trong thời gian rà soát → gia hạn lại cửa sổ grace để đảm bảo ổn định
                verifyingSinceEpochSec = nowSec;
            }

            long elapsed = verifyingSinceEpochSec == null ? 0 : Math.max(0, nowSec - verifyingSinceEpochSec);
            boolean graceExpired = elapsed >= Math.max(0, verifyGraceSeconds);
            if (correctedSlots == 0 && (allSourcesMatched || graceExpired)) {
                phase = LivePhase.FINALIZED;
            }
        } else if (filled > 0 || inDrawWindow) {
            if (phase == LivePhase.WAITING) {
                phase = LivePhase.LIVE;
            }
        }

        boolean phaseChanged = phase != oldPhase;
        boolean changed = addedSlots > 0 || correctedSlots > 0 || phaseChanged;
        if (changed) {
            revision++;
            updatedAt = vnNow.format(ISO_OFFSET);
            updatedAtDisplay = atHms;
        }
        return new UpdateOutcome(changed, phaseChanged, addedSlots, correctedSlots,
                newlyCompletedPrize, correctedCompletedPrize);
    }

    private void warnIfIncomingDiffersWhenFinalized(Map<String, Map<String, List<String>>> incomingByStation) {
        if (incomingByStation == null) {
            return;
        }
        boolean mb = LivePrizeSpec.isMienBac(region);
        for (String station : stationNames) {
            Map<String, List<String>> incomingPrizes = incomingByStation.get(station);
            if (incomingPrizes == null) {
                continue;
            }
            Map<String, List<String>> currentPrizes = stations.get(station);
            for (String code : LivePrizeSpec.displayOrder(mb)) {
                if (!incomingPrizes.containsKey(code)) {
                    continue;
                }
                List<String> incomingSlots = LivePrizeSpec.normalizeSlots(mb, code, incomingPrizes.get(code));
                List<String> currentSlots = currentPrizes.get(code);
                for (int i = 0; i < currentSlots.size(); i++) {
                    String oldVal = currentSlots.get(i);
                    String newVal = i < incomingSlots.size() ? incomingSlots.get(i) : null;
                    if (newVal != null && oldVal != null && !oldVal.equals(newVal)) {
                        log.warn("LIVE FINALIZED LOCK {}/{}/{} slot #{} ngày {}: bỏ qua thay đổi {} -> {} vì miền đã chốt sổ.",
                                region, station, code, i + 1, date, oldVal, newVal);
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ JSON public & nội bộ

    /** Chuyển thành Map đúng schema public {@code live/{mn|mt|mb}.json}. */
    public Map<String, Object> toPublicPayload() {
        boolean mb = LivePrizeSpec.isMienBac(region);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put("revision", revision);
        root.put("date", date.toString());
        root.put("weekday", weekdayName(date.getDayOfWeek()));
        root.put("region", region);
        root.put("phase", phase.name());
        root.put("drawStartTime", LivePrizeSpec.drawStartTime(region));
        root.put("updatedAt", updatedAt);
        root.put("updatedAtDisplay", updatedAtDisplay);
        root.put("totalSlots", totalSlots());
        root.put("filledSlots", filledSlots());

        List<Map<String, Object>> stationList = new ArrayList<>(stationNames.size());
        for (String name : stationNames) {
            Map<String, Object> st = new LinkedHashMap<>();
            st.put("name", mb ? "Miền Bắc" : name);
            st.put("code", mb ? "XSMB" : StationCatalog.code(name));
            Map<String, Object> prizesObj = new LinkedHashMap<>();
            Map<String, List<String>> prizeMap = stations.get(name);
            for (String code : LivePrizeSpec.displayOrder(mb)) {
                prizesObj.put(code, new ArrayList<>(prizeMap.get(code)));
            }
            st.put("prizes", prizesObj);
            stationList.add(st);
        }
        root.put("stations", stationList);

        List<Map<String, Object>> corrList = new ArrayList<>(corrections.size());
        for (LiveCorrection c : corrections) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("station", mb ? "Miền Bắc" : c.station());
            item.put("prize", c.prize());
            item.put("slot", c.slot());
            item.put("oldValue", c.oldValue());
            item.put("newValue", c.newValue());
            item.put("at", c.at());
            corrList.add(item);
        }
        root.put("corrections", corrList);
        return root;
    }

    public String toPublicJson() {
        return JSON.writeValueAsString(toPublicPayload());
    }

    /** Hash nội dung public JSON để kiểm tra có thay đổi thực sự trước khi PutObject lên S3. */
    public String contentHash() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(toPublicJson().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Serialize trạng thái nội bộ để lưu trên S3 {@code _state/live-{region}-{date}.json}. */
    public String toInternalJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put("revision", revision);
        root.put("date", date.toString());
        root.put("region", region);
        root.put("stationNames", stationNames);
        root.put("phase", phase.name());
        root.put("updatedAt", updatedAt);
        root.put("updatedAtDisplay", updatedAtDisplay);
        root.put("verifyingSinceEpochSec", verifyingSinceEpochSec);
        root.put("stations", stations);
        root.put("corrections", corrections);
        return JSON.writeValueAsString(root);
    }

    @SuppressWarnings("unchecked")
    public static LiveRegionState fromInternalJson(String json) {
        Map<String, Object> root = JSON.readValue(json, Map.class);
        LocalDate date = LocalDate.parse(String.valueOf(root.get("date")));
        String region = String.valueOf(root.get("region")).toUpperCase();
        List<String> stationNames = ((List<Object>) root.get("stationNames")).stream()
                .map(String::valueOf)
                .toList();
        LiveRegionState state = new LiveRegionState(date, region, stationNames);
        state.revision = ((Number) root.getOrDefault("revision", 0)).intValue();
        state.phase = LivePhase.valueOf(String.valueOf(root.getOrDefault("phase", "WAITING")));
        state.updatedAt = root.get("updatedAt") == null ? null : String.valueOf(root.get("updatedAt"));
        state.updatedAtDisplay = root.get("updatedAtDisplay") == null ? null : String.valueOf(root.get("updatedAtDisplay"));
        Object vs = root.get("verifyingSinceEpochSec");
        state.verifyingSinceEpochSec = vs instanceof Number n ? n.longValue() : null;

        boolean mb = LivePrizeSpec.isMienBac(region);
        Map<String, Object> rawStations = (Map<String, Object>) root.get("stations");
        if (rawStations != null) {
            for (String st : stationNames) {
                Map<String, Object> rawPrizes = (Map<String, Object>) rawStations.get(st);
                if (rawPrizes == null) {
                    continue;
                }
                Map<String, List<String>> target = state.stations.get(st);
                for (String code : LivePrizeSpec.displayOrder(mb)) {
                    Object rawList = rawPrizes.get(code);
                    if (rawList instanceof List<?> list) {
                        List<String> strList = new ArrayList<>(list.size());
                        for (Object item : list) {
                            strList.add(item == null ? null : String.valueOf(item));
                        }
                        target.put(code, new ArrayList<>(LivePrizeSpec.normalizeSlots(mb, code, strList)));
                    }
                }
            }
        }

        List<Object> rawCorr = (List<Object>) root.get("corrections");
        if (rawCorr != null) {
            for (Object item : rawCorr) {
                if (item instanceof Map<?, ?> m) {
                    state.corrections.add(new LiveCorrection(
                            String.valueOf(m.get("station")),
                            String.valueOf(m.get("prize")),
                            ((Number) m.get("slot")).intValue(),
                            String.valueOf(m.get("oldValue")),
                            String.valueOf(m.get("newValue")),
                            String.valueOf(m.get("at"))
                    ));
                }
            }
        }
        return state;
    }

    private static String weekdayName(DayOfWeek dow) {
        return WEEKDAY_VI[dow.getValue() - 1];
    }
}
