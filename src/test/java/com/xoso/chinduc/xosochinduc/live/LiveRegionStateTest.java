package com.xoso.chinduc.xosochinduc.live;

import com.xoso.chinduc.xosochinduc.publish.DayState;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiveRegionStateTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 26);
    private static final ObjectMapper JSON = new ObjectMapper();

    private static Map<String, List<String>> fullStationPrizes(String g4SecondSlot) {
        Map<String, List<String>> p = new LinkedHashMap<>();
        p.put("G8", List.of("58"));
        p.put("G7", List.of("012"));
        p.put("G6", List.of("4812", "0912", "3344"));
        p.put("G5", List.of("7788"));
        p.put("G4", List.of("10001", g4SecondSlot, "30003", "40004", "50005", "60006", "70007"));
        p.put("G3", List.of("11223", "44556"));
        p.put("G2", List.of("99887"));
        p.put("G1", List.of("55443"));
        p.put("DB", List.of("012345"));
        return p;
    }

    @Test
    void fullFourPhaseLifecycleWithCorrectionsAndFinalizedLock() {
        List<String> stations = List.of("Đà Nẵng");
        LiveRegionState state = new LiveRegionState(DATE, "MT", stations);
        assertEquals(LivePhase.WAITING, state.phase());
        assertEquals(18, state.totalSlots());
        assertEquals(0, state.filledSlots());

        Instant t0 = Instant.parse("2026-12-26T10:15:00Z"); // 17:15:00 VN

        // 1) WAITING -> LIVE khi có giải lẻ đầu tiên (G8 đủ, G6 mới ra 1/3 lô)
        Map<String, List<String>> snap1 = Map.of(
                "G8", List.of("58"),
                "G6", List.of("4812")
        );
        LiveRegionState.UpdateOutcome o1 = state.applySnapshot(Map.of("Đà Nẵng", snap1), true, false, t0, 180);
        assertTrue(o1.changed());
        assertTrue(o1.phaseChanged());
        assertTrue(o1.newlyCompletedPrize()); // G8 hoàn chỉnh
        assertEquals(LivePhase.LIVE, state.phase());
        assertEquals(2, state.filledSlots());
        assertEquals("4812", state.stationSlots("Đà Nẵng").get("G6").get(0));
        assertNull(state.stationSlots("Đà Nẵng").get("G6").get(1));
        assertTrue(state.completedPrizesByStation().get("Đà Nẵng").containsKey("G8"));
        assertFalse(state.completedPrizesByStation().get("Đà Nẵng").containsKey("G6"));

        // 2) Đính chính trong pha LIVE (G6 lô 1 sửa 4812 -> 4892)
        Instant t1 = t0.plusSeconds(20);
        LiveRegionState.UpdateOutcome o2 = state.applySnapshot(
                Map.of("Đà Nẵng", Map.of("G6", List.of("4892"))), true, false, t1, 180);
        assertTrue(o2.changed());
        assertEquals(1, o2.correctedSlots());
        assertEquals("4892", state.stationSlots("Đà Nẵng").get("G6").get(0));
        assertEquals(1, state.corrections().size());
        assertEquals("4812", state.corrections().get(0).oldValue());
        assertEquals("4892", state.corrections().get(0).newValue());
        assertEquals("G6", state.corrections().get(0).prize());
        assertEquals(1, state.corrections().get(0).slot());

        // 3) Đủ 100% số -> chuyển LIVE -> VERIFYING
        Instant t2 = t1.plusSeconds(30);
        LiveRegionState.UpdateOutcome o3 = state.applySnapshot(
                Map.of("Đà Nẵng", fullStationPrizes("84921")), true, false, t2, 180);
        assertEquals(LivePhase.VERIFYING, state.phase());
        assertEquals(18, state.filledSlots());
        assertTrue(o3.phaseChanged());

        // 4) Đính chính trong pha VERIFYING (G4 lô 2: 84921 -> 84931) → ghi nhận correction và reset mốc grace
        Instant t3 = t2.plusSeconds(100);
        LiveRegionState.UpdateOutcome o4 = state.applySnapshot(
                Map.of("Đà Nẵng", fullStationPrizes("84931")), true, false, t3, 180);
        assertEquals(LivePhase.VERIFYING, state.phase());
        assertEquals(1, o4.correctedSlots());
        assertTrue(o4.correctedCompletedPrize());
        assertEquals("84931", state.stationSlots("Đà Nẵng").get("G4").get(1));
        assertEquals(t3.getEpochSecond(), state.verifyingSinceEpochSec());

        // 5) Sau t3 + 120s (chưa đủ 180s grace) -> vẫn VERIFYING
        Instant t4 = t3.plusSeconds(120);
        LiveRegionState.UpdateOutcome o5 = state.applySnapshot(
                Map.of("Đà Nẵng", fullStationPrizes("84931")), true, false, t4, 180);
        assertEquals(LivePhase.VERIFYING, state.phase());
        assertFalse(o5.changed());

        // 6) Sau t3 + 180s không đổi -> chốt FINALIZED
        Instant t5 = t3.plusSeconds(180);
        LiveRegionState.UpdateOutcome o6 = state.applySnapshot(
                Map.of("Đà Nẵng", fullStationPrizes("84931")), true, false, t5, 180);
        assertEquals(LivePhase.FINALIZED, state.phase());
        assertTrue(o6.phaseChanged());

        // 7) Khi đã FINALIZED → từ chối mọi thay đổi (khóa cứng immutable)
        int revBefore = state.revision();
        int corrBefore = state.corrections().size();
        LiveRegionState.UpdateOutcome o7 = state.applySnapshot(
                Map.of("Đà Nẵng", fullStationPrizes("99999")), true, false, t5.plusSeconds(10), 180);
        assertFalse(o7.changed());
        assertEquals(revBefore, state.revision());
        assertEquals(corrBefore, state.corrections().size());
        assertEquals("84931", state.stationSlots("Đà Nẵng").get("G4").get(1));
    }

    @Test
    void crossCheckAllSourcesMatchedFinalizesImmediately() {
        LiveRegionState state = new LiveRegionState(DATE, "MT", List.of("Đà Nẵng"));
        Instant now = Instant.parse("2026-12-26T10:35:00Z");

        state.applySnapshot(Map.of("Đà Nẵng", fullStationPrizes("84931")), true, true, now, 180);
        assertEquals(LivePhase.FINALIZED, state.phase());
    }

    @Test
    @SuppressWarnings("unchecked")
    void publicAndInternalJsonSerializeAndRoundTripCorrectly() {
        LiveRegionState state = new LiveRegionState(DATE, "MT", List.of("Đà Nẵng"));
        state.applySnapshot(Map.of("Đà Nẵng", Map.of("G8", List.of("58"), "G6", List.of("4812"))),
                true, false, Instant.parse("2026-12-26T10:18:42Z"), 180);

        String publicJson = state.toPublicJson();
        Map<String, Object> parsed = JSON.readValue(publicJson, Map.class);
        assertEquals(1, parsed.get("schemaVersion"));
        assertEquals("MT", parsed.get("region"));
        assertEquals("LIVE", parsed.get("phase"));
        assertEquals("17:15", parsed.get("drawStartTime"));
        assertEquals("17:18:42", parsed.get("updatedAtDisplay"));
        assertEquals(18, parsed.get("totalSlots"));
        assertEquals(2, parsed.get("filledSlots"));

        String internalJson = state.toInternalJson();
        LiveRegionState restored = LiveRegionState.fromInternalJson(internalJson);
        assertEquals(state.revision(), restored.revision());
        assertEquals(state.phase(), restored.phase());
        assertEquals(state.filledSlots(), restored.filledSlots());
        assertEquals("4812", restored.stationSlots("Đà Nẵng").get("G6").get(0));
        assertNull(restored.stationSlots("Đà Nẵng").get("G6").get(1));
    }

    @Test
    void dayStateAllowsCorrectionBeforeFinalizedAndLocksAfterFinalized() {
        DayState ds = new DayState(DATE);
        List<String> added = ds.merge("MT", "Đà Nẵng", Map.of("G8", List.of("58")));
        assertEquals(List.of("MT/Đà Nẵng/G8"), added);
        assertEquals(List.of("58"), ds.prizes("MT", "Đà Nẵng").get("G8"));

        // Trước FINALIZED: cho phép đính chính số hợp lệ mới
        List<String> corrected = ds.merge("MT", "Đà Nẵng", Map.of("G8", List.of("59")));
        assertEquals(List.of("MT/Đà Nẵng/G8"), corrected);
        assertEquals(List.of("59"), ds.prizes("MT", "Đà Nẵng").get("G8"));

        // Chốt FINALIZED và serialize/parse
        ds.markRegionFinalized("MT");
        DayState parsed = DayState.parse(ds.serialize());
        assertTrue(parsed.isRegionFinalized("MT"));
        assertFalse(parsed.isRegionFinalized("MN"));

        // Sau FINALIZED: khóa cứng, bỏ qua mọi sửa đổi
        List<String> rejected = parsed.merge("MT", "Đà Nẵng", Map.of("G8", List.of("60")));
        assertTrue(rejected.isEmpty());
        assertEquals(List.of("59"), parsed.prizes("MT", "Đà Nẵng").get("G8"));
    }
}
