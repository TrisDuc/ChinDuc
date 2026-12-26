package com.xoso.chinduc.xosochinduc.admin;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Giới hạn đăng nhập sai theo địa chỉ nguồn: {@value #MAX_FAILURES} lần sai trong {@value #WINDOW_SECONDS} giây thì khoá địa chỉ đó
 * {@value #LOCK_SECONDS} giây. Chỉ lưu trong bộ nhớ của một execution environment Lambda (best-effort, không chia sẻ giữa các
 * instance) — là lớp chặn dò mật khẩu cơ bản; chặn triệt để cần AWS WAF rate-based rule ở CloudFront/Function URL.
 */
public final class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final long WINDOW_SECONDS = 15 * 60L;
    static final long LOCK_SECONDS = 15 * 60L;
    private static final int MAX_TRACKED = 2_000;

    private static final class Entry {
        int failures;
        long windowStart;
        long lockedUntil;
    }

    private final Map<String, Entry> entries = new HashMap<>();

    public synchronized boolean isLocked(String key, long nowSeconds) {
        Entry e = entries.get(key);
        return e != null && e.lockedUntil > nowSeconds;
    }

    public synchronized void recordFailure(String key, long nowSeconds) {
        if (entries.size() >= MAX_TRACKED) {
            evictExpired(nowSeconds);
        }
        Entry e = entries.computeIfAbsent(key, k -> new Entry());
        if (nowSeconds - e.windowStart > WINDOW_SECONDS) {
            e.failures = 0;
            e.windowStart = nowSeconds;
        }
        e.failures++;
        if (e.failures >= MAX_FAILURES) {
            e.lockedUntil = nowSeconds + LOCK_SECONDS;
            e.failures = 0;
            e.windowStart = nowSeconds;
        }
    }

    public synchronized void recordSuccess(String key) {
        entries.remove(key);
    }

    private void evictExpired(long nowSeconds) {
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            Entry e = it.next().getValue();
            if (e.lockedUntil <= nowSeconds && nowSeconds - e.windowStart > WINDOW_SECONDS) {
                it.remove();
            }
        }
        if (entries.size() >= MAX_TRACKED) {
            entries.clear();               // bị tấn công từ quá nhiều địa chỉ: bỏ theo dõi cũ thay vì tăng bộ nhớ vô hạn
        }
    }
}
