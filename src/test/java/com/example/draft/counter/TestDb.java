package com.example.draft.counter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;

/** Изолированная копия основной БД: тесты не пишут в data/dota.db. */
public final class TestDb {
    private TestDb() {}

    public static Path copyDatabase() {
        try {
            Path src = Path.of("data", "dota.db").toAbsolutePath();
            if (!Files.isRegularFile(src)) throw new IllegalStateException("Нет файла БД: " + src);
            Path dir = Files.createTempDirectory("dota-qa-");
            Path dst = dir.resolve("dota.db");
            Files.copy(src, dst);
            dst.toFile().deleteOnExit();
            dir.toFile().deleteOnExit();
            return dst;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
