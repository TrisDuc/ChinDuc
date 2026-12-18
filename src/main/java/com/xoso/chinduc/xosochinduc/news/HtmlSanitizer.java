package com.xoso.chinduc.xosochinduc.news;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Lọc HTML bài viết phía server bằng Jsoup: giữ định dạng soạn thảo kiểu Word/TinyMCE
 * (font, cỡ chữ, màu, căn lề, bảng, ảnh, link) nhưng chặn tuyệt đối script/event/iframe nguy hiểm.
 */
public final class HtmlSanitizer {

    private static final Set<String> ALLOWED_CSS_PROPS = Set.of(
            "color", "background-color", "font-family", "font-size", "font-weight", "font-style",
            "text-align", "text-decoration", "line-height", "letter-spacing",
            "margin", "margin-top", "margin-bottom", "margin-left", "margin-right",
            "padding", "padding-top", "padding-bottom", "padding-left", "padding-right",
            "border", "border-collapse", "border-color", "border-width", "border-style",
            "width", "max-width", "height", "list-style-type", "vertical-align"
    );
    private static final Pattern DANGEROUS_CSS = Pattern.compile("(?i)(javascript:|expression\\s*\\(|url\\s*\\(|@import|behavior)");

    private static final Safelist SAFELIST = Safelist.relaxed()
            .addTags("span", "div", "s", "strike", "u", "hr", "figure", "figcaption", "mark", "colgroup", "col")
            .addAttributes(":all", "style", "class")
            .addAttributes("a", "href", "title", "target", "rel")
            .addAttributes("img", "src", "alt", "title", "width", "height", "loading")
            .addAttributes("td", "colspan", "rowspan", "align", "valign")
            .addAttributes("th", "colspan", "rowspan", "align", "valign")
            .addAttributes("table", "border", "cellpadding", "cellspacing")
            .addProtocols("a", "href", "http", "https", "mailto", "tel")
            .addProtocols("img", "src", "http", "https")
            .preserveRelativeLinks(true);

    private HtmlSanitizer() {
    }

    public static String sanitize(String rawHtml) {
        if (rawHtml == null || rawHtml.isBlank()) {
            return "";
        }
        String cleaned = Jsoup.clean(rawHtml, "https://vesochinduc.com", SAFELIST);
        Document doc = Jsoup.parseBodyFragment(cleaned);
        doc.outputSettings().prettyPrint(false);

        for (Element el : doc.body().getAllElements()) {
            if (el.hasAttr("style")) {
                String safeStyle = filterStyle(el.attr("style"));
                if (safeStyle.isEmpty()) {
                    el.removeAttr("style");
                } else {
                    el.attr("style", safeStyle);
                }
            }
            if ("a".equalsIgnoreCase(el.tagName())) {
                String href = el.attr("href").trim();
                if (!href.isEmpty() && !isSafeUrl(href)) {
                    el.removeAttr("href");
                }
                if ("_blank".equalsIgnoreCase(el.attr("target"))) {
                    el.attr("rel", "noopener noreferrer");
                }
            }
            if ("img".equalsIgnoreCase(el.tagName())) {
                String src = el.attr("src").trim();
                if (!src.isEmpty() && !isSafeUrl(src)) {
                    el.remove();
                } else {
                    el.attr("loading", "lazy");
                }
            }
        }
        return doc.body().html();
    }

    public static boolean isSafeUrl(String url) {
        if (url == null || url.isBlank()) return true;
        String u = url.trim().toLowerCase(Locale.ROOT);
        return u.startsWith("https://") || u.startsWith("http://") || u.startsWith("/")
                || u.startsWith("#") || u.startsWith("mailto:") || u.startsWith("tel:");
    }

    private static String filterStyle(String style) {
        if (style == null || style.isBlank() || DANGEROUS_CSS.matcher(style).find()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String decl : style.split(";")) {
            int idx = decl.indexOf(':');
            if (idx <= 0) continue;
            String prop = decl.substring(0, idx).trim().toLowerCase(Locale.ROOT);
            String val = decl.substring(idx + 1).trim();
            if (!ALLOWED_CSS_PROPS.contains(prop) || val.isEmpty() || DANGEROUS_CSS.matcher(val).find()) {
                continue;
            }
            if (!sb.isEmpty()) sb.append("; ");
            sb.append(prop).append(": ").append(val);
        }
        return sb.toString();
    }
}
