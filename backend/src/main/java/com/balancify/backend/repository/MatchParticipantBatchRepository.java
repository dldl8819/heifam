package com.balancify.backend.repository;

import com.balancify.backend.domain.MatchParticipant;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

/**
 * Saves the players of a match just set up in one round trip to the database. JPA inserts rows
 * with generated ids one by one, and starting a few multi-balance series sets up up to eighteen
 * games at once. The match must already be in the database (it has its id); the participants get no
 * id here, so use this only where they are not needed again in the same transaction.
 */
@Repository
public class MatchParticipantBatchRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public MatchParticipantBatchRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insertAll(List<MatchParticipant> participants) {
        if (participants.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
            "INSERT INTO match_participants "
                + "(match_id, player_id, team, race, assigned_race, mmr_before, mmr_after, mmr_delta) "
                + "VALUES (:matchId, :playerId, :team, :race, :assignedRace, :mmrBefore, :mmrAfter, :mmrDelta)",
            participants.stream()
                .map(participant -> new MapSqlParameterSource()
                    .addValue("matchId", participant.getMatch().getId())
                    .addValue("playerId", participant.getPlayer().getId())
                    .addValue("team", participant.getTeam())
                    .addValue("race", participant.getRace())
                    .addValue("assignedRace", participant.getAssignedRace())
                    .addValue("mmrBefore", participant.getMmrBefore())
                    .addValue("mmrAfter", participant.getMmrAfter())
                    .addValue("mmrDelta", participant.getMmrDelta()))
                .toArray(SqlParameterSource[]::new)
        );
    }
}
