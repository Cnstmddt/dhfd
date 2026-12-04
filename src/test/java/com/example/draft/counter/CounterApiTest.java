package com.example.draft.counter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Сквозные проверки реального HTTP API на изолированной копии БД. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CounterApiTest {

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
    void referenceListAndFiltersWorkOverHttp() throws Exception {
        JsonNode heroes = get("/api/heroes", 200);
        assertThat(heroes.isArray()).isTrue();
        assertThat(heroes.size()).isEqualTo(127);
        JsonNode first = heroes.get(0);
        assertThat(first.has("id") && first.has("name") && first.has("key") && first.has("attr")
                && first.has("roles") && first.has("positions")).isTrue();

        JsonNode anti = get("/api/heroes?q=anti", 200);
        assertThat(anti.size()).isGreaterThan(0);
        anti.forEach(h -> assertThat(h.get("name").asText().toLowerCase()).contains("anti"));

        JsonNode supports = get("/api/heroes?role=" + enc("Саппорт"), 200);
        assertThat(supports.size()).isGreaterThan(0);
        supports.forEach(h -> assertThat(texts(h.get("roles"))).contains("Саппорт"));
    }

    @Test
    void analyzeJourneyRanksCountersWithPerEnemyContributions() throws Exception {
        JsonNode r = postAnalyze("{\"enemyIds\":[1,2],\"position\":null}", 200);
        JsonNode candidates = r.get("candidates");
        assertThat(candidates.size()).isBetween(1, 10);

        double prev = Double.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            JsonNode c = candidates.get(i);
            assertThat(c.get("heroId").asInt()).isNotIn(1, 2);
            assertThat(c.get("name").asText()).isNotBlank();
            assertThat(c.get("contributions").size()).isEqualTo(2);
            assertThat(c.get("total").asDouble()).isLessThanOrEqualTo(prev);
            prev = c.get("total").asDouble();

            boolean risky = c.get("risky").asBoolean();
            boolean stable = c.get("stable").asBoolean();
            double max = c.get("max").asDouble();
            double min = c.get("min").asDouble();
            assertThat(risky).isEqualTo(max >= 2.0 && min <= -1.5);
            assertThat(stable).isEqualTo(min >= 0);
            if (i < 3) {
                assertThat(c.get("explanation").size()).isEqualTo(2);
            } else {
                assertThat(c.get("explanation").size()).isZero();
            }
        }
    }

    @Test
    void fiveEnemiesWithPositionOnlyOfferThatPosition() throws Exception {
        JsonNode heroes = get("/api/heroes", 200);
        List<Integer> ids = new ArrayList<>();
        for (JsonNode h : heroes) if (ids.size() < 5) ids.add(h.get("id").asInt());
        String body = json.writeValueAsString(java.util.Map.of("enemyIds", ids, "position", 4, "limit", 30));

        JsonNode candidates = postAnalyze(body, 200).get("candidates");
        assertThat(candidates.size()).isGreaterThan(0);
        for (JsonNode c : candidates) {
            JsonNode hero = findHero(heroes, c.get("heroId").asInt());
            assertThat(texts(hero.get("positions"))).contains("4");
            assertThat(c.get("contributions").size()).isEqualTo(5);
        }
    }

    @Test
    void sameRequestReturnsSameRanking() throws Exception {
        String body = "{\"enemyIds\":[1,2,3],\"position\":null}";
        assertThat(postAnalyze(body, 200).toString()).isEqualTo(postAnalyze(body, 200).toString());
    }

    @Test
    void validationErrorsAre400WithReadableMessages() throws Exception {
        assertError(postAnalyze("{\"enemyIds\":[]}", 400), "Нужно от 1 до 5 вражеских героев");
        assertError(postAnalyze("{\"enemyIds\":null}", 400), "Нужно от 1 до 5 вражеских героев");
        assertError(postAnalyze("{\"enemyIds\":[1,2,3,4,5,6]}", 400), "Нужно от 1 до 5 вражеских героев");
        assertError(postAnalyze("{\"enemyIds\":[1],\"position\":0}", 400),
                "Позиция: число от 1 до 5 или пусто (любая)");
        assertError(postAnalyze("{\"enemyIds\":[1],\"position\":6}", 400),
                "Позиция: число от 1 до 5 или пусто (любая)");
    }

    @Test
    void heroCardReturnsOrderedCountersAnd404ForUnknownHero() throws Exception {
        JsonNode card = get("/api/heroes/1/card", 200);
        assertThat(card.get("hero").get("name").asText()).isEqualTo("Anti-Mage");
        JsonNode best = card.get("bestCounters");
        JsonNode weak = card.get("weakMatchups");
        assertThat(best.size()).isBetween(1, 5);
        assertThat(weak.size()).isBetween(1, 5);
        for (int i = 1; i < best.size(); i++)
            assertThat(best.get(i).get("value").asDouble())
                    .isLessThanOrEqualTo(best.get(i - 1).get("value").asDouble());
        for (int i = 1; i < weak.size(); i++)
            assertThat(weak.get(i).get("value").asDouble())
                    .isGreaterThanOrEqualTo(weak.get(i - 1).get("value").asDouble());

        JsonNode notFound = get("/api/heroes/99999/card", 404);
        assertThat(notFound.get("error").asText()).isEqualTo("Герой не найден: 99999");
    }

    private JsonNode get(String path, int expected) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(), expected, path);
    }

    private JsonNode postAnalyze(String body, int expected) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/api/counters/analyze"))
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

    private static void assertError(JsonNode body, String message) {
        assertThat(body.get("error").asText()).isEqualTo(message);
    }

    private static JsonNode findHero(JsonNode heroes, int id) {
        for (JsonNode h : heroes) if (h.get("id").asInt() == id) return h;
        throw new AssertionError("hero " + id);
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
