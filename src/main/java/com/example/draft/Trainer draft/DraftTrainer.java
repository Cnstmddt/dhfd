package com.example.draft.trainer;

import java.util.*;

public class DraftTrainer {
    private static final Map<Integer, Integer> LANE_OPPONENTS = new HashMap<>();

    static {
        LANE_OPPONENTS.put(1, 3);
        LANE_OPPONENTS.put(2, 2);
        LANE_OPPONENTS.put(3, 1);
        LANE_OPPONENTS.put(4, 5);
        LANE_OPPONENTS.put(5, 4);
    }

    public static class OptionsResult {
        private final List<HeroEvaluation> optionsForUser;
        private final HeroEvaluation bestEvaluation;

        public OptionsResult(List<HeroEvaluation> optionsForUser, HeroEvaluation bestEvaluation) {
            this.optionsForUser = optionsForUser;
            this.bestEvaluation = bestEvaluation;
        }

        public List<HeroEvaluation> getOptionsForUser() { return optionsForUser; }
        public HeroEvaluation getBestEvaluation() { return bestEvaluation; }
    }

    private final List<Hero> heroes;
    private final Map<Long, Matchup> matchups;
    private final Random random;

    public DraftTrainer(List<Hero> heroes, List<Matchup> matchups) {
        this.heroes = heroes;
        this.matchups = new HashMap<>();
        for (Matchup m : matchups) {
            this.matchups.put(pairKey(m.a(), m.b()), m);
        }
        this.random = new Random();
    }

    private static long pairKey(int a, int b) {
        int min = Math.min(a, b);
        int max = Math.max(a, b);
        return ((long) min << 32) | max;
    }

    private double getCounterCoefficient(int hero1Id, int hero2Id) {
        if (hero1Id == hero2Id) return 0.0;
        Matchup m = matchups.get(pairKey(hero1Id, hero2Id));
        if (m == null) return 0.0;
        return hero1Id == m.a() ? m.coefficient() : -m.coefficient();
    }

    private Hero pickWeightedHero(List<Hero> candidates) {
        double totalWeight = 0.0;
        for (Hero h : candidates) totalWeight += h.getPickrate();
        double r = random.nextDouble() * totalWeight;
        for (Hero h : candidates) {
            r -= h.getPickrate();
            if (r <= 0) return h;
        }
        return candidates.get(candidates.size() - 1);
    }

    private List<Hero> filterCandidatesForPos(Set<Integer> usedIds, int pos) {
        List<Hero> pool = new ArrayList<>();
        for (Hero h : heroes) {
            if (!usedIds.contains(h.getId()) && h.canPlayPosition(pos)) pool.add(h);
        }
        return pool;
    }

    private static double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }

    public DraftScenario generatePickScenario() {
        Set<Integer> usedIds = new HashSet<>();
        List<DraftScenario.TeamSlot> enemyTeam = new ArrayList<>();
        List<DraftScenario.TeamSlot> allyTeam = new ArrayList<>();

        for (int pos = 1; pos <= 5; pos++) {
            List<Hero> candidates = filterCandidatesForPos(usedIds, pos);
            if (candidates.isEmpty()) throw new IllegalStateException("Нет героев на позицию " + pos);
            Hero chosen = pickWeightedHero(candidates);
            usedIds.add(chosen.getId());
            enemyTeam.add(new DraftScenario.TeamSlot(pos, chosen));
        }

        int missingPosition = random.nextInt(5) + 1;

        for (int pos = 1; pos <= 5; pos++) {
            if (pos == missingPosition) continue;
            Hero chosen = pickWeightedHero(filterCandidatesForPos(usedIds, pos));
            usedIds.add(chosen.getId());
            allyTeam.add(new DraftScenario.TeamSlot(pos, chosen));
        }

        return new DraftScenario("PICK", enemyTeam, allyTeam, missingPosition);
    }

    public DraftScenario generateBanScenario() {
        Set<Integer> usedIds = new HashSet<>();
        List<DraftScenario.TeamSlot> allyTeam = new ArrayList<>();
        List<DraftScenario.TeamSlot> enemyTeam = new ArrayList<>();

        for (int pos = 1; pos <= 5; pos++) {
            Hero chosen = pickWeightedHero(filterCandidatesForPos(usedIds, pos));
            usedIds.add(chosen.getId());
            allyTeam.add(new DraftScenario.TeamSlot(pos, chosen));
        }

        int missingEnemyPosition = random.nextInt(5) + 1;

        for (int pos = 1; pos <= 5; pos++) {
            if (pos == missingEnemyPosition) continue;
            Hero chosen = pickWeightedHero(filterCandidatesForPos(usedIds, pos));
            usedIds.add(chosen.getId());
            enemyTeam.add(new DraftScenario.TeamSlot(pos, chosen));
        }

        return new DraftScenario("BAN", enemyTeam, allyTeam, missingEnemyPosition);
    }

    public HeroEvaluation evaluatePickCandidate(Hero candidate, DraftScenario scenario) {
        double counterScore = 0.0;
        int laneEnemyPos = LANE_OPPONENTS.get(scenario.getTargetPosition());

        for (DraftScenario.TeamSlot enemy : scenario.getEnemyTeam()) {
            double coef = getCounterCoefficient(candidate.getId(), enemy.getHero().getId());
            double weight = (enemy.getPosition() == laneEnemyPos) ? 1.5 : 1.0;
            counterScore += coef * weight;
        }

        double matchupScore = candidate.getMatchupRating();
        double patchScore = candidate.getPatchRating();
        double totalScore = round2(counterScore + matchupScore + patchScore);

        return new HeroEvaluation(candidate, totalScore, round2(counterScore), round2(matchupScore), round2(patchScore));
    }

    public HeroEvaluation evaluateBanCandidate(Hero enemyCandidate, DraftScenario scenario) {
        double counterScore = 0.0;
        int laneAllyPos = LANE_OPPONENTS.get(scenario.getTargetPosition());

        for (DraftScenario.TeamSlot ally : scenario.getAllyTeam()) {
            double coef = getCounterCoefficient(enemyCandidate.getId(), ally.getHero().getId());
            double weight = (ally.getPosition() == laneAllyPos) ? 1.5 : 1.0;
            counterScore += coef * weight;
        }

        double matchupScore = enemyCandidate.getMatchupRating();
        double patchScore = enemyCandidate.getPatchRating() + (enemyCandidate.getPickrate() - 13.0) * 0.08;
        double totalScore = round2(counterScore + matchupScore + patchScore);

        return new HeroEvaluation(enemyCandidate, totalScore, round2(counterScore), round2(matchupScore), round2(patchScore));
    }

    public OptionsResult generateFourOptions(DraftScenario scenario) {
        Set<Integer> usedIds = scenario.getUsedHeroIds();
        List<Hero> roleCandidates = filterCandidatesForPos(usedIds, scenario.getTargetPosition());
        if (roleCandidates.size() < 4)
            throw new IllegalStateException("Мало героев на позицию " + scenario.getTargetPosition());

        List<HeroEvaluation> evaluated = new ArrayList<>();
        for (Hero h : roleCandidates) {
            evaluated.add("PICK".equals(scenario.getMode())
                    ? evaluatePickCandidate(h, scenario)
                    : evaluateBanCandidate(h, scenario));
        }

        evaluated.sort(Comparator.comparingDouble(HeroEvaluation::getTotalScore).reversed());

        int len = evaluated.size();
        HeroEvaluation best = evaluated.get(0);
        HeroEvaluation average = evaluated.get((int) Math.floor(len * 0.35));
        HeroEvaluation bad = evaluated.get((int) Math.floor(len * 0.70));
        HeroEvaluation terrible = evaluated.get(len - 1);

        List<HeroEvaluation> four = new ArrayList<>(List.of(best, average, bad, terrible));
        Collections.shuffle(four, random);
        return new OptionsResult(four, best);
    }
}
