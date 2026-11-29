package com.xoso.chinduc.xosochinduc.data.minhngoc;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinhNgocLotteryParserTest {

    private static final LocalDate D = LocalDate.of(2026, 11, 9);

    /** Hồi quy StackOverflowError: regex cũ (?:\\'|[^'])* tràn stack với response chỉ ~4 KB. */
    @Test
    void largeResponsesDoNotOverflowTheStack() {
        for (int padCells : new int[] {100, 1_000, 40_000}) {          // ~4 KB, ~50 KB, ~2 MB
            String raw = MinhNgocFixtures.js(D, true, padCells);
            MinhNgocLotteryParser.Parsed parsed = assertDoesNotThrow(() -> MinhNgocLotteryParser.parse(raw));
            assertEquals(D, parsed.drawDate());
            assertEquals(9, parsed.prizes().size());
        }
    }

    @Test
    void keepsLeadingZerosAsStrings() {
        Map<String, List<String>> p = MinhNgocLotteryParser.parse(MinhNgocFixtures.js(D, true, 0)).prizes();
        assertEquals(List.of("01234"), p.get("DB"));
        assertEquals(List.of("00123"), p.get("G1"));
        assertEquals(List.of("012", "345", "678"), p.get("G6"));
        assertEquals(List.of("07", "08", "09", "10"), p.get("G7"));
        assertEquals(List.of("05"), p.get("G8"));
    }

    @Test
    void escapedBackslashRightBeforeClosingQuoteEndsTheString() {
        String raw = "$(\"#x\").append('<table><td class=\\\"giai1\\\">00123</td>\\\\');$(\"#y\").append('khac');";
        assertEquals(List.of("00123"), MinhNgocLotteryParser.parse(raw).prizes().get("G1"));
    }

    @Test
    void responseWithoutResultTableIsEmpty() {
        for (String raw : new String[] {null, "", "   ", "$(\"#x\").append('<select><option>Ca Mau</option></select>');"}) {
            MinhNgocLotteryParser.Parsed parsed = MinhNgocLotteryParser.parse(raw);
            assertNull(parsed.drawDate());
            assertTrue(parsed.prizes().isEmpty());
        }
    }

    @Test
    void parseMatchesLegacyEntryPoints() {
        String raw = MinhNgocFixtures.js(D, false, 0);
        assertEquals(D, MinhNgocLotteryParser.parseDrawDate(raw));
        assertEquals(MinhNgocLotteryParser.parse(raw).prizes(), MinhNgocLotteryParser.parseStationPrizes(raw));
        assertEquals(8, MinhNgocLotteryParser.parseMienBac(raw).size());
    }
}
