package com.xoso.chinduc.xosochinduc.render;

import com.xoso.chinduc.xosochinduc.data.SampleResultProvider;
import com.xoso.chinduc.xosochinduc.news.NewsArticle;
import com.xoso.chinduc.xosochinduc.news.NewsHtmlRenderer;
import org.junit.jupiter.api.Test;
import java.util.List;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LivePageGeneratorTest {

    private static final Pattern INTERNAL_REF = Pattern.compile("(?:href|src)=\"([^\"]+)\"");

    @Test
    void generatesLivePageWithValidAssetVersionCanonicalAndNoBrokenInternalLinks() throws IOException {
        Path staticDir = Path.of("src/main/resources/static");
        String expectedVersion = AssetVersion.resolve(staticDir);
        // Đảm bảo Lambda (classpath) và build local (filesystem) tính ra CÙNG MỘT assetVersion
        assertTrue(expectedVersion.equals(AssetVersion.resolve(null)),
                "AssetVersion từ filesystem và classpath phải trùng khớp 100%");
        Path out = Files.createTempDirectory("xoso-live-site");

        LocalDate sat = LocalDate.of(2026, 12, 26); // Thứ Bảy: TP.HCM, Long An, Bình Phước, Hậu Giang | Đà Nẵng, Quảng Ngãi, Đắk Nông
        var generator = new StaticSiteMinhNgocGenerator(new SampleResultProvider(), out, staticDir, "https://vesochinduc.com");
        generator.generate(sat.minusWeeks(1));
        generator.generate(sat);

        if (SiteUrls.cleanUrlsEnabled()) {
            try (var paths = Files.walk(out)) {
                for (Path file : paths.filter(f -> f.toString().endsWith(".html")).toList()) {
                    String page = Files.readString(file);
                    assertFalse(page.matches("(?s).*(?:href|content|data-latest|src)=\"[^\"]*index\\.html.*"), file.toString());
                    assertFalse(page.matches("(?s).*href=\"[^\"]*/\\d{4}/\\d{2}/\\d{2}/\" data-nav=.*"), file.toString());
                }
            }
        }

        Path livePage = out.resolve("truc-tiep/index.html");
        assertTrue(Files.isRegularFile(livePage), "truc-tiep/index.html phải được sinh ra");

        String html = Files.readString(livePage);
        assertTrue(html.contains("../css/styles.css?v=" + expectedVersion), "thiếu styles.css có assetVersion");
        assertTrue(html.contains("../css/live.css?v=" + expectedVersion), "thiếu live.css có assetVersion");
        assertTrue(html.contains("../js/live.js?v=" + expectedVersion), "thiếu live.js có assetVersion");
        assertTrue(html.contains("../js/print.js?v=" + expectedVersion), "thiếu print.js có assetVersion");
        assertTrue(html.contains("<link rel=\"canonical\" href=\"https://vesochinduc.com/truc-tiep/" + (SiteUrls.cleanUrlsEnabled() ? "" : "index.html") + "\""),
                "thiếu canonical hợp lệ");
        assertTrue(html.contains("data-nav=\"LIVE\"") && html.contains("is-active"),
                "mục Trực tiếp trên nav phải active");
        assertTrue(html.contains("TP.HCM"), "phải có sẵn danh sách đài hôm nay cho SEO");
        assertTrue(html.contains("Đà Nẵng"), "phải có sẵn lịch Miền Trung hôm nay");
        assertFalse(html.contains("@{"), "không được sót cú pháp Thymeleaf @{...}");

        // Kiểm tra mọi link/asset tương đối trong truc-tiep/index.html đều tồn tại thực sự trong output/
        Path liveDir = livePage.getParent();
        Matcher m = INTERNAL_REF.matcher(html);
        while (m.find()) {
            String ref = m.group(1);
            if (ref.startsWith("http://") || ref.startsWith("https://")
                    || ref.startsWith("tel:") || ref.startsWith("mailto:") || ref.startsWith("#")) {
                continue;
            }
            String cleanPath = ref.split("[?#]", 2)[0];
            if (cleanPath.isEmpty() || cleanPath.endsWith("tin-tuc/index.html") || cleanPath.endsWith("tin-tuc/")) {
                // tin-tuc/index.html được sinh bởi NewsApiHandler trên S3, không do StaticSiteMinhNgocGenerator sinh
                continue;
            }
            Path resolved = liveDir.resolve(cleanPath).normalize();
            if (cleanPath.endsWith("/")) resolved = resolved.resolve("index.html");
            assertTrue(Files.isRegularFile(resolved), "Liên kết chết trong truc-tiep/index.html: " + ref + " -> " + resolved);
        }

        // Trang chủ chỉ có dải live-strip siêu nhẹ, KHÔNG tải live.js hay live.css
        String homeHtml = Files.readString(out.resolve("index.html"));
        assertTrue(homeHtml.contains("data-live-strip"), "trang chủ phải có dải thông báo live siêu nhẹ");
        assertTrue(homeHtml.contains("truc-tiep/"), "trang chủ phải có liên kết tới /truc-tiep/");
        assertFalse(homeHtml.contains("js/live.js"), "trang chủ tuyệt đối không tải js/live.js");
        assertFalse(homeHtml.contains("css/live.css"), "trang chủ tuyệt đối không tải css/live.css");
    }

    @Test
    void linksKeepQueryFragmentAndExternalSites() {
        assertTrue(SiteUrls.cleanLinks("<a href=\"../index.html?x=1#frag\">").contains("../?x=1#frag"));
        assertTrue(SiteUrls.cleanHref("https://example.org/index.html").endsWith("/index.html"));
        assertTrue(SiteUrls.cleanHref("lien-he.html").equals("lien-he.html"));
        assertTrue(SiteUrls.cleanHref("index.html#main").equals("./#main"));
    }

    @Test
    void newsUsesSameCanonicalAndInternalLinks() {
        var renderer = new NewsHtmlRenderer();
        String domain = "https://example.org";
        String time = "2026-01-01T00:00:00Z";
        var article = new NewsArticle("demo", "Tin", "Tóm tắt", "", "<p>Test</p>", time, time);
        String list = renderer.renderListPage(List.of(article), domain);
        String detail = renderer.renderDetailPage(article, List.of(article), domain, "");
        String url = SiteUrls.canonical(domain, "tin-tuc/demo/index.html");
        assertTrue(detail.contains("href=\"" + url + "\""));
        assertTrue(list.contains("href=\".." + url.substring(domain.length()) + "\""));
        assertTrue(url.equals(domain + article.toMap(false).get("publicPath")));
    }
}
