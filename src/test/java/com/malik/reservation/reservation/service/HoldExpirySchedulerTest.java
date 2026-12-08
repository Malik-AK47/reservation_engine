
package com.malik.reservation.reservation.service;

import com.malik.reservation.reservation.entity.Reservation;
import com.malik.reservation.reservation.entity.ReservationStatus;
import com.malik.reservation.reservation.repo.ReservationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class HoldExpirySchedulerTest {

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private ReservationService reservationService;

    @Test
    void expireHolds_shouldSendExpiredCandidatesToService() {
        UUID reservationId = UUID.randomUUID();

        Reservation candidate = mock(Reservation.class);
        when(candidate.getId()).thenReturn(reservationId);

        when(reservationRepository
                .findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(eq(ReservationStatus.HELD), any(Instant.class)))
                .thenReturn(List.of(candidate));

        HoldExpiryScheduler scheduler = new HoldExpiryScheduler(reservationRepository, reservationService);

        scheduler.expireHolds();

        verify(reservationService).expireHold(reservationId);
    }
}
