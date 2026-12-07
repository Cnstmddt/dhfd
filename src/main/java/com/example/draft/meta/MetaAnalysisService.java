package com.example.draft.meta;

import com.example.draft.meta.MetaDataSource.*;
import com.example.draft.meta.MetaDto.*;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class MetaAnalysisService {

    /** Сглаживание матчапов: при малой выборке коэффициент тянется к нулю. */
    static final double SMOOTH_GAMES = 200;
    static final double REDUNDANCY_JACCARD = 0.7;

    private final MetaDataSource meta;

    public MetaAnalysisService(MetaDataSource meta) {
        this.meta = meta;
    }

    public MetaTierList tierList(String rankTier, Integer position) {
        String rank = resolveRank(rankTier);
        Map<Integer, HeroInfo> info = heroIndex();

        List<MetaRow> rows = meta.meta(rank);

        List<HeroMetaRow> heroes = rows.stream()
                .filter(r -> position == null || playsPosition(info.get(r.heroId()), position))
                .map(r -> toRow(r, info.get(r.heroId())))
                .sorted(Comparator.comparingDouble(HeroMetaRow::score).reversed())
                .toList();

        int totalGames = heroes.stream().mapToInt(HeroMetaRow::games).sum();

        heroes = assignTiers(heroes);

        return new MetaTierList(meta.latestPatch(), rank, totalGames, heroes);
    }

    /** Максимум героев в пуле: иначе «покрытие» росло бы просто от размера пула. */
    public static final int MAX_POOL_SIZE = 5;

    public PoolReport pool(PoolRequest req) {
        if (req.heroIds() == null || req.heroIds().isEmpty())
            throw new IllegalArgumentException("Пул не должен быть пустым");
        if (req.heroIds().size() > MAX_POOL_SIZE)
            throw new IllegalArgumentException("В пуле не может быть больше " + MAX_POOL_SIZE + " героев");

        String rank = resolveRank(req.rankTier());
        Map<Integer, HeroInfo> info = heroIndex();
        Set<Integer> pool = new LinkedHashSet<>(req.heroIds());

        // advantages.get(enemyId).get(heroId) — насколько heroId хорош против enemyId
        Map<Integer, Map<Integer, Double>> advantages = indexAdvantages(meta.matchupsFor(info.keySet()));
        Map<Integer, Map<Integer, Double>> poolAdvantages = indexAdvantages(meta.matchupsFor(pool));

        List<PoolHole> holes = new ArrayList<>();
        Set<Integer> coveredByAnyone = new HashSet<>();
        double coverageSum = 0;
        for (int heroId : pool) {
            Map<Integer, Double> vs = advantages.getOrDefault(heroId, Map.of());
            int own = 0;
            for (var e : vs.entrySet()) {
                if (e.getValue() > 0) { own++; coveredByAnyone.add(e.getKey()); }
            }
            coverageSum += poolAdvantages.isEmpty() ? 0 : own * 100.0 / poolAdvantages.size();
        }
        // Покрытие — среднее по героям пула, а не доля закрытых врагов: иначе
        // любой добавленный герой механически повышал бы число.
        double coverage = pool.isEmpty() ? 0 : coverageSum / pool.size();

        for (var entry : poolAdvantages.entrySet()) {
            if (!coveredByAnyone.contains(entry.getKey())) {
                double best = entry.getValue().values().stream()
                        .mapToDouble(Double::doubleValue).max().orElse(0);
                holes.add(new PoolHole(entry.getKey(), name(info, entry.getKey()), round2(best)));
            }
        }

        Map<Integer, MetaRow> metaNow = meta.meta(rank).stream()
                .collect(Collectors.toMap(MetaRow::heroId, r -> r, (a, b) -> a));

        List<PoolRecommendation> recommendations = info.values().stream()
                .filter(h -> !pool.contains(h.id()))
                .filter(h -> req.position() == null || playsPosition(h, req.position()))
                .map(h -> {
                    Map<Integer, Double> vs = advantages.getOrDefault(h.id(), Map.of());
                    int fills = (int) holes.stream()
                            .filter(hole -> vs.getOrDefault(hole.enemyId(), 0.0) > 0)
                            .count();
                    MetaRow mr = metaNow.get(h.id());
                    double wr = mr == null ? 0 : round2(mr.winrate() * 100);
                    return new PoolRecommendation(h.id(), h.name(), h.attr(), fills, wr);
                })
                .sorted(Comparator.comparingInt(PoolRecommendation::fillsHoles).reversed()
                        .thenComparing(Comparator.comparingDouble(PoolRecommendation::winrate).reversed()))
                .limit(5)
                .toList();

        List<String> redundant = new ArrayList<>();
        List<Integer> ids = new ArrayList<>(pool);
        for (int i = 0; i < ids.size(); i++) {
            Set<Integer> a = targetsOf(advantages.getOrDefault(ids.get(i), Map.of()));
            if (a.isEmpty()) continue;
            for (int j = i + 1; j < ids.size(); j++) {
                Set<Integer> b = targetsOf(advantages.getOrDefault(ids.get(j), Map.of()));
                if (b.isEmpty()) continue;
                long inter = a.stream().filter(b::contains).count();
                double jaccard = inter * 1.0 / (a.size() + b.size() - inter);
                if (jaccard > REDUNDANCY_JACCARD)
                    redundant.add(name(info, ids.get(i)) + " ↔ " + name(info, ids.get(j)));
            }
        }

        holes.sort(Comparator.comparingDouble(PoolHole::bestAdvantage));
        return new PoolReport(round2(coverage), poolAdvantages.size(), holes, recommendations, redundant);
    }

    private static Map<Integer, Map<Integer, Double>> indexAdvantages(List<Matchup> matchups) {
        Map<Integer, Map<Integer, Double>> idx = new HashMap<>();
        for (Matchup m : matchups) {
            idx.computeIfAbsent(m.enemyId(), k -> new HashMap<>()).put(m.heroId(), smooth(m));
        }
        return idx;
    }

    private Map<Integer, HeroInfo> heroIndex() {
        return meta.heroes().stream().collect(Collectors.toMap(HeroInfo::id, h -> h));
    }

    private HeroMetaRow toRow(MetaRow r, HeroInfo info) {
        return new HeroMetaRow(r.heroId(),
                info == null ? "?" : info.name(),
                info == null ? "uni" : info.attr(),
                round2(r.winrate() * 100),
                round2(r.pickrate() * 100),
                r.games(), "B", round2(score(r)));
    }

    /**
     * Тир по перцентилю внутри выборки: S — верхние 10%, A — до 30%, B — до 60%,
     * C — до 85%, D — остальные. Абсолютные пороги на живых данных «плывут»
     * (винрейт у всех героев в районе 50%), перцентиль же всегда даёт сопоставимые группы.
     */
    static List<HeroMetaRow> assignTiers(List<HeroMetaRow> sortedDesc) {
        int n = sortedDesc.size();
        List<HeroMetaRow> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double share = n == 1 ? 0 : i * 100.0 / n;
            String tier = share < 10 ? "S"
                    : share < 30 ? "A"
                    : share < 60 ? "B"
                    : share < 85 ? "C" : "D";
            HeroMetaRow r = sortedDesc.get(i);
            out.add(new HeroMetaRow(r.heroId(), r.name(), r.attr(), r.winrate(), r.pickrate(),
                    r.games(), tier, r.score()));
        }
        return out;
    }

    /** Винрейт + половина пикрейта (в п.п., с потолком 10): герой силён и востребован. */
    static double score(MetaRow r) {
        return r.winrate() * 100 + Math.min(r.pickrate() * 100, 10.0) * 0.5;
    }

    private static boolean playsPosition(HeroInfo h, int position) {
        return h != null && h.positions().contains(position);
    }

    private static String resolveRank(String rank) {
        return (rank == null || rank.isBlank()) ? "ARCHON_LEGEND" : rank;
    }

    private static Set<Integer> targetsOf(Map<Integer, Double> advantages) {
        return advantages.entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    static double smooth(Matchup m) {
        return m.advantage() * m.games() / (m.games() + SMOOTH_GAMES);
    }

    private static String name(Map<Integer, HeroInfo> info, int id) {
        HeroInfo h = info.get(id);
        return h == null ? "?" : h.name();
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
