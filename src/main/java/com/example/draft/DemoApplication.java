package com.example.draft;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

@SpringBootApplication
public class DemoApplication {
    private static final Path DB = Path.of("data", "dota.db");
    private static final byte[] SQLITE_HEADER = "SQLite format 3".getBytes(StandardCharsets.US_ASCII);

    public static void main(String[] args) {
        prepareDatabaseFile();
        SpringApplication.run(DemoApplication.class, args);
    }

    /**
     * Папка нужна до подключения: SQLite создаёт файл базы только в существующем каталоге.
     * Битый или чужой файл откладываем в сторону — приложение поднимет базу заново,
     * вместо того чтобы падать на «file is not a database».
     */
    static void prepareDatabaseFile() {
        try {
            Files.createDirectories(DB.getParent());
            if (Files.exists(DB) && !looksLikeSqlite(DB)) {
                Path broken = DB.resolveSibling("dota.db.broken");
                Files.move(DB, broken, StandardCopyOption.REPLACE_EXISTING);
                System.err.println("Файл базы повреждён, отложен в " + broken + " — создаю новую базу");
            }
        } catch (IOException e) {
            System.err.println("Не удалось подготовить каталог data: " + e.getMessage());
        }
    }

    private static boolean looksLikeSqlite(Path file) throws IOException {
        if (Files.size(file) == 0) return true; // пустой файл SQLite инициализирует сам
        byte[] head = new byte[SQLITE_HEADER.length];
        try (var in = Files.newInputStream(file)) {
            int read = in.read(head);
            if (read != head.length) return false;
        }
        for (int i = 0; i < head.length; i++) {
            if (head[i] != SQLITE_HEADER[i]) return false;
        }
        return true;
    }
}
