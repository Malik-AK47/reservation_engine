package com.malik.reservation.reservation.dto;

import com.malik.reservation.reservation.entity.ReservationStatus;

import java.time.Instant;
import java.util.UUID;

public record CancelReservationResponse(
        UUID reservationId,
        UUID resourceId,
        ReservationStatus status,
        Instant heldAt,
        Instant expiresAt,
        Instant cancelledAt
) {
}