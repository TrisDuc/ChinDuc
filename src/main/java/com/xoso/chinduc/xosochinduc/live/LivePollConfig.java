package com.xoso.chinduc.xosochinduc.live;

import com.xoso.chinduc.xosochinduc.publish.PublishTask;
import com.xoso.chinduc.xosochinduc.render.SiteUrls;

import java.nio.file.Path;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Cấu hình cho Lambda {@code LivePollFunction}, đọc từ biến môi trường (khai báo trong {@code template.yaml}).
 */
public record LivePollConfig(
        String bucket,
        Path outputDir,
        Map<PublishTask, TimeWindow> windows,
        int pollIntervalSeconds,
        int maxRunSeconds,
        long verifyGraceSeconds,
        String secondarySourceUrl,
        String secondarySourceApiKey,
        String shortCacheControl,
        String longCacheControl,
        String siteBaseUrl) {

    public static final int MIN_POLL_INTERVAL_SECONDS = 5;
    public static final int DEFAULT_POLL_INTERVAL_SECONDS = 6;
    public static final int DEFAULT_MAX_RUN_SECONDS = 52;
    public static final long DEFAULT_VERIFY_GRACE_SECONDS = 180L;

    public record TimeWindow(LocalTime start, LocalTime end) {
        public static TimeWindow parse(String text) {
            String[] parts = text.trim().split("-");
            if (parts.length != 2) {
                throw new IllegalArgumentException("Khung giờ phải có dạng HH:mm-HH:mm, nhận được: " + text);
            }
            return new TimeWindow(LocalTime.parse(parts[0].trim()), LocalTime.parse(parts[1].trim()));
        }

        public boolean contains(LocalTime t) {
            return !t.isBefore(start) && !t.isAfter(end);
        }
    }

    public static LivePollConfig fromEnv() {
        return from(System::getenv);
    }

    public static LivePollConfig from(Function<String, String> env) {
        Map<PublishTask, TimeWindow> windows = new EnumMap<>(PublishTask.class);
        windows.put(PublishTask.SOUTH, TimeWindow.parse(optional(env, "LIVE_WINDOW_SOUTH", "16:12-16:50")));
        windows.put(PublishTask.CENTRAL, TimeWindow.parse(optional(env, "LIVE_WINDOW_CENTRAL", "17:12-17:50")));
        windows.put(PublishTask.NORTH, TimeWindow.parse(optional(env, "LIVE_WINDOW_NORTH", "18:12-18:50")));

        int interval = Math.max(MIN_POLL_INTERVAL_SECONDS,
                parseInt(env.apply("LIVE_POLL_INTERVAL_SECONDS"), DEFAULT_POLL_INTERVAL_SECONDS));
        int maxRun = Math.max(5, Math.min(65,
                parseInt(env.apply("LIVE_MAX_RUN_SECONDS"), DEFAULT_MAX_RUN_SECONDS)));
        long verifyGrace = Math.max(0L,
                parseLong(env.apply("LIVE_VERIFY_GRACE_SECONDS"), DEFAULT_VERIFY_GRACE_SECONDS));

        String secondaryUrl = optional(env, "LIVE_SECONDARY_SOURCE_URL", "");
        String secondaryKey = optional(env, "LIVE_SECONDARY_SOURCE_API_KEY",
                optional(env, "XOSO_API_KEY", ""));

        return new LivePollConfig(
                required(env, "SITE_BUCKET"),
                Path.of(optional(env, "OUTPUT_DIR", "/tmp/site-live")),
                windows,
                interval,
                maxRun,
                verifyGrace,
                secondaryUrl,
                secondaryKey,
                optional(env, "CACHE_CONTROL_SHORT", "no-cache, max-age=0, must-revalidate"),
                optional(env, "CACHE_CONTROL_LONG", "no-cache, max-age=0, must-revalidate"),
                SiteUrls.normalizeBase(env.apply("SITE_BASE_URL"))
        );
    }

    private static String required(Function<String, String> env, String name) {
        String v = env.apply(name);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("Thiếu biến môi trường bắt buộc: " + name);
        }
        return v.trim();
    }

    private static String optional(Function<String, String> env, String name, String fallback) {
        String v = env.apply(name);
        return v == null || v.isBlank() ? fallback : v.trim();
    }

    private static int parseInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long parseLong(String raw, long fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
