package com.xoso.chinduc.xosochinduc.data.minhngoc;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Kiểm tra TỪNG GIẢI đã có kết quả hợp lệ chưa. Minh Ngọc cho ra kết quả từng giải một (ô chưa quay là ô trống hoặc chỉ có
 * hiệu ứng), nên "gọi API thành công" không có nghĩa là giải nào cũng có số. Một giải chỉ hợp lệ khi có ĐÚNG số lượng dãy
 * số theo thể lệ và mỗi dãy gồm đúng số chữ số của giải đó (chỉ chữ số — số 0 đầu được giữ vì là String).
 */
public final class PrizeCompleteness {

    private record Spec(int count, int length) {
    }

    /** Miền Bắc (27 dãy): ĐB 1×5 số, G1 1×5, G2 2×5, G3 6×5, G4 4×4, G5 6×4, G6 3×3, G7 4×2. */
    private static final Map<String, Spec> MIEN_BAC = specs(
            "DB", 1, 5, "G1", 1, 5, "G2", 2, 5, "G3", 6, 5, "G4", 4, 4, "G5", 6, 4, "G6", 3, 3, "G7", 4, 2);

    /** Miền Trung / Nam, mỗi đài (18 dãy): G8 1×2, G7 1×3, G6 3×4, G5 1×4, G4 7×5, G3 2×5, G2 1×5, G1 1×5, ĐB 1×6. */
    private static final Map<String, Spec> STATION = specs(
            "G8", 1, 2, "G7", 1, 3, "G6", 3, 4, "G5", 1, 4, "G4", 7, 5, "G3", 2, 5, "G2", 1, 5, "G1", 1, 5, "DB", 1, 6);

    private PrizeCompleteness() {
    }

    private static Map<String, Spec> specs(Object... flat) {
        Map<String, Spec> m = new LinkedHashMap<>();
        for (int i = 0; i < flat.length; i += 3) {
            m.put((String) flat[i], new Spec((Integer) flat[i + 1], (Integer) flat[i + 2]));
        }
        return m;
    }

    /** Mã các giải của một loại bảng (miền Bắc hoặc một đài Trung/Nam). */
    public static Set<String> codes(boolean mienBac) {
        return (mienBac ? MIEN_BAC : STATION).keySet();
    }

    /** Giải {@code code} có đủ và đúng định dạng chưa. Giải null/rỗng/thiếu số/sai độ dài/có ký tự lạ → false. */
    public static boolean isValidPrize(boolean mienBac, String code, List<String> numbers) {
        Spec spec = (mienBac ? MIEN_BAC : STATION).get(code);
        if (spec == null || numbers == null || numbers.size() != spec.count()) {
            return false;
        }
        for (String n : numbers) {
            if (n == null || n.length() != spec.length() || !isAsciiDigits(n)) {
                return false;
            }
        }
        return true;
    }

    /** Mọi giải của miền Bắc đều hợp lệ. */
    public static boolean isMienBacComplete(Map<String, List<String>> prizes) {
        return allValid(prizes, true);
    }

    /** Mọi giải của một đài Trung/Nam đều hợp lệ. */
    public static boolean isStationComplete(Map<String, List<String>> prizes) {
        return allValid(prizes, false);
    }

    private static boolean allValid(Map<String, List<String>> prizes, boolean mienBac) {
        if (prizes == null) {
            return false;
        }
        for (String code : codes(mienBac)) {
            if (!isValidPrize(mienBac, code, prizes.get(code))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return !s.isEmpty();
    }
}
