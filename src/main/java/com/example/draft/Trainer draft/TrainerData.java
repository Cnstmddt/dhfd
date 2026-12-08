package com.example.draft.trainer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Собирает DraftTrainer из общей БД: Heroes, Hero_Positions, Hero_Matchups, Meta_Stats. */
@Component
public class TrainerData {

    private static final String RANK = "ARCHON_LEGEND";
    private static final double SMOOTH_GAMES = 200;
    private static final long TTL_MS = 60_000;

    private final JdbcClient jdbc;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(DraftTrainer trainer, long builtAt) {}

    public TrainerData(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public DraftTrainer trainer() {
        Cached c = cache.get(RANK);
        if (c != null && System.currentTimeMillis() - c.builtAt() < TTL_MS) return c.trainer();
        DraftTrainer built = build();
        cache.put(RANK, new Cached(built, System.currentTimeMillis()));
        return built;
    }

    public void invalidate() {
        cache.clear();
    }

    private DraftTrainer build() {
        List<Matchup> matchups = jdbc.sql("""
                        SELECT hero_a_id, hero_b_id, counter_coefficient, sample_games
                        FROM Hero_Matchups
                        """)
                .query((rs, n) -> new Matchup(rs.getInt(1), rs.getInt(2), rs.getDouble(3), rs.getInt(4)))
                .list();

        Map<Long, Matchup> byPair = new HashMap<>();
        for (Matchup m : matchups) byPair.put(pairKey(m.a(), m.b()), m);

        Map<Integer, double[]> totals = new HashMap<>();
        for (Matchup m : matchups) {
            double smoothed = m.coefficient() * m.games() / (m.games() + SMOOTH_GAMES);
            totals.computeIfAbsent(m.a(), k -> new double[2])[0] += smoothed;
            totals.computeIfAbsent(m.a(), k -> new double[2])[1]++;
            totals.computeIfAbsent(m.b(), k -> new double[2])[0] -= smoothed;
            totals.computeIfAbsent(m.b(), k -> new double[2])[1]++;
        }

        Map<Integer, double[]> meta = new HashMap<>();
        jdbc.sql("""
                        SELECT ms.hero_id, ms.winrate, ms.pickrate
                        FROM Meta_Stats ms
                        JOIN Patches p ON p.id = ms.patch_id
                        WHERE ms.rank_tier = :rank
                          AND p.id = (SELECT MAX(p2.id) FROM Patches p2
                                      JOIN Meta_Stats ms2 ON ms2.patch_id = p2.id
                                      WHERE ms2.rank_tier = :rank)
                        """)
                .param("rank", RANK)
                .query((rs, n) -> new Object[]{rs.getInt(1), rs.getDouble(2), rs.getDouble(3)})
                .list()
                .forEach(row -> meta.put((Integer) row[0], new double[]{(Double) row[1], (Double) row[2]}));

        Map<Integer, Set<Integer>> positions = new HashMap<>();
        jdbc.sql("SELECT hero_id, position FROM Hero_Positions")
                .query((rs, n) -> Map.entry(rs.getInt(1), rs.getInt(2)))
                .list()
                .forEach(e -> positions.computeIfAbsent(e.getKey(), k -> new TreeSet<>()).add(e.getValue()));

        List<Hero> heroes = jdbc.sql("SELECT id, name, primary_attribute FROM Heroes ORDER BY name")
                .query((rs, n) -> new Object[]{rs.getInt(1), rs.getString(2), rs.getString(3)})
                .list()
                .stream()
                .map(row -> {
                    int id = (Integer) row[0];
                    double[] m = meta.get(id);
                    double wr = m == null ? 0.5 : m[0];
                    double pr = m == null ? 1.0 : m[1];
                    double[] t = totals.getOrDefault(id, new double[]{0, 1});
                    double matchupRating = t[1] == 0 ? 0 : round2(t[0] / t[1]);
                    double patchRating = round2((wr - 0.5) * 100);
                    return new Hero(id, (String) row[1], mapAttr((String) row[2]),
                            round2(wr * 100), round2(pr * 100),
                            matchupRating, patchRating,
                            positions.getOrDefault(id, new TreeSet<>()));
                })
                .toList();

        return new DraftTrainer(heroes, matchups);
    }

    private static long pairKey(int a, int b) {
        int min = Math.min(a, b);
        int max = Math.max(a, b);
        return ((long) min << 32) | max;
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

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
