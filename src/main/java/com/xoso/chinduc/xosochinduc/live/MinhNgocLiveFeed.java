package com.xoso.chinduc.xosochinduc.live;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Client đọc luồng tường thuật trực tiếp real-time của Minh Ngọc ({@code server-live*.minhngoc.net.vn/xstt/js_m*.js}).
 *
 * <p>Khác với widget lưu trữ {@code /getkqxs/{slug}/{dd-MM-yyyy}.js} (chỉ cập nhật sau khi quay xong),
 * luồng {@code /xstt/js_m{1|2|3}.js} chỉ tốn <b>1 HTTP request duy nhất cho cả miền</b> (~600 byte) và
 * trả về từng lô lẻ ngay khi quay xong (dùng {@code "+++++"} cho lô đang quay, {@code "*****"} cho lô chờ,
 * và {@code "424++"} cho lô đang hiện từng chữ số).
 *
 * <p>Bắt buộc xác minh {@code ntime} (epoch giây) trùng đúng {@code expectedDate} theo giờ {@code Asia/Ho_Chi_Minh}
 * để tuyệt đối không lẫn dữ liệu ngày hôm qua khi miền chưa đến giờ mở thưởng.
 */
public class MinhNgocLiveFeed {

    private static final Logger log = LoggerFactory.getLogger(MinhNgocLiveFeed.class);
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final List<String> DEFAULT_HOSTS = List.of(
            "https://server-live20.minhngoc.net.vn",
            "https://server-live21.minhngoc.net.vn",
            "https://server-live22.minhngoc.net.vn",
            "https://server-live23.minhngoc.net.vn",
            "https://server-live25.minhngoc.net.vn",
            "https://server-live30.minhngoc.net.vn",
            "https://server-live31.minhngoc.net.vn",
            "https://server-live32.minhngoc.net.vn",
            "https://server-live35.minhngoc.net.vn",
            "https://server-live36.minhngoc.net.vn"
    );

    private static final int MAX_HOST_FAILOVERS = 3;

    /**
     * Bảng ánh xạ ID tỉnh chính thức trong luồng live Minh Ngọc sang tên đài chuẩn của
     * {@link com.xoso.chinduc.xosochinduc.schedule.WeekdayStationSchedule}.
     */
    static final Map<String, String> STATION_ID_TO_NAME = buildStationIdMap();

    private static final Map<String, String> PRIZE_KEY_TO_CODE = Map.of(
            "0", "DB",
            "1", "G1",
            "2", "G2",
            "3", "G3",
            "4", "G4",
            "5", "G5",
            "6", "G6",
            "7", "G7",
            "8", "G8"
    );

    private static final JsonMapper JS_OBJECT_MAPPER = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_UNQUOTED_PROPERTY_NAMES)
            .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
            .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
            .build();

    @FunctionalInterface
    public interface HttpFetcher {
        String get(String url);
    }

    private final List<String> hosts;
    private final HttpFetcher fetcher;
    private final AtomicInteger hostCursor = new AtomicInteger(0);

    public MinhNgocLiveFeed() {
        this(DEFAULT_HOSTS, defaultFetcher(6_000));
    }

    MinhNgocLiveFeed(List<String> hosts, HttpFetcher fetcher) {
        this.hosts = List.copyOf(hosts);
        this.fetcher = fetcher;
    }

    /** Đường dẫn feed theo miền: MN → js_m1.js, MB → js_m2.js, MT → js_m3.js. */
    public static String feedPathForRegion(String region) {
        return switch (region == null ? "" : region.toUpperCase(Locale.ROOT)) {
            case "MN" -> "/xstt/js_m1.js";
            case "MB" -> "/xstt/js_m2.js";
            case "MT" -> "/xstt/js_m3.js";
            default -> throw new IllegalArgumentException("Miền không hợp lệ: " + region);
        };
    }

    /**
     * Lấy và parse snapshot trực tiếp cho cả miền trong 1 HTTP GET (có failover sang tối đa 3 host dự phòng).
     *
     * @return map {@code station -> prizeCode -> slots}; rỗng nếu chưa đến giờ quay hoặc {@code ntime} khác ngày yêu cầu
     */
    public Map<String, Map<String, List<String>>> fetch(String region, LocalDate expectedDate, List<String> scheduledStations) {
        String path = feedPathForRegion(region);
        int tries = Math.min(MAX_HOST_FAILOVERS, hosts.size());
        RuntimeException lastError = null;

        for (int i = 0; i < tries; i++) {
            int idx = Math.floorMod(hostCursor.getAndIncrement(), hosts.size());
            String url = hosts.get(idx) + path;
            try {
                String rawJs = fetcher.get(url);
                return parse(rawJs, region, expectedDate, scheduledStations);
            } catch (RuntimeException e) {
                lastError = e;
                log.warn("Minh Ngọc live host lỗi ({}, thử {}/{}): {}", url, i + 1, tries, e.getMessage());
            }
        }
        throw new IllegalStateException("Không gọi được cụm Minh Ngọc live cho miền " + region, lastError);
    }

    /**
     * Parse raw JS payload dạng {@code kqxs.mn={run:1,tinh:"22,23,24",ntime:...,kq:{22:{8:"09",...}}};}.
     */
    public static Map<String, Map<String, List<String>>> parse(
            String rawJs, String region, LocalDate expectedDate, List<String> scheduledStations) {
        if (rawJs == null || rawJs.isBlank()) {
            return Map.of();
        }
        int open = rawJs.indexOf('{');
        int close = rawJs.lastIndexOf('}');
        if (open < 0 || close <= open) {
            return Map.of();
        }
        String objText = rawJs.substring(open, close + 1);
        JsonNode root;
        try {
            root = JS_OBJECT_MAPPER.readTree(objText);
        } catch (RuntimeException e) {
            log.warn("Không parse được JS live feed miền {}: {}", region, e.getMessage());
            return Map.of();
        }

        long ntime = root.path("ntime").asLong(-1L);
        if (ntime <= 0L) {
            return Map.of();
        }
        LocalDate feedDate = Instant.ofEpochSecond(ntime).atZone(VN).toLocalDate();
        if (!expectedDate.equals(feedDate)) {
            log.debug("Minh Ngọc live feed {} có ntime={} ({}) khác ngày yêu cầu {} — bỏ qua.",
                    region, ntime, feedDate, expectedDate);
            return Map.of();
        }

        JsonNode kqNode = root.get("kq");
        if (kqNode == null || !kqNode.isObject()) {
            return Map.of();
        }

        boolean mb = LivePrizeSpec.isMienBac(region);
        Map<String, Map<String, List<String>>> out = new LinkedHashMap<>();

        for (Map.Entry<String, JsonNode> entry : kqNode.properties()) {
            String id = entry.getKey();
            JsonNode stationNode = entry.getValue();
            if (stationNode == null || !stationNode.isObject()) {
                continue;
            }

            String stationName;
            if (mb) {
                stationName = (scheduledStations != null && !scheduledStations.isEmpty())
                        ? scheduledStations.get(0) : "MB";
            } else {
                stationName = STATION_ID_TO_NAME.get(id);
                if (stationName == null) {
                    log.warn("Minh Ngọc live feed {}: không nhận ra ID đài {}", region, id);
                    continue;
                }
                if (scheduledStations != null && !scheduledStations.isEmpty()
                        && !scheduledStations.contains(stationName)) {
                    log.warn("Minh Ngọc live feed {}: bỏ qua đài {} (ID {}) không có trong lịch ngày {}.",
                            region, stationName, id, expectedDate);
                    continue;
                }
            }

            Map<String, List<String>> prizes = parseStationNode(mb, stationNode);
            if (!prizes.isEmpty()) {
                out.put(stationName, prizes);
            }
        }
        return out;
    }

    private static Map<String, List<String>> parseStationNode(boolean mb, JsonNode stationNode) {
        Map<String, List<String>> prizes = new LinkedHashMap<>();
        for (Map.Entry<String, String> mapping : PRIZE_KEY_TO_CODE.entrySet()) {
            String rawKey = mapping.getKey();
            String code = mapping.getValue();
            if (LivePrizeSpec.specOf(mb, code) == null) {
                continue;
            }
            JsonNode val = stationNode.get(rawKey);
            if (val == null || val.isNull()) {
                continue;
            }
            List<String> rawSlots;
            if (val.isArray()) {
                rawSlots = new ArrayList<>(val.size());
                for (JsonNode item : val) {
                    rawSlots.add(item == null || item.isNull() ? null : item.asString(""));
                }
            } else {
                rawSlots = List.of(val.asString(""));
            }
            List<String> normalized = LivePrizeSpec.normalizeSlots(mb, code, rawSlots);
            if (LivePrizeSpec.countFilled(mb, code, normalized) > 0) {
                prizes.put(code, normalized);
            }
        }
        return prizes;
    }

    private static HttpFetcher defaultFetcher(int timeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMs);
        factory.setReadTimeout(timeoutMs);
        RestClient client = RestClient.builder()
                .requestFactory(factory)
                .defaultHeader("Accept", "application/javascript,text/javascript,*/*")
                .defaultHeader("Referer", "https://www.minhngoc.net.vn/")
                .defaultHeader("User-Agent", "Mozilla/5.0 (compatible; XoSoChinDuc/1.0)")
                .build();
        return url -> {
            String body = client.get().uri(url).retrieve().body(String.class);
            if (body == null || body.isBlank()) {
                throw new IllegalStateException("Response rỗng từ " + url);
            }
            return body;
        };
    }

    private static Map<String, String> buildStationIdMap() {
        Map<String, String> m = new LinkedHashMap<>();
        // Miền Nam (21 đài)
        m.put("1", "TP.HCM");
        m.put("2", "Đồng Tháp");
        m.put("3", "Cà Mau");
        m.put("7", "Bến Tre");
        m.put("8", "Vũng Tàu");
        m.put("9", "Bạc Liêu");
        m.put("10", "Đồng Nai");
        m.put("11", "Cần Thơ");
        m.put("12", "Sóc Trăng");
        m.put("13", "Tây Ninh");
        m.put("14", "An Giang");
        m.put("15", "Bình Thuận");
        m.put("16", "Vĩnh Long");
        m.put("17", "Bình Dương");
        m.put("18", "Trà Vinh");
        m.put("19", "Long An");
        m.put("20", "Hậu Giang");
        m.put("21", "Bình Phước");
        m.put("22", "Tiền Giang");
        m.put("23", "Kiên Giang");
        m.put("24", "Đà Lạt");
        // Miền Trung (14 đài)
        m.put("26", "Huế");
        m.put("27", "Phú Yên");
        m.put("28", "Quảng Nam");
        m.put("29", "Đắk Lắk");
        m.put("30", "Đà Nẵng");
        m.put("31", "Khánh Hòa");
        m.put("32", "Bình Định");
        m.put("33", "Quảng Trị");
        m.put("34", "Quảng Bình");
        m.put("35", "Gia Lai");
        m.put("36", "Ninh Thuận");
        m.put("37", "Quảng Ngãi");
        m.put("38", "Đắk Nông");
        m.put("39", "Kon Tum");
        return Collections.unmodifiableMap(m);
    }
}
