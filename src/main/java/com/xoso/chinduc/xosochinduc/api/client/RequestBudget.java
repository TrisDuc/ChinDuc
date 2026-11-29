package com.xoso.chinduc.xosochinduc.api.client;

import com.xoso.chinduc.xosochinduc.api.XoSoApiConstants;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Properties;

/**
 * Bộ đếm request trong ngày, lưu vào file để KHÔNG mất khi chạy lại chương trình (hạn mức 1000 request/ngày tính theo
 * API Key, không theo lần chạy). Mỗi request được tính TRƯỚC khi gửi — request lỗi/timeout vẫn có thể đã bị máy chủ
 * tính, nên đếm dư còn hơn đếm thiếu.
 *
 * <p>File dạng {@code .properties}: {@code date=2026-11-02}, {@code used=37}. Sang ngày mới tự về 0.
 */
public final class RequestBudget {

    private final Path file;
    private final int dailyLimit;
    private final int reserved;
    private final Clock clock;

    public RequestBudget(Path file) {
        this(file, XoSoApiConstants.DAILY_REQUEST_LIMIT, XoSoApiConstants.RESERVED_REQUESTS,
                Clock.system(XoSoApiConstants.BUDGET_ZONE));
    }

    public RequestBudget(Path file, int dailyLimit, int reserved, Clock clock) {
        this.file = file;
        this.dailyLimit = dailyLimit;
        this.reserved = reserved;
        this.clock = clock;
    }

    /**
     * Xin phép gửi một request. {@code useReserve=false} (tải cả năm) chỉ được dùng tới
     * {@code dailyLimit - reserved}; {@code useReserve=true} (cron hằng ngày) được dùng hết {@code dailyLimit}.
     *
     * @return {@code true} và đã tăng bộ đếm nếu còn hạn mức; {@code false} nếu hết (không tăng).
     */
    public synchronized boolean tryAcquire(boolean useReserve) {
        State s = load();
        if (s.used >= ceiling(useReserve)) {
            return false;
        }
        s.used++;
        save(s);
        return true;
    }

    public synchronized int used() {
        return load().used;
    }

    public synchronized int remaining(boolean useReserve) {
        return Math.max(0, ceiling(useReserve) - load().used);
    }

    /** Khi máy chủ trả 429 dù bộ đếm còn dư: coi như hết hạn mức hôm nay để không gọi tiếp. */
    public synchronized void markExhausted() {
        State s = load();
        s.used = Math.max(s.used, dailyLimit);
        save(s);
    }

    private int ceiling(boolean useReserve) {
        return useReserve ? dailyLimit : Math.max(0, dailyLimit - reserved);
    }

    // ------------------------------------------------------------------ lưu trữ

    private static final class State {
        LocalDate date;
        int used;
    }

    private State load() {
        LocalDate today = LocalDate.now(clock);
        State s = new State();
        s.date = today;
        s.used = 0;
        if (Files.isRegularFile(file)) {
            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(r);
                LocalDate saved = LocalDate.parse(p.getProperty("date", ""));
                if (saved.equals(today)) {
                    s.used = Math.max(0, Integer.parseInt(p.getProperty("used", "0").trim()));
                }
            } catch (IOException e) {
                throw new UncheckedIOException("Không đọc được bộ đếm request: " + file, e);
            } catch (RuntimeException e) {
                // File hỏng/sai định dạng: coi như chưa dùng gì hôm nay rồi ghi đè ở lần lưu kế tiếp.
                s.used = 0;
            }
        }
        return s;
    }

    private void save(State s) {
        try {
            Path dir = file.toAbsolutePath().getParent();
            if (dir != null) {
                Files.createDirectories(dir);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Properties p = new Properties();
            p.setProperty("date", s.date.toString());
            p.setProperty("used", Integer.toString(s.used));
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                p.store(w, "XoSoAPI request budget — đừng sửa tay");
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Không ghi được bộ đếm request: " + file, e);
        }
    }
}
