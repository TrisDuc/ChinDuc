package com.xoso.chinduc.xosochinduc.publish;

import com.xoso.chinduc.xosochinduc.render.SiteUrls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cập nhật sitemap sau mỗi lần upload thành công. Mỗi lần Lambda chỉ sinh trang của MỘT miền, nên sitemap được
 * xây TÍCH LŨY trên S3 thay vì sinh lại từ đầu:
 * <ul>
 *   <li>{@code sitemaps/yyyy-MM-dd.xml}: các trang lưu theo ngày của ngày đó (gộp với nội dung đã có trên S3);</li>
 *   <li>{@code sitemaps/main.xml}: các trang "mới nhất" (trang chủ, xsmb/index.html, …);</li>
 *   <li>{@code sitemap.xml}: sitemap index liệt kê mọi file trong {@code sitemaps/} (mỗi ngày một file, xa dưới giới hạn
 *       50.000 URL/file và 50.000 file/index của Google);</li>
 *   <li>{@code robots.txt}: trỏ tới {@code sitemap.xml}.</li>
 * </ul>
 * Chạy SAU khi upload trang đã xác nhận nên sitemap không bao giờ chứa URL chưa tồn tại. Lỗi ở đây không được làm hỏng
 * việc publish kết quả (caller bắt và chỉ ghi cảnh báo). Chạy lại nhiều lần cho cùng dữ liệu cho cùng kết quả (idempotent).
 */
public class SitemapUpdater {

    private static final Logger log = LoggerFactory.getLogger(SitemapUpdater.class);
    private static final Pattern ARCHIVE_DATE = Pattern.compile("(\\d{4})/(\\d{2})/(\\d{2})/index\\.html$");
    private static final Pattern URL_ENTRY = Pattern.compile(
            "<url>\\s*<loc>(.*?)</loc>\\s*<lastmod>(.*?)</lastmod>\\s*</url>", Pattern.DOTALL);
    private static final String SITEMAP_DIR = "sitemaps/";
    private static final DateTimeFormatter LASTMOD = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final S3Client s3;
    private final String bucket;
    private final String baseUrl;
    private final String cacheControl;

    /** @param baseUrl đã chuẩn hoá bởi {@link SiteUrls#normalizeBase(String)}, không null */
    public SitemapUpdater(S3Client s3, String bucket, String baseUrl, String cacheControl) {
        this.s3 = s3;
        this.bucket = bucket;
        this.baseUrl = baseUrl;
        this.cacheControl = cacheControl;
    }

    /** @param uploadedKeys các S3 key vừa upload thành công trong lần chạy này */
    public void update(Collection<String> uploadedKeys, ZonedDateTime now) {
        String lastmod = now.truncatedTo(ChronoUnit.SECONDS).format(LASTMOD);

        // Chỉ trang HTML công khai: bỏ 404.html và mọi file không phải HTML.
        Map<String, List<String>> byFile = new TreeMap<>();
        for (String key : uploadedKeys) {
            if (!key.endsWith(".html") || key.equals("404.html")) {
                continue;
            }
            byFile.computeIfAbsent(sitemapFileOf(key), k -> new ArrayList<>()).add(key);
        }
        for (Map.Entry<String, List<String>> e : byFile.entrySet()) {
            Map<String, String> urls = readExisting(e.getKey());                    // loc → lastmod đã có
            for (String key : e.getValue()) {
                urls.put(SiteUrls.canonical(baseUrl, key), lastmod);                // trang vừa cập nhật: lastmod mới
            }
            put(e.getKey(), renderUrlset(urls), "application/xml; charset=utf-8");
        }

        put("sitemap.xml", renderIndex(), "application/xml; charset=utf-8");
        put("robots.txt", SiteUrls.robotsTxt(baseUrl), "text/plain; charset=utf-8");
        log.info("Đã cập nhật sitemap ({} file con) và robots.txt", byFile.size());
    }

    /** Trang theo ngày → sitemaps/yyyy-MM-dd.xml; các trang còn lại ("mới nhất") → sitemaps/main.xml. */
    static String sitemapFileOf(String key) {
        Matcher m = ARCHIVE_DATE.matcher(key);
        return m.find() ? SITEMAP_DIR + m.group(1) + "-" + m.group(2) + "-" + m.group(3) + ".xml" : SITEMAP_DIR + "main.xml";
    }

    private Map<String, String> readExisting(String key) {
        Map<String, String> urls = new LinkedHashMap<>();
        try {
            String xml = s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build())
                    .asString(StandardCharsets.UTF_8);
            Matcher m = URL_ENTRY.matcher(xml);
            while (m.find()) {
                urls.put(unescape(m.group(1).trim()), m.group(2).trim());
            }
        } catch (NoSuchKeyException e) {
            // chưa có: bắt đầu file mới
        }
        return urls;
    }

    private String renderUrlset(Map<String, String> urls) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        urls.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(u -> sb
                .append("  <url>\n    <loc>").append(escape(u.getKey())).append("</loc>\n    <lastmod>")
                .append(u.getValue()).append("</lastmod>\n  </url>\n"));
        return sb.append("</urlset>\n").toString();
    }

    /** Liệt kê mọi sitemap con đang có trên S3 (kể cả file vừa ghi) làm sitemap index. */
    private String renderIndex() {
        List<S3Object> files = new ArrayList<>();
        s3.listObjectsV2Paginator(ListObjectsV2Request.builder().bucket(bucket).prefix(SITEMAP_DIR).build())
                .contents().forEach(o -> {
                    if (o.key().endsWith(".xml")) {
                        files.add(o);
                    }
                });
        files.sort(Comparator.comparing(S3Object::key).reversed());               // ngày mới nhất lên trước
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<sitemapindex xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        for (S3Object o : files) {
            sb.append("  <sitemap>\n    <loc>").append(escape(baseUrl + "/" + o.key())).append("</loc>\n    <lastmod>")
                    .append(o.lastModified().atZone(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS).format(LASTMOD))
                    .append("</lastmod>\n  </sitemap>\n");
        }
        return sb.append("</sitemapindex>\n").toString();
    }

    private void put(String key, String body, String contentType) {
        s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType)
                .cacheControl(cacheControl).build(), RequestBody.fromString(body, StandardCharsets.UTF_8));
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }
}
