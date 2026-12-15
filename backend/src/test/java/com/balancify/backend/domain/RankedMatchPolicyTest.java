package com.balancify.backend.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RankedMatchPolicyTest {

    @Test
    void ratesFullTeamSeriesGamesAndMarkedGamesOutsideASeries() {
        Match seriesGame = new Match();
        seriesGame.setBalanceSeriesId(5L);
        assertThat(RankedMatchPolicy.affectsRating(seriesGame, 3)).isTrue();
        assertThat(RankedMatchPolicy.affectsRating(seriesGame, 2)).isFalse();
        assertThat(RankedMatchPolicy.affectsRating(seriesGame, null)).isFalse();

        // Outside a series only the mark from its first result counts.
        assertThat(RankedMatchPolicy.affectsRating(new Match(), 3)).isFalse();
        Match tournamentGame = new Match();
        tournamentGame.setSeriesId(7L);
        assertThat(RankedMatchPolicy.affectsRating(tournamentGame, 3)).isFalse();
    }

    @Test
    void marksSingleBalanceGamesAndManualEntriesButNoSeriesGame() {
        assertThat(RankedMatchPolicy.ratesOutsideSeries(new Match())).isTrue();
        Match manual = new Match();
        manual.setSource(MatchSource.MANUAL);
        assertThat(RankedMatchPolicy.ratesOutsideSeries(manual)).isTrue();

        Match seriesGame = new Match();
        seriesGame.setBalanceSeriesId(5L);
        assertThat(RankedMatchPolicy.ratesOutsideSeries(seriesGame)).isFalse();
        Match tournamentGame = new Match();
        tournamentGame.setSeriesId(7L);
        assertThat(RankedMatchPolicy.ratesOutsideSeries(tournamentGame)).isFalse();
    }

    @Test
    void keepsRatingAResultFromWhenMatchesOutsideASeriesWereRated() {
        Match earlier = new Match();
        earlier.setRatedOutsideSeries(true);

        assertThat(RankedMatchPolicy.affectsRating(earlier, 3)).isTrue();
        assertThat(RankedMatchPolicy.affectsRating(earlier, 2)).isFalse();
    }

    @Test
    void keepsFullTeamShapeAvailableForConfirmationEligibility() {
        assertThat(RankedMatchPolicy.hasRatedTeamSize(3)).isTrue();
        assertThat(RankedMatchPolicy.hasRatedTeamSize(2)).isFalse();
        assertThat(RankedMatchPolicy.hasRatedTeamSize(null)).isFalse();
    }
}
