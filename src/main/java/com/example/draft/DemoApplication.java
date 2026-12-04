package com.example.draft;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootApplication
public class DemoApplication {
    public static void main(String[] args) {
        // Папка нужна до подключения: SQLite создаёт файл базы только в существующем каталоге.
        try {
            Files.createDirectories(Path.of("data"));
        } catch (IOException e) {
            System.err.println("Не удалось создать каталог data: " + e.getMessage());
        }
        SpringApplication.run(DemoApplication.class, args);
    }
}
