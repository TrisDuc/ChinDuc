package com.xoso.chinduc.xosochinduc.render;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import com.xoso.chinduc.xosochinduc.data.LotteryResultProvider;
import com.xoso.chinduc.xosochinduc.data.SampleResultProvider;
import com.xoso.chinduc.xosochinduc.model.DienToanResult;
import com.xoso.chinduc.xosochinduc.model.Prize;
import com.xoso.chinduc.xosochinduc.model.PrizeRow;
import com.xoso.chinduc.xosochinduc.render.SiteCalendar.Region;
import com.xoso.chinduc.xosochinduc.schedule.DienToanGame;
import com.xoso.chinduc.xosochinduc.schedule.DienToanSchedule;
import com.xoso.chinduc.xosochinduc.schedule.StationCatalog;
import com.xoso.chinduc.xosochinduc.schedule.WeekdayStationSchedule;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;


/**
 * Render các trang (index, xsmb, xsmt, xsmn và từng đài) thành HTML tĩnh và ghi ra
 * thư mục output/, sẵn sàng để một host tĩnh (S3 + CloudFront, GitHub Pages, Netlify…)
 * phục vụ trực tiếp.
 *
 * Chạy độc lập — KHÔNG cần Spring context — để dùng được trong GitHub
 * Actions hoặc bất kỳ cronjob hệ thống nào mà không phải khởi động một
 * web server chỉ để sinh vài file HTML. Vì vậy các template dùng biến
 * "basePath" nối chuỗi thay vì cú pháp th:href="@{...}" (link URL
 * expression của Thymeleaf đòi hỏi IWebContext, tức phải chạy trong
 * Spring/Servlet — xem ghi chú ở đầu fragments/layout.html).
 *
 * Mỗi lần chạy chỉ xử lý MỘT ngày tham chiếu (tham số của {@link #generate}, mặc định "hôm nay" giờ Asia/Ho_Chi_Minh).
 * Dữ liệu chỉ lấy đúng ngày đó (và, riêng trang chi tiết một đài, 3 tuần trước cùng thứ); không bao giờ lùi ngày
 * để thay thế một ngày thiếu dữ liệu. Các trang sinh ra:
 *
 *   TRANG CỦA NGÀY THAM CHIẾU (đường dẫn cố định theo ngày — không bị ghi đè bởi ngày khác)
 *     ngay/yyyy/MM/dd/index.html                  trang chủ của ngày: ba miền + chọn đài
 *     xsmb/yyyy/MM/dd/index.html                  miền Bắc của ngày (một bảng)
 *     xsmt|xsmn/yyyy/MM/dd/index.html            một bảng tổng hợp các đài miền Trung/Nam mở thưởng trong ngày
 *     xsmt|xsmn/<slug-dai>/yyyy/MM/dd/index.html từng đài mở thưởng trong ngày (4 bảng: ngày đó + 3 tuần trước cùng thứ)
 *     dien-toan/<slug-game>/yyyy/MM/dd/index.html  một game điện toán: các kỳ quay trong 7 ngày kết thúc ở ngày đó
 *
 *   TRANG MỚI NHẤT (đường dẫn cố định; ngày tham chiếu được coi là ngày mới nhất)
 *     index.html, xsmb/index.html, xsmt/index.html, xsmn/index.html
 *     xsmt|xsmn/<slug-dai>/index.html, dien-toan/<slug-game>/index.html
 *
 * Lịch, thanh tuần và danh sách chọn đài vẫn trỏ tới các trang theo ngày của {@value #NAV_WINDOW_DAYS} ngày gần nhất:
 * những trang đó do các lần chạy trước (mỗi ngày một lần) tạo ra và nằm sẵn trong thư mục output / bucket; lần chạy này
 * KHÔNG sinh lại chúng. Ngày chưa từng được chạy sẽ rơi vào 404.html.
 *
 * Mọi liên kết giữa các trang đi qua {@link SiteCalendar}: không bao giờ trỏ tới file chưa được sinh.
 *
 * Dữ liệu đưa vào template theo "hợp đồng" ở đầu fragments/results.html:
 *  mb, mt, mn (view-model dạng Map), schedule, picker, weekNav, calendar, generatedAtDisplay…
 */
public class StaticSiteMinhNgocGenerator {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE_DISPLAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DATE_SHORT = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter GENERATED_AT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter ARCHIVE_DIR = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    // Chỉ số = DayOfWeek.getValue() - 1 (Thứ Hai = 0 … Chủ Nhật = 6).
    private static final String[] WEEKDAY_VI = {
            "Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy", "Chủ Nhật"
    };
    // Đài phát hành XSMB theo thứ trong tuần — hãy đối chiếu lại với nguồn của bạn.
    private static final String[] MB_ISSUER = {
            "Hà Nội", "Quảng Ninh", "Bắc Ninh", "Hà Nội", "Hải Phòng", "Nam Định", "Thái Bình"
    };

    /**
     * Cửa sổ ngày dùng cho ĐIỀU HƯỚNG (lịch, thanh tuần, chọn đài): ngày tham chiếu và 27 ngày trước.
     * Chỉ để tính đích liên kết — lần chạy này KHÔNG sinh trang cho các ngày trong cửa sổ, chỉ cho ngày tham chiếu.
     */
    public static final int NAV_WINDOW_DAYS = 28;

    /** Số bảng trên trang một đài: ngày đang xem + cùng thứ của 3 tuần trước (date.minusWeeks(0..3)). */
    private static final int COMPARE_TABLES = 4;

    /** Thư mục gốc của các trang điện toán. */
    private static final String DIEN_TOAN_DIR = "dien-toan";

    /** Trang một game điện toán gom các kỳ quay trong bấy nhiêu ngày (tính cả ngày đang xem). */
    private static final int DIEN_TOAN_WINDOW_DAYS = 7;

    /** Giờ tường thuật hiển thị ở đầu khối điện toán. */
    private static final String DIEN_TOAN_DRAW_TIME = "18:05";

    /** Thứ tự hiển thị các giải trong bảng (Đặc biệt trước, như hợp đồng trong results.html). */
    private static final List<String> PRIZE_ORDER = List.of("DB", "G1", "G2", "G3", "G4", "G5", "G6", "G7", "G8");
    /** Phần tên sau chữ "Giải " (viết thường) → mã giải mà template và app.js dùng. */
    private static final Map<String, String> PRIZE_CODES = Map.of(
            "đặc biệt", "DB", "nhất", "G1", "nhì", "G2", "ba", "G3", "tư", "G4",
            "năm", "G5", "sáu", "G6", "bảy", "G7", "tám", "G8");

    private final TemplateEngine engine;
    private final LotteryResultProvider provider;
    private final Path outputDir;
    private final Path staticDir;
    /** Domain công khai (không có "/" cuối) cho canonical và robots.txt; null = không in canonical / không ghi robots.txt. */
    private final String siteBaseUrl;


    /** Domain lấy từ biến môi trường SITE_BASE_URL (không đặt thì tắt các chức năng SEO cần domain). */
    public StaticSiteMinhNgocGenerator(LotteryResultProvider provider, Path outputDir, Path staticDir) {
        this(provider, outputDir, staticDir, SiteUrls.normalizeBase(System.getenv("SITE_BASE_URL")));
    }

    public StaticSiteMinhNgocGenerator(LotteryResultProvider provider, Path outputDir, Path staticDir,
                                       String siteBaseUrl) {
        this.provider = provider;
        this.outputDir = outputDir;
        this.staticDir = staticDir;
        this.siteBaseUrl = SiteUrls.normalizeBase(siteBaseUrl);
        this.engine = buildEngine();
    }

    private TemplateEngine buildEngine() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(false);
        TemplateEngine templateEngine = new TemplateEngine();
        templateEngine.setTemplateResolver(resolver);
        return templateEngine;
    }

    /** Số file HTML đã ghi trong lần chạy hiện tại (chỉ để báo cáo). */
    private int pagesWritten;

    /** Phạm vi ngày của lần sinh hiện tại — dùng để tìm kỳ gần nhất của từng đài khi dựng danh sách chọn đài. */
    private SiteCalendar calendar;

    /** Khi true (backfill lịch sử), chỉ ghi archivePath, tuyệt đối không ghi đè các trang latest (index.html, xsmb/index.html...). */
    private boolean archiveOnly;

    /**
     * Phạm vi một lần sinh trang. {@link #ALL} là hành vi gốc (chạy local / khởi tạo site). Bốn phạm vi còn lại dành cho
     * Lambda cập nhật theo giờ mở thưởng: mỗi phạm vi chỉ ghi các trang của riêng nó và KHÔNG đụng tới trang khác.
     */
    public enum Scope {
        /** Mọi trang của ngày, 404.html và static assets. */
        ALL,
        /** Miền Nam: trang tổng hợp xsmn + trang từng đài. */
        SOUTH,
        /** Miền Trung: trang tổng hợp xsmt + trang từng đài. */
        CENTRAL,
        /** Miền Bắc: trang xsmb. */
        NORTH,
        /** Trang chủ (tổng hợp ba miền + điện toán) và các trang điện toán. */
        FINALIZE,
        /** CHỈ trang chủ của ngày (không điện toán): dùng khi một miền vừa có thêm kết quả. */
        HOME
    }

    /**
     * Đường dẫn trang theo ngày (lưu trữ) của phạm vi, tương đối so với gốc site, ví dụ
     * {@code xsmn/2026/11/09/index.html}. Là nguồn duy nhất cho đường dẫn này — publisher dùng để kiểm tra và làm đích redirect.
     */
    public static String archivePath(Scope scope, LocalDate date) {
        return switch (scope) {
            case SOUTH -> regionPath("xsmn", date);
            case CENTRAL -> regionPath("xsmt", date);
            case NORTH -> regionPath("xsmb", date);
            case FINALIZE, HOME, ALL -> homePath(date);
        };
    }

    /**
     * Sinh các trang cho MỘT ngày: {@code date}. Đây là ngày tham chiếu duy nhất của lần chạy và được coi là ngày mới nhất,
     * nên các đường dẫn "mới nhất" (index.html, xsmb/index.html, …) được ghi từ ngày này. Không có vòng lặp theo ngày.
     */
    public void generate(LocalDate date) throws IOException {
        generate(date, Scope.ALL);
    }

    /** Như {@link #generate(LocalDate)} nhưng chỉ ghi các trang thuộc {@code scope}. */
    public void generate(LocalDate date, Scope scope) throws IOException {
        generate(date, scope, false);
    }

    /**
     * Như {@link #generate(LocalDate, Scope)}. Khi {@code archiveOnly} = true (ngày quá khứ / backfill) CHỈ ghi các trang
     * theo ngày: tuyệt đối không ghi đè trang "mới nhất" (index.html, xsmb/index.html, trang đài mới nhất...) và không ghi
     * lại 404/static/robots. Đây là hàng rào chống việc chạy lại một ngày cũ làm trang chủ hiển thị ngày cũ.
     */
    public void generate(LocalDate date, Scope scope, boolean archiveOnly) throws IOException {
        this.archiveOnly = archiveOnly;
        try {
            generateInternal(date, scope);
        } finally {
            this.archiveOnly = false;
        }
    }

    private void generateInternal(LocalDate date, Scope scope) throws IOException {
        SiteCalendar cal = new SiteCalendar(date, NAV_WINDOW_DAYS);   // chỉ để điều hướng, xem NAV_WINDOW_DAYS
        this.calendar = cal;
        checkStationSlugs();
        checkDienToanSlugs();
        pagesWritten = 0;
        Map<String, Object> common = commonVars();
        common.put("navLatest", navLatest(date));     // đích 3 liên kết miền trên thanh điều hướng chính (header mọi trang)

        renderDay(cal, date, common, scope);
        if (scope == Scope.ALL  && !archiveOnly) {
            renderLivePage(common, date);
            renderNotFound(common);
            renderPrintSettings(common, date);
            renderInfoPages(common);
            copyStaticAssets();
            writeRobotsTxt();
        }

        System.out.println("Đã tạo " + pagesWritten + " trang tĩnh cho ngày " + date.format(DATE_DISPLAY)
                + " tại " + outputDir.toAbsolutePath());
    }

//    /**
//     * Chỉ sinh các trang lưu trữ theo ngày (ngay/yyyy/MM/dd, xsmb/yyyy/MM/dd, xsmt/..., xsmn/...) cho backfill lịch sử;
//     * KHÔNG ghi đè trang "mới nhất" (index.html, xsmb/index.html...) và KHÔNG ghi lại 404/cai-dat-in/static assets.
//     */
//    public void generateArchiveOnly(LocalDate date) throws IOException {
//        this.archiveOnly = true;
//        try {
//            SiteCalendar cal = new SiteCalendar(date, NAV_WINDOW_DAYS);
//            this.calendar = cal;
//            checkStationSlugs();
//            pagesWritten = 0;
//            Map<String, Object> common = commonVars();
//            common.put("navLatest", Map.of(
//                    "mb", "xsmb/index.html",
//                    "mt", "xsmt/index.html",
//                    "mn", "xsmn/index.html"));
//            renderDay(cal, date, common, Scope.NORTH);
//            renderDay(cal, date, common, Scope.CENTRAL);
//            renderDay(cal, date, common, Scope.SOUTH);
//            renderDay(cal, date, common, Scope.HOME);
//        } finally {
//            this.archiveOnly = false;
//        }
//    }

    // ---------------------------------------------------------------- điều hướng chính

    /**
     * Đích của ba liên kết "Miền Bắc / Miền Trung / Miền Nam" trên thanh điều hướng chính (biến {@code navLatest} của layout.html).
     * Mỗi miền trỏ tới trang kết quả MỚI NHẤT THỰC SỰ CÓ DỮ LIỆU: tính từ {@code reference} lùi dần (tối đa {@value #NAV_WINDOW_DAYS}
     * ngày) tới ngày đầu tiên miền đó có kết quả — hôm nay chưa có thì hôm qua, rồi những ngày trước đó.
     * <ul>
     *   <li>Ngày có dữ liệu là HÔM NAY (giờ Asia/Ho_Chi_Minh): dùng đường dẫn cố định {@code xsmb|xsmt|xsmn/index.html}.</li>
     *   <li>Ngày cũ hơn: dùng đường dẫn theo ngày (vd {@code xsmb/2026/11/30/index.html}) — trang do lần chạy của ngày đó đã sinh ra.
     *       Không dùng đường dẫn cố định vì trang đó đã được lần chạy hôm nay ghi (có thể là trang chờ kết quả).</li>
     *   <li>Không tìm thấy ngày nào trong cửa sổ: giữ đường dẫn cố định mặc định.</li>
     * </ul>
     * Luôn đủ 3 khóa mb / mt / mn (không bao giờ thiếu khóa) để template đọc được cả khi dùng OGNL lẫn SpEL.
     * Chi phí: dữ liệu ngày {@code reference} đã nằm trong cache của provider (renderDay cũng gọi); chỉ khi miền đó chưa có kết quả
     * mới phát sinh thêm request cho các ngày trước (tối đa 1–2 ngày trong thực tế).
     */
    private Map<String, Object> navLatest(LocalDate reference) {
        LocalDate today = LocalDate.now(VN_ZONE);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mb", latestPageWithData("MB", "xsmb", reference, today));
        m.put("mt", latestPageWithData("MT", "xsmt", reference, today));
        m.put("mn", latestPageWithData("MN", "xsmn", reference, today));
        return m;
    }

    private String latestPageWithData(String regionCode, String slug, LocalDate reference, LocalDate today) {
        String fixedLatest = slug + "/index.html";
        for (int back = 0; back < NAV_WINDOW_DAYS; back++) {
            LocalDate d = reference.minusDays(back);
            if (hasRegionData(regionCode, d)) {
                return d.equals(today) ? fixedLatest : regionPath(slug, d);
            }
        }
        return fixedLatest;
    }

    /** Miền {@code regionCode} có ít nhất một kết quả ở ngày {@code d} (cùng nguồn và điều kiện với {@link #regionDay}). */
    private boolean hasRegionData(String regionCode, LocalDate d) {
        List<?> rows;
        if ("MB".equals(regionCode)) {
            rows = provider.getMienBac(d);
        } else {
            Region region = Region.valueOf(regionCode);
            List<String> names = SiteCalendar.stationsOn(region, d);
            rows = region == Region.MT ? provider.getMienTrung(d, names) : provider.getMienNam(d, names);
        }
        return rows != null && !rows.isEmpty();
    }

    // ---------------------------------------------------------------- một ngày

    private void renderDay(SiteCalendar cal, LocalDate d, Map<String, Object> common, Scope scope) throws IOException {
        boolean latest = d.equals(cal.latest());
        boolean everything = scope == Scope.ALL;

        // Chỉ dựng (và chỉ gọi API cho) những miền mà phạm vi này cần. Mỗi miền dựng MỘT lần; trang chủ và trang tổng hợp
        // miền dùng chung view-model (template chỉ đọc). Miền không có dữ liệu ngày d thì để trống — không lấy ngày khác thay.
        boolean homeScope = scope == Scope.FINALIZE || scope == Scope.HOME;
        boolean needMb = everything || scope == Scope.NORTH || homeScope;
        boolean needMt = everything || scope == Scope.CENTRAL || homeScope;
        boolean needMn = everything || scope == Scope.SOUTH || homeScope;
        Map<String, Object> mbView = needMb ? regionDay("MB", d) : null;
        Map<String, Object> mtView = needMt ? regionDay("MT", d) : null;
        Map<String, Object> mnView = needMn ? regionDay("MN", d) : null;

        // --- Trang chủ của ngày: ĐÚNG MỘT ngày (ngày d), đủ ba miền, mỗi miền theo lịch quay của ngày đó.
        if (everything || homeScope) {
            Map<String, Object> home = pageVars(common, d);
            home.put("mb", mbView);
            home.put("mt", mtView);
            home.put("mn", mnView);
            home.put("dienToan", dienToanDay(d));         // null nếu không game nào có kết quả hôm đó
            home.put("schedule", scheduleRows(d.getDayOfWeek()));
            home.put("picker", picker(d, "HOME", null));
            home.put("calendar", calendarConfig(cal, "ngay", d, null, "index.html", "ba miền"));
            home.put("dayNav", dayNav(cal, d, StaticSiteMinhNgocGenerator::homePath, "index.html"));
            writePage("index", home, homePath(d), latest ? "index.html" : null);
        }

        // --- Trang tổng hợp từng miền: đúng MỘT bảng của ngày d (rỗng nếu nguồn chưa có kết quả ngày d)
        if (everything || scope == Scope.NORTH) {
            Map<String, Object> mbPage = pageVars(common, d);
            mbPage.put("cards", cardsOf(mbView));
            mbPage.put("picker", picker(d, "MB", null));
            mbPage.put("calendar", calendarConfig(cal, "xsmb", d, null, "xsmb/index.html", "Miền Bắc"));
            mbPage.put("dayNav", dayNav(cal, d, x -> regionPath("xsmb", x), "xsmb/index.html"));
            writePage("xsmb", mbPage, regionPath("xsmb", d), latest ? "xsmb/index.html" : null);
        }

        // --- Miền Trung / Miền Nam: tổng hợp miền + trang chi tiết từng đài
        if (everything || scope == Scope.CENTRAL) {
            renderRegion(cal, d, common, Region.MT, cardsOf(mtView), SiteCalendar.stationsOn(Region.MT, d));
        }
        if (everything || scope == Scope.SOUTH) {
            renderRegion(cal, d, common, Region.MN, cardsOf(mnView), SiteCalendar.stationsOn(Region.MN, d));
        }

        // --- Điện toán: mỗi game mở thưởng hôm nay có một trang "7 ngày qua" kết thúc ở ngày d
        if (everything || scope == Scope.FINALIZE) {
            for (DienToanGame game : DienToanSchedule.gamesOn(d.getDayOfWeek())) {
                renderDienToanGame(cal, d, common, game);
            }
        }
    }

    private void renderRegion(SiteCalendar cal, LocalDate d, Map<String, Object> common, Region region,
                              List<Map<String, Object>> days, List<String> stationNames) throws IOException {
        boolean latest = d.equals(cal.latest());
        String slug = regionSlug(region);
        String latestPath = slug + "/index.html";

        Map<String, Object> vars = pageVars(common, d);
        vars.put(region == Region.MT ? "mt" : "mn", first(days));
        vars.put("cards", days);
        vars.put("picker", picker(d, region.name(), null));
        vars.put("calendar", calendarConfig(cal, slug, d, null, latestPath, regionTitle(region)));
        vars.put("dayNav", dayNav(cal, d, x -> regionPath(slug, x), latestPath));
        writePage(slug, vars, regionPath(slug, d), latest ? latestPath : null);

        for (String station : stationNames) {
            renderStation(cal, d, common, region, station);
        }
    }

    /**
     * Trang của MỘT đài trong MỘT ngày: bảng của ngày đó và của cùng thứ trong 3 tuần trước. Trang cũng được ghi ra
     * đường dẫn "mới nhất" của đài (xsmn/can-tho/index.html) khi đây là kỳ gần nhất của đài trong phạm vi.
     */
    private void renderStation(SiteCalendar cal, LocalDate d, Map<String, Object> common, Region region,
                               String station) throws IOException {
        List<LocalDate> open = cal.openDates(region, station);
        String regionSlug = regionSlug(region);
        String slug = StationCatalog.slug(station);
        String prefix = regionSlug + "/" + slug;
        String latestPath = prefix + "/index.html";
        boolean isStationLatest = !open.isEmpty() && open.get(open.size() - 1).equals(d);

        // Đủ COMPARE_TABLES bảng theo đúng thứ tự: d, d-1 tuần, d-2 tuần, d-3 tuần. Ngày thiếu dữ liệu vẫn có bảng
        // (trạng thái "đang chờ kết quả"), không bị bỏ qua và không bị thay bằng ngày khác.
        List<Map<String, Object>> cards = new ArrayList<>(COMPARE_TABLES);
        for (int i = 0; i < COMPARE_TABLES; i++) {
            cards.add(stationCard(cal, region, station, d.minusWeeks(i)));
        }

        Map<String, Object> vars = pageVars(common, d);
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", station);
        info.put("slug", slug);
        info.put("code", StationCatalog.code(station));
        info.put("regionCode", region.name());
        info.put("regionTitle", regionTitle(region));
        info.put("regionPath", regionPath(regionSlug, d));
        vars.put("station", info);
        vars.put("cards", cards);
        vars.put("picker", picker(d, region.name(), slug));
        vars.put("weekNav", weekNav(cal, open, d, x -> stationPath(regionSlug, slug, x), latestPath));
        vars.put("calendar", calendarConfig(cal, prefix, d, open, latestPath, station + " · " + regionTitle(region)));
        writePage("station", vars, stationPath(regionSlug, slug, d), isStationLatest ? latestPath : null);
    }

    /**
     * Một bảng kết quả của một đài trong một ngày — cùng cấu trúc multiCard (1 cột đài), thêm thông tin riêng của ngày đó.
     * Không bao giờ trả null: ngày không có kết quả cho bảng "chưa có dữ liệu" (prizeRows rỗng → stationCard hiện "Đang chờ
     * kết quả"), để vị trí của bốn bảng không bị lệch.
     */
    private Map<String, Object> stationCard(SiteCalendar cal, Region region, String station, LocalDate date) {
        List<String> one = List.of(station);
        List<PrizeRow> rows = region == Region.MT ? provider.getMienTrung(date, one) : provider.getMienNam(date, one);
        Map<String, Object> view = multiStationView(region.name(), date, one, rows);
        if (view == null) {
            view = emptyStationView(region, station);
        }
        view.put("title", station);
        view.put("idAttr", "kq-" + date.format(ISO));
        view.put("drawDateDisplay", date.format(DATE_DISPLAY));
        view.put("weekdayDisplay", weekdayName(date.getDayOfWeek()));
        view.put("dateShort", date.format(DATE_SHORT));
        view.put("regionTitle", regionTitle(region));
        // Chỉ liên kết sang trang "tất cả đài" của ngày đó nếu trang ấy thực sự được sinh (ngày nằm trong phạm vi).
        view.put("regionPath", cal.contains(date) ? regionPath(regionSlug(region), date) : null);
        view.put("stationCode", StationCatalog.code(station));
        view.put("ticketCode", provider.getTicketCode(date, station));
        return view;
    }

    /**
     * Kết quả của MỘT miền trong đúng ngày {@code date}: miền Bắc là một bảng; miền Trung/Nam là một bảng chứa ĐÚNG các đài quay
     * thưởng hôm đó theo {@code WeekdayStationSchedule}. Trả về null nếu nguồn dữ liệu không có gì cho ngày này (ngày không quay).
     */
    private Map<String, Object> regionDay(String regionCode, LocalDate date) {
        Map<String, Object> view;
        if ("MB".equals(regionCode)) {
            view = mienBacView(date);
        } else {
            Region region = Region.valueOf(regionCode);
            List<String> names = SiteCalendar.stationsOn(region, date);
            view = multiStationView(regionCode, date, names,
                    region == Region.MT ? provider.getMienTrung(date, names) : provider.getMienNam(date, names));
        }
        if (view == null) {
            return null;
        }
        view.put("drawDateDisplay", date.format(DATE_DISPLAY));
        view.put("weekdayDisplay", weekdayName(date.getDayOfWeek()));
        view.put("dateShort", date.format(DATE_SHORT));
        return view;
    }

    /** Danh sách thẻ cho template: một phần tử nếu có dữ liệu, rỗng nếu không (template hiện thông báo "chưa có dữ liệu"). */
    private static List<Map<String, Object>> cardsOf(Map<String, Object> view) {
        return view == null ? List.of() : List.of(view);
    }

    private static Map<String, Object> first(List<Map<String, Object>> list) {
        return list.isEmpty() ? null : list.get(0);
    }

    // ---------------------------------------------------------------- điện toán

    /**
     * Trang của MỘT game điện toán, kết thúc ở ngày {@code d}: các kỳ quay của game trong 7 ngày d-6 … d (mới → cũ). Cũng được
     * ghi ra đường dẫn "mới nhất" (dien-toan/&lt;slug&gt;/index.html) khi d là kỳ gần nhất của game trong phạm vi.
     * Các nút tuần / lịch chỉ dẫn tới những ngày game thực sự mở thưởng, nên không có liên kết nào tới file chưa sinh.
     */
    private void renderDienToanGame(SiteCalendar cal, LocalDate d, Map<String, Object> common, DienToanGame game)
            throws IOException {
        List<LocalDate> open = cal.openDates(game);
        String slug = game.getSlug();
        String prefix = DIEN_TOAN_DIR + "/" + slug;
        String latestPath = prefix + "/index.html";
        boolean isLatest = !open.isEmpty() && open.get(open.size() - 1).equals(d);

        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", game.getName());
        info.put("slug", slug);
        info.put("daysLabel", DienToanSchedule.daysLabel(game));
        info.put("fromDisplay", d.minusDays(DIEN_TOAN_WINDOW_DAYS - 1L).format(DATE_DISPLAY));
        info.put("toDisplay", d.format(DATE_DISPLAY));
        info.put("homePath", homePath(d) + "#dien-toan");

        Map<String, Object> vars = pageVars(common, d);
        vars.put("game", info);
        vars.put("days", dienToanWindow(game, d));
        vars.put("picker", picker(d, "DT", slug));
        vars.put("weekNav", weekNav(cal, open, d, x -> dienToanPath(slug, x), latestPath));
        Map<String, Object> calendar = calendarConfig(cal, prefix, d, open, latestPath, game.getName() + " · Điện toán");
        calendar.put("noun", "game");                 // chú thích lịch: "Ngày game mở thưởng…" thay cho "đài"
        vars.put("calendar", calendar);
        writePage("dientoan", vars, dienToanPath(slug, d), isLatest ? latestPath : null);
    }

    /**
     * Khối "Điện toán" của trang chủ: các game mở thưởng đúng ngày {@code date} (theo {@link DienToanSchedule}) kèm kết quả.
     * Game chưa có kết quả: ở NGÀY MỚI NHẤT hiện dạng "đang chờ" (pending=true, template chạy GIF chờ); ở ngày cũ thì bỏ qua.
     * Không game nào có mặt thì trả về null (template không hiện khối).
     * { dateDisplay, weekdayDisplay, drawTime, games[{code,slug,name,drawLabel,drawNo?,groups[{balls[],bonus}],prizes[{name,numbers[]}]}]}
     */
    private Map<String, Object> dienToanDay(LocalDate date) {
        List<Map<String, Object>> games = new ArrayList<>();
        for (DienToanGame game : DienToanSchedule.gamesOn(date.getDayOfWeek())) {
            DienToanResult result = provider.getDienToan(game, date);
            if (result != null || date.equals(calendar.latest())) {   // ngày mới nhất chưa có kết quả = đang chờ (GIF)
                games.add(dienToanView(game, result, date));
            }
        }
        if (games.isEmpty()) {
            return null;
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("dateDisplay", date.format(DATE_DISPLAY));
        view.put("weekdayDisplay", weekdayName(date.getDayOfWeek()));
        view.put("drawTime", DIEN_TOAN_DRAW_TIME);
        view.put("games", games);
        return view;
    }

    /** Các kỳ quay của {@code game} trong {@value #DIEN_TOAN_WINDOW_DAYS} ngày kết thúc ở {@code end}, mới nhất trước. */
    private List<Map<String, Object>> dienToanWindow(DienToanGame game, LocalDate end) {
        List<Map<String, Object>> days = new ArrayList<>();
        for (int i = 0; i < DIEN_TOAN_WINDOW_DAYS; i++) {
            LocalDate date = end.minusDays(i);
            if (!DienToanSchedule.opens(game, date.getDayOfWeek())) {
                continue;
            }
            DienToanResult result = provider.getDienToan(game, date);
            if (result == null && !date.equals(calendar.latest())) {
                continue;                                   // ngày cũ thiếu dữ liệu: bỏ qua, không tạo số giả
            }                                               // ngày mới nhất thiếu = đang chờ kết quả → hàng có GIF
            Map<String, Object> view = dienToanView(game, result, date);
            view.put("idAttr", "kq-" + date.format(ISO));
            days.add(view);
        }
        return days;
    }

    /** {@code result == null} → dạng "đang chờ": không số nào, pending=true. */
    private Map<String, Object> dienToanView(DienToanGame game, DienToanResult result, LocalDate date) {
        boolean pending = result == null;
        List<Map<String, Object>> groups = new ArrayList<>();
        for (List<String> balls : pending ? List.<List<String>>of() : result.getGroups()) {
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("balls", balls);
            g.put("bonus", false);
            groups.add(g);
        }
        if (!pending && result.getBonus() != null) {        // bi phụ: nhóm riêng, template tô nền đen
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("balls", List.of(result.getBonus()));
            g.put("bonus", true);
            groups.add(g);
        }
        List<Map<String, Object>> prizes = new ArrayList<>();
        for (Prize p : pending ? List.<Prize>of() : result.getPrizes()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", p.getName());
            row.put("numbers", p.getNumbers());
            prizes.add(row);
        }

        String weekday = weekdayName(date.getDayOfWeek());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("code", game.name());
        view.put("slug", game.getSlug());
        view.put("name", game.getName());
        view.put("drawNo", pending ? null : result.getDrawNo());
        view.put("pending", pending);
        view.put("groups", groups);
        view.put("prizes", prizes);
        view.put("dateIso", date.format(ISO));
        view.put("dateDisplay", date.format(DATE_DISPLAY));
        view.put("dateShort", date.format(DATE_SHORT));
        view.put("weekdayDisplay", weekday);
        view.put("drawLabel", "Mở thưởng " + weekday.charAt(0) + weekday.substring(1).toLowerCase(Locale.ROOT)
                + " ngày " + date.format(DATE_DISPLAY));
        return view;
    }

    // ---------------------------------------------------------------- điều hướng

    /** Mỗi trang 3 miền / từng miền chỉ có ngày đang xem + chừng này nút dẫn tới các hôm trước (hôm qua, hôm kia, 3 ngày trước). */
    private static final int DAY_NAV_BACK = 3;

    /**
     * Khối điều hướng ngày đơn giản cho trang 3 miền và trang từng miền (thay thanh tuần + lịch): ngày đang xem (thường là hôm nay)
     * và {@value #DAY_NAV_BACK} nút tới các ngày liền trước. Chỉ trỏ tới ngày CÓ trang trong phạm vi {@link SiteCalendar#dates()}
     * (ngày cũ hơn phạm vi → nút mờ, không có liên kết chết). Trang cũ có thêm liên kết "Về hôm nay" tới đường dẫn mới nhất.
     * Không còn bản sao ở cuối trang.
     *
     * @param pathOf     đường dẫn (tính từ gốc site) của trang lịch sử cho một ngày
     * @param latestPath đường dẫn cố định của trang mới nhất
     */
    private Map<String, Object> dayNav(SiteCalendar cal, LocalDate current, Function<LocalDate, String> pathOf, String latestPath) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("iso", current.format(ISO));
        m.put("weekday", weekdayName(current.getDayOfWeek()));
        m.put("display", current.format(DATE_DISPLAY));
        m.put("latest", current.equals(cal.latest()));
        m.put("latestPath", latestPath);

        List<LocalDate> available = cal.dates();
        List<Map<String, Object>> prev = new ArrayList<>();
        for (int i = 1; i <= DAY_NAV_BACK; i++) {
            LocalDate target = current.minusDays(i);
            long ago = java.time.temporal.ChronoUnit.DAYS.between(target, cal.latest());   // so với HÔM NAY, không phải trang đang xem
            String label = ago == 1 ? "Hôm qua" : (ago == 2 ? "Hôm kia" : ago + " ngày trước");
            boolean exists = available.contains(target);
            String when = weekdayName(target.getDayOfWeek()) + ", " + target.format(DATE_DISPLAY);
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("label", label);
            it.put("date", target.format(DATE_DISPLAY));
            it.put("disabled", !exists);
            it.put("path", exists ? pathOf.apply(target) : null);
            it.put("title", exists ? label + " → " + when : label + ": " + when + " (chưa có trang)");
            prev.add(it);
        }
        m.put("prev", prev);
        return m;
    }

    /**
     * Thanh điều hướng tuần. {@code candidates} là các ngày CÓ trang (mọi ngày trong phạm vi, hoặc riêng các ngày một đài mở
     * thưởng); mọi đích đều được chọn trong danh sách này qua {@link SiteCalendar#nearest}, nên không có liên kết nào dẫn tới file
     * chưa tồn tại. Thanh phía trên và phía dưới dùng CHUNG danh sách trả về của hàm này.
     *
     * @param pathOf     đường dẫn (tính từ gốc site) của trang lịch sử cho một ngày
     * @param latestPath đường dẫn cố định của trang mới nhất
     */
    private List<Map<String, Object>> weekNav(SiteCalendar cal, List<LocalDate> candidates, LocalDate current,
                                              Function<LocalDate, String> pathOf, String latestPath) {
        List<Map<String, Object>> items = new ArrayList<>();
        LocalDate first = candidates.get(0);
        LocalDate last = candidates.get(candidates.size() - 1);
        String latestLabel = last.equals(cal.latest()) ? "Hôm nay" : "Mới nhất";

        items.add(navItem("oldest", "Cũ nhất", "‹‹‹", first, current, pathOf.apply(first)));
        items.add(navItem("back2", "−2 tuần", "‹‹", SiteCalendar.nearest(candidates, current.minusWeeks(2)), current, null));
        items.add(navItem("back1", "−1 tuần", "‹", SiteCalendar.nearest(candidates, current.minusWeeks(1)), current, null));

        Map<String, Object> now = new LinkedHashMap<>();
        now.put("key", "current");
        now.put("label", current.format(DATE_DISPLAY));
        now.put("title", weekdayName(current.getDayOfWeek()) + ", " + current.format(DATE_DISPLAY) + " — bấm để chọn ngày khác");
        now.put("iso", current.format(ISO));
        items.add(now);

        items.add(navItem("fwd1", "+1 tuần", "›", SiteCalendar.nearest(candidates, current.plusWeeks(1)), current, null));
        items.add(navItem("fwd2", "+2 tuần", "››", SiteCalendar.nearest(candidates, current.plusWeeks(2)), current, null));
        items.add(navItem("latest", latestLabel, "›››", last, current, latestPath));

        // Điền đường dẫn cho các mục chưa có (cần biết đích để gọi pathOf).
        for (Map<String, Object> it : items) {
            if (it.containsKey("target") && it.get("path") == null && !Boolean.TRUE.equals(it.get("disabled"))) {
                it.put("path", pathOf.apply((LocalDate) it.get("target")));
            }
        }
        return items;
    }

    private Map<String, Object> navItem(String key, String label, String arrow, LocalDate target, LocalDate current,
                                        String fixedPath) {
        boolean here = target.equals(current);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("arrow", arrow);
        m.put("target", target);
        m.put("targetIso", target.format(ISO));
        m.put("targetDisplay", target.format(DATE_SHORT));
        m.put("disabled", here);
        m.put("path", here ? null : fixedPath);
        String when = weekdayName(target.getDayOfWeek()) + ", " + target.format(DATE_DISPLAY);
        m.put("title", here ? label + ": đang xem " + when : label + " → " + when);
        return m;
    }

    /** Cấu hình cho calendar.js: lịch, popup và các nút "Hôm nay" đọc từ đây (data-* trên .cal). */
    private Map<String, Object> calendarConfig(SiteCalendar cal, String slugPrefix, LocalDate selected,
                                               List<LocalDate> openDates, String latestPath, String label) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);       // cho biết lịch này thuộc miền/đài nào (hiện phía trên lịch)
        m.put("slug", slugPrefix);
        m.put("selected", selected.format(ISO));
        m.put("min", cal.oldest().format(ISO));
        m.put("max", cal.latest().format(ISO));
        m.put("latestPath", latestPath);
        if (openDates != null) {
            StringBuilder sb = new StringBuilder();
            for (LocalDate d : openDates) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(d.format(ISO));
            }
            m.put("open", sb.toString());
        }
        return m;
    }

    /**
     * Khu vực chọn đài của ngày {@code d}: LUÔN đủ ba miền (Bắc, Trung, Nam), mỗi miền một khối có tiêu đề riêng và liệt kê mọi đài
     * của miền. Đài có kết quả đúng ngày {@code d} được đánh dấu (marked); các đài khác dẫn tới kỳ có kết quả gần nhất.
     * scope: HOME | MB | MT | MN (miền đang xem — để đánh dấu mục hiện hành); currentStationSlug: đài đang xem (trang một đài).
     */
    private Map<String, Object> picker(LocalDate d, String scope, String currentStationSlug) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("dateIso", d.format(ISO));
        p.put("drawDateDisplay", d.format(DATE_DISPLAY));
        p.put("weekdayDisplay", weekdayName(d.getDayOfWeek()));

        // Thứ tự nhóm như website tham khảo: Miền Nam, Miền Trung, Miền Bắc. Nhóm của miền đang xem mở sẵn (trang chủ: mở cả ba).
        boolean home = "HOME".equals(scope);
        List<Map<String, Object>> groups = new ArrayList<>();
        for (Region r : new Region[] {Region.MN, Region.MT}) {
            String regionSlug = regionSlug(r);
            List<Map<String, Object>> items = new ArrayList<>();
            for (String station : sortedStations(r)) {
                String slug = StationCatalog.slug(station);
                LocalDate target = SiteCalendar.latestOnOrBefore(calendar.openDates(r, station), d);
                if (target == null) {
                    continue;                               // đài không có kỳ nào trong phạm vi: không có trang để dẫn tới
                }
                Map<String, Object> item = pickerItem(station, StationCatalog.code(station),
                        stationPath(regionSlug, slug, target), slug.equals(currentStationSlug));
                item.put("marked", target.equals(d));        // ✓ = có kết quả đúng ngày đang xem
                item.put("targetDisplay", target.format(DATE_DISPLAY));
                items.add(item);
                if (slug.equals(currentStationSlug)) {
                    p.put("currentName", station);
                }
            }
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("title", regionTitle(r));
            g.put("region", r.name());
            // Dẫn tới ngày MỚI NHẤT có dữ liệu của miền (≤ ngày đang xem), không phải luôn ngày d.
            // Tránh 404 / trang trống khi miền kia chưa quay hoặc chưa có kết quả ngày đang xem
            // (vd đang xem XSMN 02/12 thì "Xổ Số Miền Trung" phải về xsmt/.../01/ nếu 02 chưa có MT).
            g.put("allPath", latestPageWithData(r.name(), regionSlug, d, LocalDate.now(VN_ZONE)));
            g.put("allCurrent", r.name().equals(scope) && currentStationSlug == null);
            g.put("open", home || r.name().equals(scope));
            g.put("items", items);
            groups.add(g);
        }
        Map<String, Object> mb = mienBacGroup(d, "MB".equals(scope));
        mb.put("open", home || "MB".equals(scope));
        groups.add(mb);
//        groups.add(dienToanGroup(d, home, scope, currentStationSlug, p));
        p.put("groups", groups);
        return p;
    }

    /**
     * Nhóm "Điện Toán" của cột chọn đài: sáu game theo thứ tự khai báo trong {@link DienToanGame}; mỗi mục dẫn tới kỳ gần nhất
     * của game tính từ ngày đang xem (✓ khi game có kết quả đúng ngày đó). Mục "Tất cả" nhảy tới khối điện toán của trang chủ ngày đó.
     * Ở trang một game (scope "DT") {@code currentSlug} là slug game đang xem.
     */
    private Map<String, Object> dienToanGroup(LocalDate d, boolean home, String scope, String currentSlug,
                                              Map<String, Object> picker) {
        boolean inDt = "DT".equals(scope);
        List<Map<String, Object>> items = new ArrayList<>();
        for (DienToanGame game : DienToanGame.values()) {
            LocalDate target = SiteCalendar.latestOnOrBefore(calendar.openDates(game), d);
            if (target == null) {
                continue;
            }
            boolean current = inDt && game.getSlug().equals(currentSlug);
            Map<String, Object> item = pickerItem(game.getName(), null, dienToanPath(game.getSlug(), target), current);
            item.put("marked", target.equals(d));
            item.put("targetDisplay", target.format(DATE_DISPLAY));
            items.add(item);
            if (current) {
                picker.put("currentName", game.getName());
            }
        }
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("title", "Điện Toán");
        g.put("region", "DT");
        g.put("allPath", homePath(d) + "#dien-toan");
        g.put("allLabel", "Tất cả điện toán");
        g.put("allCurrent", false);
        g.put("open", home || inDt);
        g.put("items", items);
        return g;
    }

    /** Miền Bắc chỉ có một kết quả mỗi ngày; "đài" là đài phát hành theo thứ (MB_ISSUER) và mỗi đài dẫn tới kỳ gần nhất của nó. */
    private Map<String, Object> mienBacGroup(LocalDate d, boolean inMb) {
        String todayIssuer = MB_ISSUER[d.getDayOfWeek().getValue() - 1];
        List<String> issuers = new ArrayList<>();
        for (String name : MB_ISSUER) {
            if (!issuers.contains(name)) {
                issuers.add(name);
            }
        }
        issuers.sort(java.text.Collator.getInstance(Locale.forLanguageTag("vi-VN")));

        List<Map<String, Object>> items = new ArrayList<>();
        for (String issuer : issuers) {
            List<LocalDate> candidates = new ArrayList<>();
            for (LocalDate day : calendar.dates()) {
                if (MB_ISSUER[day.getDayOfWeek().getValue() - 1].equals(issuer)) {
                    candidates.add(day);
                }
            }
            LocalDate target = SiteCalendar.latestOnOrBefore(candidates, d);
            if (target == null) {
                continue;
            }
            Map<String, Object> item = pickerItem(issuer, null, regionPath("xsmb", target), inMb && issuer.equals(todayIssuer));
            item.put("marked", target.equals(d));
            item.put("targetDisplay", target.format(DATE_DISPLAY));
            items.add(item);
        }
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("title", "Miền Bắc");
        g.put("region", "MB");
        g.put("allPath", null);
        g.put("allCurrent", false);
        g.put("items", items);
        return g;
    }

    /** Mọi đài của miền theo thứ tự bảng chữ cái tiếng Việt (Bình Định, Đà Nẵng, Đắk Lắk … ). */
    private static List<String> sortedStations(Region r) {
        List<String> names = new ArrayList<>(SiteCalendar.allStations(r));
        names.sort(java.text.Collator.getInstance(Locale.forLanguageTag("vi-VN")));
        return names;
    }

    private Map<String, Object> pickerItem(String name, String code, String path, boolean current) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("code", code);
        m.put("path", path);
        m.put("current", current);
        return m;
    }

    // ---------------------------------------------------------------- đường dẫn (tính từ gốc site, không có dấu "/" đầu)

    private static String homePath(LocalDate d) {
        return "ngay/" + d.format(ARCHIVE_DIR) + "/index.html";
    }

    private static String regionPath(String regionSlug, LocalDate d) {
        return regionSlug + "/" + d.format(ARCHIVE_DIR) + "/index.html";
    }

    private static String stationPath(String regionSlug, String stationSlug, LocalDate d) {
        return regionSlug + "/" + stationSlug + "/" + d.format(ARCHIVE_DIR) + "/index.html";
    }

    private static String dienToanPath(String gameSlug, LocalDate d) {
        return DIEN_TOAN_DIR + "/" + gameSlug + "/" + d.format(ARCHIVE_DIR) + "/index.html";
    }

    private static String regionSlug(Region r) {
        return r == Region.MT ? "xsmt" : "xsmn";
    }

    private static String regionTitle(Region r) {
        return r == Region.MT ? "Miền Trung" : "Miền Nam";
    }

    /** basePath = "../" lặp theo độ sâu thư mục của file đầu ra ("index.html" → "", "xsmb/index.html" → "../"). */
    private static String basePathOf(String relativePath) {
        int depth = 0;
        for (char c : relativePath.toCharArray()) {
            if (c == '/') {
                depth++;
            }
        }
        return "../".repeat(depth);
    }

    /** Hai đài khác nhau không được trùng slug — nếu trùng, hai trang sẽ ghi đè lên nhau. */
    private static void checkStationSlugs() {
        Map<String, String> seen = new HashMap<>();
        for (Region r : Region.values()) {
            for (String name : SiteCalendar.allStations(r)) {
                String slug = StationCatalog.slug(name);
                // Trang chi tiết đài nằm ở xsmt|xsmn/<slug>/…, trang tổng hợp miền ở xsmt|xsmn/index.html và xsmt|xsmn/yyyy/MM/dd/…:
                // slug không được trùng "index" hay một năm (4 chữ số) để hai loại trang không bao giờ ghi đè nhau.
                if (slug.equals("index") || slug.matches("\\d+")) {
                    throw new IllegalStateException("Slug đài \"" + name + "\" (" + slug + ") trùng tên trang tổng hợp miền");
                }
                String key = regionSlug(r) + "/" + slug;
                String other = seen.put(key, name);
                if (other != null) {
                    throw new IllegalStateException("Hai đài \"" + other + "\" và \"" + name + "\" cùng slug " + key);
                }
            }
        }
    }

    /** Slug game điện toán phải khác nhau và không trùng "index" hay một năm (4 chữ số) — cùng lý do với slug đài. */
    private static void checkDienToanSlugs() {
        Map<String, DienToanGame> seen = new HashMap<>();
        for (DienToanGame game : DienToanGame.values()) {
            String slug = game.getSlug();
            if (slug.equals("index") || slug.matches("\\d+")) {
                throw new IllegalStateException("Slug game \"" + game.getName() + "\" (" + slug + ") trùng tên trang tổng hợp");
            }
            DienToanGame other = seen.put(slug, game);
            if (other != null) {
                throw new IllegalStateException("Hai game " + other + " và " + game + " cùng slug " + slug);
            }
        }
    }

    // ---------------------------------------------------------------- view-model

    private Map<String, Object> commonVars() {
        Map<String, Object> vars = new HashMap<>();
        vars.put("generatedAtDisplay", LocalDateTime.now(VN_ZONE).format(GENERATED_AT));
        vars.put("sourceUrl", null);
        vars.put("demo", provider.isDemo());
        vars.put("shop", SiteInfo.model());           // thông tin đại lý cho header/footer
        vars.put("assetVersion", AssetVersion.resolve(staticDir));
        return vars;
    }

    private Map<String, Object> pageVars(Map<String, Object> common, LocalDate date) {
        Map<String, Object> vars = new HashMap<>(common);
        vars.put("drawDateIso", date.format(ISO));
        vars.put("drawDateDisplay", date.format(DATE_DISPLAY));
        vars.put("weekdayDisplay", weekdayName(date.getDayOfWeek()));
        return vars;
    }

    /** mb: { code, status, updatedAtDisplay, issuer, prizes[{code,name,numbers[]}] } — null nếu nguồn không có dữ liệu. */
    private Map<String, Object> mienBacView(LocalDate date) {
        List<Prize> prizes = provider.getMienBac(date);
        if (prizes == null || prizes.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Prize p : prizes) {
            String name = (String) read(p, "name");
            Map<String, Object> row = new HashMap<>();
            row.put("code", prizeCode(name));
            row.put("name", name);
            row.put("numbers", read(p, "numbers"));
            rows.add(row);
        }
        sortByPrize(rows);

        Map<String, Object> view = regionHeader("MB", date);
        view.put("issuer", MB_ISSUER[date.getDayOfWeek().getValue() - 1]);
        view.put("prizes", rows);
        return view;
    }

    /** mt/mn: { code, status, updatedAtDisplay, stations[{name,code?,ticketCode?}], prizeRows[{code,name,resultsByStation}] }. */
    private Map<String, Object> multiStationView(String regionCode, LocalDate date,
                                                 List<String> stationNames, List<PrizeRow> prizeRows) {
        if (prizeRows == null || prizeRows.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> stations = new ArrayList<>();
        for (String name : stationNames) {
            Map<String, Object> st = new LinkedHashMap<>();
            st.put("name", name);
            String code = StationCatalog.code(name);
            if (code != null) {
                st.put("code", code);
                String ticket = provider.getTicketCode(date, name);
                if (ticket != null) {
                    st.put("ticketCode", ticket);
                }
            }
            stations.add(st);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (PrizeRow r : prizeRows) {
            String name = (String) read(r, "name");
            Map<String, Object> row = new HashMap<>();
            row.put("code", prizeCode(name));
            row.put("name", name);
            row.put("resultsByStation", read(r, "resultsByStation"));
            rows.add(row);
        }
        sortByPrize(rows);

        Map<String, Object> view = regionHeader(regionCode, date);
        view.put("stations", stations);
        view.put("prizeRows", rows);
        return view;
    }

    /** Bảng một đài chưa có dữ liệu: cùng khóa với multiStationView nhưng prizeRows rỗng, không có giờ cập nhật. */
    private Map<String, Object> emptyStationView(Region region, String station) {
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("name", station);
        String code = StationCatalog.code(station);
        if (code != null) {
            st.put("code", code);
        }
        Map<String, Object> view = new HashMap<>();
        view.put("code", region.name());
        view.put("status", "PENDING");
        view.put("updatedAtDisplay", null);
        view.put("stations", List.of(st));
        view.put("prizeRows", List.of());
        return view;
    }

    private Map<String, Object> regionHeader(String regionCode, LocalDate date) {
        Map<String, Object> view = new HashMap<>();
        view.put("code", regionCode);
        view.put("status", provider.getStatus(date, regionCode));
        view.put("updatedAtDisplay", provider.getUpdatedAtDisplay(date, regionCode));
        return view;
    }

    /** Lịch mở thưởng 7 ngày: [{dow, weekday, today, mb, mt[], mn[], dt[]}], Thứ Hai … Chủ Nhật. */
    private List<Map<String, Object>> scheduleRows(DayOfWeek today) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DayOfWeek d : DayOfWeek.values()) {
            Map<String, Object> row = new HashMap<>();
            row.put("dow", d.getValue());
            row.put("weekday", weekdayName(d));
            row.put("today", d == today);
            row.put("mb", MB_ISSUER[d.getValue() - 1]);
            row.put("mt", WeekdayStationSchedule.mienTrungStations(d));
            row.put("mn", WeekdayStationSchedule.mienNamStations(d));
            List<String> dienToan = new ArrayList<>();
            for (DienToanGame game : DienToanSchedule.gamesOn(d)) {
                dienToan.add(game.getName());
            }
            row.put("dt", dienToan);
            rows.add(row);
        }
        return rows;
    }

    // ---------------------------------------------------------------- render

    /** Ghi một trang ra đường dẫn lịch sử, và (nếu có) cả đường dẫn "mới nhất" — mỗi bản có basePath riêng theo độ sâu. */
    private void writePage(String template, Map<String, Object> vars, String archivePath, String latestPath)
            throws IOException {
        renderAndWrite(template, vars, basePathOf(archivePath), outputDir.resolve(archivePath));
        if (latestPath != null && !archiveOnly) {
            renderAndWrite(template, vars, basePathOf(latestPath), outputDir.resolve(latestPath));
        }
    }

    /** Đường dẫn trang Trực tiếp xổ số (basePath = "../"): chỉ sinh ở Scope.ALL. */
    private static final String LIVE_PAGE_PATH = "truc-tiep/index.html";

    /**
     * Trang "Trực tiếp xổ số trong ngày" (template truc-tiep → truc-tiep/index.html).
     * Mang sẵn lịch 7 ngày ({@code schedule}), danh sách đài hôm nay ({@code todaySchedule}) và bảng mã đài
     * ({@code stationCodes}) để trang hữu ích suốt 22 tiếng ngoài giờ quay & tối ưu SEO.
     */
    private void renderLivePage(Map<String, Object> common, LocalDate date) throws IOException {
        Map<String, Object> vars = pageVars(common, date);
        List<Map<String, Object>> sched = scheduleRows(date.getDayOfWeek());
        vars.put("schedule", sched);
        vars.put("todaySchedule", sched.get(date.getDayOfWeek().getValue() - 1));

        Map<String, String> stationCodes = new LinkedHashMap<>();
        for (Region r : Region.values()) {
            for (String st : SiteCalendar.allStations(r)) {
                String code = StationCatalog.code(st);
                if (code != null) {
                    stationCodes.put(st, code);
                }
            }
        }
        vars.put("stationCodes", stationCodes);
        renderAndWrite("truc-tiep", vars, basePathOf(LIVE_PAGE_PATH), outputDir.resolve(LIVE_PAGE_PATH));
    }

    /** Đường dẫn trang Cài đặt vé dò (ở gốc site nên basePath = ""): mọi trang kết quả và popup in dẫn về đây. */
    private static final String PRINT_SETTINGS_PATH = "cai-dat-in.html";

    /**
     * Trang "Cài đặt vé dò" (template cai-dat-in): tên đại lý / chân vé / kiểu trình bày / thứ tự đài, lưu trong localStorage của
     * trình duyệt, chia sẻ bằng URL. Trang tĩnh, không phụ thuộc ngày nên chỉ sinh ở Scope.ALL (gốc site), các Scope cập nhật
     * theo giờ không đụng tới. Cần {@code schedule} (cùng lịch với bảng "Lịch mở thưởng trong tuần") để biết các đài của từng thứ.
     * Trang đã noindex nên không in canonical (xem renderAndWrite) và không nên đưa vào sitemap.
     */
    private void renderPrintSettings(Map<String, Object> common, LocalDate date) throws IOException {
        Map<String, Object> vars = new HashMap<>(common);
        vars.put("schedule", scheduleRows(date.getDayOfWeek()));
        renderAndWrite("cai-dat-in", vars, basePathOf(PRINT_SETTINGS_PATH), outputDir.resolve(PRINT_SETTINGS_PATH));
    }

    /** Các trang thông tin tĩnh (Giới thiệu/Liên hệ, Chính sách bảo mật, Điều khoản sử dụng) ở gốc site. */
    private void renderInfoPages(Map<String, Object> common) throws IOException {
        for (String page : List.of("lien-he", "chinh-sach-bao-mat", "dieu-khoan-su-dung")) {
            String file = page + ".html";
            renderAndWrite(page, new HashMap<>(common), "", outputDir.resolve(file));
        }
    }

    /**
     * 404.html ở gốc site — S3 + CloudFront đặt làm "error document".
     * Luôn dùng root-relative paths vì trình duyệt có thể hiển thị trang này
     * khi URL ban đầu nằm sâu trong nhiều cấp thư mục.
     */
    private void renderNotFound(Map<String, Object> common) throws IOException {
        renderAndWrite("404", new HashMap<>(common), "/", outputDir.resolve("404.html"));
    }

    private void renderAndWrite(String template, Map<String, Object> vars, String basePath, Path target)
            throws IOException {
        Context ctx = new Context(Locale.forLanguageTag("vi-VN"));
        vars.forEach(ctx::setVariable);
        ctx.setVariable("basePath", basePath);
        // canonicalUrl: URL sạch của chính file này (không có ?region=…). 404.html và cai-dat-in.html không cần (đã noindex).
        if (siteBaseUrl != null && !"404".equals(template) && !"cai-dat-in".equals(template)) {
            ctx.setVariable("canonicalUrl", SiteUrls.canonical(siteBaseUrl, outputDir.relativize(target).toString()));
        }
        String html = engine.process(template, ctx);
        if (SiteUrls.cleanUrlsEnabled()) {
            html = SiteUrls.cleanLinks(html);      // CLEAN_URLS=true: liên kết nội bộ trỏ tới thư mục, không có index.html
        }
        write(target, html);
    }

    /** robots.txt chỉ ghi khi biết domain (để có dòng Sitemap). Khi chạy Lambda, SitemapUpdater ghi file này lên S3. */
    private void writeRobotsTxt() throws IOException {
        if (siteBaseUrl != null) {
            write(outputDir.resolve("robots.txt"), SiteUrls.robotsTxt(siteBaseUrl));
        }
    }

    private void write(Path target, String content) throws IOException {
        Files.createDirectories(target.getParent());
        try (Writer writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            writer.write(content);
        }
        pagesWritten++;
    }

    /** Mặc định true (giữ hành vi cũ); đặt PUBLISH_ADMIN_PAGE=false nếu trang admin được triển khai riêng / giới hạn truy cập. */
    private static boolean publishAdminPage() {
        String v = System.getenv("PUBLISH_ADMIN_PAGE");
        return v == null || v.isBlank() || Boolean.parseBoolean(v.trim());
    }

    private void copyStaticAssets() throws IOException {
        if (!Files.exists(staticDir)) {
            return;
        }
        try (var files = Files.walk(staticDir)) {
            for (Path src : (Iterable<Path>) files::iterator) {
                if (Files.isRegularFile(src)) {
                    Path rel = staticDir.relativize(src);
                    if (!publishAdminPage() && rel.startsWith("admin_chinduc")) {
                        continue;        // PUBLISH_ADMIN_PAGE=false: không đưa trang quản trị lên site công khai
                    }
                    Path dest = outputDir.resolve(rel);
                    Files.createDirectories(dest.getParent());
                    Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // ---------------------------------------------------------------- tiện ích

    private static String weekdayName(DayOfWeek day) {
        return WEEKDAY_VI[day.getValue() - 1];
    }

    /** "Giải Đặc biệt" → DB, "Giải nhất" → G1 … "Giải tám" → G8. */
    private static String prizeCode(String name) {
        String key = name.trim().toLowerCase(Locale.ROOT);
        if (key.startsWith("giải ")) {
            key = key.substring("giải ".length()).trim();
        }
        String code = PRIZE_CODES.get(key);
        if (code == null) {
            throw new IllegalArgumentException("Không nhận ra tên giải: \"" + name + "\"");
        }
        return code;
    }

    private static void sortByPrize(List<Map<String, Object>> rows) {
        rows.sort(Comparator.comparingInt(r -> PRIZE_ORDER.indexOf((String) r.get("code"))));
    }

    /**
     * Đọc thuộc tính của model bằng name() (record) hoặc getName() (JavaBean), để không phụ thuộc
     * kiểu khai báo của Prize/PrizeRow. Nếu tên thuộc tính trong model khác, chỉ cần sửa chuỗi ở nơi gọi.
     */
    private static Object read(Object bean, String property) {
        String getter = "get" + Character.toUpperCase(property.charAt(0)) + property.substring(1);
        for (String method : new String[] {property, getter}) {
            try {
                return bean.getClass().getMethod(method).invoke(bean);
            } catch (NoSuchMethodException ignored) {
                // thử cách đặt tên tiếp theo
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Không đọc được '" + property + "' từ " + bean.getClass().getName(), e);
            }
        }
        throw new IllegalStateException("Không tìm thấy " + property + "() hoặc " + getter + "() trong "
                + bean.getClass().getName());
    }

    /**
     * Cách chạy:  StaticSiteMinhNgocGenerator [yyyy-MM-dd]
     * Tham số (tuỳ chọn) là NGÀY THAM CHIẾU duy nhất của lần chạy — mặc định ngày hiện tại theo Asia/Ho_Chi_Minh.
     * Ngày này được ghi cả ra các đường dẫn "mới nhất", nên truyền một ngày trong quá khứ sẽ làm trang mới nhất hiện ngày đó.
     */
    public static void main(String[] args) throws IOException {
        LocalDate date = args.length > 0
                ? LocalDate.parse(args[0])
                : LocalDate.now(VN_ZONE);

        Path output = Path.of("output");
        Path staticAssets = Path.of("src/main/resources/static");

        // Nguồn dữ liệu: Minh Ngọc (JS scripts → Parser → DTO).
        // Để quay lại DEMO: đổi thành new SampleResultProvider().
        com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider provider =
                new com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider();

        StaticSiteMinhNgocGenerator generator = new StaticSiteMinhNgocGenerator(provider, output, staticAssets);
        generator.generate(date);

        // Ngày này chưa có kết quả nào (chạy trước giờ mở thưởng hoặc miền chưa quay): trang chủ giữ bản tổng hợp
        // của NGÀY HÔM TRƯỚC thay vì trang chờ. Các trang miền / đài của ngày này vẫn hiện animation loading.
        if (!hasAnyResult(provider, date)) {
            LocalDate previous = date.minusDays(1);
            System.out.println("Chưa có kết quả ngày " + date + " — trang chủ dùng tổng hợp ngày " + previous);
            generator.generate(previous, Scope.HOME);
        }

        System.out.println("Request tới Minh Ngọc: " + provider.getRequestCount()
                + " (trả lời từ cache: " + provider.getCacheHitCount() + ")");
    }

    /** Ngày {@code d} đã có ít nhất một giải hợp lệ ở một trong ba miền (không tốn request: dùng cache). */
    private static boolean hasAnyResult(
            com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider provider, LocalDate d) {
        return !provider.getMienBac(d).isEmpty()
                || !provider.getMienTrung(d, WeekdayStationSchedule.mienTrungStations(d.getDayOfWeek())).isEmpty()
                || !provider.getMienNam(d, WeekdayStationSchedule.mienNamStations(d.getDayOfWeek())).isEmpty();
    }
}
