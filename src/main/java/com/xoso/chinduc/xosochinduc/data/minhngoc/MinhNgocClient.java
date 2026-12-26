package com.xoso.chinduc.xosochinduc.data.minhngoc;

import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Client HTTP thuần lấy raw response (JavaScript chứa HTML kết quả) từ Minh Ngọc.
 *
 * <p>Không thực thi JavaScript. Chỉ GET và trả về thân response dạng String để
 * {@link MinhNgocLotteryParser} phân tích.
 *
 * <p>Endpoint đã xác minh:
 * <ul>
 *   <li>Miền Bắc (ngày mới nhất): {@code /getkqxs/mien-bac.js}</li>
 *   <li>Miền Bắc theo ngày: {@code /getkqxs/mien-bac/dd-MM-yyyy.js}</li>
 *   <li>Từng đài: {@code /getkqxs/{slug}.js} hoặc {@code /getkqxs/{slug}/dd-MM-yyyy.js}</li>
 * </ul>
 *
 * <p>Region-level {@code mien-trung.js} / {@code mien-nam.js} không chứa bảng kết quả
 * (chỉ UI select). Phải gọi từng đài theo lịch trong {@link com.xoso.chinduc.xosochinduc.schedule.WeekdayStationSchedule}.
 */
public final class MinhNgocClient implements MinhNgocSource {

    public static final String DEFAULT_BASE_URL = "https://www.minhngoc.net.vn";

    private static final DateTimeFormatter DATE_PATH = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    /** Số lần thử mặc định cho một request (1 lần thử + 1 lần thử lại) — đủ để qua lỗi mạng thoáng qua mà không kéo dài Lambda. */
    public static final int DEFAULT_MAX_ATTEMPTS = 2;
    private static final long BASE_BACKOFF_MILLIS = 500;
    private static final long MAX_BACKOFF_MILLIS = 3_000;

    private final RestClient http;
    private final String baseUrl;
    private final int maxAttempts;

    public MinhNgocClient() {
        this(DEFAULT_BASE_URL, 15_000);
    }

    public MinhNgocClient(String baseUrl, int timeoutMillis) {
        this(baseUrl, timeoutMillis, DEFAULT_MAX_ATTEMPTS);
    }

    /** @param maxAttempts tổng số lần thử mỗi request (>= 1); chỉ lỗi mạng/timeout, 429 và 5xx mới được thử lại */
    public MinhNgocClient(String baseUrl, int timeoutMillis, int maxAttempts) {
        this.maxAttempts = Math.max(1, maxAttempts);
        this.baseUrl = stripTrailingSlash(Objects.requireNonNull(baseUrl, "baseUrl"));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMillis);
        factory.setReadTimeout(timeoutMillis);

        this.http = RestClient.builder()
                .baseUrl(this.baseUrl)
                .requestFactory(factory)
                .defaultHeader("Accept", "text/html,application/javascript,text/javascript,*/*")
                .defaultHeader("User-Agent", "XoSoChinDuc/1.0 (static-site; +https://xosochinduc.local)")
                .build();
    }

    /** Đường dẫn endpoint miền Bắc; date null = ngày mới nhất. Dùng chung cho request và log. */
    public static String mienBacPath(LocalDate date) {
        return date == null ? "/getkqxs/mien-bac.js" : "/getkqxs/mien-bac/" + date.format(DATE_PATH) + ".js";
    }

    /** Đường dẫn endpoint một đài; date null = ngày mới nhất. Dùng chung cho request và log. */
    public static String stationPath(String slug, LocalDate date) {
        Objects.requireNonNull(slug, "slug");
        if (slug.isBlank()) {
            throw new IllegalArgumentException("slug rỗng");
        }
        return date == null ? "/getkqxs/" + slug + ".js" : "/getkqxs/" + slug + "/" + date.format(DATE_PATH) + ".js";
    }

    /**
     * Lấy script kết quả miền Bắc (ngày mới nhất hoặc ngày chỉ định).
     *
     * @param date null = ngày mới nhất (endpoint không có ngày)
     */
    @Override
    public String fetchMienBac(LocalDate date) {
        return get(mienBacPath(date));
    }

    /**
     * Lấy script kết quả của một đài theo slug Minh Ngọc.
     *
     * @param slug ví dụ {@code "da-nang"}, {@code "tp-hcm"}, {@code "thua-thien-hue"}
     * @param date null = ngày mới nhất
     */
    @Override
    public String fetchStation(String slug, LocalDate date) {
        return get(stationPath(slug, date));
    }

    /**
     * GET path và trả về body. Lỗi tạm thời ({@link MinhNgocClientException#isRetryable()}) được thử lại với backoff ngắn,
     * tôn trọng Retry-After (tối đa vài giây); lỗi còn lại ném ngay. Ném {@link MinhNgocClientException} khi hết lượt thử.
     */
    public String get(String path) {
        for (int attempt = 1; ; attempt++) {
            try {
                return getOnce(path);
            } catch (MinhNgocClientException e) {
                if (!e.isRetryable() || attempt >= maxAttempts) {
                    throw e;
                }
                long delay = backoffMillis(e, attempt);
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** Thời gian chờ trước lần thử lại: Retry-After (giây) nếu có, nếu không thì 500ms × 2^(lần-1); tối đa 3 giây. */
    static long backoffMillis(MinhNgocClientException e, int attempt) {
        long delay = BASE_BACKOFF_MILLIS << Math.min(attempt - 1, 4);
        if (e.getCause() instanceof RestClientResponseException rre && rre.getResponseHeaders() != null) {
            String retryAfter = rre.getResponseHeaders().getFirst("Retry-After");
            if (retryAfter != null) {
                try {
                    delay = Math.max(delay, Long.parseLong(retryAfter.trim()) * 1_000L);
                } catch (NumberFormatException ignored) {
                    // Retry-After dạng ngày giờ HTTP: dùng backoff mặc định
                }
            }
        }
        return Math.min(delay, MAX_BACKOFF_MILLIS);
    }

    private String getOnce(String path) {
        try {
            ResponseEntity<String> response = http.get()
                    .uri(path)
                    .retrieve()
                    .toEntity(String.class);

            String body = response.getBody();
            if (body == null || body.isBlank()) {
                throw new MinhNgocClientException(
                        "Response rỗng cho " + path, response.getStatusCode().value());
            }
            return body;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            String msg = switch (status) {
                case 404 -> "404 — không tìm thấy " + path;
                case 429 -> "429 — rate limit từ Minh Ngọc" + retryAfterSuffix(e);
                case 500, 502, 503, 504 -> status + " — lỗi máy chủ Minh Ngọc khi gọi " + path;
                default -> status + " — lỗi HTTP khi gọi " + path;
            };
            throw new MinhNgocClientException(msg, status, e);
        } catch (RestClientException e) {
            throw new MinhNgocClientException(
                    "Không kết nối được Minh Ngọc (" + path + "): " + e.getMessage(), 0, e);
        }
    }

    private static String retryAfterSuffix(RestClientResponseException e) {
        if (e.getResponseHeaders() == null) {
            return "";
        }
        String retryAfter = e.getResponseHeaders().getFirst("Retry-After");
        return retryAfter == null ? "" : " (Retry-After: " + retryAfter + ")";
    }

    private static String stripTrailingSlash(String url) {
        if (url.endsWith("/")) {
            return url.substring(0, url.length() - 1);
        }
        return url;
    }

    public String getBaseUrl() {
        return baseUrl;
    }
}
