package com.balancify.backend.domain;

/**
 * Decides which matches move player ratings.
 *
 * <p>Full 3v3 games are rated: single balance matches, manual entries, imports, and in a
 * multi-balance series the game that decides it (BalanceSeriesRatingPolicy). Team tournament games
 * and 2v2 games are arranged and recorded the same way — they appear in the match history and in a
 * player's win/loss record — but they leave MMR untouched.
 *
 * <p>A game outside any series is rated by a mark it gets with its first result
 * (Match.ratedOutsideSeries). From 2026-12-12 to 2026-12-15 only multi-balance series were rated,
 * and the few results entered then were not marked: correcting one, or a full recalculation, still
 * leaves its ratings alone, as the live path did.
 *
 * <p>Both the live result path and the rating replay used by a full recalculation consult this, so
 * a recalculation reproduces exactly what the live path recorded.
 */
public final class RankedMatchPolicy {

    private static final int RATED_TEAM_SIZE = 3;

    private RankedMatchPolicy() {
    }

    /**
     * @param match the match, for the series it belongs to and whether it was rated without one
     * @param teamSize players per team, as resolved for the match
     * @return whether a result for this match should change player ratings
     */
    public static boolean affectsRating(Match match, Integer teamSize) {
        return hasRatedTeamSize(teamSize)
            && (match.getBalanceSeriesId() != null || match.isRatedOutsideSeries());
    }

    /**
     * Whether the first result of this match marks it as rated outside a series: a game that
     * belongs to neither a team tournament nor a multi-balance series, whatever made it.
     */
    public static boolean ratesOutsideSeries(Match match) {
        return match.getSeriesId() == null && match.getBalanceSeriesId() == null;
    }

    /** Whether the team shape is eligible for the ordinary full-team match rules. */
    public static boolean hasRatedTeamSize(Integer teamSize) {
        return teamSize != null && teamSize == RATED_TEAM_SIZE;
    }
}
