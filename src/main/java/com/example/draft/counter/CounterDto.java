package com.example.draft.counter;

import com.example.draft.counter.CounterDataSource.HeroInfo;

import java.util.List;

/** Тела запросов и ответов REST API анализатора. */
public final class CounterDto {
    private CounterDto() {}

    /** position: 1..5 или null («любая»); limit: сколько кандидатов вернуть (по умолчанию 10). */
    public record AnalyzeRequest(List<Integer> enemyIds, Integer position, Integer limit) {}

    /** Вклад кандидата против одного врага. */
    public record Contribution(int enemyId, double value) {}

    public record Candidate(int heroId, String name, String attr,
                            double total, double min, double max,
                            boolean risky, boolean stable,
                            List<Contribution> contributions, List<String> explanation) {}

    public record AnalyzeResponse(List<Candidate> candidates) {}

    public record Ref(int heroId, String name, double value) {}

    /** Карточка героя из справочника. */
    public record HeroCard(HeroInfo hero, List<Ref> bestCounters, List<Ref> weakMatchups) {}
}
