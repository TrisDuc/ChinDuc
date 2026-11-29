package com.xoso.chinduc.xosochinduc.schedule;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;

/**
 * Thông tin hiển thị của từng đài: slug dùng trong URL và mã đài (ví dụ XSCT).
 *
 * Lớp này KHÔNG chứa lịch mở thưởng — lịch duy nhất nằm ở {@link WeekdayStationSchedule}. Đài nào
 * chưa có trong bảng mã dưới đây vẫn chạy bình thường (mã đài = null, template tự bỏ qua).
 */
public final class StationCatalog {

    private static final Map<String, String> CODES = Map.ofEntries(
            // Miền Nam
            Map.entry("TP.HCM", "XSHCM"), Map.entry("Đồng Tháp", "XSDT"), Map.entry("Cà Mau", "XSCM"),
            Map.entry("Bến Tre", "XSBTR"), Map.entry("Vũng Tàu", "XSVT"), Map.entry("Bạc Liêu", "XSBL"),
            Map.entry("Đồng Nai", "XSDN"), Map.entry("Cần Thơ", "XSCT"), Map.entry("Sóc Trăng", "XSST"),
            Map.entry("Tây Ninh", "XSTN"), Map.entry("An Giang", "XSAG"), Map.entry("Bình Thuận", "XSBTH"),
            Map.entry("Vĩnh Long", "XSVL"), Map.entry("Bình Dương", "XSBD"), Map.entry("Trà Vinh", "XSTV"),
            Map.entry("Long An", "XSLA"), Map.entry("Bình Phước", "XSBP"), Map.entry("Hậu Giang", "XSHG"),
            Map.entry("Tiền Giang", "XSTG"), Map.entry("Kiên Giang", "XSKG"), Map.entry("Đà Lạt", "XSDL"),
            // Miền Trung
            Map.entry("Huế", "XSTTH"), Map.entry("Phú Yên", "XSPY"), Map.entry("Đắk Lắk", "XSDLK"),
            Map.entry("Quảng Nam", "XSQNM"), Map.entry("Đà Nẵng", "XSDNG"), Map.entry("Khánh Hòa", "XSKH"),
            Map.entry("Bình Định", "XSBDI"), Map.entry("Quảng Trị", "XSQT"), Map.entry("Quảng Bình", "XSQB"),
            Map.entry("Gia Lai", "XSGL"), Map.entry("Ninh Thuận", "XSNT"), Map.entry("Quảng Ngãi", "XSQNG"),
            Map.entry("Đắk Nông", "XSDNO"), Map.entry("Kon Tum", "XSKT"));

    private StationCatalog() {
    }

    /** "Đồng Nai" → "dong-nai", "TP.HCM" → "tp-hcm". Chỉ gồm a-z, 0-9 và dấu gạch ngang. */
    public static String slug(String name) {
        String s = name.replace('đ', 'd').replace('Đ', 'D');
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        s = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (s.isEmpty()) {
            throw new IllegalArgumentException("Không tạo được slug từ tên đài: \"" + name + "\"");
        }
        return s;
    }

    /** Mã đài hiển thị (XSCT…), hoặc null nếu chưa có trong bảng. */
    public static String code(String name) {
        return CODES.get(name);
    }
}
