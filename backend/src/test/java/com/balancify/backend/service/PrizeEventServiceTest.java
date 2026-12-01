package com.balancify.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.balancify.backend.api.group.dto.LedgerExpenseEntryCreateRequest;
import com.balancify.backend.api.group.dto.LedgerExpenseEntryResponse;
import com.balancify.backend.api.points.dto.PrizeCandidateResponse;
import com.balancify.backend.api.points.dto.PrizeEventConfirmRequest;
import com.balancify.backend.api.points.dto.PrizeEventCreateRequest;
import com.balancify.backend.api.points.dto.PrizeEventEntryResponse;
import com.balancify.backend.api.points.dto.PrizeEventResultUpdateRequest;
import com.balancify.backend.api.points.dto.PrizeWinnerUpdateRequest;
import com.balancify.backend.api.group.dto.LedgerExpenseEntryUpdateRequest;
import com.balancify.backend.domain.LedgerExpenseEntry;
import com.balancify.backend.api.points.dto.PrizeEventResponse;
import com.balancify.backend.api.points.dto.PrizeWinnerRequest;
import com.balancify.backend.api.points.dto.PrizeWinnerResponse;
import com.balancify.backend.domain.PrizeEvent;
import com.balancify.backend.domain.PrizeEventStatus;
import com.balancify.backend.domain.PrizeEventWinner;
import com.balancify.backend.repository.PointTransactionRepository;
import com.balancify.backend.repository.PrizeEventRepository;
import com.balancify.backend.repository.PrizeEventWinnerRepository;
import com.balancify.backend.service.exception.MatchConflictException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.balancify.backend.domain.Player;
import com.balancify.backend.domain.PrizeEventMetric;
import com.balancify.backend.repository.MatchParticipantRepository;
import com.balancify.backend.repository.PlayerRepository;
import com.balancify.backend.repository.PrizeEventEntryRepository;
import com.balancify.backend.api.points.dto.PrizeEventEntryRequest;
import com.balancify.backend.domain.PrizeEventEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PrizeEventServiceTest {

    private static final String SUPER = "superadmin@example.com";
    private static final LocalDate START = LocalDate.of(2026, 10, 1);
    private static final LocalDate END = LocalDate.of(2026, 10, 31);

    @Mock
    private PrizeEventRepository prizeEventRepository;

    @Mock
    private PrizeEventWinnerRepository prizeEventWinnerRepository;

    @Mock
    private PrizeEventEntryRepository prizeEventEntryRepository;

    @Mock
    private PointTransactionRepository pointTransactionRepository;

    @Mock
    private MatchParticipantRepository matchParticipantRepository;

    @Mock
    private PlayerRepository playerRepository;

    @Mock
    private AccessControlService accessControlService;

    @Mock
    private LedgerExpenseAdminService ledgerExpenseAdminService;

    @Mock
    private OperationAuditLogService operationAuditLogService;

    private PrizeEventService service;

    @BeforeEach
    void setUp() {
        service = new PrizeEventService(
            prizeEventRepository,
            prizeEventWinnerRepository,
            prizeEventEntryRepository,
            pointTransactionRepository,
            matchParticipantRepository,
            playerRepository,
            accessControlService,
            ledgerExpenseAdminService,
            operationAuditLogService,
            Clock.fixed(Instant.parse("2026-11-01T03:00:00Z"), ZoneId.of("Asia/Seoul"))
        );
        when(prizeEventRepository.save(any(PrizeEvent.class))).thenAnswer(invocation -> {
            PrizeEvent event = invocation.getArgument(0);
            if (event.getId() == null) {
                ReflectionTestUtils.setField(event, "id", 5L);
            }
            return event;
        });
        when(prizeEventWinnerRepository.save(any(PrizeEventWinner.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(pointTransactionRepository.sumPositiveAccountTotalsBetween(START, END)).thenReturn(List.of(
            total(11L, "a@example.com", 9),
            total(12L, "b@example.com", 7),
            total(13L, "c@example.com", 7),
            total(14L, "d@example.com", 3)
        ));
        when(accessControlService.resolvePersonNames(anyList())).thenReturn(Map.of(
            "a@example.com", "A",
            "b@example.com", "B",
            "c@example.com", "C",
            "d@example.com", "D"
        ));
    }

    @Test
    void opensAnEventWithTheTopEarnersAsCandidatesTiesIncluded() {
        PrizeEventResponse response = service.create(1L, new PrizeEventCreateRequest(" 10월 이벤트 ", START, END, 2, null, null, null), SUPER, null);

        assertThat(response.status()).isEqualTo("OPEN");
        assertThat(response.title()).isEqualTo("10월 이벤트");
        assertThat(response.candidates())
            .extracting(PrizeCandidateResponse::rank, PrizeCandidateResponse::pointAccountId, PrizeCandidateResponse::nickname)
            .containsExactly(tuple(1, 11L, "A"), tuple(2, 12L, "B"), tuple(2, 13L, "C"));
        verify(operationAuditLogService).recordPrizeEvent(
            eq(OperationAuditLogService.ACTION_PRIZE_EVENT_CREATED), eq(SUPER), any(), eq(5L), eq(1L), eq("10월 이벤트"), any()
        );
    }

    @Test
    void refusesEventsItCannotRun() {
        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest(" ", START, END, 2, null, null, null), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest("t", END, START, 2, null, null, null), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest("t", START, END, 0, null, null, null), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest("t", START, END.plusYears(2), 3, null, null, null), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        verify(prizeEventRepository, never()).save(any());
    }

    @Test
    void confirmsWinnersAndBooksEachPaidPrizeAsAnExpense() {
        PrizeEvent event = openEvent();
        when(ledgerExpenseAdminService.createEntry(eq(1L), any(), eq(SUPER), any()))
            .thenReturn(new LedgerExpenseEntryResponse(77L, null, null, null, null, 15000, null, null, null));

        PrizeEventResponse response = service.confirm(1L, 5L, new PrizeEventConfirmRequest(
            null,
            List.of(new PrizeWinnerRequest(11L, null, " 커피 쿠폰 ", 15000L), new PrizeWinnerRequest(13L, null, "응원", 0L))
        ), SUPER, "YOUR_USERNAME");

        assertThat(event.getStatus()).isEqualTo(PrizeEventStatus.CONFIRMED);
        assertThat(response.winners())
            .extracting(PrizeWinnerResponse::place, PrizeWinnerResponse::nickname, PrizeWinnerResponse::prize, PrizeWinnerResponse::ledgerLinked)
            .containsExactly(tuple(1, "A", "커피 쿠폰", true), tuple(2, "C", "응원", false));
        ArgumentCaptor<LedgerExpenseEntryCreateRequest> expense = ArgumentCaptor.forClass(LedgerExpenseEntryCreateRequest.class);
        verify(ledgerExpenseAdminService, times(1)).createEntry(eq(1L), expense.capture(), eq(SUPER), eq("YOUR_USERNAME"));
        assertThat(expense.getValue().category()).isEqualTo(PrizeEventService.LEDGER_CATEGORY);
        assertThat(expense.getValue().amount()).isEqualTo(15000L);
        assertThat(expense.getValue().entryDate()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(expense.getValue().target()).isEqualTo("A");
        assertThat(expense.getValue().memo()).isEqualTo("10월 이벤트 1위 · 커피 쿠폰");
        ArgumentCaptor<PrizeEventWinner> winner = ArgumentCaptor.forClass(PrizeEventWinner.class);
        verify(prizeEventWinnerRepository, times(2)).save(winner.capture());
        assertThat(winner.getAllValues().getFirst().getNormalizedEmail()).isEqualTo("a@example.com");
        assertThat(winner.getAllValues().getFirst().getLedgerExpenseId()).isEqualTo(77L);
    }

    @Test
    void acceptsOnlyCandidatesOnceEach() {
        openEvent();

        assertThatThrownBy(() -> service.confirm(1L, 5L, new PrizeEventConfirmRequest(
            null, List.of(new PrizeWinnerRequest(14L, null, null, 0L))
        ), SUPER, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.confirm(1L, 5L, new PrizeEventConfirmRequest(
            null, List.of(new PrizeWinnerRequest(11L, null, null, 0L), new PrizeWinnerRequest(11L, null, null, 0L))
        ), SUPER, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.confirm(1L, 5L, new PrizeEventConfirmRequest(
            null, List.of(new PrizeWinnerRequest(11L, null, null, -1L))
        ), SUPER, null)).isInstanceOf(IllegalArgumentException.class);
        verify(ledgerExpenseAdminService, never()).createEntry(any(), any(), any(), any());
    }

    @Test
    void paysAnEventOnlyOnceAndCancelsOnlyOpenOnes() {
        PrizeEvent event = openEvent();
        event.setStatus(PrizeEventStatus.CONFIRMED);

        assertThatThrownBy(() -> service.confirm(1L, 5L, new PrizeEventConfirmRequest(
            null, List.of(new PrizeWinnerRequest(11L, null, null, 0L))
        ), SUPER, null)).isInstanceOf(MatchConflictException.class);
        assertThatThrownBy(() -> service.cancel(1L, 5L, SUPER, null)).isInstanceOf(MatchConflictException.class);

        event.setStatus(PrizeEventStatus.OPEN);
        assertThat(service.cancel(1L, 5L, SUPER, null).status()).isEqualTo("CANCELLED");
    }

    @Test
    void deletesOnlyAnEventThatWasCancelled() {
        PrizeEvent event = openEvent();

        assertThatThrownBy(() -> service.delete(1L, 5L, SUPER, null)).isInstanceOf(MatchConflictException.class);
        event.setStatus(PrizeEventStatus.CONFIRMED);
        assertThatThrownBy(() -> service.delete(1L, 5L, SUPER, null)).isInstanceOf(MatchConflictException.class);
        verify(prizeEventRepository, never()).delete(any());

        event.setStatus(PrizeEventStatus.CANCELLED);
        service.delete(1L, 5L, SUPER, null);

        verify(prizeEventRepository).delete(event);
        verify(operationAuditLogService).recordPrizeEvent(
            eq(OperationAuditLogService.ACTION_PRIZE_EVENT_DELETED), eq(SUPER), any(), eq(5L), eq(1L), any(), any()
        );
    }

    @Test
    void ranksAGamesEventByFinishedMatchesPlayedLeavingOutPlayersWhoLeft() {
        Player left = player(21L, "떠난");
        left.setActive(false);
        when(matchParticipantRepository.countFinishedGamesByPlayerBetween(
            1L,
            START.atStartOfDay(ZoneId.of("Asia/Seoul")).toOffsetDateTime(),
            END.plusDays(1).atStartOfDay(ZoneId.of("Asia/Seoul")).toOffsetDateTime()
        )).thenReturn(List.of(games(21L, 30), games(22L, 20), games(23L, 12), games(24L, 12), games(25L, 9)));
        when(playerRepository.findAllById(List.of(21L, 22L, 23L, 24L, 25L))).thenReturn(List.of(
            left, player(22L, "민식"), player(23L, "보이"), player(24L, "스톰"), player(25L, "리드")
        ));

        PrizeEventResponse response = service.create(1L, new PrizeEventCreateRequest("10월 최다 출전", START, END, 2, "games", null, null), SUPER, null);

        assertThat(response.metric()).isEqualTo("GAMES");
        // The one who left is no candidate; 보이 and 스톰 share second place.
        assertThat(response.candidates())
            .extracting(PrizeCandidateResponse::rank, PrizeCandidateResponse::playerId, PrizeCandidateResponse::pointAccountId, PrizeCandidateResponse::nickname, PrizeCandidateResponse::points)
            .containsExactly(tuple(1, 22L, null, "민식", 20L), tuple(2, 23L, null, "보이", 12L), tuple(2, 24L, null, "스톰", 12L));
        verify(pointTransactionRepository, never()).sumPositiveAccountTotalsBetween(any(), any());
        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest("t", START, END, 2, "MMR", null, null), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void confirmsAGamesEventsWinnersByPlayer() {
        PrizeEvent event = openEvent();
        event.setMetric(PrizeEventMetric.GAMES);
        when(matchParticipantRepository.countFinishedGamesByPlayerBetween(eq(1L), any(), any()))
            .thenReturn(List.of(games(22L, 20), games(23L, 12)));
        when(playerRepository.findAllById(List.of(22L, 23L))).thenReturn(List.of(player(22L, "민식"), player(23L, "보이")));

        // A point account id names nobody in a games event.
        assertThatThrownBy(() -> service.confirm(1L, 5L, new PrizeEventConfirmRequest(
            null, List.of(new PrizeWinnerRequest(22L, null, null, 0L))
        ), SUPER, null)).isInstanceOf(IllegalArgumentException.class);

        PrizeEventResponse response = service.confirm(1L, 5L, new PrizeEventConfirmRequest(
            null, List.of(new PrizeWinnerRequest(null, 22L, "상품권", 0L))
        ), SUPER, null);

        assertThat(response.winners()).extracting(PrizeWinnerResponse::nickname, PrizeWinnerResponse::points)
            .containsExactly(tuple("민식", 20));
        ArgumentCaptor<PrizeEventWinner> winner = ArgumentCaptor.forClass(PrizeEventWinner.class);
        verify(prizeEventWinnerRepository).save(winner.capture());
        assertThat(winner.getValue().getPlayerId()).isEqualTo(22L);
        assertThat(winner.getValue().getNormalizedEmail()).isNull();
    }

    @Test
    void opensAnEventRankedByNumbersCountedOutsideTheSite() {
        when(playerRepository.findByGroup_IdAndIdIn(1L, List.of(23L, 22L, 24L)))
            .thenReturn(List.of(player(22L, "노바"), player(23L, "민트"), player(24L, "방구")));
        when(playerRepository.findAllById(List.of(22L, 23L, 24L)))
            .thenReturn(List.of(player(22L, "노바"), player(23L, "민트"), player(24L, "방구")));
        when(prizeEventEntryRepository.findByEventIdOrderByScoreDescPlayerIdAsc(5L))
            .thenReturn(List.of(entry(22L, 427), entry(23L, 359), entry(24L, 297)));

        PrizeEventResponse response = service.create(1L, new PrizeEventCreateRequest(
            "10월 채팅 이벤트", START, END, 2, "manual", " 채팅 ",
            List.of(new PrizeEventEntryRequest(23L, 359L), new PrizeEventEntryRequest(22L, 427L), new PrizeEventEntryRequest(24L, 297L))
        ), SUPER, null);

        assertThat(response.metric()).isEqualTo("MANUAL");
        assertThat(response.unitLabel()).isEqualTo("채팅");
        assertThat(response.candidates())
            .extracting(PrizeCandidateResponse::rank, PrizeCandidateResponse::playerId, PrizeCandidateResponse::nickname, PrizeCandidateResponse::points)
            .containsExactly(tuple(1, 22L, "노바", 427L), tuple(2, 23L, "민트", 359L));
        ArgumentCaptor<PrizeEventEntry> saved = ArgumentCaptor.forClass(PrizeEventEntry.class);
        verify(prizeEventEntryRepository, times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(PrizeEventEntry::getEventId, PrizeEventEntry::getPlayerId, PrizeEventEntry::getScore)
            .containsExactly(tuple(5L, 23L, 359L), tuple(5L, 22L, 427L), tuple(5L, 24L, 297L));
    }

    @Test
    void refusesAManualEventWithoutAUnitOrWithEntriesOffTheRoster() {
        List<PrizeEventEntryRequest> two = List.of(new PrizeEventEntryRequest(22L, 3L), new PrizeEventEntryRequest(23L, 1L));
        when(playerRepository.findByGroup_IdAndIdIn(1L, List.of(22L, 23L))).thenReturn(List.of(player(22L, "노바")));

        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest("t", START, END, 2, "MANUAL", " ", two), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest("t", START, END, 2, "MANUAL", "채팅", List.of()), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest("t", START, END, 2, "MANUAL", "채팅", List.of(
            new PrizeEventEntryRequest(22L, 3L), new PrizeEventEntryRequest(22L, 1L)
        )), SUPER, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest("t", START, END, 2, "MANUAL", "채팅", List.of(
            new PrizeEventEntryRequest(22L, -1L)
        )), SUPER, null)).isInstanceOf(IllegalArgumentException.class);
        // Player 23 is not on the group's roster.
        assertThatThrownBy(() -> service.create(1L, new PrizeEventCreateRequest("t", START, END, 2, "MANUAL", "채팅", two), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        verify(prizeEventRepository, never()).save(any());
        verify(prizeEventEntryRepository, never()).save(any());
    }

    @Test
    void confirmsAManualEventsWinnersByPlayer() {
        PrizeEvent event = openEvent();
        event.setMetric(PrizeEventMetric.MANUAL);
        event.setUnitLabel("채팅");
        when(prizeEventEntryRepository.findByEventIdOrderByScoreDescPlayerIdAsc(5L)).thenReturn(List.of(entry(22L, 427)));
        when(playerRepository.findAllById(List.of(22L))).thenReturn(List.of(player(22L, "노바")));

        PrizeEventResponse response = service.confirm(1L, 5L, new PrizeEventConfirmRequest(
            null, List.of(new PrizeWinnerRequest(null, 22L, "배민상품권", 0L))
        ), SUPER, null);

        assertThat(response.winners()).extracting(PrizeWinnerResponse::place, PrizeWinnerResponse::nickname, PrizeWinnerResponse::points)
            .containsExactly(tuple(1, "노바", 427));
        assertThat(response.unitLabel()).isEqualTo("채팅");
    }

    @Test
    void editsAnOpenEventAndRecordsWhatChanged() {
        PrizeEvent event = openEvent();
        LocalDate novemberStart = LocalDate.of(2026, 11, 1);
        LocalDate novemberEnd = LocalDate.of(2026, 11, 30);
        when(matchParticipantRepository.countFinishedGamesByPlayerBetween(eq(1L), any(), any()))
            .thenReturn(List.of(games(22L, 20)));
        when(playerRepository.findAllById(List.of(22L))).thenReturn(List.of(player(22L, "민식")));

        PrizeEventResponse response = service.update(1L, 5L, new PrizeEventCreateRequest(
            " 11월 최다 출전 ", novemberStart, novemberEnd, 3, "GAMES", "무시", List.of(new PrizeEventEntryRequest(22L, 1L))
        ), SUPER, "YOUR_USERNAME");

        assertThat(event.getTitle()).isEqualTo("11월 최다 출전");
        assertThat(event.getPeriodStart()).isEqualTo(novemberStart);
        assertThat(event.getPeriodEnd()).isEqualTo(novemberEnd);
        assertThat(event.getWinnerCount()).isEqualTo(3);
        assertThat(event.getMetric()).isEqualTo(PrizeEventMetric.GAMES);
        assertThat(event.getUnitLabel()).isNull();
        assertThat(event.getStatus()).isEqualTo(PrizeEventStatus.OPEN);
        verify(prizeEventRepository).save(event);
        // Numbers entered by hand belong to a MANUAL event only.
        verify(prizeEventEntryRepository, never()).save(any());
        assertThat(response.title()).isEqualTo("11월 최다 출전");
        assertThat(response.metric()).isEqualTo("GAMES");
        assertThat(response.candidates()).extracting(PrizeCandidateResponse::playerId, PrizeCandidateResponse::points)
            .containsExactly(tuple(22L, 20L));
        ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
        verify(operationAuditLogService).recordPrizeEvent(
            eq(OperationAuditLogService.ACTION_PRIZE_EVENT_UPDATED), eq(SUPER), eq("YOUR_USERNAME"), eq(5L), eq(1L),
            eq("11월 최다 출전"), details.capture()
        );
        assertThat(details.getValue())
            .isEqualTo("before: 10월 이벤트, 2026-10-01~2026-10-31, winners=2, by=POINTS"
                + " / after: 11월 최다 출전, 2026-11-01~2026-11-30, winners=3, by=GAMES");
    }

    @Test
    void editsOnlyAnEventStillOpen() {
        PrizeEvent event = openEvent();
        PrizeEventCreateRequest edit = new PrizeEventCreateRequest("고친 이름", START, END, 2, null, null, null);

        event.setStatus(PrizeEventStatus.CONFIRMED);
        assertThatThrownBy(() -> service.update(1L, 5L, edit, SUPER, null)).isInstanceOf(MatchConflictException.class);
        event.setStatus(PrizeEventStatus.CANCELLED);
        assertThatThrownBy(() -> service.update(1L, 5L, edit, SUPER, null)).isInstanceOf(MatchConflictException.class);
        when(prizeEventRepository.findForUpdate(6L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(1L, 6L, edit, SUPER, null)).isInstanceOf(java.util.NoSuchElementException.class);

        assertThat(event.getTitle()).isEqualTo("10월 이벤트");
        verify(prizeEventRepository, never()).save(any());
        verify(operationAuditLogService, never()).recordPrizeEvent(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void refusesAnEditItCannotRunAndLeavesTheEventAsItWas() {
        PrizeEvent event = openEvent();

        assertThatThrownBy(() -> service.update(1L, 5L, new PrizeEventCreateRequest(" ", START, END, 2, null, null, null), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(1L, 5L, new PrizeEventCreateRequest("t", END, START, 2, null, null, null), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(1L, 5L, new PrizeEventCreateRequest("t", START, END, 21, null, null, null), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(1L, 5L, new PrizeEventCreateRequest("t", START, END, 2, "MANUAL", "채팅", List.of()), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);

        assertThat(event.getTitle()).isEqualTo("10월 이벤트");
        assertThat(event.getWinnerCount()).isEqualTo(2);
        assertThat(event.getMetric()).isEqualTo(PrizeEventMetric.POINTS);
        verify(prizeEventRepository, never()).save(any());
        verify(prizeEventEntryRepository, never()).deleteAllOfEvent(any());
    }

    @Test
    void replacesAManualEventsNumbersOnEdit() {
        PrizeEvent event = openEvent();
        event.setMetric(PrizeEventMetric.MANUAL);
        event.setUnitLabel("채팅");
        when(playerRepository.findByGroup_IdAndIdIn(1L, List.of(22L, 23L)))
            .thenReturn(List.of(player(22L, "노바"), player(23L, "민트")));

        service.update(1L, 5L, new PrizeEventCreateRequest(
            "10월 이벤트", START, END, 2, "MANUAL", " 메시지 ",
            List.of(new PrizeEventEntryRequest(22L, 430L), new PrizeEventEntryRequest(23L, 360L))
        ), SUPER, null);

        assertThat(event.getUnitLabel()).isEqualTo("메시지");
        // The old numbers go first, so a player entered again does not collide with their old row.
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(prizeEventEntryRepository);
        order.verify(prizeEventEntryRepository).deleteAllOfEvent(5L);
        ArgumentCaptor<PrizeEventEntry> saved = ArgumentCaptor.forClass(PrizeEventEntry.class);
        order.verify(prizeEventEntryRepository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(PrizeEventEntry::getEventId, PrizeEventEntry::getPlayerId, PrizeEventEntry::getScore)
            .containsExactly(tuple(5L, 22L, 430L), tuple(5L, 23L, 360L));
        ArgumentCaptor<String> details = ArgumentCaptor.forClass(String.class);
        verify(operationAuditLogService).recordPrizeEvent(
            eq(OperationAuditLogService.ACTION_PRIZE_EVENT_UPDATED), any(), any(), any(), any(), any(), details.capture()
        );
        assertThat(details.getValue()).endsWith("by=MANUAL (메시지, entries=2)");
    }

    @Test
    void movingAnEventOffManualDropsTheNumbersEnteredForIt() {
        PrizeEvent event = openEvent();
        event.setMetric(PrizeEventMetric.MANUAL);
        event.setUnitLabel("채팅");

        service.update(1L, 5L, new PrizeEventCreateRequest("10월 이벤트", START, END, 2, "POINTS", null, null), SUPER, null);

        assertThat(event.getMetric()).isEqualTo(PrizeEventMetric.POINTS);
        assertThat(event.getUnitLabel()).isNull();
        verify(prizeEventEntryRepository).deleteAllOfEvent(5L);
        verify(prizeEventEntryRepository, never()).save(any());
    }

    @Test
    void listsAManualEventsNumbersForEditingLeavingOutPlayersWhoLeft() {
        PrizeEvent event = openEvent();
        event.setMetric(PrizeEventMetric.MANUAL);
        when(prizeEventRepository.findById(5L)).thenReturn(Optional.of(event));
        Player left = player(24L, "떠난");
        left.setActive(false);
        when(prizeEventEntryRepository.findByEventIdOrderByScoreDescPlayerIdAsc(5L))
            .thenReturn(List.of(entry(22L, 427), entry(23L, 359), entry(24L, 300)));
        when(playerRepository.findAllById(List.of(22L, 23L, 24L)))
            .thenReturn(List.of(player(22L, "노바"), player(23L, "민트"), left));

        assertThat(service.entries(1L, 5L).entries())
            .extracting(PrizeEventEntryResponse::playerId, PrizeEventEntryResponse::nickname, PrizeEventEntryResponse::score)
            .containsExactly(tuple(22L, "노바", 427L), tuple(23L, "민트", 359L));
        // Another group's event is not found from this one.
        assertThatThrownBy(() -> service.entries(2L, 5L)).isInstanceOf(java.util.NoSuchElementException.class);
    }

    @Test
    void correctsAConfirmedEventBookingAPrizeThatWasLeftWithoutAnAmount() {
        PrizeEvent event = confirmedEvent();
        PrizeEventWinner first = winner(1, "A", null, 0, null);
        PrizeEventWinner second = winner(2, "C", "응원", 0, null);
        when(prizeEventWinnerRepository.findByEventIdInOrderByEventIdAscPlaceAsc(List.of(5L))).thenReturn(List.of(first, second));
        when(ledgerExpenseAdminService.createEntry(eq(1L), any(), eq(SUPER), any()))
            .thenReturn(new LedgerExpenseEntryResponse(77L, null, null, null, null, 15000, null, null, null));

        PrizeEventResponse response = service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest(
            "10월 이벤트", LocalDate.of(2026, 12, 1),
            List.of(new PrizeWinnerUpdateRequest(1, " 커피 쿠폰 ", 15000L), new PrizeWinnerUpdateRequest(2, "응원", 0L))
        ), SUPER, "YOUR_USERNAME");

        ArgumentCaptor<LedgerExpenseEntryCreateRequest> expense = ArgumentCaptor.forClass(LedgerExpenseEntryCreateRequest.class);
        verify(ledgerExpenseAdminService, times(1)).createEntry(eq(1L), expense.capture(), eq(SUPER), eq("YOUR_USERNAME"));
        assertThat(expense.getValue().entryDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(expense.getValue().category()).isEqualTo(PrizeEventService.LEDGER_CATEGORY);
        assertThat(expense.getValue().target()).isEqualTo("A");
        assertThat(expense.getValue().amount()).isEqualTo(15000L);
        assertThat(expense.getValue().memo()).isEqualTo("10월 이벤트 1위 · 커피 쿠폰");
        // The second place had nothing to book before and has nothing now.
        verify(ledgerExpenseAdminService, never()).updateEntry(any(), any(), any(), any(), any());
        verify(ledgerExpenseAdminService, never()).deleteEntry(any(), any(), any(), any());
        assertThat(first.getLedgerExpenseId()).isEqualTo(77L);
        assertThat(first.getPrize()).isEqualTo("커피 쿠폰");
        assertThat(first.getAmount()).isEqualTo(15000L);
        assertThat(event.getStatus()).isEqualTo(PrizeEventStatus.CONFIRMED);
        assertThat(response.winners())
            .extracting(PrizeWinnerResponse::place, PrizeWinnerResponse::prize, PrizeWinnerResponse::amount, PrizeWinnerResponse::ledgerLinked)
            .containsExactly(tuple(1, "커피 쿠폰", 15000L, true), tuple(2, "응원", 0L, false));
        verify(operationAuditLogService).recordPrizeEvent(
            eq(OperationAuditLogService.ACTION_PRIZE_EVENT_UPDATED), eq(SUPER), eq("YOUR_USERNAME"), eq(5L), eq(1L),
            eq("10월 이벤트"), eq("result: total 0 -> 15000 (booked 1, changed 0, removed 0)")
        );
    }

    @Test
    void correctsAPaidPrizeInTheLedgerKeepingItsDateAndTakesOneSetToNothingOut() {
        PrizeEvent event = confirmedEvent();
        PrizeEventWinner first = winner(1, "A", "커피", 15000, 77L);
        PrizeEventWinner second = winner(2, "C", null, 5000, 78L);
        PrizeEventWinner third = winner(3, "D", "응원", 1000, 79L);
        when(prizeEventWinnerRepository.findByEventIdInOrderByEventIdAscPlaceAsc(List.of(5L))).thenReturn(List.of(first, second, third));
        when(ledgerExpenseAdminService.findEntry(1L, 77L)).thenReturn(Optional.of(expense(77L, LocalDate.of(2026, 11, 1))));
        when(ledgerExpenseAdminService.findEntry(1L, 78L)).thenReturn(Optional.of(expense(78L, LocalDate.of(2026, 11, 1))));
        when(ledgerExpenseAdminService.findEntry(1L, 79L)).thenReturn(Optional.of(expense(79L, LocalDate.of(2026, 11, 1))));

        service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest(
            " 10월 포인트 이벤트 ", LocalDate.of(2026, 12, 1),
            List.of(
                new PrizeWinnerUpdateRequest(1, "커피", 20000L),
                new PrizeWinnerUpdateRequest(2, null, 0L),
                new PrizeWinnerUpdateRequest(3, "응원", 1000L)
            )
        ), SUPER, null);

        assertThat(event.getTitle()).isEqualTo("10월 포인트 이벤트");
        ArgumentCaptor<LedgerExpenseEntryUpdateRequest> changed = ArgumentCaptor.forClass(LedgerExpenseEntryUpdateRequest.class);
        verify(ledgerExpenseAdminService).updateEntry(eq(1L), eq(77L), changed.capture(), eq(SUPER), any());
        assertThat(changed.getValue().entryDate()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(changed.getValue().expenseType()).isEqualTo("VARIABLE");
        assertThat(changed.getValue().category()).isEqualTo(PrizeEventService.LEDGER_CATEGORY);
        assertThat(changed.getValue().amount()).isEqualTo(20000L);
        assertThat(changed.getValue().memo()).isEqualTo("10월 포인트 이벤트 1위 · 커피");
        verify(ledgerExpenseAdminService).deleteEntry(1L, 78L, SUPER, null);
        assertThat(second.getLedgerExpenseId()).isNull();
        assertThat(second.getAmount()).isZero();
        // Same amount and prize, but the event's new name goes into its memo.
        ArgumentCaptor<LedgerExpenseEntryUpdateRequest> renamed = ArgumentCaptor.forClass(LedgerExpenseEntryUpdateRequest.class);
        verify(ledgerExpenseAdminService).updateEntry(eq(1L), eq(79L), renamed.capture(), eq(SUPER), any());
        assertThat(renamed.getValue().memo()).isEqualTo("10월 포인트 이벤트 3위 · 응원");
        verify(ledgerExpenseAdminService, never()).createEntry(any(), any(), any(), any());
    }

    @Test
    void leavesTheLedgerAloneForAWinnerThatDidNotChange() {
        confirmedEvent();
        PrizeEventWinner first = winner(1, "A", "커피", 15000, 77L);
        when(prizeEventWinnerRepository.findByEventIdInOrderByEventIdAscPlaceAsc(List.of(5L))).thenReturn(List.of(first));
        when(ledgerExpenseAdminService.findEntry(1L, 77L)).thenReturn(Optional.of(expense(77L, LocalDate.of(2026, 11, 1))));

        service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest(
            "10월 이벤트", null, List.of(new PrizeWinnerUpdateRequest(1, "커피", 15000L))
        ), SUPER, null);

        verify(ledgerExpenseAdminService, never()).createEntry(any(), any(), any(), any());
        verify(ledgerExpenseAdminService, never()).updateEntry(any(), any(), any(), any(), any());
        verify(ledgerExpenseAdminService, never()).deleteEntry(any(), any(), any(), any());
    }

    @Test
    void booksAgainAPaidPrizeWhoseExpenseWasDeletedFromTheLedger() {
        confirmedEvent();
        PrizeEventWinner first = winner(1, "A", "커피", 15000, 77L);
        when(prizeEventWinnerRepository.findByEventIdInOrderByEventIdAscPlaceAsc(List.of(5L))).thenReturn(List.of(first));
        when(ledgerExpenseAdminService.findEntry(1L, 77L)).thenReturn(Optional.empty());
        when(ledgerExpenseAdminService.createEntry(eq(1L), any(), eq(SUPER), any()))
            .thenReturn(new LedgerExpenseEntryResponse(90L, null, null, null, null, 18000, null, null, null));

        service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest(
            "10월 이벤트", LocalDate.of(2026, 12, 1), List.of(new PrizeWinnerUpdateRequest(1, "커피", 18000L))
        ), SUPER, null);

        verify(ledgerExpenseAdminService, never()).updateEntry(any(), any(), any(), any(), any());
        assertThat(first.getLedgerExpenseId()).isEqualTo(90L);
    }

    @Test
    void correctsOnlyAConfirmedEventNamingEveryWinnerOnce() {
        PrizeEvent event = confirmedEvent();
        PrizeEventWinner first = winner(1, "A", null, 0, null);
        PrizeEventWinner second = winner(2, "C", null, 0, null);
        when(prizeEventWinnerRepository.findByEventIdInOrderByEventIdAscPlaceAsc(List.of(5L))).thenReturn(List.of(first, second));
        PrizeWinnerUpdateRequest one = new PrizeWinnerUpdateRequest(1, null, 0L);
        PrizeWinnerUpdateRequest two = new PrizeWinnerUpdateRequest(2, null, 0L);

        assertThatThrownBy(() -> service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest("t", null, List.of(one)), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest("t", null, List.of(one, one)), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest("t", null,
            List.of(one, new PrizeWinnerUpdateRequest(3, null, 0L))), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest("t", null,
            List.of(one, new PrizeWinnerUpdateRequest(2, null, -1L))), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest(" ", null, List.of(one, two)), SUPER, null))
            .isInstanceOf(IllegalArgumentException.class);
        event.setStatus(PrizeEventStatus.OPEN);
        assertThatThrownBy(() -> service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest("t", null, List.of(one, two)), SUPER, null))
            .isInstanceOf(MatchConflictException.class);
        event.setStatus(PrizeEventStatus.CANCELLED);
        assertThatThrownBy(() -> service.updateResult(1L, 5L, new PrizeEventResultUpdateRequest("t", null, List.of(one, two)), SUPER, null))
            .isInstanceOf(MatchConflictException.class);

        assertThat(event.getTitle()).isEqualTo("10월 이벤트");
        verify(prizeEventWinnerRepository, never()).save(any());
        verify(ledgerExpenseAdminService, never()).createEntry(any(), any(), any(), any());
        verify(operationAuditLogService, never()).recordPrizeEvent(any(), any(), any(), any(), any(), any(), any());
    }

    private PrizeEvent confirmedEvent() {
        PrizeEvent event = openEvent();
        event.setStatus(PrizeEventStatus.CONFIRMED);
        return event;
    }

    private static PrizeEventWinner winner(int place, String nickname, String prize, long amount, Long ledgerExpenseId) {
        PrizeEventWinner winner = new PrizeEventWinner();
        winner.setEventId(5L);
        winner.setPlace(place);
        winner.setNickname(nickname);
        winner.setPrize(prize);
        winner.setAmount(amount);
        winner.setLedgerExpenseId(ledgerExpenseId);
        return winner;
    }

    private static LedgerExpenseEntry expense(Long id, LocalDate date) {
        LedgerExpenseEntry entry = new LedgerExpenseEntry();
        ReflectionTestUtils.setField(entry, "id", id);
        entry.setGroupId(1L);
        entry.setEntryDate(date);
        entry.setExpenseType("VARIABLE");
        entry.setCategory(PrizeEventService.LEDGER_CATEGORY);
        return entry;
    }

    private static PrizeEventEntry entry(Long playerId, long score) {
        PrizeEventEntry entry = new PrizeEventEntry();
        entry.setEventId(5L);
        entry.setPlayerId(playerId);
        entry.setScore(score);
        return entry;
    }

    private static Player player(Long id, String nickname) {
        Player player = new Player();
        player.setId(id);
        player.setNickname(nickname);
        return player;
    }

    private static MatchParticipantRepository.PlayerGameCount games(Long playerId, long games) {
        return new MatchParticipantRepository.PlayerGameCount() {
            @Override
            public Long getPlayerId() {
                return playerId;
            }

            @Override
            public Long getGames() {
                return games;
            }
        };
    }

    private PrizeEvent openEvent() {
        PrizeEvent event = new PrizeEvent();
        ReflectionTestUtils.setField(event, "id", 5L);
        event.setGroupId(1L);
        event.setTitle("10월 이벤트");
        event.setPeriodStart(START);
        event.setPeriodEnd(END);
        event.setWinnerCount(2);
        when(prizeEventRepository.findForUpdate(5L, 1L)).thenReturn(Optional.of(event));
        return event;
    }

    private PointTransactionRepository.AccountPointTotal total(Long accountId, String email, long points) {
        return new PointTransactionRepository.AccountPointTotal() {
            @Override
            public Long getAccountId() {
                return accountId;
            }

            @Override
            public String getNormalizedEmail() {
                return email;
            }

            @Override
            public Long getPoints() {
                return points;
            }
        };
    }
}
