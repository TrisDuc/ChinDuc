package com.xoso.chinduc.xosochinduc.data.minhngoc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MinhNgocStationSlugsTest {

    @Test
    void knownStations_mapCorrectly() {
        assertEquals("mien-bac", MinhNgocStationSlugs.slugOf("Miền Bắc"));
        assertEquals("thua-thien-hue", MinhNgocStationSlugs.slugOf("Huế"));
        assertEquals("tp-hcm", MinhNgocStationSlugs.slugOf("TP.HCM"));
        assertEquals("da-nang", MinhNgocStationSlugs.slugOf("Đà Nẵng"));
        assertEquals("da-lat", MinhNgocStationSlugs.slugOf("Đà Lạt"));
        assertEquals("vung-tau", MinhNgocStationSlugs.slugOf("Vũng Tàu"));
        assertEquals("dong-thap", MinhNgocStationSlugs.slugOf("Đồng Tháp"));
        assertEquals("khanh-hoa", MinhNgocStationSlugs.slugOf("Khánh Hòa"));
    }

    @Test
    void unknownOrBlank_returnsNull() {
        assertNull(MinhNgocStationSlugs.slugOf(null));
        assertNull(MinhNgocStationSlugs.slugOf(""));
        assertNull(MinhNgocStationSlugs.slugOf("   "));
        assertNull(MinhNgocStationSlugs.slugOf("Không Tồn Tại"));
        assertFalse(MinhNgocStationSlugs.hasSlug("XYZ"));
        assertTrue(MinhNgocStationSlugs.hasSlug("Huế"));
    }
}
