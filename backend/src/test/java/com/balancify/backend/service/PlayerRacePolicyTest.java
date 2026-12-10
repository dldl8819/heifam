package com.balancify.backend.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PlayerRacePolicyTest {

    @Test
    void ptPlayersCanFillTerranSlotsWhenNeeded() {
        PlayerRacePolicy.TeamRaceAssignment assignment = PlayerRacePolicy.assignToComposition(
            List.of("PT", "P", "P"),
            "PPT"
        );

        assertThat(assignment).isNotNull();
        assertThat(assignment.assignedRaces()).containsExactlyInAnyOrder("P", "P", "T");
    }

    @Test
    void ptzPlayerCanFillAnyRemainingSlot() {
        PlayerRacePolicy.TeamRaceAssignment assignment = PlayerRacePolicy.assignToComposition(
            List.of("PTZ", "P"),
            "PZ"
        );

        assertThat(assignment).isNotNull();
        assertThat(assignment.assignedRaces()).containsExactlyInAnyOrder("P", "Z");
    }

    @Test
    void returnsNullWhenCompositionCannotBeSatisfied() {
        PlayerRacePolicy.TeamRaceAssignment assignment = PlayerRacePolicy.assignToComposition(
            List.of("P", "P", "P"),
            "PPT"
        );

        assertThat(assignment).isNull();
    }

    @Test
    void closestAssignmentKeepsTheUsualOneWhenTheTeamCanFieldIt() {
        PlayerRacePolicy.TeamRaceAssignment assignment = PlayerRacePolicy.assignClosest(
            List.of("P", "PZ", "PT"),
            "PTZ"
        );

        assertThat(assignment).isNotNull();
        assertThat(assignment.assignedRaces()).containsExactly("P", "Z", "T");
    }

    @Test
    void closestAssignmentPutsAsManyPlayersAsPossibleOnTheirRaces() {
        assertThat(PlayerRacePolicy.assignClosest(List.of("P", "P", "P"), "PTZ").assignedRaces())
            .containsExactly("P", "T", "Z");
        assertThat(PlayerRacePolicy.assignClosest(List.of("P", "P", "PT"), "PTZ").assignedRaces())
            .containsExactly("P", "Z", "T");
        assertThat(PlayerRacePolicy.assignClosest(List.of("T", "P", "P"), "PPZ").assignedRaces())
            .containsExactly("Z", "P", "P");
        assertThat(PlayerRacePolicy.assignClosest(List.of("P", "P", "P"), "PP")).isNull();
    }

    @Test
    void usesCompositionSlotOrderForExplicitManualOverride() {
        PlayerRacePolicy.TeamRaceAssignment assignment = PlayerRacePolicy.assignToComposition(
            List.of("P", "P", "P"),
            "PPT",
            true
        );

        assertThat(assignment).isNotNull();
        assertThat(assignment.assignedRaces()).containsExactly("P", "P", "T");
    }
}
