package com.xoso.chinduc.xosochinduc.schedule;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

import static java.time.DayOfWeek.*;

public class WeekdayStationSchedule {

    private static final Map<DayOfWeek, List<String>> MIEN_TRUNG = Map.of(
            MONDAY,    List.of("Huế", "Phú Yên"),
            TUESDAY,   List.of("Đắk Lắk", "Quảng Nam"),
            WEDNESDAY, List.of("Đà Nẵng", "Khánh Hòa"),
            THURSDAY,  List.of("Bình Định", "Quảng Trị", "Quảng Bình"),
            FRIDAY,    List.of("Gia Lai", "Ninh Thuận"),
            SATURDAY,  List.of("Đà Nẵng", "Quảng Ngãi", "Đắk Nông"),
            SUNDAY, List.of("Khánh Hòa", "Kon Tum", "Huế")
    );

    private static final Map<DayOfWeek, List<String>> MIEN_NAM = Map.of(
            MONDAY,    List.of("TP.HCM", "Đồng Tháp", "Cà Mau"),
            TUESDAY,   List.of("Bến Tre", "Vũng Tàu", "Bạc Liêu"),
            WEDNESDAY, List.of("Đồng Nai", "Cần Thơ", "Sóc Trăng"),
            THURSDAY,  List.of("Tây Ninh", "An Giang", "Bình Thuận"),
            FRIDAY,    List.of("Vĩnh Long", "Bình Dương", "Trà Vinh"),
            SATURDAY,  List.of("TP.HCM", "Long An", "Bình Phước", "Hậu Giang"),
            SUNDAY, List.of("Tiền Giang", "Kiên Giang", "Đà Lạt")
    );

    private WeekdayStationSchedule() {
    }

    public static List<String> mienTrungStations(DayOfWeek day) {
        return lookup(MIEN_TRUNG, day, "Miền Trung");
    }

    public static List<String> mienNamStations(DayOfWeek day) {
        return lookup(MIEN_NAM, day, "Miền Nam");
    }

    private static List<String> lookup(Map<DayOfWeek, List<String>> table, DayOfWeek day, String regionLabel) {
        return table.get(day);
    }
}
