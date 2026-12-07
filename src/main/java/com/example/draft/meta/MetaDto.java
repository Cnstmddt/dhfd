package com.example.draft.meta;

import java.util.List;

public final class MetaDto {
    private MetaDto() {}

    public record HeroMetaRow(int heroId, String name, String attr,
                              double winrate, double pickrate, int games,
                              String tier, double score) {}

    public record MetaTierList(String patch, String rankTier, int totalGames,
                               List<HeroMetaRow> heroes) {}

    public record PoolRequest(List<Integer> heroIds, String rankTier, Integer position) {}

    public record PoolHole(int enemyId, String enemyName, double bestAdvantage) {}

    public record PoolRecommendation(int heroId, String name, String attr,
                                     int fillsHoles, double winrate) {}

    public record PoolReport(double coverage, int totalEnemies,
                             List<PoolHole> holes,
                             List<PoolRecommendation> recommendations,
                             List<String> redundant) {}
}
