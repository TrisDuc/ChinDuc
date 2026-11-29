package com.xoso.chinduc.xosochinduc.publish;

import com.xoso.chinduc.xosochinduc.data.LotteryResultProvider;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocLotteryParser;
import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider;
import com.xoso.chinduc.xosochinduc.model.Prize;
import com.xoso.chinduc.xosochinduc.model.PrizeRow;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Cấp dữ liệu cho generator: NGÀY ĐANG CẬP NHẬT lấy từ {@link DayState} (những giải đã publish + giải mới vừa hợp lệ),
 * các ngày trước (bảng "cùng thứ tuần trước") lấy từ bộ nhớ đệm trong trạng thái, nếu chưa có mới hỏi Minh Ngọc.
 *
 * <p>Dữ liệu trả về luôn có ĐỦ các hàng giải; giải chưa có kết quả là danh sách rỗng → template giữ nguyên animation loading
 * ở đúng ô đó. Miền chưa có giải nào cho ra danh sách rỗng → template hiện "đang chờ kết quả" như trước.
 */
public class StatefulResultProvider implements LotteryResultProvider {

    private final DayState state;
    private final MinhNgocResultProvider remote;

    public StatefulResultProvider(DayState state, MinhNgocResultProvider remote) {
        this.state = state;
        this.remote = remote;
    }

    @Override
    public List<Prize> getMienBac(LocalDate date) {
        if (!date.equals(state.date())) {
            return remote.getMienBac(date);
        }
        if (!state.hasAny("MB")) {
            return List.of();
        }
        return MinhNgocLotteryParser.toMienBacPrizes(state.prizes("MB", "MB"));
    }

    @Override
    public List<PrizeRow> getMienTrung(LocalDate date, List<String> stations) {
        return rows("MT", date, stations);
    }

    @Override
    public List<PrizeRow> getMienNam(LocalDate date, List<String> stations) {
        return rows("MN", date, stations);
    }

    private List<PrizeRow> rows(String region, LocalDate date, List<String> stations) {
        if (stations == null || stations.isEmpty()) {
            return List.of();
        }
        List<Map<String, List<String>>> perStation = new ArrayList<>(stations.size());
        boolean any = false;
        for (String station : stations) {
            Map<String, List<String>> prizes;
            if (date.equals(state.date())) {
                prizes = state.prizes(region, station);
            } else {
                prizes = state.history(region, station, date);
                if (prizes.isEmpty()) {
                    prizes = remote.stationPrizes(region, station, date);
                    state.putHistoryIfComplete(region, station, date, prizes);
                }
            }
            any |= !prizes.isEmpty();
            perStation.add(prizes);
        }
        // Ngày đang cập nhật: miền đã có giải nào đó thì hiện đủ bảng (ô chưa có = loading). Ngày khác: không có gì = chờ.
        boolean showSkeleton = date.equals(state.date()) ? state.hasAny(region) : any;
        return showSkeleton ? MinhNgocLotteryParser.toPrizeRows(perStation) : List.of();
    }

    @Override
    public String getStatus(LocalDate date, String regionCode) {
        if (!date.equals(state.date())) {
            return remote.getStatus(date, regionCode);
        }
        return state.isRegionComplete(regionCode, PublishTask.stationsOf(regionCode, date)) ? "COMPLETED" : "PENDING";
    }

    @Override
    public String getUpdatedAtDisplay(LocalDate date, String regionCode) {
        if (date.equals(state.date()) && state.updatedAt() != null) {
            return state.updatedAt();
        }
        return remote.getUpdatedAtDisplay(date, regionCode);
    }

    @Override
    public boolean isDemo() {
        return false;
    }
}
