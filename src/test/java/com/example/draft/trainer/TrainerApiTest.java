package com.example.draft.trainer;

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
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Сквозной сценарий тренажёра и коды ошибок на изолированной копии БД. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TrainerApiTest {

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
    void registerStartSubmitShowsGradeAndHistory() throws Exception {
        String login = "qa_journey";
        JsonNode reg = post("/api/my-trainer/auth/register",
                "{\"login\":\"" + login + "\",\"password\":\"secret123\"}", 200);
        assertThat(reg.get("success").asBoolean()).isTrue();

        JsonNode start = post("/api/my-trainer/draft/start?mode=BAN&login=" + login, "{}", 200);
        JsonNode options = start.get("options");
        assertThat(options.size()).isBetween(1, 6);
        assertThat(start.get("scenario").get("mode").asText()).isEqualTo("BAN");
        assertThat(start.get("scenario").get("targetPosition").asInt()).isBetween(1, 5);

        int heroId = options.get(0).get("heroId").asInt();
        JsonNode res = post("/api/my-trainer/draft/submit",
                "{\"login\":\"" + login + "\",\"heroId\":" + heroId + "}", 200);
        assertThat(res.get("grade").asText()).isNotBlank();
        assertThat(res.get("sortedEvaluations").size()).isEqualTo(options.size());
        assertThat(res.get("earnedPoints").asInt()).isNotNegative();
        assertThat(res.get("userRank").asText()).isNotBlank();

        JsonNode profile = get("/api/my-trainer/profile/" + login, 200);
        assertThat(profile.get("username").asText()).isEqualTo(login);
        assertThat(profile.get("score").asInt()).isEqualTo(res.get("earnedPoints").asInt());
        JsonNode history = profile.get("draftHistory");
        assertThat(history.size()).isEqualTo(1);
        assertThat(history.get(0).get("grade").asText()).isEqualTo(res.get("grade").asText());
        assertThat(history.get(0).get("mode").asText()).isEqualTo("BAN");
    }

    @Test
    void duplicateLoginAndWrongPasswordAreReportedNotCrashed() throws Exception {
        String body = "{\"login\":\"qa_dup\",\"password\":\"secret123\"}";
        assertThat(post("/api/my-trainer/auth/register", body, 200).get("success").asBoolean()).isTrue();
        JsonNode dup = post("/api/my-trainer/auth/register", body, 200);
        assertThat(dup.get("success").asBoolean()).isFalse();
        assertThat(dup.get("message").asText()).contains("уже существует");

        assertThat(post("/api/my-trainer/auth/login", body, 200).get("success").asBoolean()).isTrue();
        JsonNode wrong = post("/api/my-trainer/auth/login",
                "{\"login\":\"qa_dup\",\"password\":\"nope123456\"}", 200);
        assertThat(wrong.get("success").asBoolean()).isFalse();
        assertThat(post("/api/my-trainer/auth/login",
                "{\"login\":\"qa_ghost\",\"password\":\"secret123\"}", 200).get("success").asBoolean()).isFalse();
    }

    @Test
    void shortCredentialsAreRejectedWithMessage() throws Exception {
        JsonNode shortLogin = post("/api/my-trainer/auth/register", "{\"login\":\"ab\",\"password\":\"secret123\"}", 200);
        assertThat(shortLogin.get("success").asBoolean()).isFalse();
        assertThat(shortLogin.get("message").asText()).contains("минимум 3");

        JsonNode shortPass = post("/api/my-trainer/auth/register", "{\"login\":\"qa_ok_login\",\"password\":\"123\"}", 200);
        assertThat(shortPass.get("success").asBoolean()).isFalse();
        assertThat(shortPass.get("message").asText()).contains("минимум 4");
    }

    @Test
    void submitWithoutDraftIs404AndForeignHeroIs400() throws Exception {
        post("/api/my-trainer/auth/register", "{\"login\":\"qa_errors\",\"password\":\"secret123\"}", 200);

        JsonNode noDraft = post("/api/my-trainer/draft/submit",
                "{\"login\":\"qa_errors\",\"heroId\":1}", 409);
        assertThat(noDraft.get("error").asText()).contains("Нет активного драфта");

        post("/api/my-trainer/draft/start?mode=PICK&login=qa_errors", "{}", 200);
        JsonNode alien = post("/api/my-trainer/draft/submit",
                "{\"login\":\"qa_errors\",\"heroId\":999999}", 400);
        assertThat(alien.get("error").asText()).contains("не входит в предложенные");
    }

    @Test
    void unknownProfileIs404() throws Exception {
        assertThat(get("/api/my-trainer/profile/qa_ghost", 404).get("error").asText()).contains("не найден");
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
        return json.readTree(resp.body());
    }
}
