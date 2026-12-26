package com.xoso.chinduc.xosochinduc.admin;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.function.Function;

/**
 * Phát hành và kiểm tra token quản trị (HMAC-SHA256), dùng chung cho {@code AdminAnalyticsHandler} và {@code NewsApiHandler}.
 *
 * <p>Khoá ký BẮT BUỘC lấy từ biến môi trường {@code ADMIN_TOKEN_SECRET} (tối thiểu {@value #MIN_SECRET_LENGTH} ký tự, ngẫu nhiên,
 * khác {@code ADMIN_PASSWORD}). Thiếu hoặc yếu thì Lambda LỖI NGAY khi khởi động — không còn khoá mặc định suy ra từ mật khẩu
 * hay hằng số trong source (kẻ tấn công không thể tự ký token, cũng không thể dò mật khẩu offline từ một token bắt được).
 * Xoay khoá không gián đoạn: đặt khoá mới vào {@code ADMIN_TOKEN_SECRET}, khoá cũ vào {@code ADMIN_TOKEN_SECRET_PREVIOUS}; token ký
 * bằng khoá cũ vẫn hợp lệ tới khi hết hạn (12 giờ), sau đó xoá biến PREVIOUS.
 */
public final class AdminAuth {

    public static final long TOKEN_TTL_SECONDS = 12 * 3600L;
    static final int MIN_SECRET_LENGTH = 32;
    private static final String LEGACY_MARKER = "::xscd-admin-secret";

    private final byte[] currentKey;
    private final byte[] previousKey;      // null nếu không có

    AdminAuth(String secret, String previousSecret) {
        this.currentKey = secret.getBytes(StandardCharsets.UTF_8);
        this.previousKey = previousSecret == null ? null : previousSecret.getBytes(StandardCharsets.UTF_8);
    }

    public static AdminAuth fromEnv() {
        return fromEnv(System::getenv);
    }

    static AdminAuth fromEnv(Function<String, String> env) {
        String secret = trimToNull(env.apply("ADMIN_TOKEN_SECRET"));
        String previous = trimToNull(env.apply("ADMIN_TOKEN_SECRET_PREVIOUS"));
        String password = trimToNull(env.apply("ADMIN_PASSWORD"));
        validate("ADMIN_TOKEN_SECRET", secret, password);
        if (previous != null) {
            validate("ADMIN_TOKEN_SECRET_PREVIOUS", previous, password);
        }
        return new AdminAuth(secret, previous);
    }

    private static void validate(String name, String secret, String password) {
        if (secret == null) {
            throw new IllegalStateException(name + " chưa được đặt. Đặt một chuỗi ngẫu nhiên >= " + MIN_SECRET_LENGTH
                    + " ký tự (ví dụ: openssl rand -base64 48) — không dùng chung với mật khẩu.");
        }
        if (secret.length() < MIN_SECRET_LENGTH) {
            throw new IllegalStateException(name + " quá ngắn (" + secret.length() + " ký tự); cần >= " + MIN_SECRET_LENGTH);
        }
        if (secret.contains(LEGACY_MARKER) || (password != null && secret.contains(password))) {
            throw new IllegalStateException(name + " không được chứa mật khẩu admin hay giá trị mặc định cũ.");
        }
    }

    /** Token dạng {@code base64url("admin:<exp>").base64url(hmac)}; {@code exp} là epoch giây. */
    public String issue(long expEpochSeconds) {
        String payload = b64(("admin:" + expEpochSeconds).getBytes(StandardCharsets.UTF_8));
        return payload + "." + sign(currentKey, payload);
    }

    /** Không bao giờ ném lỗi: token sai định dạng/chữ ký/hết hạn đều trả false. */
    public boolean verify(String token) {
        try {
            if (token == null) {
                return false;
            }
            String[] parts = token.split("\\.", -1);
            if (parts.length != 2) {
                return false;
            }
            boolean signatureOk = constantTimeEquals(sign(currentKey, parts[0]), parts[1])
                    | (previousKey != null && constantTimeEquals(sign(previousKey, parts[0]), parts[1]));
            if (!signatureOk) {
                return false;
            }
            String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            if (!payload.startsWith("admin:")) {
                return false;
            }
            long exp = Long.parseLong(payload.substring("admin:".length()));
            return Instant.now().getEpochSecond() < exp;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String sign(byte[] key, String data) {
        return b64(hmac(key, data));
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 không khả dụng", e);
        }
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String trimToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
