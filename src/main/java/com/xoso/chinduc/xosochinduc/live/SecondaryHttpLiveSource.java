package com.xoso.chinduc.xosochinduc.live;

import com.xoso.chinduc.xosochinduc.api.XoSoApiConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Nguồn 2: Adapter đọc nguồn dữ liệu độc lập thứ 2 (qua {@code LIVE_SECONDARY_SOURCE_URL} và tùy chọn
 * {@code LIVE_SECONDARY_SOURCE_API_KEY} hoặc {@code XOSO_API_KEY} dùng chung header {@code X-API-Key}).
 *
 * <p>Mặc định TẮT ({@link #isEnabled()} = {@code false}) nếu chưa cấu hình URL.
 *
 * <p>Định dạng JSON linh hoạt được hỗ trợ từ endpoint {@code {url}?region={region}&date={yyyy-MM-dd}}
 * (hoặc URL có sẵn placeholder {@code {region}} / {@code {date}}):
 * <pre>
 * {
 *   "date": "2026-12-26",
 *   "region": "MT",
 *   "stations": [
 *     { "name": "Đà Nẵng", "prizes": { "G8": ["58"], "G6": ["4812", null, null] } }
 *   ]
 * }
 * </pre>
 * Hoặc map {@code "stations": { "Đà Nẵng": { "G8": ["58"] } }}.
 */
public final class SecondaryHttpLiveSource implements LiveResultSource {

    private static final Logger log = LoggerFactory.getLogger(SecondaryHttpLiveSource.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    @FunctionalInterface
    public interface HttpFetcher {
        String get(String url, String apiKey);
    }

    private final String urlTemplate;
    private final String apiKey;
    private final HttpFetcher fetcher;

    public SecondaryHttpLiveSource(String urlTemplate, String apiKey) {
        this(urlTemplate, apiKey, defaultFetcher(8_000));
    }

    public SecondaryHttpLiveSource(String urlTemplate, String apiKey, HttpFetcher fetcher) {
        this.urlTemplate = urlTemplate == null ? "" : urlTemplate.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.fetcher = fetcher;
    }

    @Override
    public String name() {
        return "secondary-http";
    }

    @Override
    public boolean isEnabled() {
        return !urlTemplate.isBlank();
    }

    @Override
    public Map<String, Map<String, List<String>>> fetch(String region, LocalDate date, List<String> stations) {
        if (!isEnabled()) {
            return Map.of();
        }
        String url = resolveUrl(urlTemplate, region, date);
        String body = fetcher.get(url, apiKey);
        if (body == null || body.isBlank()) {
            return Map.of();
        }
        return parseJsonSnapshot(body, region, date, stations);
    }

    static String resolveUrl(String template, String region, LocalDate date) {
        if (template.contains("{region}") || template.contains("{date}")) {
            return template
                    .replace("{region}", region.toLowerCase(Locale.ROOT))
                    .replace("{date}", date.toString());
        }
        String sep = template.contains("?") ? "&" : "?";
        return template + sep + "region=" + region.toUpperCase(Locale.ROOT) + "&date=" + date;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Map<String, List<String>>> parseJsonSnapshot(
            String json, String region, LocalDate expectedDate, List<String> scheduledStations) {
        Map<String, Object> root = JSON.readValue(json, Map.class);
        if (root == null || root.isEmpty()) {
            return Map.of();
        }
        Object rawDate = root.get("date");
        if (rawDate != null && !rawDate.toString().isBlank()) {
            LocalDate respDate = LocalDate.parse(rawDate.toString().trim());
            if (!expectedDate.equals(respDate)) {
                log.warn("Secondary source trả ngày {} khác ngày yêu cầu {} — bỏ qua.", respDate, expectedDate);
                return Map.of();
            }
        }

        boolean mb = LivePrizeSpec.isMienBac(region);
        Map<String, Map<String, List<String>>> out = new LinkedHashMap<>();

        Object stationsNode = root.get("stations");
        if (stationsNode instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) {
                    continue;
                }
                String name = m.get("name") == null ? (mb ? "MB" : "") : String.valueOf(m.get("name")).trim();
                String matched = matchStation(name, mb, scheduledStations);
                if (matched == null) {
                    continue;
                }
                Map<String, List<String>> prizes = extractPrizes(mb, m.get("prizes"));
                if (!prizes.isEmpty()) {
                    out.put(matched, prizes);
                }
            }
        } else if (stationsNode instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String name = String.valueOf(e.getKey()).trim();
                String matched = matchStation(name, mb, scheduledStations);
                if (matched == null) {
                    continue;
                }
                Map<String, List<String>> prizes = extractPrizes(mb, e.getValue());
                if (!prizes.isEmpty()) {
                    out.put(matched, prizes);
                }
            }
        } else if (mb && root.get("prizes") instanceof Map<?, ?>) {
            String key = (scheduledStations != null && !scheduledStations.isEmpty()) ? scheduledStations.get(0) : "MB";
            Map<String, List<String>> prizes = extractPrizes(true, root.get("prizes"));
            if (!prizes.isEmpty()) {
                out.put(key, prizes);
            }
        }
        return out;
    }

    private static String matchStation(String rawName, boolean mb, List<String> scheduled) {
        if (mb) {
            return (scheduled != null && !scheduled.isEmpty()) ? scheduled.get(0) : "MB";
        }
        if (rawName == null || rawName.isBlank() || scheduled == null) {
            return null;
        }
        for (String s : scheduled) {
            if (s.equalsIgnoreCase(rawName)) {
                return s;
            }
        }
        return null;
    }

    private static Map<String, List<String>> extractPrizes(boolean mb, Object prizesObj) {
        if (!(prizesObj instanceof Map<?, ?> rawMap)) {
            return Map.of();
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : rawMap.entrySet()) {
            String code = String.valueOf(e.getKey()).trim().toUpperCase(Locale.ROOT);
            if (LivePrizeSpec.specOf(mb, code) == null) {
                continue;
            }
            List<String> rawVals = new ArrayList<>();
            if (e.getValue() instanceof List<?> list) {
                for (Object item : list) {
                    rawVals.add(item == null ? null : String.valueOf(item));
                }
            } else if (e.getValue() != null) {
                rawVals.add(String.valueOf(e.getValue()));
            }
            List<String> normalized = LivePrizeSpec.normalizeSlots(mb, code, rawVals);
            if (LivePrizeSpec.countFilled(mb, code, normalized) > 0) {
                out.put(code, normalized);
            }
        }
        return out;
    }

    private static HttpFetcher defaultFetcher(int timeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMs);
        factory.setReadTimeout(timeoutMs);
        RestClient client = RestClient.builder()
                .requestFactory(factory)
                .defaultHeader("Accept", MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader("User-Agent", "XoSoChinDuc/1.0 (live-secondary)")
                .build();
        return (url, key) -> {
            RestClient.RequestHeadersSpec<?> req = client.get().uri(url);
            if (key != null && !key.isBlank()) {
                req = req.header(XoSoApiConstants.API_KEY_HEADER, key);
            }
            ResponseEntity<String> resp = req.retrieve().toEntity(String.class);
            return resp.getBody();
        };
    }
}
