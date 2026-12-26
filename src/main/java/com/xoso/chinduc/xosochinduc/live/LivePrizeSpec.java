package com.xoso.chinduc.xosochinduc.live;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Đặc tả từng slot số cho luồng tường thuật trực tiếp (hỗ trợ giải đang quay dở chưa đủ lô).
 *
 * <p>Giữ nguyên thể lệ khớp 100% với {@link com.xoso.chinduc.xosochinduc.data.minhngoc.PrizeCompleteness}:
 * <ul>
 *   <li>Miền Bắc (27 slot): G1(1×5), G2(2×5), G3(6×5), G4(4×4), G5(6×4), G6(3×3), G7(4×2), DB(1×5).</li>
 *   <li>Miền Trung / Nam (18 slot/đài): G8(1×2), G7(1×3), G6(3×4), G5(1×4), G4(7×5), G3(2×5), G2(1×5), G1(1×5), DB(1×6).</li>
 * </ul>
 * Mọi chữ số đều được lưu dưới dạng {@code String} để bảo toàn số 0 đứng đầu.
 */
public final class LivePrizeSpec {

    public record Spec(String code, String name, int count, int length) {
    }

    /** Thứ tự quay thưởng thực tế của Miền Bắc: G1 → G2 → G3 → G4 → G5 → G6 → G7 → DB. */
    private static final List<String> MB_DRAW_ORDER = List.of("G1", "G2", "G3", "G4", "G5", "G6", "G7", "DB");
    /** Thứ tự hiển thị bảng Miền Bắc: DB → G1 → G2 → G3 → G4 → G5 → G6 → G7. */
    private static final List<String> MB_DISPLAY_ORDER = List.of("DB", "G1", "G2", "G3", "G4", "G5", "G6", "G7");
    /** Thứ tự quay và hiển thị Miền Trung / Miền Nam: G8 → G7 → G6 → G5 → G4 → G3 → G2 → G1 → DB. */
    private static final List<String> MULTI_ORDER = List.of("G8", "G7", "G6", "G5", "G4", "G3", "G2", "G1", "DB");

    private static final Map<String, Spec> MIEN_BAC = build(
            new Spec("DB", "Giải Đặc biệt", 1, 5),
            new Spec("G1", "Giải nhất", 1, 5),
            new Spec("G2", "Giải nhì", 2, 5),
            new Spec("G3", "Giải ba", 6, 5),
            new Spec("G4", "Giải tư", 4, 4),
            new Spec("G5", "Giải năm", 6, 4),
            new Spec("G6", "Giải sáu", 3, 3),
            new Spec("G7", "Giải bảy", 4, 2)
    );

    private static final Map<String, Spec> STATION = build(
            new Spec("G8", "Giải tám", 1, 2),
            new Spec("G7", "Giải bảy", 1, 3),
            new Spec("G6", "Giải sáu", 3, 4),
            new Spec("G5", "Giải năm", 1, 4),
            new Spec("G4", "Giải tư", 7, 5),
            new Spec("G3", "Giải ba", 2, 5),
            new Spec("G2", "Giải nhì", 1, 5),
            new Spec("G1", "Giải nhất", 1, 5),
            new Spec("DB", "Giải Đặc biệt", 1, 6)
    );

    private LivePrizeSpec() {
    }

    private static Map<String, Spec> build(Spec... list) {
        Map<String, Spec> map = new LinkedHashMap<>();
        for (Spec s : list) {
            map.put(s.code(), s);
        }
        return Collections.unmodifiableMap(map);
    }

    public static boolean isMienBac(String region) {
        return "MB".equalsIgnoreCase(region);
    }

    public static Spec specOf(boolean mienBac, String code) {
        return (mienBac ? MIEN_BAC : STATION).get(code);
    }

    public static Set<String> codes(boolean mienBac) {
        return (mienBac ? MIEN_BAC : STATION).keySet();
    }

    public static List<String> drawOrder(boolean mienBac) {
        return mienBac ? MB_DRAW_ORDER : MULTI_ORDER;
    }

    public static List<String> displayOrder(boolean mienBac) {
        return mienBac ? MB_DISPLAY_ORDER : MULTI_ORDER;
    }

    public static int slotCount(boolean mienBac, String code) {
        Spec s = specOf(mienBac, code);
        return s == null ? 0 : s.count();
    }

    public static int digitLength(boolean mienBac, String code) {
        Spec s = specOf(mienBac, code);
        return s == null ? 0 : s.length();
    }

    public static int totalSlotsPerStation(boolean mienBac) {
        return mienBac ? 27 : 18;
    }

    /** Kiểm tra MỘT slot lẻ có hợp lệ (đúng độ dài, toàn chữ số ASCII 0-9, bảo toàn số 0 đầu). */
    public static boolean isValidSlot(boolean mienBac, String code, String value) {
        Spec spec = specOf(mienBac, code);
        if (spec == null || value == null || value.length() != spec.length()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * Chuẩn hóa danh sách thô của 1 giải thành danh sách cố định {@code spec.count()} phần tử.
     * Mỗi phần tử là chuỗi số hợp lệ hoặc {@code null} nếu slot chưa quay / không hợp lệ.
     *
     * <p>Ví dụ với G6 (3 số 4 chữ số): đầu vào {@code ["4812"]} → {@code ["4812", null, null]}.
     * Nếu nguồn trả dư phần tử thì bỏ phần dư ngoài {@code spec.count()}; phần tử sai độ dài hoặc
     * chứa ký tự không phải chữ số sẽ bị đổi thành {@code null}.
     */
    public static List<String> normalizeSlots(boolean mienBac, String code, List<String> raw) {
        Spec spec = specOf(mienBac, code);
        if (spec == null) {
            return List.of();
        }
        List<String> slots = new ArrayList<>(spec.count());
        for (int i = 0; i < spec.count(); i++) {
            String candidate = (raw != null && i < raw.size()) ? raw.get(i) : null;
            if (candidate != null) {
                candidate = candidate.trim();
            }
            slots.add(isValidSlot(mienBac, code, candidate) ? candidate : null);
        }
        return slots;
    }

    /** Tạo mảng slot toàn null cho một giải chưa có số nào. */
    public static List<String> emptySlots(boolean mienBac, String code) {
        return normalizeSlots(mienBac, code, null);
    }

    /** Kiểm tra một giải đã đủ 100% số hợp lệ chưa (không còn slot null). */
    public static boolean isPrizeComplete(boolean mienBac, String code, List<String> slots) {
        Spec spec = specOf(mienBac, code);
        if (spec == null || slots == null || slots.size() != spec.count()) {
            return false;
        }
        for (String v : slots) {
            if (!isValidSlot(mienBac, code, v)) {
                return false;
            }
        }
        return true;
    }

    /** Đếm số slot đã có số hợp lệ trong danh sách slot của một giải. */
    public static int countFilled(boolean mienBac, String code, List<String> slots) {
        if (slots == null) {
            return 0;
        }
        int filled = 0;
        for (String v : slots) {
            if (isValidSlot(mienBac, code, v)) {
                filled++;
            }
        }
        return filled;
    }

    /** Giờ bắt đầu mở thưởng hiển thị cho từng miền. */
    public static String drawStartTime(String region) {
        return switch (region == null ? "" : region.toUpperCase()) {
            case "MN" -> "16:15";
            case "MT" -> "17:15";
            case "MB" -> "18:15";
            default -> "";
        };
    }
}
