package com.example.draft.counter;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class SqliteCounterDataSource implements CounterDataSource {
    private final JdbcClient jdbc;

    public SqliteCounterDataSource(JdbcClient jdbc) { this.jdbc = jdbc; }

    @Override
    public List<HeroInfo> heroes(String query, String role) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return loadAll().stream()
                .filter(h -> h.name().toLowerCase(Locale.ROOT).contains(q))
                .filter(h -> role == null || role.isBlank() || h.roles().contains(role))
                .toList();
    }

    @Override
    public Optional<HeroInfo> hero(int id) {
        return loadAll().stream().filter(h -> h.id() == id).findFirst();
    }

    /*
     * В исходной БД матчапы хранятся одной строкой на неупорядоченную пару:
     * hero_a_id < hero_b_id, counter_coefficient положителен, когда сильнее A.
     * Для анализатора разворачиваем пару в оба направления.
     */
    @Override
    public List<Matchup> matchupsAgainst(Collection<Integer> enemyIds) {
        if (enemyIds == null || enemyIds.isEmpty()) return List.of();
        return jdbc.sql("""
                SELECT h.id AS hero_id, e.enemy_id,
                       CASE WHEN h.id < e.enemy_id
                            THEN m.counter_coefficient ELSE -m.counter_coefficient END AS advantage,
                       COALESCE(m.sample_games, 0) AS games
                FROM Heroes h
                JOIN (
                    SELECT hero_a_id AS hero_id, hero_b_id AS enemy_id,
                           counter_coefficient, sample_games
                    FROM Hero_Matchups
                    UNION ALL
                    SELECT hero_b_id AS hero_id, hero_a_id AS enemy_id,
                           counter_coefficient, sample_games
                    FROM Hero_Matchups
                ) m ON m.hero_id = h.id
                JOIN (SELECT value AS enemy_id FROM json_each(:ids)) e ON e.enemy_id = m.enemy_id
                """).param("ids", toJson(enemyIds))
                .query((rs, n) -> new Matchup(rs.getInt("hero_id"), rs.getInt("enemy_id"),
                        rs.getDouble("advantage"), rs.getInt("games"))).list();
    }

    @Override
    public List<Matchup> matchupsOf(int heroId) {
        return jdbc.sql("""
                SELECT hero_id, enemy_id, advantage, games FROM (
                    SELECT hero_a_id AS hero_id, hero_b_id AS enemy_id,
                           counter_coefficient AS advantage, sample_games AS games
                    FROM Hero_Matchups
                    UNION ALL
                    SELECT hero_b_id AS hero_id, hero_a_id AS enemy_id,
                           -counter_coefficient AS advantage, sample_games AS games
                    FROM Hero_Matchups
                ) WHERE hero_id = :id
                """).param("id", heroId)
                .query((rs, n) -> new Matchup(rs.getInt("hero_id"), rs.getInt("enemy_id"),
                        rs.getDouble("advantage"), rs.getInt("games"))).list();
    }

    @Override
    public Optional<String> note(int heroId, int enemyId) {
        return jdbc.sql("""
                SELECT description FROM Hero_Matchups
                WHERE (hero_a_id = :a AND hero_b_id = :b)
                   OR (hero_a_id = :b AND hero_b_id = :a)
                """).param("a", Math.min(heroId, enemyId)).param("b", Math.max(heroId, enemyId))
                .query(String.class).optional();
    }

    private List<HeroInfo> loadAll() {
        Map<Integer, Set<String>> roles = new HashMap<>();
        jdbc.sql("SELECT hero_id, role FROM Hero_Roles").query((rs,n) -> {
            roles.computeIfAbsent(rs.getInt(1), k -> new HashSet<>()).add(rs.getString(2));
            return 1;
        }).list();

        Map<Integer, Set<Integer>> positions = new HashMap<>();
        jdbc.sql("SELECT hero_id, position FROM Hero_Positions").query((rs,n) -> {
            positions.computeIfAbsent(rs.getInt(1), k -> new HashSet<>()).add(rs.getInt(2));
            return 1;
        }).list();

        return jdbc.sql("SELECT id, name, icon_path, primary_attribute FROM Heroes ORDER BY name")
                .query((rs,n) -> new HeroInfo(rs.getInt("id"), rs.getString("name"),
                        heroKey(rs.getString("icon_path")), attr(rs.getString("primary_attribute")),
                        roles.getOrDefault(rs.getInt("id"), Set.of()),
                        positions.getOrDefault(rs.getInt("id"), Set.of()))).list();
    }

    private static String heroKey(String path) {
        if (path == null) return "";
        String file = path.substring(path.lastIndexOf('/') + 1);
        return file.replaceFirst("\\.[^.]+$", "");
    }
    private static String attr(String a) {
        if (a == null) return "uni";
        return switch (a.toUpperCase(Locale.ROOT)) {
            case "STRENGTH" -> "str"; case "AGILITY" -> "agi";
            case "INTELLIGENCE" -> "int"; default -> "uni";
        };
    }
    private static String toJson(Collection<Integer> ids) {
        return "[" + String.join(",", ids.stream().map(String::valueOf).toList()) + "]";
    }
}
