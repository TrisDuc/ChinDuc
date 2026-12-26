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
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Một lần kiểm tra của một miền: lấy dữ liệu API → gộp những GIẢI MỚI hợp lệ vào trạng thái đã publish → nếu có thay đổi thì
 * render các trang bị ảnh hưởng → upload S3 → xác nhận → mới ghi trạng thái.
 *
 * <p>Không đợi cả miền hay cả đài: mỗi giải có kết quả hợp lệ là được publish ngay ở lần kiểm tra đó; giải chưa có giữ nguyên
 * animation loading. Trạng thái chỉ ghi SAU KHI upload xong; nếu bất kỳ bước nào lỗi thì trạng thái cũ giữ nguyên và lần chạy
 * kế tiếp tự phát hiện lại phần chưa publish (idempotent).
 *
 * <p>Kết quả "bình thường" (chưa đến giờ, không có gì mới, đã hoàn tất…) trả về dưới dạng chuỗi, không ném lỗi.
 */
public class PublishService {

    private static final Logger log = LoggerFactory.getLogger(PublishService.class);
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter UPDATED = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final int MIN_HTML_BYTES = 1_000;
    private static final int MAX_ATTEMPTS = 3;
    private static final List<String> REGIONS = List.of("MB", "MT", "MN");

    private final PublishConfig config;
    private final SiteS3Publisher s3;
    private final StateStore stateStore;
    private final Supplier<MinhNgocResultProvider> providerFactory;
    /** null khi chưa cấu hình SITE_BASE_URL: bỏ qua sitemap. */
    private final SitemapUpdater sitemap;

    public PublishService(PublishConfig config, SiteS3Publisher s3, StateStore stateStore,
                          Supplier<MinhNgocResultProvider> providerFactory) {
        this(config, s3, stateStore, providerFactory, null);
    }

    public PublishService(PublishConfig config, SiteS3Publisher s3, StateStore stateStore,
                          Supplier<MinhNgocResultProvider> providerFactory, SitemapUpdater sitemap) {
        this.config = config;
        this.s3 = s3;
        this.stateStore = stateStore;
        this.providerFactory = providerFactory;
        this.sitemap = sitemap;
    }

    public static LocalDate todayInVietnam() {
        return LocalDate.now(VN);
    }

    /**
     * @param force bỏ qua khung giờ và bỏ qua "miền đã hoàn tất" (dùng khi chạy thử thủ công). Quy tắc kiểm tra dữ liệu và
     *              bảo vệ kết quả đã publish vẫn áp dụng đầy đủ.
     */
    public String run(PublishTask task, LocalDate date, boolean force) {
        log.info("Kiểm tra {} ngày {} (force={})", task, date, force);

        if (!force && !config.windows().get(task).contains(ZonedDateTime.now(VN).toLocalTime())) {
            return "SKIPPED_OUTSIDE_WINDOW";
        }
        List<String> stations = task.stationsOn(date);
        if (stations.isEmpty()) {
            log.warn("{} {}: lịch không có đài nào mở thưởng.", task, date);
            return "NO_SCHEDULE";
        }

        MinhNgocResultProvider remote = providerFactory.get();      // một provider cho cả lần chạy: mỗi endpoint chỉ gọi một lần
        for (int attempt = 1; ; attempt++) {
            StateStore.Loaded loaded = stateStore.load(date);
            DayState published = loaded.state();

            if (!force && published.isRegionComplete(task.region(), stations)
                    && published.isRegionFinalized(task.region())) {
                return "REGION_COMPLETE";                                // đã đủ và đã chốt sổ: không gọi API, không publish nữa
            }

            // Gộp những giải MỚI hợp lệ; giải đã publish không bao giờ bị ghi đè hay xóa.
            DayState merged = published.copy();
            List<String> added = new ArrayList<>();
            for (String station : stations) {
                Map<String, List<String>> fromApi = task.isMienBac()
                        ? remote.mienBacPrizes(date)
                        : remote.stationPrizes(task.region(), station, date);
                added.addAll(merged.merge(task.region(), station, fromApi));
            }
            if (added.isEmpty()) {
                return "NO_CHANGE";                                      // không render, không upload
            }
            merged.setUpdatedAt(ZonedDateTime.now(VN).format(UPDATED));

            boolean regionDone = merged.isRegionComplete(task.region(), stations);
            boolean everythingDone = REGIONS.stream()
                    .allMatch(r -> merged.isRegionComplete(r, PublishTask.stationsOf(r, date)));

            Path out = render(task, date, merged, remote);
            validateMainPage(out.resolve(StaticSiteMinhNgocGenerator.archivePath(task.scope(), date)), date);
            validateMainPage(out.resolve(StaticSiteMinhNgocGenerator.archivePath(Scope.HOME, date)), date);

            List<String> uploaded = s3.uploadAll(out, key -> key.startsWith("ngay/") ? everythingDone
                    : key.startsWith(task.pathPrefix() + "/") && regionDone);
            updateSitemap(uploaded);

            try {
                stateStore.save(merged, loaded.etag());                  // CHỈ ghi trạng thái sau khi upload đã xác nhận
            } catch (StateConflictException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw e;
                }
                log.warn("{} {}: trạng thái bị lần chạy khác thay đổi (lần {}/{}), đọc lại và gộp lại.",
                        task, date, attempt, MAX_ATTEMPTS);
                continue;
            }
            log.info("{} {}: đã publish {} giải mới {}{}", task, date, added.size(), added,
                    regionDone ? " — miền đã hoàn tất" : "");
            return "PUBLISHED:" + String.join(",", added) + (regionDone ? ":REGION_COMPLETE" : "");
        }
    }

    /**
     * Đồng bộ các giải đã hoàn chỉnh (và các đính chính trước {@code FINALIZED}) từ luồng Live sang
     * {@link DayState} (nguồn chân lý chung) và dựng lại HTML tĩnh cho trang miền, các trang đài, trang chủ.
     *
     * @param completedPrizesByStation map {@code station -> prizeCode -> numbers} chỉ gồm các giải đã đủ số hợp lệ
     * @param finalizeRegion           {@code true} khi luồng Live đã chuyển sang {@code FINALIZED} để khóa cứng {@link DayState}
     */
    public String syncFromLive(
            PublishTask task,
            LocalDate date,
            Map<String, Map<String, List<String>>> completedPrizesByStation,
            boolean finalizeRegion) {
        List<String> stations = task.stationsOn(date);
        if (stations.isEmpty()) {
            return "NO_SCHEDULE";
        }
        MinhNgocResultProvider remote = providerFactory.get();
        for (int attempt = 1; ; attempt++) {
            StateStore.Loaded loaded = stateStore.load(date);
            DayState published = loaded.state();
            DayState merged = published.copy();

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
            boolean regionDone = merged.isRegionComplete(task.region(), stations)
                    && merged.isRegionFinalized(task.region());
            boolean everythingDone = REGIONS.stream()
                    .allMatch(r -> merged.isRegionComplete(r, PublishTask.stationsOf(r, date))
                            && merged.isRegionFinalized(r));

            Path out = render(task, date, merged, remote);
            validateMainPage(out.resolve(StaticSiteMinhNgocGenerator.archivePath(task.scope(), date)), date);
            validateMainPage(out.resolve(StaticSiteMinhNgocGenerator.archivePath(Scope.HOME, date)), date);

            List<String> uploaded = s3.uploadAll(out, key -> key.startsWith("ngay/") ? everythingDone
                    : key.startsWith(task.pathPrefix() + "/") && regionDone);
            updateSitemap(uploaded);

            try {
                stateStore.save(merged, loaded.etag());
            } catch (StateConflictException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw e;
                }
                log.warn("LIVE SYNC {} {}: DayState conflict (lần {}/{}), đọc lại và gộp lại.",
                        task, date, attempt, MAX_ATTEMPTS);
                continue;
            }
            return "SYNCED:" + String.join(",", changed) + (newlyFinalized ? ":FINALIZED" : "");
        }
    }

    /** Render các trang bị ảnh hưởng: trang tổng hợp miền + các trang đài của miền đó, và trang chủ. */
    private Path render(PublishTask task, LocalDate date, DayState merged, MinhNgocResultProvider remote) {
        Path out = config.outputDir();
        try {
            deleteRecursively(out);
            Files.createDirectories(out);
            StaticSiteMinhNgocGenerator generator = new StaticSiteMinhNgocGenerator(
                    new StatefulResultProvider(merged, remote), out, out.resolveSibling("static-not-used"),
                    config.siteBaseUrl());
            generator.generate(date, task.scope());
            generator.generate(date, Scope.HOME);
        } catch (IOException e) {
            throw new UncheckedIOException("Sinh HTML thất bại cho " + task + " " + date, e);
        }
        return out;
    }

    /**
     * Sitemap chỉ phục vụ SEO: lỗi ở đây chỉ cảnh báo, không làm hỏng việc publish kết quả (lần chạy sau tự gộp lại).
     */
    private void updateSitemap(List<String> uploadedKeys) {
        if (sitemap == null) {
            return;
        }
        try {
            sitemap.update(uploadedKeys, ZonedDateTime.now(VN));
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
