package com.xoso.chinduc.xosochinduc.news;

import com.xoso.chinduc.xosochinduc.render.AssetVersion;
import com.xoso.chinduc.xosochinduc.render.SiteInfo;
import com.xoso.chinduc.xosochinduc.render.SiteUrls;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Render trang HTML tĩnh cho mục Tin tức ({@code tin-tuc/index.html} và {@code tin-tuc/<slug>/index.html})
 * bằng cùng bộ template Thymeleaf + layout chung với phần kết quả xổ số.
 */
public class NewsHtmlRenderer {

    private final TemplateEngine engine;
    private final String assetVersion;

    public NewsHtmlRenderer() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(true);

        this.engine = new TemplateEngine();
        this.engine.setTemplateResolver(resolver);
        this.assetVersion = AssetVersion.resolve(null);
    }

    public String renderListPage(List<NewsArticle> articles, String baseUrl) {
        Context ctx = new Context();
        ctx.setVariable("shop", SiteInfo.model());
        ctx.setVariable("assetVersion", assetVersion);
        ctx.setVariable("demo", false);
        ctx.setVariable("noAds", false);
        ctx.setVariable("basePath", "../");
        ctx.setVariable("canonicalUrl", SiteUrls.canonical(baseUrl, "tin-tuc/index.html"));
        ctx.setVariable("articles", articles.stream().map(a -> a.toMap(false)).toList());
        return SiteUrls.publicHtml(engine.process("tin-tuc", ctx), baseUrl);
    }

    public String renderDetailPage(NewsArticle article, List<NewsArticle> allArticles, String baseUrl, String newsApiUrl) {
        Context ctx = new Context();
        ctx.setVariable("shop", SiteInfo.model());
        ctx.setVariable("assetVersion", assetVersion);
        ctx.setVariable("demo", false);
        ctx.setVariable("noAds", false);
        ctx.setVariable("basePath", "../../");
        ctx.setVariable("canonicalUrl", SiteUrls.canonical(baseUrl, "tin-tuc/" + article.slug() + "/index.html"));
        ctx.setVariable("article", article.toMap(true));
        ctx.setVariable("newsApiUrl", newsApiUrl != null ? newsApiUrl : "");

        List<Map<String, Object>> related = allArticles.stream()
                .filter(a -> !a.slug().equals(article.slug()))
                .limit(5)
                .map(a -> a.toMap(false))
                .toList();
        ctx.setVariable("relatedArticles", related);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("title", article.title() + " – Tin tức Xổ Số Chín Đức");
        String desc = article.summary() != null && !article.summary().isBlank()
                ? article.summary()
                : article.title() + " – Tin tức xổ số kiến thiết ba miền tại Xổ Số Chín Đức.";
        meta.put("description", desc);
        ctx.setVariable("pageMeta", meta);

        return SiteUrls.publicHtml(engine.process("tin-tuc-chi-tiet", ctx), baseUrl);
    }
}
