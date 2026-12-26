package com.xoso.chinduc.xosochinduc.live;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Tầng trừu tượng cho nguồn dữ liệu tường thuật trực tiếp (Multi-Source Architecture).
 *
 * <p>Mỗi nguồn có thể trả về kết quả từng slot lẻ (bao gồm giải đang ra dở chưa đủ số).
 * Hệ thống có thể ghép nhiều nguồn song song: nguồn 1 (Minh Ngọc), nguồn 2 (API độc lập cấu hình qua env),
 * và nguồn 3 (Admin Override trên S3).
 */
public interface LiveResultSource {

    /** Tên định danh nguồn dùng trong log (vd: {@code "minh-ngoc"}, {@code "secondary-http"}, {@code "s3-override"}). */
    String name();

    /** Nguồn có đang bật hay không (nguồn 2 mặc định tắt nếu chưa cấu hình URL/key). */
    default boolean isEnabled() {
        return true;
    }

    /**
     * {@code true} nếu đây là nguồn ghi đè chủ động (Admin Override) có độ ưu tiên cao nhất,
     * ghi đè mọi nguồn tự động khác ở bất kỳ slot nào có giá trị hợp lệ.
     */
    default boolean isOverride() {
        return false;
    }

    /**
     * Lấy ảnh chụp kết quả hiện tại của một miền trong ngày {@code date}.
     *
     * @param region   {@code MN | MT | MB}
     * @param date     ngày mở thưởng (giờ VN)
     * @param stations danh sách đài theo lịch ngày đó (với MB là {@code ["MB"]})
     * @return map {@code stationName -> prizeCode -> List<String>} (mỗi list có thể chứa {@code null} ở slot chưa quay,
     *         hoặc ít phần tử hơn số lô của giải). Trả map rỗng nếu chưa có dữ liệu.
     * @throws RuntimeException khi lỗi mạng/timeout/HTTP để {@link MultiSourceLiveProvider} ghi nhận và failover.
     */
    Map<String, Map<String, List<String>>> fetch(String region, LocalDate date, List<String> stations);
}
