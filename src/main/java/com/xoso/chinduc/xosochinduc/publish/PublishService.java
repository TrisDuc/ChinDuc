package com.xoso.chinduc.xosochinduc.publish;

import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider;
import com.xoso.chinduc.xosochinduc.render.StaticSiteMinhNgocGenerator;
import com.xoso.chinduc.xosochinduc.render.StaticSiteMinhNgocGenerator.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Một lần kiểm tra của một miền: lấy dữ liệu → gộp những GIẢI MỚI hợp lệ vào trạng thái đã publish → render các trang bị ảnh
 * hưởng → upload S3 và xác nhận → MỚI ghi trạng thái. Nếu bất kỳ bước nào lỗi thì trạng thái cũ giữ nguyên và lần chạy sau tự
 * phát hiện lại phần chưa publish (idempotent).
 *
 * <p>Hai đường vào:
 * <ul>
 *   <li>{@link #run}: cập nhật theo lịch từ Minh Ngọc (hoặc backfill/sửa tay qua {@link RunOptions}).</li>
 *   <li>{@link #syncFromLive}: đồng bộ các giải đã hoàn chỉnh từ luồng Live; khi miền được chốt sổ (FINALIZED) thì khoá miền.</li>
 * </ul>
 *
 * <p>Hàng rào dữ liệu:
 * <ul>
 *   <li>Chỉ ngày HÔM NAY (giờ Việt Nam) mới được ghi trang "mới nhất"; ngày quá khứ chỉ chạy khi {@link RunOptions#allowPast()}
 *       và chỉ ghi trang theo ngày; ngày tương lai luôn bị từ chối;</li>
 *   <li>Giải đã publish không bị thay, trừ khi {@link RunOptions#repair()} hoặc miền còn đang mở và luồng Live đính chính;</li>
 *   <li>Miền đã chốt sổ không gọi API nữa khi đã đủ giải.</li>
 * </ul>
 */
public class PublishService {

    private static final Logger log = LoggerFactory.getLogger(PublishService.class);
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter UPDATED = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final int MIN_HTML_BYTES = 1_000;
    private static final int MAX_ATTEMPTS = 3;
    private static final List<String> REGIONS = List.of("MB", "MT", "MN");

    /**
     * Tuỳ chọn của một lần chạy.
     *
     * @param force     bỏ qua khung giờ và bỏ qua "miền đã hoàn tất" (chạy thử thủ công). Quy tắc kiểm tra dữ liệu và bảo vệ
     *                  kết quả đã publish vẫn áp dụng đầy đủ
     * @param allowPast cho phép chạy ngày quá khứ (backfill/chạy lại thủ công); khi đó CHỈ ghi trang theo ngày, không bao giờ
     *                  ghi đè trang "mới nhất", và không bị giới hạn bởi khung giờ
     * @param repair    chế độ sửa: giá trị hợp lệ từ API thay giá trị đã publish nếu khác nhau (log WARN từng thay đổi), bỏ qua
     *                  khung giờ và "miền đã hoàn tất", và invalidate CloudFront các trang đã đổi
     */
    public record RunOptions(boolean force, boolean allowPast, boolean repair) {

        /** Lần chạy theo lịch: hôm nay, trong khung giờ, không ghi đè gì. */
        public static final RunOptions SCHEDULED = new RunOptions(false, false, false);
    }

    private final PublishConfig config;
    private final SiteS3Publisher s3;
    private final StateStore stateStore;
    private final Supplier<MinhNgocResultProvider> providerFactory;
    /** null khi chưa cấu hình SITE_BASE_URL: bỏ qua sitemap. */
    private final SitemapUpdater sitemap;
    /** null khi chưa cấu hình CF_DISTRIBUTION_ID: không invalidate CloudFront. */
    private final CloudFrontInvalidator invalidator;

    public PublishService(PublishConfig config, SiteS3Publisher s3, StateStore stateStore,
                          Supplier<MinhNgocResultProvider> providerFactory) {
        this(config, s3, stateStore, providerFactory, null, null);
    }

    public PublishService(PublishConfig config, SiteS3Publisher s3, StateStore stateStore,
                          Supplier<MinhNgocResultProvider> providerFactory, SitemapUpdater sitemap) {
        this(config, s3, stateStore, providerFactory, sitemap, null);
    }

    public PublishService(PublishConfig config, SiteS3Publisher s3, StateStore stateStore,
                          Supplier<MinhNgocResultProvider> providerFactory, SitemapUpdater sitemap,
                          CloudFrontInvalidator invalidator) {
        this.config = config;
        this.s3 = s3;
        this.stateStore = stateStore;
        this.providerFactory = providerFactory;
        this.sitemap = sitemap;
        this.invalidator = invalidator;
    }

    public static LocalDate todayInVietnam() {
        return LocalDate.now(VN);
    }

    /** Tương thích cách gọi cũ: {@code force} bỏ qua khung giờ và "miền đã hoàn tất"; không cho phép ngày quá khứ. */
    public String run(PublishTask task, LocalDate date, boolean force) {
        return run(task, date, new RunOptions(force, false, false));
    }

    public String run(PublishTask task, LocalDate date, RunOptions options) {
        return run(task, date, options, false);
    }

    String runBackfill(PublishTask task, LocalDate date) {
        return run(task, date, new RunOptions(false, true, false), true);
    }

    private String run(PublishTask task, LocalDate date, RunOptions options, boolean backfill) {
        LocalDate today = todayInVietnam();
        if (backfill && !date.isBefore(today)) return "REJECTED_NOT_PAST";
        log.info("Kiểm tra {} ngày {} ({})", task, date, options);

        if (date.isAfter(today)) {
            log.warn("{} {}: từ chối — ngày ở tương lai (hôm nay là {}).", task, date, today);
            return "REJECTED_FUTURE_DATE";
        }
        boolean past = date.isBefore(today);
        if (past && !options.allowPast()) {
            // Chạy một ngày cũ mà không khai báo allowPast sẽ ghi đè trang chủ/trang "mới nhất" bằng dữ liệu cũ: không cho phép.
            log.warn("{} {}: từ chối — không phải hôm nay ({}); cần allowPast=true để chạy ngày quá khứ.", task, date, today);
            return "REJECTED_PAST_DATE";
        }

        List<String> stations = task.stationsOn(date);
        if (!past && !options.force() && !options.repair()) {
            LocalTime now = ZonedDateTime.now(VN).toLocalTime();
            PublishConfig.TimeWindow window = config.windows().get(task);
            if (!window.contains(now)) {
                long after = window.minutesAfterEnd(now);
                if (after >= 0 && after <= config.windowGraceMinutes()) {
                    checkWindowEnd(task, date, stations);
                }
                return "SKIPPED_OUTSIDE_WINDOW";
            }
        }
        if (stations.isEmpty()) {
            log.warn("{} {}: lịch không có đài nào mở thưởng.", task, date);
            return "NO_SCHEDULE";
        }

        MinhNgocResultProvider remote = providerFactory.get();      // một provider cho cả lần chạy: mỗi endpoint chỉ gọi một lần
        boolean bypass = options.force() || options.repair();
        boolean uploadedBefore = false;                              // đã upload HTML ở một lần thử bị xung đột trạng thái
        int reportedErrors = 0;
        for (int attempt = 1; ; attempt++) {
            StateStore.Loaded loaded = stateStore.load(date);
            DayState published = loaded.state();
            boolean complete = published.isRegionComplete(task.region(), stations);
            boolean finalized = published.isRegionFinalized(task.region());
            boolean skipApi = complete && finalized && !bypass;

            if (skipApi && !uploadedBefore) {
                return "REGION_COMPLETE";                            // đã đủ và đã chốt sổ: không gọi API, không publish nữa
            }

            // Gộp những giải MỚI hợp lệ; giải đã publish không bao giờ bị ghi đè hay xóa (trừ chế độ repair).
            DayState merged = published.copy();
            List<String> added = new ArrayList<>();
            if (!skipApi) {
                for (String station : stations) {
                    Map<String, List<String>> fromApi = task.isMienBac()
                            ? remote.mienBacPrizes(date)
                            : remote.stationPrizes(task.region(), station, date);
                    added.addAll(options.repair()
                            ? merged.repair(task.region(), station, fromApi)
                            : merged.merge(task.region(), station, fromApi));
                }
                int errors = remote.getErrorCount();
                if (!backfill && errors > reportedErrors) {
                    Metrics.count("ApiError", task.name(), errors - reportedErrors);
                    reportedErrors = errors;
                }
            }
            if (added.isEmpty() && !uploadedBefore) {
                // Phân biệt "API hỏng" với "chưa có kết quả mới" để cảnh báo được (xem metric ApiError).
                return remote.getErrorCount() > 0 ? "API_ERROR" : "NO_CHANGE";   // không render, không upload
            }
            if (!added.isEmpty()) {
                merged.setUpdatedAt(ZonedDateTime.now(VN).format(UPDATED));
            }

            boolean regionDone = merged.isRegionComplete(task.region(), stations);
            boolean everythingDone = REGIONS.stream()
                    .allMatch(r -> merged.isRegionComplete(r, PublishTask.stationsOf(r, date)));

            Path out = render(task, date, merged, remote, past);
            validateMainPage(out.resolve(StaticSiteMinhNgocGenerator.archivePath(task.scope(), date)), date);
            validateMainPage(out.resolve(StaticSiteMinhNgocGenerator.archivePath(Scope.HOME, date)), date);
            if (past) {
                assertArchiveOnly(out);                              // ngày quá khứ: tuyệt đối không có trang "mới nhất"
            } else {
                validateMainPage(out.resolve("index.html"), date);   // trang chủ "mới nhất" phải đúng ngày hôm nay
                validateMainPage(out.resolve(task.pathPrefix() + "/index.html"), date);
            }

            SiteS3Publisher.UploadResult uploaded = s3.publish(out, key -> pageComplete(key, task, regionDone, everythingDone));
            // Không sửa sitemap, robots.txt, ads.txt hoặc invalidation khi chạy lịch sử.
            if (!backfill) {
                afterUpload(options, uploaded);
            }

            if (added.isEmpty()) {
                // Lần chạy khác đã lưu cùng dữ liệu; ta chỉ dựng lại HTML từ trạng thái mới nhất để không để lại bản cũ.
                log.info("{} {}: dựng lại HTML từ trạng thái mới nhất sau xung đột, không có giải mới để lưu.", task, date);
                return "REPUBLISHED";
            }
            try {
                stateStore.save(merged, loaded.etag());              // CHỈ ghi trạng thái sau khi upload đã xác nhận
            } catch (StateConflictException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw e;
                }
                uploadedBefore = true;                               // HTML có thể đang cũ hơn trạng thái mới: phải dựng lại
                log.warn("{} {}: trạng thái bị lần chạy khác thay đổi (lần {}/{}), đọc lại và gộp lại.",
                        task, date, attempt, MAX_ATTEMPTS);
                continue;
            }
            if (!backfill) Metrics.count("PublishedPrizes", task.name(), added.size());
            log.info("{} {}: đã publish {} giải mới {}{}", task, date, added.size(), added,
                    regionDone ? " — miền đã hoàn tất" : "");
            return "PUBLISHED:" + String.join(",", added) + (regionDone ? ":REGION_COMPLETE" : "");
        }
    }

    /**
     * Đồng bộ các giải đã hoàn chỉnh từ luồng Live vào {@link DayState} và dựng lại HTML. Chỉ dành cho HÔM NAY.
     *
     * @param completedPrizesByStation {@code station -> prizeCode -> numbers}, chỉ gồm các giải đã đủ số hợp lệ
     * @param finalizeRegion           true khi luồng Live báo FINALIZED: chốt sổ miền, từ đó không đính chính nữa
     */
    public String syncFromLive(PublishTask task, LocalDate date,
                               Map<String, Map<String, List<String>>> completedPrizesByStation,
                               boolean finalizeRegion) {
        if (!date.equals(todayInVietnam())) {
            log.warn("LIVE SYNC {} {}: từ chối — chỉ đồng bộ ngày hôm nay.", task, date);
            return "REJECTED_NOT_TODAY";
        }
        List<String> stations = task.stationsOn(date);
        if (stations.isEmpty()) {
            return "NO_SCHEDULE";
        }
        MinhNgocResultProvider remote = providerFactory.get();
        for (int attempt = 1; ; attempt++) {
            StateStore.Loaded loaded = stateStore.load(date);
            DayState merged = loaded.state().copy();

            List<String> changed = new ArrayList<>();
            boolean allowCorrection = !merged.isRegionFinalized(task.region());
            if (completedPrizesByStation != null) {
                for (String station : stations) {
                    Map<String, List<String>> prizes = completedPrizesByStation.get(station);
                    if (prizes != null && !prizes.isEmpty()) {
                        changed.addAll(merged.merge(task.region(), station, prizes, allowCorrection));
                    }
                }
            }

            boolean newlyFinalized = false;
            if (finalizeRegion && !merged.isRegionFinalized(task.region())) {
                merged.markRegionFinalized(task.region());
                newlyFinalized = true;
            }
            if (changed.isEmpty() && !newlyFinalized) {
                return "NO_CHANGE";
            }

            merged.setUpdatedAt(ZonedDateTime.now(VN).format(UPDATED));
            boolean regionDone = merged.isRegionComplete(task.region(), stations) && merged.isRegionFinalized(task.region());
            boolean everythingDone = REGIONS.stream()
                    .allMatch(r -> merged.isRegionComplete(r, PublishTask.stationsOf(r, date)) && merged.isRegionFinalized(r));

            Path out = render(task, date, merged, remote, false);
            validateMainPage(out.resolve(StaticSiteMinhNgocGenerator.archivePath(task.scope(), date)), date);
            validateMainPage(out.resolve(StaticSiteMinhNgocGenerator.archivePath(Scope.HOME, date)), date);
            validateMainPage(out.resolve("index.html"), date);
            validateMainPage(out.resolve(task.pathPrefix() + "/index.html"), date);

            SiteS3Publisher.UploadResult uploaded = s3.publish(out, key -> pageComplete(key, task, regionDone, everythingDone));
            afterUpload(RunOptions.SCHEDULED, uploaded);

            try {
                stateStore.save(merged, loaded.etag());
            } catch (StateConflictException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw e;
                }
                log.warn("LIVE SYNC {} {}: trạng thái bị đổi (lần {}/{}), đọc lại và gộp lại.", task, date, attempt, MAX_ATTEMPTS);
                continue;
            }
            return "SYNCED:" + String.join(",", changed) + (newlyFinalized ? ":FINALIZED" : "");
        }
    }

    /**
     * Ngay sau khi khung giờ kết thúc: nếu miền vẫn chưa đủ kết quả thì phát metric {@code RegionIncompleteAtWindowEnd} để cảnh báo.
     * Không gọi API và không ghi gì.
     */
    private void checkWindowEnd(PublishTask task, LocalDate date, List<String> stations) {
        if (stations.isEmpty()) {
            return;
        }
        try {
            DayState state = stateStore.load(date).state();
            if (!state.isRegionComplete(task.region(), stations)) {
                log.error("{} {}: hết khung giờ nhưng miền CHƯA đủ kết quả.", task, date);
                Metrics.count("RegionIncompleteAtWindowEnd", task.name(), 1);
            }
        } catch (RuntimeException e) {
            log.warn("{} {}: không kiểm tra được trạng thái cuối khung giờ: {}", task, date, e.toString());
        }
    }

    /** Render các trang bị ảnh hưởng: trang tổng hợp miền + các trang đài của miền đó, và trang chủ. */
    private Path render(PublishTask task, LocalDate date, DayState merged, MinhNgocResultProvider remote, boolean archiveOnly) {
        Path out = config.outputDir();
        try {
            deleteRecursively(out);
            Files.createDirectories(out);
            StaticSiteMinhNgocGenerator generator = new StaticSiteMinhNgocGenerator(
                    new StatefulResultProvider(merged, remote), out, out.resolveSibling("static-not-used"),
                    config.siteBaseUrl());
            generator.generate(date, task.scope(), archiveOnly);
            generator.generate(date, Scope.HOME, archiveOnly);
        } catch (IOException e) {
            throw new UncheckedIOException("Sinh HTML thất bại cho " + task + " " + date, e);
        }
        return out;
    }

    static boolean pageComplete(String key, PublishTask task, boolean regionDone, boolean everythingDone) {
        if (key.equals("index.html") || key.startsWith("ngay/")) {
            return everythingDone;
        }
        return regionDone && key.startsWith(task.pathPrefix() + "/");
    }

    /** Sau upload: khôi phục ads.txt, cập nhật sitemap (lỗi chỉ cảnh báo) và xoá cache CloudFront của trang đã đổi. */
    private void afterUpload(RunOptions options, SiteS3Publisher.UploadResult uploaded) {
        ensureRootFiles();
        updateSitemap(uploaded);
        Set<String> stale = new LinkedHashSet<>(uploaded.overwrittenFinal());
        if (options.repair()) {
            stale.addAll(uploaded.changed());
        }
        if (stale.isEmpty()) {
            return;
        }
        if (invalidator == null) {
            log.warn("{} trang có Cache-Control dài vừa bị ghi đè nhưng chưa cấu hình CF_DISTRIBUTION_ID — người xem có thể thấy "
                    + "bản cũ tới khi cache hết hạn: {}", stale.size(), stale);
        } else {
            invalidator.invalidate(stale);
        }
    }

    /** Khôi phục ads.txt nếu bị mất. Lỗi chỉ cảnh báo — không được làm hỏng việc publish kết quả. */
    private void ensureRootFiles() {
        try {
            List<String> restored = s3.ensureRootFiles();
            if (!restored.isEmpty()) {
                log.warn("Đã khôi phục/cập nhật file gốc trên S3: {}", restored);
            }
        } catch (RuntimeException e) {
            log.warn("Không kiểm tra/khôi phục được file gốc (ads.txt): {}", e.toString());
        }
    }

    /** Sitemap chỉ phục vụ SEO: lỗi ở đây chỉ cảnh báo, không làm hỏng việc publish kết quả. */
    private void updateSitemap(SiteS3Publisher.UploadResult uploaded) {
        if (sitemap == null) {
            return;
        }
        try {
            sitemap.update(uploaded.keys(), uploaded.changed(), ZonedDateTime.now(VN));
        } catch (RuntimeException e) {
            log.warn("Không cập nhật được sitemap (bỏ qua, không ảnh hưởng kết quả đã publish): {}", e.toString());
        }
    }

    /** Trang chính phải tồn tại, không rỗng và hiển thị đúng ngày quay (tiêu đề/thẻ time đều có dd/MM/yyyy). */
    private static void validateMainPage(Path page, LocalDate date) {
        try {
            if (!Files.isRegularFile(page)) {
                throw new IllegalStateException("Không thấy trang chính vừa sinh: " + page);
            }
            String html = Files.readString(page);
            if (html.length() < MIN_HTML_BYTES) {
                throw new IllegalStateException("Trang " + page + " quá ngắn (" + html.length() + " ký tự)");
            }
            if (!html.contains(date.format(DISPLAY))) {
                throw new IllegalStateException("Trang " + page + " không chứa ngày " + date.format(DISPLAY));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được " + page, e);
        }
    }

    /** Chạy ngày quá khứ: mọi file sinh ra phải là trang theo ngày (…/yyyy/MM/dd/index.html); có file khác nghĩa là suýt ghi đè trang mới nhất. */
    private void assertArchiveOnly(Path out) {
        try (Stream<Path> walk = Files.walk(out)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                String key = out.relativize(p).toString().replace('\\', '/');
                if (!SiteS3Publisher.isArchive(key)) {
                    throw new IllegalStateException("Ngày quá khứ không được ghi trang không theo ngày: " + key);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được thư mục output " + out, e);
        }
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}