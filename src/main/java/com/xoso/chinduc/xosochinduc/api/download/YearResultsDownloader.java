package com.xoso.chinduc.xosochinduc.api.download;

import com.xoso.chinduc.xosochinduc.api.XoSoApiConstants;
import com.xoso.chinduc.xosochinduc.api.cache.RawResponseStore;
import com.xoso.chinduc.xosochinduc.api.client.RateLimitException;
import com.xoso.chinduc.xosochinduc.api.client.XoSoApiClient;
import com.xoso.chinduc.xosochinduc.api.config.XoSoApiConfig;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tải kết quả của một năm từ các feed của XoSoAPI và lưu JSON thô vào {@link RawResponseStore}.
 *
 * <p>Cách hoạt động, vì tài liệu công khai chưa mô tả tham số lọc/phân trang:
 * <ul>
 *   <li>Chưa cấu hình tham số nào (mặc định) → mỗi feed đúng <b>1 request</b>, không kèm query. Đây là lượt "thăm dò"
 *       để xem JSON thật trông thế nào (tổng 3 request).</li>
 *   <li>Đã đặt {@code XOSO_API_YEAR_PARAM} / {@code XOSO_API_PAGE_PARAM} / {@code XOSO_API_LIMIT_PARAM} → gửi kèm,
 *       và nếu có tham số trang thì lặp qua các trang tới khi hết dữ liệu, hết {@code XOSO_API_MAX_PAGES}, hoặc
 *       hết hạn mức ngày.</li>
 *   <li>Trang nào đã có trong cache thì bỏ qua, không tốn request (trừ khi {@code XOSO_FORCE_REFRESH=true}).</li>
 *   <li>Gặp {@link RateLimitException} thì dừng toàn bộ ngay; lần chạy sau (hôm sau) sẽ tiếp tục từ trang còn thiếu.</li>
 * </ul>
 */
public final class YearResultsDownloader {

    /** Các feed cần tải. {@code key} là tên thư mục trong cache. */
    public enum Feed {
        VIETNAM("vietnam", XoSoApiConstants.PATH_VIETNAM_DRAWS),
        DIENTOAN("dientoan", XoSoApiConstants.PATH_DIENTOAN_DRAWS),
        VIETLOTT("vietlott", XoSoApiConstants.PATH_VIETLOTT_DRAWS);

        private final String key;
        private final String path;

        Feed(String key, String path) {
            this.key = key;
            this.path = path;
        }

        public String key() { return key; }
        public String path() { return path; }
    }

    /** Kết quả một lần tải. */
    public static final class Summary {
        public int requestsSent;
        public int pagesSaved;
        public int pagesSkippedFromCache;
        /** Khác {@code null} nếu dừng sớm (hết hạn mức…), kèm lý do. */
        public String stoppedEarly;
        public final List<String> savedFiles = new ArrayList<>();
    }

    private static final String[] ARRAY_FIELDS = {"data", "items", "draws", "results", "content", "records"};

    private final XoSoApiClient client;
    private final RawResponseStore store;
    private final XoSoApiConfig config;
    private final ObjectMapper mapper = new ObjectMapper();

    public YearResultsDownloader(XoSoApiClient client, RawResponseStore store, XoSoApiConfig config) {
        this.client = client;
        this.store = store;
        this.config = config;
    }

    public Summary download(int year, List<Feed> feeds) {
        Summary summary = new Summary();
        for (Feed feed : feeds) {
            if (!downloadFeed(year, feed, summary)) {
                break; // hết hạn mức: dừng hẳn, không thử feed kế
            }
        }
        return summary;
    }

    /** @return {@code false} nếu phải dừng toàn bộ vì hết hạn mức. */
    private boolean downloadFeed(int year, Feed feed, Summary summary) {
        boolean paging = config.pagingEnabled();
        int pages = paging ? config.maxPages() : 1;

        for (int n = 0; n < pages; n++) {
            int page = paging ? config.firstPage() + n : 1;
            String body;

            if (store.exists(year, feed.key(), page) && !config.forceRefresh()) {
                summary.pagesSkippedFromCache++;
                if (!paging) {
                    return true;
                }
                body = store.read(year, feed.key(), page);
            } else {
                try {
                    summary.requestsSent++;
                    body = client.get(feed.path(), buildQuery(year, page, paging));
                } catch (RateLimitException e) {
                    // statusCode 0 = chính bộ đếm nội bộ từ chối → chưa có request nào thật sự được gửi.
                    if (e.statusCode() == 0) {
                        summary.requestsSent--;
                    }
                    summary.stoppedEarly = e.getMessage();
                    return false;
                }
                summary.savedFiles.add(store.write(year, feed.key(), page, body).toString());
                summary.pagesSaved++;
                if (!paging) {
                    return true;
                }
            }

            int items = countItems(body);
            if (items <= 0) {
                break; // hết dữ liệu (hoặc không nhận ra cấu trúc → dừng để khỏi tốn request vô ích)
            }
            if (config.pageSize() > 0 && items < config.pageSize()) {
                break; // trang cuối
            }
        }
        return true;
    }

    private Map<String, String> buildQuery(int year, int page, boolean paging) {
        Map<String, String> q = new LinkedHashMap<>();
        if (!config.yearParam().isEmpty()) {
            q.put(config.yearParam(), Integer.toString(year));
        }
        if (paging) {
            q.put(config.pageParam(), Integer.toString(page));
        }
        if (!config.limitParam().isEmpty() && config.pageSize() > 0) {
            q.put(config.limitParam(), Integer.toString(config.pageSize()));
        }
        return q;
    }

    /**
     * Đếm số phần tử của mảng kết quả: thân là mảng, hoặc một trường mảng quen thuộc (data/items/draws/…), hoặc
     * trường mảng đầu tiên tìm thấy. Trả 0 nếu không nhận ra.
     */
    private int countItems(String body) {
        JsonNode root = mapper.readTree(body);
        if (root == null) {
            return 0;
        }
        if (root.isArray()) {
            return root.size();
        }
        for (String f : ARRAY_FIELDS) {
            JsonNode n = root.get(f);
            if (n != null && n.isArray()) {
                return n.size();
            }
        }
        if (root.isObject()) {
            for (java.util.Iterator<JsonNode> it = root.iterator(); it.hasNext(); ) {
                JsonNode n = it.next();
                if (n.isArray()) {
                    return n.size();
                }
            }
        }
        return 0;
    }
}
