
package com.malik.reservation.reservation.controller;

import com.malik.reservation.reservation.dto.CancelReservationResponse;
import com.malik.reservation.reservation.dto.ConfirmReservationResponse;
import com.malik.reservation.reservation.dto.HoldReservationRequest;
import com.malik.reservation.reservation.dto.HoldReservationResponse;
import com.malik.reservation.reservation.service.ReservationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reservations")
public class ReservationController {

    private final ReservationService reservationService;

    public ReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @PostMapping("/holds")
    public ResponseEntity<HoldReservationResponse> createHold(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @Valid @RequestBody HoldReservationRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());

        HoldReservationResponse response = reservationService.createHold(userId, idempotencyKey, request);

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/{reservationId}/confirm")
    public ResponseEntity<ConfirmReservationResponse> confirmReservation(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID reservationId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());

        ConfirmReservationResponse response = reservationService.confirmReservation(userId, reservationId);

        return ResponseEntity.ok(response);
    }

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
