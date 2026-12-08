package com.example.draft.counter;

import com.example.draft.counter.CounterDataSource.HeroInfo;
import com.example.draft.counter.CounterDataSource.Matchup;
import com.example.draft.counter.CounterDto.*;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class CounterAnalysisService {

    static final double SMOOTH_GAMES = 200;   // сглаживание: чем меньше игр, тем ближе эффект к нулю
    static final double HARD_COUNTER = 2.0;   // «жёстко контрит» одного врага (п.п. винрейта)
    static final double BAD_MATCHUP  = -1.5;  // «проигрывает» другому врагу
    static final int    EXPLAIN_TOP  = 3;     // для скольких лучших ответов выводить механику

    private final CounterDataSource data;

    public CounterAnalysisService(CounterDataSource data) {
        this.data = data;
    }

    /** Рейтинг лучших ответов на 1-5 вражеских героев по суммарному эффекту. */
    public AnalyzeResponse analyze(AnalyzeRequest req) {
        List<Integer> enemies = req.enemyIds() == null ? List.of() : req.enemyIds().stream().distinct().toList();
        if (enemies.isEmpty() || enemies.size() > 5)
            throw new IllegalArgumentException("Нужно от 1 до 5 вражеских героев");
        Integer pos = req.position();
        if (pos != null && (pos < 1 || pos > 5))
            throw new IllegalArgumentException("Позиция: число от 1 до 5 или пусто (любая)");
        int limit = req.limit() == null ? 10 : Math.max(1, Math.min(req.limit(), 30));

        // кандидат -> (враг -> сглаженное преимущество)
        Map<Integer, Map<Integer, Double>> adv = new HashMap<>();
        for (Matchup m : data.matchupsAgainst(enemies))
            adv.computeIfAbsent(m.heroId(), k -> new HashMap<>()).put(m.enemyId(), smooth(m));

        List<HeroInfo> all = data.heroes("", null);
        Map<Integer, String> names = all.stream().collect(Collectors.toMap(HeroInfo::id, HeroInfo::name));

        Comparator<Candidate> order = Comparator.comparingDouble(Candidate::total).reversed()
                .thenComparing(Comparator.comparingDouble(Candidate::min).reversed());

        List<Candidate> ranked = all.stream()
                .filter(h -> !enemies.contains(h.id()))
                .filter(h -> pos == null || h.positions().contains(pos))
                .filter(h -> adv.containsKey(h.id()))
                .map(h -> toCandidate(h, enemies, adv.get(h.id())))
                .sorted(order)
                .limit(limit)
                .toList();

        List<Candidate> result = new ArrayList<>();
        for (int i = 0; i < ranked.size(); i++)
            result.add(i < EXPLAIN_TOP ? explained(ranked.get(i), names) : ranked.get(i));
        return new AnalyzeResponse(result);
    }

    /** Карточка справочника: лучшие контры героя и его слабые матчапы. */
    public HeroCard card(int id) {
        HeroInfo hero = data.hero(id).orElseThrow(() -> new NoSuchElementException("Герой не найден: " + id));
        Map<Integer, String> names = data.heroes("", null).stream()
                .collect(Collectors.toMap(HeroInfo::id, HeroInfo::name));

        List<Ref> best = data.matchupsOf(id).stream()                        // кого герой контрит
                .map(m -> new Ref(m.enemyId(), names.getOrDefault(m.enemyId(), "?"), round(smooth(m))))
                .sorted(Comparator.comparingDouble(Ref::value).reversed())
                .limit(5).toList();

        List<Ref> weak = data.matchupsOf(id).stream()                        // у кого герой проигрывает
                .map(m -> new Ref(m.enemyId(), names.getOrDefault(m.enemyId(), "?"), round(smooth(m))))
                .sorted(Comparator.comparingDouble(Ref::value))
                .limit(5).toList();

        return new HeroCard(hero, best, weak);
    }

    private Candidate toCandidate(HeroInfo h, List<Integer> enemies, Map<Integer, Double> byEnemy) {
        List<Contribution> parts = enemies.stream()
                .map(e -> new Contribution(e, round(byEnemy.getOrDefault(e, 0.0))))
                .toList();
        DoubleSummaryStatistics st = parts.stream().mapToDouble(Contribution::value).summaryStatistics();
        boolean risky = st.getMax() >= HARD_COUNTER && st.getMin() <= BAD_MATCHUP;   // контрит одного, проигрывает другому
        boolean stable = st.getMin() >= 0;                                           // не проигрывает никому
        return new Candidate(h.id(), h.name(), h.attr(), round(st.getSum()), round(st.getMin()), round(st.getMax()),
                risky, stable, parts, List.of());
    }

    /** Объяснение для двух самых значимых матчапов: заметка о механике или запасной текст со статистикой. */
    private Candidate explained(Candidate c, Map<Integer, String> names) {
        List<String> text = c.contributions().stream()
                .sorted(Comparator.comparingDouble((Contribution x) -> Math.abs(x.value())).reversed())
                .limit(2)
                .map(x -> names.getOrDefault(x.enemyId(), "?") + ": "
                        + data.note(c.heroId(), x.enemyId()).orElseGet(() ->
                            String.format(Locale.ROOT, "%+.1f п.п. винрейта в этом матчапе", x.value())))
                .toList();
        return new Candidate(c.heroId(), c.name(), c.attr(), c.total(), c.min(), c.max(),
                c.risky(), c.stable(), c.contributions(), text);
    }

    private static double smooth(Matchup m) {
        return m.advantage() * m.games() / (m.games() + SMOOTH_GAMES);
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
