package com.balancify.backend.service;

import com.balancify.backend.domain.BalanceSeries;
import com.balancify.backend.domain.BalanceSeriesStatus;
import com.balancify.backend.domain.Match;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Which games of a multi-balance series move ratings. A series that moves them once
 * (BalanceSeries.mmrBySeries, every series started since V88) does so only with the game that gives
 * a team its second win, by that game's usual amount: the team that wins the series takes one
 * game's worth and the other team gives it. Its other games, and every game of a cancelled series,
 * keep their winner (results, wins and losses) with no rating change. Older series move ratings with
 * every game.
 *
 * Results are entered in game order and only the latest recorded game of a series can be changed or
 * deleted (BalanceSeriesProgressService), so the deciding game is always the one whose result is
 * entered, changed or taken back last, and the usual roll-back of a game's own change keeps ratings right.
 */
final class BalanceSeriesRatingPolicy {

    private static final String TEAM_HOME = "HOME";

    private BalanceSeriesRatingPolicy() {
    }

    /** Whether a game's result, with this winner, moves ratings; games are the series' matches. */
    static boolean ratesGame(BalanceSeries series, List<Match> games, Match game, String winnerTeam) {
        if (series == null || !series.isMmrBySeries()) {
            return true;
        }
        if (series.getStatus() == BalanceSeriesStatus.CANCELLED) {
            return false;
        }
        int number = gameNumber(game);
        List<Match> before = games.stream()
            .filter(other -> !Objects.equals(other.getId(), game.getId()))
            .filter(other -> other.getWinningTeam() != null && gameNumber(other) < number)
            .toList();
        int homeWins = homeWins(before);
        int awayWins = before.size() - homeWins;
        if (TournamentSeriesPlanner.isDecidedAtTwoWins(homeWins, awayWins, before.size())) {
            return false;
        }
        if (TEAM_HOME.equals(winnerTeam)) {
            homeWins++;
        } else {
            awayWins++;
        }
        return TournamentSeriesPlanner.isDecidedAtTwoWins(homeWins, awayWins, before.size() + 1);
    }

    /** The recorded games of a series that leave ratings as they are, for a full recalculation. */
    static Set<Long> unratedGameIds(BalanceSeries series, List<Match> recordedGames) {
        if (series == null || !series.isMmrBySeries()) {
            return Set.of();
        }
        List<Match> ordered = recordedGames.stream()
            .filter(game -> game.getWinningTeam() != null)
            .sorted(Comparator.comparingInt(BalanceSeriesRatingPolicy::gameNumber))
            .toList();
        Set<Long> unrated = new LinkedHashSet<>();
        ordered.forEach(game -> unrated.add(game.getId()));
        if (series.getStatus() == BalanceSeriesStatus.CANCELLED) {
            return unrated;
        }
        int homeWins = 0;
        int played = 0;
        for (Match game : ordered) {
            played++;
            if (TEAM_HOME.equals(game.getWinningTeam())) {
                homeWins++;
            }
            if (TournamentSeriesPlanner.isDecidedAtTwoWins(homeWins, played - homeWins, played)) {
                unrated.remove(game.getId());
                break;
            }
        }
        return unrated;
    }

    private static int homeWins(List<Match> games) {
        return (int) games.stream().filter(game -> TEAM_HOME.equals(game.getWinningTeam())).count();
    }

    private static int gameNumber(Match game) {
        return game.getSeriesGameNumber() == null ? 0 : game.getSeriesGameNumber();
    }
}
