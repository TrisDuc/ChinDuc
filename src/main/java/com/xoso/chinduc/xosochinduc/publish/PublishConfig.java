package com.xoso.chinduc.xosochinduc.publish;

import com.xoso.chinduc.xosochinduc.render.SiteUrls;

import java.nio.file.Path;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Cấu hình Lambda, đọc từ biến môi trường (khai báo trong template.yaml). Không hardcode giờ, bucket hay Cache-Control.
 * {@code siteBaseUrl} (biến SITE_BASE_URL, ví dụ https://xosochinduc.vn) có thể null: khi đó bỏ qua canonical, sitemap, robots.
 */
public record PublishConfig(
        String bucket,
        Path outputDir,
        Map<PublishTask, TimeWindow> windows,
        String shortCacheControl,
        String longCacheControl,
        String siteBaseUrl) {

    /** Khung giờ (giờ Việt Nam) mà tác vụ được phép chạy; ngoài khung giờ Lambda thoát ngay, không gọi API. */
    public record TimeWindow(LocalTime start, LocalTime end) {

        /** Định dạng "HH:mm-HH:mm", ví dụ "16:15-17:30". */
        static TimeWindow parse(String text) {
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

    public static PublishConfig fromEnv() {
        return from(System::getenv);
    }

    static PublishConfig from(Function<String, String> env) {
        Map<PublishTask, TimeWindow> windows = new EnumMap<>(PublishTask.class);
        windows.put(PublishTask.SOUTH, TimeWindow.parse(optional(env, "WINDOW_SOUTH", "16:10-17:30")));
        windows.put(PublishTask.CENTRAL, TimeWindow.parse(optional(env, "WINDOW_CENTRAL", "17:10-18:30")));
        windows.put(PublishTask.NORTH, TimeWindow.parse(optional(env, "WINDOW_NORTH", "18:10-19:30")));
        return new PublishConfig(
                required(env, "SITE_BUCKET"),
                Path.of(optional(env, "OUTPUT_DIR", "/tmp/site")),
                windows,
                optional(env, "CACHE_CONTROL_SHORT", "no-cache, max-age=0, must-revalidate"),
                optional(env, "CACHE_CONTROL_LONG", "no-cache, max-age=0, must-revalidate"),
                SiteUrls.normalizeBase(env.apply("SITE_BASE_URL")));     // tuỳ chọn: thiếu thì không canonical/sitemap/robots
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
}
