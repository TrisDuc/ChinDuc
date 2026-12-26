package com.xoso.chinduc.xosochinduc.schedule;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

/**
 * Các ngày KHÔNG mở thưởng (nghỉ Tết, ngày lễ đặc biệt) — lịch theo thứ trong tuần không biết những ngày này nên ngày đó
 * Lambda sẽ gọi API vô ích cho tới hết khung giờ. Khai báo bằng biến môi trường {@code NO_DRAW_DATES}, các mục cách nhau bằng
 * dấu phẩy; mỗi mục là một ngày {@code yyyy-MM-dd} hoặc một khoảng {@code yyyy-MM-dd..yyyy-MM-dd} (gồm cả hai đầu), ví dụ:
 * <pre>NO_DRAW_DATES=2027-02-05..2027-02-11,2027-04-30</pre>
 * Giá trị sai định dạng làm Lambda lỗi ngay khi khởi động (thà lỗi rõ ràng còn hơn lặng lẽ bỏ qua).
 */
public final class NoDrawDates {

    private static volatile Set<LocalDate> fromEnv;

    private NoDrawDates() {
    }

    public static boolean isNoDraw(LocalDate date) {
        Set<LocalDate> dates = fromEnv;
        if (dates == null) {
            dates = parse(System.getenv("NO_DRAW_DATES"));
            fromEnv = dates;
        }
        return dates.contains(date);
    }

    /** Tách chuỗi cấu hình thành tập ngày; null/rỗng → tập rỗng. */
    public static Set<LocalDate> parse(String text) {
        Set<LocalDate> out = new HashSet<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        for (String part : text.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            int sep = p.indexOf("..");
            if (sep < 0) {
                out.add(LocalDate.parse(p));
                continue;
            }
            LocalDate from = LocalDate.parse(p.substring(0, sep).trim());
            LocalDate to = LocalDate.parse(p.substring(sep + 2).trim());
            if (to.isBefore(from)) {
                throw new IllegalArgumentException("NO_DRAW_DATES: khoảng ngày ngược: " + p);
            }
            if (java.time.temporal.ChronoUnit.DAYS.between(from, to) > 60) {
                throw new IllegalArgumentException("NO_DRAW_DATES: khoảng ngày quá dài (tối đa 61 ngày): " + p);
            }
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                out.add(d);
            }
        }
        return out;
    }
}
