package com.balancify.backend.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.balancify.backend.domain.Group;
import com.balancify.backend.domain.Match;
import com.balancify.backend.domain.MatchParticipant;
import com.balancify.backend.domain.MatchSource;
import com.balancify.backend.domain.MatchStatus;
import com.balancify.backend.domain.Player;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RatingReplayCalculatorTest {

    @Test
    void replayIsDeterministicAndUsesChronologicalOrder() {
        RatingReplayCalculator calculator = new RatingReplayCalculator(36, 800, 300, 900, 0.6, 0.7);
        ReplayFixture fixture = standardFixture();

        RatingReplayPlan chronologicalPlan = calculator.calculate(
            fixture.players(),
            List.of(fixture.match1(), fixture.match2()),
            fixture.participantsByMatchId()
        );
        RatingReplayPlan reversedInputPlan = calculator.calculate(
            fixture.players(),
            List.of(fixture.match2(), fixture.match1()),
            fixture.participantsByMatchId()
        );
        RatingReplayPlan repeatedPlan = calculator.calculate(
            fixture.players(),
            List.of(fixture.match2(), fixture.match1()),
            fixture.participantsByMatchId()
        );

        assertThat(finalMmrByPlayerId(chronologicalPlan)).isEqualTo(finalMmrByPlayerId(reversedInputPlan));
        assertThat(participantDeltaById(chronologicalPlan)).isEqualTo(participantDeltaById(repeatedPlan));
    }

    @Test
    void loweringKFactorChangesReplayDeltas() {
        ReplayFixture fixture = standardFixture();

        RatingReplayCalculator legacyCalculator = new RatingReplayCalculator(48, 800, 300, 900, 0.6, 0.7);
        RatingReplayCalculator loweredCalculator = new RatingReplayCalculator(36, 800, 300, 900, 0.6, 0.7);

        RatingReplayPlan legacyPlan = legacyCalculator.calculate(
            fixture.players(),
            List.of(fixture.match1()),
            fixture.participantsByMatchId()
        );
        RatingReplayPlan loweredPlan = loweredCalculator.calculate(
            fixture.players(),
            List.of(fixture.match1()),
            fixture.participantsByMatchId()
        );

        int legacyHomeWinnerDelta = deltaForPlayer(legacyPlan, fixture.match1().getId(), 1L);
        int loweredHomeWinnerDelta = deltaForPlayer(loweredPlan, fixture.match1().getId(), 1L);

        assertThat(Math.abs(loweredHomeWinnerDelta)).isLessThan(Math.abs(legacyHomeWinnerDelta));
    }

    @Test
    void usesBaseMmrAsReplaySeed() {
        RatingReplayCalculator calculator = new RatingReplayCalculator(36, 800, 300, 900, 0.6, 0.7);
        ReplayFixture fixture = standardFixture();

        fixture.players().stream()
            .filter(player -> player.getId().equals(1L))
            .findFirst()
            .orElseThrow()
            .setMmr(1500);

        RatingReplayPlan plan = calculator.calculate(
            fixture.players(),
            List.of(fixture.match1()),
            fixture.participantsByMatchId()
        );

        RatingReplayPlan.ParticipantResult participant = plan.participants().stream()
            .filter(result -> result.matchId().equals(fixture.match1().getId()))
            .filter(result -> result.playerId().equals(1L))
            .findFirst()
            .orElseThrow();

        assertThat(participant.beforeMmr()).isEqualTo(1200);
    }

    @Test
    void replayLetsMmrGoBelowZero() {
        RatingReplayCalculator calculator = new RatingReplayCalculator(36, 800, 300, 900, 0.6, 0.7);
        Group group = new Group();
        group.setId(1L);

        Player h1 = player(1L, group, "H1", 10);
        Player h2 = player(2L, group, "H2", 10);
        Player h3 = player(3L, group, "H3", 10);
        Player a1 = player(4L, group, "A1", 5);
        Player a2 = player(5L, group, "A2", 5);
        Player a3 = player(6L, group, "A3", 5);
        Match match = match(201L, "HOME", OffsetDateTime.parse("2026-05-01T10:00:00Z"));

        Map<Long, List<MatchParticipant>> participantsByMatchId = new LinkedHashMap<>();
        participantsByMatchId.put(match.getId(), List.of(
            participant(2001L, match, h1, "HOME"),
            participant(2002L, match, h2, "HOME"),
            participant(2003L, match, h3, "HOME"),
            participant(2004L, match, a1, "AWAY"),
            participant(2005L, match, a2, "AWAY"),
            participant(2006L, match, a3, "AWAY")
        ));

        RatingReplayPlan plan = calculator.calculate(
            List.of(h1, h2, h3, a1, a2, a3),
            List.of(match),
            participantsByMatchId
        );

        int winnerGain = plan.participants().stream()
            .filter(result -> result.playerId().equals(1L))
            .findFirst()
            .orElseThrow()
            .delta();
        assertThat(winnerGain).isGreaterThan(5);
        assertThat(finalMmrByPlayerId(plan).get(4L)).isEqualTo(5 - winnerGain).isNegative();
        plan.participants().stream()
            .filter(result -> List.of(4L, 5L, 6L).contains(result.playerId()))
            .forEach(result -> {
                assertThat(result.beforeMmr()).isEqualTo(5);
                assertThat(result.afterMmr()).isEqualTo(5 - winnerGain);
                assertThat(result.delta()).isEqualTo(-winnerGain);
            });
    }

    @Test
    void replayLeavesAnUnratedSeriesGameAloneAndRatesTheDecidingOneAsUsual() {
        RatingReplayCalculator calculator = new RatingReplayCalculator(36, 800, 300, 900, 0.6, 0.7);
        Group group = new Group();
        group.setId(1L);
        List<Player> players = List.of(
            player(1L, group, "H1", 1200),
            player(2L, group, "H2", 1100),
            player(3L, group, "H3", 1000),
            player(4L, group, "A1", 1150),
            player(5L, group, "A2", 1050),
            player(6L, group, "A3", 950)
        );
        Match first = match(301L, "AWAY", OffsetDateTime.parse("2026-05-02T10:00:00Z"));
        Match deciding = match(302L, "HOME", OffsetDateTime.parse("2026-05-02T10:20:00Z"));
        Map<Long, List<MatchParticipant>> both = new LinkedHashMap<>();
        Map<Long, List<MatchParticipant>> decidingOnly = new LinkedHashMap<>();
        for (Match game : List.of(first, deciding)) {
            List<MatchParticipant> participants = new java.util.ArrayList<>();
            for (int index = 0; index < players.size(); index++) {
                participants.add(participant(game.getId() * 10 + index, game, players.get(index), index < 3 ? "HOME" : "AWAY"));
            }
            both.put(game.getId(), participants);
            if (game == deciding) {
                decidingOnly.put(game.getId(), participants);
            }
        }

        RatingReplayPlan plan = calculator.calculate(players, List.of(first, deciding), both, java.util.Set.of(301L));
        RatingReplayPlan reference = calculator.calculate(players, List.of(deciding), decidingOnly);

        assertThat(plan.participants())
            .filteredOn(result -> result.matchId().equals(301L))
            .hasSize(6)
            .allSatisfy(result -> assertThat(result.delta()).isZero());
        assertThat(finalMmrByPlayerId(plan)).isEqualTo(finalMmrByPlayerId(reference));
        assertThat(finalMmrByPlayerId(plan).get(1L)).isGreaterThan(1200);
    }

    @Test
    void replayRatesAResultFromOutsideASeriesOnlyWhenItWasRatedThen() {
        RatingReplayCalculator calculator = new RatingReplayCalculator(36, 800, 300, 900, 0.6, 0.7);
        ReplayFixture fixture = standardFixture();
        // Match 1 is a single game from before only series were rated, match 2 one entered while they were.
        fixture.match1().setBalanceSeriesId(null);
        fixture.match1().setRatedOutsideSeries(true);
        fixture.match2().setBalanceSeriesId(null);
        Player unplaced = fixture.players().getLast();
        unplaced.setTier("UNASSIGNED");

        RatingReplayPlan both = calculator.calculate(
            fixture.players(), List.of(fixture.match1(), fixture.match2()), fixture.participantsByMatchId()
        );
        assertThat(deltaForPlayer(both, fixture.match1().getId(), 1L)).isPositive();
        assertThat(deltaForPlayer(both, fixture.match2().getId(), 1L)).isZero();

        // The unrated one still places a player without a tier, as entering its result does.
        RatingReplayPlan unratedOnly = calculator.calculate(
            fixture.players(), List.of(fixture.match2()), fixture.participantsByMatchId()
        );
        assertThat(unratedOnly.players()).filteredOn(result -> result.playerId().equals(unplaced.getId()))
            .singleElement()
            .satisfies(result -> assertThat(result.toString()).doesNotContain("UNASSIGNED"));
    }

    @Test
    void replayLeavesMmrUnchangedForTwoVsTwoMatch() {
        RatingReplayCalculator calculator = new RatingReplayCalculator(36, 800, 300, 900, 0.6, 0.7);
        Group group = new Group();
        group.setId(1L);

        // An upset: the lower-rated side wins, which would move ratings a lot in a rated match.
        Player h1 = player(1L, group, "H1", 1200);
        Player h2 = player(2L, group, "H2", 1100);
        Player a1 = player(3L, group, "A1", 1000);
        Player a2 = player(4L, group, "A2", 900);
        Match match = match(202L, "AWAY", OffsetDateTime.parse("2026-05-02T10:00:00Z"));
        match.setTeamSize(2);

        Map<Long, List<MatchParticipant>> participantsByMatchId = new LinkedHashMap<>();
        participantsByMatchId.put(match.getId(), List.of(
            participant(2101L, match, h1, "HOME"),
            participant(2102L, match, h2, "HOME"),
            participant(2103L, match, a1, "AWAY"),
            participant(2104L, match, a2, "AWAY")
        ));

        RatingReplayPlan plan = calculator.calculate(
            List.of(h1, h2, a1, a2),
            List.of(match),
            participantsByMatchId
        );

        assertThat(finalMmrByPlayerId(plan))
            .containsEntry(1L, 1200)
            .containsEntry(2L, 1100)
            .containsEntry(3L, 1000)
            .containsEntry(4L, 900);
        assertThat(plan.participants())
            .hasSize(4)
            .allSatisfy(result -> {
                assertThat(result.afterMmr()).isEqualTo(result.beforeMmr());
                assertThat(result.delta()).isZero();
            });
    }

    @Test
    void sampleChangesMaskAnonymizedPlayerWhileReplayKeepsInternalReferences() {
        RatingReplayCalculator calculator = new RatingReplayCalculator(36, 800, 300, 900, 0.6, 0.7);
        ReplayFixture fixture = standardFixture();
        Player anonymizedPlayer = fixture.players().get(0);
        anonymizedPlayer.setAnonymizedAt(OffsetDateTime.parse("2026-01-01T00:00:00Z"));

        RatingReplayPlan plan = calculator.calculate(
            fixture.players(),
            List.of(fixture.match1()),
            fixture.participantsByMatchId()
        );

        assertThat(plan.samplePlayerChanges())
            .filteredOn(change -> "\uD0C8\uD1F4\uD55C \uD68C\uC6D0".equals(change.nickname()))
            .singleElement()
            .satisfies(change -> assertThat(change.playerId()).isNull());
        assertThat(plan.players()).anySatisfy(player ->
            assertThat(player.playerId()).isEqualTo(anonymizedPlayer.getId())
        );
        assertThat(plan.participants()).anySatisfy(participant ->
            assertThat(participant.playerId()).isEqualTo(anonymizedPlayer.getId())
        );
    }

    private Map<Long, Integer> finalMmrByPlayerId(RatingReplayPlan plan) {
        Map<Long, Integer> values = new LinkedHashMap<>();
        for (RatingReplayPlan.PlayerResult player : plan.players()) {
            values.put(player.playerId(), player.finalMmr());
        }
        return values;
    }

    private Map<Long, Integer> participantDeltaById(RatingReplayPlan plan) {
        Map<Long, Integer> values = new LinkedHashMap<>();
        for (RatingReplayPlan.ParticipantResult participant : plan.participants()) {
            values.put(participant.participantId(), participant.delta());
        }
        return values;
    }

    private int deltaForPlayer(RatingReplayPlan plan, Long matchId, Long playerId) {
        return plan.participants().stream()
            .filter(result -> result.matchId().equals(matchId))
            .filter(result -> result.playerId().equals(playerId))
            .findFirst()
            .orElseThrow()
            .delta();
    }

    private ReplayFixture standardFixture() {
        Group group = new Group();
        group.setId(1L);

        Player h1 = player(1L, group, "H1", 1200);
        Player h2 = player(2L, group, "H2", 1100);
        Player h3 = player(3L, group, "H3", 1000);
        Player a1 = player(4L, group, "A1", 1000);
        Player a2 = player(5L, group, "A2", 950);
        Player a3 = player(6L, group, "A3", 900);

        Match match1 = match(101L, "HOME", OffsetDateTime.parse("2026-04-01T10:00:00Z"));
        Match match2 = match(102L, "AWAY", OffsetDateTime.parse("2026-04-02T10:00:00Z"));

        Map<Long, List<MatchParticipant>> participantsByMatchId = new LinkedHashMap<>();
        participantsByMatchId.put(match1.getId(), List.of(
            participant(1001L, match1, h1, "HOME"),
            participant(1002L, match1, h2, "HOME"),
            participant(1003L, match1, h3, "HOME"),
            participant(1004L, match1, a1, "AWAY"),
            participant(1005L, match1, a2, "AWAY"),
            participant(1006L, match1, a3, "AWAY")
        ));
        participantsByMatchId.put(match2.getId(), List.of(
            participant(1007L, match2, h1, "HOME"),
            participant(1008L, match2, h2, "HOME"),
            participant(1009L, match2, h3, "HOME"),
            participant(1010L, match2, a1, "AWAY"),
            participant(1011L, match2, a2, "AWAY"),
            participant(1012L, match2, a3, "AWAY")
        ));

        return new ReplayFixture(
            List.of(h1, h2, h3, a1, a2, a3),
            match1,
            match2,
            participantsByMatchId
        );
    }

    private Match match(Long id, String winnerTeam, OffsetDateTime playedAt) {
        Match match = new Match();
        match.setId(id);
        match.setPlayedAt(playedAt);
        match.setWinningTeam(winnerTeam);
        match.setStatus(MatchStatus.COMPLETED);
        match.setSource(MatchSource.BALANCED);
        match.setTeamSize(3);
        match.setBalanceSeriesId(id);
        match.setResultRecordedAt(playedAt.plusMinutes(5));
        return match;
    }

    private Player player(Long id, Group group, String nickname, int baseMmr) {
        Player player = new Player();
        player.setId(id);
        player.setGroup(group);
        player.setNickname(nickname);
        player.setBaseMmr(baseMmr);
        player.setMmr(baseMmr);
        return player;
    }

    private MatchParticipant participant(Long id, Match match, Player player, String team) {
        MatchParticipant participant = new MatchParticipant();
        participant.setId(id);
        participant.setMatch(match);
        participant.setPlayer(player);
        participant.setTeam(team);
        participant.setMmrBefore(player.getMmr());
        participant.setMmrAfter(player.getMmr());
        participant.setMmrDelta(0);
        return participant;
    }

    private record ReplayFixture(
        List<Player> players,
        Match match1,
        Match match2,
        Map<Long, List<MatchParticipant>> participantsByMatchId
    ) {
    }
}
