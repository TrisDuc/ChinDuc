package com.xoso.chinduc.xosochinduc.publish;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LatestPageCacheTest {
    private final SiteS3Publisher publisher = new SiteS3Publisher(null, "test", "short", "long");

    @Test
    void homeWaitsForAllRegions() {
        for (PublishTask task : PublishTask.values()) {
            assertFalse(PublishService.pageComplete("index.html", task, true, false));
            assertTrue(PublishService.pageComplete("index.html", task, true, true));
            assertFalse(PublishService.pageComplete("ngay/2026/12/30/index.html", task, true, false));
        }
    }

    @Test
    void stationsFollowTheirOwnRegion() {
        for (String key : new String[]{"xsmn/index.html", "xsmn/ben-tre/index.html"}) {
            assertTrue(PublishService.pageComplete(key, PublishTask.SOUTH, true, false));
            assertFalse(PublishService.pageComplete(key, PublishTask.NORTH, true, true));
            assertFalse(PublishService.pageComplete(key, PublishTask.SOUTH, false, false));
            assertEquals("short", publisher.cacheFor(key, false));
        }
        assertEquals("public, max-age=0, s-maxage=86400, must-revalidate",
                publisher.cacheFor("xsmn/ben-tre/index.html", true));
    }

    @Test
    void onlyDatedPagesKeepAnHourOfBrowserCache() {
        String ttl = "public, max-age=3600, s-maxage=86400";
        var site = new SiteS3Publisher(null, "test", "short", ttl);
        for (String prefix : new String[]{"", "xsmb/", "xsmt/", "xsmn/"}) {
            String archive = (prefix.isEmpty() ? "ngay/" : prefix) + "2026/12/30/index.html";
            String latest = prefix + "index.html";
            assertEquals("public, max-age=0, s-maxage=86400, must-revalidate", site.cacheFor(latest, true), latest);
            assertEquals(ttl, site.cacheFor(archive, true), archive);
            assertEquals("short", site.cacheFor(latest, false), latest);
            assertEquals("short", site.cacheFor(archive, false), archive);
        }
    }

    @Test
    void invalidateCompletedPagesWhenNextDrawReplacesThem() {
        String latest = publisher.cacheFor("index.html", true);
        assertEquals("public, max-age=0, s-maxage=86400, must-revalidate", latest);
        assertTrue(publisher.needsInvalidation(latest));
        assertEquals(java.util.List.of("/index.html", "/"), CloudFrontInvalidator.pathsOf("index.html", true));
        for (PublishTask task : PublishTask.values()) {
            String prefix = task.pathPrefix() + "/";
            assertEquals(latest, publisher.cacheFor(prefix + "index.html", true));
            assertEquals(java.util.List.of("/" + prefix + "index.html", "/" + prefix),
                    CloudFrontInvalidator.pathsOf(prefix + "index.html", true));
        }
        assertFalse(publisher.needsInvalidation("short"));
        assertTrue(publisher.needsInvalidation("long"));
        assertEquals("short", publisher.cacheFor("index.html", false));
        assertEquals("long", publisher.cacheFor("xsmb/2026/12/30/index.html", true));
    }
}
