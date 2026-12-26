package com.xoso.chinduc.xosochinduc.publish;

import com.xoso.chinduc.xosochinduc.render.StaticSiteMinhNgocGenerator.Scope;
import com.xoso.chinduc.xosochinduc.schedule.NoDrawDates;
import com.xoso.chinduc.xosochinduc.schedule.WeekdayStationSchedule;

import java.time.LocalDate;
import java.util.List;

/**
 * Ba loại sự kiện của Lambda, mỗi loại theo dõi một miền độc lập. Trang chủ được dựng lại cùng lúc khi bất kỳ miền nào có
 * thêm kết quả, nên không còn tác vụ tổng hợp riêng.
 */
public enum PublishTask {

    SOUTH(Scope.SOUTH, "MN", "xsmn"),
    CENTRAL(Scope.CENTRAL, "MT", "xsmt"),
    NORTH(Scope.NORTH, "MB", "xsmb");

    private final Scope scope;
    private final String region;
    private final String pathPrefix;

    PublishTask(Scope scope, String region, String pathPrefix) {
        this.scope = scope;
        this.region = region;
        this.pathPrefix = pathPrefix;
    }

    public Scope scope() {
        return scope;
    }

    /** Mã miền dùng trong dữ liệu: MN | MT | MB. */
    public String region() {
        return region;
    }

    /** Thư mục gốc các trang của miền trong site: xsmn | xsmt | xsmb. */
    public String pathPrefix() {
        return pathPrefix;
    }

    public boolean isMienBac() {
        return this == NORTH;
    }

    /** Các đài mở thưởng của miền trong ngày {@code date} theo lịch (miền Bắc: một "đài" là chính miền). */
    public List<String> stationsOn(LocalDate date) {
        return stationsOf(region, date);
    }

    static List<String> stationsOf(String region, LocalDate date) {
        if (NoDrawDates.isNoDraw(date)) {
            return List.of();                      // ngày nghỉ (Tết/lễ) khai báo trong NO_DRAW_DATES
        }
        List<String> stations = switch (region) {
            case "MB" -> List.of("MB");
            case "MT" -> WeekdayStationSchedule.mienTrungStations(date.getDayOfWeek());
            case "MN" -> WeekdayStationSchedule.mienNamStations(date.getDayOfWeek());
            default -> throw new IllegalArgumentException("Miền không hợp lệ: " + region);
        };
        return stations == null ? List.of() : stations;
    }

    public static PublishTask parse(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("Thiếu trường \"type\" (SOUTH | CENTRAL | NORTH)");
        }
        try {
            return valueOf(value.toString().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("type không hợp lệ: " + value + " (SOUTH | CENTRAL | NORTH)");
        }
    }
}
