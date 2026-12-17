package com.balancify.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.balancify.backend.api.series.dto.BalanceSeriesLineupRequest;
import com.balancify.backend.api.series.dto.BalanceSeriesListResponse;
import com.balancify.backend.api.series.dto.BalanceSeriesResponse;
import com.balancify.backend.api.tournament.dto.TournamentGameResponse;
import com.balancify.backend.domain.BalanceSeries;
import com.balancify.backend.domain.BalanceSeriesStatus;
import com.balancify.backend.domain.Group;
import com.balancify.backend.domain.Match;
import com.balancify.backend.domain.MatchSeriesFormat;
import com.balancify.backend.domain.MatchStatus;
import com.balancify.backend.domain.Player;
import com.balancify.backend.repository.BalanceSeriesRepository;
import com.balancify.backend.repository.GroupRepository;
import com.balancify.backend.repository.MatchParticipantRepository;
import com.balancify.backend.repository.MatchRepository;
import com.balancify.backend.repository.PlayerRepository;
import com.balancify.backend.service.exception.MatchConflictException;
import com.balancify.backend.service.exception.MatchEditForbiddenException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

// The repositories keep their rows in memory, so a series can be played through with the real progress service.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BalanceSeriesServiceTest {

    private static final String ADMIN = "admin@example.com";

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private PlayerRepository playerRepository;

    @Mock
    private BalanceSeriesRepository balanceSeriesRepository;

    @Mock
    private MatchRepository matchRepository;

    @Mock
    private MatchParticipantRepository matchParticipantRepository;

    @Mock
    private GroupMatchAdminService groupMatchAdminService;

    @Mock
    private OperationAuditLogService operationAuditLogService;

    @Mock
    private AccessControlService accessControlService;

    @Mock
    private NotificationService notificationService;

    private BalanceSeriesProgressService progress;
    private BalanceSeriesService service;
    private final Map<Long, Player> players = new HashMap<>();
    private final List<BalanceSeries> storedSeries = new ArrayList<>();
    private final List<Match> storedGames = new ArrayList<>();
    private long nextSeriesId = 100;
    private long nextMatchId = 1000;
    // The answers the next random draws get, in the order asked; 0 once used up.
    private final List<Integer> draws = new ArrayList<>();

    @BeforeEach
    void setUp() {
        progress = new BalanceSeriesProgressService(
            balanceSeriesRepository,
            matchRepository,
            matchParticipantRepository,
            playerRepository,
            groupRepository,
            groupMatchAdminService,
            notificationService
        );
        when(accessControlService.isAdminEmail(ADMIN)).thenReturn(true);
        service = new BalanceSeriesService(
            groupRepository,
            playerRepository,
            balanceSeriesRepository,
            matchRepository,
            matchParticipantRepository,
            progress,
            operationAuditLogService,
            accessControlService,
            Clock.fixed(Instant.parse("2026-10-04T12:00:00Z"), ZoneOffset.UTC),
            new RandomGenerator() {
                @Override
                public long nextLong() {
                    throw new UnsupportedOperationException();
                }

                @Override
                public int nextInt(int bound) {
                    return draws.isEmpty() ? 0 : draws.removeFirst();
                }
            }
        );
        Group group = new Group();
        group.setId(7L);
        when(groupRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(group));
        when(playerRepository.findByGroup_IdAndIdIn(eq(7L), anyList())).thenAnswer(invocation -> {
            List<Player> found = new ArrayList<>();
            for (Long id : invocation.<List<Long>>getArgument(1)) {
                if (players.containsKey(id)) {
                    found.add(players.get(id));
                }
            }
            return found;
        });
        when(playerRepository.findAllById(any())).thenAnswer(invocation -> {
            List<Player> found = new ArrayList<>();
            for (Long id : invocation.<Iterable<Long>>getArgument(0)) {
                if (players.containsKey(id)) {
                    found.add(players.get(id));
                }
            }
            return found;
        });
        when(balanceSeriesRepository.save(any(BalanceSeries.class))).thenAnswer(invocation -> {
            BalanceSeries series = invocation.getArgument(0);
            if (series.getId() == null) {
                ReflectionTestUtils.setField(series, "id", nextSeriesId++);
                storedSeries.add(series);
            }
            return series;
        });
        when(balanceSeriesRepository.findByIdForUpdate(any())).thenAnswer(invocation -> findSeries(invocation.getArgument(0)));
        when(balanceSeriesRepository.findByIdAndGroupId(any(), eq(7L)))
            .thenAnswer(invocation -> findSeries(invocation.getArgument(0)));
        when(balanceSeriesRepository.findRecentForBoard(eq(7L), any())).thenAnswer(invocation -> storedSeries.stream()
            .filter(series -> series.getStatus() != BalanceSeriesStatus.CANCELLED)
            .sorted(Comparator.comparing(BalanceSeries::getId).reversed())
            .toList());
        when(balanceSeriesRepository.findIdsByGroupIdAndStatusWithAnyPlayer(eq(7L), any(), any()))
            .thenAnswer(invocation -> {
                BalanceSeriesStatus status = invocation.getArgument(1);
                Collection<Long> playerIds = invocation.getArgument(2);
                return storedSeries.stream()
                    .filter(series -> series.getStatus() == status)
                    .filter(series -> series.getPlayerIds().stream().anyMatch(playerIds::contains))
                    .map(BalanceSeries::getId)
                    .sorted()
                    .toList();
            });
        when(matchRepository.findByBalanceSeriesIdOrderBySeriesGameNumberAsc(any())).thenAnswer(invocation ->
            gamesWhere(game -> Objects.equals(game.getBalanceSeriesId(), invocation.getArgument(0)))
        );
        when(matchRepository.findByBalanceSeriesIdInOrderBySeriesGameNumberAsc(any())).thenAnswer(invocation -> {
            Collection<Long> ids = invocation.getArgument(0);
            return gamesWhere(game -> ids.contains(game.getBalanceSeriesId()));
        });
        doAnswer(invocation -> storedGames.remove(invocation.<Match>getArgument(0)))
            .when(matchRepository).delete(any(Match.class));
        when(matchParticipantRepository.findByMatchIdInWithPlayerAndMatch(anyList())).thenReturn(List.of());
        when(groupMatchAdminService.createBalanceSeriesGameMatch(eq(7L), anyList(), anyList(), anyInt(), any(), any(), anyInt(), any(), anyBoolean(), anyBoolean()))
            .thenAnswer(invocation -> {
                Match game = new Match();
                game.setId(nextMatchId++);
                game.setStatus(MatchStatus.CONFIRMED);
                game.setTeamSize(invocation.getArgument(3));
                game.setRaceComposition(invocation.getArgument(4));
                game.setBalanceSeriesId(invocation.getArgument(5));
                game.setSeriesGameNumber(invocation.getArgument(6));
                game.setCreatedByEmail(invocation.getArgument(7));
                if (invocation.<Boolean>getArgument(9)) {
                    game.setSeriesReadyAt(OffsetDateTime.now());
                }
                storedGames.add(game);
                return game;
            });
    }

    @Test
    void startsOneSeriesPerMatchWithItsThreeGamesAndTheFirstOneToPlay() {
        BalanceSeriesListResponse response = service.start(
            7L,
            List.of(lineup(1, "P", "P", "P", "P", "P", "P"), lineup(2, "PT", "PZ", "P", "PTZ", "P", "P")),
            ADMIN,
            "Ops",
            false
        );

        assertThat(storedSeries).extracting(BalanceSeries::getFormat)
            .containsExactly(MatchSeriesFormat.BEST_OF_THREE, MatchSeriesFormat.MIXED_THREE);
        assertThat(storedSeries).extracting(BalanceSeries::getGameCompositions)
            .containsExactly("PPP,PPP,PPP", "PPP,PPT,PPZ");
        // Series started now move ratings once, with the game that decides them.
        assertThat(storedSeries).extracting(BalanceSeries::isMmrBySeries).containsOnly(true);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PPP", 100L, 1, ADMIN, false, true);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PPP", 100L, 2, ADMIN, false, false);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PPP", 100L, 3, ADMIN, false, false);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(21L, 22L, 23L), List.of(24L, 25L, 26L), 3, "PPP", 101L, 1, ADMIN, false, true);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(21L, 22L, 23L), List.of(24L, 25L, 26L), 3, "PPT", 101L, 2, ADMIN, false, false);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(21L, 22L, 23L), List.of(24L, 25L, 26L), 3, "PPZ", 101L, 3, ADMIN, false, false);
        verify(operationAuditLogService).recordBalanceSeriesStarted(ADMIN, "Ops", 7L, 2);
        assertThat(response.series()).hasSize(2);
        assertThat(storedSeries).extracting(BalanceSeries::getMatchNumber).containsExactly(1, 2);
        assertThat(response.series().getFirst().matchNumber()).isEqualTo(2);
        assertThat(response.series().getFirst().homeTeamNumber()).isEqualTo(3);
        assertThat(response.series().getFirst().awayTeamNumber()).isEqualTo(4);
        assertThat(response.series().getLast().games()).extracting(TournamentGameResponse::status)
            .containsExactly("NEXT", "UPCOMING", "UPCOMING");
        // Newest first: the mixed series shows who takes Terran in its planned second game.
        assertThat(response.series().getFirst().games().get(1).homePlayers())
            .extracting(player -> player.assignedRace())
            .containsExactly("T", "P", "P");
    }

    @Test
    void endsBestOfThreeAtTwoWinsWithoutTheThirdGame() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();

        playAndSync(series, 1, "AWAY");
        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);
        assertThat(game(series, 2).getRaceComposition()).isEqualTo("PPP");
        playAndSync(series, 2, "AWAY");

        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.COMPLETED);
        assertThat(series.getWinnerTeam()).isEqualTo("AWAY");
        assertThat(series.getAwayWins()).isEqualTo(2);
        assertThat(series.getFinishedAt()).isNotNull();
        assertThat(game(series, 3)).isNull();
    }

    @Test
    void showsWhomEachSeriesIsWaitingOnByNickname() {
        when(accessControlService.resolveDisplayNicknames(any()))
            .thenReturn(java.util.Map.of(ADMIN, "Ops", "member@example.com", "YOUR_USERNAME"));
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();

        assertThat(service.list(7L, ADMIN, false).series().getFirst().createdByNickname()).isEqualTo("Ops");

        // Someone else enters game 1: the series now waits on them for game 2.
        record(game(series, 1), "HOME");
        progress.sync(series.getId(), "member@example.com");
        assertThat(service.list(7L, ADMIN, false).series().getFirst().createdByNickname()).isEqualTo("YOUR_USERNAME");

        // Over at 2:0, it keeps naming whoever set up its last game.
        record(game(series, 2), "HOME");
        progress.sync(series.getId(), ADMIN);
        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.COMPLETED);
        assertThat(service.list(7L, ADMIN, false).series().getFirst().createdByNickname()).isEqualTo("YOUR_USERNAME");
        assertThat(service.list(7L, ADMIN, false).toString()).doesNotContain("@");
    }

    @Test
    void listsASeriesWhoseGamesWereRemovedWhileItWasRead() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        // A cancel committed between the two reads: the series was read as running, its games are gone.
        storedGames.clear();

        assertThat(service.list(7L, ADMIN, false).series()).singleElement().satisfies(response -> {
            assertThat(response.status()).isEqualTo("IN_PROGRESS");
            assertThat(response.createdByNickname()).isNull();
            assertThat(response.canCancelAsStarter()).isFalse();
            assertThat(response.homePlayers()).hasSize(3);
            assertThat(response.games()).extracting(TournamentGameResponse::status)
                .containsExactly("UPCOMING", "UPCOMING", "UPCOMING");
        });
    }

    @Test
    void listsASeriesWhoseGamesNameNobody() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);

        for (String email : new String[] {null, "", "  "}) {
            storedGames.forEach(game -> game.setCreatedByEmail(email));

            assertThat(service.list(7L, ADMIN, false).series()).singleElement().satisfies(response -> {
                assertThat(response.createdByNickname()).isNull();
                assertThat(response.canCancelAsStarter()).isFalse();
                assertThat(response.games()).extracting(TournamentGameResponse::status)
                    .containsExactly("NEXT", "UPCOMING", "UPCOMING");
            });
        }
    }

    @Test
    void namesTheOtherSeriesWhenOneNamesNobody() {
        // Map.of() takes no null key, as any map handed back here might not.
        when(accessControlService.resolveDisplayNicknames(any())).thenReturn(Map.of(ADMIN, "Ops"));
        service.start(
            7L,
            List.of(lineup(1, "P", "P", "P", "P", "P", "P"), lineup(2, "P", "P", "P", "P", "P", "P")),
            ADMIN,
            null,
            false
        );
        storedGames.removeIf(game -> game.getBalanceSeriesId().equals(storedSeries.getFirst().getId()));

        // Newest first.
        assertThat(service.list(7L, ADMIN, false).series()).extracting(BalanceSeriesResponse::createdByNickname)
            .containsExactly("Ops", null);
    }

    @Test
    void namesWhoeverEnteredTheLastResultAsTheNextGamesCreator() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();
        assertThat(game(series, 1).getCreatedByEmail()).isEqualTo(ADMIN);

        // Someone else enters game 1: game 2 is theirs to see through.
        record(game(series, 1), "HOME");
        progress.sync(series.getId(), "member@example.com");
        assertThat(game(series, 2).getCreatedByEmail()).isEqualTo("member@example.com");

        // A sync without anyone (a deleted game set up again) keeps the last one named.
        storedGames.remove(game(series, 2));
        progress.sync(series.getId());
        assertThat(game(series, 2).getCreatedByEmail()).isEqualTo(ADMIN);
    }

    @Test
    void takesResultsInOrderSoTheDecidingGameIsTheOneThatMovesRatings() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();

        assertThatThrownBy(() -> progress.checkResultChange(game(series, 2), true))
            .isInstanceOf(MatchConflictException.class)
            .hasMessageContaining("1판 결과를 먼저");
        assertThatThrownBy(() -> progress.checkResultChange(game(series, 3), true))
            .isInstanceOf(MatchConflictException.class);
        assertThatCode(() -> progress.checkResultChange(game(series, 1), true)).doesNotThrowAnyException();

        playAndSync(series, 1, "HOME");
        assertThatCode(() -> progress.checkResultChange(game(series, 2), true)).doesNotThrowAnyException();
        assertThatThrownBy(() -> progress.checkResultChange(game(series, 3), true))
            .isInstanceOf(MatchConflictException.class)
            .hasMessageContaining("2판 결과를 먼저");
        assertThat(service.list(7L, ADMIN, false).series().getFirst().games()).extracting(TournamentGameResponse::status)
            .containsExactly("PLAYED", "NEXT", "UPCOMING");
    }

    @Test
    void opensEachGameOnceWithTheResultOfTheGameBeforeIt() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();
        Match second = game(series, 2);
        OffsetDateTime setUpAt = second.getPlayedAt();
        assertThat(second.getSeriesReadyAt()).isNull();

        record(game(series, 1), "HOME");
        progress.sync(series.getId(), " Member@example.com ");

        assertThat(second.getSeriesReadyAt()).isNotNull();
        assertThat(second.getPlayedAt()).isEqualTo(second.getSeriesReadyAt()).isAfterOrEqualTo(setUpAt);
        assertThat(second.getCreatedByEmail()).isEqualTo("member@example.com");
        assertThat(game(series, 3).getSeriesReadyAt()).isNull();
        verify(notificationService).publishPredictionsOpen(7L, second.getId(), 3);

        // Game 1's winner is corrected by someone else: game 2 was open already and stays as it was.
        OffsetDateTime readyAt = second.getSeriesReadyAt();
        game(series, 1).setWinningTeam("AWAY");
        progress.sync(series.getId(), ADMIN);
        assertThat(second.getSeriesReadyAt()).isEqualTo(readyAt);
        assertThat(second.getCreatedByEmail()).isEqualTo("member@example.com");
        verify(notificationService).publishPredictionsOpen(any(), any(), anyInt());
    }

    @Test
    void setsUpAgainAGameDeletedWithItsResult() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();
        playAndSync(series, 1, "HOME");
        playAndSync(series, 2, "HOME");
        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.COMPLETED);

        // The 2:0 is undone by deleting game 2: it is to be played again, and game 3 is back behind it.
        storedGames.remove(game(series, 2));
        progress.sync(series.getId());

        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);
        assertThat(game(series, 2).getSeriesReadyAt()).isNotNull();
        assertThat(game(series, 3).getSeriesReadyAt()).isNull();
    }

    @Test
    void endsAMixedSeriesAtTwoWinsToo() {
        service.start(7L, List.of(lineup(1, "PT", "PZ", "P", "PTZ", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();
        assertThat(series.getFormat()).isEqualTo(MatchSeriesFormat.MIXED_THREE);

        playAndSync(series, 1, "HOME");
        assertThat(game(series, 2).getRaceComposition()).isEqualTo("PPT");
        playAndSync(series, 2, "HOME");

        // 2:0 is the end: nobody plays the Zerg game for a 3:0.
        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.COMPLETED);
        assertThat(series.getWinnerTeam()).isEqualTo("HOME");
        assertThat(series.getHomeWins()).isEqualTo(2);
        assertThat(series.getFinishedAt()).isNotNull();
        assertThat(game(series, 3)).isNull();
    }

    @Test
    void playsTheThirdMixedGameOnlyAtOneAll() {
        service.start(7L, List.of(lineup(1, "PT", "PZ", "P", "PTZ", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();

        playAndSync(series, 1, "HOME");
        playAndSync(series, 2, "AWAY");

        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);
        assertThat(game(series, 3).getRaceComposition()).isEqualTo("PPZ");
        playAndSync(series, 3, "AWAY");
        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.COMPLETED);
        assertThat(series.getWinnerTeam()).isEqualTo("AWAY");
    }

    @Test
    void playsTheFormatChosenForEachMatch() {
        List<Long> mixedIds = addPlayers(1, "PT", "PZ", "P", "PTZ", "P", "P");
        List<Long> protossIds = addPlayers(2, "PT", "PZ", "P", "PTZ", "P", "P");

        service.start(
            7L,
            List.of(
                new BalanceSeriesLineupRequest(mixedIds.subList(0, 3), mixedIds.subList(3, 6), "MIXED_THREE"),
                new BalanceSeriesLineupRequest(protossIds.subList(0, 3), protossIds.subList(3, 6), "best_of_three")
            ),
            ADMIN,
            null,
            false
        );

        assertThat(storedSeries).extracting(BalanceSeries::getGameCompositions)
            .containsExactly("PPP,PPT,PPZ", "PPP,PPP,PPP");
        assertThat(storedSeries.getLast().getFormat()).isEqualTo(MatchSeriesFormat.BEST_OF_THREE);
        List<Long> others = addPlayers(3, "P", "P", "P", "P", "P", "P");
        assertThatThrownBy(() -> service.start(
            7L,
            List.of(new BalanceSeriesLineupRequest(others.subList(0, 3), others.subList(3, 6), "MIXED_THREE")),
            ADMIN,
            null,
            false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.start(
            7L,
            List.of(new BalanceSeriesLineupRequest(others.subList(0, 3), others.subList(3, 6), "ROUND_ROBIN")),
            ADMIN,
            null,
            false
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void playsTwoVersusTwoAsPpPtAndPz() {
        service.start(7L, List.of(lineup(1, "PT", "PZ", "PTZ", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();

        assertThat(series.getTeamSize()).isEqualTo(2);
        assertThat(series.getGameCompositions()).isEqualTo("PP,PT,PZ");
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L), List.of(13L, 14L), 2, "PP", 100L, 1, ADMIN, false, true);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L), List.of(13L, 14L), 2, "PT", 100L, 2, ADMIN, false, false);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L), List.of(13L, 14L), 2, "PZ", 100L, 3, ADMIN, false, false);
    }

    @Test
    void drawsTwoGamesAndPppWhateverThePlayersCanPlay() {
        List<Long> ids = addPlayers(1, "P", "P", "P", "P", "P", "P");
        // Of PPT, PPZ and PTZ the first is left out, the two left swap, and PPP is game 1.
        draws.add(0);
        draws.add(1);
        draws.add(0);

        BalanceSeriesListResponse response = service.start(
            7L,
            List.of(new BalanceSeriesLineupRequest(ids.subList(0, 3), ids.subList(3, 6), "random_three")),
            ADMIN,
            null,
            false
        );

        BalanceSeries series = storedSeries.getFirst();
        assertThat(series.getFormat()).isEqualTo(MatchSeriesFormat.RANDOM_THREE);
        assertThat(series.getGameCompositions()).isEqualTo("PPP,PTZ,PPZ");
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PPP", 100L, 1, ADMIN, true, true);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PTZ", 100L, 2, ADMIN, true, false);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PPZ", 100L, 3, ADMIN, true, false);
        assertThat(response.series().getFirst().format()).isEqualTo("RANDOM_THREE");
        // Nobody here plays Terran or Zerg, and the planned game 2 is still PTZ.
        assertThat(response.series().getFirst().games().get(1).raceComposition()).isEqualTo("PTZ");
        assertThat(response.series().getFirst().games().get(1).homePlayers())
            .extracting(player -> player.assignedRace())
            .containsExactly("P", "T", "Z");
    }

    @Test
    void playsRandomGamesAsDrawnUntilATeamHasTwoWins() {
        List<Long> ids = addPlayers(1, "P", "PZ", "P", "P", "P", "P");
        // PPZ is left out, the two left keep their places, and PPP is game 2.
        draws.add(1);
        draws.add(0);
        draws.add(1);
        service.start(
            7L,
            List.of(new BalanceSeriesLineupRequest(ids.subList(0, 3), ids.subList(3, 6), "RANDOM_THREE")),
            ADMIN,
            null,
            false
        );
        BalanceSeries series = storedSeries.getFirst();
        assertThat(series.getGameCompositions()).isEqualTo("PPT,PPP,PTZ");
        // Neither team can field PPT or PTZ: they are not turned into a game they share.
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PPT", 100L, 1, ADMIN, true, true);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PPP", 100L, 2, ADMIN, true, false);
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PTZ", 100L, 3, ADMIN, true, false);

        playAndSync(series, 1, "HOME");
        assertThat(game(series, 2).getRaceComposition()).isEqualTo("PPP");
        verify(groupMatchAdminService).createBalanceSeriesGameMatch(7L, List.of(11L, 12L, 13L), List.of(14L, 15L, 16L), 3, "PPP", 100L, 2, ADMIN, true, false);
        playAndSync(series, 2, "AWAY");
        assertThat(game(series, 3).getRaceComposition()).isEqualTo("PTZ");
        playAndSync(series, 3, "HOME");

        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.COMPLETED);
        assertThat(series.getWinnerTeam()).isEqualTo("HOME");
        assertThat(series.getHomeWins()).isEqualTo(2);
    }

    @Test
    void movesRatingsOnlyWithTheGameThatDecidesTheSeries() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();
        when(balanceSeriesRepository.findById(series.getId())).thenReturn(Optional.of(series));

        assertThat(progress.ratesGame(game(series, 1), "HOME")).isFalse();
        playAndSync(series, 1, "HOME");
        // 1-1 leaves ratings alone; 2-0 moves them.
        assertThat(progress.ratesGame(game(series, 2), "AWAY")).isFalse();
        assertThat(progress.ratesGame(game(series, 2), "HOME")).isTrue();
        playAndSync(series, 2, "AWAY");
        // After 1-1, game 3 decides the series whoever wins it.
        assertThat(progress.ratesGame(game(series, 3), "AWAY")).isTrue();
        assertThat(progress.ratesGame(game(series, 3), "HOME")).isTrue();
    }

    @Test
    void movesRatingsWithEveryGameOfASeriesStartedBeforeTheChange() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();
        series.setMmrBySeries(false);
        when(balanceSeriesRepository.findById(series.getId())).thenReturn(Optional.of(series));

        assertThat(progress.ratesGame(game(series, 1), "HOME")).isTrue();
    }

    @Test
    void drawsRandomGamesForThreeVersusThreeOnly() {
        List<Long> ids = addPlayers(1, "PT", "PZ", "PTZ", "P");

        assertThatThrownBy(() -> service.start(
            7L,
            List.of(new BalanceSeriesLineupRequest(ids.subList(0, 2), ids.subList(2, 4), "RANDOM_THREE")),
            ADMIN,
            null,
            false
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("3:3");
        assertThat(storedSeries).isEmpty();
    }

    @Test
    void replacesTheStartersOwnSeriesWithoutAResultWhenTheLineupIsMadeAgain() {
        String starter = "starter@example.com";
        service.start(
            7L,
            List.of(lineup(1, "P", "P", "P", "P", "P", "P"), lineup(2, "P", "P", "P", "P", "P", "P")),
            " Starter@Example.com ",
            "Host",
            false
        );
        BalanceSeries madeOver = storedSeries.getFirst();
        BalanceSeries untouched = storedSeries.getLast();
        Long announcedGame = game(madeOver, 1).getId();

        // Player 11 swapped out of the first match for 31: the lineup is made again with the second match left out.
        BalanceSeriesListResponse response = service.start(7L, List.of(again(11L)), starter, "Host", false);

        assertThat(madeOver.getStatus()).isEqualTo(BalanceSeriesStatus.CANCELLED);
        assertThat(madeOver.getFinishedAt()).isNotNull();
        assertThat(game(madeOver, 1)).isNull();
        assertThat(game(madeOver, 2)).isNull();
        verify(notificationService).removePredictionsOpen(announcedGame);
        verify(operationAuditLogService).recordBalanceSeriesCancelled(starter, "Host", madeOver.getId(), 7L);
        // A series with none of the new players keeps running.
        assertThat(untouched.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);
        assertThat(game(untouched, 1)).isNotNull();
        BalanceSeries started = storedSeries.get(2);
        assertThat(started.getPlayerIds()).containsExactly(11L, 31L, 32L, 33L, 34L, 35L);
        assertThat(game(started, 1)).isNotNull();
        assertThat(response.replacedSeriesIds()).containsExactly(madeOver.getId());
        assertThat(response.series()).extracting(BalanceSeriesResponse::seriesId)
            .containsExactly(started.getId(), untouched.getId());
        // The list read again and again names nothing replaced.
        assertThat(service.list(7L, starter, false).replacedSeriesIds()).isEmpty();
    }

    @Test
    void refusesPlayersInSomeoneElsesRunningSeriesAndCancelsNothing() {
        String starter = "starter@example.com";
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), starter, null, false);
        service.start(7L, List.of(lineup(2, "P", "P", "P", "P", "P", "P")), "other@example.com", null, false);
        BalanceSeries own = storedSeries.getFirst();
        BalanceSeries others = storedSeries.getLast();
        // Admins too: a start replaces only the actor's own series.
        assertThatThrownBy(() -> service.start(7L, List.of(again(21L)), ADMIN, null, false))
            .isInstanceOf(MatchConflictException.class)
            .hasMessageContaining("진행 중인 시리즈");

        // One lineup takes a player from the starter's own series, another from someone else's.
        addPlayers(4, "P", "P", "P", "P", "P", "P");
        BalanceSeriesLineupRequest fromOthers = new BalanceSeriesLineupRequest(List.of(21L, 41L, 42L), List.of(43L, 44L, 45L));
        assertThatThrownBy(() -> service.start(7L, List.of(again(11L), fromOthers), starter, null, false))
            .isInstanceOf(MatchConflictException.class);

        assertThat(own.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);
        assertThat(others.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);
        assertThat(game(own, 1)).isNotNull();
        assertThat(game(others, 1)).isNotNull();
        assertThat(storedSeries).hasSize(2);
        verify(operationAuditLogService, never()).recordBalanceSeriesCancelled(any(), any(), any(), any());
    }

    @Test
    void refusesPlayersInTheStartersOwnSeriesOnceItHasAResult() {
        String starter = "starter@example.com";
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), starter, null, false);
        BalanceSeries series = storedSeries.getFirst();
        playAndSync(series, 1, "HOME");

        assertThatThrownBy(() -> service.start(7L, List.of(again(11L)), starter, null, false))
            .isInstanceOf(MatchConflictException.class);
        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);
        assertThat(game(series, 2)).isNotNull();
    }

    @Test
    void leavesTheStartersOwnSeriesRunningWhenTheNewLineupCannotStart() {
        String starter = "starter@example.com";
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), starter, null, false);
        BalanceSeries series = storedSeries.getFirst();
        BalanceSeriesLineupRequest madeAgain = again(11L);
        players.get(35L).setTier("UNASSIGNED");

        assertThatThrownBy(() -> service.start(7L, List.of(madeAgain), starter, null, false))
            .isInstanceOf(MatchConflictException.class)
            .hasMessageContaining("배정 필요 선수");
        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);
        assertThat(game(series, 1)).isNotNull();
        assertThat(storedSeries).hasSize(1);
    }

    @Test
    void refusesUnevenTeamsAndRepeatedPlayers() {
        addPlayers(1, "P", "P", "P", "P", "P");

        assertThatThrownBy(() -> service.start(
            7L,
            List.of(new BalanceSeriesLineupRequest(List.of(11L, 12L, 13L), List.of(14L, 15L))),
            ADMIN,
            null,
            false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.start(
            7L,
            List.of(new BalanceSeriesLineupRequest(List.of(11L, 12L), List.of(12L, 13L))),
            ADMIN,
            null,
            false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.start(
            7L,
            List.of(new BalanceSeriesLineupRequest(List.of(11L, 12L), List.of(98L, 99L))),
            ADMIN,
            null,
            false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThat(storedSeries).isEmpty();
    }

    @Test
    void cancellingKeepsPlayedGamesAndRemovesTheWaitingOne() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();
        playAndSync(series, 1, "HOME");

        BalanceSeriesListResponse response = service.cancel(7L, series.getId(), ADMIN, "Ops", false);

        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.CANCELLED);
        assertThat(storedGames).singleElement().satisfies(game -> assertThat(game.getWinningTeam()).isEqualTo("HOME"));
        assertThat(response.series()).isEmpty();
        verify(operationAuditLogService).recordBalanceSeriesCancelled(ADMIN, "Ops", series.getId(), 7L);
        assertThatThrownBy(() -> service.cancel(7L, series.getId(), ADMIN, "Ops", false))
            .isInstanceOf(MatchConflictException.class);

        record(game(series, 1), "AWAY");
        progress.sync(series.getId());
        assertThat(series.getHomeWins()).isEqualTo(1);
    }

    @Test
    void letsWhoeverStartedASeriesTakeItBackUntilItHasAResult() {
        String starter = "starter@example.com";
        String other = "other@example.com";
        service.start(
            7L,
            List.of(lineup(1, "P", "P", "P", "P", "P", "P"), lineup(2, "P", "P", "P", "P", "P", "P")),
            " Starter@Example.com ",
            null,
            false
        );
        BalanceSeries first = storedSeries.getFirst();
        BalanceSeries second = storedSeries.getLast();

        assertThat(service.list(7L, starter, false).series()).extracting(BalanceSeriesResponse::canCancelAsStarter)
            .containsExactly(true, true);
        assertThat(service.list(7L, other, false).series()).extracting(BalanceSeriesResponse::canCancelAsStarter)
            .containsExactly(false, false);
        assertThatThrownBy(() -> service.cancel(7L, first.getId(), other, null, false))
            .isInstanceOf(MatchEditForbiddenException.class);
        assertThat(first.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);

        Long openGame = game(first, 1).getId();
        service.cancel(7L, first.getId(), starter, null, false);
        assertThat(first.getStatus()).isEqualTo(BalanceSeriesStatus.CANCELLED);
        assertThat(game(first, 1)).isNull();
        assertThat(game(first, 2)).isNull();
        // Only game 1 had been announced.
        verify(notificationService).removePredictionsOpen(openGame);
        verify(notificationService).removePredictionsOpen(any());

        // Once a game is recorded it is for admins.
        record(game(second, 1), "HOME");
        progress.sync(second.getId(), starter);
        assertThat(service.list(7L, starter, false).series()).extracting(BalanceSeriesResponse::canCancelAsStarter)
            .containsExactly(false);
        assertThatThrownBy(() -> service.cancel(7L, second.getId(), starter, null, false))
            .isInstanceOf(MatchEditForbiddenException.class);
        assertThatCode(() -> service.cancel(7L, second.getId(), ADMIN, "Ops", false)).doesNotThrowAnyException();
    }

    @Test
    void keepsEarlierGamesFixedOnceALaterOneHasAResult() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();
        playAndSync(series, 1, "HOME");
        playAndSync(series, 2, "AWAY");

        assertThatThrownBy(() -> progress.checkResultChange(game(series, 1), false))
            .isInstanceOf(MatchConflictException.class);
        assertThatThrownBy(() -> progress.checkDeletion(game(series, 1)))
            .isInstanceOf(MatchConflictException.class);
        assertThatCode(() -> progress.checkResultChange(game(series, 2), false)).doesNotThrowAnyException();
        assertThatCode(() -> progress.checkDeletion(game(series, 3))).doesNotThrowAnyException();
    }

    @Test
    void reopensTheSeriesWhenACorrectionUndoesTheDecidingWin() {
        service.start(7L, List.of(lineup(1, "P", "P", "P", "P", "P", "P")), ADMIN, null, false);
        BalanceSeries series = storedSeries.getFirst();
        playAndSync(series, 1, "HOME");
        playAndSync(series, 2, "HOME");

        game(series, 2).setWinningTeam("AWAY");
        progress.sync(series.getId());

        assertThat(series.getStatus()).isEqualTo(BalanceSeriesStatus.IN_PROGRESS);
        assertThat(series.getWinnerTeam()).isNull();
        assertThat(game(series, 3)).isNotNull();
    }

    @Test
    void startsNoSeriesWithAPlayerWhoseTierIsStillToBeSet() {
        BalanceSeriesLineupRequest first = lineup(1, "P", "P", "P", "P", "P", "P");
        players.get(15L).setTier("UNASSIGNED");

        assertThatThrownBy(() -> service.start(7L, List.of(first), ADMIN, "Ops", false))
            .isInstanceOf(MatchConflictException.class)
            .hasMessageContaining("배정 필요 선수(YOUR_USERNAME_15)");
        assertThat(storedSeries).isEmpty();
        verify(groupMatchAdminService, never()).createBalanceSeriesGameMatch(any(), any(), any(), anyInt(), any(), any(), anyInt(), any(), anyBoolean(), anyBoolean());
    }

    private BalanceSeriesLineupRequest lineup(int number, String... races) {
        List<Long> ids = addPlayers(number, races);
        int teamSize = ids.size() / 2;
        return new BalanceSeriesLineupRequest(ids.subList(0, teamSize), ids.subList(teamSize, ids.size()));
    }

    // A 3:3 lineup of the given player with five new ones (31 to 35).
    private BalanceSeriesLineupRequest again(long playerId) {
        addPlayers(3, "P", "P", "P", "P", "P");
        return new BalanceSeriesLineupRequest(List.of(playerId, 31L, 32L), List.of(33L, 34L, 35L));
    }

    private List<Long> addPlayers(int number, String... races) {
        List<Long> ids = new ArrayList<>();
        for (int index = 0; index < races.length; index++) {
            long playerId = number * 10L + index + 1;
            Player player = new Player();
            player.setId(playerId);
            player.setNickname("YOUR_USERNAME_" + playerId);
            player.setRace(races[index]);
            player.setMmr(1000);
            players.put(playerId, player);
            ids.add(playerId);
        }
        return ids;
    }

    private void playAndSync(BalanceSeries series, int number, String winner) {
        Match game = game(series, number);
        assertThat(game).as("game %d of series %d", number, series.getId()).isNotNull();
        record(game, winner);
        progress.sync(series.getId());
    }

    private void record(Match game, String winner) {
        game.setWinningTeam(winner);
        game.setStatus(MatchStatus.COMPLETED);
    }

    private Match game(BalanceSeries series, int number) {
        return storedGames.stream()
            .filter(game -> Objects.equals(game.getBalanceSeriesId(), series.getId()) && game.getSeriesGameNumber() == number)
            .findFirst()
            .orElse(null);
    }

    private Optional<BalanceSeries> findSeries(Long id) {
        return storedSeries.stream().filter(series -> series.getId().equals(id)).findFirst();
    }

    private List<Match> gamesWhere(Predicate<Match> filter) {
        return storedGames.stream()
            .filter(filter)
            .sorted(Comparator.comparing(Match::getSeriesGameNumber))
            .toList();
    }
}
