package com.example.draft.trainer;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.*;

/** Профиль игрока целиком в БД: Draft_Sessions + Draft_Picks + Users. */
@Service
public class ProfileService {

    public static final int CALIBRATION_MATCHES = 10;
    /** Очки на уровень: уровень = 1 + очки / 500. */
    public static final int XP_PER_LEVEL = 500;

    private static final Map<String, Integer> GRADE_WEIGHTS = Map.of("A", 4, "B", 3, "C", 2);
    private static final List<String> COLUMNS = List.of(
            "mode TEXT", "target_position INTEGER", "user_rank INTEGER", "grade TEXT",
            "earned_points REAL DEFAULT 0", "streak_after INTEGER DEFAULT 0",
            "chosen_hero TEXT", "calibration INTEGER DEFAULT 1");

    private final JdbcClient jdbc;

    public ProfileService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void prepareSchema() {
        for (String column : COLUMNS) {
            try {
                jdbc.sql("ALTER TABLE Draft_Sessions ADD COLUMN " + column).update();
            } catch (Exception ignored) {
                // колонка уже есть
            }
        }
    }

    public record RoundOutcome(int earnedPoints, String grade) {}

    public RoundOutcome recordDraftResult(int userId, int userRank, Map<String, Object> scenario, String pickedHero) {
        RoundOutcome outcome = outcome(userRank);

        String mode = (String) scenario.get("mode");
        int targetPosition = (Integer) scenario.get("targetPosition");

        int streak = currentStreak(userId) + ("A".equals(outcome.grade()) ? 1 : 0);

        jdbc.sql("""
                 INSERT INTO Draft_Sessions
                   (user_id, total_score, mode, target_position, user_rank, grade,
                    earned_points, streak_after, chosen_hero, calibration)
                 VALUES (:uid, :score, :mode, :pos, :rank, :grade, :points, :streak, :hero, 1)
                 """)
                .param("uid", userId)
                .param("score", outcome.earnedPoints())
                .param("mode", mode)
                .param("pos", targetPosition)
                .param("rank", userRank)
                .param("grade", outcome.grade())
                .param("points", outcome.earnedPoints())
                .param("streak", streak)
                .param("hero", pickedHero)
                .update();

        Integer sessionId = jdbc.sql("SELECT MAX(id) FROM Draft_Sessions WHERE user_id = :uid")
                .param("uid", userId).query(Integer.class).single();

        recordPicks(sessionId, "ENEMY", scenario.get("enemyTeam"));
        recordPicks(sessionId, "USER", scenario.get("allyTeam"));

        jdbc.sql("""
                 UPDATE Users SET current_xp = current_xp + :points,
                                  current_level = 1 + (current_xp + :points) / 500
                 WHERE id = :uid
                 """)
                .param("points", outcome.earnedPoints())
                .param("uid", userId)
                .update();

        return outcome;
    }

    private void recordPicks(int sessionId, String team, Object slots) {
        if (!(slots instanceof List<?> list)) return;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> slot)) continue;
            Object position = slot.get("position");
            Object hero = slot.get("hero");
            if (!(hero instanceof Map<?, ?> h)) continue;
            Object heroId = h.get("id");
            if (!(heroId instanceof Number id) || !(position instanceof Number pos)) continue;

            jdbc.sql("""
                     INSERT INTO Draft_Picks (session_id, hero_id, team, position)
                     VALUES (:sid, :hid, :team, :pos)
                     """)
                    .param("sid", sessionId)
                    .param("hid", id.intValue())
                    .param("team", team)
                    .param("pos", pos.intValue())
                    .update();
        }
    }

    public Map<String, Object> profile(String login) {
        int userId = jdbc.sql("SELECT id FROM Users WHERE login = :login")
                .param("login", login).query(Integer.class).optional()
                .orElseThrow(() -> new NotFoundException("Пользователь не найден: " + login));

        List<Map<String, Object>> sessions = jdbc.sql("""
                        SELECT id, played_at, mode, target_position, user_rank, grade,
                               earned_points, streak_after, chosen_hero, calibration
                        FROM Draft_Sessions WHERE user_id = :uid ORDER BY id
                        """)
                .param("uid", userId)
                .query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("sessionId", rs.getInt("id"));
                    m.put("playedAt", rs.getString("played_at"));
                    m.put("mode", rs.getString("mode"));
                    m.put("targetPosition", rs.getInt("target_position"));
                    m.put("userRank", rs.getInt("user_rank"));
                    m.put("grade", rs.getString("grade"));
                    m.put("earnedPoints", rs.getInt("earned_points"));
                    m.put("streakAfter", rs.getInt("streak_after"));
                    m.put("calibration", rs.getInt("calibration") == 1);
                    return m;
                })
                .list();

        int score = sessions.stream().mapToInt(s -> (Integer) s.get("earnedPoints")).sum();
        int correct = (int) sessions.stream().filter(s -> "A".equals(s.get("grade"))).count();
        int bestStreak = sessions.stream().mapToInt(s -> (Integer) s.get("streakAfter")).max().orElse(0);
        int streak = sessions.isEmpty() ? 0 : (Integer) sessions.get(sessions.size() - 1).get("streakAfter");

        List<String> calibrationGrades = sessions.stream()
                .filter(s -> Boolean.TRUE.equals(s.get("calibration")))
                .map(s -> (String) s.get("grade"))
                .toList();

        int level = 1 + score / XP_PER_LEVEL;
        int xpIntoLevel = Math.floorMod(score, XP_PER_LEVEL);
        int xpLeft = XP_PER_LEVEL - xpIntoLevel;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("username", login);
        out.put("score", score);
        out.put("level", level);
        out.put("xpIntoLevel", xpIntoLevel);
        out.put("xpForLevel", XP_PER_LEVEL);
        out.put("xpLeft", xpLeft);
        out.put("levelProgress", Math.round(xpIntoLevel * 1000.0 / XP_PER_LEVEL) / 10.0);
        out.put("streak", streak);
        out.put("bestStreak", bestStreak);
        out.put("accuracy", sessions.isEmpty() ? 0 : Math.round(correct * 1000.0 / sessions.size()) / 10.0);
        out.put("totalTasks", sessions.size());
        out.put("calibrationLeft", Math.max(0, CALIBRATION_MATCHES - calibrationGrades.size()));
        out.put("dotaRank", dotaRank(calibrationGrades));
        out.put("draftHistory", history(userId, sessions));
        return out;
    }

    private List<Map<String, Object>> history(int userId, List<Map<String, Object>> sessions) {
        List<Map<String, Object>> result = new ArrayList<>();
        int number = 0;
        for (Map<String, Object> s : sessions) {
            number++;
            if (number > Math.max(0, sessions.size() - 15)) {
                int sessionId = (Integer) s.get("sessionId");
                Map<String, Object> rec = new LinkedHashMap<>(s);
                rec.put("draftNumber", number);
                rec.put("pickedHeroName", pickedHero(userId, sessionId));
                rec.put("enemyTeam", team(sessionId, "ENEMY"));
                rec.put("allyTeam", team(sessionId, "USER"));
                result.add(rec);
            }
        }
        return result;
    }

    private String pickedHero(int userId, int sessionId) {
        return jdbc.sql("SELECT chosen_hero FROM Draft_Sessions WHERE id = :sid")
                .param("sid", sessionId).query(String.class).optional().orElse(null);
    }

    private List<Map<String, Object>> team(int sessionId, String team) {
        return jdbc.sql("""
                        SELECT dp.position, h.id, h.name, h.icon_path, h.primary_attribute
                        FROM Draft_Picks dp JOIN Heroes h ON h.id = dp.hero_id
                        WHERE dp.session_id = :sid AND dp.team = :team
                        ORDER BY dp.position
                        """)
                .param("sid", sessionId)
                .param("team", team)
                .query((rs, n) -> {
                    Map<String, Object> hero = new LinkedHashMap<>();
                    hero.put("id", rs.getInt("id"));
                    hero.put("name", rs.getString("name"));
                    hero.put("attribute", rs.getString("primary_attribute"));
                    Map<String, Object> slot = new LinkedHashMap<>();
                    slot.put("position", rs.getInt("position"));
                    slot.put("hero", hero);
                    return slot;
                })
                .list();
    }

    public void recalibrate(String login) {
        int userId = jdbc.sql("SELECT id FROM Users WHERE login = :login")
                .param("login", login).query(Integer.class).optional()
                .orElseThrow(() -> new NotFoundException("Пользователь не найден: " + login));
        jdbc.sql("UPDATE Draft_Sessions SET calibration = 0 WHERE user_id = :uid")
                .param("uid", userId).update();
    }

    public void reset(String login) {
        int userId = jdbc.sql("SELECT id FROM Users WHERE login = :login")
                .param("login", login).query(Integer.class).optional()
                .orElseThrow(() -> new NotFoundException("Пользователь не найден: " + login));
        jdbc.sql("DELETE FROM Draft_Picks WHERE session_id IN (SELECT id FROM Draft_Sessions WHERE user_id = :uid)")
                .param("uid", userId).update();
        jdbc.sql("DELETE FROM Draft_Sessions WHERE user_id = :uid").param("uid", userId).update();
        jdbc.sql("UPDATE Users SET current_xp = 0, current_level = 1 WHERE id = :uid")
                .param("uid", userId).update();
    }

    private int currentStreak(int userId) {
        Integer s = jdbc.sql("SELECT streak_after FROM Draft_Sessions WHERE user_id = :uid ORDER BY id DESC LIMIT 1")
                .param("uid", userId).query(Integer.class).optional().orElse(0);
        return s == null ? 0 : s;
    }

    /** Очки и оценка по месту выбранного героя в рейтинге: 1-е — 100/A, 2-е — 60/B, 3-е — 30/C, ниже — 10/D. */
    private static final List<RoundOutcome> OUTCOMES = List.of(
            new RoundOutcome(100, "A"),
            new RoundOutcome(60, "B"),
            new RoundOutcome(30, "C"),
            new RoundOutcome(10, "D"));

    private RoundOutcome outcome(int rank) {
        if (rank < 1) throw new IllegalArgumentException("Некорректный ранг ответа: " + rank);
        return OUTCOMES.get(Math.min(rank, OUTCOMES.size()) - 1);
    }

    private static String dotaRank(List<String> grades) {
        int left = CALIBRATION_MATCHES - grades.size();
        if (left > 0) return "Калибровка (" + grades.size() + "/" + CALIBRATION_MATCHES + ")";

        double avg = grades.stream()
                .mapToInt(g -> GRADE_WEIGHTS.getOrDefault(g, 0))
                .average().orElse(0);
        if (avg >= 3.5) return "Immortal";
        if (avg >= 3.0) return "Divine";
        if (avg >= 2.5) return "Ancient";
        if (avg >= 2.0) return "Legend";
        if (avg >= 1.5) return "Archon";
        if (avg >= 1.0) return "Crusader";
        return "Herald";
    }
}
