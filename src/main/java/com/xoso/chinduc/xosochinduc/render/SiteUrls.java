package com.xoso.chinduc.xosochinduc.render;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Quy tắc URL công khai của site — NƠI DUY NHẤT: generator dùng để in thẻ canonical, publisher dùng để ghi sitemap.xml
 * và robots.txt. Domain lấy từ biến môi trường {@code SITE_BASE_URL} (ví dụ {@code https://xosochinduc.vn}); không đặt
 * thì mọi chức năng SEO phụ thuộc domain (canonical, sitemap, robots) tự tắt, trang vẫn sinh bình thường.
 */
public final class SiteUrls {

    private SiteUrls() {
    }

    /** Liên kết {@code href="…"} trong HTML đã render (dùng để đổi "…/index.html" thành "…/" khi bật URL sạch). */
    private static final Pattern HREF = Pattern.compile("((?:href|data-latest)=\")([^\"]*)(\")");

    /**
     * URL sạch (bỏ "index.html"): bật bằng biến môi trường {@code CLEAN_URLS=true}. CHỈ bật sau khi CloudFront đã gắn function
     * {@code template.yaml} (rewrite thư mục → index.html), nếu không mọi liên kết thư mục sẽ lỗi 403/404.
     * Local mặc định bật. Lambda nhận giá trị tường minh từ SAM.
     */
    public static boolean cleanUrlsEnabled() {
        String v = System.getenv("CLEAN_URLS");
        return v == null || Boolean.parseBoolean(v.trim());
    }

    /**
     * Đổi liên kết nội bộ tương đối kết thúc bằng {@code index.html} thành đường dẫn thư mục
     * ({@code ../xsmb/2026/11/19/index.html} → {@code ../xsmb/2026/11/19/}; {@code index.html?region=MN} → {@code ./?region=MN}).
     * Bỏ qua liên kết tuyệt đối tới domain khác, mailto:, tel:, javascript:, # và protocol-relative.
     */
    public static String publicHtml(String html, String baseUrl) {
        if (!cleanUrlsEnabled()) return html;
        String base = normalizeBase(baseUrl);
        return rewriteLinks(html, base);
    }

    public static String cleanLinks(String html) {
        return rewriteLinks(html, null);
    }

    private static String rewriteLinks(String html, String base) {
        Matcher m = HREF.matcher(html);
        StringBuilder sb = new StringBuilder(html.length());
        while (m.find()) {
            String href = m.group(2);
            String publicHref = base != null && href.startsWith(base + "/")
                    ? base + cleanHref(href.substring(base.length())) : cleanHref(href);
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + publicHref + m.group(3)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String cleanHref(String href) {
        if (href.isEmpty() || href.startsWith("#") || href.startsWith("//") || href.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) {
            return href;
        }
        int cut = href.length();
        int q = href.indexOf('?');
        int h = href.indexOf('#');
        if (q >= 0) cut = Math.min(cut, q);
        if (h >= 0) cut = Math.min(cut, h);
        String path = href.substring(0, cut);
        String rest = href.substring(cut);
        if ("index.html".equals(path)) {
            return "./" + rest;
        }
        if (path.endsWith("/index.html")) {
            return path.substring(0, path.length() - "index.html".length()) + rest;
        }
        return href;
    }

    /** Chuẩn hoá domain: bỏ khoảng trắng và dấu "/" cuối; rỗng → null; không phải http(s) → lỗi rõ ràng. */
    public static String normalizeBase(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (!s.startsWith("https://") && !s.startsWith("http://")) {
            throw new IllegalArgumentException("SITE_BASE_URL phải bắt đầu bằng https:// (hoặc http://), nhận được: " + raw);
        }
        return s;
    }

    /**
     * URL canonical của một file trong site. Giữ đúng đường dẫn file mà các liên kết nội bộ đang dùng
     * ({@code xsmb/2026/11/19/index.html}); riêng trang gốc {@code index.html} là {@code https://domain/}.
     * Nếu sau này CloudFront rewrite thư mục (bỏ "index.html") thì đổi ở đây là mọi trang cập nhật theo.
     */
    public static String canonical(String baseUrl, String relativePath) {
        if (baseUrl == null) {
            return null;
        }
        String p = relativePath.replace('\\', '/');
        if (p.startsWith("/")) {
            p = p.substring(1);
        }
        if ("index.html".equals(p)) {
            return baseUrl + "/";
        }
        if (cleanUrlsEnabled() && p.endsWith("/index.html")) {
            return baseUrl + "/" + p.substring(0, p.length() - "index.html".length());      // URL sạch: thư mục có "/" cuối
        }
        return baseUrl + "/" + p;
    }

    /** Nội dung robots.txt: cho phép thu thập toàn bộ (CSS/JS phải đọc được) và khai báo sitemap. */
    public static String robotsTxt(String baseUrl) {
        return "User-agent: *\nAllow: /\n\nSitemap: " + baseUrl + "/sitemap.xml\n";
    }
}
