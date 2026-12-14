package com.balancify.backend.domain;

/**
 * Decides which matches move player ratings.
 *
 * <p>Only full 3v3 games in a multi-balance series are rated. Standalone, manual and team
 * tournament games are arranged and recorded the same way — they appear in the match history and
 * in a player's win/loss record — but they leave MMR untouched.
 *
 * <p>That has been so since 2026-12-12. Results entered before then outside a series did move
 * ratings and are marked so (Match.ratedOutsideSeries): correcting one, or a full recalculation,
 * rates it as before.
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

    /** Whether the team shape is eligible for the ordinary full-team match rules. */
    public static boolean hasRatedTeamSize(Integer teamSize) {
        return teamSize != null && teamSize == RATED_TEAM_SIZE;
    }
}
