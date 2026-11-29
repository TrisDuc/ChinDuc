package com.xoso.chinduc.xosochinduc.data.minhngoc;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Dữ liệu giả dùng chung cho test: response JS giống Minh Ngọc và một {@link MinhNgocSource} đếm request. */
final class MinhNgocFixtures {

    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private MinhNgocFixtures() {
    }

    /**
     * Response JS: một lệnh append('<table…>') có ô ngày + các giải; số có số 0 đứng đầu.
     * {@code padCells} thêm các ô giải 8 lặp lại để response dài (kiểm tra không tràn stack).
     */
    static String js(LocalDate date, boolean withG8, int padCells) {
        StringBuilder h = new StringBuilder();
        h.append("<table class=\\\"box_kqxs_mini\\\"><tr><td class=\\\"ngay\\\">Ng&agrave;y: ")
                .append(date.format(DISPLAY)).append("</td></tr>");
        cell(h, "giaidb", "01234");
        cell(h, "giai1", "00123");
        cell(h, "giai2", "11111 - 02222");
        cell(h, "giai3", "03333 - 04444 - 05555 - 06666 - 07777 - 08888");
        cell(h, "giai4", "0001 - 0002 - 0003 - 0004");
        cell(h, "giai5", "0100 - 0200 - 0300 - 0400 - 0500 - 0600");
        cell(h, "giai6", "012 - 345 - 678");
        cell(h, "giai7", "07 - 08 - 09 - 10");
        if (withG8) {
            cell(h, "giai8", "05");
        }
        for (int i = 0; i < padCells; i++) {
            h.append("<tr><td class=\\\"pad\\\">").append("x".repeat(40)).append("</td></tr>\\n");
        }
        h.append("</table>");
        return "$(\"#kq\").append('" + h + "');";
    }

    private static void cell(StringBuilder h, String cssClass, String text) {
        h.append("<tr><td class=\\\"").append(cssClass).append("\\\">").append(text).append("</td></tr>");
    }

    /** Nguồn giả: mỗi request được ghi lại; response do {@code responder} quyết định (ném exception để giả lỗi). */
    static final class FakeSource implements MinhNgocSource {
        final List<String> calls = new ArrayList<>();
        private final Function<String, String> responder;

        FakeSource(Function<String, String> responder) {
            this.responder = responder;
        }

        @Override
        public String fetchMienBac(LocalDate date) {
            return call(MinhNgocClient.mienBacPath(date));
        }

        @Override
        public String fetchStation(String slug, LocalDate date) {
            return call(MinhNgocClient.stationPath(slug, date));
        }

        private String call(String path) {
            calls.add(path);
            return responder.apply(path);
        }
    }

    /** Lấy ngày dd-MM-yyyy từ cuối endpoint ".../dd-MM-yyyy.js". */
    static LocalDate dateOf(String path) {
        String d = path.substring(path.lastIndexOf('/') + 1, path.length() - 3);
        return LocalDate.parse(d, DateTimeFormatter.ofPattern("dd-MM-yyyy"));
    }

    /** Responder hợp lệ: trả đúng ngày được hỏi; miền Bắc không có G8, các đài có G8. */
    static String ok(String path) {
        return js(dateOf(path), !path.contains("mien-bac"), 0);
    }
}
