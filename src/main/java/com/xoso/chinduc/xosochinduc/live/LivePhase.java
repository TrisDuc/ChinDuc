package com.xoso.chinduc.xosochinduc.live;

/**
 * Vòng đời 4 pha của tường thuật trực tiếp cho từng miền (MN / MT / MB):
 * <ul>
 *   <li>{@link #WAITING}: chưa đến giờ quay hoặc chưa có số nào.</li>
 *   <li>{@link #LIVE}: đang quay trực tiếp — nhận từng slot lẻ, cho phép đính chính số.</li>
 *   <li>{@link #VERIFYING}: đã đủ 100% slot của toàn miền, mở cửa rà soát / đính chính trong grace window.</li>
 *   <li>{@link #FINALIZED}: đã chốt sổ (immutable), khóa cứng kết quả và dừng live polling.</li>
 * </ul>
 */
public enum LivePhase {
    WAITING,
    LIVE,
    VERIFYING,
    FINALIZED
}
