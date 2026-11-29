package com.xoso.chinduc.xosochinduc.data.minhngoc;

import java.time.LocalDate;

/**
 * Nguồn raw response của Minh Ngọc. {@link MinhNgocClient} là implementation HTTP thật; tách interface để
 * có thể thay bằng nguồn giả khi kiểm thử (404, timeout, response rỗng, đếm số request…).
 */
public interface MinhNgocSource {

    /** Script miền Bắc của ngày {@code date} (null = ngày mới nhất). */
    String fetchMienBac(LocalDate date);

    /** Script một đài theo slug Minh Ngọc của ngày {@code date} (null = ngày mới nhất). */
    String fetchStation(String slug, LocalDate date);
}
