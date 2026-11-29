package com.xoso.chinduc.xosochinduc.api.cache;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Lưu JSON thô của API xuống đĩa: {@code <cacheDir>/raw/<năm>/<feed>/page-0001.json}.
 *
 * <p>Có hai lợi ích: (1) chạy lại không tốn request vì trang đã có sẽ được bỏ qua; (2) generator và mapper đọc từ
 * file nên có thể dựng/sửa mapper bằng JSON thật mà không phải gọi lại API.
 */
public final class RawResponseStore {

    private final Path root;

    public RawResponseStore(Path cacheDir) {
        this.root = cacheDir.resolve("raw");
    }

    public Path fileFor(int year, String feedKey, int page) {
        return root.resolve(Integer.toString(year)).resolve(feedKey).resolve(String.format("page-%04d.json", page));
    }

    public boolean exists(int year, String feedKey, int page) {
        return Files.isRegularFile(fileFor(year, feedKey, page));
    }

    public String read(int year, String feedKey, int page) {
        try {
            return Files.readString(fileFor(year, feedKey, page), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được cache: " + fileFor(year, feedKey, page), e);
        }
    }

    public Path write(int year, String feedKey, int page, String json) {
        Path target = fileFor(year, feedKey, page);
        try {
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (IOException e) {
            throw new UncheckedIOException("Không ghi được cache: " + target, e);
        }
    }
}
