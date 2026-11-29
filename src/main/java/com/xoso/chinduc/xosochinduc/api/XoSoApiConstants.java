package com.xoso.chinduc.xosochinduc.api;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Hằng số dùng chung cho việc gọi XoSoAPI.
 *
 * <p>Tài liệu: {@value #DOCS_URL} (mục "Xổ Số Vietlott", "Xổ Số Điện Toán", "Xổ Số Việt Nam", "Rate Limits").
 * Tài liệu công khai chỉ nêu đường dẫn endpoint và header {@code X-API-Key}; KHÔNG mô tả tham số lọc theo năm hay
 * phân trang, nên các tham số đó được cấu hình qua biến môi trường (xem {@code XoSoApiConfig}) thay vì ghi cứng ở đây.
 */
public final class XoSoApiConstants {

    private XoSoApiConstants() {
    }

    // ------------------------------------------------------------------ NĂM CẦN TẢI

    /** Năm cần lấy toàn bộ kết quả. Đổi số này rồi chạy lại {@code DownloadYearMain}. */
    public static final int YEAR = 2026;

    /** Ngày đầu / cuối của {@link #YEAR} — dùng để lọc kết quả theo năm ở bước ánh xạ dữ liệu. */
    public static final LocalDate YEAR_FIRST_DAY = LocalDate.of(YEAR, 1, 1);
    public static final LocalDate YEAR_LAST_DAY = LocalDate.of(YEAR, 12, 31);

    // ------------------------------------------------------------------ HẠN MỨC REQUEST

    /**
     * Số request tối đa mỗi ngày của API Key này (theo yêu cầu: 1000/ngày). Bảng giá công bố trên trang tài liệu là
     * FREE 100 · BASIC 2.000 · PRO 10.000 mỗi ngày, nên nếu gói của bạn khác 1000 thì sửa số này.
     */
    public static final int DAILY_REQUEST_LIMIT = 1000;

    /**
     * Số request giữ lại cho lần chạy sinh trang hằng ngày (cron). Lệnh tải cả năm chỉ được dùng
     * {@code DAILY_REQUEST_LIMIT - RESERVED_REQUESTS}, để không làm cạn hạn mức của trang mới nhất.
     */
    public static final int RESERVED_REQUESTS = 50;

    /**
     * Múi giờ dùng để đếm "một ngày" của hạn mức. Chưa rõ máy chủ reset lúc nào (có thể là 00:00 UTC); nếu bị 429 dù
     * bộ đếm còn dư thì đổi sang {@code ZoneId.of("UTC")}.
     */
    public static final ZoneId BUDGET_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    // ------------------------------------------------------------------ KẾT NỐI

    public static final String DOCS_URL = "https://xosoapi.online/docs#x%E1%BB%95-s%E1%BB%91-vietlott";
    public static final String DEFAULT_BASE_URL = "https://xosoapi.online";
    public static final String API_KEY_HEADER = "X-API-Key";

    /** Tên biến môi trường chứa API Key (không ghi key vào source, không đưa ra HTML/JS). */
    public static final String ENV_API_KEY = "XOSO_API_KEY";

    // ------------------------------------------------------------------ ENDPOINT (theo trang tài liệu)

    /** Danh sách các kỳ quay gần đây — xổ số 3 miền. */
    public static final String PATH_VIETNAM_DRAWS = "/api/v1/vietnam/draws";
    /** Danh sách đài/tỉnh. */
    public static final String PATH_VIETNAM_PROVINCES = "/api/v1/vietnam/provinces";
    /** Điện toán truyền thống: 1*2*3, 6x36, Thần Tài 4. */
    public static final String PATH_DIENTOAN_DRAWS = "/api/v1/dientoan/draws";
    /** Vietlott chi tiết (kèm Jackpot, cơ cấu giải) — Mega, Power, Max3D. */
    public static final String PATH_VIETLOTT_DRAWS = "/api/vietlott/draws";
    /** Kết quả mới nhất của tất cả các miền và Vietlott (tổng hợp). */
    public static final String PATH_LATEST_DRAWS = "/api/latest-draws-vn";
}
