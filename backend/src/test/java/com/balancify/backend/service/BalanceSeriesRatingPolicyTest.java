package com.balancify.backend.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.balancify.backend.domain.BalanceSeries;
import com.balancify.backend.domain.BalanceSeriesStatus;
import com.balancify.backend.domain.Match;
import java.util.List;
import org.junit.jupiter.api.Test;

class BalanceSeriesRatingPolicyTest {

    @Test
    void movesRatingsOnlyWithTheGameThatGivesATeamItsSecondWin() {
        BalanceSeries series = series(true, BalanceSeriesStatus.IN_PROGRESS);
        Match first = game(1L, 1, null);

        // Game 1 never decides a series.
        assertThat(BalanceSeriesRatingPolicy.ratesGame(series, List.of(first), first, "HOME")).isFalse();

        first.setWinningTeam("HOME");
        Match second = game(2L, 2, null);
        // 2-0 decides it; 1-1 does not.
        assertThat(BalanceSeriesRatingPolicy.ratesGame(series, List.of(first, second), second, "HOME")).isTrue();
        assertThat(BalanceSeriesRatingPolicy.ratesGame(series, List.of(first, second), second, "AWAY")).isFalse();

        second.setWinningTeam("AWAY");
        Match third = game(3L, 3, null);
        // Game 3 after 1-1 decides it, whoever wins.
        assertThat(BalanceSeriesRatingPolicy.ratesGame(series, List.of(first, second, third), third, "HOME")).isTrue();
        assertThat(BalanceSeriesRatingPolicy.ratesGame(series, List.of(first, second, third), third, "AWAY")).isTrue();
    }

    @Test
    void reconsidersTheLatestGameWhenItsWinnerChanges() {
        BalanceSeries series = series(true, BalanceSeriesStatus.COMPLETED);
        Match first = game(1L, 1, "HOME");
        Match second = game(2L, 2, "HOME");

        // Game 2 decided the series at 2-0; changed to AWAY it leaves the series at 1-1 and stops moving ratings.
        assertThat(BalanceSeriesRatingPolicy.ratesGame(series, List.of(first, second), second, "HOME")).isTrue();
        assertThat(BalanceSeriesRatingPolicy.ratesGame(series, List.of(first, second), second, "AWAY")).isFalse();
    }

    @Test
    void leavesRatingsAloneInACancelledSeriesAndRatesEveryGameOfAnOlderOne() {
        Match first = game(1L, 1, "HOME");
        Match second = game(2L, 2, null);

        assertThat(BalanceSeriesRatingPolicy.ratesGame(series(true, BalanceSeriesStatus.CANCELLED), List.of(first, second), second, "HOME"))
            .isFalse();
        BalanceSeries older = series(false, BalanceSeriesStatus.IN_PROGRESS);
        assertThat(BalanceSeriesRatingPolicy.ratesGame(older, List.of(first, second), first, "HOME")).isTrue();
        assertThat(BalanceSeriesRatingPolicy.ratesGame(older, List.of(first, second), second, "AWAY")).isTrue();
    }

    @Test
    void namesTheGamesARecalculationLeavesAlone() {
        List<Match> twoToOne = List.of(game(13L, 3, "HOME"), game(11L, 1, "HOME"), game(12L, 2, "AWAY"));
        List<Match> twoToNil = List.of(game(21L, 1, "AWAY"), game(22L, 2, "AWAY"));

        assertThat(BalanceSeriesRatingPolicy.unratedGameIds(series(true, BalanceSeriesStatus.COMPLETED), twoToOne))
            .containsExactlyInAnyOrder(11L, 12L);
        assertThat(BalanceSeriesRatingPolicy.unratedGameIds(series(true, BalanceSeriesStatus.COMPLETED), twoToNil))
            .containsExactly(21L);
        assertThat(BalanceSeriesRatingPolicy.unratedGameIds(series(true, BalanceSeriesStatus.CANCELLED), List.of(game(31L, 1, "HOME"))))
            .containsExactly(31L);
        assertThat(BalanceSeriesRatingPolicy.unratedGameIds(series(false, BalanceSeriesStatus.COMPLETED), twoToOne)).isEmpty();
    }

    private BalanceSeries series(boolean mmrBySeries, BalanceSeriesStatus status) {
        BalanceSeries series = new BalanceSeries();
        series.setMmrBySeries(mmrBySeries);
        series.setStatus(status);
        return series;
    }

    private Match game(Long id, int number, String winner) {
        Match game = new Match();
        game.setId(id);
        game.setBalanceSeriesId(5L);
        game.setSeriesGameNumber(number);
        game.setWinningTeam(winner);
        return game;
    }
}
