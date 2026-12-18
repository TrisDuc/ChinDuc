package com.xoso.chinduc.xosochinduc.render;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thông tin đại lý hiển thị ở header (dải xanh lá trên cùng) và footer — NƠI DUY NHẤT khai báo, theo nội dung biển hiệu.
 * Đổi số điện thoại / địa chỉ ở đây là mọi trang tự cập nhật. Template đọc qua biến {@code shop}.
 */
public final class SiteInfo {

    /** "Đại lý vé số" + "Chín Đức" ghép thành tên thương hiệu ở logo chữ. */
    private static final String KICKER = "Đại lý vé số";
    private static final String NAME = "Chín Đức";
    private static final String TAGLINE_LEAD = "Chuyên sỉ & lẻ";
    private static final String TAGLINE_REST = "– đổi số trúng lớn các tỉnh";
    private static final String ADDRESS = "A30/8 QL.50, X. Bình Hưng, Thành phố Hồ Chí Minh";

    /** {hiển thị, số để gọi (tel:)}. */
    private static final List<String[]> PHONES = List.of(
            new String[]{"0903.018.221", "0903018221"},
            new String[]{"0916.798.177", "0916798177"});

    private SiteInfo() {
    }

    /** { kicker, name, taglineLead, taglineRest, address, phones[{display, tel}] } */
    public static Map<String, Object> model() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kicker", KICKER);
        m.put("name", NAME);
        m.put("taglineLead", TAGLINE_LEAD);
        m.put("taglineRest", TAGLINE_REST);
        m.put("address", ADDRESS);
        List<Map<String, Object>> phones = new java.util.ArrayList<>();
        for (String[] p : PHONES) {
            Map<String, Object> ph = new LinkedHashMap<>();
            ph.put("display", p[0]);
            ph.put("tel", p[1]);
            phones.add(ph);
        }
        m.put("phones", phones);
        return m;
    }
}
