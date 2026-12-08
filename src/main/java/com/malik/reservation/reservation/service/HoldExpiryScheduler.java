
package com.malik.reservation.reservation.service;

import com.malik.reservation.reservation.entity.Reservation;
import com.malik.reservation.reservation.entity.ReservationStatus;
import com.malik.reservation.reservation.repo.ReservationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class HoldExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(HoldExpiryScheduler.class);

    private final ReservationRepository reservationRepository;
    private final ReservationService reservationService;

    public HoldExpiryScheduler(ReservationRepository reservationRepository, ReservationService reservationService) {
        this.reservationRepository = reservationRepository;
        this.reservationService = reservationService;
    }

    @Scheduled(fixedDelayString = "${reservation.hold-expiry.scan-interval-ms:30000}")
    public void expireHolds() {
        List<Reservation> expiredCandidates = reservationRepository
                        .findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(ReservationStatus.HELD, Instant.now());

        for (Reservation candidate : expiredCandidates) {
            UUID reservationId = candidate.getId();

            try {
                boolean expired = reservationService.expireHold(reservationId);

                if (expired) {
                    log.info("Expired reservation hold {}", reservationId);
                }
            } catch (Exception exception) {
                // A single bad row must not stop processing the remaining batch.
                log.error("Failed to expire reservation hold {}", reservationId, exception);
            }
        }
    }
}
