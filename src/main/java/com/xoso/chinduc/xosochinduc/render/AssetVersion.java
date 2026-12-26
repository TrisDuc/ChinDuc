package com.xoso.chinduc.xosochinduc.render;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

/**
 * Computes a deterministic content fingerprint for internal CSS/JS assets so every release
 * produces a new {@code ?v=<hash>} URL automatically without manual version bumping.
 *
 * <p>Resolution order:
 * <ol>
 *   <li>{@code ASSET_VERSION} environment variable (if set and non-blank).</li>
 *   <li>SHA-256 prefix (10 hex chars) of all {@code .css} and {@code .js} files under {@code staticDir}
 *       when running from source/local filesystem.</li>
 *   <li>SHA-256 prefix of the known CSS/JS resources on the classpath (used inside AWS Lambda).</li>
 *   <li>Fallback {@code "1"} only if no assets can be read.</li>
 * </ol>
 */
public final class AssetVersion {

    private static final List<String> CLASSPATH_ASSETS = List.of(
            "static/css/live.css",
            "static/css/styles.css",
            "static/js/app.js",
            "static/js/calendar.js",
            "static/js/live.js",
            "static/js/news.js",
            "static/js/print-core.js",
            "static/js/print.js",
            "static/js/print-settings.js",
            "static/js/news.js"
    );

    private AssetVersion() {
    }

    public static String resolve(Path staticDir) {
        String fromEnv = System.getenv("ASSET_VERSION");
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv.trim();
        }
        String fromDir = hashDirectory(staticDir);
        if (fromDir != null) {
            return fromDir;
        }
        String fromClasspath = hashClasspath();
        return fromClasspath != null ? fromClasspath : "1";
    }

    private static String hashDirectory(Path staticDir) {
        if (staticDir == null || !Files.isDirectory(staticDir)) {
            return null;
        }
        List<Path> files;
        try (Stream<Path> walk = Files.walk(staticDir)) {
            files = walk.filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return name.endsWith(".css") || name.endsWith(".js");
                    })
                    .sorted(Comparator.comparing(p -> staticDir.relativize(p).toString().replace('\\', '/')))
                    .toList();
        } catch (IOException e) {
            return null;
        }
        if (files.isEmpty()) {
            return null;
        }
        MessageDigest md = sha256();
        for (Path file : files) {
            String rel = staticDir.relativize(file).toString().replace('\\', '/');
            md.update(rel.getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0);
            try {
                md.update(Files.readAllBytes(file));
            } catch (IOException e) {
                return null;
            }
            md.update((byte) 0);
        }
        return shortHex(md.digest());
    }

    private static String hashClasspath() {
        ClassLoader cl = AssetVersion.class.getClassLoader();
        MessageDigest md = sha256();
        int count = 0;
        // Cùng thứ tự (sắp theo đường dẫn tương đối) với hashDirectory => cùng nội dung cho cùng một ?v=, dù sinh ở máy local hay trong Lambda.
        List<String> ordered = CLASSPATH_ASSETS.stream()
                .sorted(Comparator.comparing((String r) -> r.substring("static/".length())))
                .toList();
        for (String resource : ordered) {
            try (InputStream in = cl.getResourceAsStream(resource)) {
                if (in == null) {
                    continue;
                }
                String rel = resource.substring("static/".length());
                md.update(rel.getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0);
                md.update(in.readAllBytes());
                md.update((byte) 0);
                count++;
            } catch (IOException e) {
                return null;
            }
        }
        return count > 0 ? shortHex(md.digest()) : null;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static String shortHex(byte[] digest) {
        return HexFormat.of().formatHex(digest, 0, 5);
    }
}
