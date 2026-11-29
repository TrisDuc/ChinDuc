package com.xoso.chinduc.xosochinduc.publish;

/** File trạng thái trên S3 đã bị một lần chạy khác ghi trong lúc ta đang xử lý (ghi có điều kiện bị từ chối). */
public class StateConflictException extends RuntimeException {

    public StateConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
