package com.xoso.chinduc.xosochinduc.live;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Nguồn 3 (ưu tiên cao nhất — Override chủ động): đọc file JSON tùy chọn trên S3
 * {@code _state/live-override-yyyy-MM-dd.json}.
 *
 * <p>Nếu file không tồn tại trên S3 (404 / NoSuchKey), trả về map rỗng nhẹ nhàng không lỗi.
 * Cho phép Admin Chín Đức gõ đè hoặc đính chính trực tiếp từng ô số từ sóng truyền hình.
 *
 * <p>Schema file JSON override hỗ trợ:
 * <pre>
 * {
 *   "MN": {
 *     "TP.HCM": { "G8": ["58"], "G4": [null, "84931", null, null, null, null, null] }
 *   },
 *   "MB": {
 *     "MB": { "DB": ["12345"] }
 *   }
 * }
 * </pre>
 */
public final class S3OverrideLiveSource implements LiveResultSource {

    private static final Logger log = LoggerFactory.getLogger(S3OverrideLiveSource.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    @FunctionalInterface
    public interface OverrideReader {
        Optional<String> read(String s3Key);
    }

    private final OverrideReader reader;

    public S3OverrideLiveSource(S3Client s3, String bucket) {
        this(key -> {
            try {
                return Optional.of(s3.getObjectAsBytes(
                        GetObjectRequest.builder().bucket(bucket).key(key).build()).asUtf8String());
            } catch (NoSuchKeyException e) {
                return Optional.empty();
            }
        });
    }

    public S3OverrideLiveSource(OverrideReader reader) {
        this.reader = reader;
    }

    public static String keyOf(LocalDate date) {
        return "_state/live-override-" + date + ".json";
    }

    @Override
    public String name() {
        return "s3-override";
    }

    @Override
    public boolean isOverride() {
        return true;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Map<String, List<String>>> fetch(String region, LocalDate date, List<String> stations) {
        String key = keyOf(date);
        Optional<String> rawOpt = reader.read(key);
        if (rawOpt.isEmpty() || rawOpt.get().isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> root = JSON.readValue(rawOpt.get(), Map.class);
            if (root == null) {
                return Map.of();
            }
            Object regionNode = root.get(region.toUpperCase(Locale.ROOT));
            if (!(regionNode instanceof Map<?, ?> stationMap)) {
                return Map.of();
            }
            boolean mb = LivePrizeSpec.isMienBac(region);
            Map<String, Map<String, List<String>>> out = new LinkedHashMap<>();

            for (Map.Entry<?, ?> entry : stationMap.entrySet()) {
                String rawStation = String.valueOf(entry.getKey()).trim();
                String matched = mb
                        ? ((stations != null && !stations.isEmpty()) ? stations.get(0) : "MB")
                        : findStation(rawStation, stations);
                if (matched == null || !(entry.getValue() instanceof Map<?, ?> prizesMap)) {
                    continue;
                }
                Map<String, List<String>> normalizedPrizes = new LinkedHashMap<>();
                for (Map.Entry<?, ?> pe : prizesMap.entrySet()) {
                    String code = String.valueOf(pe.getKey()).trim().toUpperCase(Locale.ROOT);
                    if (LivePrizeSpec.specOf(mb, code) == null) {
                        continue;
                    }
                    List<String> rawVals = new ArrayList<>();
                    if (pe.getValue() instanceof List<?> list) {
                        for (Object v : list) {
                            rawVals.add(v == null ? null : String.valueOf(v));
                        }
                    } else if (pe.getValue() != null) {
                        rawVals.add(String.valueOf(pe.getValue()));
                    }
                    List<String> normalized = LivePrizeSpec.normalizeSlots(mb, code, rawVals);
                    if (LivePrizeSpec.countFilled(mb, code, normalized) > 0) {
                        normalizedPrizes.put(code, normalized);
                    }
                }
                if (!normalizedPrizes.isEmpty()) {
                    out.put(matched, normalizedPrizes);
                }
            }
            if (!out.isEmpty()) {
                log.info("Áp dụng Admin Override từ {} cho miền {} ({} đài).", key, region, out.size());
            }
            return out;
        } catch (RuntimeException e) {
            log.warn("File override {} không đọc được JSON hợp lệ (bỏ qua): {}", key, e.getMessage());
            return Map.of();
        }
    }

    private static String findStation(String raw, List<String> stations) {
        if (stations == null) {
            return null;
        }
        for (String s : stations) {
            if (s.equalsIgnoreCase(raw)) {
                return s;
            }
        }
        return null;
    }
}
