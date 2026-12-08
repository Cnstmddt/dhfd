package com.example.draft.trainer;

/** Пара героев из Hero_Matchups: a < b, коэффициент положительный — a контрит b. */
public record Matchup(int a, int b, double coefficient, int games) {

    public double coefficientFor(int heroId, int enemyId) {
        if (heroId == enemyId) return 0;
        int min = Math.min(heroId, enemyId);
        int max = Math.max(heroId, enemyId);
        if (min != a || max != b) return 0;
        return heroId == a ? coefficient : -coefficient;
    }
}
