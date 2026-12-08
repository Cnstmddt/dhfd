package com.example.draft.trainer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class DraftScenario {
    public static class TeamSlot {
        private final int position;
        private final Hero hero;

        public TeamSlot(int position, Hero hero) {
            this.position = position;
            this.hero = hero;
        }

        public int getPosition() { return position; }
        public Hero getHero() { return hero; }
    }

    private final String mode;
    private final List<TeamSlot> enemyTeam;
    private final List<TeamSlot> allyTeam;
    private final int targetPosition;

    public DraftScenario(String mode, List<TeamSlot> enemyTeam, List<TeamSlot> allyTeam, int targetPosition) {
        this.mode = mode;
        this.enemyTeam = new ArrayList<>(enemyTeam);
        this.allyTeam = new ArrayList<>(allyTeam);
        this.targetPosition = targetPosition;
    }

    public String getMode() { return mode; }
    public List<TeamSlot> getEnemyTeam() { return new ArrayList<>(enemyTeam); }
    public List<TeamSlot> getAllyTeam() { return new ArrayList<>(allyTeam); }
    public int getTargetPosition() { return targetPosition; }

    public Set<Integer> getUsedHeroIds() {
        Set<Integer> ids = new HashSet<>();
        for (TeamSlot slot : enemyTeam) ids.add(slot.getHero().getId());
        for (TeamSlot slot : allyTeam) ids.add(slot.getHero().getId());
        return ids;
    }
}
