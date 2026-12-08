package com.example.draft.trainer;

import java.util.Set;
import java.util.TreeSet;

public class Hero {
    private final int id;
    private final String name;
    private final String attribute;
    private final double winrate;
    private final double pickrate;
    private final double matchupRating;
    private final double patchRating;
    private final Set<Integer> positions;

    public Hero(int id, String name, String attribute, double winrate, double pickrate,
                double matchupRating, double patchRating, Set<Integer> positions) {
        this.id = id;
        this.name = name;
        this.attribute = attribute;
        this.winrate = winrate;
        this.pickrate = pickrate;
        this.matchupRating = matchupRating;
        this.patchRating = patchRating;
        this.positions = new TreeSet<>(positions);
    }

    public int getId() { return id; }
    public String getName() { return name; }
    public String getAttribute() { return attribute; }
    public double getWinrate() { return winrate; }
    public double getPickrate() { return pickrate; }
    public double getMatchupRating() { return matchupRating; }
    public double getPatchRating() { return patchRating; }
    public Set<Integer> getPositions() { return Set.copyOf(positions); }

    public boolean canPlayPosition(int position) {
        return positions.contains(position);
    }
}
