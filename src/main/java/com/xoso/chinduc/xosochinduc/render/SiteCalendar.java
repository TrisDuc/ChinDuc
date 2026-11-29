package com.xoso.chinduc.xosochinduc.render;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.xoso.chinduc.xosochinduc.schedule.DienToanGame;
import com.xoso.chinduc.xosochinduc.schedule.DienToanSchedule;
import com.xoso.chinduc.xosochinduc.schedule.WeekdayStationSchedule;

/**
 * Cửa sổ ngày dùng cho ĐIỀU HƯỚNG (mặc định 28 ngày kết thúc ở ngày tham chiếu) và các quy tắc chọn đích liên kết
 * giữa các trang tĩnh. Lớp này chỉ tính đích liên kết; nó không quyết định ngày nào được sinh trang (mỗi lần chạy chỉ
 * sinh đúng ngày tham chiếu — các ngày còn lại trong cửa sổ là trang do những lần chạy trước tạo ra).
 *
 * Danh sách đài theo ngày luôn lấy từ {@link WeekdayStationSchedule} — không có bản lịch thứ hai.
 */
public final class SiteCalendar {

    /** Miền có nhiều đài mỗi ngày. */
    public enum Region { MT, MN }

    private final LocalDate oldest;
    private final LocalDate latest;

    /** @param latest ngày mới nhất (hôm nay);  @param days số ngày trong phạm vi, tính cả ngày mới nhất. */
    public SiteCalendar(LocalDate latest, int days) {
        if (days < 1) {
            throw new IllegalArgumentException("days phải >= 1");
        }
        this.latest = latest;
        this.oldest = latest.minusDays(days - 1L);
    }

    public LocalDate oldest() {
        return oldest;
    }

    public LocalDate latest() {
        return latest;
    }

    public boolean contains(LocalDate d) {
        return !d.isBefore(oldest) && !d.isAfter(latest);
    }

    /** Mọi ngày trong phạm vi, từ cũ nhất đến mới nhất. */
    public List<LocalDate> dates() {
        List<LocalDate> all = new ArrayList<>();
        for (LocalDate d = oldest; !d.isAfter(latest); d = d.plusDays(1)) {
            all.add(d);
        }
        return all;
    }

    // ------------------------------------------------------------ lịch đài

    public static List<String> stationsOn(Region region, LocalDate date) {
        DayOfWeek day = date.getDayOfWeek();
        return region == Region.MT
                ? WeekdayStationSchedule.mienTrungStations(day)
                : WeekdayStationSchedule.mienNamStations(day);
    }

    public static boolean opens(Region region, String station, LocalDate date) {
        return stationsOn(region, date).contains(station);
    }

    /** Các ngày trong phạm vi mà đài mở thưởng, từ cũ đến mới. */
    public List<LocalDate> openDates(Region region, String station) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d : dates()) {
            if (opens(region, station, d)) {
                out.add(d);
            }
        }
        return out;
    }

    /** Các ngày trong phạm vi mà game điện toán mở thưởng, từ cũ đến mới (lịch lấy từ {@link DienToanSchedule}). */
    public List<LocalDate> openDates(DienToanGame game) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d : dates()) {
            if (DienToanSchedule.opens(game, d.getDayOfWeek())) {
                out.add(d);
            }
        }
        return out;
    }

    /** Mọi đài xuất hiện ở bất kỳ thứ nào trong tuần, theo thứ tự xuất hiện Thứ Hai → Chủ Nhật. */
    public static List<String> allStations(Region region) {
        List<String> out = new ArrayList<>();
        for (DayOfWeek d : DayOfWeek.values()) {
            List<String> names = region == Region.MT
                    ? WeekdayStationSchedule.mienTrungStations(d)
                    : WeekdayStationSchedule.mienNamStations(d);
            for (String n : names) {
                if (!out.contains(n)) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------ điều hướng

    /**
     * Kỳ có kết quả gần nhất của một đài tính từ ngày {@code date}: chính {@code date} nếu đài mở thưởng hôm đó, nếu không thì kỳ
     * mới nhất TRƯỚC {@code date}; chưa có kỳ nào trước đó trong phạm vi thì lấy kỳ sớm nhất còn lưu. {@code candidates} tăng dần
     * (xem {@link #openDates}); trả về null nếu rỗng.
     */
    public static LocalDate latestOnOrBefore(List<LocalDate> candidates, LocalDate date) {
        LocalDate best = null;
        for (LocalDate c : candidates) {
            if (!c.isAfter(date)) {
                best = c;
            }
        }
        return best != null ? best : (candidates.isEmpty() ? null : candidates.get(0));
    }

    /**
     * Chọn trong {@code candidates} (các ngày CÓ trang) ngày gần {@code target} nhất; hai ngày cách
     * đều thì lấy ngày sớm hơn. Nhờ vậy ngày đích vượt quá hôm nay → trang mới nhất, sớm hơn ngày cũ
     * nhất → trang cũ nhất, và ngày không có kỳ quay → kỳ hợp lệ gần nhất. Không bao giờ trả về một
     * ngày không có trang. Trả về null nếu không có ứng viên nào.
     */
    public static LocalDate nearest(List<LocalDate> candidates, LocalDate target) {
        LocalDate best = null;
        long bestGap = Long.MAX_VALUE;
        for (LocalDate c : candidates) {               // candidates tăng dần → hoà thì giữ ngày sớm hơn
            long gap = Math.abs(ChronoUnit.DAYS.between(c, target));
            if (gap < bestGap) {
                best = c;
                bestGap = gap;
            }
        }
        return best;
    }
}
