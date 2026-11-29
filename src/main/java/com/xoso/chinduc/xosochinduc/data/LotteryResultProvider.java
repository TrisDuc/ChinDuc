package com.xoso.chinduc.xosochinduc.data;

import com.xoso.chinduc.xosochinduc.model.DienToanResult;
import com.xoso.chinduc.xosochinduc.model.Prize;
import com.xoso.chinduc.xosochinduc.model.PrizeRow;
import com.xoso.chinduc.xosochinduc.schedule.DienToanGame;

import java.time.LocalDate;
import java.util.List;

/**
 * Nguồn dữ liệu kết quả thật. ĐÂY LÀ PHẦN BẠN CẦN TỰ TRIỂN KHAI: gọi API
 * hoặc scrape nguồn kết quả bạn đang dùng, rồi trả về đúng cấu trúc mà các
 * template Thymeleaf cần. StaticSiteGenerator chỉ biết gọi interface này —
 * không quan tâm dữ liệu lấy từ đâu.
 */
public interface LotteryResultProvider {

    /** 8 hạng giải XSMB cho ngày chỉ định (ĐB, G1, G2, G3, G4, G5, G6, G7). */
    List<Prize>  getMienBac(LocalDate date);

    /**
     * 9 hàng giải XSMT (G8…ĐB), mỗi hàng trải theo đúng số đài trong
     * "stations" và cùng thứ tự.
     */
    List<PrizeRow> getMienTrung(LocalDate date, List<String> stations);

    /** Tương tự getMienTrung, cho Miền Nam. */
    List<PrizeRow> getMienNam(LocalDate date, List<String> stations);

    /** "PENDING" nếu đài chưa công bố xong, "COMPLETED" nếu đã đầy đủ. */
    String getStatus(LocalDate date, String regionCode);

    /** Giờ cập nhật hiển thị, ví dụ "22/10/2026 18:30", hoặc null nếu chưa có. */
    String getUpdatedAtDisplay(LocalDate date, String regionCode);

    /**
     * true nếu dữ liệu chỉ là DEMO (không phải kết quả thật). Khi true, mọi trang đều hiện dải cảnh báo
     * "DEMO" và có thẻ noindex. Nguồn dữ liệu thật giữ nguyên mặc định false.
     */
    default boolean isDemo() {
        return false;
    }

    /**
     * "Loại vé" của một đài trong ngày, ví dụ "K3T10" hoặc "10K3" — hiển thị cạnh mã đài và in ở hàng
     * mã vé của bản in vé dò. Trả về null nếu nguồn không có thông tin này.
     */
    default String getTicketCode(LocalDate date, String stationName) {
        return null;
    }

    /**
     * Kết quả một kỳ quay điện toán của {@code game} trong ngày {@code date}, hoặc null nếu nguồn không có.
     * StaticSiteGenerator chỉ hỏi vào những ngày game đó có lịch quay (xem DienToanSchedule). Mặc định null:
     * nguồn dữ liệu chưa hỗ trợ điện toán thì khối "Điện toán" đơn giản không hiện.
     */
    default DienToanResult getDienToan(DienToanGame game, LocalDate date) {
        return null;
    }
}
