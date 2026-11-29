package com.xoso.chinduc.xosochinduc.data.minhngoc;

/**
 * Lỗi khi gọi HTTP tới Minh Ngọc (mạng, timeout, HTTP 4xx/5xx, body rỗng).
 */
public class MinhNgocClientException extends RuntimeException {

    private final int statusCode;

    public MinhNgocClientException(String message, int statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    public MinhNgocClientException(String message, int statusCode, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    /** 0 nếu lỗi mạng / timeout (không có HTTP status). */
    public int getStatusCode() {
        return statusCode;
    }

    public boolean isRetryable() {
        return statusCode == 0
                || statusCode == 429
                || statusCode == 500
                || statusCode == 502
                || statusCode == 503
                || statusCode == 504;
    }
}
