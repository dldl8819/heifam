package com.balancify.backend.service;

import com.balancify.backend.api.match.dto.MatchResultParticipantResponse;
import com.balancify.backend.api.match.dto.MatchResultRequest;
import com.balancify.backend.api.match.dto.MatchResultResponse;
import com.balancify.backend.api.match.dto.MatchResultUpdateRequest;
import com.balancify.backend.api.match.dto.ParticipantRaceRequest;
import com.balancify.backend.domain.Match;
import com.balancify.backend.domain.MatchParticipant;
import com.balancify.backend.domain.MatchSource;
import com.balancify.backend.domain.MatchStatus;
import com.balancify.backend.domain.MmrHistory;
import com.balancify.backend.domain.Player;
import com.balancify.backend.domain.PlayerTierPolicy;
import com.balancify.backend.domain.RankedMatchPolicy;
import com.balancify.backend.repository.GroupRepository;
import com.balancify.backend.repository.MatchParticipantRepository;
import com.balancify.backend.repository.MatchRepository;
import com.balancify.backend.repository.MmrHistoryRepository;
import com.balancify.backend.repository.PlayerRepository;
import com.balancify.backend.service.exception.MatchConflictException;
import com.balancify.backend.service.exception.MatchEditForbiddenException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MatchResultService {

    private static final String TEAM_HOME = "HOME";
    private static final String TEAM_AWAY = "AWAY";
    private static final String DELETED_MEMBER_LABEL = "\uD0C8\uD1F4\uD55C \uD68C\uC6D0";

    private final MatchRepository matchRepository;
    private final GroupRepository groupRepository;
    private final MatchParticipantRepository matchParticipantRepository;
    private final PlayerRepository playerRepository;
    private final MmrHistoryRepository mmrHistoryRepository;
    private final int baseKFactor;
    private final double winRateDenominator;
    private final double largeGapThreshold;
    private final double largeGapRange;
    private final double largeGapMinMultiplier;
    private final double lowTierMultiplier;
    private final double underdogUpsetBonusThreshold;
    private final double underdogUpsetBonusRange;
    private final double underdogUpsetMaxMultiplier;
    private final GroupReadCacheService groupReadCacheService;
    private final PlayerStatsRefreshService playerStatsRefreshService;
    private final long duplicateWindowMinutes;
    private final AccessControlService accessControlService;
    private final OperationAuditLogService operationAuditLogService;
    private final MatchResultEditQuotaService matchResultEditQuotaService;
    private final PointService pointService;
    private final TournamentProgressService tournamentProgressService;
    private final BalanceSeriesProgressService balanceSeriesProgressService;
    private final PredictionService predictionService;
    private final MatchEditWindow matchEditWindow;

    public MatchResultService(
        MatchRepository matchRepository,
        GroupRepository groupRepository,
        MatchParticipantRepository matchParticipantRepository,
        PlayerRepository playerRepository,
        MmrHistoryRepository mmrHistoryRepository,
        @Value("${balancify.elo.k-factor:36}") int baseKFactor,
        @Value("${balancify.elo.win-rate-denominator:800}") double winRateDenominator,
        @Value("${balancify.elo.large-gap-threshold:300}") double largeGapThreshold,
        @Value("${balancify.elo.large-gap-range:900}") double largeGapRange,
        @Value("${balancify.elo.large-gap-min-multiplier:0.6}") double largeGapMinMultiplier,
        @Value("${balancify.elo.low-tier-multiplier:0.7}") double lowTierMultiplier,
        @Value("${balancify.elo.underdog-upset-bonus-threshold:200}") double underdogUpsetBonusThreshold,
        @Value("${balancify.elo.underdog-upset-bonus-range:800}") double underdogUpsetBonusRange,
        @Value("${balancify.elo.underdog-upset-max-multiplier:1.5}") double underdogUpsetMaxMultiplier,
        @Value("${balancify.match.confirm.duplicate-window-minutes:5}") long duplicateWindowMinutes,
        GroupReadCacheService groupReadCacheService,
        PlayerStatsRefreshService playerStatsRefreshService,
        AccessControlService accessControlService,
        OperationAuditLogService operationAuditLogService,
        MatchResultEditQuotaService matchResultEditQuotaService,
        PointService pointService,
        TournamentProgressService tournamentProgressService,
        BalanceSeriesProgressService balanceSeriesProgressService,
        PredictionService predictionService,
        MatchEditWindow matchEditWindow
    ) {
        this.matchRepository = matchRepository;
        this.groupRepository = groupRepository;
        this.matchParticipantRepository = matchParticipantRepository;
        this.playerRepository = playerRepository;
        this.mmrHistoryRepository = mmrHistoryRepository;
        this.baseKFactor = baseKFactor;
        this.winRateDenominator = winRateDenominator <= 0 ? 800 : winRateDenominator;
        this.largeGapThreshold = largeGapThreshold;
        this.largeGapRange = largeGapRange <= 0 ? 900 : largeGapRange;
        this.largeGapMinMultiplier = Math.max(0.1, Math.min(1.0, largeGapMinMultiplier));
        this.lowTierMultiplier = Math.max(0.1, Math.min(1.0, lowTierMultiplier));
        this.underdogUpsetBonusThreshold = Math.max(0.0, underdogUpsetBonusThreshold);
        this.underdogUpsetBonusRange = underdogUpsetBonusRange <= 0 ? 800 : underdogUpsetBonusRange;
        this.underdogUpsetMaxMultiplier = Math.max(1.0, underdogUpsetMaxMultiplier);
        this.groupReadCacheService = groupReadCacheService;
        this.playerStatsRefreshService = playerStatsRefreshService;
        this.duplicateWindowMinutes = Math.max(1L, duplicateWindowMinutes);
        this.accessControlService = accessControlService;
        this.operationAuditLogService = operationAuditLogService;
        this.matchResultEditQuotaService = matchResultEditQuotaService;
        this.pointService = pointService;
        this.tournamentProgressService = tournamentProgressService;
        this.balanceSeriesProgressService = balanceSeriesProgressService;
        this.predictionService = predictionService;
        this.matchEditWindow = matchEditWindow;
    }

    // An import of past matches: the result is taken whoever played, tier set or not.
    @Transactional
    public MatchResultResponse processMatchResult(Long matchId, MatchResultRequest request) {
        return processMatchResultInternal(matchId, request, null, null, false, false).response();
    }

    @Transactional
    public MatchResultResponse processMatchResult(
        Long matchId,
        MatchResultRequest request,
        String recordedByEmail
    ) {
        return processMatchResult(matchId, request, recordedByEmail, null, false);
    }

    @Transactional
    public MatchResultResponse processMatchResult(
        Long matchId,
        MatchResultRequest request,
        String recordedByEmail,
        String recordedByNickname
    ) {
        return processMatchResult(matchId, request, recordedByEmail, recordedByNickname, false);
    }

    @Transactional
    public MatchResultResponse processMatchResult(
        Long matchId,
        MatchResultRequest request,
        String recordedByEmail,
        String recordedByNickname,
        boolean allowReprocess
    ) {
        return processMatchResultInternal(matchId, request, recordedByEmail, recordedByNickname, allowReprocess, true)
            .response();
    }

    @Transactional
    public MatchResultUpdateOutcome updateMatchResult(
        Long matchId,
        MatchResultUpdateRequest request,
        String recordedByEmail,
        String recordedByNickname
    ) {
        Match match = matchRepository.findByIdForUpdate(matchId)
            .orElseThrow(() -> new NoSuchElementException("Match not found: " + matchId));
        String winnerTeam = normalizeTeam(request == null ? null : request.winnerTeam());
        String previousWinnerTeam = normalizeOptionalTeam(match.getWinningTeam());
        MatchStatus currentStatus = normalizeMatchStatus(match);
        if (currentStatus == MatchStatus.CANCELLED) {
            throw new MatchConflictException("취소된 경기의 결과는 수정할 수 없습니다.");
        }

        boolean admin = accessControlService.isAdminEmail(recordedByEmail);
        boolean resultEditor = !admin && accessControlService.isMatchResultEditor(recordedByEmail);
        if (!admin && !resultEditor) {
            if (!isSameEmail(match.getResultRecordedByEmail(), recordedByEmail)) {
                throw new MatchEditForbiddenException("본인이 입력한 경기만 종족전을 수정할 수 있습니다.");
            }
            if (!Objects.equals(winnerTeam, previousWinnerTeam)) {
                throw new MatchEditForbiddenException("승리 팀 변경은 관리자만 가능합니다.");
            }
        }
        requireEditWindowOpen(match, recordedByEmail);

        ValidatedParticipants validatedParticipants = loadValidatedParticipants(matchId, match);
        RaceCompositionUpdate raceCompositionUpdate = applyRaceCompositionUpdate(
            match,
            validatedParticipants,
            request == null ? null : request.raceComposition(),
            request == null ? null : request.participantRaces()
        );

        boolean sameCompletedWinner = currentStatus == MatchStatus.COMPLETED
            && previousWinnerTeam != null
            && Objects.equals(previousWinnerTeam, winnerTeam);
        if (sameCompletedWinner && !raceCompositionUpdate.changed()) {
            return new MatchResultUpdateOutcome(
                buildExistingResultResponse(match, winnerTeam, validatedParticipants),
                null
            );
        }
        if (resultEditor) {
            matchResultEditQuotaService.reserve(recordedByEmail, matchId);
        }

        MatchResultUpdateOutcome outcome;
        if (sameCompletedWinner) {
            Long groupId = resolveGroupId(match, validatedParticipants.all());
            matchParticipantRepository.saveAll(validatedParticipants.all());
            matchRepository.save(match);
            TransactionAfterCommit.runAfterCommitAsync(groupStatsKey(groupId), () -> {
                playerStatsRefreshService.rebuildGroupStats(groupId);
                evictGroupReadCache(groupId);
            });

            outcome = new MatchResultUpdateOutcome(
                buildExistingResultResponse(match, winnerTeam, validatedParticipants),
                new MatchResultUpdateAuditSnapshot(
                    match.getId(),
                    groupId,
                    previousWinnerTeam,
                    winnerTeam,
                    raceCompositionUpdate.previousRaceComposition(),
                    raceCompositionUpdate.nextRaceComposition(),
                    raceCompositionUpdate.participantRaceChanges()
                )
            );
        } else {
            MatchResultProcessOutcome processed = processMatchResultInternal(
                matchId,
                new MatchResultRequest(winnerTeam),
                recordedByEmail,
                recordedByNickname,
                true,
                false
            );
            MatchResultUpdateAuditSnapshot winnerAudit = processed.updateAuditSnapshot();
            outcome = new MatchResultUpdateOutcome(
                processed.response(),
                new MatchResultUpdateAuditSnapshot(
                    winnerAudit.matchId(),
                    winnerAudit.groupId(),
                    winnerAudit.previousWinnerTeam(),
                    winnerAudit.nextWinnerTeam(),
                    raceCompositionUpdate.previousRaceComposition(),
                    raceCompositionUpdate.nextRaceComposition(),
                    raceCompositionUpdate.participantRaceChanges()
                )
            );
        }

        // Logged in this transaction so an edit never commits without its log, and so the editor
        // quota, which counts these logs, sees every earlier edit.
        operationAuditLogService.recordMatchResultUpdate(recordedByEmail, recordedByNickname, outcome.auditSnapshot());
        return outcome;
    }

    private MatchResultProcessOutcome processMatchResultInternal(
        Long matchId,
        MatchResultRequest request,
        String recordedByEmail,
        String recordedByNickname,
        boolean allowReprocess,
        // A first result of a balance match or a multi-balance game waits for every tier to be set.
        boolean requireAssignedTiers
    ) {
        Match match = matchRepository.findByIdForUpdate(matchId)
            .orElseThrow(() -> new NoSuchElementException("Match not found: " + matchId));

        String winnerTeam = normalizeTeam(request == null ? null : request.winnerTeam());
        String previousWinnerTeam = normalizeOptionalTeam(match.getWinningTeam());
        String normalizedRecordedByEmail = normalizeRecordedByEmail(recordedByEmail);
        String normalizedRecordedByNickname = normalizeRecordedByNickname(recordedByNickname);
        MatchStatus currentStatus = normalizeMatchStatus(match);
        boolean alreadyProcessed = hasProcessedResult(match.getWinningTeam())
            || currentStatus == MatchStatus.COMPLETED;

        if (!allowReprocess) {
            if (alreadyProcessed) {
                throw new MatchConflictException("이미 결과가 확정된 경기입니다.");
            }
            if (currentStatus != MatchStatus.CONFIRMED) {
                throw new MatchConflictException("결과 입력이 가능한 상태의 경기가 아닙니다.");
            }
        } else if (currentStatus == MatchStatus.CANCELLED) {
            throw new MatchConflictException("취소된 경기는 결과를 수정할 수 없습니다.");
        }
        if (match.getSeriesId() != null) {
            tournamentProgressService.checkResultChange(match, normalizedRecordedByEmail, !allowReprocess);
        }
        if (match.getBalanceSeriesId() != null) {
            balanceSeriesProgressService.checkResultChange(match, !allowReprocess);
        }

        ValidatedParticipants validatedParticipants = loadValidatedParticipants(matchId, match);
        if (requireAssignedTiers
            && !allowReprocess
            && match.getSeriesId() == null
            && match.getSource() != MatchSource.MANUAL) {
            List<String> unassigned = UnassignedPlayerPolicy.unassignedNicknames(
                validatedParticipants.all().stream().map(MatchParticipant::getPlayer).toList()
            );
            if (!unassigned.isEmpty()) {
                throw new MatchConflictException(UnassignedPlayerPolicy.message(unassigned));
            }
        }
        if (!alreadyProcessed) {
            rejectResultEnteredTwice(match, validatedParticipants);
        }
        applyParticipantRaces(
            match,
            validatedParticipants,
            normalizeRaceCompositionForAudit(match.getRaceComposition(), validatedParticipants.teamSize()),
            request == null ? null : request.participantRaces()
        );
        List<MatchParticipant> participants = validatedParticipants.all();
        int teamSize = validatedParticipants.teamSize();
        // A game outside any series is rated from its first result on; a correction keeps whatever
        // its first result settled, so it never rates a result from when such games were not rated.
        if (!alreadyProcessed && RankedMatchPolicy.ratesOutsideSeries(match)) {
            match.setRatedOutsideSeries(true);
        }
        boolean ratingAffecting = RankedMatchPolicy.affectsRating(match, teamSize);
        // A multi-balance series started since V88 moves ratings once, with the game that decides
        // it; its other games are recorded with no change (BalanceSeriesRatingPolicy).
        boolean movesRatings = ratingAffecting
            && (match.getBalanceSeriesId() == null || balanceSeriesProgressService.ratesGame(match, winnerTeam));
        List<MatchParticipant> homeParticipants = validatedParticipants.home();
        List<MatchParticipant> awayParticipants = validatedParticipants.away();

        double homeAverageMmr = calculateAverageMmr(homeParticipants);
        double awayAverageMmr = calculateAverageMmr(awayParticipants);
        double homeExpectedWinRate = calculateExpectedWinRate(homeAverageMmr, awayAverageMmr);
        double awayExpectedWinRate = 1.0 - homeExpectedWinRate;
        int effectiveKFactor = calculateEffectiveKFactor(participants, homeAverageMmr, awayAverageMmr);
        double outcomeMultiplier = calculateOutcomeMultiplier(winnerTeam, homeAverageMmr, awayAverageMmr);

        Map<Long, MmrHistory> existingHistoriesByPlayerId = loadHistoryMap(matchId);

        List<MmrHistory> mmrHistories = new ArrayList<>();
        Map<Long, Player> updatedPlayers = new LinkedHashMap<>();
        List<MatchResultParticipantResponse> responseParticipants = new ArrayList<>();

        for (MatchParticipant participant : participants) {
            Player player = participant.getPlayer();
            int baseMmrBefore = participant.getMmrBefore() != null
                ? safeMmr(participant.getMmrBefore())
                : safeMmr(player.getMmr());
            boolean homeSide = TEAM_HOME.equals(normalizeTeam(participant.getTeam()));
            double expected = homeSide ? homeExpectedWinRate : awayExpectedWinRate;
            double actual = winnerTeam.equals(normalizeTeam(participant.getTeam())) ? 1.0 : 0.0;

            // An unrated match (RankedMatchPolicy), or a series game that does not decide its
            // series, is still recorded in full, but leaves ratings where they are. Reprocessing
            // one that was rated before still rolls its old delta back, below.
            int rawMmrDelta = movesRatings
                ? (int) Math.round(effectiveKFactor * outcomeMultiplier * (actual - expected))
                : 0;
            int mmrAfter = safeMmr(baseMmrBefore + rawMmrDelta);
            int mmrDelta = mmrAfter - baseMmrBefore;
            int previousDelta = safeMmr(participant.getMmrDelta());
            int currentPlayerMmr = safeMmr(player.getMmr());
            int updatedPlayerMmr = safeMmr(alreadyProcessed
                ? currentPlayerMmr - previousDelta + mmrDelta
                : currentPlayerMmr + mmrDelta);

            if (participant.getRace() == null || participant.getRace().isBlank()) {
                participant.setRace(player.getRace());
            }
            participant.setMmrBefore(baseMmrBefore);
            participant.setMmrAfter(mmrAfter);
            participant.setMmrDelta(mmrDelta);

            player.applyRankedMmr(updatedPlayerMmr);
            // A first 3v3 result places a player still without a tier by their MMR, rated or not.
            if (RankedMatchPolicy.hasRatedTeamSize(teamSize) && PlayerTierPolicy.isUnassigned(player.getTier())) {
                player.setTier(PlayerTierPolicy.resolveTier(updatedPlayerMmr));
            }
            updatedPlayers.put(player.getId(), player);

            MmrHistory mmrHistory = existingHistoriesByPlayerId.get(player.getId());
            if (mmrHistory == null) {
                mmrHistory = new MmrHistory();
                mmrHistory.setPlayer(player);
                mmrHistory.setMatch(match);
            }
            mmrHistory.setBeforeMmr(baseMmrBefore);
            mmrHistory.setAfterMmr(mmrAfter);
            mmrHistory.setDelta(mmrDelta);
            mmrHistories.add(mmrHistory);

            responseParticipants.add(new MatchResultParticipantResponse(
                responsePlayerId(player),
                responseNickname(player),
                normalizeTeam(participant.getTeam()),
                resolveAssignedRace(participant),
                baseMmrBefore,
                mmrAfter,
                mmrDelta
            ));
        }

        match.setWinningTeam(winnerTeam);
        match.setStatus(MatchStatus.COMPLETED);
        if (match.getTeamSize() == null || match.getTeamSize() <= 0) {
            match.setTeamSize(teamSize);
        }
        match.setResultRecordedAt(OffsetDateTime.now());
        match.setResultRecordedByEmail(normalizedRecordedByEmail);
        match.setResultRecordedByNickname(normalizedRecordedByNickname);

        matchParticipantRepository.saveAll(participants);
        playerRepository.saveAll(new ArrayList<>(updatedPlayers.values()));
        mmrHistoryRepository.saveAll(mmrHistories);
        matchRepository.save(match);
        // The first result of a balanced 3v3 match earns its recorder a point. Manual entries do not,
        // so made-up matches cannot be used to collect points.
        if (!allowReprocess
            && RankedMatchPolicy.hasRatedTeamSize(teamSize)
            && match.getSource() == MatchSource.BALANCED
            && normalizedRecordedByEmail != null) {
            pointService.grantMatchResultPoint(normalizedRecordedByEmail, match.getId());
        }
        // Every result change settles the free predictions on the match again.
        predictionService.settle(match);
        // A tournament game moves its series on: the score, the next game, the next round.
        if (match.getSeriesId() != null) {
            tournamentProgressService.sync(match.getSeriesId());
        }
        // So does a game of a series started after a multi-balance: the score and the next game.
        if (match.getBalanceSeriesId() != null) {
            balanceSeriesProgressService.sync(match.getBalanceSeriesId(), normalizedRecordedByEmail);
        }
        Long groupId = resolveGroupId(match, participants);
        TransactionAfterCommit.runAfterCommitAsync(groupStatsKey(groupId), () -> {
            playerStatsRefreshService.rebuildGroupStats(groupId);
            evictGroupReadCache(groupId);
        });

        MatchResultResponse response = new MatchResultResponse(
            match.getId(),
            winnerTeam,
            effectiveKFactor,
            round4(homeExpectedWinRate),
            round4(awayExpectedWinRate),
            responseParticipants
        );
        MatchResultUpdateAuditSnapshot updateAuditSnapshot = allowReprocess
            ? new MatchResultUpdateAuditSnapshot(match.getId(), groupId, previousWinnerTeam, winnerTeam)
            : null;

        return new MatchResultProcessOutcome(response, updateAuditSnapshot);
    }

    private Long responsePlayerId(Player player) {
        return PlayerIdentityPolicy.responsePlayerId(player);
    }

    private String responseNickname(Player player) {
        return PlayerIdentityPolicy.responseNickname(player);
    }

    private ValidatedParticipants loadValidatedParticipants(Long matchId, Match match) {
        List<MatchParticipant> participants =
            matchParticipantRepository.findByMatchIdWithPlayerAndMatch(matchId);
        int teamSize = resolveRequiredTeamSize(match, participants);
        int requiredParticipants = teamSize * 2;
        if (participants.size() != requiredParticipants) {
            throw new IllegalArgumentException(
                "Exactly %d participants are required".formatted(requiredParticipants)
            );
        }

        List<MatchParticipant> homeParticipants = participants.stream()
            .filter(participant -> TEAM_HOME.equals(normalizeTeam(participant.getTeam())))
            .toList();
        List<MatchParticipant> awayParticipants = participants.stream()
            .filter(participant -> TEAM_AWAY.equals(normalizeTeam(participant.getTeam())))
            .toList();
        if (homeParticipants.size() != teamSize || awayParticipants.size() != teamSize) {
            throw new IllegalArgumentException(
                "Match must have %d HOME and %d AWAY participants".formatted(teamSize, teamSize)
            );
        }

        return new ValidatedParticipants(
            List.copyOf(participants),
            homeParticipants,
            awayParticipants,
            teamSize
        );
    }

    private RaceCompositionUpdate applyRaceCompositionUpdate(
        Match match,
        ValidatedParticipants participants,
        String requestedRaceComposition,
        List<ParticipantRaceRequest> requestedParticipantRaces
    ) {
        String previousRaceComposition = normalizeRaceCompositionForAudit(
            match == null ? null : match.getRaceComposition(),
            participants.teamSize()
        );
        boolean hasParticipantRaces = requestedParticipantRaces != null && !requestedParticipantRaces.isEmpty();
        if (requestedRaceComposition == null && !hasParticipantRaces) {
            return new RaceCompositionUpdate(
                previousRaceComposition,
                previousRaceComposition,
                false,
                List.of()
            );
        }
        if (requestedRaceComposition != null && requestedRaceComposition.isBlank()) {
            throw new IllegalArgumentException("raceComposition is required");
        }

        String nextRaceComposition = requestedRaceComposition == null
            ? previousRaceComposition
            : RaceCompositionPolicy.normalizeForTeamSize(requestedRaceComposition, participants.teamSize());
        if (!Objects.equals(previousRaceComposition, nextRaceComposition)) {
            rejectDuplicateRaceCompositionUpdate(
                match,
                participants,
                nextRaceComposition
            );
        }
        if (hasParticipantRaces) {
            List<ParticipantRaceChange> participantRaceChanges = applyParticipantRaces(
                match,
                participants,
                nextRaceComposition,
                requestedParticipantRaces
            );
            boolean storedCompositionChanged = !Objects.equals(nextRaceComposition, match.getRaceComposition());
            match.setRaceComposition(nextRaceComposition);
            return new RaceCompositionUpdate(
                previousRaceComposition,
                nextRaceComposition,
                storedCompositionChanged || !participantRaceChanges.isEmpty(),
                participantRaceChanges
            );
        }
        boolean matchAlreadyCanonical = Objects.equals(
            nextRaceComposition,
            match == null ? null : match.getRaceComposition()
        );
        boolean assignmentsAlreadyMatch = teamMatchesRaceComposition(
            participants.home(),
            nextRaceComposition
        ) && teamMatchesRaceComposition(
            participants.away(),
            nextRaceComposition
        );
        if (matchAlreadyCanonical && assignmentsAlreadyMatch) {
            return new RaceCompositionUpdate(
                previousRaceComposition,
                nextRaceComposition,
                false,
                List.of()
            );
        }

        assignRaceComposition(participants.home(), nextRaceComposition);
        assignRaceComposition(participants.away(), nextRaceComposition);
        match.setRaceComposition(nextRaceComposition);
        match.setRacesRecorded(false);
        return new RaceCompositionUpdate(
            previousRaceComposition,
            nextRaceComposition,
            true,
            List.of()
        );
    }

    // The recorder's account of who actually played which race; it replaces the automatic
    // assignment, so each team must still add up to the match's race composition.
    /** Sets each player's race as asked and returns what changed, by team and race only. */
    private List<ParticipantRaceChange> applyParticipantRaces(
        Match match,
        ValidatedParticipants participants,
        String raceComposition,
        List<ParticipantRaceRequest> requestedParticipantRaces
    ) {
        if (requestedParticipantRaces == null || requestedParticipantRaces.isEmpty()) {
            return List.of();
        }
        if (raceComposition == null) {
            throw new IllegalArgumentException("raceComposition is required");
        }

        Map<Long, MatchParticipant> participantsByPlayerId = new HashMap<>();
        for (MatchParticipant participant : participants.all()) {
            Player player = participant.getPlayer();
            if (player != null && player.getId() != null && !PlayerIdentityPolicy.isIdentityHidden(player)) {
                participantsByPlayerId.put(player.getId(), participant);
            }
        }

        Set<Long> seenPlayerIds = new HashSet<>();
        List<ParticipantRaceChange> changes = new ArrayList<>();
        for (ParticipantRaceRequest requested : requestedParticipantRaces) {
            Long playerId = requested == null ? null : requested.playerId();
            MatchParticipant participant = playerId == null ? null : participantsByPlayerId.get(playerId);
            if (participant == null || !seenPlayerIds.add(playerId)) {
                throw new IllegalArgumentException("선수별 종족 정보가 올바르지 않습니다.");
            }
            String race = PlayerRacePolicy.normalizeAssignedRace(requested.race());
            if (race == null) {
                throw new IllegalArgumentException("선수별 종족 정보가 올바르지 않습니다.");
            }
            String currentRace = participant.getAssignedRace() == null
                ? null
                : participant.getAssignedRace().trim().toUpperCase(Locale.ROOT);
            if (!race.equals(currentRace)) {
                participant.setAssignedRace(race);
                changes.add(new ParticipantRaceChange(participant.getTeam(), currentRace, race));
            }
        }

        if (!teamMatchesRaceComposition(participants.home(), raceComposition)
            || !teamMatchesRaceComposition(participants.away(), raceComposition)) {
            throw new IllegalArgumentException(
                "선수별 종족이 종족 조합(" + raceComposition + ")과 맞지 않습니다."
            );
        }
        match.setRacesRecorded(true);
        return changes;
    }

    private void assignRaceComposition(
        List<MatchParticipant> participants,
        String raceComposition
    ) {
        List<String> capabilities = participants.stream()
            .map(this::resolveParticipantCapability)
            .toList();
        PlayerRacePolicy.TeamRaceAssignment assignment = PlayerRacePolicy.assignToComposition(
            capabilities,
            raceComposition,
            true
        );
        if (assignment == null || assignment.assignedRaces().size() != participants.size()) {
            throw new IllegalArgumentException("선택한 종족 조합으로 매치를 구성할 수 없습니다");
        }
        for (int index = 0; index < participants.size(); index++) {
            participants.get(index).setAssignedRace(assignment.assignedRaces().get(index));
        }
    }

    private boolean teamMatchesRaceComposition(
        List<MatchParticipant> participants,
        String raceComposition
    ) {
        List<String> assignedRaces = new ArrayList<>(participants.size());
        for (MatchParticipant participant : participants) {
            String assignedRace = participant.getAssignedRace();
            if (assignedRace == null || assignedRace.isBlank()) {
                return false;
            }
            assignedRaces.add(assignedRace);
        }
        try {
            return RaceCompositionPolicy.matches(assignedRaces, raceComposition);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private String resolveParticipantCapability(MatchParticipant participant) {
        String playerCapability = participant != null && participant.getPlayer() != null
            ? PlayerRacePolicy.normalizeCapabilityOrDefault(participant.getPlayer().getRace(), "P")
            : "P";
        if (participant == null) {
            return playerCapability;
        }
        return PlayerRacePolicy.normalizeCapabilityOrDefault(participant.getRace(), playerCapability);
    }

    private String normalizeRaceCompositionForAudit(String value, int teamSize) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return RaceCompositionPolicy.normalizeForTeamSize(value, teamSize);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /**
     * A first result is refused while another match of the same two teams got its result within
     * the duplicate window: two people entering the same game a minute apart. Games of a series
     * repeat their teams on purpose and are numbered, so they are let through.
     */
    private void rejectResultEnteredTwice(Match match, ValidatedParticipants participants) {
        if (match.getSeriesId() != null || match.getBalanceSeriesId() != null) {
            return;
        }
        MatchSignaturePolicy.Signature signature = MatchSignaturePolicy.fromParticipants(participants.all());
        if (signature == null) {
            signature = MatchSignaturePolicy.fromStored(match);
        }
        boolean enteredTwice = RecentResultDuplicates.find(
            matchRepository,
            matchParticipantRepository,
            resolveGroupId(match, participants.all()),
            participants.teamSize(),
            signature,
            duplicateWindowMinutes
        ).isPresent();
        if (enteredTwice) {
            throw new MatchConflictException(RecentResultDuplicates.conflictMessage(duplicateWindowMinutes));
        }
    }

    private void rejectDuplicateRaceCompositionUpdate(
        Match match,
        ValidatedParticipants participants,
        String nextRaceComposition
    ) {
        if (match == null || match.getId() == null) {
            throw new IllegalArgumentException("Match identity is required");
        }

        Long groupId = resolveGroupId(match, participants.all());
        groupRepository.findByIdForUpdate(groupId)
            .orElseThrow(() -> new NoSuchElementException("Group not found: " + groupId));

        MatchSignaturePolicy.Signature requestedSignature =
            MatchSignaturePolicy.fromParticipants(participants.all());
        if (requestedSignature == null) {
            requestedSignature = MatchSignaturePolicy.fromStored(match);
        }
        if (requestedSignature == null) {
            throw new IllegalArgumentException("Match participant signature is required");
        }

        OffsetDateTime createdAt = match.getCreatedAt();
        if (createdAt == null) {
            throw new IllegalArgumentException("Match creation time is required");
        }
        OffsetDateTime fromInclusive = createdAt.minusMinutes(duplicateWindowMinutes);
        OffsetDateTime toInclusive = createdAt.plusMinutes(duplicateWindowMinutes);
        List<Match> duplicateCandidates = matchRepository.findRecentDuplicateCandidatesExcludingMatch(
            match.getId(),
            groupId,
            participants.teamSize(),
            requestedSignature.participantSignature(),
            nextRaceComposition,
            fromInclusive,
            toInclusive
        );

        for (Match candidate : duplicateCandidates) {
            if (candidate == null
                || candidate.getId() == null
                || Objects.equals(candidate.getId(), match.getId())
                || candidate.getStatus() == MatchStatus.CANCELLED
                || resolveDuplicateTeamSize(candidate) != participants.teamSize()
                || !Objects.equals(
                    nextRaceComposition,
                    normalizeRaceCompositionForAudit(candidate.getRaceComposition(), participants.teamSize())
                )) {
                continue;
            }

            // Games of one series repeat the same teams on purpose.
            if (match.getSeriesId() != null && Objects.equals(candidate.getSeriesId(), match.getSeriesId())) {
                continue;
            }
            if (match.getBalanceSeriesId() != null
                && Objects.equals(candidate.getBalanceSeriesId(), match.getBalanceSeriesId())) {
                continue;
            }

            OffsetDateTime candidateCreatedAt = candidate.getCreatedAt();
            if (candidateCreatedAt == null
                || candidateCreatedAt.isBefore(fromInclusive)
                || candidateCreatedAt.isAfter(toInclusive)) {
                continue;
            }

            MatchSignaturePolicy.Signature candidateSignature = MatchSignaturePolicy.fromStored(candidate);
            if (candidateSignature == null) {
                candidateSignature = MatchSignaturePolicy.fromParticipants(
                    matchParticipantRepository.findByMatchIdWithPlayerAndMatch(candidate.getId())
                );
            }
            if (requestedSignature.equals(candidateSignature)) {
                throw new MatchConflictException(GroupMatchAdminService.duplicateConflictMessage());
            }
        }
    }

    private int resolveDuplicateTeamSize(Match match) {
        Integer teamSize = match == null ? null : match.getTeamSize();
        return teamSize == null || teamSize <= 0 ? 3 : teamSize;
    }

    private MatchResultResponse buildExistingResultResponse(
        Match match,
        String winnerTeam,
        ValidatedParticipants participants
    ) {
        double homeAverageMmr = calculateAverageMmr(participants.home());
        double awayAverageMmr = calculateAverageMmr(participants.away());
        double homeExpectedWinRate = calculateExpectedWinRate(homeAverageMmr, awayAverageMmr);
        List<MatchResultParticipantResponse> responseParticipants = participants.all()
            .stream()
            .map(participant -> {
                Player player = participant.getPlayer();
                int mmrBefore = participant.getMmrBefore() == null
                    ? participantReferenceMmr(participant)
                    : safeMmr(participant.getMmrBefore());
                int mmrDelta = safeMmr(participant.getMmrDelta());
                int mmrAfter = participant.getMmrAfter() == null
                    ? safeMmr(mmrBefore + mmrDelta)
                    : safeMmr(participant.getMmrAfter());
                return new MatchResultParticipantResponse(
                    responsePlayerId(player),
                    responseNickname(player),
                    normalizeTeam(participant.getTeam()),
                    resolveAssignedRace(participant),
                    mmrBefore,
                    mmrAfter,
                    mmrDelta
                );
            })
            .toList();

        return new MatchResultResponse(
            match.getId(),
            winnerTeam,
            calculateEffectiveKFactor(participants.all(), homeAverageMmr, awayAverageMmr),
            round4(homeExpectedWinRate),
            round4(1.0 - homeExpectedWinRate),
            responseParticipants
        );
    }

    private double calculateAverageMmr(List<MatchParticipant> participants) {
        return participants.stream()
            .mapToInt(this::participantReferenceMmr)
            .average()
            .orElse(0.0);
    }

    private int participantReferenceMmr(MatchParticipant participant) {
        if (participant.getMmrBefore() != null) {
            return safeMmr(participant.getMmrBefore());
        }
        if (participant.getPlayer() != null) {
            return safeMmr(participant.getPlayer().getMmr());
        }
        return 0;
    }

    private int safeMmr(Integer mmr) {
        return mmr == null ? 0 : mmr;
    }

    private int resolveRequiredTeamSize(Match match, List<MatchParticipant> participants) {
        Integer declaredTeamSize = match.getTeamSize();
        if (declaredTeamSize != null && declaredTeamSize > 0) {
            return declaredTeamSize;
        }

        if (participants == null || participants.isEmpty() || participants.size() % 2 != 0) {
            throw new IllegalArgumentException("Match participants are invalid");
        }

        return participants.size() / 2;
    }

    /**
     * Coalescing key for a group's post-commit stats rebuild.
     *
     * <p>A rebuild recomputes the group's entire stats tables rather than applying a delta, so
     * queuing one per match result is redundant — importing a batch of matches queued one per row.
     * Keying them per group lets the executor collapse a burst into a single trailing rebuild that
     * still observes every committed result.
     */
    private static Object groupStatsKey(Long groupId) {
        return groupId == null ? null : "group-stats-rebuild:" + groupId;
    }


    private boolean hasProcessedResult(String winningTeam) {
        return winningTeam != null && !winningTeam.isBlank();
    }

    private MatchStatus normalizeMatchStatus(Match match) {
        if (match.getStatus() != null) {
            return match.getStatus();
        }
        if (hasProcessedResult(match.getWinningTeam())) {
            return MatchStatus.COMPLETED;
        }
        return MatchStatus.CONFIRMED;
    }

    private Map<Long, MmrHistory> loadHistoryMap(Long matchId) {
        Map<Long, MmrHistory> histories = new HashMap<>();
        List<MmrHistory> matchedHistories = mmrHistoryRepository.findByMatch_Id(matchId);
        if (matchedHistories == null) {
            return histories;
        }
        for (MmrHistory history : matchedHistories) {
            if (history.getPlayer() == null || history.getPlayer().getId() == null) {
                continue;
            }
            histories.put(history.getPlayer().getId(), history);
        }
        return histories;
    }

    private double calculateExpectedWinRate(double homeAverageMmr, double awayAverageMmr) {
        double ratingGap = (awayAverageMmr - homeAverageMmr) / winRateDenominator;
        return 1.0 / (1.0 + Math.pow(10.0, ratingGap));
    }

    private int calculateEffectiveKFactor(
        List<MatchParticipant> participants,
        double homeAverageMmr,
        double awayAverageMmr
    ) {
        double teamGap = Math.abs(homeAverageMmr - awayAverageMmr);
        double gapMultiplier = 1.0;
        if (teamGap > largeGapThreshold) {
            double progressed = (teamGap - largeGapThreshold) / largeGapRange;
            gapMultiplier = Math.max(largeGapMinMultiplier, 1.0 - progressed);
        }

        boolean containsLowTier = participants.stream()
            .map(this::participantReferenceMmr)
            .anyMatch(PlayerTierPolicy::isLowTier);
        double tierMultiplier = containsLowTier ? lowTierMultiplier : 1.0;

        int effective = (int) Math.round(baseKFactor * gapMultiplier * tierMultiplier);
        return Math.max(4, effective);
    }

    private double calculateOutcomeMultiplier(
        String winnerTeam,
        double homeAverageMmr,
        double awayAverageMmr
    ) {
        double winnerAverageMmr = TEAM_HOME.equals(winnerTeam) ? homeAverageMmr : awayAverageMmr;
        double loserAverageMmr = TEAM_HOME.equals(winnerTeam) ? awayAverageMmr : homeAverageMmr;
        if (winnerAverageMmr >= loserAverageMmr) {
            return 1.0;
        }

        double upsetGap = loserAverageMmr - winnerAverageMmr;
        if (upsetGap <= underdogUpsetBonusThreshold) {
            return 1.0;
        }

        double progressed = Math.min(1.0, (upsetGap - underdogUpsetBonusThreshold) / underdogUpsetBonusRange);
        return 1.0 + ((underdogUpsetMaxMultiplier - 1.0) * progressed);
    }

    private String resolveAssignedRace(MatchParticipant participant) {
        if (participant == null) {
            return null;
        }

        try {
            if (participant.getAssignedRace() != null && !participant.getAssignedRace().isBlank()) {
                return PlayerRacePolicy.normalizeAssignedRace(participant.getAssignedRace());
            }
            if (participant.getRace() != null && participant.getRace().length() == 1) {
                return PlayerRacePolicy.normalizeAssignedRace(participant.getRace());
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return null;
    }

    private double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private String normalizeTeam(String team) {
        if (team == null || team.isBlank()) {
            throw new IllegalArgumentException("winnerTeam must be HOME or AWAY");
        }

        String normalized = team.trim().toUpperCase(Locale.ROOT);
        if (!TEAM_HOME.equals(normalized) && !TEAM_AWAY.equals(normalized)) {
            throw new IllegalArgumentException("winnerTeam must be HOME or AWAY");
        }

        return normalized;
    }

    private String normalizeOptionalTeam(String team) {
        if (team == null || team.isBlank()) {
            return null;
        }

        String normalized = team.trim().toUpperCase(Locale.ROOT);
        if (!TEAM_HOME.equals(normalized) && !TEAM_AWAY.equals(normalized)) {
            return null;
        }
        return normalized;
    }

    private String normalizeRecordedByEmail(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private boolean isSameEmail(String storedEmail, String actorEmail) {
        String normalizedStoredEmail = normalizeRecordedByEmail(storedEmail);
        String normalizedActorEmail = normalizeRecordedByEmail(actorEmail);
        return normalizedStoredEmail != null && normalizedStoredEmail.equals(normalizedActorEmail);
    }

    private String normalizeRecordedByNickname(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.length() > 100) {
            return normalized.substring(0, 100);
        }
        return normalized;
    }

    /**
     * Calls off a match that was set up but not played, such as when a player drops out after
     * "경기 확정". The match goes with everyone's predictions on it, so only whoever set it up, or
     * an admin, may call it off; nothing else was touched by it yet. A match with a result is
     * deleted by admins instead, and a series game is called off with its series.
     */
    @Transactional
    public DeletedMatchAuditSnapshot cancelUnplayedMatch(Long matchId, String actorEmail) {
        Match match = matchRepository.findByIdForUpdate(matchId)
            .orElseThrow(() -> new NoSuchElementException("Match not found: " + matchId));
        // A match from before creators were kept names nobody, so only admins call those off.
        if (!accessControlService.isAdminEmail(actorEmail)
            && !isSameEmail(match.getCreatedByEmail(), actorEmail)) {
            throw new MatchEditForbiddenException("경기를 확정한 사람이나 운영진만 취소할 수 있습니다.");
        }
        if (hasProcessedResult(match.getWinningTeam())) {
            throw new MatchConflictException("이미 결과가 입력된 경기는 취소할 수 없습니다.");
        }
        if (match.getSeriesId() != null || match.getBalanceSeriesId() != null) {
            throw new MatchConflictException("시리즈 경기는 시리즈에서 취소해 주세요.");
        }
        return deleteMatch(matchId);
    }

    /**
     * Calls off a match set up before the given time that nobody entered a result for: the
     * clean-up of matches left waiting (UnplayedMatchCleanupService). It is checked again under the
     * lock, so a result that went in meanwhile, a series game or a match already called off is left
     * alone and nothing is returned.
     */
    @Transactional
    public Optional<DeletedMatchAuditSnapshot> cancelUnplayedMatchSetUpBefore(Long matchId, OffsetDateTime setUpBefore) {
        Match match = matchRepository.findByIdForUpdate(matchId).orElse(null);
        if (match == null
            || match.getStatus() != MatchStatus.CONFIRMED
            || hasProcessedResult(match.getWinningTeam())
            || match.getSeriesId() != null
            || match.getBalanceSeriesId() != null
            || match.getCreatedAt() == null
            || !match.getCreatedAt().isBefore(setUpBefore)) {
            return Optional.empty();
        }
        return Optional.of(deleteMatch(matchId));
    }

    /**
     * An admin deleting a match from the results page: held to the same 48 hours as an edit
     * (MatchEditWindow) unless they are a super admin. Other removals (a match called off before
     * its result, a series cancelled) go through deleteMatch directly.
     */
    @Transactional
    public DeletedMatchAuditSnapshot deleteMatchAs(Long matchId, String actorEmail) {
        Match match = matchRepository.findByIdForUpdate(matchId)
            .orElseThrow(() -> new NoSuchElementException("Match not found: " + matchId));
        requireEditWindowOpen(match, actorEmail);
        return deleteMatch(matchId);
    }

    private void requireEditWindowOpen(Match match, String actorEmail) {
        if (!matchEditWindow.isOpen(match) && !accessControlService.isSuperAdminEmail(actorEmail)) {
            throw new MatchEditForbiddenException(MatchEditWindow.CLOSED_MESSAGE);
        }
    }

    @Transactional
    public DeletedMatchAuditSnapshot deleteMatch(Long matchId) {
        // Locked like a result entry, so a result confirmation either lands before the points are
        // taken back below or finds the match gone.
        Match match = matchRepository.findByIdForUpdate(matchId)
            .orElseThrow(() -> new NoSuchElementException("Match not found: " + matchId));
        OffsetDateTime playedAt = match.getPlayedAt();
        Long seriesId = match.getSeriesId();
        if (seriesId != null) {
            tournamentProgressService.checkDeletion(match);
        }
        Long balanceSeriesId = match.getBalanceSeriesId();
        if (balanceSeriesId != null) {
            balanceSeriesProgressService.checkDeletion(match);
        }

        List<MatchParticipant> participants =
            matchParticipantRepository.findByMatchIdWithPlayerAndMatch(matchId);
        Long groupId = resolveGroupId(match, participants);

        Map<Long, Player> playersToUpdate = new LinkedHashMap<>();
        boolean matchHadResult = hasProcessedResult(match.getWinningTeam());
        for (MatchParticipant participant : participants) {
            Player player = participant.getPlayer();
            if (player == null || player.getId() == null) {
                continue;
            }

            int currentMmr = safeMmr(player.getMmr());
            int rollbackDelta = safeMmr(participant.getMmrDelta());
            player.applyRankedMmr(currentMmr - rollbackDelta);
            playersToUpdate.put(player.getId(), player);
        }

        if (!playersToUpdate.isEmpty()) {
            playerRepository.saveAll(new ArrayList<>(playersToUpdate.values()));
        }

        mmrHistoryRepository.deleteByMatch_Id(matchId);
        pointService.reverseMatchResultPoints(matchId);
        pointService.reverseMatchConfirmPoints(matchId);
        predictionService.revoke(matchId);
        matchParticipantRepository.deleteByMatch_Id(matchId);
        matchRepository.delete(match);
        if (seriesId != null) {
            tournamentProgressService.sync(seriesId);
        }
        if (balanceSeriesId != null) {
            balanceSeriesProgressService.sync(balanceSeriesId);
        }
        TransactionAfterCommit.runAfterCommitAsync(groupStatsKey(groupId), () -> {
            playerStatsRefreshService.rebuildGroupStats(groupId);
            evictGroupReadCache(groupId);
        });

        return new DeletedMatchAuditSnapshot(matchId, groupId, playedAt, matchHadResult);
    }

    private Long resolveGroupId(Match match, List<MatchParticipant> participants) {
        if (match != null && match.getGroup() != null && match.getGroup().getId() != null) {
            return match.getGroup().getId();
        }
        if (participants == null) {
            return null;
        }
        return participants.stream()
            .map(MatchParticipant::getPlayer)
            .filter(player -> player != null && player.getGroup() != null && player.getGroup().getId() != null)
            .map(player -> player.getGroup().getId())
            .findFirst()
            .orElse(null);
    }

    private void evictGroupReadCache(Long groupId) {
        if (groupId == null) {
            return;
        }
        groupReadCacheService.evictGroup(groupId);
    }

    public record DeletedMatchAuditSnapshot(
        Long matchId,
        Long groupId,
        OffsetDateTime playedAt,
        boolean hadResult
    ) {
    }

    public record MatchResultUpdateOutcome(
        MatchResultResponse response,
        MatchResultUpdateAuditSnapshot auditSnapshot
    ) {
    }

    /**
     * One player's race changed by an edit: the team and the races, never who. The audit log keeps
     * match entries after an account is deleted, so it must not hold a player's name.
     */
    public record ParticipantRaceChange(String team, String previousRace, String nextRace) {
    }

    public record MatchResultUpdateAuditSnapshot(
        Long matchId,
        Long groupId,
        String previousWinnerTeam,
        String nextWinnerTeam,
        String previousRaceComposition,
        String nextRaceComposition,
        List<ParticipantRaceChange> participantRaceChanges
    ) {
        public MatchResultUpdateAuditSnapshot {
            participantRaceChanges = participantRaceChanges == null ? List.of() : List.copyOf(participantRaceChanges);
        }

        public MatchResultUpdateAuditSnapshot(
            Long matchId,
            Long groupId,
            String previousWinnerTeam,
            String nextWinnerTeam,
            String previousRaceComposition,
            String nextRaceComposition
        ) {
            this(
                matchId,
                groupId,
                previousWinnerTeam,
                nextWinnerTeam,
                previousRaceComposition,
                nextRaceComposition,
                List.of()
            );
        }

        public MatchResultUpdateAuditSnapshot(
            Long matchId,
            Long groupId,
            String previousWinnerTeam,
            String nextWinnerTeam
        ) {
            this(matchId, groupId, previousWinnerTeam, nextWinnerTeam, null, null, List.of());
        }

        public boolean participantRacesChanged() {
            return !participantRaceChanges.isEmpty();
        }
    }

    private record MatchResultProcessOutcome(
        MatchResultResponse response,
        MatchResultUpdateAuditSnapshot updateAuditSnapshot
    ) {
    }

    private record ValidatedParticipants(
        List<MatchParticipant> all,
        List<MatchParticipant> home,
        List<MatchParticipant> away,
        int teamSize
    ) {
    }

    private record RaceCompositionUpdate(
        String previousRaceComposition,
        String nextRaceComposition,
        boolean changed,
        List<ParticipantRaceChange> participantRaceChanges
    ) {
    }

}
