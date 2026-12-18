package com.xoso.chinduc.xosochinduc.news;

import java.text.Normalizer;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Mô hình bài viết Tin tức lưu trong DynamoDB ({@code xoso-chinduc-news}).
 */
public record NewsArticle(
        String slug,
        String title,
        String summary,
        String coverUrl,
        String contentHtml,
        String createdAt,
        String updatedAt,
        long likes,
        long dislikes
) {
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DISPLAY_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    public String createdAtDisplay() {
        return formatVn(createdAt);
    }

    public String updatedAtDisplay() {
        return formatVn(updatedAt);
    }

    private static String formatVn(String iso) {
        if (iso == null || iso.isBlank()) return "";
        try {
            return Instant.parse(iso).atZone(VN_ZONE).format(DISPLAY_FMT);
        } catch (Exception e) {
            return iso;
        }
    }

    public Map<String, Object> toMap(boolean includeContent) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("slug", slug);
        m.put("title", title);
        m.put("summary", summary != null ? summary : "");
        m.put("coverUrl", coverUrl != null ? coverUrl : "");
        if (includeContent) {
            m.put("contentHtml", contentHtml != null ? contentHtml : "");
        }
        m.put("createdAt", createdAt != null ? createdAt : "");
        m.put("updatedAt", updatedAt != null ? updatedAt : "");
        m.put("createdAtDisplay", createdAtDisplay());
        m.put("updatedAtDisplay", updatedAtDisplay());
        m.put("likes", likes);
        m.put("dislikes", dislikes);
        m.put("publicPath", "/tin-tuc/" + slug + "/index.html");
        return m;
    }

    /** Chuẩn hóa tiêu đề tiếng Việt thành slug URL an toàn (chỉ [a-z0-9-]). */
    public static String slugify(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String s = raw.trim()
                .replace('đ', 'd')
                .replace('Đ', 'D');
        s = Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        s = s.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (s.length() > 96) {
            s = s.substring(0, 96).replaceAll("-+$", "");
        }
        return s;
    }
}
