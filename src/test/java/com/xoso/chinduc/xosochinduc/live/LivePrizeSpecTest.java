package com.xoso.chinduc.xosochinduc.live;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LivePrizeSpecTest {

    @Test
    void validatesIndividualSlotsAndPreservesLeadingZeros() {
        assertTrue(LivePrizeSpec.isValidSlot(false, "G8", "05"));
        assertTrue(LivePrizeSpec.isValidSlot(false, "G6", "0012"));
        assertTrue(LivePrizeSpec.isValidSlot(false, "DB", "000001"));
        assertTrue(LivePrizeSpec.isValidSlot(true, "DB", "01234"));
        assertTrue(LivePrizeSpec.isValidSlot(true, "G7", "07"));

        // Sai độ dài hoặc chứa ký tự không phải chữ số ASCII
        assertFalse(LivePrizeSpec.isValidSlot(false, "G8", "5"));
        assertFalse(LivePrizeSpec.isValidSlot(false, "G8", "123"));
        assertFalse(LivePrizeSpec.isValidSlot(false, "G6", "48a2"));
        assertFalse(LivePrizeSpec.isValidSlot(false, "G6", "٤٨١٢")); // Arabic-Indic digits
        assertFalse(LivePrizeSpec.isValidSlot(false, "UNKNOWN", "12"));
        assertFalse(LivePrizeSpec.isValidSlot(true, "G8", "12")); // MB không có G8
    }

    @Test
    void normalizesPartialPrizesIntoFixedLengthSlotArrays() {
        // G6 Miền Trung/Nam có 3 số 4 chữ số: mới ra 1 lô
        List<String> partial = LivePrizeSpec.normalizeSlots(false, "G6", List.of("0412"));
        assertEquals(3, partial.size());
        assertEquals("0412", partial.get(0));
        assertNull(partial.get(1));
        assertNull(partial.get(2));
        assertEquals(1, LivePrizeSpec.countFilled(false, "G6", partial));
        assertFalse(LivePrizeSpec.isPrizeComplete(false, "G6", partial));

        // Slot lỗi xen giữa slot hợp lệ → chỉ loại slot lỗi, giữ nguyên slot hợp lệ
        List<String> mixed = LivePrizeSpec.normalizeSlots(false, "G6", Arrays.asList("4812", "bad", "0099", "9999"));
        assertEquals(3, mixed.size());
        assertEquals("4812", mixed.get(0));
        assertNull(mixed.get(1));
        assertEquals("0099", mixed.get(2));
        assertEquals(2, LivePrizeSpec.countFilled(false, "G6", mixed));
        assertFalse(LivePrizeSpec.isPrizeComplete(false, "G6", mixed));

        // Đủ 3 số hợp lệ
        List<String> full = LivePrizeSpec.normalizeSlots(false, "G6", List.of("4812", "0123", "0099"));
        assertTrue(LivePrizeSpec.isPrizeComplete(false, "G6", full));
        assertEquals(3, LivePrizeSpec.countFilled(false, "G6", full));
    }

    @Test
    void drawOrderAndTotalSlotsMatchOfficialRules() {
        assertEquals(27, LivePrizeSpec.totalSlotsPerStation(true));
        assertEquals(18, LivePrizeSpec.totalSlotsPerStation(false));
        assertEquals(List.of("G1", "G2", "G3", "G4", "G5", "G6", "G7", "DB"), LivePrizeSpec.drawOrder(true));
        assertEquals(List.of("G8", "G7", "G6", "G5", "G4", "G3", "G2", "G1", "DB"), LivePrizeSpec.drawOrder(false));
    }
}
