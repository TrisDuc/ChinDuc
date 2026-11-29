package com.xoso.chinduc.xosochinduc.schedule;

/**
 * Sáu loại xổ số điện toán hiển thị trên site. Thứ tự khai báo = thứ tự trong khối "Điện Toán" ở cột chọn đài.
 *
 * Enum này CHỈ mô tả danh tính của game (slug dùng trong URL, tên hiển thị). Lịch mở thưởng nằm ở
 * {@link DienToanSchedule} — nơi duy nhất, giống {@link WeekdayStationSchedule} với các đài.
 */
public enum DienToanGame {

    POWER_655("power-6x55", "Power 6/55"),
    MEGA_645("mega-6x45", "Mega 6/45"),
    MAX_4D("max-4d", "Max 4D"),
    ONE_TWO_THREE("1-2-3", "1*2*3"),
    SIX_36("6x36", "6X36"),
    THAN_TAI_4("than-tai-4", "Thần Tài 4");

    private final String slug;
    private final String name;

    DienToanGame(String slug, String name) {
        this.slug = slug;
        this.name = name;
    }

    /** Dùng trong đường dẫn: dien-toan/&lt;slug&gt;/yyyy/MM/dd/index.html. Chỉ gồm a-z, 0-9 và dấu gạch ngang. */
    public String getSlug() {
        return slug;
    }

    /** Tên hiển thị, ví dụ "Power 6/55", "1*2*3". */
    public String getName() {
        return name;
    }
}
