package com.xoso.chinduc.xosochinduc.live;

import com.xoso.chinduc.xosochinduc.publish.PublishService;
import com.xoso.chinduc.xosochinduc.publish.PublishTask;
import com.xoso.chinduc.xosochinduc.publish.StateConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * Vòng lặp poll trực tiếp trong 1 invocation của Lambda {@code LivePollFunction}:
 * <ul>
 *   <li>Chạy tối đa {@code maxRunSeconds} (~52 giây), mỗi nhịp cách nhau {@code pollIntervalSeconds} (mặc định 6s, >= 5s).</li>
 *   <li>Thoát sớm ngay khi miền đã chuyển sang {@link LivePhase#FINALIZED}.</li>
 *   <li>Chỉ {@code PutObject} file {@code live/{region}.json} lên S3 khi nội dung thay đổi thực sự.</li>
 *   <li>Khi có giải hoàn chỉnh mới, có đính chính giải đã hoàn chỉnh, hoặc vừa chuyển pha sang
 *       {@code VERIFYING}/{@code FINALIZED}, đồng bộ qua {@link PublishService#syncFromLive} để
 *       {@code DayState} và các trang HTML tĩnh (trang chủ, miền, đài, in vé dò) luôn dùng chung 1 nguồn chân lý.</li>
 * </ul>
 */
public class LivePollService {

    private static final Logger log = LoggerFactory.getLogger(LivePollService.class);
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @FunctionalInterface
    public interface Sleeper {
        void sleepMillis(long ms) throws InterruptedException;
    }

    private final LivePollConfig config;
    private final LiveStateStore liveStore;
    private final MultiSourceLiveProvider provider;
    private final PublishService publishService;
    private final Clock clock;
    private final Sleeper sleeper;

    public LivePollService(
            LivePollConfig config,
            LiveStateStore liveStore,
            MultiSourceLiveProvider provider,
            PublishService publishService) {
        this(config, liveStore, provider, publishService, Clock.systemUTC(), Thread::sleep);
    }

    LivePollService(
            LivePollConfig config,
            LiveStateStore liveStore,
            MultiSourceLiveProvider provider,
            PublishService publishService,
            Clock clock,
            Sleeper sleeper) {
        this.config = config;
        this.liveStore = liveStore;
        this.provider = provider;
        this.publishService = publishService;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    public String run(PublishTask task, LocalDate date, boolean force) {
        Instant startedAt = clock.instant();
        boolean inWindow = config.windows().get(task).contains(startedAt.atZone(VN).toLocalTime());
        if (!force && !inWindow) {
            return "SKIPPED_OUTSIDE_WINDOW";
        }

        List<String> stations = task.stationsOn(date);
        if (stations.isEmpty()) {
            log.warn("LIVE {} {}: lịch không có đài mở thưởng.", task, date);
            return "NO_SCHEDULE";
        }

        LiveStateStore.Loaded loaded = liveStore.load(task.region(), date, stations);
        LiveRegionState state = loaded.state();
        String currentEtag = loaded.etag();
        boolean stateExisted = loaded.existed();

        if (!force && state.phase() == LivePhase.FINALIZED) {
            return "ALREADY_FINALIZED";
        }

        // Lần đầu tiên tạo file live/{region}.json cho ngày mới nếu chưa có state trước đó
        String lastPublishedHash = stateExisted ? state.contentHash() : null;
        int ticks = 0;
        int updatesPublished = 0;
        int htmlSyncs = 0;
        long deadlineMs = clock.millis() + config.maxRunSeconds() * 1000L;
        long intervalMs = config.pollIntervalSeconds() * 1000L;

        while (true) {
            long tickStartMs = clock.millis();
            ticks++;

            MultiSourceLiveProvider.FetchResult fetched = provider.fetch(task.region(), date, stations);
            Instant now = clock.instant();
            boolean nowInWindow = force || config.windows().get(task).contains(now.atZone(VN).toLocalTime());

            LiveRegionState.UpdateOutcome outcome = state.applySnapshot(
                    fetched.mergedByStation(),
                    nowInWindow,
                    fetched.allSourcesMatched(),
                    now,
                    config.verifyGraceSeconds());

            String currentHash = state.contentHash();
            boolean shouldWriteS3 = outcome.changed() || !currentHash.equals(lastPublishedHash);

            if (shouldWriteS3) {
                try {
                    currentEtag = liveStore.saveState(state, currentEtag);
                    liveStore.publishPublicJson(state);
                    lastPublishedHash = currentHash;
                    updatesPublished++;
                } catch (StateConflictException conflict) {
                    log.warn("LIVE {} {}: phát hiện invocation khác đã ghi state, nạp lại ở nhịp kế tiếp.",
                            task, date);
                    LiveStateStore.Loaded reloaded = liveStore.load(task.region(), date, stations);
                    state = reloaded.state();
                    currentEtag = reloaded.etag();
                    lastPublishedHash = state.contentHash();
                    if (state.phase() == LivePhase.FINALIZED) {
                        return "FINALIZED_BY_PEER";
                    }
                }
            }

            // Đồng bộ sang DayState + HTML tĩnh khi có giải hoàn chỉnh mới / đính chính / chuyển VERIFYING/FINALIZED
            boolean shouldSyncHtml = outcome.shouldSyncHtml()
                    && (outcome.newlyCompletedPrize()
                    || outcome.correctedCompletedPrize()
                    || state.phase() == LivePhase.VERIFYING
                    || state.phase() == LivePhase.FINALIZED);
            if (shouldSyncHtml && publishService != null) {
                try {
                    Map<String, Map<String, List<String>>> completed = state.completedPrizesByStation();
                    String syncResult = publishService.syncFromLive(
                            task, date, completed, state.phase() == LivePhase.FINALIZED);
                    htmlSyncs++;
                    log.info("LIVE->HTML sync {} {}: {}", task, date, syncResult);
                } catch (RuntimeException e) {
                    // Không làm gãy vòng lặp JSON live nếu đồng bộ HTML tạm thời lỗi; nhịp sau hoặc PublishFunction sẽ gộp lại.
                    log.warn("LIVE->HTML sync lỗi cho {} {} (bỏ qua, giữ live JSON): {}", task, date, e.toString());
                }
            }

            if (state.phase() == LivePhase.FINALIZED) {
                log.info("LIVE {} {}: đã FINALIZED sau {} nhịp (jsonWrites={}, htmlSyncs={}).",
                        task, date, ticks, updatesPublished, htmlSyncs);
                return "FINALIZED:ticks=" + ticks + ",writes=" + updatesPublished + ",htmlSyncs=" + htmlSyncs;
            }

            long elapsedTickMs = clock.millis() - tickStartMs;
            long sleepMs = Math.max(0L, intervalMs - elapsedTickMs);
            if (clock.millis() + sleepMs >= deadlineMs) {
                break;
            }
            if (sleepMs > 0) {
                try {
                    sleeper.sleepMillis(sleepMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        return "OK:phase=" + state.phase()
                + ",rev=" + state.revision()
                + ",filled=" + state.filledSlots() + "/" + state.totalSlots()
                + ",ticks=" + ticks
                + ",writes=" + updatesPublished
                + ",htmlSyncs=" + htmlSyncs;
    }
}
