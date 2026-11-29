package com.xoso.chinduc.xosochinduc.schedule;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.xoso.chinduc.xosochinduc.schedule.DienToanGame.*;
import static java.time.DayOfWeek.*;

/**
 * Lịch mở thưởng của xổ số điện toán — NƠI DUY NHẤT khai báo game nào quay vào thứ nào. Thẻ "Điện toán" ở trang chủ,
 * trang từng game, dấu ✓ ở cột chọn đài và bảng lịch tuần đều đọc từ đây.
 *
 * Mega 6/45 (T4, T6, CN), Power 6/55 và Max 4D (T3, T5, T7) khớp các nguồn tổng hợp lịch Vietlott.
 * CẦN ĐỐI CHIẾU với website tham khảo của bạn:
 *   - 1*2*3, Thần Tài 4: đang để quay HẰNG NGÀY (ảnh tham khảo ngày Chủ nhật 01/11/2026 có cả hai).
 *   - 6X36: CHƯA xác nhận được lịch — tạm để T2, T4, T6 (ảnh Chủ nhật không có 6X36). Sửa đúng ở đây là mọi nơi tự theo.
 */
public final class DienToanSchedule {

    private static final Map<DienToanGame, Set<DayOfWeek>> DAYS = new EnumMap<>(DienToanGame.class);

    static {
        DAYS.put(POWER_655, EnumSet.of(TUESDAY, THURSDAY, SATURDAY));
        DAYS.put(MEGA_645, EnumSet.of(WEDNESDAY, FRIDAY, SUNDAY));
        DAYS.put(MAX_4D, EnumSet.of(TUESDAY, THURSDAY, SATURDAY));
        DAYS.put(ONE_TWO_THREE, EnumSet.allOf(DayOfWeek.class));
        DAYS.put(THAN_TAI_4, EnumSet.allOf(DayOfWeek.class));
        DAYS.put(SIX_36, EnumSet.of(MONDAY, WEDNESDAY, FRIDAY));
    }

    /** Thứ tự các thẻ trong khối kết quả ở trang chủ (như website tham khảo: 1*2*3, Thần Tài 4 trước, rồi tới các game Vietlott). */
    private static final List<DienToanGame> HOME_ORDER =
            List.of(ONE_TWO_THREE, THAN_TAI_4, SIX_36, MEGA_645, POWER_655, MAX_4D);

    private DienToanSchedule() {
    }

    public static boolean opens(DienToanGame game, DayOfWeek day) {
        return DAYS.get(game).contains(day);
    }

    /** Các game mở thưởng vào {@code day}, theo thứ tự hiển thị ở trang chủ. */
    public static List<DienToanGame> gamesOn(DayOfWeek day) {
        List<DienToanGame> out = new ArrayList<>();
        for (DienToanGame g : HOME_ORDER) {
            if (opens(g, day)) {
                out.add(g);
            }
        }
        return out;
    }

    /** "Hằng ngày", "Thứ 3, 5, 7" hoặc "Thứ 4, 6, Chủ nhật". */
    public static String daysLabel(DienToanGame game) {
        Set<DayOfWeek> days = DAYS.get(game);
        if (days.size() == 7) {
            return "Hằng ngày";
        }
        List<String> parts = new ArrayList<>();
        for (DayOfWeek d : DayOfWeek.values()) {
            if (days.contains(d) && d != SUNDAY) {
                parts.add(String.valueOf(d.getValue() + 1));    // Thứ Hai = 2 … Thứ Bảy = 7
            }
        }
        String label = "Thứ " + String.join(", ", parts);
        return days.contains(SUNDAY) ? label + ", Chủ nhật" : label;
    }
}
