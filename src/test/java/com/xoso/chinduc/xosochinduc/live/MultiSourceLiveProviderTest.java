package com.xoso.chinduc.xosochinduc.live;

import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocSource;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiSourceLiveProviderTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 26);

    private static Map<String, List<String>> fullPrizes(String g8) {
        Map<String, List<String>> p = new LinkedHashMap<>();
        p.put("G8", List.of(g8));
        p.put("G7", List.of("012"));
        p.put("G6", List.of("4812", "0912", "3344"));
        p.put("G5", List.of("7788"));
        p.put("G4", List.of("10001", "20002", "30003", "40004", "50005", "60006", "70007"));
        p.put("G3", List.of("11223", "44556"));
        p.put("G2", List.of("99887"));
        p.put("G1", List.of("55443"));
        p.put("DB", List.of("012345"));
        return p;
    }

    private static LiveResultSource stubSource(String name, Map<String, Map<String, List<String>>> data) {
        return new LiveResultSource() {
            @Override public String name() { return name; }
            @Override public Map<String, Map<String, List<String>>> fetch(String r, LocalDate d, List<String> s) {
                return data;
            }
        };
    }

    private static LiveResultSource failingSource(String name) {
        return new LiveResultSource() {
            @Override public String name() { return name; }
            @Override public Map<String, Map<String, List<String>>> fetch(String r, LocalDate d, List<String> s) {
                throw new RuntimeException("timeout");
            }
        };
    }

    @Test
    void failoversToSecondaryWhenPrimaryFails() {
        MultiSourceLiveProvider provider = new MultiSourceLiveProvider(List.of(
                failingSource("minh-ngoc"),
                stubSource("secondary-http", Map.of("Đà Nẵng", Map.of("G8", List.of("58"), "G6", List.of("4812"))))
        ));

        MultiSourceLiveProvider.FetchResult res = provider.fetch("MT", DATE, List.of("Đà Nẵng"));
        assertEquals(List.of("minh-ngoc"), res.failedSources());
        assertEquals(List.of("secondary-http"), res.succeededSources());
        assertEquals("58", res.mergedByStation().get("Đà Nẵng").get("G8").get(0));
        assertEquals("4812", res.mergedByStation().get("Đà Nẵng").get("G6").get(0));
        assertFalse(res.allSourcesMatched());
    }

    @Test
    void crossChecksTwoIndependentSourcesAndDetectsFullMatchOrMismatch() {
        // Trường hợp 1: 2 nguồn khớp 100% toàn bộ 18 slot
        MultiSourceLiveProvider matched = new MultiSourceLiveProvider(List.of(
                stubSource("minh-ngoc", Map.of("Đà Nẵng", fullPrizes("58"))),
                stubSource("secondary-http", Map.of("Đà Nẵng", fullPrizes("58")))
        ));
        MultiSourceLiveProvider.FetchResult r1 = matched.fetch("MT", DATE, List.of("Đà Nẵng"));
        assertTrue(r1.allSourcesMatched());
        assertTrue(r1.mismatches().isEmpty());

        // Trường hợp 2: lệch 1 slot ở G8 -> giữ nguồn ưu tiên 1, ghi nhận mismatch, không allSourcesMatched
        MultiSourceLiveProvider mismatched = new MultiSourceLiveProvider(List.of(
                stubSource("minh-ngoc", Map.of("Đà Nẵng", fullPrizes("58"))),
                stubSource("secondary-http", Map.of("Đà Nẵng", fullPrizes("59")))
        ));
        MultiSourceLiveProvider.FetchResult r2 = mismatched.fetch("MT", DATE, List.of("Đà Nẵng"));
        assertFalse(r2.allSourcesMatched());
        assertEquals(1, r2.mismatches().size());
        assertEquals("58", r2.mergedByStation().get("Đà Nẵng").get("G8").get(0));
        assertEquals("G8", r2.mismatches().get(0).prize());
    }

    @Test
    void adminOverrideTakesHighestPriorityOverAutomaticSources() {
        String overrideJson = """
                {
                  "MT": {
                    "Đà Nẵng": {
                      "G8": ["99"],
                      "G6": [null, "8888", null]
                    }
                  }
                }
                """;
        S3OverrideLiveSource overrideSource = new S3OverrideLiveSource(key -> Optional.of(overrideJson));

        MultiSourceLiveProvider provider = new MultiSourceLiveProvider(List.of(
                stubSource("minh-ngoc", Map.of("Đà Nẵng", fullPrizes("58"))),
                stubSource("secondary-http", Map.of("Đà Nẵng", fullPrizes("58"))),
                overrideSource
        ));

        MultiSourceLiveProvider.FetchResult res = provider.fetch("MT", DATE, List.of("Đà Nẵng"));
        assertTrue(res.overrideApplied());
        assertEquals("99", res.mergedByStation().get("Đà Nẵng").get("G8").get(0));
        assertEquals("4812", res.mergedByStation().get("Đà Nẵng").get("G6").get(0)); // giữ nguyên slot không override
        assertEquals("8888", res.mergedByStation().get("Đà Nẵng").get("G6").get(1)); // ghi đè slot #2
    }

    @Test
    void minhNgocLiveSourceRespectsRateLimitAndParsesPartialSlots() {
        AtomicInteger calls = new AtomicInteger();
        MinhNgocSource fake = new MinhNgocSource() {
            @Override public String fetchMienBac(LocalDate date) { return ""; }
            @Override public String fetchStation(String slug, LocalDate date) {
                calls.incrementAndGet();
                return "$(\"#kq\").append('<table class=\\\"box_kqxs_mini\\\"><td class=\\\"title\\\">KQXS Đà Nẵng 26/12/2026</td>"
                        + "<td class=\\\"giai8\\\">05</td><td class=\\\"giai6\\\">4812</td></table>');";
            }
        };

        AtomicLong nowMs = new AtomicLong(1_000_000L);
        Clock manualClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(nowMs.get()); }
        };

        MinhNgocLiveSource src = new MinhNgocLiveSource(fake, 6_000L, manualClock);
        Map<String, Map<String, List<String>>> first = src.fetch("MT", DATE, List.of("Đà Nẵng"));
        assertEquals(1, calls.get());
        assertEquals("05", first.get("Đà Nẵng").get("G8").get(0));
        assertEquals("4812", first.get("Đà Nẵng").get("G6").get(0));

        // Gọi lại sau 2 giây (< 6s) -> bị rate-limit guard chặn, không gọi thêm HTTP
        nowMs.addAndGet(2_000L);
        src.fetch("MT", DATE, List.of("Đà Nẵng"));
        assertEquals(1, calls.get());

        // Sau đủ 6 giây -> được phép gọi lại
        nowMs.addAndGet(4_000L);
        src.fetch("MT", DATE, List.of("Đà Nẵng"));
        assertEquals(2, calls.get());
    }

    @Test
    void secondaryHttpSourceIsDisabledWithoutUrlAndParsesJsonWhenEnabled() {
        SecondaryHttpLiveSource disabled = new SecondaryHttpLiveSource("", "");
        assertFalse(disabled.isEnabled());
        assertTrue(disabled.fetch("MT", DATE, List.of("Đà Nẵng")).isEmpty());

        String body = """
                {
                  "date": "2026-12-26",
                  "region": "MT",
                  "stations": [
                    { "name": "Đà Nẵng", "prizes": { "G8": ["58"], "G6": ["4812", null, null] } }
                  ]
                }
                """;
        SecondaryHttpLiveSource enabled = new SecondaryHttpLiveSource(
                "https://backup.example.test/live", "secret-key", (url, key) -> body);
        assertTrue(enabled.isEnabled());
        Map<String, Map<String, List<String>>> data = enabled.fetch("MT", DATE, List.of("Đà Nẵng"));
        assertEquals("58", data.get("Đà Nẵng").get("G8").get(0));
        assertEquals("4812", data.get("Đà Nẵng").get("G6").get(0));
    }

    @Test
    void minhNgocLiveFeedParsesRealTimePartialSlotsAndRejectsStaleDate() {
        // Payload thật bắt được trong giờ quay MN Chủ Nhật 27/12/2026 (ntime = 2026-12-27T16:00:10+07:00)
        String realPayload = """
                kqxs.mn={run:1,tinh:"22,23,24",ntime:1798362010,delay:1200,kq:{
                  22:{lv:"TGD12",8:"09",7:"554",6:["4381","1317","9221"],5:"3805",
                      4:["80941","91148","19804","66876","+++++","*****","*****"],
                      3:["*****","*****"],2:"*****",1:"*****",0:"******"},
                  24:{lv:"\\u0110L12K4",8:"40",7:"589",6:["6713","6487","9962"],5:"4583",
                      4:["88588","96059","92710","86573","92302","93256","07058"],
                      3:["66303","06749"],2:"21815",1:"424++",0:"******"}
                }};
                """;
        LocalDate sun = LocalDate.of(2026, 12, 27);
        List<String> stations = List.of("Tiền Giang", "Kiên Giang", "Đà Lạt");

        Map<String, Map<String, List<String>>> parsed = MinhNgocLiveFeed.parse(realPayload, "MN", sun, stations);
        assertEquals("09", parsed.get("Tiền Giang").get("G8").get(0));
        assertEquals(java.util.Arrays.asList("80941", "91148", "19804", "66876", null, null, null),
                parsed.get("Tiền Giang").get("G4"));
        // Đài 24: G1 đang ra dở "424++" phải bị lọc thành chưa có số, G3 giữ nguyên số 0 đầu "06749"
        assertEquals("06749", parsed.get("Đà Lạt").get("G3").get(1));
        assertEquals("07058", parsed.get("Đà Lạt").get("G4").get(6));
        assertFalse(parsed.get("Đà Lạt").containsKey("G1"));

        // Sai ngày (hôm qua 26/12) -> phải từ chối để tránh lẫn ngày
        assertTrue(MinhNgocLiveFeed.parse(realPayload, "MN", DATE, stations).isEmpty());
    }
}
