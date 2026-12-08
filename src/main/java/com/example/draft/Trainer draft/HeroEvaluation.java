package com.example.draft.trainer;

public class HeroEvaluation {
    private final Hero hero;
    private final double totalScore;
    private final double counterScore;
    private final double matchupScore;
    private final double patchScore;

    public HeroEvaluation(Hero hero, double totalScore, double counterScore, double matchupScore, double patchScore) {
        this.hero = hero;
        this.totalScore = totalScore;
        this.counterScore = counterScore;
        this.matchupScore = matchupScore;
        this.patchScore = patchScore;
    }

    public Hero getHero() { return hero; }
    public double getTotalScore() { return totalScore; }
    public double getCounterScore() { return counterScore; }
    public double getMatchupScore() { return matchupScore; }
    public double getPatchScore() { return patchScore; }
}
