
package com.malik.reservation.reservation.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record HoldReservationRequest(
        @NotNull(message = "Resource ID is required")
        UUID resourceId
) {
}
