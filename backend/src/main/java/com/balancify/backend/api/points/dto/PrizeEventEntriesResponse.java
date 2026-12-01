package com.balancify.backend.api.points.dto;

import java.util.List;

/** Every number entered for a MANUAL event, highest first; read by a super admin who edits it. */
public record PrizeEventEntriesResponse(
    List<PrizeEventEntryResponse> entries
) {
}
