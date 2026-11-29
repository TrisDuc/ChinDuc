package com.xoso.chinduc.xosochinduc.render;

import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocClientException;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocSource;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm tra luồng sinh trang với nguồn giả (không gọi mạng): một ngày duy nhất, đúng số request, bốn mốc tuần,
 * và không còn StackOverflowError. Cần Thymeleaf + templates trên classpath (có sẵn trong project).
 */
class StaticSiteMinhNgocGeneratorTest {

    private static final LocalDate MON = LocalDate.of(2026, 11, 9);
    private static final DateTimeFormatter PATH_DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    /** Nguồn giả trả response hợp lệ ~100 KB (đủ lớn để tái hiện lỗi cũ) cho đúng ngày được hỏi. */
    private static final class Source implements MinhNgocSource {
        final List<String> calls = new ArrayList<>();
        final Set<String> failingDates = new HashSet<>();

        @Override
        public String fetchMienBac(LocalDate date) {
            return respond("mien-bac", date, false);
        }

        @Override
        public String fetchStation(String slug, LocalDate date) {
            return respond(slug, date, true);
        }

        private String respond(String slug, LocalDate date, boolean g8) {
            String path = "/getkqxs/" + slug + "/" + date.format(PATH_DATE) + ".js";
            calls.add(path);
            if (failingDates.contains(date.toString())) {
                throw new MinhNgocClientException("404 — không tìm thấy " + path, 404);
            }
            StringBuilder h = new StringBuilder("<table class=\\\"box_kqxs_mini\\\"><td class=\\\"ngay\\\">Ng&agrave;y: "
                    + date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) + "</td>");
            String[][] cells = {{"giaidb", "01234"}, {"giai1", "00123"}, {"giai2", "11111"}, {"giai3", "03333 - 04444"},
                    {"giai4", "0001 - 0002"}, {"giai5", "0100"}, {"giai6", "012 - 345"}, {"giai7", "07"}};
            for (String[] c : cells) {
                h.append("<td class=\\\"").append(c[0]).append("\\\">").append(c[1]).append("</td>");
            }
            if (g8) {
                h.append("<td class=\\\"giai8\\\">05</td>");
            }
            h.append("<p>").append("y".repeat(100_000)).append("</p></table>");
            return "$(\"#kq\").append('" + h + "');";
        }
    }

    private static Path run(Source src, LocalDate date) throws IOException {
        Path out = Files.createTempDirectory("xoso-out");
        new StaticSiteMinhNgocGenerator(new MinhNgocResultProvider(src), out, out.resolve("khong-co-static"))
                .generate(date);
        return out;
    }

    private static Set<String> files(Path out) throws IOException {
        try (Stream<Path> s = Files.walk(out)) {
            Set<String> names = new HashSet<>();
            s.filter(Files::isRegularFile).forEach(f -> names.add(out.relativize(f).toString().replace('\\', '/')));
            return names;
        }
    }

    @Test
    void generatesOnlyTheReferenceDayWithoutStackOverflow() throws IOException {
        Source src = new Source();
        Set<String> f = files(run(src, MON));

        assertTrue(f.contains("index.html"));
        assertTrue(f.contains("ngay/2026/11/09/index.html"));
        assertTrue(f.contains("xsmb/2026/11/09/index.html"));
        assertTrue(f.contains("xsmt/2026/11/09/index.html"));
        assertTrue(f.contains("xsmn/2026/11/09/index.html"));
        assertTrue(f.contains("xsmt/hue/2026/11/09/index.html"));
        assertTrue(f.contains("xsmn/ca-mau/2026/11/09/index.html"));
        assertTrue(f.contains("404.html"));

        for (String name : f) {                                            // không có trang của ngày nào khác
            if (name.matches(".*\\d{4}/\\d{2}/\\d{2}/index\\.html")) {
                assertTrue(name.contains("2026/11/09/"), "Trang của ngày khác: " + name);
            }
        }
    }

    @Test
    void requestsAreExactlyTheScheduledStationsAndTheFourSameWeekdayDates() throws IOException {
        Source src = new Source();
        run(src, MON);

        // MB 1 + MT 2 đài + MN 3 đài ở ngày d; mỗi đài (5) thêm 3 tuần trước = 1 + 5 + 15.
        assertEquals(21, src.calls.size());
        assertEquals(src.calls.size(), new HashSet<>(src.calls).size(), "có endpoint bị gọi trùng");

        Set<String> allowed = Set.of("09-11-2026", "02-11-2026", "26-10-2026", "19-10-2026");
        Set<String> scheduled = Set.of("mien-bac", "thua-thien-hue", "phu-yen", "tp-hcm", "dong-thap", "ca-mau");
        for (String c : src.calls) {
            String[] parts = c.split("/");                                 // "", getkqxs, slug, dd-MM-yyyy.js
            assertTrue(scheduled.contains(parts[2]), "đài không có lịch ngày này: " + c);
            assertTrue(allowed.contains(parts[3].replace(".js", "")), "ngày ngoài bốn mốc: " + c);
            if (parts[2].equals("mien-bac")) {
                assertEquals("09-11-2026.js", parts[3]);                   // miền Bắc chỉ đúng ngày tham chiếu
            }
        }
    }

    @Test
    void missingWeekDoesNotTriggerFallbackToAnotherDate() throws IOException {
        Source src = new Source();
        src.failingDates.add("2026-10-26");                                // tuần thứ ba thiếu dữ liệu
        Set<String> f = files(run(src, MON));                              // không được ném lỗi

        assertEquals(21, src.calls.size());                                // không gọi thêm ngày thay thế
        assertFalse(src.calls.stream().anyMatch(c -> c.contains("25-10-2026") || c.contains("27-10-2026")));
        assertTrue(f.contains("xsmt/hue/2026/11/09/index.html"));          // trang đài vẫn được sinh đủ
    }
}
