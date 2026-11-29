package com.xoso.chinduc.xosochinduc.data;

import com.xoso.chinduc.xosochinduc.model.DienToanResult;
import com.xoso.chinduc.xosochinduc.model.Prize;
import com.xoso.chinduc.xosochinduc.model.PrizeRow;
import com.xoso.chinduc.xosochinduc.schedule.DienToanGame;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Dữ liệu MẪU (DEMO) để xem thử giao diện trước khi có nguồn kết quả thật —
 * KHÔNG phải kết quả xổ số thật. Thay bằng một implementation gọi nguồn
 * dữ liệu thật trước khi deploy lên production (xem {@link LotteryResultProvider}).
 *
 * Số được sinh XÁC ĐỊNH từ (ngày, đài, mã giải, số thứ tự trong giải): chạy lại bao nhiêu lần cũng ra cùng
 * kết quả, và cùng một đài trong cùng một ngày luôn ra cùng số dù được yêu cầu riêng lẻ hay cùng các đài khác.
 * Mỗi số được lưu dạng chuỗi, đủ độ dài theo giải (giữ số 0 đứng đầu).
 */
public class SampleResultProvider implements LotteryResultProvider {

    private static final DateTimeFormatter UPDATED = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /** Mỗi giải: tên, mã giải, số lượng số, số chữ số — miền Trung/Nam (G8…ĐB). */
    private static final Object[][] MULTI_PRIZES = {
            {"Giải tám", "G8", 1, 2},
            {"Giải bảy", "G7", 1, 3},
            {"Giải sáu", "G6", 3, 4},
            {"Giải năm", "G5", 1, 4},
            {"Giải tư", "G4", 7, 5},
            {"Giải ba", "G3", 2, 5},
            {"Giải nhì", "G2", 1, 5},
            {"Giải nhất", "G1", 1, 5},
            {"Giải Đặc biệt", "DB", 1, 6}
    };

    /** Miền Bắc (ĐB…G7). */
    private static final Object[][] MB_PRIZES = {
            {"Giải Đặc biệt", "DB", 1, 5},
            {"Giải nhất", "G1", 1, 5},
            {"Giải nhì", "G2", 2, 5},
            {"Giải ba", "G3", 6, 5},
            {"Giải tư", "G4", 4, 4},
            {"Giải năm", "G5", 6, 4},
            {"Giải sáu", "G6", 3, 3},
            {"Giải bảy", "G7", 4, 2}
    };

    @Override
    public List<Prize> getMienBac(LocalDate date) {
        List<Prize> out = new ArrayList<>();
        for (Object[] p : MB_PRIZES) {
            out.add(new Prize((String) p[0], numbers(date, "MB", (String) p[1], (int) p[2], (int) p[3])));
        }
        return out;
    }

    @Override
    public List<PrizeRow> getMienTrung(LocalDate date, List<String> stations) {
        return rows(date, stations);
    }

    @Override
    public List<PrizeRow> getMienNam(LocalDate date, List<String> stations) {
        return rows(date, stations);
    }

    @Override
    public String getStatus(LocalDate date, String regionCode) {
        return "COMPLETED";
    }

    @Override
    public String getUpdatedAtDisplay(LocalDate date, String regionCode) {
        // Giờ quay thưởng thường gặp: miền Nam 16:15, miền Trung 17:15, miền Bắc 18:15 — cập nhật sau 20 phút.
        String time = switch (regionCode) {
            case "MN" -> "16:35";
            case "MT" -> "17:35";
            default -> "18:35";
        };
        return date.format(UPDATED) + " " + time;
    }

    @Override
    public boolean isDemo() {
        return true;
    }

    @Override
    public String getTicketCode(LocalDate date, String stationName) {
        int nth = (date.getDayOfMonth() - 1) / 7 + 1;           // thứ này là lần thứ mấy trong tháng
        int month = date.getMonthValue();
        boolean monthFirst = (stableHash(stationName) & 1L) == 1L;   // mỗi đài giữ một kiểu ghi cố định
        return monthFirst ? month + "K" + nth : "K" + nth + "T" + month;
    }

    /**
     * Xem thử animation "đang chờ kết quả": chạy với -Dxoso.demo.pending=mega-6x45,1-2-3 (slug game, cách nhau dấu phẩy) —
     * các game đó trả null (chưa có kết quả), generator sẽ hiện GIF chờ ở NGÀY MỚI NHẤT. Không đặt cờ = hành vi cũ.
     */
    private static final Set<String> DEMO_PENDING = Set.of(System.getProperty("xoso.demo.pending", "-").split(","));

    @Override
    public DienToanResult getDienToan(DienToanGame game, LocalDate date) {
        if (DEMO_PENDING.contains(game.getSlug())) {
            return null;
        }
        String key = "DT|" + game.getSlug();
        return switch (game) {
            case ONE_TWO_THREE -> DienToanResult.ofBalls(null,
                    List.of(digits(date, key, "A", 1), digits(date, key, "B", 2), digits(date, key, "C", 3)), null);
            case THAN_TAI_4 -> DienToanResult.ofBalls(null, List.of(digits(date, key, "A", 4)), null);
            case SIX_36 -> DienToanResult.ofBalls(null, List.of(sortedPicks(date, key, 6, 36)), null);
            case MEGA_645 -> DienToanResult.ofBalls(null, List.of(sortedPicks(date, key, 6, 45)), null);
            case POWER_655 -> {
                List<String> seven = picks(date, key, 7, 55);          // 6 số chính (xếp tăng dần) + 1 bi phụ
                List<String> main = new ArrayList<>(seven.subList(0, 6));
                Collections.sort(main);
                yield DienToanResult.ofBalls(null, List.of(main), seven.get(6));
            }
            // Cơ cấu giải Max 4D dưới đây chỉ là DEMO để dựng giao diện — đối chiếu với nguồn thật trước khi dùng.
            case MAX_4D -> DienToanResult.ofPrizes(null, List.of(
                    new Prize("Giải Nhất", numbers(date, key, "G1", 1, 4)),
                    new Prize("Giải Nhì", numbers(date, key, "G2", 2, 4)),
                    new Prize("Giải Ba", numbers(date, key, "G3", 3, 4)),
                    new Prize("Giải Khuyến khích", numbers(date, key, "KK", 1, 4))));
        };
    }

    // ------------------------------------------------------------------ sinh số

    /** {@code count} chữ số rời (mỗi phần tử một chữ số), sinh xác định từ (ngày, game, nhãn). */
    private static List<String> digits(LocalDate date, String key, String tag, int count) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Random rnd = new Random(stableHash(date + "|" + key + "|" + tag + "|" + i));
            out.add(String.valueOf(rnd.nextInt(10)));
        }
        return out;
    }

    /** {@code count} số KHÁC NHAU trong 1..max, mỗi số 2 chữ số (05, 17…), giữ nguyên thứ tự bốc. */
    private static List<String> picks(LocalDate date, String key, int count, int max) {
        Set<String> picked = new LinkedHashSet<>();
        for (int i = 0; picked.size() < count; i++) {
            Random rnd = new Random(stableHash(date + "|" + key + "|P|" + i));
            picked.add(String.format("%02d", rnd.nextInt(max) + 1));
        }
        return List.copyOf(picked);
    }

    /** Như {@link #picks} nhưng xếp tăng dần — cách Mega 6/45 và 6X36 công bố bộ số. */
    private static List<String> sortedPicks(LocalDate date, String key, int count, int max) {
        List<String> out = new ArrayList<>(picks(date, key, count, max));
        Collections.sort(out);
        return out;
    }

    private List<PrizeRow> rows(LocalDate date, List<String> stations) {
        List<PrizeRow> out = new ArrayList<>();
        for (Object[] p : MULTI_PRIZES) {
            List<List<String>> byStation = new ArrayList<>();
            for (String station : stations) {
                byStation.add(numbers(date, station, (String) p[1], (int) p[2], (int) p[3]));
            }
            out.add(new PrizeRow((String) p[0], byStation));
        }
        return out;
    }

    /** {@code count} số KHÁC NHAU, mỗi số đúng {@code digits} chữ số (có thể bắt đầu bằng 0). */
    private static List<String> numbers(LocalDate date, String station, String prizeCode, int count, int digits) {
        long bound = 1;
        for (int i = 0; i < digits; i++) {
            bound *= 10;
        }
        Set<String> picked = new LinkedHashSet<>();
        for (int i = 0; picked.size() < count; i++) {
            Random rnd = new Random(stableHash(date + "|" + station + "|" + prizeCode + "|" + i));
            picked.add(String.format("%0" + digits + "d", rnd.nextLong(bound)));
        }
        return List.copyOf(picked);
    }

    /** FNV-1a 64 bit trên UTF-8 — ổn định giữa các lần chạy và giữa các JVM (khác String.hashCode ở độ dài). */
    private static long stableHash(String s) {
        long h = 0xcbf29ce484222325L;
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            h ^= (b & 0xff);
            h *= 0x100000001b3L;
        }
        return h;
    }
}
