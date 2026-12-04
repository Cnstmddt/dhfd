package com.example.draft.counter;

import com.example.draft.counter.CounterDto.*;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class CounterAnalysisServiceTest {

    private static AnalyzeResponse analyze(FakeCounterDataSource data, List<Integer> enemies, Integer pos, Integer limit) {
        return new CounterAnalysisService(data).analyze(new AnalyzeRequest(enemies, pos, limit));
    }

    @Test
    void rejectsEmptyNullAndMoreThanFiveEnemies() {
        FakeCounterDataSource data = new FakeCounterDataSource().hero(1, "A").hero(2, "B").hero(3, "C")
                .hero(4, "D").hero(5, "E").hero(6, "F").hero(7, "G");
        assertThatThrownBy(() -> analyze(data, List.of(), null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Нужно от 1 до 5 вражеских героев");
        assertThatThrownBy(() -> analyze(data, null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Нужно от 1 до 5 вражеских героев");
        assertThatThrownBy(() -> analyze(data, List.of(1, 2, 3, 4, 5, 6), null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Нужно от 1 до 5 вражеских героев");
    }

    @Test
    void fiveEnemiesAcceptedAndDuplicatesCountAsOne() {
        FakeCounterDataSource data = new FakeCounterDataSource();
        for (int i = 1; i <= 8; i++) data.hero(i, "H" + i);
        for (int i = 6; i <= 8; i++) for (int e = 1; e <= 5; e++) data.matchup(i, e, 1, 1000);

        AnalyzeResponse five = analyze(data, List.of(1, 2, 3, 4, 5), null, null);
        assertThat(five.candidates()).isNotEmpty();
        assertThat(five.candidates()).allSatisfy(c -> assertThat(c.contributions()).hasSize(5));

        AnalyzeResponse dup = analyze(data, List.of(1, 1, 1, 1, 1), null, null);
        assertThat(dup.candidates()).allSatisfy(c -> assertThat(c.contributions()).hasSize(1));
    }

    @Test
    void rejectsPositionsOutsideOneToFiveAndAcceptsAny() {
        FakeCounterDataSource data = new FakeCounterDataSource()
                .hero(1, "A")
                .hero(2, "B", "САППОРТ", 1, 5)
                .matchup(2, 1, 3, 1000);
        for (int bad : new int[]{0, -1, 6, 99}) {
            assertThatThrownBy(() -> analyze(data, List.of(1), bad, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Позиция: число от 1 до 5 или пусто (любая)");
        }
        assertThat(analyze(data, List.of(1), null, null).candidates()).isNotEmpty();
        assertThat(analyze(data, List.of(1), 1, null).candidates()).isNotEmpty();
        assertThat(analyze(data, List.of(1), 5, null).candidates()).isNotEmpty();
    }

    @Test
    void ranksBySmoothedTotalNotRawCoefficient() {
        // B: 5 п.п. на 100 играх -> 1.67; C: 1 п.п. на 10000 играх -> 0.98
        FakeCounterDataSource data = new FakeCounterDataSource()
                .hero(1, "Enemy").hero(2, "B").hero(3, "C")
                .matchup(2, 1, 5, 100)
                .matchup(3, 1, 1, 10000);
        AnalyzeResponse r = analyze(data, List.of(1), null, null);
        assertThat(r.candidates()).extracting(Candidate::name).containsExactly("B", "C");
        assertThat(r.candidates().get(0).total()).isCloseTo(1.67, within(0.01));
        assertThat(r.candidates().get(1).total()).isCloseTo(0.98, within(0.01));
    }

    @Test
    void tieOnTotalIsBrokenByWorstMatchup() {
        FakeCounterDataSource data = new FakeCounterDataSource()
                .hero(1, "E1").hero(2, "E2").hero(3, "Safe").hero(4, "Fragile")
                .matchup(3, 1, 3, 10000).matchup(3, 2, 1, 10000)   // total 4, min 1
                .matchup(4, 1, 4, 10000).matchup(4, 2, 0, 10000);  // total 4, min 0
        AnalyzeResponse r = analyze(data, List.of(1, 2), null, null);
        assertThat(r.candidates()).extracting(Candidate::name).containsExactly("Safe", "Fragile");
        assertThat(r.candidates().get(0).total()).isEqualTo(r.candidates().get(1).total());
    }

    @Test
    void excludesEnemiesAndFiltersBySelectedPosition() {
        FakeCounterDataSource data = new FakeCounterDataSource()
                .hero(1, "Enemy", "МИД", 2)
                .hero(2, "PosOne", "КЕРРИ", 1)
                .hero(3, "PosTwo", "МИД", 2)
                .matchup(1, 4, 99, 10000)   // враг сам себе не кандидат
                .matchup(2, 1, 3, 10000)
                .matchup(3, 1, 3, 10000)
                .hero(4, "OtherEnemy", "МИД", 2);
        AnalyzeResponse any = analyze(data, List.of(1, 4), null, null);
        assertThat(any.candidates()).extracting(Candidate::name).doesNotContain("Enemy", "OtherEnemy");

        AnalyzeResponse pos1 = analyze(data, List.of(1), 1, null);
        assertThat(pos1.candidates()).extracting(Candidate::name).containsExactly("PosOne");
    }

    @Test
    void contributionIsSmoothingFormulaAndMissingRowCountsAsZero() {
        FakeCounterDataSource data = new FakeCounterDataSource()
                .hero(1, "E1").hero(2, "E2").hero(3, "Hero")
                .matchup(3, 1, 4.4, 200)   // 4.4*200/400 = 2.2
                .hero(9, "Nope");
        Candidate c = analyze(data, List.of(1, 2), null, null).candidates().get(0);
        assertThat(c.contributions()).extracting(Contribution::enemyId).containsExactly(1, 2);
        assertThat(c.contributions().get(0).value()).isCloseTo(2.2, within(0.001));
        assertThat(c.contributions().get(1).value()).isEqualTo(0.0);
        assertThat(c.total()).isCloseTo(2.2, within(0.001));
    }

    @Test
    void marksRiskyWhenHardCounterAndWeakSimultaneously() {
        FakeCounterDataSource data = new FakeCounterDataSource()
                .hero(1, "E1").hero(2, "E2").hero(3, "RiskyHero").hero(4, "Fine")
                .matchup(3, 1, 2.04, 10000).matchup(3, 2, -1.53, 10000)
                .matchup(4, 1, 1.02, 10000).matchup(4, 2, 0.0, 10000);
        List<Candidate> list = analyze(data, List.of(1, 2), null, null).candidates();
        Candidate risky = list.stream().filter(c -> c.name().equals("RiskyHero")).findFirst().orElseThrow();
        Candidate fine = list.stream().filter(c -> c.name().equals("Fine")).findFirst().orElseThrow();
        assertThat(risky.risky()).isTrue();
        assertThat(risky.stable()).isFalse();
        assertThat(fine.risky()).isFalse();
        assertThat(fine.stable()).isTrue();
        assertThat(fine.max()).isEqualTo(1.0);
        assertThat(fine.min()).isEqualTo(0.0);
    }

    @Test
    void explainedOnlyForTopThreeMostSignificantMatchupsWithNotes() {
        FakeCounterDataSource data = new FakeCounterDataSource();
        for (int i = 1; i <= 6; i++) data.hero(i, "H" + i);
        for (int i = 3; i <= 6; i++) {
            data.matchup(i, 1, 7 - i, 10000).matchup(i, 2, 7 - i, 10000);
        }
        data.note(3, 1, "Ловит на блинк");
        data.note(3, 2, "Давит на линии");
        AnalyzeResponse r = analyze(data, List.of(1, 2), null, null);
        assertThat(r.candidates()).extracting(Candidate::name).containsExactly("H3", "H4", "H5", "H6");
        assertThat(r.candidates().get(0).explanation())
                .containsExactly("H1: Ловит на блинк", "H2: Давит на линии");
        assertThat(r.candidates().get(3).explanation()).isEmpty();
    }

    @Test
    void explanationFallsBackToWinrateTextAndSortsByAbsoluteValue() {
        FakeCounterDataSource data = new FakeCounterDataSource()
                .hero(1, "E1").hero(2, "E2").hero(3, "Hero")
                .matchup(3, 1, 4.4, 200)   // +2.2
                .matchup(3, 2, -9.0, 200); // -4.5
        List<String> text = analyze(data, List.of(1, 2), null, null).candidates().get(0).explanation();
        assertThat(text).containsExactly("E2: -4.5 п.п. винрейта в этом матчапе",
                "E1: +2.2 п.п. винрейта в этом матчапе");
    }

    @Test
    void limitDefaultsToTenAndClampsToOneToThirty() {
        FakeCounterDataSource data = new FakeCounterDataSource();
        for (int i = 1; i <= 40; i++) data.hero(i, "Hero" + i);
        for (int i = 2; i <= 40; i++) data.matchup(i, 1, 1, 10000);

        assertThat(analyze(data, List.of(1), null, null).candidates()).hasSize(10);
        assertThat(analyze(data, List.of(1), null, 0).candidates()).hasSize(1);
        assertThat(analyze(data, List.of(1), null, 3).candidates()).hasSize(3);
        assertThat(analyze(data, List.of(1), null, 1000).candidates()).hasSize(30);
    }

    @Test
    void valuesAreRoundedToTwoDecimals() {
        FakeCounterDataSource data = new FakeCounterDataSource()
                .hero(1, "E").hero(2, "Hero")
                .matchup(2, 1, 1.23456, 19800);   // * 19800/20000 = 1.2221.. -> 1.22
        Candidate c = analyze(data, List.of(1), null, null).candidates().get(0);
        assertThat(c.contributions().get(0).value()).isEqualTo(1.22);
        assertThat(c.total()).isEqualTo(1.22);
        assertThat(c.max()).isEqualTo(1.22);
    }

    @Test
    void cardListsTopCountersWeakMatchupsAndFailsForUnknownHero() {
        FakeCounterDataSource data = new FakeCounterDataSource();
        for (int i = 1; i <= 8; i++) data.hero(i, "H" + i);
        data.matchup(1, 2, 3, 10200).matchup(1, 3, -2, 10200).matchup(1, 4, 5, 10200)
                .matchup(1, 5, -4, 10200).matchup(1, 6, 1, 10200).matchup(1, 7, -1, 10200);
        HeroCard card = new CounterAnalysisService(data).card(1);
        assertThat(card.hero().name()).isEqualTo("H1");
        // all values use smoothing factor 10200/10400; ordering is what the card promises
        assertThat(card.bestCounters()).extracting(Ref::heroId).containsExactly(4, 2, 6, 7, 3);
        assertThat(card.bestCounters()).extracting(Ref::value).isSortedAccordingTo(Comparator.reverseOrder());
        assertThat(card.weakMatchups()).extracting(Ref::heroId).containsExactly(5, 3, 7, 6, 2);
        assertThat(card.weakMatchups()).extracting(Ref::value).isSorted();

        assertThatThrownBy(() -> new CounterAnalysisService(data).card(999))
                .isInstanceOf(NoSuchElementException.class)
                .hasMessage("Герой не найден: 999");
    }
}
