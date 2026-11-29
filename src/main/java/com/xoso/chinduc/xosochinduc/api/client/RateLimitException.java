package com.xoso.chinduc.xosochinduc.api.client;

/**
 * Hết hạn mức: hoặc bộ đếm nội bộ ({@link RequestBudget}) đã chạm giới hạn trong ngày (không có request nào được gửi),
 * hoặc máy chủ trả 429. Người gọi nên dừng và chạy tiếp vào ngày hôm sau — dữ liệu đã lưu trong cache được giữ nguyên.
 */
public class RateLimitException extends XoSoApiException {

    public RateLimitException(String message, int statusCode) {
        super(message, statusCode);
    }
}
