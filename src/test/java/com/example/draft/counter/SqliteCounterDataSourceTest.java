package com.example.draft.counter;

import com.example.draft.counter.CounterDataSource.HeroInfo;
import com.example.draft.counter.CounterDataSource.Matchup;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Проверяет контракт порта на реальной схеме SQLite (изолированная копия data/dota.db). */
class SqliteCounterDataSourceTest {

    private static final Path DB = TestDb.copyDatabase();
    private static SqliteCounterDataSource data;
    private static JdbcClient jdbc;

    @BeforeAll
    static void open() {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + DB);
        jdbc = JdbcClient.create(ds);
        data = new SqliteCounterDataSource(jdbc);
    }

    @Test
    void loadsAllHeroesWithKeyAttributeRolesAndPositions() {
        List<HeroInfo> heroes = data.heroes("", null);
        assertThat(heroes).hasSize(127);
        assertThat(heroes).extracting(HeroInfo::id).doesNotHaveDuplicates();
        assertThat(heroes).allSatisfy(h -> {
            assertThat(h.name()).isNotBlank();
            assertThat(h.key()).matches("[a-z0-9_]+");
            assertThat(h.attr()).isIn("str", "agi", "int", "uni");
        });
        assertThat(heroes).extracting(HeroInfo::name).isSorted();
        HeroInfo am = data.hero(1).orElseThrow();
        assertThat(am.name()).isEqualTo("Anti-Mage");
        assertThat(am.key()).isEqualTo("antimage");
        assertThat(am.attr()).isEqualTo("agi");
        assertThat(am.roles()).contains("Керри");
        assertThat(am.positions()).contains(1);
        assertThat(data.hero(99999)).isEmpty();
    }

    @Test
    void searchIsCaseInsensitiveAndRoleFilterMatchesExactly() {
        assertThat(data.heroes("ANTI", null)).extracting(HeroInfo::name).contains("Anti-Mage");
        assertThat(data.heroes("anti", null)).allSatisfy(h -> assertThat(h.name().toLowerCase(Locale.ROOT)).contains("anti"));
        assertThat(data.heroes("", "Саппорт")).isNotEmpty()
                .allSatisfy(h -> assertThat(h.roles()).contains("Саппорт"));
        assertThat(data.heroes("", "  ")).hasSize(127);
        assertThat(data.heroes("zzzz-no-hero", null)).isEmpty();
        assertThat(data.heroes("", "НесуществующаяРоль")).isEmpty();
    }

    @Test
    void matchupDirectionIsSymmetricAcrossThePair() {
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT hero_a_id, hero_b_id, counter_coefficient, sample_games
                FROM Hero_Matchups
                WHERE abs(counter_coefficient) > 0
                ORDER BY hero_a_id, hero_b_id
                LIMIT 60
                """).query().listOfRows();
        assertThat(rows).isNotEmpty();

        for (Map<String, Object> row : rows) {
            int a = ((Number) row.get("hero_a_id")).intValue();
            int b = ((Number) row.get("hero_b_id")).intValue();
            double coeff = ((Number) row.get("counter_coefficient")).doubleValue();
            int games = ((Number) row.get("sample_games")).intValue();

            Matchup aVsB = only(data.matchupsAgainst(List.of(b)), a);
            Matchup bVsA = only(data.matchupsAgainst(List.of(a)), b);

            assertThat(aVsB.advantage()).isEqualTo(coeff);
            assertThat(aVsB.games()).isEqualTo(games);
            assertThat(bVsA.advantage()).isEqualTo(-coeff);
            assertThat(bVsA.games()).isEqualTo(games);
        }
    }

    @Test
    void matchupsAgainstReturnsOnlyRequestedEnemiesAndEmptyForNoInput() {
        List<Matchup> one = data.matchupsAgainst(List.of(1));
        assertThat(one).isNotEmpty().allSatisfy(m -> assertThat(m.enemyId()).isEqualTo(1));
        assertThat(one).extracting(Matchup::heroId).doesNotHaveDuplicates().doesNotContain(1);

        assertThat(data.matchupsAgainst(List.of())).isEmpty();
        assertThat(data.matchupsAgainst(null)).isEmpty();
        assertThat(data.matchupsAgainst(List.of(99999))).isEmpty();
    }

    @Test
    void cardDataAndNotesAreReadFromTheSamePairRegardlessOfDirection() {
        assertThat(data.note(1, 3)).isEmpty();  // в БД description пока пустой
        jdbc.sql("UPDATE Hero_Matchups SET description = :d WHERE hero_a_id = 1 AND hero_b_id = 3")
                .param("d", "QA note про пару").update();
        assertThat(data.note(1, 3)).contains("QA note про пару");
        assertThat(data.note(3, 1)).contains("QA note про пару");
        assertThat(data.note(1, 4)).isEmpty();
    }

    @Test
    void everyHeroHasAtMostOneRowPerOpponentAndPlausibleRanges() {
        Map<String, Long> dupes = jdbc.sql("""
                SELECT hero_a_id || '-' || hero_b_id AS pair, count(*) AS n
                FROM Hero_Matchups GROUP BY 1 HAVING n > 1
                """).query().listOfRows().stream()
                .collect(Collectors.toMap(r -> (String) r.get("pair"), r -> ((Number) r.get("n")).longValue()));
        assertThat(dupes).isEmpty();

        assertThat(jdbc.sql("SELECT count(*) FROM Hero_Matchups WHERE hero_a_id >= hero_b_id")
                .query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM Hero_Matchups WHERE sample_games < 0 OR abs(counter_coefficient) > 100")
                .query(Integer.class).single()).isZero();
    }

    private static Matchup only(List<Matchup> list, int heroId) {
        Map<Integer, Matchup> byHero = list.stream().collect(Collectors.toMap(Matchup::heroId, Function.identity()));
        assertThat(byHero).containsKey(heroId);
        return byHero.get(heroId);
    }
}
