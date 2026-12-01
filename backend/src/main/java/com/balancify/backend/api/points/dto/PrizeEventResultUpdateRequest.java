package com.balancify.backend.api.points.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * A super admin's correction of a confirmed event: its name and each winner's prize and amount, by
 * place. paidOn dates a prize booked in the ledger for the first time (today when left out).
 */
public record PrizeEventResultUpdateRequest(
    String title,
    LocalDate paidOn,
    List<PrizeWinnerUpdateRequest> winners
) {
}
