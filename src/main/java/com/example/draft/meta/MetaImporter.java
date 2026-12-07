package com.example.draft.meta;

import com.example.draft.HttpSupport;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Заполняет Meta_Stats реальной статистикой OpenDota /heroStats по ранговым брекетам.
 * Винрейт и пикрейт — из числа пиков и побед в брекете; банрейт в пабах OpenDota не отдаёт.
 */
@Component
public class MetaImporter implements ApplicationRunner {

    private static final String HERO_STATS = "https://api.opendota.com/api/heroStats";

    private static final Map<String, int[]> RANK_BRACKETS = new LinkedHashMap<>();
    static {
        RANK_BRACKETS.put("HERALD_CRUSADER", new int[]{1, 2, 3});
        RANK_BRACKETS.put("ARCHON_LEGEND", new int[]{4, 5});
        RANK_BRACKETS.put("ANCIENT_DIVINE", new int[]{6, 7});
        // Брекет 8 (Immortal) OpenDota в /heroStats не отдаёт — статистики по нему нет.
    }

    private final JdbcClient jdbc;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpSupport.client(Duration.ofSeconds(15));

    public MetaImporter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        prepareSchema();
        Integer rows = jdbc.sql("SELECT COUNT(*) FROM Meta_Stats").query(Integer.class).single();
        if (rows != null && rows > 0) return;
        try {
            syncMeta();
        } catch (Exception e) {
            System.err.println("OpenDota meta sync failed: " + e.getMessage());
        }
    }

    void prepareSchema() {
        try {
            jdbc.sql("ALTER TABLE Meta_Stats ADD COLUMN sample_games INTEGER NOT NULL DEFAULT 0").update();
        } catch (Exception ignored) {
            // колонка уже есть
        }
    }

    public synchronized Map<String, Object> syncMeta() {
        JsonNode stats = fetch();
        if (!stats.isArray() || stats.isEmpty()) {
            return Map.of("heroes", 0, "error", "OpenDota вернула пустой ответ");
        }

        Integer patchId = jdbc.sql("SELECT id FROM Patches ORDER BY release_date DESC LIMIT 1")
                .param("", "")
                .query(Integer.class).optional().orElseGet(this::createPatch);

        jdbc.sql("DELETE FROM Meta_Stats WHERE patch_id = :pid").param("pid", patchId).update();

        int written = 0;
        for (var entry : RANK_BRACKETS.entrySet()) {
            String rank = entry.getKey();
            int[] brackets = entry.getValue();

            long totalPicks = 0;
            for (JsonNode hero : stats) totalPicks += sumBrackets(hero, brackets, "_pick");
            if (totalPicks == 0) continue;

            for (JsonNode hero : stats) {
                long picks = sumBrackets(hero, brackets, "_pick");
                long wins = sumBrackets(hero, brackets, "_win");
                if (picks == 0) continue;

                double winrate = (double) wins / picks;
                // Доля пиков, пересчитанная в вероятность увидеть героя в матче (10 слотов).
                double pickrate = (double) picks / totalPicks * 10;

                jdbc.sql("""
                         INSERT INTO Meta_Stats
                           (patch_id, hero_id, rank_tier, winrate, pickrate, banrate, sample_games)
                         VALUES (:pid, :hid, :rank, :wr, :pr, 0, :games)
                         """)
                        .param("pid", patchId)
                        .param("hid", hero.path("id").asInt())
                        .param("rank", rank)
                        .param("wr", winrate)
                        .param("pr", pickrate)
                        .param("games", (int) picks)
                        .update();
                written++;
            }
        }

        return Map.of("heroes", written, "patchId", patchId, "ranks", RANK_BRACKETS.size());
    }

    /** Пустая база без патча: заводим текущий, чтобы мета заполнилась без ручных правок. */
    private Integer createPatch() {
        Integer existing = jdbc.sql("SELECT id FROM Patches ORDER BY id LIMIT 1")
                .query(Integer.class).optional().orElse(null);
        if (existing != null) return existing;
        // OpenDota не отдаёт имя патча, поэтому свежие данные помечаем как live.
        jdbc.sql("INSERT INTO Patches (patch_name, release_date) VALUES ('live', date('now'))").update();
        return jdbc.sql("SELECT id FROM Patches WHERE patch_name = 'live'")
                .query(Integer.class).single();
    }

    private JsonNode fetch() {
        HttpRequest request = HttpRequest.newBuilder(java.net.URI.create(HERO_STATS))
                .timeout(Duration.ofSeconds(45))
                .header("User-Agent", "DraftTrainer/1.0")
                .GET().build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200)
                throw new IllegalStateException("OpenDota HTTP " + response.statusCode());
            return json.readTree(response.body());
        } catch (Exception e) {
            throw new IllegalStateException("OpenDota недоступна: " + e.getMessage(), e);
        }
    }

    private static long sumBrackets(JsonNode hero, int[] brackets, String suffix) {
        long total = 0;
        for (int b : brackets) total += hero.path(b + suffix).asLong(0);
        return total;
    }
}
