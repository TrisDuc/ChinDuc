package com.xoso.chinduc.xosochinduc.api.client;

/** Lỗi khi gọi XoSoAPI. {@code statusCode} = 0 nếu không phải lỗi HTTP (vd. mất mạng, hết thời gian chờ). */
public class XoSoApiException extends RuntimeException {

    private final int statusCode;

    public XoSoApiException(String message, int statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    public XoSoApiException(String message, int statusCode, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }
}
