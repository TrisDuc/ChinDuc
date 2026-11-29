package com.xoso.chinduc.xosochinduc.model;

import java.util.List;

/**
 * Kết quả MỘT kỳ quay của một game điện toán. Mọi số là String để giữ số 0 đứng đầu.
 *
 *   groups : các nhóm bi hiển thị cạnh nhau.  1*2*3 → [[2],[2,8],[5,9,1]];  Thần Tài 4 → [[6,2,0,5]];
 *            Mega 6/45, 6X36 → [[05,09,17,18,34,36]];  Power 6/55 → 6 số chính.
 *   bonus  : bi phụ (chỉ Power 6/55), null nếu game không có.
 *   prizes : danh sách giải theo hàng (chỉ Max 4D: mỗi giải là các dãy 4 chữ số), rỗng nếu game dùng bi.
 *   drawNo : số kỳ quay, ví dụ "#01512"; null nếu nguồn không có.
 */
public class DienToanResult {

    private final String drawNo;
    private final List<List<String>> groups;
    private final String bonus;
    private final List<Prize> prizes;

    private DienToanResult(String drawNo, List<List<String>> groups, String bonus, List<Prize> prizes) {
        this.drawNo = drawNo;
        this.groups = groups;
        this.bonus = bonus;
        this.prizes = prizes;
    }

    /** Game dùng bi (1*2*3, Thần Tài 4, 6X36, Mega 6/45, Power 6/55). {@code bonus} có thể null. */
    public static DienToanResult ofBalls(String drawNo, List<List<String>> groups, String bonus) {
        return new DienToanResult(drawNo, groups, bonus, List.of());
    }

    /** Game dùng bảng giải (Max 4D). */
    public static DienToanResult ofPrizes(String drawNo, List<Prize> prizes) {
        return new DienToanResult(drawNo, List.of(), null, prizes);
    }

    public String getDrawNo() {
        return drawNo;
    }

    public List<List<String>> getGroups() {
        return groups;
    }

    public String getBonus() {
        return bonus;
    }

    public List<Prize> getPrizes() {
        return prizes;
    }
}
