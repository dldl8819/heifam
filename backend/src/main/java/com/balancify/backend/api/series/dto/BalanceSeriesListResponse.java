package com.balancify.backend.api.series.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * The series on the board. A start also names the earlier series it cancelled to take their
 * players (BalanceSeriesService.start); the list read again and again leaves that out.
 */
public record BalanceSeriesListResponse(
    List<BalanceSeriesResponse> series,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Long> replacedSeriesIds
) {

    public BalanceSeriesListResponse(List<BalanceSeriesResponse> series) {
        this(series, List.of());
    }
}
