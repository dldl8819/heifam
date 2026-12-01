package com.balancify.backend.api.points.dto;

/** One winner of a confirmed event, named by place, with the prize and amount it should have. */
public record PrizeWinnerUpdateRequest(
    Integer place,
    String prize,
    Long amount
) {
}
