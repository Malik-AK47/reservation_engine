
package com.malik.reservation.reservation.controller;

import com.malik.reservation.common.config.SecurityConfig;
import com.malik.reservation.common.exception.BusinessException;
import com.malik.reservation.common.exception.InvalidRequestException;
import com.malik.reservation.reservation.dto.CancelReservationResponse;
import com.malik.reservation.reservation.dto.ConfirmReservationResponse;
import com.malik.reservation.reservation.dto.HoldReservationRequest;
import com.malik.reservation.reservation.dto.HoldReservationResponse;
import com.malik.reservation.reservation.entity.ReservationStatus;
import com.malik.reservation.reservation.service.ReservationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ReservationController.class)
@Import(SecurityConfig.class)
class ReservationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReservationService reservationService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void anonymousUser_shouldNotCreateHold() throws Exception {
        mockMvc.perform(post("/api/v1/reservations/holds")
                        .header("Idempotency-Key", "hold-request-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "resourceId": "%s"
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(reservationService);
    }

    @Test
    void authenticatedUser_shouldCreateHold() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID resourceId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();

        Instant heldAt = Instant.parse("2026-12-06T10:00:00Z");
        Instant expiresAt = heldAt.plusSeconds(300);

        HoldReservationResponse response = new HoldReservationResponse(
                reservationId,
                resourceId,
                ReservationStatus.HELD,
                heldAt,
                expiresAt
        );

        when(reservationService.createHold(
                eq(userId),
                eq("hold-request-001"),
                eq(new HoldReservationRequest(resourceId))
        )).thenReturn(response);

        mockMvc.perform(post("/api/v1/reservations/holds")
                        .with(jwt().jwt(jwt -> jwt.subject(userId.toString())))
                        .header("Idempotency-Key", "hold-request-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "resourceId": "%s"
                                }
                                """.formatted(resourceId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reservationId").value(reservationId.toString()))
                .andExpect(jsonPath("$.resourceId").value(resourceId.toString()))
                .andExpect(jsonPath("$.status").value("HELD"))
                .andExpect(jsonPath("$.heldAt").value(heldAt.toString()))
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()));

        verify(reservationService).createHold(
                eq(userId),
                eq("hold-request-001"),
                eq(new HoldReservationRequest(resourceId))
        );
    }

    @Test
    void authenticatedUser_withMissingResourceId_shouldReceiveBadRequest() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/reservations/holds")
                        .with(jwt().jwt(jwt -> jwt.subject(userId.toString())))
                        .header("Idempotency-Key", "hold-request-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(reservationService);
    }

    @Test
    void authenticatedUser_withMalformedResourceId_shouldReceiveBadRequest() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/reservations/holds")
                        .with(jwt().jwt(jwt -> jwt.subject(userId.toString())))
                        .header("Idempotency-Key", "hold-request-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "resourceId": "not-a-uuid"
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(reservationService);
    }

    @Test
    void authenticatedUser_withMissingIdempotencyKey_shouldReceiveBadRequest() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID resourceId = UUID.randomUUID();

        when(reservationService.createHold(
                eq(userId),
                isNull(),
                eq(new HoldReservationRequest(resourceId))
        )).thenThrow(
                new InvalidRequestException("Idempotency-Key header is required")
        );

        mockMvc.perform(post("/api/v1/reservations/holds")
                        .with(jwt().jwt(jwt -> jwt.subject(userId.toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "resourceId": "%s"
                                }
                                """.formatted(resourceId)))
                .andExpect(status().isBadRequest());

        verify(reservationService).createHold(
                eq(userId),
                isNull(),
                eq(new HoldReservationRequest(resourceId))
        );
    }

    @Test
    void authenticatedUser_whenHoldViolatesBusinessRule_shouldReceiveConflict() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID resourceId = UUID.randomUUID();

        when(reservationService.createHold(
                eq(userId),
                eq("hold-request-001"),
                eq(new HoldReservationRequest(resourceId))
        )).thenThrow(new BusinessException("Resource is not available"));

        mockMvc.perform(post("/api/v1/reservations/holds")
                        .with(jwt().jwt(jwt -> jwt.subject(userId.toString())))
                        .header("Idempotency-Key", "hold-request-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "resourceId": "%s"
                                }
                                """.formatted(resourceId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"))
                .andExpect(jsonPath("$.message").value("Resource is not available"));

        verify(reservationService).createHold(
                eq(userId),
                eq("hold-request-001"),
                eq(new HoldReservationRequest(resourceId))
        );
    }

    @Test
    void authenticatedUser_shouldConfirmReservation() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();
        UUID resourceId = UUID.randomUUID();

        Instant heldAt = Instant.parse("2026-12-06T10:00:00Z");
        Instant expiresAt = heldAt.plusSeconds(300);
        Instant confirmedAt = heldAt.plusSeconds(30);

        ConfirmReservationResponse response = new ConfirmReservationResponse(
                reservationId,
                resourceId,
                ReservationStatus.CONFIRMED,
                heldAt,
                expiresAt,
                confirmedAt
        );

        when(reservationService.confirmReservation(userId, reservationId))
                .thenReturn(response);

        mockMvc.perform(post(
                        "/api/v1/reservations/{reservationId}/confirm",
                        reservationId
                ).with(jwt().jwt(jwt -> jwt.subject(userId.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reservationId").value(reservationId.toString()))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedAt").value(confirmedAt.toString()));

        verify(reservationService).confirmReservation(userId, reservationId);
    }

    @Test
    void authenticatedUser_shouldCancelReservation() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();
        UUID resourceId = UUID.randomUUID();

        Instant heldAt = Instant.parse("2026-12-06T10:00:00Z");
        Instant expiresAt = heldAt.plusSeconds(300);
        Instant cancelledAt = heldAt.plusSeconds(30);

        CancelReservationResponse response = new CancelReservationResponse(
                reservationId,
                resourceId,
                ReservationStatus.CANCELLED,
                heldAt,
                expiresAt,
                cancelledAt
        );

        when(reservationService.cancelReservation(userId, reservationId))
                .thenReturn(response);

        mockMvc.perform(post(
                        "/api/v1/reservations/{reservationId}/cancel",
                        reservationId
                ).with(jwt().jwt(jwt -> jwt.subject(userId.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reservationId").value(reservationId.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledAt").value(cancelledAt.toString()));

        verify(reservationService).cancelReservation(userId, reservationId);
    }
}
