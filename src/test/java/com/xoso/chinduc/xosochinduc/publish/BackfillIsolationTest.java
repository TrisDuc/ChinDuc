package com.xoso.chinduc.xosochinduc.publish;

import com.xoso.chinduc.xosochinduc.data.minhngoc.MinhNgocResultProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BackfillIsolationTest {
    @TempDir Path out;

    @Test
    void overwriteOfCachedArchiveOnlyWritesDatedPagesAndState() {
        var config = PublishConfig.from(Map.of("SITE_BUCKET", "test", "OUTPUT_DIR", out.toString(),
                "SITE_BASE_URL", "https://example.org", "CF_DISTRIBUTION_ID", "legacy")::get);
        var date = LocalDate.of(2026, 11, 9);
        var remote = mock(MinhNgocResultProvider.class);
        when(remote.mienBacPrizes(date)).thenReturn(Map.of("DB", List.of("01234")));
        var store = mock(StateStore.class);
        when(store.load(date)).thenReturn(new StateStore.Loaded(new DayState(date), "old"));
        var objects = mock(SiteS3Publisher.class);
        var sitemap = mock(SitemapUpdater.class);
        var cf = mock(CloudFrontInvalidator.class);
        when(objects.publish(eq(out), any())).thenAnswer(call -> {
            try (var files = Files.walk(out)) {
                var keys = files.filter(Files::isRegularFile)
                        .map(path -> out.relativize(path).toString().replace('\\', '/')).toList();
                assertTrue(keys.contains("xsmb/2026/11/09/index.html"));
                assertTrue(keys.contains("ngay/2026/11/09/index.html"));
                assertTrue(keys.stream().allMatch(key -> key.endsWith("/2026/11/09/index.html")));
                return new SiteS3Publisher.UploadResult(keys, keys, keys);
            }
        });
        var service = new PublishService(config, objects, store, () -> remote, sitemap, cf);
        assertTrue(service.runBackfill(PublishTask.NORTH, date).startsWith("PUBLISHED:"));
        verify(store).save(any(), eq("old"));
        verify(objects, never()).ensureRootFiles();
        verifyNoInteractions(sitemap, cf);
    }

    @Test
    void rejectsCurrentOrFutureDayBeforeAnyRead() {
        var config = PublishConfig.from(Map.of("SITE_BUCKET", "test")::get);
        var service = new PublishService(config, null, null, () -> fail("unexpected API call"));
        var today = PublishService.todayInVietnam();
        assertEquals("REJECTED_NOT_PAST", service.runBackfill(PublishTask.SOUTH, today));
        assertEquals("REJECTED_NOT_PAST", service.runBackfill(PublishTask.NORTH, today.plusDays(1)));
    }
}
