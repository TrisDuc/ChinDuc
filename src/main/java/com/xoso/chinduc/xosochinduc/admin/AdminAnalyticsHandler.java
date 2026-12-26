package com.xoso.chinduc.xosochinduc.admin;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.Dimension;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricDataRequest;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricDataResponse;
import software.amazon.awssdk.services.cloudwatch.model.Metric;
import software.amazon.awssdk.services.cloudwatch.model.MetricDataQuery;
import software.amazon.awssdk.services.cloudwatch.model.MetricDataResult;
import software.amazon.awssdk.services.cloudwatch.model.MetricStat;
import software.amazon.awssdk.services.cloudwatchlogs.CloudWatchLogsClient;
import software.amazon.awssdk.services.cloudwatchlogs.model.GetQueryResultsRequest;
import software.amazon.awssdk.services.cloudwatchlogs.model.GetQueryResultsResponse;
import software.amazon.awssdk.services.cloudwatchlogs.model.MalformedQueryException;
import software.amazon.awssdk.services.cloudwatchlogs.model.QueryStatus;
import software.amazon.awssdk.services.cloudwatchlogs.model.ResultField;
import software.amazon.awssdk.services.cloudwatchlogs.model.StartQueryRequest;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lambda Function URL handler powering https://vesochinduc.com/admin_chinduc/.
 * Queries CloudWatch Logs (xosochinduc-cloudwatch) and CloudFront Metrics in us-east-1.
 */
public class AdminAnalyticsHandler implements RequestHandler<Map<String, Object>, Map<String, Object>> {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AdminAnalyticsHandler.class);
    private static final long TOKEN_TTL_SECONDS = AdminAuth.TOKEN_TTL_SECONDS;

    private final CloudWatchLogsClient logs;
    private final CloudWatchClient cw;
    private final String logGroup;
    private final String distributionId;
    private final String adminUsername;
    private final String adminPassword;
    private final String newsApiUrl;
    private final AdminAuth adminAuth;
    private final LoginThrottle loginThrottle = new LoginThrottle();

    public AdminAnalyticsHandler() {
        this.logs = CloudWatchLogsClient.builder()
                .region(Region.US_EAST_1)
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
        this.cw = CloudWatchClient.builder()
                .region(Region.US_EAST_1)
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
        this.logGroup = env("LOG_GROUP_NAME", "xosochinduc-cloudwatch");
        this.distributionId = env("CF_DISTRIBUTION_ID", "E3J3FIVNK1X6H5");
        this.adminUsername = env("ADMIN_USERNAME", "admin");
        this.adminPassword = env("ADMIN_PASSWORD", "");
        this.newsApiUrl = env("NEWS_API_URL", "");
        this.adminAuth = AdminAuth.fromEnv();          // thiếu/yếu ADMIN_TOKEN_SECRET => lỗi ngay khi khởi động (không có khoá mặc định)
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> handleRequest(Map<String, Object> event, Context context) {
        try {
            Map<String, Object> reqCtx = (Map<String, Object>) event.getOrDefault("requestContext", Map.of());
            Map<String, Object> http = (Map<String, Object>) reqCtx.getOrDefault("http", Map.of());
            String method = String.valueOf(http.getOrDefault("method", "GET")).toUpperCase();

            if ("OPTIONS".equals(method)) {
                return response(204, Map.of());
            }

            if ("POST".equals(method)) {
                String bodyStr = String.valueOf(event.getOrDefault("body", "{}"));
                if (Boolean.TRUE.equals(event.get("isBase64Encoded"))) {
                    bodyStr = new String(Base64.getDecoder().decode(bodyStr), StandardCharsets.UTF_8);
                }
                String clientIp = String.valueOf(http.getOrDefault("sourceIp", "unknown"));
                long nowSeconds = Instant.now().getEpochSecond();
                if (loginThrottle.isLocked(clientIp, nowSeconds)) {
                    return response(429, Map.of("error", "Đăng nhập sai quá nhiều lần. Vui lòng thử lại sau 15 phút."));
                }
                Map<String, Object> body = JSON.readValue(bodyStr, Map.class);
                String user = body.get("username") != null ? body.get("username").toString().trim() : "";
                String pwd = body.get("password") != null ? body.get("password").toString() : "";
                boolean userOk = !adminUsername.isBlank() && constantTimeEquals(user, adminUsername);
                boolean pwdOk = !adminPassword.isBlank() && constantTimeEquals(pwd, adminPassword);
                if (!userOk || !pwdOk) {
                    loginThrottle.recordFailure(clientIp, nowSeconds);
                    return response(401, Map.of("error", "Tên đăng nhập và mật khẩu không đúng"));
                }
                loginThrottle.recordSuccess(clientIp);
                long exp = Instant.now().getEpochSecond() + TOKEN_TTL_SECONDS;
                Map<String, Object> loginRes = new LinkedHashMap<>();
                loginRes.put("token", signToken(exp));
                loginRes.put("expiresAt", exp);
                if (!newsApiUrl.isBlank()) {
                    loginRes.put("newsApiUrl", newsApiUrl);
                }
                return response(200, loginRes);
            }

            Map<String, Object> headers = (Map<String, Object>) event.getOrDefault("headers", Map.of());
            String auth = headerIgnoreCase(headers, "authorization");
            if (auth == null || !auth.startsWith("Bearer ") || !verifyToken(auth.substring(7).trim())) {
                return response(401, Map.of("error", "Phiên đăng nhập hết hạn hoặc không hợp lệ"));
            }

            Map<String, Object> qs = (Map<String, Object>) event.getOrDefault("queryStringParameters", Map.of());
            String range = qs != null && qs.get("range") != null ? qs.get("range").toString() : "24h";
            String fromParam = qs != null && qs.get("from") != null ? qs.get("from").toString() : null;
            String toParam = qs != null && qs.get("to") != null ? qs.get("to").toString() : null;
            String limitParam = qs != null && qs.get("limit") != null ? qs.get("limit").toString() : "200";
            int accessLimit = "all".equalsIgnoreCase(limitParam) ? 10000 : Math.max(1, Math.min(10000, Integer.parseInt(limitParam)));
            String errLimitParam = qs != null && qs.get("errLimit") != null ? qs.get("errLimit").toString() : "30";
            int errLimit = "all".equalsIgnoreCase(errLimitParam) ? 10000 : Math.max(1, Math.min(10000, Integer.parseInt(errLimitParam)));
            return response(200, fetchAnalytics(range, fromParam, toParam, accessLimit, errLimit));
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
            return response(400, Map.of("error", e.getMessage() != null ? e.getMessage() : "Yêu cầu không hợp lệ"));
        } catch (Exception e) {
            LOG.error("Lỗi AdminAnalyticsHandler", e);
            return response(500, Map.of("error", "Lỗi máy chủ nội bộ"));     // không lộ chi tiết lỗi ra ngoài
        }
    }

    private Map<String, Object> fetchAnalytics(String range, String fromParam, String toParam, int accessLimit, int errLimit) throws InterruptedException {
        ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");
        Instant now = Instant.now();
        Instant start;
        Instant end = now;

        if (fromParam != null && !fromParam.isBlank() && toParam != null && !toParam.isBlank()) {
            LocalDate fromDate = LocalDate.parse(fromParam.trim());
            LocalDate toDate = LocalDate.parse(toParam.trim());
            if (toDate.isBefore(fromDate)) {
                throw new IllegalArgumentException("Ngày kết thúc phải sau hoặc bằng ngày bắt đầu");
            }
            if (ChronoUnit.DAYS.between(fromDate, toDate) > 31) {
                throw new IllegalArgumentException("Khoảng thời gian tối đa là 31 ngày");
            }
            start = fromDate.atStartOfDay(vn).toInstant();
            Instant endOfTo = toDate.plusDays(1).atStartOfDay(vn).toInstant().minusSeconds(1);
            end = endOfTo.isAfter(now) ? now : endOfTo;
        } else {
            long hours = switch (range) {
                case "1h" -> 1;
                case "6h" -> 6;
                case "7d" -> 24 * 7;
                default -> 24;
            };
            start = end.minus(hours, ChronoUnit.HOURS);
        }
        long hours = Math.max(1, ChronoUnit.HOURS.between(start, end));

        String qAccess = """
                fields @timestamp, `c-ip` as ip, `cs-uri-stem` as url, `sc-status` as status,
                       `x-edge-result-type` as cache, `time-taken` as latency, `cs(User-Agent)` as ua,
                       `x-edge-location` as edge
                | filter `cs-uri-stem` not like /\\.(css|js|png|gif|ico|woff2)$/
                | sort @timestamp desc
                | limit\s""" + accessLimit;

        String qTopIps = """
                fields `c-ip` as ip, `cs-uri-stem` as url
                | stats count() as requests, count_distinct(`cs-uri-stem`) as pages by ip
                | sort requests desc
                | limit 25
                """;

        String qErrors = """
                fields `c-ip` as ip, `cs-uri-stem` as url, `sc-status` as status
                | filter `sc-status` in [403, 404]
                | stats count() as count by ip, url, status
                | sort count desc
                | limit\s""" + errLimit;

        String qTopUrls = """
                fields `cs-uri-stem` as url, `x-edge-result-type` as cache
                | filter `cs-uri-stem` not like /\\.(css|js|png|gif|ico|woff2)$/
                | stats count() as views by url
                | sort views desc
                | limit 20
                """;

        String idAccess = startQuery(start, end, qAccess);
        String idIps = startQuery(start, end, qTopIps);
        String idErrors = startQuery(start, end, qErrors);
        String idUrls = startQuery(start, end, qTopUrls);

        Map<String, Object> metrics = fetchCloudFrontMetrics(start, end, hours);

        List<Map<String, String>> accessRows = awaitQuery(idAccess);
        List<Map<String, String>> errorRows = awaitQuery(idErrors);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("range", (fromParam != null && toParam != null) ? (fromParam + ".." + toParam) : range);
        out.put("startAt", start.toString());
        out.put("endAt", end.toString());
        out.put("generatedAt", now.toString());
        out.put("accessLimit", accessLimit);
        out.put("hasMore", accessRows.size() >= accessLimit && accessLimit < 10000);
        out.put("errLimit", errLimit);
        out.put("hasMoreErrors", errorRows.size() >= errLimit && errLimit < 10000);
        out.put("metrics", metrics);
        out.put("accessLogs", accessRows);
        out.put("topIps", awaitQuery(idIps));
        out.put("errors", errorRows);
        out.put("topUrls", awaitQuery(idUrls));
        if (!newsApiUrl.isBlank()) {
            out.put("newsApiUrl", newsApiUrl);
        }
        return out;
    }

    private String startQuery(Instant start, Instant end, String query) {
        try {
            return logs.startQuery(StartQueryRequest.builder()
                    .logGroupName(logGroup)
                    .startTime(start.getEpochSecond())
                    .endTime(end.getEpochSecond())
                    .queryString(query)
                    .build()).queryId();
        } catch (MalformedQueryException e) {
            String msg = e.getMessage() != null ? e.getMessage() : "";
            // Khoảng ngày nằm hoàn toàn trước thời điểm tạo Log Group hoặc quá hạn lưu log → coi như chưa có log.
            if (msg.contains("creation time") || msg.contains("retention")) {
                return null;
            }
            throw e;
        }
    }

    private List<Map<String, String>> awaitQuery(String queryId) throws InterruptedException {
        if (queryId == null) {
            return List.of();
        }
        for (int i = 0; i < 20; i++) {
            GetQueryResultsResponse res = logs.getQueryResults(GetQueryResultsRequest.builder().queryId(queryId).build());
            QueryStatus st = res.status();
            if (st == QueryStatus.COMPLETE) {
                List<Map<String, String>> rows = new ArrayList<>();
                for (List<ResultField> row : res.results()) {
                    Map<String, String> item = new LinkedHashMap<>();
                    for (ResultField f : row) {
                        if (!"@ptr".equals(f.field())) {
                            item.put(f.field(), f.value());
                        }
                    }
                    rows.add(item);
                }
                return rows;
            }
            if (st == QueryStatus.FAILED || st == QueryStatus.CANCELLED || st == QueryStatus.TIMEOUT) {
                return List.of();
            }
            Thread.sleep(250);
        }
        return List.of();
    }

    private Map<String, Object> fetchCloudFrontMetrics(Instant start, Instant end, long hours) {
        int period = hours <= 6 ? 300 : (hours <= 72 ? 3600 : (hours <= 24 * 14 ? 21600 : 86400));
        List<Dimension> dims = List.of(
                Dimension.builder().name("DistributionId").value(distributionId).build(),
                Dimension.builder().name("Region").value("Global").build()
        );
        GetMetricDataResponse res = cw.getMetricData(GetMetricDataRequest.builder()
                .startTime(start)
                .endTime(end)
                .metricDataQueries(
                        statQuery("requests", "Requests", "Sum", period, dims),
                        statQuery("bytes", "BytesDownloaded", "Sum", period, dims),
                        statQuery("err4xx", "4xxErrorRate", "Average", period, dims),
                        statQuery("err5xx", "5xxErrorRate", "Average", period, dims)
                )
                .build());

        Map<String, Object> out = new LinkedHashMap<>();
        for (MetricDataResult r : res.metricDataResults()) {
            Map<String, Object> series = new LinkedHashMap<>();
            series.put("timestamps", r.timestamps().stream().map(Instant::toString).toList());
            series.put("values", r.values());
            out.put(r.id(), series);
        }
        return out;
    }

    private static MetricDataQuery statQuery(String id, String metricName, String stat, int period, List<Dimension> dims) {
        return MetricDataQuery.builder()
                .id(id)
                .metricStat(MetricStat.builder()
                        .metric(Metric.builder().namespace("AWS/CloudFront").metricName(metricName).dimensions(dims).build())
                        .period(period)
                        .stat(stat)
                        .build())
                .returnData(true)
                .build();
    }

    private String signToken(long exp) {
        return adminAuth.issue(exp);
    }

    private boolean verifyToken(String token) {
        return adminAuth.verify(token);
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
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

    private static Map<String, Object> response(int status, Object body) {
        try {
            return Map.of(
                    "statusCode", status,
                    "headers", Map.of("Content-Type", "application/json; charset=utf-8"),
                    "body", status == 204 ? "" : JSON.writeValueAsString(body)
            );
        } catch (Exception e) {
            return Map.of("statusCode", 500, "body", "{\"error\":\"Serialization failed\"}");
        }
    }

    private static String env(String key, String fallback) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? fallback : v.trim();
    }
}
