package com.xoso.chinduc.xosochinduc.news;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.xoso.chinduc.xosochinduc.publish.SitemapUpdater;
import com.xoso.chinduc.xosochinduc.render.SiteUrls;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudfront.CloudFrontClient;
import software.amazon.awssdk.services.cloudfront.model.CreateInvalidationRequest;
import software.amazon.awssdk.services.cloudfront.model.InvalidationBatch;
import software.amazon.awssdk.services.cloudfront.model.Paths;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Lambda Function URL handler cho hệ thống Tin tức:
 * <ul>
 *   <li>Công khai (không cần đăng nhập): {@code GET/POST /api/news/reactions} (Like / Dislike bài viết).</li>
 *   <li>Admin (Bearer token từ {@code AdminAnalyticsHandler}): CRUD bài viết ({@code /api/admin/news}),
 *       tạo presigned URL upload ảnh S3 ({@code /api/admin/news/upload-url}), và render HTML tĩnh lên S3 + CloudFront.</li>
 * </ul>
 */
public class NewsApiHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

    private static final Logger log = LoggerFactory.getLogger(NewsApiHandler.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter UPLOAD_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final String HTML_CACHE = "no-cache, max-age=0, must-revalidate";
    private static final String IMG_CACHE = "public, max-age=31536000, immutable";
    private static final Set<String> ALLOWED_MIME = Set.of("image/jpeg", "image/png", "image/webp", "image/gif");

    private final NewsRepository repo;
    private final NewsHtmlRenderer renderer;
    private final S3Client s3;
    private final S3Presigner presigner;
    private final CloudFrontClient cloudFront;
    private final String bucket;
    private final String distributionId;
    private final String baseUrl;
    private final byte[] hmacKey;

    public NewsApiHandler() {
        DynamoDbClient ddb = DynamoDbClient.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
        this.repo = new NewsRepository(ddb, env("NEWS_TABLE_NAME", "xoso-chinduc-news"));
        this.renderer = new NewsHtmlRenderer();
        this.s3 = S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
        this.presigner = S3Presigner.builder().build();
        this.cloudFront = CloudFrontClient.builder()
                .region(Region.AWS_GLOBAL)
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
        this.bucket = env("SITE_BUCKET", "");
        this.distributionId = env("CF_DISTRIBUTION_ID", "");
        this.baseUrl = SiteUrls.normalizeBase(env("SITE_BASE_URL", "https://vesochinduc.com"));
        String adminPassword = env("ADMIN_PASSWORD", "");
        String secret = env("ADMIN_TOKEN_SECRET", adminPassword + "::xscd-admin-secret");
        this.hmacKey = secret.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
        try {
            Map<String, Object> reqCtx = (Map<String, Object>) event.getOrDefault("requestContext", Map.of());
            Map<String, Object> http = (Map<String, Object>) reqCtx.getOrDefault("http", Map.of());
            String method = String.valueOf(http.getOrDefault("method", "GET")).toUpperCase(Locale.ROOT);
            String path = String.valueOf(event.getOrDefault("rawPath", "/"));
            if (path.length() > 1 && path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }

            if ("OPTIONS".equals(method)) {
                return response(204, Map.of());
            }

            Map<String, Object> qs = (Map<String, Object>) event.getOrDefault("queryStringParameters", Map.of());
            String selfUrl = resolveSelfUrl(reqCtx);

            // ---------------- Public Like / Dislike ----------------
            if ("/api/news/reactions".equals(path)) {
                if ("GET".equals(method)) {
                    return handleGetReactions(qs);
                }
                if ("POST".equals(method)) {
                    return handlePostReaction(readJsonBody(event));
                }
                return response(405, Map.of("error", "Method not allowed"));
            }

            // ---------------- Admin Auth Required ----------------
            Map<String, Object> headers = (Map<String, Object>) event.getOrDefault("headers", Map.of());
            String auth = headerIgnoreCase(headers, "authorization");
            if (auth == null || !auth.startsWith("Bearer ") || !verifyToken(auth.substring(7).trim())) {
                return response(401, Map.of("error", "Phiên đăng nhập hết hạn hoặc không hợp lệ"));
            }

            if ("/api/admin/news/upload-url".equals(path) && "POST".equals(method)) {
                return handleCreateUploadUrl(readJsonBody(event));
            }

            if ("/api/admin/news".equals(path)) {
                return switch (method) {
                    case "GET" -> handleAdminGet(qs);
                    case "POST" -> handleAdminCreate(readJsonBody(event), selfUrl);
                    case "PUT" -> handleAdminUpdate(readJsonBody(event), selfUrl);
                    case "DELETE" -> handleAdminDelete(qs, selfUrl);
                    default -> response(405, Map.of("error", "Method not allowed"));
                };
            }

            return response(404, Map.of("error", "Không tìm thấy đường dẫn: " + path));
        } catch (IllegalArgumentException e) {
            return response(400, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("Lỗi NewsApiHandler", e);
            return response(500, Map.of("error", e.getMessage() != null ? e.getMessage() : "Internal error"));
        }
    }

    // ==================== Public Reactions ====================

    private Map<String, Object> handleGetReactions(Map<String, Object> qs) {
        String slug = strParam(qs, "slug");
        if (slug.isBlank()) {
            return response(400, Map.of("error", "Thiếu slug bài viết"));
        }
        NewsArticle article = repo.findBySlug(slug);
        if (article == null) {
            return response(404, Map.of("error", "Không tìm thấy bài viết"));
        }
        return response(200, Map.of(
                "slug", article.slug(),
                "likes", article.likes(),
                "dislikes", article.dislikes()
        ));
    }

    private Map<String, Object> handlePostReaction(Map<String, Object> body) {
        String slug = str(body, "slug");
        String action = str(body, "action").toLowerCase(Locale.ROOT); // like | dislike | none
        String prev = str(body, "prev").toLowerCase(Locale.ROOT);     // like | dislike | none | ""
        if (slug.isBlank()) {
            return response(400, Map.of("error", "Thiếu slug bài viết"));
        }
        if (!Set.of("like", "dislike", "none").contains(action)) {
            return response(400, Map.of("error", "Hành động không hợp lệ"));
        }
        if (!Set.of("", "like", "dislike", "none").contains(prev)) {
            prev = "";
        }

        int dLikes = 0;
        int dDislikes = 0;
        if ("like".equals(prev) && !"like".equals(action)) dLikes--;
        if ("dislike".equals(prev) && !"dislike".equals(action)) dDislikes--;
        if ("like".equals(action) && !"like".equals(prev)) dLikes++;
        if ("dislike".equals(action) && !"dislike".equals(prev)) dDislikes++;

        try {
            long[] counts = repo.updateReactions(slug, dLikes, dDislikes);
            if (counts == null) {
                return response(404, Map.of("error", "Không tìm thấy bài viết"));
            }
            return response(200, Map.of(
                    "slug", slug,
                    "likes", counts[0],
                    "dislikes", counts[1]
            ));
        } catch (ConditionalCheckFailedException e) {
            return response(404, Map.of("error", "Không tìm thấy bài viết"));
        }
    }

    // ==================== Admin CRUD ====================

    private Map<String, Object> handleAdminGet(Map<String, Object> qs) {
        String slug = strParam(qs, "slug");
        if (!slug.isBlank()) {
            NewsArticle article = repo.findBySlug(slug);
            if (article == null) {
                return response(404, Map.of("error", "Không tìm thấy bài viết"));
            }
            return response(200, Map.of("article", article.toMap(true)));
        }
        List<NewsArticle> all = repo.listAll();
        return response(200, Map.of("articles", all.stream().map(a -> a.toMap(false)).toList()));
    }

    private Map<String, Object> handleAdminCreate(Map<String, Object> body, String selfUrl) {
        String title = str(body, "title").trim();
        if (title.isBlank()) {
            throw new IllegalArgumentException("Tiêu đề bài viết không được để trống");
        }
        String rawSlug = str(body, "slug").trim();
        String slug = NewsArticle.slugify(rawSlug.isBlank() ? title : rawSlug);
        if (slug.isBlank()) {
            slug = "bai-viet-" + System.currentTimeMillis();
        }
        if (repo.findBySlug(slug) != null) {
            throw new IllegalArgumentException("Đường dẫn (slug) '" + slug + "' đã tồn tại. Vui lòng đổi slug khác.");
        }

        String summary = str(body, "summary").trim();
        String coverUrl = str(body, "coverUrl").trim();
        if (!coverUrl.isBlank() && !HtmlSanitizer.isSafeUrl(coverUrl)) {
            throw new IllegalArgumentException("URL ảnh bìa không hợp lệ");
        }
        String safeHtml = HtmlSanitizer.sanitize(str(body, "contentHtml"));
        String nowIso = Instant.now().toString();

        NewsArticle article = new NewsArticle(slug, title, summary, coverUrl, safeHtml, nowIso, nowIso, 0L, 0L);
        repo.save(article);

        publishStaticPages(article, false, selfUrl);
        return response(201, Map.of("article", article.toMap(true)));
    }

    private Map<String, Object> handleAdminUpdate(Map<String, Object> body, String selfUrl) {
        String slug = str(body, "slug").trim();
        if (slug.isBlank()) {
            throw new IllegalArgumentException("Thiếu slug bài viết cần chỉnh sửa");
        }
        NewsArticle existing = repo.findBySlug(slug);
        if (existing == null) {
            return response(404, Map.of("error", "Không tìm thấy bài viết: " + slug));
        }

        String title = str(body, "title").trim();
        if (title.isBlank()) {
            throw new IllegalArgumentException("Tiêu đề bài viết không được để trống");
        }
        String summary = str(body, "summary").trim();
        String coverUrl = str(body, "coverUrl").trim();
        if (!coverUrl.isBlank() && !HtmlSanitizer.isSafeUrl(coverUrl)) {
            throw new IllegalArgumentException("URL ảnh bìa không hợp lệ");
        }
        String safeHtml = HtmlSanitizer.sanitize(str(body, "contentHtml"));
        String nowIso = Instant.now().toString();

        NewsArticle updated = new NewsArticle(
                existing.slug(),
                title,
                summary,
                coverUrl,
                safeHtml,
                existing.createdAt(),
                nowIso,
                existing.likes(),
                existing.dislikes()
        );
        repo.save(updated);

        publishStaticPages(updated, false, selfUrl);
        return response(200, Map.of("article", updated.toMap(true)));
    }

    private Map<String, Object> handleAdminDelete(Map<String, Object> qs, String selfUrl) {
        String slug = strParam(qs, "slug").trim();
        String confirm = strParam(qs, "confirm").trim();
        if (slug.isBlank()) {
            throw new IllegalArgumentException("Thiếu slug bài viết cần xóa");
        }
        if (!"delete".equals(confirm)) {
            throw new IllegalArgumentException("Vui lòng nhập chính xác chữ 'delete' để xác nhận xóa vĩnh viễn.");
        }
        NewsArticle existing = repo.findBySlug(slug);
        if (existing == null) {
            return response(404, Map.of("error", "Không tìm thấy bài viết: " + slug));
        }

        repo.delete(slug);
        publishStaticPages(existing, true, selfUrl);
        return response(200, Map.of("deleted", slug));
    }

    // ==================== S3 Presigned Image Upload ====================

    private Map<String, Object> handleCreateUploadUrl(Map<String, Object> body) {
        String contentType = str(body, "contentType").trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_MIME.contains(contentType)) {
            throw new IllegalArgumentException("Chỉ hỗ trợ ảnh JPG, PNG, WebP hoặc GIF.");
        }
        String ext = switch (contentType) {
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            case "image/gif" -> "gif";
            default -> "jpg";
        };
        String datePart = ZonedDateTime.now(VN_ZONE).format(UPLOAD_DATE);
        String key = "uploads/tin-tuc/" + datePart + "-" + UUID.randomUUID().toString().substring(0, 12) + "." + ext;

        PutObjectRequest putReq = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(contentType)
                .cacheControl(IMG_CACHE)
                .build();

        PresignedPutObjectRequest presigned = presigner.presignPutObject(
                PutObjectPresignRequest.builder()
                        .signatureDuration(Duration.ofMinutes(5))
                        .putObjectRequest(putReq)
                        .build());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("uploadUrl", presigned.url().toString());
        out.put("publicUrl", "/" + key);
        out.put("key", key);
        out.put("cacheControl", IMG_CACHE);
        return response(200, out);
    }

    // ==================== Static HTML Publishing & Invalidation ====================

    private void publishStaticPages(NewsArticle target, boolean deleted, String selfUrl) {
        if (bucket.isBlank()) {
            log.warn("SITE_BUCKET trống — bỏ qua ghi HTML lên S3");
            return;
        }
        List<NewsArticle> all = repo.listAll();
        String detailKey = "tin-tuc/" + target.slug() + "/index.html";
        String listKey = "tin-tuc/index.html";

        List<String> uploadedKeys = new ArrayList<>();
        List<String> invalidationPaths = new ArrayList<>();
        invalidationPaths.add("/" + listKey);
        invalidationPaths.add("/tin-tuc/");
        invalidationPaths.add("/" + detailKey);

        if (deleted) {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(detailKey).build());
        } else {
            String detailHtml = renderer.renderDetailPage(target, all, baseUrl, selfUrl);
            putHtml(detailKey, detailHtml);
            uploadedKeys.add(detailKey);
        }

        String listHtml = renderer.renderListPage(all, baseUrl);
        putHtml(listKey, listHtml);
        uploadedKeys.add(listKey);

        if (baseUrl != null && !uploadedKeys.isEmpty()) {
            try {
                new SitemapUpdater(s3, bucket, baseUrl, HTML_CACHE)
                        .update(uploadedKeys, ZonedDateTime.now(VN_ZONE));
            } catch (Exception e) {
                log.warn("Không cập nhật được sitemap cho Tin tức: {}", e.getMessage());
            }
        }

        invalidateCloudFront(invalidationPaths);
    }

    private void putHtml(String key, String html) {
        s3.putObject(PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType("text/html; charset=utf-8")
                        .cacheControl(HTML_CACHE)
                        .build(),
                RequestBody.fromString(html, StandardCharsets.UTF_8));
    }

    private void invalidateCloudFront(List<String> paths) {
        if (distributionId.isBlank() || paths.isEmpty()) return;
        try {
            cloudFront.createInvalidation(CreateInvalidationRequest.builder()
                    .distributionId(distributionId)
                    .invalidationBatch(InvalidationBatch.builder()
                            .callerReference("news-" + System.currentTimeMillis())
                            .paths(Paths.builder().quantity(paths.size()).items(paths).build())
                            .build())
                    .build());
        } catch (Exception e) {
            log.warn("Không thể invalidate CloudFront cho Tin tức: {}", e.getMessage());
        }
    }

    // ==================== Helpers & Auth ====================

    private String resolveSelfUrl(Map<String, Object> reqCtx) {
        Object domain = reqCtx.get("domainName");
        if (domain != null && !domain.toString().isBlank()) {
            return "https://" + domain.toString().trim();
        }
        return "";
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readJsonBody(Map<String, Object> event) throws Exception {
        String bodyStr = String.valueOf(event.getOrDefault("body", "{}"));
        if (Boolean.TRUE.equals(event.get("isBase64Encoded"))) {
            bodyStr = new String(Base64.getDecoder().decode(bodyStr), StandardCharsets.UTF_8);
        }
        if (bodyStr.isBlank()) return Map.of();
        return JSON.readValue(bodyStr, Map.class);
    }

    private boolean verifyToken(String token) throws Exception {
        String[] parts = token.split("\\.");
        if (parts.length != 2) return false;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(hmacKey, "HmacSHA256"));
        String expected = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(parts[0].getBytes(StandardCharsets.UTF_8)));
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), parts[1].getBytes(StandardCharsets.UTF_8))) {
            return false;
        }
        String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
        long exp = Long.parseLong(payload.split(":")[1]);
        return Instant.now().getEpochSecond() < exp;
    }

    private static String headerIgnoreCase(Map<String, Object> headers, String target) {
        if (headers == null) return null;
        for (Map.Entry<String, Object> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(target)) {
                return e.getValue() != null ? e.getValue().toString() : null;
            }
        }
        return null;
    }

    private static String str(Map<String, Object> m, String key) {
        if (m == null) return "";
        Object v = m.get(key);
        return v == null ? "" : v.toString();
    }

    private static String strParam(Map<String, Object> qs, String key) {
        if (qs == null) return "";
        Object v = qs.get(key);
        return v == null ? "" : v.toString();
    }

    private static String env(String key, String fallback) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? fallback : v.trim();
    }

    private Map<String, Object> response(int status, Object body) {
        try {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("statusCode", status);
            res.put("headers", Map.of(
                    "Content-Type", "application/json; charset=utf-8",
                    "Cache-Control", "no-store"
            ));
            res.put("body", status == 204 ? "" : JSON.writeValueAsString(body));
            return res;
        } catch (Exception e) {
            return Map.of("statusCode", 500, "body", "{\"error\":\"Serialization failed\"}");
        }
    }
}
