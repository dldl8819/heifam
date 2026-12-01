package com.balancify.backend.service;

import com.balancify.backend.api.admin.dto.OperationAuditLogPageResponse;
import com.balancify.backend.api.admin.dto.OperationAuditLogResponse;
import com.balancify.backend.domain.LedgerExpenseEntry;
import com.balancify.backend.domain.LedgerServerCost;
import com.balancify.backend.domain.LedgerIncomeEntry;
import com.balancify.backend.domain.Notice;
import com.balancify.backend.domain.OperationAuditLog;
import com.balancify.backend.domain.Player;
import com.balancify.backend.repository.OperationAuditLogRepository;
import jakarta.persistence.criteria.Predicate;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperationAuditLogService {

    public static final String ACTION_PLAYER_REGISTERED = "PLAYER_REGISTERED";
    // Kept name for backward compatibility with existing logs/filters: means race-only changes now
    // that nickname-only changes are split into ACTION_PLAYER_NICKNAME_UPDATED below.
    public static final String ACTION_PLAYER_REGISTRATION_UPDATED = "PLAYER_REGISTRATION_UPDATED";
    public static final String ACTION_PLAYER_NICKNAME_UPDATED = "PLAYER_NICKNAME_UPDATED";
    public static final String ACTION_PLAYER_PROFILE_UPDATED = "PLAYER_PROFILE_UPDATED";
    public static final String ACTION_PLAYER_REACTIVATED_BY_REGISTRATION = "PLAYER_REACTIVATED_BY_REGISTRATION";
    public static final String ACTION_PLAYER_TIER_UPDATED = "PLAYER_TIER_UPDATED";
    public static final String ACTION_PLAYER_DEACTIVATED = "PLAYER_DEACTIVATED";
    public static final String ACTION_PLAYER_REACTIVATED = "PLAYER_REACTIVATED";
    public static final String ACTION_PLAYER_DORMANT = "PLAYER_DORMANT";
    public static final String ACTION_PLAYER_WOKEN = "PLAYER_WOKEN";
    public static final String ACTION_MATCH_DELETED = "MATCH_DELETED";
    // Shown as the actor of what the server does on its own, such as calling off matches left waiting.
    static final String AUTOMATIC_ACTOR_NICKNAME = "자동 정리";
    public static final String ACTION_MATCH_RESULT_UPDATED = "MATCH_RESULT_UPDATED";
    public static final String ACTION_NOTICE_POSTED = "NOTICE_POSTED";
    public static final String ACTION_NOTICE_UPDATED = "NOTICE_UPDATED";
    public static final String ACTION_NOTICE_DELETED = "NOTICE_DELETED";
    public static final String ACTION_LEDGER_INCOME_ADDED = "LEDGER_INCOME_ADDED";
    public static final String ACTION_LEDGER_INCOME_UPDATED = "LEDGER_INCOME_UPDATED";
    public static final String ACTION_LEDGER_INCOME_DELETED = "LEDGER_INCOME_DELETED";
    public static final String ACTION_LEDGER_INCOME_IMPORTED = "LEDGER_INCOME_IMPORTED";
    public static final String ACTION_LEDGER_EXPENSE_ADDED = "LEDGER_EXPENSE_ADDED";
    public static final String ACTION_LEDGER_EXPENSE_UPDATED = "LEDGER_EXPENSE_UPDATED";
    public static final String ACTION_LEDGER_EXPENSE_DELETED = "LEDGER_EXPENSE_DELETED";
    public static final String ACTION_LEDGER_EXPENSE_IMPORTED = "LEDGER_EXPENSE_IMPORTED";
    public static final String ACTION_LEDGER_SERVER_COST_ADDED = "LEDGER_SERVER_COST_ADDED";
    public static final String ACTION_LEDGER_SERVER_COST_UPDATED = "LEDGER_SERVER_COST_UPDATED";
    public static final String ACTION_LEDGER_SERVER_COST_DELETED = "LEDGER_SERVER_COST_DELETED";
    public static final String ACTION_TOURNAMENT_CREATED = "TOURNAMENT_CREATED";
    public static final String ACTION_TOURNAMENT_CANCELLED = "TOURNAMENT_CANCELLED";
    public static final String ACTION_BALANCE_SERIES_STARTED = "BALANCE_SERIES_STARTED";
    public static final String ACTION_BALANCE_SERIES_CANCELLED = "BALANCE_SERIES_CANCELLED";
    public static final String ACTION_PREDICTIONS_CLOSED = "PREDICTIONS_CLOSED";
    public static final String ACTION_PRIZE_EVENT_CREATED = "PRIZE_EVENT_CREATED";
    public static final String ACTION_PRIZE_EVENT_CONFIRMED = "PRIZE_EVENT_CONFIRMED";
    public static final String ACTION_PRIZE_EVENT_CANCELLED = "PRIZE_EVENT_CANCELLED";
    public static final String ACTION_PRIZE_EVENT_DELETED = "PRIZE_EVENT_DELETED";
    public static final String ACTION_PRIZE_EVENT_UPDATED = "PRIZE_EVENT_UPDATED";
    public static final String ACTION_PRIZE_DRAW_SAVED = "PRIZE_DRAW_SAVED";
    public static final String ACTION_PRIZE_DRAW_DELETED = "PRIZE_DRAW_DELETED";
    public static final String ACTION_CAPTAIN_DRAFT_DELETED = "CAPTAIN_DRAFT_DELETED";
    public static final String ACTION_ACCESS_PEOPLE_GROUPED = "ACCESS_PEOPLE_GROUPED";
    public static final String ACTION_ACCESS_PEOPLE_RENAMED = "ACCESS_PEOPLE_RENAMED";
    public static final String ACTION_ACCESS_PEOPLE_UNGROUPED = "ACCESS_PEOPLE_UNGROUPED";

    private static final int MAX_PAGE_SIZE = 200;
    static final List<String> ADMIN_VISIBLE_ACTOR_ROLES = List.of(
        AccessControlService.ACTOR_ROLE_RESULT_EDITOR,
        AccessControlService.ACTOR_ROLE_ADMIN
    );
    // Tier changes write "mmr=<before> -> <after>" into their details (recordPlayerTierUpdate).
    private static final String MMR_DETAILS_PATTERN = "%mmr=%";
    private static final Pattern MMR_DETAILS_PART = Pattern.compile("(?:,\\s*)?mmr=[^,]*");

    private final OperationAuditLogRepository operationAuditLogRepository;
    private final AccessControlService accessControlService;
    private final Clock clock;

    @Autowired
    public OperationAuditLogService(
        OperationAuditLogRepository operationAuditLogRepository,
        AccessControlService accessControlService
    ) {
        this(operationAuditLogRepository, accessControlService, Clock.systemUTC());
    }

    OperationAuditLogService(
        OperationAuditLogRepository operationAuditLogRepository,
        AccessControlService accessControlService,
        Clock clock
    ) {
        this.operationAuditLogRepository = operationAuditLogRepository;
        this.accessControlService = accessControlService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional(readOnly = true)
    public List<OperationAuditLogResponse> getRecentLogs(int limit) {
        return getLogs(0, limit).items();
    }

    @Transactional(readOnly = true)
    public OperationAuditLogPageResponse getLogs(int page, int size) {
        return getLogs(page, size, OperationAuditLogFilter.empty());
    }

    @Transactional(readOnly = true)
    public OperationAuditLogPageResponse getLogs(int page, int size, OperationAuditLogFilter filter) {
        return getLogs(page, size, filter, ReadScope.EVERYTHING);
    }

    /**
     * What an admin who is not a super admin reads: the work of the members granted result editing
     * and of the admins, their own included, but not a super admin's or a member's. Entries written
     * before roles were recorded have none and stay out. An admin without MMR access gets every MMR
     * figure taken out of the details and cannot find one by searching them; and no admin can search
     * by an actor's email, only by the name shown.
     */
    @Transactional(readOnly = true)
    public OperationAuditLogPageResponse getAdminLogs(
        int page,
        int size,
        OperationAuditLogFilter filter,
        boolean canViewMmr
    ) {
        return getLogs(page, size, filter, new ReadScope(ADMIN_VISIBLE_ACTOR_ROLES, false, !canViewMmr));
    }

    private OperationAuditLogPageResponse getLogs(
        int page,
        int size,
        OperationAuditLogFilter filter,
        ReadScope scope
    ) {
        int normalizedPage = Math.max(0, page);
        int normalizedLimit = Math.max(1, Math.min(MAX_PAGE_SIZE, size));
        PageRequest pageRequest = PageRequest.of(
            normalizedPage,
            normalizedLimit,
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
        );
        OperationAuditLogFilter normalizedFilter = filter == null ? OperationAuditLogFilter.empty() : filter;
        OffsetDateTime retentionCutoff = OffsetDateTime.now(clock)
            .minusYears(OperationAuditRetentionService.RETENTION_YEARS);
        Page<OperationAuditLog> logs = normalizedFilter.isEmpty() && scope.actorRoles() == null
            ? operationAuditLogRepository
                .findAllByCreatedAtGreaterThanEqualOrderByCreatedAtDescIdDesc(retentionCutoff, pageRequest)
            : operationAuditLogRepository.findAll(
                buildSpecification(normalizedFilter, retentionCutoff, scope),
                pageRequest
            );
        // Whoever acted with an email grouped as one person shows as that person, earlier entries included.
        Set<String> actors = new HashSet<>();
        logs.forEach(log -> {
            String actorEmail = trimToNull(log.getActorEmail());
            if (actorEmail != null) {
                actors.add(actorEmail.toLowerCase(Locale.ROOT));
            }
        });
        Map<String, String> personNames = actors.isEmpty() ? Map.of() : accessControlService.resolveGroupedNames(actors);
        List<OperationAuditLogResponse> items = logs
            .stream()
            .map(log -> toResponse(log, personNames, scope.hideMmr()))
            .toList();
        return new OperationAuditLogPageResponse(
            items,
            logs.getNumber(),
            logs.getSize(),
            logs.getTotalElements(),
            logs.getTotalPages(),
            logs.isFirst(),
            logs.isLast()
        );
    }

    private Specification<OperationAuditLog> buildSpecification(
        OperationAuditLogFilter filter,
        OffsetDateTime retentionCutoff,
        ReadScope scope
    ) {
        return (root, query, criteriaBuilder) -> {
            List<Predicate> predicates = new ArrayList<>();

            predicates.add(criteriaBuilder.greaterThanOrEqualTo(
                root.<OffsetDateTime>get("createdAt"),
                retentionCutoff
            ));

            if (scope.actorRoles() != null) {
                predicates.add(root.get("actorRole").in(scope.actorRoles()));
            }

            if (filter.fromDate() != null) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(
                    root.<OffsetDateTime>get("createdAt"),
                    filter.fromDate().atStartOfDay().atOffset(filter.zoneOffset())
                ));
            }
            if (filter.toDate() != null) {
                predicates.add(criteriaBuilder.lessThan(
                    root.<OffsetDateTime>get("createdAt"),
                    filter.toDate().plusDays(1).atStartOfDay().atOffset(filter.zoneOffset())
                ));
            }

            String actor = toLikePattern(filter.actor());
            if (actor != null) {
                Predicate byNickname =
                    criteriaBuilder.like(criteriaBuilder.lower(root.get("actorNickname")), actor, '\\');
                // Matching emails would let a reader spell out another admin's address a letter at a time.
                predicates.add(scope.searchActorEmail()
                    ? criteriaBuilder.or(
                        criteriaBuilder.like(criteriaBuilder.lower(root.get("actorEmail")), actor, '\\'),
                        byNickname
                    )
                    : byNickname);
            }

            String action = normalizeActionFilter(filter.action());
            if (action != null) {
                predicates.add(criteriaBuilder.equal(root.get("action"), action));
            }

            String content = toLikePattern(filter.content());
            if (content != null) {
                Predicate byDetails =
                    criteriaBuilder.like(criteriaBuilder.lower(root.get("details")), content, '\\');
                if (scope.hideMmr()) {
                    // Searching details that hold an MMR would tell which figure they hold, so they are left out.
                    byDetails = criteriaBuilder.and(
                        criteriaBuilder.notLike(criteriaBuilder.lower(root.get("details")), MMR_DETAILS_PATTERN, '\\'),
                        byDetails
                    );
                }
                predicates.add(criteriaBuilder.or(
                    criteriaBuilder.like(criteriaBuilder.lower(root.get("action")), content, '\\'),
                    criteriaBuilder.like(criteriaBuilder.lower(root.get("summary")), content, '\\'),
                    byDetails
                ));
            }

            String target = toLikePattern(filter.target());
            if (target != null) {
                List<Predicate> targetPredicates = new ArrayList<>();
                targetPredicates.add(criteriaBuilder.like(criteriaBuilder.lower(root.get("targetType")), target, '\\'));
                targetPredicates.add(criteriaBuilder.like(criteriaBuilder.lower(root.get("targetLabel")), target, '\\'));
                Long targetId = parseLong(filter.target());
                if (targetId != null) {
                    targetPredicates.add(criteriaBuilder.equal(root.get("targetId"), targetId));
                }
                predicates.add(criteriaBuilder.or(targetPredicates.toArray(Predicate[]::new)));
            }

            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    @Transactional
    public void recordPlayerRegistration(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Player player,
        boolean created,
        boolean reactivated
    ) {
        if (player == null) {
            return;
        }

        String action = created
            ? ACTION_PLAYER_REGISTERED
            : reactivated
                ? ACTION_PLAYER_REACTIVATED_BY_REGISTRATION
                : ACTION_PLAYER_REGISTRATION_UPDATED;
        String summary = switch (action) {
            case ACTION_PLAYER_REGISTERED -> "선수 등록";
            case ACTION_PLAYER_REACTIVATED_BY_REGISTRATION -> "비활성 선수 재등록";
            default -> "선수 등록 정보 갱신";
        };

        OperationAuditLog log = baseLog(actorEmail, actorNickname, action, "PLAYER", player.getId(), player.getNickname(), groupId);
        log.setSummary(summary);
        log.setDetails(buildPlayerDetails(player));
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordPlayerProfileUpdate(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Player player,
        String previousNickname,
        String nextNickname,
        String previousRace,
        String nextRace
    ) {
        if (player == null) {
            return;
        }

        boolean nicknameChanged = hasAuditChange(previousNickname, nextNickname);
        boolean raceChanged = hasAuditChange(previousRace, nextRace);
        if (!nicknameChanged && !raceChanged) {
            return;
        }

        String action = nicknameChanged && raceChanged
            ? ACTION_PLAYER_PROFILE_UPDATED
            : nicknameChanged
                ? ACTION_PLAYER_NICKNAME_UPDATED
                : ACTION_PLAYER_REGISTRATION_UPDATED;
        String summary = nicknameChanged && raceChanged
            ? "선수 정보 수정"
            : nicknameChanged
                ? "닉네임 수정"
                : "종족 수정";

        OperationAuditLog log = baseLog(
            actorEmail,
            actorNickname,
            action,
            "PLAYER",
            player.getId(),
            player.getNickname(),
            groupId
        );
        log.setSummary(summary);
        log.setDetails(buildPlayerProfileUpdateDetails(previousNickname, nextNickname, previousRace, nextRace));
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordPlayerTierUpdate(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Player player,
        String previousTier,
        String nextTier,
        Integer previousMmr,
        Integer nextMmr
    ) {
        if (player == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail,
            actorNickname,
            ACTION_PLAYER_TIER_UPDATED,
            "PLAYER",
            player.getId(),
            player.getNickname(),
            groupId
        );
        log.setSummary("티어 수정");
        log.setDetails(
            "tier=" + formatTierForAudit(previousTier) + " -> " + formatTierForAudit(nextTier)
                + ", mmr=" + formatMmrForAudit(previousMmr) + " -> " + formatMmrForAudit(nextMmr)
        );
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordPlayerActivityUpdate(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Player player,
        boolean previousActive,
        boolean nextActive
    ) {
        if (player == null || previousActive == nextActive) {
            return;
        }

        String action = nextActive ? ACTION_PLAYER_REACTIVATED : ACTION_PLAYER_DEACTIVATED;
        OperationAuditLog log = baseLog(
            actorEmail,
            actorNickname,
            action,
            "PLAYER",
            nextActive ? player.getId() : null,
            nextActive ? player.getNickname() : PlayerIdentityPolicy.HIDDEN_MEMBER_LABEL,
            groupId
        );
        log.setSummary(nextActive ? "복구" : "비활성");
        log.setDetails(nextActive
            ? "status=" + formatActiveStatus(previousActive) + " -> " + formatActiveStatus(true)
            : null);
        operationAuditLogRepository.save(log);
    }

    /** An admin set a player aside (휴면) or woke them. The nickname stays visible, so it is kept. */
    @Transactional
    public void recordPlayerDormancyUpdate(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Player player,
        boolean dormant
    ) {
        if (player == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail,
            actorNickname,
            dormant ? ACTION_PLAYER_DORMANT : ACTION_PLAYER_WOKEN,
            "PLAYER",
            player.getId(),
            player.getNickname(),
            groupId
        );
        log.setSummary(dormant ? "휴면 처리" : "휴면 해제");
        operationAuditLogRepository.save(log);
    }

    /** A super admin grouped emails as one person, renamed one, or took an email out. Counts only, no emails. */
    @Transactional
    public void recordAccessPeople(
        String action,
        String actorEmail,
        String actorNickname,
        Long personId,
        String displayName,
        String details
    ) {
        OperationAuditLog log = baseLog(actorEmail, actorNickname, action, "ACCESS_PERSON", personId, displayName, null);
        log.setSummary(switch (action) {
            case ACTION_ACCESS_PEOPLE_GROUPED -> "같은 사람으로 묶기";
            case ACTION_ACCESS_PEOPLE_RENAMED -> "대표 이름 바꾸기";
            default -> "묶음에서 이메일 빼기";
        });
        log.setDetails(details);
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordMatchDeletion(
        String actorEmail,
        String actorNickname,
        MatchResultService.DeletedMatchAuditSnapshot snapshot
    ) {
        if (snapshot == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail,
            actorNickname,
            ACTION_MATCH_DELETED,
            "MATCH",
            snapshot.matchId(),
            snapshot.matchId() == null ? null : "#" + snapshot.matchId(),
            snapshot.groupId()
        );
        // A match that goes before it had a result was called off, not undone.
        log.setSummary(snapshot.hadResult() ? "경기 삭제" : "경기 취소 (결과 입력 전)");
        log.setDetails("matchId=" + snapshot.matchId() + ", deletedAt=" + log.getCreatedAt());
        operationAuditLogRepository.save(log);
    }

    /**
     * A match the clean-up called off after it went the given hours without a result. Nobody asked
     * for it, so there is no actor email; the audit page shows the actor name instead.
     */
    @Transactional
    public void recordAutomaticMatchCancellation(MatchResultService.DeletedMatchAuditSnapshot snapshot, long afterHours) {
        if (snapshot == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            null,
            AUTOMATIC_ACTOR_NICKNAME,
            ACTION_MATCH_DELETED,
            "MATCH",
            snapshot.matchId(),
            snapshot.matchId() == null ? null : "#" + snapshot.matchId(),
            snapshot.groupId()
        );
        log.setSummary("경기 자동 취소 (결과 없이 " + afterHours + "시간)");
        log.setDetails("matchId=" + snapshot.matchId() + ", setUpAt=" + snapshot.playedAt() + ", deletedAt=" + log.getCreatedAt());
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordMatchResultUpdate(
        String actorEmail,
        String actorNickname,
        MatchResultService.MatchResultUpdateAuditSnapshot snapshot
    ) {
        if (snapshot == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail,
            actorNickname,
            ACTION_MATCH_RESULT_UPDATED,
            "MATCH",
            snapshot.matchId(),
            snapshot.matchId() == null ? null : "#" + snapshot.matchId(),
            snapshot.groupId()
        );
        boolean winnerChanged = !formatTeamForAudit(snapshot.previousWinnerTeam())
            .equals(formatTeamForAudit(snapshot.nextWinnerTeam()));
        // An edit that keeps the winner only corrects the races played.
        log.setSummary(winnerChanged ? "경기 결과 수정" : "경기 종족 수정");
        log.setDetails(describeMatchResultUpdate(snapshot, winnerChanged));
        operationAuditLogRepository.save(log);
    }

    // Only what changed, in words an admin reads: the winner, the race composition, and how many
    // players of each team moved from which race to which. No player is named (see ParticipantRaceChange).
    private String describeMatchResultUpdate(
        MatchResultService.MatchResultUpdateAuditSnapshot snapshot,
        boolean winnerChanged
    ) {
        List<String> parts = new ArrayList<>();
        if (winnerChanged) {
            parts.add("승리 팀: " + teamLabelForAudit(snapshot.previousWinnerTeam())
                + " → " + teamLabelForAudit(snapshot.nextWinnerTeam()));
        }
        String previousComposition = formatRaceCompositionForAudit(snapshot.previousRaceComposition());
        String nextComposition = formatRaceCompositionForAudit(snapshot.nextRaceComposition());
        boolean compositionChanged = !previousComposition.equals(nextComposition);
        if (compositionChanged) {
            parts.add("종족 조합: " + previousComposition + " → " + nextComposition);
        }
        if (snapshot.participantRacesChanged()) {
            String composition = compositionChanged || "-".equals(nextComposition) ? "" : " (" + nextComposition + ")";
            parts.add("선수 종족" + composition + ": " + describeRaceChanges(snapshot.participantRaceChanges()));
        }
        // Nothing above moved, yet the edit was saved: the races were set again to fit the composition.
        return parts.isEmpty() ? "선수 종족을 종족 조합에 맞게 다시 배정" : String.join(" / ", parts);
    }

    private String describeRaceChanges(List<MatchResultService.ParticipantRaceChange> changes) {
        List<String> teams = new ArrayList<>();
        for (String team : List.of("HOME", "AWAY")) {
            Map<String, Integer> moves = new LinkedHashMap<>();
            for (MatchResultService.ParticipantRaceChange change : changes) {
                if (team.equals(formatTeamForAudit(change.team()))) {
                    moves.merge(raceForAudit(change.previousRace()) + "→" + raceForAudit(change.nextRace()), 1, Integer::sum);
                }
            }
            if (!moves.isEmpty()) {
                teams.add(teamLabelForAudit(team) + " " + moves.entrySet().stream()
                    .map(move -> move.getKey() + " " + move.getValue() + "명")
                    .collect(Collectors.joining(", ")));
            }
        }
        return teams.isEmpty() ? changes.size() + "명" : String.join("; ", teams);
    }

    private String teamLabelForAudit(String team) {
        return switch (formatTeamForAudit(team)) {
            case "HOME" -> "홈";
            case "AWAY" -> "어웨이";
            default -> "-";
        };
    }

    private String raceForAudit(String race) {
        String normalized = trimToNull(race);
        return normalized == null ? "-" : normalized.toUpperCase(Locale.ROOT);
    }

    @Transactional
    public void recordNoticePosted(String actorEmail, String actorNickname, Long groupId, Notice notice) {
        if (notice == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_NOTICE_POSTED, "NOTICE", notice.getId(), notice.getTitle(), groupId
        );
        log.setSummary("공지 등록");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordNoticeUpdated(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Notice notice,
        boolean announcedAgain
    ) {
        if (notice == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_NOTICE_UPDATED, "NOTICE", notice.getId(), notice.getTitle(), groupId
        );
        log.setSummary(announcedAgain ? "공지 수정 (다시 알림)" : "공지 수정");
        operationAuditLogRepository.save(log);
    }

    /** An admin saved the outcome of a prize draw, or a super admin removed the record of one. */
    @Transactional
    public void recordPrizeDraw(
        String action,
        String actorEmail,
        String actorNickname,
        Long drawId,
        Long groupId,
        String title,
        String details
    ) {
        OperationAuditLog log = baseLog(actorEmail, actorNickname, action, "PRIZE_DRAW", drawId, title, groupId);
        log.setSummary(ACTION_PRIZE_DRAW_DELETED.equals(action) ? "추첨 기록 삭제" : "추첨 결과 저장");
        log.setDetails(details);
        operationAuditLogRepository.save(log);
    }

    /** An admin removed a regular draft (정기 감전) and its record; details say how many players and sets. */
    @Transactional
    public void recordCaptainDraftDeleted(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Long draftId,
        String title,
        String details
    ) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_CAPTAIN_DRAFT_DELETED, "CAPTAIN_DRAFT", draftId, title, groupId
        );
        log.setSummary("정기 감전 기록 삭제");
        log.setDetails(details);
        operationAuditLogRepository.save(log);
    }

    /** An admin took an option off a vote, with the votes on it. Says how many, never whose. */
    @Transactional
    public void recordNoticeVoteOptionRemoved(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Notice notice,
        String optionLabel,
        long removedVotes
    ) {
        if (notice == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_NOTICE_UPDATED, "NOTICE", notice.getId(), notice.getTitle(), groupId
        );
        log.setSummary("투표 항목 삭제: " + optionLabel + " (" + removedVotes + "표)");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordNoticeDeleted(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Long noticeId,
        String noticeTitle
    ) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_NOTICE_DELETED, "NOTICE", noticeId, noticeTitle, groupId
        );
        log.setSummary("공지 삭제");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerIncomeAdded(String actorEmail, String actorNickname, Long groupId, LedgerIncomeEntry entry) {
        if (entry == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_INCOME_ADDED, "LEDGER_INCOME", entry.getId(),
            formatLedgerIncomeLabel(entry), groupId
        );
        log.setSummary("수입 내역 추가");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerIncomeUpdated(String actorEmail, String actorNickname, Long groupId, LedgerIncomeEntry entry) {
        if (entry == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_INCOME_UPDATED, "LEDGER_INCOME", entry.getId(),
            formatLedgerIncomeLabel(entry), groupId
        );
        log.setSummary("수입 내역 수정");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerIncomeDeleted(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Long entryId,
        String entryLabel
    ) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_INCOME_DELETED, "LEDGER_INCOME", entryId, entryLabel, groupId
        );
        log.setSummary("수입 내역 삭제");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerIncomeImported(String actorEmail, String actorNickname, Long groupId, int importedCount) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_INCOME_IMPORTED, "LEDGER_INCOME", null,
            importedCount + "건 일괄 등록", groupId
        );
        log.setSummary("수입 내역 일괄 업로드");
        log.setDetails("importedCount=" + importedCount);
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerExpenseAdded(String actorEmail, String actorNickname, Long groupId, LedgerExpenseEntry entry) {
        if (entry == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_EXPENSE_ADDED, "LEDGER_EXPENSE", entry.getId(),
            formatLedgerExpenseLabel(entry), groupId
        );
        log.setSummary("지출 내역 추가");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerExpenseUpdated(String actorEmail, String actorNickname, Long groupId, LedgerExpenseEntry entry) {
        if (entry == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_EXPENSE_UPDATED, "LEDGER_EXPENSE", entry.getId(),
            formatLedgerExpenseLabel(entry), groupId
        );
        log.setSummary("지출 내역 수정");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerExpenseDeleted(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Long entryId,
        String entryLabel
    ) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_EXPENSE_DELETED, "LEDGER_EXPENSE", entryId, entryLabel, groupId
        );
        log.setSummary("지출 내역 삭제");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerExpenseImported(String actorEmail, String actorNickname, Long groupId, int importedCount) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_EXPENSE_IMPORTED, "LEDGER_EXPENSE", null,
            importedCount + "건 일괄 등록", groupId
        );
        log.setSummary("지출 내역 일괄 업로드");
        log.setDetails("importedCount=" + importedCount);
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerServerCostAdded(String actorEmail, String actorNickname, Long groupId, LedgerServerCost entry) {
        if (entry == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_SERVER_COST_ADDED, "LEDGER_SERVER_COST", entry.getId(),
            formatLedgerServerCostLabel(entry), groupId
        );
        log.setSummary("서버비 내역 추가");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerServerCostUpdated(String actorEmail, String actorNickname, Long groupId, LedgerServerCost entry) {
        if (entry == null) {
            return;
        }

        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_SERVER_COST_UPDATED, "LEDGER_SERVER_COST", entry.getId(),
            formatLedgerServerCostLabel(entry), groupId
        );
        log.setSummary("서버비 내역 수정");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordLedgerServerCostDeleted(
        String actorEmail,
        String actorNickname,
        Long groupId,
        Long entryId,
        String entryLabel
    ) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_LEDGER_SERVER_COST_DELETED, "LEDGER_SERVER_COST", entryId, entryLabel, groupId
        );
        log.setSummary("서버비 내역 삭제");
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordTournamentCreated(
        String actorEmail,
        String actorNickname,
        Long tournamentId,
        Long groupId,
        int teamCount,
        int waitingCount
    ) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_TOURNAMENT_CREATED, "TOURNAMENT", tournamentId, "#" + tournamentId, groupId
        );
        log.setSummary("팀 토너먼트 생성");
        log.setDetails("teams=" + teamCount + ", waiting=" + waitingCount);
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordTournamentCancelled(String actorEmail, String actorNickname, Long tournamentId, Long groupId) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_TOURNAMENT_CANCELLED, "TOURNAMENT", tournamentId, "#" + tournamentId, groupId
        );
        log.setSummary("팀 토너먼트 취소");
        log.setDetails("tournamentId=" + tournamentId);
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordBalanceSeriesStarted(String actorEmail, String actorNickname, Long groupId, int seriesCount) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_BALANCE_SERIES_STARTED, "BALANCE_SERIES", null, null, groupId
        );
        log.setSummary("다중 밸런스 시리즈 시작");
        log.setDetails("series=" + seriesCount);
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordBalanceSeriesCancelled(String actorEmail, String actorNickname, Long seriesId, Long groupId) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_BALANCE_SERIES_CANCELLED, "BALANCE_SERIES", seriesId, "#" + seriesId, groupId
        );
        log.setSummary("다중 밸런스 시리즈 취소");
        log.setDetails("seriesId=" + seriesId);
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordPrizeEvent(
        String action,
        String actorEmail,
        String actorNickname,
        Long eventId,
        Long groupId,
        String title,
        String details
    ) {
        OperationAuditLog log = baseLog(actorEmail, actorNickname, action, "PRIZE_EVENT", eventId, title, groupId);
        log.setSummary(switch (action) {
            case ACTION_PRIZE_EVENT_CONFIRMED -> "상품 이벤트 확정";
            case ACTION_PRIZE_EVENT_CANCELLED -> "상품 이벤트 취소";
            case ACTION_PRIZE_EVENT_DELETED -> "상품 이벤트 삭제";
            case ACTION_PRIZE_EVENT_UPDATED -> "상품 이벤트 수정";
            default -> "상품 이벤트 생성";
        });
        log.setDetails(details);
        operationAuditLogRepository.save(log);
    }

    @Transactional
    public void recordPredictionsClosed(String actorEmail, String actorNickname, Long matchId, Long groupId) {
        OperationAuditLog log = baseLog(
            actorEmail, actorNickname, ACTION_PREDICTIONS_CLOSED, "MATCH", matchId, "#" + matchId, groupId
        );
        log.setSummary("승부 예측 마감");
        log.setDetails("matchId=" + matchId);
        operationAuditLogRepository.save(log);
    }

    private String formatLedgerServerCostLabel(LedgerServerCost entry) {
        return entry.getBillingMonth() + " " + entry.getServiceName();
    }

    private String formatLedgerIncomeLabel(LedgerIncomeEntry entry) {
        return entry.getEntryDate() + " " + entry.getCategory();
    }

    private String formatLedgerExpenseLabel(LedgerExpenseEntry entry) {
        return entry.getEntryDate() + " " + entry.getExpenseType() + " " + entry.getCategory();
    }

    private OperationAuditLog baseLog(
        String actorEmail,
        String actorNickname,
        String action,
        String targetType,
        Long targetId,
        String targetLabel,
        Long groupId
    ) {
        OperationAuditLog log = new OperationAuditLog();
        log.setAction(limit(safeTrim(action).toUpperCase(Locale.ROOT), 60));
        log.setActorEmail(limit(normalizeEmail(actorEmail), 320));
        log.setActorNickname(limit(trimToNull(actorNickname), 100));
        log.setActorRole(accessControlService.resolveActorRole(actorEmail));
        log.setTargetType(limit(safeTrim(targetType).toUpperCase(Locale.ROOT), 60));
        log.setTargetId(targetId);
        log.setTargetLabel(limit(trimToNull(targetLabel), 255));
        log.setGroupId(groupId);
        return log;
    }

    private String buildPlayerDetails(Player player) {
        String tier = trimToNull(player.getTier());
        String race = trimToNull(player.getRace());
        if (tier == null && race == null) {
            return null;
        }
        if (tier == null) {
            return "race=" + race;
        }
        if (race == null) {
            return "tier=" + tier;
        }
        return "tier=" + tier + ", race=" + race;
    }

    private String buildPlayerProfileUpdateDetails(
        String previousNickname,
        String nextNickname,
        String previousRace,
        String nextRace
    ) {
        List<String> changes = new ArrayList<>();
        addAuditChange(changes, "nickname", previousNickname, nextNickname);
        addAuditChange(changes, "race", previousRace, nextRace);
        return changes.isEmpty() ? null : String.join(", ", changes);
    }

    private void addAuditChange(List<String> changes, String field, String previousValue, String nextValue) {
        if (!hasAuditChange(previousValue, nextValue)) {
            return;
        }
        changes.add(
            field + "=" + formatTextForAudit(trimToNull(previousValue))
                + " -> " + formatTextForAudit(trimToNull(nextValue))
        );
    }

    private boolean hasAuditChange(String previousValue, String nextValue) {
        String previous = trimToNull(previousValue);
        String next = trimToNull(nextValue);
        return previous == null ? next != null : !previous.equals(next);
    }

    private String formatTextForAudit(String value) {
        return value == null ? "-" : value;
    }

    private String normalizeActionFilter(String value) {
        String normalized = safeTrim(value).toUpperCase(Locale.ROOT);
        if (normalized.isEmpty() || "ALL".equals(normalized)) {
            return null;
        }
        return normalized;
    }

    private String toLikePattern(String value) {
        String normalized = safeTrim(value).toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        return "%" + escapeLikePattern(normalized) + "%";
    }

    private String escapeLikePattern(String value) {
        return value
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    }

    private Long parseLong(String value) {
        String normalized = safeTrim(value);
        if (normalized.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(normalized);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String formatTierForAudit(String value) {
        String normalized = trimToNull(value);
        return normalized == null ? "UNASSIGNED" : normalized.toUpperCase(Locale.ROOT);
    }

    private String formatMmrForAudit(Integer value) {
        return String.valueOf(value == null ? 0 : value);
    }

    private String formatActiveStatus(boolean active) {
        return active ? "활성" : "비활성";
    }

    private String formatTeamForAudit(String value) {
        String normalized = trimToNull(value);
        return normalized == null ? "-" : normalized.toUpperCase(Locale.ROOT);
    }

    private String formatRaceCompositionForAudit(String value) {
        String normalized = trimToNull(value);
        if (normalized == null) {
            return "-";
        }
        return switch (normalized.toUpperCase(Locale.ROOT)) {
            case "PP", "PT", "PZ", "PPP", "PPT", "PPZ", "PTZ" -> normalized.toUpperCase(Locale.ROOT);
            default -> "-";
        };
    }

    private OperationAuditLogResponse toResponse(OperationAuditLog log, Map<String, String> personNames, boolean hideMmr) {
        String actorEmail = trimToNull(log.getActorEmail());
        String personName = actorEmail == null ? null : personNames.get(actorEmail.toLowerCase(Locale.ROOT));
        return new OperationAuditLogResponse(
            log.getId(),
            log.getAction(),
            null,
            personName != null ? personName : resolveActorNickname(log),
            log.getTargetType(),
            log.getTargetId(),
            log.getTargetLabel(),
            log.getGroupId(),
            log.getSummary(),
            hideMmr ? withoutMmr(log.getDetails()) : log.getDetails(),
            log.getCreatedAt()
        );
    }

    /** "tier=A -> S, mmr=1200 -> 1350" becomes "tier=A -> S"; details holding nothing else become none. */
    static String withoutMmr(String details) {
        if (details == null) {
            return null;
        }
        String stripped = MMR_DETAILS_PART.matcher(details).replaceAll("").trim();
        if (stripped.startsWith(",")) {
            stripped = stripped.substring(1).trim();
        }
        return stripped.isEmpty() ? null : stripped;
    }

    private String resolveActorNickname(OperationAuditLog log) {
        String storedNickname = trimToNull(log.getActorNickname());
        if (storedNickname != null) {
            return storedNickname;
        }

        String actorEmail = trimToNull(log.getActorEmail());
        if (actorEmail == null) {
            return null;
        }

        return trimToNull(accessControlService.resolveAccessProfile(actorEmail).nickname());
    }

    private String normalizeEmail(String value) {
        String normalized = safeTrim(value).toLowerCase(Locale.ROOT);
        return normalized.isEmpty() ? null : normalized;
    }

    private String trimToNull(String value) {
        String trimmed = safeTrim(value);
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    private String limit(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    /**
     * Whose entries a reader gets (null: everyone's), whether their actor search also matches
     * emails, and whether MMR figures are kept from them.
     */
    private record ReadScope(List<String> actorRoles, boolean searchActorEmail, boolean hideMmr) {
        static final ReadScope EVERYTHING = new ReadScope(null, true, false);
    }

    public record OperationAuditLogFilter(
        LocalDate fromDate,
        LocalDate toDate,
        String actor,
        String action,
        String content,
        String target
    ) {
        private static final ZoneOffset KST_OFFSET = ZoneOffset.ofHours(9);

        public static OperationAuditLogFilter empty() {
            return new OperationAuditLogFilter(null, null, null, null, null, null);
        }

        private boolean isEmpty() {
            return fromDate == null
                && toDate == null
                && isBlank(actor)
                && isEmptyAction(action)
                && isBlank(content)
                && isBlank(target);
        }

        private ZoneOffset zoneOffset() {
            return KST_OFFSET;
        }

        private static boolean isBlank(String value) {
            return value == null || value.trim().isEmpty();
        }

        private static boolean isEmptyAction(String value) {
            return isBlank(value) || "ALL".equalsIgnoreCase(value.trim());
        }
    }
}
