package com.balancify.backend.api.points.dto;

/** A player's number in a MANUAL event, as entered, with the player's nickname to fill the edit form. */
public record PrizeEventEntryResponse(
    Long playerId,
    String nickname,
    long score
) {
}
