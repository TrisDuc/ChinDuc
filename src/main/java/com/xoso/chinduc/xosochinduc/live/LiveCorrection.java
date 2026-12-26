package com.xoso.chinduc.xosochinduc.live;

/**
 * Bản ghi đính chính một ô số trong pha {@link LivePhase#LIVE} hoặc {@link LivePhase#VERIFYING}.
 *
 * @param station  tên đài (hoặc "Miền Bắc" với MB)
 * @param prize    mã giải (G8..G1, DB)
 * @param slot     thứ tự lô trong giải, đánh số từ 1 (1-based: lô 1, lô 2, …)
 * @param oldValue số cũ trước khi đính chính (giữ số 0 đầu)
 * @param newValue số mới sau khi đính chính (giữ số 0 đầu)
 * @param at       thời điểm ghi nhận đính chính theo giờ VN (HH:mm:ss)
 */
public record LiveCorrection(
        String station,
        String prize,
        int slot,
        String oldValue,
        String newValue,
        String at) {
}
