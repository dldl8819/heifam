package com.balancify.backend.service;

import com.balancify.backend.domain.BalanceSeries;
import com.balancify.backend.domain.BalanceSeriesStatus;
import com.balancify.backend.domain.Match;
import com.balancify.backend.domain.MatchSeriesFormat;
import com.balancify.backend.domain.Player;
import com.balancify.backend.repository.BalanceSeriesRepository;
import com.balancify.backend.repository.GroupRepository;
import com.balancify.backend.repository.MatchParticipantRepository;
import com.balancify.backend.repository.MatchRepository;
import com.balancify.backend.repository.PlayerRepository;
import com.balancify.backend.service.exception.MatchConflictException;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps a multi-balance series in step with its games, as TournamentProgressService does for
 * tournaments: whenever a game is recorded, corrected or deleted, the series is counted again
 * from its matches. Every planned game is set up as a match when the series starts, so the races
 * people were given stay the ones played, but they are played in order: only the first game without
 * a result takes one, and its predictions open when its turn comes. Results are recorded through
 * the usual match result API by whoever may record ordinary matches.
 */
@Service
public class BalanceSeriesProgressService {

    private static final String TEAM_HOME = "HOME";
    private static final String TEAM_AWAY = "AWAY";

    private final BalanceSeriesRepository balanceSeriesRepository;
    private final MatchRepository matchRepository;
    private final MatchParticipantRepository matchParticipantRepository;
    private final PlayerRepository playerRepository;
    private final GroupRepository groupRepository;
    private final GroupMatchAdminService groupMatchAdminService;
    private final NotificationService notificationService;

    public BalanceSeriesProgressService(
        BalanceSeriesRepository balanceSeriesRepository,
        MatchRepository matchRepository,
        MatchParticipantRepository matchParticipantRepository,
        PlayerRepository playerRepository,
        GroupRepository groupRepository,
        GroupMatchAdminService groupMatchAdminService,
        NotificationService notificationService
    ) {
        this.balanceSeriesRepository = balanceSeriesRepository;
        this.matchRepository = matchRepository;
        this.matchParticipantRepository = matchParticipantRepository;
        this.playerRepository = playerRepository;
        this.groupRepository = groupRepository;
        this.groupMatchAdminService = groupMatchAdminService;
        this.notificationService = notificationService;
    }

    /**
     * Before a series game's result is recorded or changed. Games are recorded in order, as which
     * game decides the series, and so moves ratings, is counted from the ones before it; a winner
     * changes only on the latest recorded game.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkResultChange(Match match, boolean firstResult) {
        BalanceSeries series = lockSeries(match);
        if (series == null) {
            return;
        }
        if (firstResult) {
            requireEarlierResults(series, match);
        } else {
            requireNoLaterResult(series, match);
        }
    }

    /** Before a series game is deleted; a game still waiting for its result is simply set up again. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkDeletion(Match match) {
        BalanceSeries series = lockSeries(match);
        if (series == null || !hasResult(match)) {
            return;
        }
        requireNoLaterResult(series, match);
    }

    /**
     * Whether a series game's result, with this winner, moves ratings (BalanceSeriesRatingPolicy):
     * in a series that moves them once, only the game that decides it does. Called after
     * {@link #checkResultChange}, which holds the series.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean ratesGame(Match match, String winnerTeam) {
        if (match == null || match.getBalanceSeriesId() == null) {
            return true;
        }
        BalanceSeries series = balanceSeriesRepository.findById(match.getBalanceSeriesId()).orElse(null);
        if (series == null || !series.isMmrBySeries()) {
            return true;
        }
        return BalanceSeriesRatingPolicy.ratesGame(
            series,
            matchRepository.findByBalanceSeriesIdOrderBySeriesGameNumberAsc(series.getId()),
            match,
            winnerTeam
        );
    }

    /** Recounts the series of a recorded, corrected or deleted game and keeps its planned games ready. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sync(Long balanceSeriesId) {
        sync(balanceSeriesId, null);
    }

    /**
     * As {@link #sync(Long)}, for a result just entered: the next game is whoever entered it's to
     * see through. Without one, it keeps the one named when it was set up.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sync(Long balanceSeriesId, String actorEmail) {
        if (balanceSeriesId == null) {
            return;
        }
        BalanceSeries series = balanceSeriesRepository.findByIdForUpdate(balanceSeriesId).orElse(null);
        if (series == null || series.getStatus() == BalanceSeriesStatus.CANCELLED) {
            return;
        }
        syncSeries(series, matchRepository.findByBalanceSeriesIdOrderBySeriesGameNumberAsc(series.getId()), actorEmail);
    }

    /** Sets up every planned game of a series just saved, by the member who started it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void open(BalanceSeries series, String actorEmail) {
        syncSeries(series, List.of(), actorEmail);
    }

    /** Removes the games of a cancelled series that were set up but never played. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void removeUnplayedGames(BalanceSeries series) {
        deleteUnplayed(matchRepository.findByBalanceSeriesIdOrderBySeriesGameNumberAsc(series.getId()).stream()
            .filter(game -> !hasResult(game))
            .toList());
    }

    private void syncSeries(BalanceSeries series, List<Match> games, String actorEmail) {
        List<Match> recorded = games.stream().filter(this::hasResult).toList();
        int homeWins = (int) recorded.stream().filter(game -> TEAM_HOME.equals(game.getWinningTeam())).count();
        int awayWins = recorded.size() - homeWins;
        series.setHomeWins(homeWins);
        series.setAwayWins(awayWins);
        List<Match> unplayed = games.stream().filter(game -> !hasResult(game)).toList();

        // The format only sets which races the games are played with; every series is best of three.
        if (TournamentSeriesPlanner.isDecidedAtTwoWins(homeWins, awayWins, recorded.size())) {
            series.setStatus(BalanceSeriesStatus.COMPLETED);
            series.setWinnerTeam(homeWins > awayWins ? TEAM_HOME : TEAM_AWAY);
            if (series.getFinishedAt() == null) {
                series.setFinishedAt(OffsetDateTime.now());
            }
            deleteUnplayed(unplayed);
            return;
        }

        series.setStatus(BalanceSeriesStatus.IN_PROGRESS);
        series.setWinnerTeam(null);
        series.setFinishedAt(null);
        // The first game without a result is the one to play; the games after it wait for it. A
        // game missing here (a new series, or one deleted with its result) is set up again.
        List<String> compositions = null;
        boolean turnTaken = false;
        for (int number = 1; number <= series.plannedCompositions().size(); number++) {
            Match game = gameOf(games, number);
            if (game != null && hasResult(game)) {
                continue;
            }
            boolean ready = !turnTaken;
            turnTaken = true;
            if (game == null) {
                compositions = compositions == null ? playableCompositions(series) : compositions;
                createGame(series, number, compositions.get(number - 1), creatorFor(games, number, actorEmail), ready);
            } else if (ready && game.getSeriesReadyAt() == null) {
                openGame(series, game, actorEmail);
            }
        }
    }

    /** The turn of a game set up earlier has come: it is played from now, and can be predicted from now. */
    private void openGame(BalanceSeries series, Match game, String actorEmail) {
        OffsetDateTime now = OffsetDateTime.now();
        game.setSeriesReadyAt(now);
        game.setPlayedAt(now);
        if (actorEmail != null && !actorEmail.isBlank()) {
            game.setCreatedByEmail(actorEmail.trim().toLowerCase(Locale.ROOT));
        }
        notificationService.publishPredictionsOpen(series.getGroupId(), game.getId(), series.getTeamSize());
    }

    // Whoever acted, or else whoever the game before it (or any game) is down to.
    private String creatorFor(List<Match> games, int number, String actorEmail) {
        if (actorEmail != null && !actorEmail.isBlank()) {
            return actorEmail;
        }
        return games.stream()
            .filter(game -> game.getCreatedByEmail() != null)
            .min(Comparator.comparing((Match game) -> gameNumber(game) > number)
                .thenComparing(game -> Math.abs(gameNumber(game) - number)))
            .map(Match::getCreatedByEmail)
            .orElse(null);
    }

    // A race edited after the series was planned can rule a composition out; a shared one is played instead.
    // Random games are played as drawn whatever the players can play: the closest assignment hands
    // out the races (GroupMatchAdminService), and the result can say who played what.
    private List<String> playableCompositions(BalanceSeries series) {
        if (isRandom(series)) {
            return series.plannedCompositions();
        }
        Map<Long, Player> players = new HashMap<>();
        playerRepository.findAllById(series.getPlayerIds()).forEach(player -> players.put(player.getId(), player));
        List<String> home = capabilities(series.homePlayerIds(), players);
        List<String> away = capabilities(series.awayPlayerIds(), players);
        return series.plannedCompositions().stream()
            .map(composition -> {
                if (TournamentSeriesPlanner.canPlay(home, composition) && TournamentSeriesPlanner.canPlay(away, composition)) {
                    return composition;
                }
                List<String> shared = TournamentSeriesPlanner.sharedCompositions(home, away);
                return shared.isEmpty() ? composition : shared.getFirst();
            })
            .toList();
    }

    private void createGame(
        BalanceSeries series,
        int gameNumber,
        String composition,
        String createdByEmail,
        boolean ready
    ) {
        groupMatchAdminService.createBalanceSeriesGameMatch(
            series.getGroupId(),
            series.homePlayerIds(),
            series.awayPlayerIds(),
            series.getTeamSize(),
            composition,
            series.getId(),
            gameNumber,
            createdByEmail,
            isRandom(series),
            ready
        );
    }

    private boolean isRandom(BalanceSeries series) {
        return series.getFormat() == MatchSeriesFormat.RANDOM_THREE;
    }

    private void requireEarlierResults(BalanceSeries series, Match match) {
        int number = gameNumber(match);
        List<Match> games = matchRepository.findByBalanceSeriesIdOrderBySeriesGameNumberAsc(series.getId());
        for (int earlier = 1; earlier < number; earlier++) {
            Match game = gameOf(games, earlier);
            if (game == null || !hasResult(game)) {
                throw new MatchConflictException(earlier + "판 결과를 먼저 입력해 주세요. 시리즈는 앞 판부터 차례로 저장합니다.");
            }
        }
    }

    private void requireNoLaterResult(BalanceSeries series, Match match) {
        int number = gameNumber(match);
        boolean laterGameRecorded = matchRepository.findByBalanceSeriesIdOrderBySeriesGameNumberAsc(series.getId()).stream()
            .anyMatch(game -> !Objects.equals(game.getId(), match.getId()) && gameNumber(game) > number && hasResult(game));
        if (laterGameRecorded) {
            throw new MatchConflictException("이 시리즈는 다음 판 결과가 있어 이 판을 바꿀 수 없습니다. 마지막 판부터 고쳐 주세요.");
        }
    }

    private BalanceSeries lockSeries(Match match) {
        if (match == null || match.getBalanceSeriesId() == null) {
            return null;
        }
        BalanceSeries series = balanceSeriesRepository.findByIdForUpdate(match.getBalanceSeriesId()).orElse(null);
        if (series == null || series.getStatus() == BalanceSeriesStatus.CANCELLED) {
            return null;
        }
        // Taken before any player row is touched, as match creation and race edits do, so a result
        // here and one of those never wait on each other in a circle.
        groupRepository.findByIdForUpdate(series.getGroupId());
        return series;
    }

    private void deleteUnplayed(List<Match> unplayed) {
        if (unplayed.isEmpty()) {
            return;
        }
        for (Match game : unplayed) {
            if (game.getSeriesReadyAt() != null) {
                notificationService.removePredictionsOpen(game.getId());
            }
            matchParticipantRepository.deleteByMatch_Id(game.getId());
            matchRepository.delete(game);
        }
        // A new game may take the same series game number right after this.
        matchRepository.flush();
    }

    private List<String> capabilities(List<Long> playerIds, Map<Long, Player> players) {
        return playerIds.stream()
            .map(playerId -> {
                Player player = players.get(playerId);
                return TournamentSeriesPlanner.capabilityOf(player == null ? null : player.getRace());
            })
            .toList();
    }

    private boolean hasResult(Match game) {
        return game.getWinningTeam() != null;
    }

    private Match gameOf(List<Match> games, int number) {
        return games.stream().filter(game -> gameNumber(game) == number).findFirst().orElse(null);
    }

    private int gameNumber(Match game) {
        return game.getSeriesGameNumber() == null ? 0 : game.getSeriesGameNumber();
    }
}
