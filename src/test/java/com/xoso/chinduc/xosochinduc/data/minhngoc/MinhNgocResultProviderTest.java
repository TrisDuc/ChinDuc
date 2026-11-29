package com.xoso.chinduc.xosochinduc.data.minhngoc;

import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocFixtures.FakeSource;
import com.xoso.chinduc.xosochinduc.model.Prize;
import com.xoso.chinduc.xosochinduc.model.PrizeRow;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MinhNgocResultProviderTest {

    private static final LocalDate MON = LocalDate.of(2026, 11, 9);       // Thứ Hai: Huế, Phú Yên | TP.HCM, Đồng Tháp, Cà Mau

    @Test
    void sameEndpointIsNeverRequestedTwiceAndStatusReusesTheResult() {
        FakeSource src = new FakeSource(MinhNgocFixtures::ok);
        MinhNgocResultProvider p = new MinhNgocResultProvider(src);

        List<Prize> first = p.getMienBac(MON);
        assertEquals("COMPLETED", p.getStatus(MON, "MB"));              // trước đây gọi getMienBac() lần 2 → request thứ 2
        List<Prize> second = p.getMienBac(MON);

        assertEquals(1, src.calls.size());
        assertEquals("/getkqxs/mien-bac/09-11-2026.js", src.calls.get(0));
        assertEquals(first.size(), second.size());

        p.getMienTrung(MON, List.of("Huế", "Phú Yên"));
        p.getMienTrung(MON, List.of("Huế"));                           // trang chi tiết dùng lại kết quả của trang tổng hợp
        assertEquals(3, src.calls.size());
        assertEquals(3, p.getRequestCount());
        assertTrue(p.getCacheHitCount() >= 3);
    }

    @Test
    void http404YieldsEmptyAndIsNotRetried() {
        FakeSource src = new FakeSource(path -> {
            throw new MinhNgocClientException("404 — không tìm thấy " + path, 404);
        });
        MinhNgocResultProvider p = new MinhNgocResultProvider(src);

        assertTrue(p.getMienBac(MON).isEmpty());
        assertEquals("PENDING", p.getStatus(MON, "MB"));
        assertTrue(p.getMienNam(MON, List.of("TP.HCM", "Cà Mau")).isEmpty());
        p.getMienBac(MON);
        assertEquals(1 + 2, src.calls.size());                          // mỗi endpoint đúng một lần, kể cả khi lỗi
    }

    @Test
    void timeoutAndEmptyResponseAreHandled() {
        FakeSource timeout = new FakeSource(path -> {
            throw new MinhNgocClientException("Không kết nối được Minh Ngọc (" + path + "): Read timed out", 0);
        });
        assertTrue(new MinhNgocResultProvider(timeout).getMienBac(MON).isEmpty());

        FakeSource blank = new FakeSource(path -> "   ");
        assertTrue(new MinhNgocResultProvider(blank).getMienTrung(MON, List.of("Huế")).isEmpty());

        FakeSource noTable = new FakeSource(path -> "$(\"#x\").append('<select></select>');");
        assertTrue(new MinhNgocResultProvider(noTable).getMienBac(MON).isEmpty());
    }

    @Test
    void responseWithDifferentDateIsRejected() {
        FakeSource src = new FakeSource(path -> MinhNgocFixtures.js(MON.minusDays(1), false, 0));   // nguồn trả ngày hôm trước
        MinhNgocResultProvider p = new MinhNgocResultProvider(src);
        assertTrue(p.getMienBac(MON).isEmpty());
        assertTrue(p.getMienTrung(MON, List.of("Huế")).isEmpty());
    }

    @Test
    void stationNotScheduledThatWeekdayMakesNoRequest() {
        FakeSource src = new FakeSource(MinhNgocFixtures::ok);
        MinhNgocResultProvider p = new MinhNgocResultProvider(src);
        LocalDate tuesday = MON.plusDays(1);                            // Huế không mở thưởng Thứ Ba
        assertTrue(p.getMienTrung(tuesday, List.of("Huế")).isEmpty());
        assertTrue(p.getMienNam(MON, List.of("Bến Tre")).isEmpty());   // Bến Tre quay Thứ Ba
        assertEquals(0, src.calls.size());
    }

    @Test
    void multiStationRowsKeepColumnOrderLeadingZerosAndOneFailedStation() {
        FakeSource src = new FakeSource(path -> {
            if (path.contains("phu-yen")) {
                throw new MinhNgocClientException("500", 500);
            }
            return MinhNgocFixtures.ok(path);
        });
        MinhNgocResultProvider p = new MinhNgocResultProvider(src);
        List<PrizeRow> rows = p.getMienTrung(MON, List.of("Huế", "Phú Yên"));

        assertEquals(9, rows.size());
        assertEquals("Giải tám", rows.get(0).getName());                // G8 → ĐB
        assertEquals("Giải Đặc biệt", rows.get(8).getName());
        PrizeRow db = rows.get(8);
        assertEquals(2, db.getResultsByStation().size());               // một cột mỗi đài, theo thứ tự yêu cầu
        assertEquals(List.of("01234"), db.getResultsByStation().get(0));
        assertTrue(db.getResultsByStation().get(1).isEmpty());          // đài lỗi: cột rỗng, không lấy ngày khác
    }

    @Test
    void mienBacStatusIsPendingUntilEnoughPrizesAreOut() {
        FakeSource partial = new FakeSource(path -> "$(\"#x\").append('<table class=\\\"box_kqxs_mini\\\">"
                + "<td class=\\\"ngay\\\">Ng&agrave;y: 09/11/2026</td><td class=\\\"giaidb\\\">01234</td></table>');");
        assertEquals("PENDING", new MinhNgocResultProvider(partial).getStatus(MON, "MB"));
        assertEquals("COMPLETED", new MinhNgocResultProvider(new FakeSource(MinhNgocFixtures::ok)).getStatus(MON, "MB"));
    }
}
