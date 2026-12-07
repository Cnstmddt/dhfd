package com.example.draft.meta;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface MetaDataSource {
    record HeroInfo(int id, String name, String key, String attr, Set<Integer> positions) {}
    record Matchup(int heroId, int enemyId, double advantage, int games) {}

    /** winrate/pickrate — доли (0..1), games — размер выборки ранга. */
    record MetaRow(int heroId, String rankTier, double winrate, double pickrate, int games) {}

    List<HeroInfo> heroes();
    Optional<HeroInfo> hero(int id);
    List<String> patches();
    String latestPatch();
    List<MetaRow> meta(String rankTier);
    List<Matchup> matchupsFor(Collection<Integer> heroIds);
}
