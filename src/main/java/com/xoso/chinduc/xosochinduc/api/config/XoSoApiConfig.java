package com.xoso.chinduc.xosochinduc.api.config;

import com.xoso.chinduc.xosochinduc.api.XoSoApiConstants;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Function;

/**
 * Cấu hình gọi API, đọc từ biến môi trường (generator chạy bằng {@code main()} độc lập nên không đọc
 * {@code application.properties} của Spring).
 *
 * <pre>
 * XOSO_API_KEY              (bắt buộc) API Key
 * XOSO_API_BASE_URL         mặc định https://xosoapi.online
 * XOSO_API_TIMEOUT_SECONDS  mặc định 15
 * XOSO_CACHE_DIR            mặc định .xoso-cache  (JSON thô + bộ đếm request trong ngày)
 * XOSO_FORCE_REFRESH        true = tải lại dù đã có file trong cache (TỐN request)
 *
 * Tham số lọc/phân trang — tài liệu công khai KHÔNG mô tả, để trống = không gửi:
 * XOSO_API_YEAR_PARAM       tên tham số lọc năm (vd. "year" — chưa xác nhận)
 * XOSO_API_PAGE_PARAM       tên tham số số trang (vd. "page" — chưa xác nhận)
 * XOSO_API_LIMIT_PARAM      tên tham số số bản ghi/trang (vd. "limit" — chưa xác nhận)
 * XOSO_API_PAGE_SIZE        số bản ghi/trang gửi kèm limit-param (0 = không gửi)
 * XOSO_API_FIRST_PAGE       trang đầu tiên, mặc định 1
 * XOSO_API_MAX_PAGES        số trang tối đa cho mỗi feed, mặc định 50
 * </pre>
 */
public final class XoSoApiConfig {

    private final String baseUrl;
    private final String apiKey;
    private final int timeoutMillis;
    private final Path cacheDir;
    private final boolean forceRefresh;
    private final String yearParam;
    private final String pageParam;
    private final String limitParam;
    private final int pageSize;
    private final int firstPage;
    private final int maxPages;

    private XoSoApiConfig(Function<String, String> env) {
        this.baseUrl = stripTrailingSlash(orDefault(env.apply("XOSO_API_BASE_URL"), XoSoApiConstants.DEFAULT_BASE_URL));
        this.apiKey = trim(env.apply(XoSoApiConstants.ENV_API_KEY));
        this.timeoutMillis = Math.max(1, parseInt(env.apply("XOSO_API_TIMEOUT_SECONDS"), 15)) * 1000;
        this.cacheDir = Paths.get(orDefault(env.apply("XOSO_CACHE_DIR"), ".xoso-cache"));
        this.forceRefresh = Boolean.parseBoolean(trim(env.apply("XOSO_FORCE_REFRESH")));
        this.yearParam = trim(env.apply("XOSO_API_YEAR_PARAM"));
        this.pageParam = trim(env.apply("XOSO_API_PAGE_PARAM"));
        this.limitParam = trim(env.apply("XOSO_API_LIMIT_PARAM"));
        this.pageSize = Math.max(0, parseInt(env.apply("XOSO_API_PAGE_SIZE"), 0));
        this.firstPage = parseInt(env.apply("XOSO_API_FIRST_PAGE"), 1);
        this.maxPages = Math.max(1, parseInt(env.apply("XOSO_API_MAX_PAGES"), 50));
    }

    public static XoSoApiConfig fromEnvironment() {
        return new XoSoApiConfig(System::getenv);
    }

    /** Dùng khi cần nạp cấu hình từ nguồn khác (vd. test). */
    public static XoSoApiConfig from(Function<String, String> env) {
        return new XoSoApiConfig(env);
    }

    /** Ném lỗi rõ ràng nếu chưa có API Key — gọi trước khi gửi request đầu tiên. */
    public String requireApiKey() {
        if (apiKey.isEmpty()) {
            throw new IllegalStateException("Chưa có API Key. Đặt biến môi trường " + XoSoApiConstants.ENV_API_KEY
                    + " (PowerShell: $env:" + XoSoApiConstants.ENV_API_KEY + " = \"...\").");
        }
        return apiKey;
    }

    public String baseUrl() { return baseUrl; }
    public int timeoutMillis() { return timeoutMillis; }
    public Path cacheDir() { return cacheDir; }
    public boolean forceRefresh() { return forceRefresh; }
    public String yearParam() { return yearParam; }
    public String pageParam() { return pageParam; }
    public String limitParam() { return limitParam; }
    public int pageSize() { return pageSize; }
    public int firstPage() { return firstPage; }
    public int maxPages() { return maxPages; }

    /** Có bật phân trang không (đã cấu hình tên tham số trang). */
    public boolean pagingEnabled() { return !pageParam.isEmpty(); }

    @Override
    public String toString() {
        // Không bao giờ in API Key.
        return "XoSoApiConfig{baseUrl=" + baseUrl + ", apiKey=" + (apiKey.isEmpty() ? "<chưa đặt>" : "<đã đặt>")
                + ", cacheDir=" + cacheDir + ", yearParam='" + yearParam + "', pageParam='" + pageParam
                + "', limitParam='" + limitParam + "', pageSize=" + pageSize + ", maxPages=" + maxPages + "}";
    }

    private static String trim(String s) { return s == null ? "" : s.trim(); }

    private static String orDefault(String s, String def) {
        String t = trim(s);
        return t.isEmpty() ? def : t;
    }

    private static String stripTrailingSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(trim(s));
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
