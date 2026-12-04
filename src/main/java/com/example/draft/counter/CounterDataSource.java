package com.example.draft.counter;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Порт к уже существующей БД. Реализуется поверх ваших репозиториев (JPA/JDBC),
 * сервис анализа знает только про этот интерфейс.
 */
public interface CounterDataSource {

    /** key: внутреннее имя героя (например antimage), по нему называется файл картинки. attr: str, agi, int или uni. */
    record HeroInfo(int id, String name, String key, String attr, Set<String> roles, Set<Integer> positions) {}

    /** advantage: насколько heroId выигрывает у enemyId, в п.п. винрейта (минус = проигрывает); games: размер выборки. */
    record Matchup(int heroId, int enemyId, double advantage, int games) {}

    /** Поиск по названию и фильтр по роли. Пустая строка или null = без фильтра. */
    List<HeroInfo> heroes(String query, String role);

    Optional<HeroInfo> hero(int id);

    /** Все строки матчапов, где enemyId входит в список (кандидат -> враг). */
    List<Matchup> matchupsAgainst(Collection<Integer> enemyIds);

    /** Все строки матчапов, где heroId = указанный герой. */
    List<Matchup> matchupsOf(int heroId);

    /** Текстовое объяснение механики матчапа, если оно есть в таблице заметок. */
    Optional<String> note(int heroId, int enemyId);
}
