package com.xoso.chinduc.xosochinduc.api.download;

import com.xoso.chinduc.xosochinduc.api.XoSoApiConstants;
import com.xoso.chinduc.xosochinduc.api.cache.RawResponseStore;
import com.xoso.chinduc.xosochinduc.api.client.RequestBudget;
import com.xoso.chinduc.xosochinduc.api.client.XoSoApiClient;
import com.xoso.chinduc.xosochinduc.api.client.XoSoApiException;
import com.xoso.chinduc.xosochinduc.api.config.XoSoApiConfig;

import java.util.Arrays;

/**
 * Điểm chạy để tải kết quả cả năm {@link XoSoApiConstants#YEAR} về thư mục cache (JSON thô).
 *
 * <p>Chạy: đặt {@code XOSO_API_KEY} rồi chạy {@code main()} này trong IDE, hoặc
 * {@code mvn compile exec:java -Dexec.mainClass=com.xoso.chinduc.xosochinduc.api.download.DownloadYearMain}.
 * Lần đầu (chưa đặt tham số trang/năm) chỉ tốn 3 request để lấy JSON mẫu.
 */
public final class DownloadYearMain {

    private DownloadYearMain() {
    }

    public static void main(String[] args) {
        int year = XoSoApiConstants.YEAR;
        XoSoApiConfig config = XoSoApiConfig.fromEnvironment();

        RequestBudget budget = new RequestBudget(config.cacheDir().resolve("request-budget.properties"));
        System.out.println("Năm cần tải : " + year + "  (" + XoSoApiConstants.YEAR_FIRST_DAY + " → "
                + XoSoApiConstants.YEAR_LAST_DAY + ")");
        System.out.println("Cấu hình    : " + config);
        System.out.println("Hạn mức hôm nay: đã dùng " + budget.used() + "/" + XoSoApiConstants.DAILY_REQUEST_LIMIT
                + ", lệnh này được dùng thêm tối đa " + budget.remaining(false)
                + " (giữ lại " + XoSoApiConstants.RESERVED_REQUESTS + " cho lần chạy hằng ngày)");

        try {
            XoSoApiClient client = new XoSoApiClient(config, budget, false);
            YearResultsDownloader downloader =
                    new YearResultsDownloader(client, new RawResponseStore(config.cacheDir()), config);
            YearResultsDownloader.Summary s = downloader.download(year, Arrays.asList(YearResultsDownloader.Feed.values()));

            System.out.println();
            System.out.println("Request đã gửi        : " + s.requestsSent);
            System.out.println("Trang đã lưu          : " + s.pagesSaved);
            System.out.println("Trang bỏ qua (cache)  : " + s.pagesSkippedFromCache);
            s.savedFiles.forEach(f -> System.out.println("  + " + f));
            System.out.println("Hạn mức còn lại hôm nay: " + budget.remaining(true) + "/" + XoSoApiConstants.DAILY_REQUEST_LIMIT);
            if (s.stoppedEarly != null) {
                System.out.println("DỪNG SỚM: " + s.stoppedEarly);
                System.exit(3);
            }
        } catch (IllegalStateException | XoSoApiException e) {
            // Chỉ in thông điệp — không in cấu hình đầy đủ hay stack trace có thể kèm header.
            System.err.println("LỖI: " + e.getMessage());
            System.exit(2);
        }
    }
}
