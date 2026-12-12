package com.balancify.backend.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RankedMatchPolicyTest {

    @Test
    void ratesOnlyFullTeamGamesInMultiBalanceSeries() {
        assertThat(RankedMatchPolicy.affectsRating(3, true)).isTrue();
        assertThat(RankedMatchPolicy.affectsRating(2, true)).isFalse();
        assertThat(RankedMatchPolicy.affectsRating(3, false)).isFalse();
        assertThat(RankedMatchPolicy.affectsRating(null, true)).isFalse();
    }

    @Test
    void keepsFullTeamShapeAvailableForConfirmationEligibility() {
        assertThat(RankedMatchPolicy.hasRatedTeamSize(3)).isTrue();
        assertThat(RankedMatchPolicy.hasRatedTeamSize(2)).isFalse();
        assertThat(RankedMatchPolicy.hasRatedTeamSize(null)).isFalse();
    }
}
