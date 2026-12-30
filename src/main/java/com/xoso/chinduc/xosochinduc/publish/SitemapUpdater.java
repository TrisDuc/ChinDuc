package com.xoso.chinduc.xosochinduc.publish;

import com.xoso.chinduc.xosochinduc.render.SiteUrls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cập nhật sitemap sau mỗi lần upload thành công. Mỗi lần Lambda chỉ sinh trang của MỘT miền, nên sitemap được
 * xây TÍCH LŨY trên S3 thay vì sinh lại từ đầu:
 * <ul>
 *   <li>{@code sitemaps/yyyy-MM-dd.xml}: các trang lưu theo ngày của ngày đó (gộp với nội dung đã có trên S3);</li>
 *   <li>{@code sitemaps/main.xml}: các trang "mới nhất" (trang chủ, xsmb/index.html, …) và các trang thông tin tĩnh
 *       (liên hệ, chính sách, điều khoản) nếu chúng đã có trên S3;</li>
 *   <li>{@code sitemap.xml}: sitemap index liệt kê mọi file trong {@code sitemaps/} (mỗi ngày một file, xa dưới giới hạn
 *       50.000 URL/file và 50.000 file/index của Google);</li>
 *   <li>{@code robots.txt}: trỏ tới {@code sitemap.xml}.</li>
 * </ul>
 * {@code lastmod} chỉ đổi khi NỘI DUNG trang thật sự đổi. Mỗi file sitemap được đọc rồi ghi có điều kiện (If-Match theo ETag) và
 * thử lại khi trùng với lần chạy khác, nên hai Lambda chạy chồng nhau không làm mất URL của nhau.
 * Chạy SAU khi upload trang đã xác nhận nên sitemap không bao giờ chứa URL chưa tồn tại. Lỗi ở đây không được làm hỏng
 * việc publish kết quả (caller bắt và chỉ ghi cảnh báo). Chạy lại nhiều lần cho cùng dữ liệu cho cùng kết quả (idempotent).
 */
public class SitemapUpdater {

    private static final Logger log = LoggerFactory.getLogger(SitemapUpdater.class);
    private static final Pattern ARCHIVE_DATE = Pattern.compile("(\\d{4})/(\\d{2})/(\\d{2})/index\\.html$");
    private static final Pattern URL_ENTRY = Pattern.compile(
            "<url>\\s*<loc>(.*?)</loc>\\s*<lastmod>(.*?)</lastmod>\\s*</url>", Pattern.DOTALL);
    private static final String SITEMAP_DIR = "sitemaps/";
    private static final String MAIN_FILE = SITEMAP_DIR + "main.xml";
    private static final DateTimeFormatter LASTMOD = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
    private static final int MAX_ATTEMPTS = 3;
    /** Trang thông tin tĩnh (do Scope.ALL sinh) — được thêm vào main.xml khi đã tồn tại trên S3. */
    static final List<String> STATIC_PAGES = List.of(
            "truc-tiep/index.html",
            "lien-he.html",
            "chinh-sach-bao-mat.html",
            "dieu-khoan-su-dung.html");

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

    /** @param uploadedKeys các S3 key vừa upload thành công; tất cả đều được coi là đã đổi nội dung */
    public void update(Collection<String> uploadedKeys, ZonedDateTime now) {
        update(uploadedKeys, uploadedKeys, now);
    }

    /**
     * @param allKeys     mọi S3 key của lần sinh vừa xong (đã có trên S3); URL chưa có trong sitemap sẽ được thêm
     * @param changedKeys các key có nội dung mới/đổi — chỉ những URL này được cập nhật {@code lastmod}
     */
    public void update(Collection<String> allKeys, Collection<String> changedKeys, ZonedDateTime now) {
        String lastmod = now.truncatedTo(ChronoUnit.SECONDS).format(LASTMOD);
        Set<String> changed = new HashSet<>(changedKeys);

        // Chỉ trang HTML công khai: bỏ 404.html và mọi file không phải HTML.
        Map<String, List<String>> byFile = new TreeMap<>();
        for (String key : allKeys) {
            if (!key.endsWith(".html") || key.equals("404.html")) {
                continue;
            }
            byFile.computeIfAbsent(sitemapFileOf(key), k -> new ArrayList<>()).add(key);
        }
        byFile.computeIfAbsent(MAIN_FILE, k -> new ArrayList<>());          // luôn xét main.xml để bổ sung trang tĩnh

        boolean anyWritten = false;
        for (Map.Entry<String, List<String>> e : byFile.entrySet()) {
            anyWritten |= updateFile(e.getKey(), e.getValue(), changed, lastmod);
        }
        if (anyWritten) {
            put("sitemap.xml", renderIndex(), "application/xml; charset=utf-8");
            put("robots.txt", SiteUrls.robotsTxt(baseUrl), "text/plain; charset=utf-8");
        }
        log.info("Đã cập nhật sitemap ({} file con xét, {})", byFile.size(), anyWritten ? "có thay đổi" : "không thay đổi");
    }

    /** @return true nếu file được ghi (có thay đổi) */
    private boolean updateFile(String file, List<String> keys, Set<String> changed, String lastmod) {
        for (int attempt = 1; ; attempt++) {
            Existing existing = readExisting(file);
            Map<String, String> urls = new LinkedHashMap<>();
            existing.urls().forEach((url, modified) -> {
                String prefix = baseUrl + "/";
                String loc = url.startsWith(prefix) && url.endsWith("/index.html")
                        ? SiteUrls.canonical(baseUrl, url.substring(prefix.length())) : url;
                urls.merge(loc, modified, (x, y) -> x.compareTo(y) >= 0 ? x : y);
            });
            for (String key : keys) {
                String loc = SiteUrls.canonical(baseUrl, key);
                if (changed.contains(key)) {
                    urls.put(loc, lastmod);                                  // nội dung đổi: lastmod mới
                } else {
                    urls.putIfAbsent(loc, lastmod);                          // không đổi: giữ lastmod cũ (nếu chưa có thì thêm)
                }
            }
            if (MAIN_FILE.equals(file)) {
                for (String page : STATIC_PAGES) {
                    String loc = SiteUrls.canonical(baseUrl, page);
                    if (!urls.containsKey(loc) && objectExists(page)) {
                        urls.put(loc, lastmod);
                    }
                }
            }
            if (urls.equals(existing.urls())) {
                return false;
            }
            try {
                putConditional(file, renderUrlset(urls), existing.etag());
                return true;
            } catch (S3Exception ex) {
                boolean conflict = ex.statusCode() == 412 || ex.statusCode() == 409;
                if (!conflict || attempt >= MAX_ATTEMPTS) {
                    throw ex;
                }
                log.warn("{} bị lần chạy khác thay đổi (lần {}/{}), đọc lại và gộp lại.", file, attempt, MAX_ATTEMPTS);
            }
        }
    }

    /** Trang theo ngày → sitemaps/yyyy-MM-dd.xml; các trang còn lại ("mới nhất") → sitemaps/main.xml. */
    static String sitemapFileOf(String key) {
        Matcher m = ARCHIVE_DATE.matcher(key);
        return m.find() ? SITEMAP_DIR + m.group(1) + "-" + m.group(2) + "-" + m.group(3) + ".xml" : MAIN_FILE;
    }

    private record Existing(Map<String, String> urls, String etag) {
    }

    private Existing readExisting(String key) {
        Map<String, String> urls = new LinkedHashMap<>();
        try {
            ResponseBytes<GetObjectResponse> object = s3.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(bucket).key(key).build());
            Matcher m = URL_ENTRY.matcher(object.asString(StandardCharsets.UTF_8));
            while (m.find()) {
                urls.put(unescape(m.group(1).trim()), m.group(2).trim());
            }
            return new Existing(urls, object.response().eTag());
        } catch (NoSuchKeyException e) {
            return new Existing(urls, null);                                 // chưa có: bắt đầu file mới
        }
    }

    private boolean objectExists(String key) {
        try {
            s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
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

    private void putConditional(String key, String body, String expectedEtag) {
        PutObjectRequest.Builder request = PutObjectRequest.builder().bucket(bucket).key(key)
                .contentType("application/xml; charset=utf-8").cacheControl(cacheControl);
        if (expectedEtag == null) {
            request.ifNoneMatch("*");
        } else {
            request.ifMatch(expectedEtag);
        }
        s3.putObject(request.build(), RequestBody.fromString(body, StandardCharsets.UTF_8));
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
