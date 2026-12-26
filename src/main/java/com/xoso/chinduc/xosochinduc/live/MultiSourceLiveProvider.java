package com.xoso.chinduc.xosochinduc.live;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Bộ điều phối đa nguồn (Multi-Source Architecture): failover + đối chiếu chéo + ưu tiên Admin Override.
 *
 * <p>Quy tắc hợp nhất:
 * <ol>
 *   <li>Gọi tất cả các nguồn đang bật ({@link LiveResultSource#isEnabled()}). Lỗi/timeout ở một nguồn được bắt lại,
 *       ghi log và hệ thống tự động failover sang nguồn còn lại.</li>
 *   <li>Với các nguồn tự động ({@code !isOverride()}):
 *       <ul>
 *         <li>Thứ tự trong danh sách là độ ưu tiên (nguồn đầu tiên có slot hợp lệ sẽ cung cấp giá trị chính).</li>
 *         <li>Nếu có >=2 nguồn độc lập cùng trả dữ liệu cho 1 slot: đối chiếu chéo. Nếu lệch giá trị → ghi log {@code WARN}
 *             chi tiết và ghi vào danh sách {@code mismatches}. Nếu toàn bộ slot của miền có mặt ở >=2 nguồn và khớp 100% →
 *             {@code allSourcesMatched = true}.</li>
 *       </ul>
 *   </li>
 *   <li>Nguồn Override ({@code isOverride() == true}, VD {@link S3OverrideLiveSource}) luôn ghi đè ưu tiên cao nhất
 *       ở bất kỳ slot nào có số hợp lệ.</li>
 * </ol>
 */
public final class MultiSourceLiveProvider {

    private static final Logger log = LoggerFactory.getLogger(MultiSourceLiveProvider.class);

    public record SlotMismatch(
            String station,
            String prize,
            int slot,
            String primarySource,
            String primaryValue,
            String otherSource,
            String otherValue) {
    }

    public record FetchResult(
            Map<String, Map<String, List<String>>> mergedByStation,
            List<String> succeededSources,
            List<String> failedSources,
            boolean allSourcesMatched,
            boolean overrideApplied,
            List<SlotMismatch> mismatches) {
    }

    private final List<LiveResultSource> sources;

    public MultiSourceLiveProvider(List<LiveResultSource> sources) {
        this.sources = List.copyOf(Objects.requireNonNull(sources, "sources"));
    }

    public FetchResult fetch(String region, LocalDate date, List<String> stations) {
        boolean mb = LivePrizeSpec.isMienBac(region);
        List<NamedSnapshot> regularSnapshots = new ArrayList<>();
        List<NamedSnapshot> overrideSnapshots = new ArrayList<>();
        List<String> succeeded = new ArrayList<>();
        List<String> failed = new ArrayList<>();

        for (LiveResultSource src : sources) {
            if (!src.isEnabled()) {
                continue;
            }
            try {
                Map<String, Map<String, List<String>>> data = src.fetch(region, date, stations);
                Map<String, Map<String, List<String>>> safeData = data == null ? Map.of() : data;
                if (src.isOverride()) {
                    if (!safeData.isEmpty()) {
                        overrideSnapshots.add(new NamedSnapshot(src.name(), safeData));
                        succeeded.add(src.name());
                    }
                } else {
                    regularSnapshots.add(new NamedSnapshot(src.name(), safeData));
                    if (!safeData.isEmpty()) {
                        succeeded.add(src.name());
                    }
                }
            } catch (RuntimeException e) {
                failed.add(src.name());
                log.warn("Nguồn live [{}] lỗi cho miền {} ngày {}: {}", src.name(), region, date, e.getMessage());
            }
        }

        // Khởi tạo bảng rỗng cho mọi đài của miền
        Map<String, Map<String, List<String>>> merged = new LinkedHashMap<>();
        for (String station : stations) {
            Map<String, List<String>> prizeMap = new LinkedHashMap<>();
            for (String code : LivePrizeSpec.displayOrder(mb)) {
                prizeMap.put(code, new ArrayList<>(LivePrizeSpec.emptySlots(mb, code)));
            }
            merged.put(station, prizeMap);
        }

        List<SlotMismatch> mismatches = new ArrayList<>();
        int totalSlots = stations.size() * LivePrizeSpec.totalSlotsPerStation(mb);
        int crossVerifiedSlots = 0;

        // 1) Hợp nhất & đối chiếu chéo các nguồn tự động
        for (String station : stations) {
            Map<String, List<String>> targetPrizes = merged.get(station);
            for (String code : LivePrizeSpec.displayOrder(mb)) {
                List<String> targetSlots = targetPrizes.get(code);
                int slotCount = targetSlots.size();

                for (int idx = 0; idx < slotCount; idx++) {
                    String chosenVal = null;
                    String chosenSource = null;
                    int agreeingSources = 0;
                    boolean slotHasConflict = false;

                    for (NamedSnapshot snap : regularSnapshots) {
                        String val = readNormalizedSlot(snap.data(), mb, station, code, idx);
                        if (val == null) {
                            continue;
                        }
                        if (chosenVal == null) {
                            chosenVal = val;
                            chosenSource = snap.name();
                            agreeingSources = 1;
                        } else if (chosenVal.equals(val)) {
                            agreeingSources++;
                        } else {
                            slotHasConflict = true;
                            SlotMismatch mm = new SlotMismatch(
                                    station, code, idx + 1, chosenSource, chosenVal, snap.name(), val);
                            mismatches.add(mm);
                            log.warn("Lệch đối chiếu chéo {}/{}/{} slot #{}: [{}]={} vs [{}]={}",
                                    region, station, code, idx + 1, chosenSource, chosenVal, snap.name(), val);
                        }
                    }

                    if (chosenVal != null) {
                        targetSlots.set(idx, chosenVal);
                        if (agreeingSources >= 2 && !slotHasConflict) {
                            crossVerifiedSlots++;
                        }
                    }
                }
            }
        }

        // 2) Áp dụng nguồn Admin Override (ưu tiên cao nhất)
        boolean overrideApplied = false;
        for (NamedSnapshot ov : overrideSnapshots) {
            for (String station : stations) {
                Map<String, List<String>> targetPrizes = merged.get(station);
                for (String code : LivePrizeSpec.displayOrder(mb)) {
                    List<String> targetSlots = targetPrizes.get(code);
                    for (int idx = 0; idx < targetSlots.size(); idx++) {
                        String val = readNormalizedSlot(ov.data(), mb, station, code, idx);
                        if (val != null) {
                            targetSlots.set(idx, val);
                            overrideApplied = true;
                        }
                    }
                }
            }
        }

        boolean allSourcesMatched = totalSlots > 0 && crossVerifiedSlots == totalSlots && mismatches.isEmpty();
        return new FetchResult(merged, List.copyOf(succeeded), List.copyOf(failed),
                allSourcesMatched, overrideApplied, List.copyOf(mismatches));
    }

    private static String readNormalizedSlot(
            Map<String, Map<String, List<String>>> data,
            boolean mb,
            String station,
            String code,
            int index) {
        Map<String, List<String>> prizes = data.get(station);
        if (prizes == null) {
            return null;
        }
        List<String> raw = prizes.get(code);
        if (raw == null || index >= raw.size()) {
            return null;
        }
        String candidate = raw.get(index);
        if (candidate != null) {
            candidate = candidate.trim();
        }
        return LivePrizeSpec.isValidSlot(mb, code, candidate) ? candidate : null;
    }

    private record NamedSnapshot(String name, Map<String, Map<String, List<String>>> data) {
    }
}
