package com.balancify.backend.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.balancify.backend.api.admin.dto.RatingRecalculationPlayerChangeResponse;
import com.balancify.backend.api.admin.dto.RatingRecalculationRequest;
import com.balancify.backend.domain.BalanceSeries;
import com.balancify.backend.domain.BalanceSeriesStatus;
import com.balancify.backend.domain.Match;
import com.balancify.backend.repository.BalanceSeriesRepository;
import com.balancify.backend.repository.MatchParticipantRepository;
import com.balancify.backend.repository.MatchRepository;
import com.balancify.backend.repository.PlayerRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class RatingRecalculationServiceTest {

    @Mock
    private PlayerRepository playerRepository;

    @Mock
    private MatchRepository matchRepository;

    @Mock
    private MatchParticipantRepository matchParticipantRepository;

    @Mock
    private RatingReplayCalculator ratingReplayCalculator;

    @Mock
    private RatingRecalculationWriteService ratingRecalculationWriteService;

    @Mock
    private BalanceSeriesRepository balanceSeriesRepository;

    private RatingRecalculationService ratingRecalculationService;

    @BeforeEach
    void setUp() {
        ratingRecalculationService = new RatingRecalculationService(
            playerRepository,
            matchRepository,
            matchParticipantRepository,
            ratingReplayCalculator,
            ratingRecalculationWriteService,
            balanceSeriesRepository
        );
    }

    @Test
    void dryRunDoesNotWriteAnyChanges() {
        RatingReplayPlan plan = new RatingReplayPlan(
            List.of(),
            List.of(),
            3,
            6,
            4.5,
            List.of(new RatingRecalculationPlayerChangeResponse(1L, "민식", 700, 680))
        );

        when(playerRepository.findAll()).thenReturn(List.of());
        when(matchRepository.findByWinningTeamIsNotNullOrderByPlayedAtAscIdAsc()).thenReturn(List.of());
        when(ratingReplayCalculator.calculate(any(), any(), any(), any())).thenReturn(plan);

        ratingRecalculationService.recalculate(new RatingRecalculationRequest(false, true));

        verify(ratingRecalculationWriteService, never()).apply(any());
    }

    @Test
    void applyWritesWhenConfirmed() {
        RatingReplayPlan plan = new RatingReplayPlan(
            List.of(),
            List.of(),
            3,
            6,
            4.5,
            List.of()
        );

        when(playerRepository.findAll()).thenReturn(List.of());
        when(matchRepository.findByWinningTeamIsNotNullOrderByPlayedAtAscIdAsc()).thenReturn(List.of());
        when(ratingReplayCalculator.calculate(any(), any(), any(), any())).thenReturn(plan);

        ratingRecalculationService.recalculate(new RatingRecalculationRequest(true, false));

        verify(ratingRecalculationWriteService).apply(plan);
    }

    @Test
    void replaysOnlyTheDecidingGameOfASeriesThatMovesRatingsOnce() {
        BalanceSeries once = new BalanceSeries();
        ReflectionTestUtils.setField(once, "id", 5L);
        once.setMmrBySeries(true);
        once.setStatus(BalanceSeriesStatus.COMPLETED);
        BalanceSeries everyGame = new BalanceSeries();
        ReflectionTestUtils.setField(everyGame, "id", 6L);
        everyGame.setStatus(BalanceSeriesStatus.COMPLETED);
        List<Match> matches = List.of(
            seriesGame(11L, 5L, 1, "HOME"),
            seriesGame(12L, 6L, 1, "HOME"),
            seriesGame(13L, 5L, 2, "AWAY"),
            seriesGame(14L, 6L, 2, "HOME"),
            seriesGame(15L, 5L, 3, "HOME"),
            seriesGame(16L, null, null, "AWAY")
        );
        RatingReplayPlan plan = new RatingReplayPlan(List.of(), List.of(), 6, 0, 0.0, List.of());
        when(playerRepository.findAll()).thenReturn(List.of());
        when(matchRepository.findByWinningTeamIsNotNullOrderByPlayedAtAscIdAsc()).thenReturn(matches);
        when(balanceSeriesRepository.findAllById(any())).thenReturn(List.of(once, everyGame));
        when(ratingReplayCalculator.calculate(any(), any(), any(), any())).thenReturn(plan);

        ratingRecalculationService.recalculate(new RatingRecalculationRequest(false, true));

        // Series 5 went 2-1: games 1 and 2 leave ratings alone, game 3 moves them; series 6 rates every game.
        verify(ratingReplayCalculator).calculate(any(), eq(matches), any(), eq(Set.of(11L, 13L)));
    }

    private Match seriesGame(Long id, Long seriesId, Integer gameNumber, String winner) {
        Match match = new Match();
        match.setId(id);
        match.setBalanceSeriesId(seriesId);
        match.setSeriesGameNumber(gameNumber);
        match.setWinningTeam(winner);
        return match;
    }

    @Test
    void requiresConfirmationForRealWrite() {
        assertThatThrownBy(() ->
            ratingRecalculationService.recalculate(new RatingRecalculationRequest(false, false))
        )
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("confirm=true is required");
    }
}
