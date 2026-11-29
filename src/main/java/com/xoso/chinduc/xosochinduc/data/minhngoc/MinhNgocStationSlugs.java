package com.xoso.chinduc.xosochinduc.data.minhngoc;

import java.util.Map;

/**
 * Ánh xạ tên đài trong project ({@link com.xoso.chinduc.xosochinduc.schedule.WeekdayStationSchedule})
 * sang slug dùng trong URL Minh Ngọc {@code /getkqxs/{slug}.js}.
 *
 * <p>Phần lớn tên khớp sau khi chuẩn hóa, nhưng một số đài Minh Ngọc dùng tên đầy đủ
 * (Huế → thua-thien-hue, TP.HCM → tp-hcm).
 */
public final class MinhNgocStationSlugs {

    private static final Map<String, String> TO_SLUG = Map.ofEntries(
            // Miền Bắc
            Map.entry("Miền Bắc", "mien-bac"),
            // Miền Trung
            Map.entry("Huế", "thua-thien-hue"),
            Map.entry("Phú Yên", "phu-yen"),
            Map.entry("Đắk Lắk", "dak-lak"),
            Map.entry("Quảng Nam", "quang-nam"),
            Map.entry("Đà Nẵng", "da-nang"),
            Map.entry("Khánh Hòa", "khanh-hoa"),
            Map.entry("Bình Định", "binh-dinh"),
            Map.entry("Quảng Trị", "quang-tri"),
            Map.entry("Quảng Bình", "quang-binh"),
            Map.entry("Gia Lai", "gia-lai"),
            Map.entry("Ninh Thuận", "ninh-thuan"),
            Map.entry("Quảng Ngãi", "quang-ngai"),
            Map.entry("Đắk Nông", "dak-nong"),
            Map.entry("Kon Tum", "kon-tum"),
            // Miền Nam
            Map.entry("TP.HCM", "tp-hcm"),
            Map.entry("Đồng Tháp", "dong-thap"),
            Map.entry("Cà Mau", "ca-mau"),
            Map.entry("Bến Tre", "ben-tre"),
            Map.entry("Vũng Tàu", "vung-tau"),
            Map.entry("Bạc Liêu", "bac-lieu"),
            Map.entry("Đồng Nai", "dong-nai"),
            Map.entry("Cần Thơ", "can-tho"),
            Map.entry("Sóc Trăng", "soc-trang"),
            Map.entry("Tây Ninh", "tay-ninh"),
            Map.entry("An Giang", "an-giang"),
            Map.entry("Bình Thuận", "binh-thuan"),
            Map.entry("Vĩnh Long", "vinh-long"),
            Map.entry("Bình Dương", "binh-duong"),
            Map.entry("Trà Vinh", "tra-vinh"),
            Map.entry("Long An", "long-an"),
            Map.entry("Bình Phước", "binh-phuoc"),
            Map.entry("Hậu Giang", "hau-giang"),
            Map.entry("Tiền Giang", "tien-giang"),
            Map.entry("Kiên Giang", "kien-giang"),
            Map.entry("Đà Lạt", "da-lat")
    );

    private MinhNgocStationSlugs() {
    }

    /**
     * @return slug Minh Ngọc, hoặc null nếu không có trong bảng (gọi station sẽ thất bại rõ ràng)
     */
    public static String slugOf(String stationName) {
        if (stationName == null || stationName.isBlank()) {
            return null;
        }
        return TO_SLUG.get(stationName.trim());
    }

    public static boolean hasSlug(String stationName) {
        return slugOf(stationName) != null;
    }
}
