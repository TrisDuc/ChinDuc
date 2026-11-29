package com.xoso.chinduc.xosochinduc.data.minhngoc;

import com.xoso.chinduc.xosochinduc.model.Prize;
import com.xoso.chinduc.xosochinduc.model.PrizeRow;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser chuyển raw JavaScript response của Minh Ngọc thành DTO chuẩn của project.
 *
 * <p>Response là jQuery append chứa HTML table. Không thực thi JS — chỉ trích chuỗi HTML
 * rồi đọc các ô class {@code giaidb}, {@code giai1} … {@code giai8}.
 *
 * <p>Thứ tự giải trả về khớp với {@link com.xoso.chinduc.xosochinduc.data.SampleResultProvider}:
 * <ul>
 *   <li>Miền Bắc: ĐB → G1 → G2 → G3 → G4 → G5 → G6 → G7</li>
 *   <li>Trung/Nam: G8 → G7 → G6 → G5 → G4 → G3 → G2 → G1 → ĐB</li>
 * </ul>
 *
 * <p>Số trúng luôn là {@code String} (giữ số 0 đứng đầu). Không chuyển sang số nguyên.
 */
public final class MinhNgocLotteryParser {

    private static final DateTimeFormatter DATE_DISPLAY = DateTimeFormatter.ofPattern("d/M/yyyy");

    /** Class CSS → mã giải nội bộ. */
    private static final Map<String, String> CLASS_TO_CODE = Map.of(
            "giaidb", "DB",
            "giai1", "G1",
            "giai2", "G2",
            "giai3", "G3",
            "giai4", "G4",
            "giai5", "G5",
            "giai6", "G6",
            "giai7", "G7",
            "giai8", "G8"
    );

    /** Tên hiển thị theo mã (khớp SampleResultProvider). */
    private static final Map<String, String> CODE_TO_NAME = Map.of(
            "DB", "Giải Đặc biệt",
            "G1", "Giải nhất",
            "G2", "Giải nhì",
            "G3", "Giải ba",
            "G4", "Giải tư",
            "G5", "Giải năm",
            "G6", "Giải sáu",
            "G7", "Giải bảy",
            "G8", "Giải tám"
    );

    /** Thứ tự prize list miền Bắc. */
    private static final List<String> MB_ORDER = List.of("DB", "G1", "G2", "G3", "G4", "G5", "G6", "G7");

    /** Thứ tự prize row miền Trung/Nam (G8 → ĐB). */
    private static final List<String> MULTI_ORDER = List.of("G8", "G7", "G6", "G5", "G4", "G3", "G2", "G1", "DB");

    /**
     * Trích chuỗi JS trong append('...').
     *
     * Dạng cũ "(?:escape|[^'])*" (một nhóm lặp có nhánh "|") khiến java.util.regex đệ quy một tầng
     * stack cho MỖI ký tự khớp: response dài vài KB là đủ gây StackOverflowError (đã tái hiện: ~4 KB).
     * Dạng "unrolled" dưới đây lặp bằng vòng lặp possessive trên lớp ký tự và chỉ lặp nhóm cho mỗi
     * cặp escape, nên độ sâu stack không phụ thuộc độ dài response. Cũng xử lý đúng backslash đã escape
     * đứng ngay trước dấu nháy đóng.
     */
    private static final Pattern APPEND_HTML = Pattern.compile(
            "\\.append\\('([^'\\\\]*+(?:\\\\.[^'\\\\]*+)*+)'\\)", Pattern.DOTALL);

    private static final Pattern PRIZE_CELL = Pattern.compile(
            "class=\"(giaidb|giai[1-8])\"[^>]*>\\s*([^<]*?)\\s*</td>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Pattern DATE_CELL = Pattern.compile(
            "class=\"ngay\"[^>]*>\\s*(?:Ng&agrave;y:|Ngày:)\\s*(\\d{1,2}/\\d{1,2}/\\d{4})",
            Pattern.CASE_INSENSITIVE);

    /** Fallback: ngày nằm trong tiêu đề "KQXS Tây Ninh 12/11/2026" (miền Nam/Trung, ô "ngay" chứa "Loại vé"). */
    private static final Pattern TITLE_DATE = Pattern.compile(
            "class=\"title\"[^>]*>\\s*KQXS\\b[^<]*?(\\d{1,2}/\\d{1,2}/\\d{4})",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern TITLE = Pattern.compile(
            "class=\"title\"[^>]*>\\s*KQXS\\s+([^<]+?)\\s*<",
            Pattern.CASE_INSENSITIVE);

    private MinhNgocLotteryParser() {
    }

    /** Kết quả parse một response: ngày quay (null nếu response không có ô ngày) và các giải có số (rỗng nếu chưa có). */
    public record Parsed(LocalDate drawDate, Map<String, List<String>> prizes) {
    }

    /**
     * Parse response MỘT LẦN (tìm khối HTML một lần) → ngày quay + các giải. Provider dùng hàm này thay vì gọi
     * {@link #parseDrawDate} và {@link #parseStationPrizes} riêng (hai lần quét cùng một chuỗi).
     */
    public static Parsed parse(String rawJs) {
        if (rawJs == null || rawJs.isBlank()) {
            return new Parsed(null, Map.of());
        }
        String html = firstResultsHtml(rawJs);
        if (html == null) {
            return new Parsed(null, Map.of());
        }
        return new Parsed(drawDateOf(html), prizesOf(html));
    }

    /**
     * Parse script miền Bắc → {@code List<Prize>} đúng thứ tự project.
     *
     * @return list rỗng nếu không tìm thấy bảng kết quả hợp lệ
     */
    public static List<Prize> parseMienBac(String rawJs) {
        return toMienBacPrizes(extractPrizes(rawJs));
    }

    /** Như {@link #parseMienBac(String)} nhưng từ map đã parse (mã giải → số). */
    public static List<Prize> toMienBacPrizes(Map<String, List<String>> byCode) {
        if (byCode.isEmpty()) {
            return List.of();
        }
        List<Prize> out = new ArrayList<>(MB_ORDER.size());
        for (String code : MB_ORDER) {
            List<String> nums = byCode.getOrDefault(code, List.of());
            out.add(new Prize(CODE_TO_NAME.get(code), nums));
        }
        return out;
    }

    /**
     * Parse script một đài → map mã giải → danh sách số (dùng nội bộ khi ghép nhiều đài).
     */
    public static Map<String, List<String>> parseStationPrizes(String rawJs) {
        return extractPrizes(rawJs);
    }

    /**
     * Ghép nhiều đài thành {@code List<PrizeRow>} đúng thứ tự MULTI_ORDER.
     *
     * @param stationPrizeMaps danh sách map (mã giải → số) theo đúng thứ tự {@code stations}
     */
    public static List<PrizeRow> toPrizeRows(List<Map<String, List<String>>> stationPrizeMaps) {
        if (stationPrizeMaps == null || stationPrizeMaps.isEmpty()) {
            return List.of();
        }
        List<PrizeRow> rows = new ArrayList<>(MULTI_ORDER.size());
        for (String code : MULTI_ORDER) {
            List<List<String>> byStation = new ArrayList<>(stationPrizeMaps.size());
            for (Map<String, List<String>> station : stationPrizeMaps) {
                byStation.add(station.getOrDefault(code, List.of()));
            }
            rows.add(new PrizeRow(CODE_TO_NAME.get(code), byStation));
        }
        return rows;
    }

    /**
     * Đọc ngày quay từ HTML (ô class="ngay"). Trả null nếu không tìm thấy hoặc parse lỗi.
     */
    public static LocalDate parseDrawDate(String rawJs) {
        String html = firstResultsHtml(rawJs);
        return html == null ? null : drawDateOf(html);
    }

    private static LocalDate drawDateOf(String html) {
        LocalDate d = firstDate(DATE_CELL, html);      // miền Bắc: ô "Ngày: dd/MM/yyyy"
        return d != null ? d : firstDate(TITLE_DATE, html); // miền Nam/Trung: tiêu đề
    }

    private static LocalDate firstDate(Pattern p, String html) {
        Matcher m = p.matcher(html);
        if (!m.find()) {
            return null;
        }
        try {
            return LocalDate.parse(m.group(1).trim(), DATE_DISPLAY);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * Đọc tiêu đề "KQXS …" nếu có.
     */
    public static String parseTitle(String rawJs) {
        String html = firstResultsHtml(rawJs);
        if (html == null) {
            return null;
        }
        Matcher m = TITLE.matcher(html);
        if (!m.find()) {
            return null;
        }
        return m.group(1).trim();
    }

    /**
     * true nếu response có ít nhất một giải có số (không phải chỉ UI rỗng).
     */
    public static boolean hasAnyResult(String rawJs) {
        return !extractPrizes(rawJs).isEmpty();
    }

    // ------------------------------------------------------------------ internal

    private static Map<String, List<String>> extractPrizes(String rawJs) {
        if (rawJs == null || rawJs.isBlank()) {
            return Map.of();
        }
        String html = firstResultsHtml(rawJs);
        return html == null ? Map.of() : prizesOf(html);
    }

    private static Map<String, List<String>> prizesOf(String html) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        Matcher m = PRIZE_CELL.matcher(html);
        while (m.find()) {
            String cssClass = m.group(1).toLowerCase(Locale.ROOT);
            String code = CLASS_TO_CODE.get(cssClass);
            if (code == null) {
                continue;
            }
            List<String> numbers = splitNumbers(m.group(2));
            if (!numbers.isEmpty()) {
                out.put(code, numbers);
            }
        }
        return out;
    }

    /**
     * Lấy nội dung HTML của append chứa bảng kết quả (có class giaidb hoặc box_kqxs_mini + giai).
     */
    private static String firstResultsHtml(String rawJs) {
        Matcher m = APPEND_HTML.matcher(rawJs);
        while (m.find()) {
            String content = m.group(1)
                    .replace("\\'", "'")
                    .replace("\\\"", "\"")
                    .replace("\\n", "\n")
                    .replace("\\r", "");
            if (content.contains("giaidb") || content.contains("giai1") || content.contains("box_kqxs_mini")) {
                // Ưu tiên append thực sự có số
                if (content.contains("giaidb") || content.contains("class=\"giai")) {
                    return content;
                }
            }
        }
        return null;
    }

    /**
     * "38938 - 92201" / "008 - 982 - 851" / "47" → list string, giữ nguyên leading zero.
     * Bỏ qua token rỗng hoặc không phải chữ số.
     */
    static List<String> splitNumbers(String cellText) {
        if (cellText == null || cellText.isBlank()) {
            return List.of();
        }
        // Bỏ HTML entity còn sót, khoảng trắng thừa
        String cleaned = cellText
                .replace("&nbsp;", " ")
                .replace('\u00a0', ' ')
                .trim();
        if (cleaned.isEmpty()) {
            return List.of();
        }
        // Một số trang dùng dấu "–" hoặc nhiều khoảng trắng
        String[] parts = cleaned.split("\\s*[-–—]\\s*|\\s+");
        List<String> nums = new ArrayList<>(parts.length);
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty()) {
                continue;
            }
            // Chỉ nhận chuỗi toàn chữ số (giữ leading zero)
            if (t.chars().allMatch(Character::isDigit)) {
                nums.add(t);
            }
        }
        return nums.isEmpty() ? List.of() : Collections.unmodifiableList(nums);
    }
}
