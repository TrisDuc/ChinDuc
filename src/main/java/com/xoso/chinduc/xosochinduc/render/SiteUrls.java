package com.xoso.chinduc.xosochinduc.render;

/**
 * Quy tắc URL công khai của site — NƠI DUY NHẤT: generator dùng để in thẻ canonical, publisher dùng để ghi sitemap.xml
 * và robots.txt. Domain lấy từ biến môi trường {@code SITE_BASE_URL} (ví dụ {@code https://xosochinduc.vn}); không đặt
 * thì mọi chức năng SEO phụ thuộc domain (canonical, sitemap, robots) tự tắt, trang vẫn sinh bình thường.
 */
public final class SiteUrls {

    private SiteUrls() {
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
        return "index.html".equals(p) ? baseUrl + "/" : baseUrl + "/" + p;
    }

    /** Nội dung robots.txt: cho phép thu thập toàn bộ (CSS/JS phải đọc được) và khai báo sitemap. */
    public static String robotsTxt(String baseUrl) {
        return "User-agent: *\nAllow: /\n\nSitemap: " + baseUrl + "/sitemap.xml\n";
    }
}
