
package com.malik.reservation.reservation.controller;

import com.malik.reservation.reservation.dto.CancelReservationResponse;
import com.malik.reservation.reservation.dto.ConfirmReservationResponse;
import com.malik.reservation.reservation.dto.HoldReservationRequest;
import com.malik.reservation.reservation.dto.HoldReservationResponse;
import com.malik.reservation.reservation.service.ReservationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reservations")
@SecurityRequirement(name = "Bearer Authentication")
public class ReservationController {

    private final ReservationService reservationService;

    public ReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @Operation(
            summary = "Create a reservation hold",
            description = """
                Temporarily holds an available resource for the authenticated user.
                Requires an Idempotency-Key header. Repeating the same request
                with the same key returns the original logical result.
                A hold expires after the configured hold duration if not confirmed.
                """
    )
    @ApiResponse(
            responseCode = "200",
            description = "Reservation hold created or existing idempotent result returned",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = HoldReservationResponse.class)
            )
    )
    @PostMapping("/holds")
    public ResponseEntity<HoldReservationResponse> createHold(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(
                    name = "Idempotency-Key",
                    description = "Unique key used to make hold creation idempotent. " + "Reuse the same key when retrying the same request.",
                    in = ParameterIn.HEADER,
                    required = true)
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @Valid @RequestBody HoldReservationRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());

        HoldReservationResponse response = reservationService.createHold(userId, idempotencyKey, request);

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @Operation(
            summary = "Confirm a reservation",
            description = """
                Confirms an unexpired hold belonging to the authenticated user.
                The associated resource becomes booked.
                """
    )
    @ApiResponse(
            responseCode = "200",
            description = "Reservation confirmed successfully",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = ConfirmReservationResponse.class)
            )
    )
    @PostMapping("/{reservationId}/confirm")
    public ResponseEntity<ConfirmReservationResponse> confirmReservation(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reservationId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());

        ConfirmReservationResponse response = reservationService.confirmReservation(userId, reservationId);

        return ResponseEntity.ok(response);
    }

    @Operation(
            summary = "Cancel a reservation",
            description = """
                Cancels a reservation belonging to the authenticated user,
                subject to the configured cancellation policy.
                The associated resource is released.
                """
    )
    @ApiResponse(
            responseCode = "200",
            description = "Reservation cancelled successfully",
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = CancelReservationResponse.class)
            )
    )
    @PostMapping("/{reservationId}/cancel")
    public ResponseEntity<CancelReservationResponse> cancelReservation(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reservationId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());

        CancelReservationResponse response = reservationService.cancelReservation(userId, reservationId);

        return ResponseEntity.ok(response);
    }
}
