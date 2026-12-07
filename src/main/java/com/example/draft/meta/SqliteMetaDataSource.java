package com.example.draft.meta;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

@Component
public class SqliteMetaDataSource implements MetaDataSource {

    private final JdbcClient jdbc;

    public SqliteMetaDataSource(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<HeroInfo> heroes() {
        Map<Integer, SortedSet<Integer>> positions = new HashMap<>();
        jdbc.sql("SELECT hero_id, position FROM Hero_Positions")
                .query((rs, n) -> Map.entry(rs.getInt("hero_id"), rs.getInt("position")))
                .list()
                .forEach(e -> positions.computeIfAbsent(e.getKey(), k -> new TreeSet<>()).add(e.getValue()));

        return jdbc.sql("SELECT id, name, icon_path, primary_attribute FROM Heroes ORDER BY name")
                .query((rs, n) -> new HeroInfo(
                        rs.getInt("id"),
                        rs.getString("name"),
                        rs.getString("icon_path"),
                        mapAttr(rs.getString("primary_attribute")),
                        positions.getOrDefault(rs.getInt("id"), new TreeSet<>())))
                .list();
    }

    @Override
    public Optional<HeroInfo> hero(int id) {
        return heroes().stream().filter(h -> h.id() == id).findFirst();
    }

    private static String mapAttr(String a) {
        if (a == null) return "uni";
        return switch (a) {
            case "STRENGTH" -> "str";
            case "AGILITY" -> "agi";
            case "INTELLIGENCE" -> "int";
            default -> "uni";
        };
    }

    @Override
    public List<String> patches() {
        return jdbc.sql("SELECT patch_name FROM Patches ORDER BY release_date")
                .query(String.class).list();
    }

    @Override
    public String latestPatch() {
        return jdbc.sql("SELECT patch_name FROM Patches ORDER BY release_date DESC LIMIT 1")
                .query(String.class).optional().orElse("—");
    }

    @Override
    public List<MetaRow> meta(String rankTier) {
        // Берём последний патч, по которому есть статистика для этого ранга.
        return jdbc.sql("""
                        SELECT ms.hero_id, ms.rank_tier, ms.winrate, ms.pickrate, ms.sample_games
                        FROM Meta_Stats ms
                        JOIN Patches p ON p.id = ms.patch_id
                        WHERE ms.rank_tier = :rank
                          AND p.id = (SELECT MAX(p2.id) FROM Patches p2
                                      JOIN Meta_Stats ms2 ON ms2.patch_id = p2.id
                                      WHERE ms2.rank_tier = :rank)
                        """)
                .param("rank", rankTier)
                .query(this::toRow).list();
    }

    private MetaRow toRow(ResultSet rs, int n) throws SQLException {
        return new MetaRow(rs.getInt("hero_id"), rs.getString("rank_tier"),
                rs.getDouble("winrate"), rs.getDouble("pickrate"), rs.getInt("sample_games"));
    }

    @Override
    public List<Matchup> matchupsFor(Collection<Integer> heroIds) {
        if (heroIds == null || heroIds.isEmpty()) return List.of();

        // В таблице одна строка на пару (hero_a_id < hero_b_id); обратное направление = минус коэффициент.
        return jdbc.sql("""
                        SELECT hero_a_id AS hero_id, hero_b_id AS enemy_id,
                               counter_coefficient AS advantage, sample_games AS games
                        FROM Hero_Matchups WHERE hero_a_id IN (:ids)
                        UNION ALL
                        SELECT hero_b_id, hero_a_id, -counter_coefficient, sample_games
                        FROM Hero_Matchups WHERE hero_b_id IN (:ids)
                        """)
                .param("ids", heroIds)
                .query((rs, n) -> new Matchup(
                        rs.getInt("hero_id"), rs.getInt("enemy_id"),
                        rs.getDouble("advantage"), rs.getInt("games")))
                .list();
    }
}
