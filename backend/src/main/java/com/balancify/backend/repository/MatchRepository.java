package com.balancify.backend.repository;

import com.balancify.backend.domain.Match;
import com.balancify.backend.domain.MatchStatus;
import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MatchRepository extends JpaRepository<Match, Long>, JpaSpecificationExecutor<Match> {

    List<Match> findByWinningTeamIsNotNullOrderByPlayedAtAscIdAsc();

    Optional<Match> findTopByGroup_IdOrderByPlayedAtDescIdDesc(Long groupId);

    Optional<Match> findTopByGroup_IdAndStatusOrderByPlayedAtDescIdDesc(Long groupId, MatchStatus status);

    long countByGroup_IdAndWinningTeamIsNotNull(Long groupId);

    List<Match> findBySeriesIdOrderBySeriesGameNumberAsc(Long seriesId);

    List<Match> findBySeriesIdInOrderBySeriesGameNumberAsc(Collection<Long> seriesIds);

    List<Match> findByBalanceSeriesIdOrderBySeriesGameNumberAsc(Long balanceSeriesId);

    List<Match> findByBalanceSeriesIdInOrderBySeriesGameNumberAsc(Collection<Long> balanceSeriesIds);

    // Matches set up but not played yet: the ones a prediction can be about. A series game whose
    // turn has not come is left out.
    @Query("""
        select m
        from Match m
        where m.group.id = :groupId
          and m.status = com.balancify.backend.domain.MatchStatus.CONFIRMED
          and m.winningTeam is null
          and (m.balanceSeriesId is null or m.seriesReadyAt is not null)
          and m.createdAt >= :fromInclusive
        order by m.createdAt desc, m.id desc
        """)
    List<Match> findAwaitingResultSince(
        @Param("groupId") Long groupId,
        @Param("fromInclusive") OffsetDateTime fromInclusive
    );

    // Matches set up before the given time and still waiting for a result, in every group. Series
    // games are left out: they are called off with their series.
    @Query("""
        select m.id
        from Match m
        where m.status = com.balancify.backend.domain.MatchStatus.CONFIRMED
          and m.winningTeam is null
          and m.seriesId is null
          and m.balanceSeriesId is null
          and m.createdAt < :setUpBefore
        order by m.id asc
        """)
    List<Long> findUnplayedMatchIdsSetUpBefore(
        @Param("setUpBefore") OffsetDateTime setUpBefore,
        Pageable pageable
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Match m where m.id = :matchId")
    Optional<Match> findByIdForUpdate(@Param("matchId") Long matchId);

    /** Matches of the same players whose result came in since the given time, newest first. */
    @Query("""
        select m
        from Match m
        where m.group.id = :groupId
          and m.teamSize = :teamSize
          and m.participantSignature = :participantSignature
          and m.winningTeam is not null
          and m.status <> com.balancify.backend.domain.MatchStatus.CANCELLED
          and m.resultRecordedAt >= :fromInclusive
        order by m.resultRecordedAt desc, m.id desc
        """)
    List<Match> findRecentResultsOfSamePlayers(
        @Param("groupId") Long groupId,
        @Param("teamSize") Integer teamSize,
        @Param("participantSignature") String participantSignature,
        @Param("fromInclusive") OffsetDateTime fromInclusive
    );

    /** Balanced matches of the given players whose result came in since the given time, newest first. */
    @Query("""
        select m
        from Match m
        where m.group.id = :groupId
          and m.source = com.balancify.backend.domain.MatchSource.BALANCED
          and m.winningTeam is not null
          and m.resultRecordedAt >= :fromInclusive
          and m.id in (
            select mp.match.id
            from MatchParticipant mp
            where mp.player.id in :playerIds
          )
        order by m.resultRecordedAt desc, m.id desc
        """)
    List<Match> findBalancedResultsOfPlayersRecordedSince(
        @Param("groupId") Long groupId,
        @Param("playerIds") List<Long> playerIds,
        @Param("fromInclusive") OffsetDateTime fromInclusive
    );

    @Query("""
        select m
        from Match m
        where m.group.id = :groupId
          and m.status = com.balancify.backend.domain.MatchStatus.COMPLETED
        order by m.playedAt desc, m.id desc
        """)
    List<Match> findRecentByGroupId(@Param("groupId") Long groupId, Pageable pageable);

    /**
     * The results page's list: completed matches by when their result went in, newest first, which
     * is the time the list shows and the order their MMR moved in. A match set up early and decided
     * late sits where its result came in, not where it was set up. Editing a result later keeps it
     * where it was: only the first result sets the time.
     */
    @Query("""
        select m
        from Match m
        where m.group.id = :groupId
          and m.status = com.balancify.backend.domain.MatchStatus.COMPLETED
        order by m.resultRecordedAt desc nulls last, m.playedAt desc, m.id desc
        """)
    List<Match> findRecentByGroupIdByResultInput(@Param("groupId") Long groupId, Pageable pageable);

    @Query("""
        select m
        from Match m
        where m.group.id = :groupId
          and m.status in :statuses
          and m.playedAt >= :fromInclusive
        order by m.playedAt desc, m.id desc
        """)
    List<Match> findRecentByGroupIdAndStatusIn(
        @Param("groupId") Long groupId,
        @Param("statuses") List<MatchStatus> statuses,
        @Param("fromInclusive") OffsetDateTime fromInclusive
    );

    @Query("""
        select m
        from Match m
        where m.group.id = :groupId
          and m.teamSize = :teamSize
          and m.participantSignature = :participantSignature
          and (
            (:raceComposition is null and m.raceComposition is null)
            or m.raceComposition = :raceComposition
          )
          and m.status <> com.balancify.backend.domain.MatchStatus.CANCELLED
          and m.createdAt >= :fromInclusive
        order by m.createdAt desc, m.id desc
        """)
    List<Match> findRecentDuplicateCandidates(
        @Param("groupId") Long groupId,
        @Param("teamSize") Integer teamSize,
        @Param("participantSignature") String participantSignature,
        @Param("raceComposition") String raceComposition,
        @Param("fromInclusive") OffsetDateTime fromInclusive
    );

    @Query("""
        select m
        from Match m
        where m.id <> :excludedMatchId
          and m.group.id = :groupId
          and m.teamSize = :teamSize
          and m.participantSignature = :participantSignature
          and (
            (:raceComposition is null and m.raceComposition is null)
            or m.raceComposition = :raceComposition
          )
          and m.status <> com.balancify.backend.domain.MatchStatus.CANCELLED
          and m.createdAt >= :fromInclusive
          and m.createdAt <= :toInclusive
        order by m.createdAt desc, m.id desc
        """)
    List<Match> findRecentDuplicateCandidatesExcludingMatch(
        @Param("excludedMatchId") Long excludedMatchId,
        @Param("groupId") Long groupId,
        @Param("teamSize") Integer teamSize,
        @Param("participantSignature") String participantSignature,
        @Param("raceComposition") String raceComposition,
        @Param("fromInclusive") OffsetDateTime fromInclusive,
        @Param("toInclusive") OffsetDateTime toInclusive
    );
}
