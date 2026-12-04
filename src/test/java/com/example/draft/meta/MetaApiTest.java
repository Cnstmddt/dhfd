package com.example.draft.meta;

import com.example.draft.counter.TestDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Контракт мета-API на изолированной копии БД: тир-лист, анализ пула, коды ошибок. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MetaApiTest {

    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper json = new ObjectMapper();
    private String base;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + TestDb.copyDatabase());
    }

    @BeforeEach
    void setUp() {
        base = "http://127.0.0.1:" + port;
    }

    @Test
    void tierListReturnsEveryHeroSortedByScore() throws Exception {
        JsonNode r = get("/api/meta/tierlist", 200);
        JsonNode heroes = r.get("heroes");
        assertThat(heroes.size()).isEqualTo(127);
        assertThat(r.get("totalGames").asInt()).isEqualTo(games(heroes));

        double prev = Double.MAX_VALUE;
        for (JsonNode h : heroes) {
            assertThat(h.get("tier").asText()).isIn("S", "A", "B", "C", "D");
            assertThat(h.get("winrate").asDouble()).isBetween(0.0, 100.0);
            assertThat(h.get("pickrate").asDouble()).isBetween(0.0, 100.0);
            assertThat(h.get("score").asDouble()).isLessThanOrEqualTo(prev);
            prev = h.get("score").asDouble();
        }
    }

    @Test
    void positionFilterNarrowsHeroesAndTotalGames() throws Exception {
        int all = get("/api/meta/tierlist", 200).get("totalGames").asInt();
        JsonNode r = get("/api/meta/tierlist?position=2", 200);
        JsonNode heroes = r.get("heroes");
        assertThat(heroes.size()).isBetween(1, 126);
        assertThat(r.get("totalGames").asInt()).isEqualTo(games(heroes));
        assertThat(r.get("totalGames").asInt()).isLessThan(all);
        heroes.forEach(h -> assertThat(h.get("heroId").asInt()).isPositive());
    }

    @Test
    void patchesExposeSupportedRanks() throws Exception {
        JsonNode r = get("/api/meta/patches", 200);
        assertThat(r.get("ranks").size()).isEqualTo(3);
        assertThat(r.get("ranks").toString()).contains("ARCHON_LEGEND");
    }

    @Test
    void poolReportRanksHolesAndRecommendations() throws Exception {
        JsonNode r = post("/api/meta/pool", "{\"heroIds\":[1,2],\"rankTier\":\"ARCHON_LEGEND\"}", 200);
        assertThat(r.get("coverage").asDouble()).isBetween(0.0, 100.0);
        assertThat(r.has("holes")).isTrue();
        assertThat(r.has("recommendations")).isTrue();
    }

    @Test
    void poolRejectsMoreThanFiveHeroes() throws Exception {
        String six = "{\"heroIds\":[1,2,3,4,5,6],\"rankTier\":\"ARCHON_LEGEND\"}";
        assertError(post("/api/meta/pool", six, 400), "не может быть больше 5 героев");
        post("/api/meta/pool", "{\"heroIds\":[1,2,3,4,5],\"rankTier\":\"ARCHON_LEGEND\"}", 200);
    }

    @Test
    void invalidRankAndPositionAre400() throws Exception {
        assertError(get("/api/meta/tierlist?rank=NOPE", 400), "Неизвестный ранг");
        assertError(get("/api/meta/tierlist?position=9", 400), "Позиция должна быть от 1 до 5");
        assertError(get("/api/meta/tierlist?position=0", 400), "Позиция должна быть от 1 до 5");
        assertError(post("/api/meta/pool", "{\"heroIds\":[1],\"rankTier\":\"NOPE\"}", 400), "Неизвестный ранг");
        assertError(post("/api/meta/pool", "{\"heroIds\":[1],\"position\":6}", 400), "Позиция должна быть от 1 до 5");
        assertError(post("/api/meta/pool", "{}", 400), "Пул не должен быть пустым");
    }

    private static int games(JsonNode heroes) {
        int sum = 0;
        for (JsonNode h : heroes) sum += h.get("games").asInt();
        return sum;
    }

    private JsonNode get(String path, int expected) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(), expected, path);
    }

    private JsonNode post(String path, String body, int expected) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return send(req, expected, body);
    }

    private JsonNode send(HttpRequest req, int expected, String what) throws Exception {
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(resp.statusCode()).as("status for " + what).isEqualTo(expected);
        assertThat(resp.headers().firstValue("Content-Type").orElse("")).contains("application/json");
        return json.readTree(resp.body());
    }

    private static void assertError(JsonNode body, String fragment) {
        assertThat(body.get("error").asText()).contains(fragment);
    }
}
