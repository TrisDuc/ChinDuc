package com.xoso.chinduc.xosochinduc.render;

import com.xoso.chinduc.xosochinduc.data.SampleResultProvider;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssetVersionTest {

    @Test
    void fingerprintChangesWhenCssOrJsChanges() throws IOException {
        Path dir = Files.createTempDirectory("xoso-static");
        Files.createDirectories(dir.resolve("css"));
        Files.createDirectories(dir.resolve("js"));
        Files.writeString(dir.resolve("css/styles.css"), "body{color:#000}");
        Files.writeString(dir.resolve("js/app.js"), "console.log(1);");

        String v1 = AssetVersion.resolve(dir);
        assertEquals(10, v1.length());
        assertEquals(v1, AssetVersion.resolve(dir));

        Files.writeString(dir.resolve("js/app.js"), "console.log(2);");
        String v2 = AssetVersion.resolve(dir);
        assertNotEquals(v1, v2);
    }

    @Test
    void allRenderedHtmlPagesShareSameVersionAndHaveNoUnversionedInternalAssets() throws IOException {
        Path staticDir = Path.of("src/main/resources/static");
        String expectedVersion = AssetVersion.resolve(staticDir);
        Path out = Files.createTempDirectory("xoso-site");

        new StaticSiteMinhNgocGenerator(new SampleResultProvider(), out, staticDir)
                .generate(LocalDate.of(2026, 11, 9));

        String[] pages = {
                "index.html",
                "xsmb/index.html",
                "cai-dat-in.html",
                "404.html"
        };
        for (String page : pages) {
            String html = Files.readString(out.resolve(page));
            assertTrue(html.contains("css/styles.css?v=" + expectedVersion), page + " missing versioned styles.css");
            assertTrue(html.contains("js/app.js?v=" + expectedVersion), page + " missing versioned app.js");
            assertTrue(html.contains("js/calendar.js?v=" + expectedVersion), page + " missing versioned calendar.js");
            assertTrue(html.contains("js/print-core.js?v=" + expectedVersion), page + " missing versioned print-core.js");
            assertTrue(html.contains("js/print.js?v=" + expectedVersion), page + " missing versioned print.js");
        }
        String settingsHtml = Files.readString(out.resolve("cai-dat-in.html"));
        assertTrue(settingsHtml.contains("js/print-settings.js?v=" + expectedVersion),
                "cai-dat-in.html missing versioned print-settings.js");
    }
}
