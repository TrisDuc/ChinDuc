package com.xoso.chinduc.xosochinduc.api.client;

import com.xoso.chinduc.xosochinduc.api.XoSoApiConstants;
import com.xoso.chinduc.xosochinduc.api.config.XoSoApiConfig;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;

/**
 * Lớp duy nhất gọi HTTP tới XoSoAPI (Spring {@link RestClient}, cần Spring Framework 6.1+).
 *
 * <ul>
 *   <li>Gắn header {@code X-API-Key}; key chỉ nằm trong bộ nhớ, không bao giờ được log.</li>
 *   <li>Mọi request đều đi qua {@link RequestBudget} — hết hạn mức thì ném {@link RateLimitException} mà
 *       KHÔNG gửi gì.</li>
 *   <li>Trả về nguyên văn thân JSON ({@code String}); việc đọc cấu trúc để lớp mapper lo, vì tài liệu công khai
 *       chưa mô tả schema.</li>
 * </ul>
 */
public final class XoSoApiClient {

    private final RestClient http;
    private final RequestBudget budget;
    private final boolean useReserve;

    /**
     * @param useReserve {@code false} cho lệnh tải cả năm; {@code true} cho lần chạy cron hằng ngày
     *                   (được dùng cả phần hạn mức dự phòng).
     */
    public XoSoApiClient(XoSoApiConfig config, RequestBudget budget, boolean useReserve) {
        this.budget = budget;
        this.useReserve = useReserve;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(config.timeoutMillis());
        factory.setReadTimeout(config.timeoutMillis());

        this.http = RestClient.builder()
                .baseUrl(config.baseUrl())
                .requestFactory(factory)
                .defaultHeader(XoSoApiConstants.API_KEY_HEADER, config.requireApiKey())
                .defaultHeader("Accept", MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    /**
     * GET {@code path} kèm query. Mỗi lần gọi tiêu tốn 1 request của hạn mức ngày.
     *
     * @throws RateLimitException hết hạn mức nội bộ hoặc máy chủ trả 429
     * @throws XoSoApiException   key sai (401/403), 4xx/5xx khác, hoặc lỗi mạng
     */
    public String get(String path, Map<String, String> query) {
        if (!budget.tryAcquire(useReserve)) {
            throw new RateLimitException("Đã dùng hết hạn mức request hôm nay (" + budget.used()
                    + " đã gửi). Chạy lại vào ngày mai; dữ liệu đã tải được giữ trong cache.", 0);
        }
        try {
            ResponseEntity<String> response = http.get()
                    .uri(b -> {
                        b.path(path);
                        query.forEach((k, v) -> b.queryParam(k, v));
                        return b.build();
                    })
                    .retrieve()
                    .toEntity(String.class);
            String body = response.getBody();
            if (body == null || body.isBlank()) {
                throw new XoSoApiException("API trả về thân rỗng cho " + path, response.getStatusCode().value());
            }
            return body;
        } catch (RestClientResponseException e) {
            throw translate(path, e);
        } catch (RestClientException e) {
            throw new XoSoApiException("Không gọi được " + path + ": " + e.getMessage(), 0, e);
        }
    }

    private XoSoApiException translate(String path, RestClientResponseException e) {
        int status = e.getStatusCode().value();
        switch (status) {
            case 401:
                return new XoSoApiException("401 — API Key không hợp lệ (" + path + ").", status, e);
            case 403:
                return new XoSoApiException("403 — API Key không có quyền truy cập " + path + ".", status, e);
            case 404:
                return new XoSoApiException("404 — không tìm thấy " + path + ". Kiểm tra lại đường dẫn endpoint.",
                        status, e);
            case 429:
                budget.markExhausted();
                String retryAfter = e.getResponseHeaders() == null ? null : e.getResponseHeaders().getFirst("Retry-After");
                return new RateLimitException("429 — vượt rate limit"
                        + (retryAfter == null ? "" : " (Retry-After: " + retryAfter + ")")
                        + ". Dừng để không tốn thêm request.", status);
            default:
                return new XoSoApiException(status + " — lỗi từ máy chủ khi gọi " + path + ".", status, e);
        }
    }
}
