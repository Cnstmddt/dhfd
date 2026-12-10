package com.example.draft.counter;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/**
 * Загружает справочник и статистику матчапов из публичного OpenDota API.
 * Первый запуск может занять несколько минут: endpoint матчапов вызывается для каждого героя.
 */
@Component
public class OpenDotaDataImporter implements ApplicationRunner {
    private static final String API = "https://api.opendota.com/api";
    private final JdbcClient jdbc;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    public OpenDotaDataImporter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override public void run(ApplicationArguments args) {
        try {
            prepareSchema();
            Integer count = jdbc.sql("SELECT COUNT(*) FROM Heroes").query(Integer.class).single();
            Integer matchupCount = jdbc.sql("SELECT COUNT(*) FROM Hero_Matchups").query(Integer.class).single();
            if (count == 0 || matchupCount == 0) {
                sync();
            }
        } catch (Exception e) {
            // Приложение должно запускаться и при временной недоступности OpenDota.
            System.err.println("OpenDota sync failed: " + e.getMessage());
        }
    }

    public synchronized Map<String, Object> sync() throws Exception {
        prepareSchema();
        JsonNode stats = get("/heroStats");
        if (!stats.isArray() || stats.isEmpty()) throw new IllegalStateException("OpenDota вернул пустой список героев");

        Map<Integer, JsonNode> heroes = new TreeMap<>();
        for (JsonNode h : stats) heroes.put(h.path("id").asInt(), h);

        jdbc.sql("DELETE FROM Hero_Matchups").update();
        jdbc.sql("DELETE FROM Hero_Roles").update();
        jdbc.sql("DELETE FROM Hero_Positions").update();
        jdbc.sql("DELETE FROM Heroes").update();

        for (JsonNode h : heroes.values()) {
            int id = h.path("id").asInt();
            String name = h.path("localized_name").asText("Hero " + id);
            String attr = switch (h.path("primary_attr").asText("all")) {
                case "str" -> "STRENGTH"; case "agi" -> "AGILITY";
                case "int" -> "INTELLIGENCE"; default -> "UNIVERSAL";
            };
            String img = h.path("img").asText("");
            String key = h.path("name").asText("").replaceFirst("^npc_dota_hero_", "");
            String icon = img.isBlank() ? key + ".png" : img;
            jdbc.sql("""
                    INSERT INTO Heroes(id,name,primary_attribute,icon_path,roles_mask,has_control,has_save)
                    VALUES(:id,:name,:attr,:icon,0,0,0)
                    """).param("id",id).param("name",name).param("attr",attr).param("icon",icon).update();

            List<Integer> positions = positions(h);
            for (int p : positions) {
                jdbc.sql("INSERT INTO Hero_Positions(hero_id,position) VALUES(:h,:p)")
                        .param("h",id).param("p",p).update();
                String role = switch (p) { case 1 -> "Керри"; case 2 -> "Мид"; case 3 -> "Оффлейн"; default -> "Саппорт"; };
                jdbc.sql("INSERT OR IGNORE INTO Hero_Roles(hero_id,role) VALUES(:h,:r)")
                        .param("h",id).param("r",role).update();
            }
            // Дополнительные роли OpenDota, чтобы справочник был удобнее для поиска.
            for (JsonNode r : h.path("roles")) {
                String role = switch (r.asText()) {
                    case "Carry" -> "Керри"; case "Nuker" -> "Мид";
                    case "Durable", "Initiator", "Pusher" -> "Оффлейн";
                    case "Support", "Disabler", "Escape" -> "Саппорт";
                    default -> null;
                };
                if (role != null) jdbc.sql("INSERT OR IGNORE INTO Hero_Roles(hero_id,role) VALUES(:h,:r)")
                        .param("h",id).param("r",role).update();
            }
        }

        // Для каждой пары храним одно значение. Если доступны оба направления,
        // усредняем их с весом по числу игр.
        Map<Long, double[]> pairs = new HashMap<>();
        int loaded = 0, failed = 0;
        for (int id : heroes.keySet()) {
            JsonNode matchups;
            try {
                // Бесплатный OpenDota API ограничен ~60 запросами в минуту.
                Thread.sleep(1100);
                matchups = get("/heroes/" + id + "/matchups");
            } catch (Exception e) {
                failed++;
                System.err.println("OpenDota matchups skip " + id + ": " + e.getMessage());
                continue;
            }
            for (JsonNode m : matchups) {
                int enemy = m.path("hero_id").asInt();
                int games = m.path("games_played").asInt();
                int wins = m.path("wins").asInt();
                if (enemy == id || !heroes.containsKey(enemy) || games <= 0) continue;
                double advantage = (wins * 100.0 / games) - 50.0;
                int a = Math.min(id, enemy), b = Math.max(id, enemy);
                // OpenDota присылает результат для id против enemy.
                if (id > enemy) advantage = -advantage;
                long key = (((long)a) << 32) | (b & 0xffffffffL);
                double[] agg = pairs.computeIfAbsent(key, k -> new double[2]);
                agg[0] += advantage * games;
                agg[1] += games;
            }
            loaded++;
            if (loaded % 20 == 0) System.out.println("OpenDota matchups: " + loaded + "/" + heroes.size());
        }
        if (pairs.isEmpty()) throw new IllegalStateException("OpenDota не отдал ни одного матчапа");
        for (Map.Entry<Long,double[]> entry : pairs.entrySet()) {
            int a = (int)(entry.getKey() >>> 32), b = (int)(long)entry.getKey();
            double[] v = entry.getValue();
            double coefficient = v[1] == 0 ? 0 : v[0] / v[1];
            jdbc.sql("""
                    INSERT INTO Hero_Matchups(hero_a_id,hero_b_id,counter_coefficient,synergy_coefficient,description,sample_games)
                    VALUES(:a,:b,:c,0,NULL,:g)
                    """).param("a",a).param("b",b).param("c",coefficient).param("g",(int)v[1]).update();
        }
        return Map.of("heroes", heroes.size(), "matchups", pairs.size(), "failedHeroes", failed);
    }

    private void prepareSchema() {
        jdbc.sql("""
                CREATE TABLE IF NOT EXISTS Hero_Roles(
                    hero_id INTEGER NOT NULL, role TEXT NOT NULL,
                    PRIMARY KEY(hero_id,role),
                    FOREIGN KEY(hero_id) REFERENCES Heroes(id) ON DELETE CASCADE)
                """).update();
        jdbc.sql("""
                CREATE TABLE IF NOT EXISTS Hero_Positions(
                    hero_id INTEGER NOT NULL, position INTEGER NOT NULL CHECK(position BETWEEN 1 AND 5),
                    PRIMARY KEY(hero_id,position),
                    FOREIGN KEY(hero_id) REFERENCES Heroes(id) ON DELETE CASCADE)
                """).update();
        // Миграция старой схемы без потери данных.
        try { jdbc.sql("ALTER TABLE Hero_Matchups ADD COLUMN sample_games INTEGER NOT NULL DEFAULT 0").update(); }
        catch (Exception ignored) { /* колонка уже есть */ }
        // Битовая маска позиций (1<<0 … 1<<4) для карточки героя.
        jdbc.sql("""
                UPDATE Heroes SET roles_mask = COALESCE(
                    (SELECT SUM(1 << (hp.position - 1)) FROM Hero_Positions hp WHERE hp.hero_id = Heroes.id), 0)
                """).update();
    }

    private JsonNode get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(API + path))
                .timeout(Duration.ofSeconds(45)).header("User-Agent","DraftTrainer/1.0")
                .GET().build();
        for (int attempt = 0; attempt < 6; attempt++) {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) return json.readTree(response.body());
            if (response.statusCode() == 429 || response.statusCode() >= 500) {
                // Ограничение OpenDota — минутное окно, поэтому ждём заметно дольше одной секунды.
                long wait = response.headers().firstValue("Retry-After")
                        .map(v -> { try { return Long.parseLong(v.trim()) * 1000; } catch (NumberFormatException e) { return 0L; } })
                        .orElse(0L);
                Thread.sleep(Math.max(wait, 5000L + 5000L * attempt));
                continue;
            }
            throw new IllegalStateException("OpenDota HTTP " + response.statusCode() + " for " + path);
        }
        throw new IllegalStateException("OpenDota временно недоступен: " + path);
    }

    /*
     * OpenDota heroStats предоставляет общие роли, но не статистику по позициям.
     * Поэтому позиции ниже — эвристика по ролям героя, а не утверждение о точном
     * распределении матчей. При наличии собственной positional-статистики её можно заменить.
     */
    private static List<Integer> positions(JsonNode h) {
        Set<String> roles = new HashSet<>();
        h.path("roles").forEach(r -> roles.add(r.asText()));
        LinkedHashSet<Integer> result = new LinkedHashSet<>();
        if (roles.contains("Carry")) result.add(1);
        if (roles.contains("Nuker")) result.add(2);
        if (roles.contains("Durable") || roles.contains("Initiator")) result.add(3);
        if (roles.contains("Disabler") || roles.contains("Support")) result.add(4);
        if (roles.contains("Support")) result.add(5);
        return result.isEmpty() ? List.of(1,2,3,4,5) : List.copyOf(result);
    }
}
