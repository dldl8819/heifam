package com.balancify.backend.service;

import com.balancify.backend.api.series.dto.BalanceSeriesLineupRequest;
import com.balancify.backend.api.series.dto.BalanceSeriesListResponse;
import com.balancify.backend.api.series.dto.BalanceSeriesResponse;
import com.balancify.backend.domain.BalanceSeries;
import com.balancify.backend.domain.BalanceSeriesStatus;
import com.balancify.backend.domain.Match;
import com.balancify.backend.domain.MatchParticipant;
import com.balancify.backend.domain.MatchSeriesFormat;
import com.balancify.backend.domain.Player;
import com.balancify.backend.repository.BalanceSeriesRepository;
import com.balancify.backend.repository.GroupRepository;
import com.balancify.backend.repository.MatchParticipantRepository;
import com.balancify.backend.repository.MatchRepository;
import com.balancify.backend.repository.PlayerRepository;
import com.balancify.backend.service.exception.MatchConflictException;
import com.balancify.backend.service.exception.MatchEditForbiddenException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.random.RandomGenerator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Starts, shows and cancels the series played after a multi-balance: the two teams of a match
 * stay together for PPP, PPT and PPZ when both can field Terran or Zerg, otherwise for PPP best
 * of three (TournamentSeriesPlanner); a 3:3 match may instead play two games drawn at random out
 * of PPT, PPZ and PTZ with PPP first or second. BalanceSeriesProgressService moves each series along.
 */
@Service
public class BalanceSeriesService {

    static final int MAX_SERIES_PER_START = 6;
    // Finished series stay on the board this long after they started, so the last scores can be read.
    static final Duration BOARD_WINDOW = Duration.ofHours(12);

    private final GroupRepository groupRepository;
    private final PlayerRepository playerRepository;
    private final BalanceSeriesRepository balanceSeriesRepository;
    private final MatchRepository matchRepository;
    private final MatchParticipantRepository matchParticipantRepository;
    private final BalanceSeriesProgressService balanceSeriesProgressService;
    private final OperationAuditLogService operationAuditLogService;
    private final AccessControlService accessControlService;
    private final Clock clock;
    private final RandomGenerator random;

    @Autowired
    public BalanceSeriesService(
        GroupRepository groupRepository,
        PlayerRepository playerRepository,
        BalanceSeriesRepository balanceSeriesRepository,
        MatchRepository matchRepository,
        MatchParticipantRepository matchParticipantRepository,
        BalanceSeriesProgressService balanceSeriesProgressService,
        OperationAuditLogService operationAuditLogService,
        AccessControlService accessControlService
    ) {
        this(
            groupRepository,
            playerRepository,
            balanceSeriesRepository,
            matchRepository,
            matchParticipantRepository,
            balanceSeriesProgressService,
            operationAuditLogService,
            accessControlService,
            Clock.systemUTC(),
            new SecureRandom()
        );
    }

    BalanceSeriesService(
        GroupRepository groupRepository,
        PlayerRepository playerRepository,
        BalanceSeriesRepository balanceSeriesRepository,
        MatchRepository matchRepository,
        MatchParticipantRepository matchParticipantRepository,
        BalanceSeriesProgressService balanceSeriesProgressService,
        OperationAuditLogService operationAuditLogService,
        AccessControlService accessControlService,
        Clock clock,
        RandomGenerator random
    ) {
        this.groupRepository = groupRepository;
        this.playerRepository = playerRepository;
        this.balanceSeriesRepository = balanceSeriesRepository;
        this.matchRepository = matchRepository;
        this.matchParticipantRepository = matchParticipantRepository;
        this.balanceSeriesProgressService = balanceSeriesProgressService;
        this.operationAuditLogService = operationAuditLogService;
        this.accessControlService = accessControlService;
        this.clock = clock;
        this.random = random;
    }

    /**
     * One series per lineup. A player already in a running series cannot start another, except
     * that a lineup made again takes the place of its maker's own earlier series that share a
     * player with it and have no result yet. That lineup was made over and is not played; left
     * running, it kept the new lineup's players out and took the results of the games they played.
     */
    @Transactional
    public BalanceSeriesListResponse start(
        Long groupId,
        List<BalanceSeriesLineupRequest> lineups,
        String actorEmail,
        String actorNickname,
        boolean showMmr
    ) {
        List<Lineup> normalized = normalizeLineups(lineups);
        Set<Long> allIds = new LinkedHashSet<>();
        normalized.forEach(lineup -> {
            allIds.addAll(lineup.home());
            allIds.addAll(lineup.away());
        });

        groupRepository.findByIdForUpdate(groupId)
            .orElseThrow(() -> new NoSuchElementException("Group not found: " + groupId));
        List<BalanceSeries> replaced = replaceableSeries(groupId, allIds, actorEmail);
        Map<Long, Player> players = new HashMap<>();
        playerRepository.findByGroup_IdAndIdIn(groupId, new ArrayList<>(allIds)).stream()
            .filter(PlayerRosterPolicy::isOnRoster)
            .forEach(player -> players.put(player.getId(), player));
        if (players.size() != allIds.size()) {
            throw new IllegalArgumentException("그룹에 없는 선수가 있습니다.");
        }
        // Every game of a series needs its result, which a player whose tier is still to be set holds up.
        List<String> unassigned = UnassignedPlayerPolicy.unassignedNicknames(players.values());
        if (!unassigned.isEmpty()) {
            throw new MatchConflictException(UnassignedPlayerPolicy.message(unassigned));
        }

        // Cancelled once nothing else stops the start, so a refused start leaves them running.
        replaced.forEach(series -> cancelSeries(series, groupId, actorEmail, actorNickname));
        for (int index = 0; index < normalized.size(); index++) {
            Lineup lineup = normalized.get(index);
            // Random games are drawn here, once, and stored with the series: what the players can play does not count.
            TournamentSeriesPlanner.SeriesPlan plan = lineup.format() == MatchSeriesFormat.RANDOM_THREE
                ? TournamentSeriesPlanner.randomPlan(lineup.home().size(), random)
                : TournamentSeriesPlanner.plan(
                    capabilities(lineup.home(), players),
                    capabilities(lineup.away(), players),
                    lineup.format()
                );
            BalanceSeries series = new BalanceSeries();
            series.setGroupId(groupId);
            series.setTeamSize(lineup.home().size());
            // Lineups come in the multi-balance's match order.
            series.setMatchNumber(index + 1);
            List<Long> playerIds = new ArrayList<>(lineup.home());
            playerIds.addAll(lineup.away());
            series.setPlayerIds(playerIds);
            series.setFormat(plan.format());
            series.setGameCompositions(String.join(",", plan.compositions()));
            // Only the game that decides the series moves ratings (BalanceSeriesRatingPolicy).
            series.setMmrBySeries(true);
            balanceSeriesProgressService.open(balanceSeriesRepository.save(series), actorEmail);
        }

        operationAuditLogService.recordBalanceSeriesStarted(actorEmail, actorNickname, groupId, normalized.size());
        return new BalanceSeriesListResponse(
            list(groupId, actorEmail, showMmr).series(),
            replaced.stream().map(BalanceSeries::getId).toList()
        );
    }

    /**
     * The running series that share a player with the new lineups, all of them the actor's own
     * and without a result; any other one keeps its players and refuses the start. Read under the
     * group lock, which every start takes first, so no series joins them before the new ones are saved.
     */
    private List<BalanceSeries> replaceableSeries(Long groupId, Set<Long> playerIds, String actorEmail) {
        List<BalanceSeries> replaceable = new ArrayList<>();
        for (Long seriesId : balanceSeriesRepository.findIdsByGroupIdAndStatusWithAnyPlayer(
            groupId,
            BalanceSeriesStatus.IN_PROGRESS,
            playerIds
        )) {
            // Locked as a cancel locks it. A result being entered for it meanwhile holds the series
            // and waits for the group: the database ends one of the two as a lock conflict (409).
            BalanceSeries series = balanceSeriesRepository.findByIdForUpdate(seriesId)
                .orElseThrow(() -> new NoSuchElementException("Series not found: " + seriesId));
            if (series.getStatus() != BalanceSeriesStatus.IN_PROGRESS
                || !startedWithoutResult(matchRepository.findByBalanceSeriesIdOrderBySeriesGameNumberAsc(seriesId), actorEmail)) {
                throw new MatchConflictException("진행 중인 시리즈에 들어 있는 선수가 있습니다. 그 시리즈를 끝내거나 취소한 뒤 시작해 주세요.");
            }
            replaceable.add(series);
        }
        return replaceable;
    }

    /** Running series, and those that finished after starting within the board window. */
    @Transactional(readOnly = true)
    public BalanceSeriesListResponse list(Long groupId, String viewerEmail, boolean showMmr) {
        OffsetDateTime since = OffsetDateTime.now(clock).minus(BOARD_WINDOW);
        return new BalanceSeriesListResponse(
            toResponses(balanceSeriesRepository.findRecentForBoard(groupId, since), viewerEmail, showMmr)
        );
    }

    /**
     * Admins cancel any running series; whoever started one takes it back while no game of it has a
     * result, as a wrong line-up starts the moment it is made. Games already played stay as
     * ordinary matches; a game set up but not played is removed.
     */
    @Transactional
    public BalanceSeriesListResponse cancel(
        Long groupId,
        Long seriesId,
        String actorEmail,
        String actorNickname,
        boolean showMmr
    ) {
        balanceSeriesRepository.findByIdAndGroupId(seriesId, groupId)
            .orElseThrow(() -> new NoSuchElementException("Series not found: " + seriesId));
        BalanceSeries series = balanceSeriesRepository.findByIdForUpdate(seriesId)
            .orElseThrow(() -> new NoSuchElementException("Series not found: " + seriesId));
        if (series.getStatus() != BalanceSeriesStatus.IN_PROGRESS) {
            throw new MatchConflictException("진행 중인 시리즈만 취소할 수 있습니다.");
        }
        if (!accessControlService.isAdminEmail(actorEmail)
            && !startedWithoutResult(matchRepository.findByBalanceSeriesIdOrderBySeriesGameNumberAsc(seriesId), actorEmail)) {
            throw new MatchEditForbiddenException("시리즈를 시작한 사람은 첫 결과를 넣기 전까지만 취소할 수 있습니다. 그 뒤에는 운영진에게 부탁해 주세요.");
        }
        cancelSeries(series, groupId, actorEmail, actorNickname);
        return list(groupId, actorEmail, showMmr);
    }

    private void cancelSeries(BalanceSeries series, Long groupId, String actorEmail, String actorNickname) {
        series.setStatus(BalanceSeriesStatus.CANCELLED);
        series.setFinishedAt(OffsetDateTime.now(clock));
        balanceSeriesProgressService.removeUnplayedGames(series);
        operationAuditLogService.recordBalanceSeriesCancelled(actorEmail, actorNickname, series.getId(), groupId);
    }

    // Game 1 keeps the email of whoever started the series until it has a result.
    private boolean startedWithoutResult(List<Match> games, String email) {
        String viewer = normalizeEmail(email);
        return !viewer.isEmpty()
            && !games.isEmpty()
            && games.stream().allMatch(game -> game.getWinningTeam() == null)
            && viewer.equals(normalizeEmail(games.getFirst().getCreatedByEmail()));
    }

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private List<Lineup> normalizeLineups(List<BalanceSeriesLineupRequest> lineups) {
        if (lineups == null || lineups.isEmpty()) {
            throw new IllegalArgumentException("시작할 경기를 골라 주세요.");
        }
        if (lineups.size() > MAX_SERIES_PER_START) {
            throw new IllegalArgumentException("한 번에 " + MAX_SERIES_PER_START + "개까지 시작할 수 있습니다.");
        }
        Set<Long> seen = new HashSet<>();
        List<Lineup> normalized = new ArrayList<>();
        for (BalanceSeriesLineupRequest lineup : lineups) {
            if (lineup == null) {
                throw new IllegalArgumentException("경기 구성이 비어 있습니다.");
            }
            List<Long> home = playerIds(lineup.homePlayerIds(), seen);
            List<Long> away = playerIds(lineup.awayPlayerIds(), seen);
            if (home.size() != away.size() || home.size() < 2 || home.size() > 3) {
                throw new IllegalArgumentException("시리즈는 2:2나 3:3으로만 할 수 있습니다.");
            }
            normalized.add(new Lineup(home, away, format(lineup.format())));
        }
        return normalized;
    }

    private MatchSeriesFormat format(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return MatchSeriesFormat.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("지원하지 않는 시리즈 방식입니다.");
        }
    }

    private List<Long> playerIds(List<Long> ids, Set<Long> seen) {
        if (ids == null) {
            return List.of();
        }
        List<Long> normalized = new ArrayList<>();
        for (Long id : ids) {
            if (id == null || id <= 0) {
                throw new IllegalArgumentException("Player ID must be a positive number");
            }
            if (!seen.add(id)) {
                throw new IllegalArgumentException("한 선수가 두 자리에 들어 있습니다.");
            }
            normalized.add(id);
        }
        return normalized;
    }

    private List<BalanceSeriesResponse> toResponses(List<BalanceSeries> seriesList, String viewerEmail, boolean showMmr) {
        if (seriesList.isEmpty()) {
            return List.of();
        }
        Map<Long, List<Match>> gamesBySeries = new HashMap<>();
        List<Long> seriesIds = seriesList.stream().map(BalanceSeries::getId).toList();
        for (Match game : matchRepository.findByBalanceSeriesIdInOrderBySeriesGameNumberAsc(seriesIds)) {
            gamesBySeries.computeIfAbsent(game.getBalanceSeriesId(), ignored -> new ArrayList<>()).add(game);
        }
        // Games whose turn has not come show the planned races, so their players are not read: the
        // page asks again and again while a series runs.
        List<Long> gameIds = gamesBySeries.values().stream()
            .flatMap(games -> {
                Match next = SeriesGameViews.nextGame(games);
                return games.stream().filter(game -> game == next || game.getWinningTeam() != null);
            })
            .map(Match::getId)
            .toList();
        Map<Long, Map<Long, MatchParticipant>> participantsByGame = new HashMap<>();
        if (!gameIds.isEmpty()) {
            for (MatchParticipant participant : matchParticipantRepository.findByMatchIdInWithPlayerAndMatch(gameIds)) {
                if (participant.getPlayer() == null) {
                    continue;
                }
                participantsByGame
                    .computeIfAbsent(participant.getMatch().getId(), ignored -> new HashMap<>())
                    .put(participant.getPlayer().getId(), participant);
            }
        }
        Set<Long> playerIds = new LinkedHashSet<>();
        seriesList.forEach(series -> playerIds.addAll(series.getPlayerIds()));
        Map<Long, Player> players = new HashMap<>();
        playerRepository.findAllById(playerIds).forEach(player -> players.put(player.getId(), player));
        // Whom each series is waiting on goes out by nickname; emails stay on the server.
        Map<Long, String> creatorEmails = new HashMap<>();
        gamesBySeries.forEach((seriesId, games) -> {
            String email = currentCreatorEmail(games);
            if (email != null) {
                creatorEmails.put(seriesId, email);
            }
        });
        Map<String, String> nicknames = creatorEmails.isEmpty()
            ? Map.of()
            : accessControlService.resolveDisplayNicknames(List.copyOf(new LinkedHashSet<>(creatorEmails.values())));

        return seriesList.stream()
            .map(series -> new BalanceSeriesResponse(
                series.getId(),
                series.getMatchNumber(),
                series.getMatchNumber() == null ? null : series.getMatchNumber() * 2 - 1,
                series.getMatchNumber() == null ? null : series.getMatchNumber() * 2,
                series.getStatus().name(),
                series.getFormat().name(),
                series.getTeamSize(),
                series.getHomeWins(),
                series.getAwayWins(),
                series.getWinnerTeam(),
                series.getCreatedAt(),
                series.getFinishedAt(),
                series.homePlayerIds().stream().map(id -> SeriesGameViews.playerResponse(players.get(id), showMmr)).toList(),
                series.awayPlayerIds().stream().map(id -> SeriesGameViews.playerResponse(players.get(id), showMmr)).toList(),
                SeriesGameViews.games(
                    series.plannedCompositions(),
                    gamesBySeries.getOrDefault(series.getId(), List.of()),
                    series.homePlayerIds(),
                    series.awayPlayerIds(),
                    series.getStatus() != BalanceSeriesStatus.IN_PROGRESS,
                    series.getFormat() == MatchSeriesFormat.RANDOM_THREE,
                    participantsByGame,
                    players
                ),
                // Nobody to name when a cancel removed the games between the two reads above.
                creatorEmails.containsKey(series.getId()) ? nicknames.get(creatorEmails.get(series.getId())) : null,
                series.getStatus() == BalanceSeriesStatus.IN_PROGRESS
                    && startedWithoutResult(gamesBySeries.getOrDefault(series.getId(), List.of()), viewerEmail)
            ))
            .toList();
    }

    // The game still to be played says whom the series waits on; with none left, the last game does.
    private String currentCreatorEmail(List<Match> games) {
        Match next = SeriesGameViews.nextGame(games);
        Match current = next != null || games.isEmpty() ? next : games.getLast();
        String email = current == null ? "" : normalizeEmail(current.getCreatedByEmail());
        return email.isEmpty() ? null : email;
    }

    private List<String> capabilities(List<Long> playerIds, Map<Long, Player> players) {
        return playerIds.stream()
            .map(id -> TournamentSeriesPlanner.capabilityOf(players.get(id).getRace()))
            .toList();
    }

    private record Lineup(List<Long> home, List<Long> away, MatchSeriesFormat format) {
    }
}
