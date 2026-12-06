
package com.malik.reservation.reservation.service;

import com.malik.reservation.common.exception.BusinessException;
import com.malik.reservation.common.exception.InvalidRequestException;
import com.malik.reservation.common.exception.ResourceNotFoundException;
import com.malik.reservation.event.entity.EventStatus;
import com.malik.reservation.idempotency.entity.IdempotencyRecord;
import com.malik.reservation.idempotency.repo.IdempotencyLockRepository;
import com.malik.reservation.idempotency.repo.IdempotencyRecordRepository;
import com.malik.reservation.reservation.dto.HoldReservationRequest;
import com.malik.reservation.reservation.dto.HoldReservationResponse;
import com.malik.reservation.reservation.entity.Reservation;
import com.malik.reservation.reservation.entity.ReservationStatus;
import com.malik.reservation.reservation.repo.ReservationRepository;
import com.malik.reservation.resource.entity.Resource;
import com.malik.reservation.resource.entity.ResourceStatus;
import com.malik.reservation.resource.repo.ResourceRepository;
import com.malik.reservation.user.entity.AppUser;
import com.malik.reservation.user.repo.AppUserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class ReservationService {

    private static final String OPERATION = "CREATE_HOLD";
    private static final Duration HOLD_DURATION = Duration.ofMinutes(5);
    private static final Duration IDEMPOTENCY_RETENTION = Duration.ofHours(24);

    private final AppUserRepository appUserRepository;
    private final ResourceRepository resourceRepository;
    private final ReservationRepository reservationRepository;
    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final IdempotencyLockRepository idempotencyLockRepository;

    public ReservationService(
            AppUserRepository appUserRepository,
            ResourceRepository resourceRepository,
            ReservationRepository reservationRepository,
            IdempotencyRecordRepository idempotencyRecordRepository,
            IdempotencyLockRepository idempotencyLockRepository
    ) {
        this.appUserRepository = appUserRepository;
        this.resourceRepository = resourceRepository;
        this.reservationRepository = reservationRepository;
        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.idempotencyLockRepository = idempotencyLockRepository;
    }

    @Transactional
    public HoldReservationResponse createHold(
            UUID userId,
            String idempotencyKey,
            HoldReservationRequest request
    ) {
        validateIdempotencyKey(idempotencyKey);

        if (request == null || request.resourceId() == null) {
            throw new InvalidRequestException("Resource ID is required");
        }

        String payloadHash = hashPayload(request);
        String lockKey = userId + ":" + OPERATION + ":" + idempotencyKey;

        // Held until the transaction completes.
        idempotencyLockRepository.acquire(lockKey);

        // Used only for checking idempotency-record expiration.
        Instant idempotencyCheckTime = Instant.now();

        AppUser user = appUserRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        var existingRecord = idempotencyRecordRepository
                .findByUser_IdAndOperationAndKey(userId, OPERATION, idempotencyKey);

        if (existingRecord.isPresent()) {
            IdempotencyRecord record = existingRecord.get();

            if (record.getExpiresAt().isAfter(idempotencyCheckTime)) {
                if (!record.getPayloadHash().equals(payloadHash)) {
                    throw new BusinessException(
                            "Idempotency key was already used with a different request"
                    );
                }

                return replayResponse(record);
            }

            idempotencyRecordRepository.deleteExpiredRecord(
                    userId,
                    OPERATION,
                    idempotencyKey,
                    idempotencyCheckTime
            );
        }

        // Acquire the resource lock before capturing business time.
        Resource resource = resourceRepository.findByIdForUpdate(request.resourceId())
                .orElseThrow(() -> new ResourceNotFoundException("Resource not found"));

        // Business timestamps must reflect when the resource lock was acquired.
        Instant now = Instant.now();

        if (resource.getEvent().getStatus() != EventStatus.PUBLISHED) {
            throw new BusinessException("Reservations are only allowed for published events");
        }

        var activeReservation = reservationRepository
                .findByResource_IdAndStatusIn(
                        resource.getId(),
                        List.of(ReservationStatus.HELD, ReservationStatus.CONFIRMED)
                );

        if (activeReservation.isPresent()) {
            Reservation reservation = activeReservation.get();

            if (reservation.getStatus() == ReservationStatus.HELD
                    && !now.isBefore(reservation.getExpiresAt())) {

                reservation.expire(now);
                resource.release();

                // Persist EXPIRED before inserting another active reservation.
                reservationRepository.flush();
            } else {
                throw new BusinessException("Resource is not available");
            }
        }

        if (resource.getStatus() != ResourceStatus.AVAILABLE) {
            throw new BusinessException("Resource is not available");
        }

        resource.hold();

        Instant expiresAt = now.plus(HOLD_DURATION);

        Reservation reservation = Reservation.createHold(
                user,
                resource,
                now,
                expiresAt
        );

        Reservation savedReservation = reservationRepository.saveAndFlush(reservation);

        IdempotencyRecord idempotencyRecord = IdempotencyRecord.create(
                user,
                OPERATION,
                idempotencyKey,
                payloadHash,
                201,
                ReservationStatus.HELD,
                expiresAt,
                savedReservation,
                now.plus(IDEMPOTENCY_RETENTION)
        );

        idempotencyRecordRepository.save(idempotencyRecord);

        return toResponse(savedReservation);
    }

    private HoldReservationResponse replayResponse(IdempotencyRecord record) {
        Reservation reservation = record.getReservation();

        return new HoldReservationResponse(
                reservation.getId(),
                reservation.getResource().getId(),
                record.getResultReservationStatus(),
                reservation.getHeldAt(),
                record.getResultExpiresAt()
        );
    }

    private HoldReservationResponse toResponse(Reservation reservation) {
        return new HoldReservationResponse(
                reservation.getId(),
                reservation.getResource().getId(),
                reservation.getStatus(),
                reservation.getHeldAt(),
                reservation.getExpiresAt()
        );
    }

    private void validateIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new InvalidRequestException("Idempotency-Key header is required");
        }

        if (key.length() > 255) {
            throw new InvalidRequestException(
                    "Idempotency-Key must not exceed 255 characters"
            );
        }
    }

    private String hashPayload(HoldReservationRequest request) {
        String normalizedPayload = request.resourceId().toString();

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    normalizedPayload.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}
