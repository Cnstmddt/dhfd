package com.example.draft.counter;

import com.example.draft.counter.CounterDataSource.HeroInfo;
import com.example.draft.counter.CounterDataSource.Matchup;

import java.util.*;

/** Детерминированный in-memory порт для модульных тестов анализатора. */
final class FakeCounterDataSource implements CounterDataSource {

    private final Map<Integer, HeroInfo> heroes = new LinkedHashMap<>();
    private final List<Matchup> matchups = new ArrayList<>();
    private final Map<String, String> notes = new HashMap<>();

    FakeCounterDataSource hero(int id, String name) {
        return hero(id, name, "САППОРТ", 1);
    }

    FakeCounterDataSource hero(int id, String name, String role, int... positions) {
        Set<Integer> pos = new HashSet<>();
        for (int p : positions) pos.add(p);
        heroes.put(id, new HeroInfo(id, name, "hero" + id, "uni",
                role == null ? Set.of() : Set.of(role), pos));
        return this;
    }

    FakeCounterDataSource matchup(int heroId, int enemyId, double advantage, int games) {
        matchups.add(new Matchup(heroId, enemyId, advantage, games));
        return this;
    }

    FakeCounterDataSource note(int heroId, int enemyId, String text) {
        notes.put(Math.min(heroId, enemyId) + ":" + Math.max(heroId, enemyId), text);
        return this;
    }

    @Override
    public List<HeroInfo> heroes(String query, String role) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return heroes.values().stream()
                .filter(h -> h.name().toLowerCase(Locale.ROOT).contains(q))
                .filter(h -> role == null || role.isBlank() || h.roles().contains(role))
                .toList();
    }

    @Override
    public Optional<HeroInfo> hero(int id) {
        return Optional.ofNullable(heroes.get(id));
    }

    @Override
    public List<Matchup> matchupsAgainst(Collection<Integer> enemyIds) {
        if (enemyIds == null || enemyIds.isEmpty()) return List.of();
        return matchups.stream().filter(m -> enemyIds.contains(m.enemyId())).toList();
    }

    @Override
    public List<Matchup> matchupsOf(int heroId) {
        return matchups.stream().filter(m -> m.heroId() == heroId).toList();
    }

    @Override
    public Optional<String> note(int heroId, int enemyId) {
        return Optional.ofNullable(notes.get(Math.min(heroId, enemyId) + ":" + Math.max(heroId, enemyId)));
    }
}
