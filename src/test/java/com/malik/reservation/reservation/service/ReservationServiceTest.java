
package com.malik.reservation.reservation.service;

import com.malik.reservation.common.exception.BusinessException;
import com.malik.reservation.common.exception.InvalidRequestException;
import com.malik.reservation.common.exception.ResourceNotFoundException;
import com.malik.reservation.event.entity.Event;
import com.malik.reservation.event.entity.EventStatus;
import com.malik.reservation.idempotency.entity.IdempotencyRecord;
import com.malik.reservation.idempotency.repo.IdempotencyLockRepository;
import com.malik.reservation.idempotency.repo.IdempotencyRecordRepository;
import com.malik.reservation.reservation.dto.CancelReservationResponse;
import com.malik.reservation.reservation.dto.ConfirmReservationResponse;
import com.malik.reservation.reservation.dto.HoldReservationRequest;
import com.malik.reservation.reservation.dto.HoldReservationResponse;
import com.malik.reservation.reservation.entity.Reservation;
import com.malik.reservation.reservation.entity.ReservationStatus;
import com.malik.reservation.reservation.repo.ReservationRepository;
import com.malik.reservation.resource.entity.Resource;
import com.malik.reservation.resource.entity.ResourceStatus;
import com.malik.reservation.resource.repo.ResourceRepository;
import com.malik.reservation.user.entity.AppUser;
import com.malik.reservation.user.entity.UserRole;
import com.malik.reservation.user.repo.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReservationServiceTest {

    private static final String IDEMPOTENCY_KEY = "hold-request-001";
    private static final String OPERATION = "CREATE_HOLD";

    @Mock
    private AppUserRepository appUserRepository;

    @Mock
    private ResourceRepository resourceRepository;

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Mock
    private IdempotencyLockRepository idempotencyLockRepository;

    @InjectMocks
    private ReservationService reservationService;

    private UUID userId;
    private UUID resourceId;

    private AppUser user;
    private Event event;
    private Resource resource;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        resourceId = UUID.randomUUID();

        user = AppUser.create(
                "Test User",
                "test@example.com",
                "password-hash",
                UserRole.USER
        );
        ReflectionTestUtils.setField(user, "id", userId);

        event = createPublishedEvent();

        resource = Resource.create(event, "A-101");
        ReflectionTestUtils.setField(resource, "id", resourceId);
    }

    @Test
    void createHold_shouldCreateHeldReservation_whenResourceIsAvailable() {
        when(appUserRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByResource_IdAndStatusIn(eq(resourceId), any()))
                .thenReturn(Optional.empty());

        when(reservationRepository.saveAndFlush(any(Reservation.class)))
                .thenAnswer(invocation -> {
                    Reservation reservation = invocation.getArgument(0);
                    ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());
                    return reservation;
                });

        HoldReservationResponse response = reservationService.createHold(
                userId,
                IDEMPOTENCY_KEY,
                new HoldReservationRequest(resourceId)
        );

        assertNotNull(response.reservationId());
        assertEquals(resourceId, response.resourceId());
        assertEquals(ReservationStatus.HELD, response.status());
        assertNotNull(response.heldAt());
        assertEquals(response.heldAt().plusSeconds(300), response.expiresAt());

        assertEquals(ResourceStatus.HELD, resource.getStatus());

        verify(idempotencyLockRepository).acquire(userId + ":" + OPERATION + ":" + IDEMPOTENCY_KEY);
        verify(resourceRepository).findByIdForUpdate(resourceId);
        verify(reservationRepository).saveAndFlush(any(Reservation.class));
        verify(idempotencyRecordRepository).save(any(IdempotencyRecord.class));
    }

    @Test
    void createHold_shouldReplayOriginalResponse_whenSameKeyAndPayloadAreUsed() {
        Instant heldAt = Instant.now().minusSeconds(30);
        Instant holdExpiresAt = heldAt.plusSeconds(300);

        Reservation originalReservation = Reservation.createHold(
                user,
                resource,
                heldAt,
                holdExpiresAt
        );
        ReflectionTestUtils.setField(originalReservation, "id", UUID.randomUUID());

        IdempotencyRecord record = IdempotencyRecord.create(
                user,
                OPERATION,
                IDEMPOTENCY_KEY,
                hashResourceId(resourceId),
                201,
                ReservationStatus.HELD,
                holdExpiresAt,
                originalReservation,
                Instant.now().plusSeconds(3600)
        );

        when(appUserRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(idempotencyRecordRepository.findByUser_IdAndOperationAndKey(userId, OPERATION, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(record));

        HoldReservationResponse response = reservationService.createHold(userId, IDEMPOTENCY_KEY, new HoldReservationRequest(resourceId));

        assertEquals(originalReservation.getId(), response.reservationId());
        assertEquals(resourceId, response.resourceId());
        assertEquals(ReservationStatus.HELD, response.status());
        assertEquals(heldAt, response.heldAt());
        assertEquals(holdExpiresAt, response.expiresAt());

        verify(idempotencyLockRepository).acquire(anyString());
        verifyNoInteractions(resourceRepository);
        verifyNoInteractions(reservationRepository);
        verify(idempotencyRecordRepository, never()).save(any());
    }

    @Test
    void createHold_shouldThrowBusinessException_whenSameKeyHasDifferentPayload() {
        UUID anotherResourceId = UUID.randomUUID();

        Reservation originalReservation = Reservation.createHold(
                user,
                resource,
                Instant.now(),
                Instant.now().plusSeconds(300)
        );

        IdempotencyRecord record = IdempotencyRecord.create(
                user,
                OPERATION,
                IDEMPOTENCY_KEY,
                hashResourceId(resourceId),
                201,
                ReservationStatus.HELD,
                originalReservation.getExpiresAt(),
                originalReservation,
                Instant.now().plusSeconds(3600)
        );

        when(appUserRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(idempotencyRecordRepository.findByUser_IdAndOperationAndKey(
                userId,
                OPERATION,
                IDEMPOTENCY_KEY
        )).thenReturn(Optional.of(record));

        assertThrows(BusinessException.class,
                () -> reservationService.createHold(userId, IDEMPOTENCY_KEY, new HoldReservationRequest(anotherResourceId))
        );

        verifyNoInteractions(resourceRepository);
        verify(reservationRepository, never()).saveAndFlush(any());
    }

    @Test
    void createHold_shouldThrowBusinessException_whenResourceHasActiveHold() {
        Instant heldAt = Instant.now();
        Instant expiresAt = heldAt.plusSeconds(300);

        Reservation activeReservation = Reservation.createHold(
                user,
                resource,
                heldAt,
                expiresAt
        );

        resource.hold();

        when(appUserRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByResource_IdAndStatusIn(eq(resourceId), any()))
                .thenReturn(Optional.of(activeReservation));

        assertThrows(BusinessException.class,
                () -> reservationService.createHold(userId, IDEMPOTENCY_KEY, new HoldReservationRequest(resourceId))
        );

        assertEquals(ResourceStatus.HELD, resource.getStatus());

        verify(reservationRepository, never()).saveAndFlush(any());
        verify(idempotencyRecordRepository, never()).save(any());
    }

    @Test
    void createHold_shouldThrowBusinessException_whenResourceHasConfirmedReservation() {
        Instant heldAt = Instant.now();
        Instant expiresAt = heldAt.plusSeconds(300);

        Reservation confirmedReservation = Reservation.createHold(
                user,
                resource,
                heldAt,
                expiresAt
        );
        confirmedReservation.confirm(heldAt.plusSeconds(10));

        resource.hold();
        resource.book();

        when(appUserRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByResource_IdAndStatusIn(
                eq(resourceId),
                any()
        )).thenReturn(Optional.of(confirmedReservation));

        assertThrows(BusinessException.class,
                () -> reservationService.createHold(userId, IDEMPOTENCY_KEY, new HoldReservationRequest(resourceId))
        );

        assertEquals(ResourceStatus.BOOKED, resource.getStatus());

        verify(reservationRepository, never()).saveAndFlush(any());
    }

    @Test
    void createHold_shouldExpireOldHoldAndCreateNewHold_whenPreviousHoldExpired() {
        Instant oldHeldAt = Instant.now().minusSeconds(600);
        Instant oldExpiresAt = oldHeldAt.plusSeconds(300);

        Reservation expiredReservation = Reservation.createHold(
                user,
                resource,
                oldHeldAt,
                oldExpiresAt
        );

        resource.hold();

        when(appUserRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByResource_IdAndStatusIn(eq(resourceId), any()))
                .thenReturn(Optional.of(expiredReservation));

        when(reservationRepository.saveAndFlush(any(Reservation.class)))
                .thenAnswer(invocation -> {
                    Reservation reservation = invocation.getArgument(0);
                    ReflectionTestUtils.setField(
                            reservation,
                            "id",
                            UUID.randomUUID()
                    );
                    return reservation;
                });

        HoldReservationResponse response = reservationService.createHold(
                userId,
                IDEMPOTENCY_KEY,
                new HoldReservationRequest(resourceId)
        );

        assertEquals(ReservationStatus.EXPIRED, expiredReservation.getStatus());
        assertEquals(ResourceStatus.HELD, resource.getStatus());

        assertEquals(ReservationStatus.HELD, response.status());
        assertNotNull(response.reservationId());
        assertNotEquals(expiredReservation.getId(), response.reservationId());

        InOrder inOrder = inOrder(reservationRepository);

        inOrder.verify(reservationRepository).flush();
        inOrder.verify(reservationRepository).saveAndFlush(any(Reservation.class));

        verify(idempotencyRecordRepository).save(any(IdempotencyRecord.class));
    }

    @Test
    void createHold_shouldRejectRequest_whenEventIsNotPublished() {
        event = createDraftEvent();
        resource = Resource.create(event, "A-101");
        ReflectionTestUtils.setField(resource, "id", resourceId);

        when(appUserRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        assertThrows(BusinessException.class,
                () -> reservationService.createHold(userId, IDEMPOTENCY_KEY,
                        new HoldReservationRequest(resourceId)
                )
        );

        verify(reservationRepository, never()).saveAndFlush(any());
        verify(idempotencyRecordRepository, never()).save(any());
    }

    @Test
    void createHold_shouldThrowNotFound_whenUserDoesNotExist() {
        when(appUserRepository.findById(userId))
                .thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> reservationService.createHold(userId, IDEMPOTENCY_KEY, new HoldReservationRequest(resourceId))
        );

        verifyNoInteractions(resourceRepository);
        verifyNoInteractions(reservationRepository);
    }

    @Test
    void createHold_shouldThrowNotFound_whenResourceDoesNotExist() {
        when(appUserRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> reservationService.createHold(
                        userId,
                        IDEMPOTENCY_KEY,
                        new HoldReservationRequest(resourceId)
                )
        );

        verify(reservationRepository, never()).saveAndFlush(any());
        verify(idempotencyRecordRepository, never()).save(any());
    }

    @Test
    void createHold_shouldDeleteExpiredIdempotencyRecord_beforeCreatingNewHold() {
        IdempotencyRecord expiredRecord = IdempotencyRecord.create(
                user,
                OPERATION,
                IDEMPOTENCY_KEY,
                hashResourceId(resourceId),
                201,
                ReservationStatus.HELD,
                Instant.now().minusSeconds(600),
                Reservation.createHold(
                        user,
                        resource,
                        Instant.now().minusSeconds(900),
                        Instant.now().minusSeconds(600)
                ),
                Instant.now().minusSeconds(1)
        );

        when(appUserRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(idempotencyRecordRepository.findByUser_IdAndOperationAndKey(userId, OPERATION, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(expiredRecord));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByResource_IdAndStatusIn(eq(resourceId), any()))
                .thenReturn(Optional.empty());

        when(reservationRepository.saveAndFlush(any(Reservation.class)))
                .thenAnswer(invocation -> {
                    Reservation reservation = invocation.getArgument(0);
                    ReflectionTestUtils.setField(
                            reservation,
                            "id",
                            UUID.randomUUID()
                    );
                    return reservation;
                });

        HoldReservationResponse response = reservationService.createHold(
                userId,
                IDEMPOTENCY_KEY,
                new HoldReservationRequest(resourceId)
        );

        assertEquals(ReservationStatus.HELD, response.status());

        verify(idempotencyRecordRepository).deleteExpiredRecord(
                eq(userId),
                eq(OPERATION),
                eq(IDEMPOTENCY_KEY),
                any(Instant.class)
        );

        verify(idempotencyRecordRepository).save(any(IdempotencyRecord.class));
    }

    @Test
    void createHold_shouldRejectBlankIdempotencyKey() {
        assertThrows(InvalidRequestException.class,
                () -> reservationService.createHold(userId, " ", new HoldReservationRequest(resourceId))
        );

        verifyNoInteractions(idempotencyLockRepository);
    }

    @Test
    void createHold_shouldRejectIdempotencyKeyLongerThan255Characters() {
        String longKey = "a".repeat(256);

        assertThrows(
                InvalidRequestException.class,
                () -> reservationService.createHold(
                        userId,
                        longKey,
                        new HoldReservationRequest(resourceId)
                )
        );

        verifyNoInteractions(idempotencyLockRepository);
    }

    @Test
    void createHold_shouldRejectNullRequest() {
        assertThrows(
                InvalidRequestException.class,
                () -> reservationService.createHold(
                        userId,
                        IDEMPOTENCY_KEY,
                        null
                )
        );

        verifyNoInteractions(idempotencyLockRepository);
    }

    @Test
    void createHold_shouldRejectRequestWithNullResourceId() {
        assertThrows(
                InvalidRequestException.class,
                () -> reservationService.createHold(
                        userId,
                        IDEMPOTENCY_KEY,
                        new HoldReservationRequest(null)
                )
        );

        verifyNoInteractions(idempotencyLockRepository);
    }

    @Test
    void createHold_shouldRejectNullIdempotencyKey() {
        assertThrows(InvalidRequestException.class,
                () -> reservationService.createHold(userId, null, new HoldReservationRequest(resourceId))
        );

        verifyNoInteractions(idempotencyLockRepository);
    }

    @Test
    void confirmReservation_shouldConfirmHoldAndBookResource() {
        Instant heldAt = Instant.now();
        Instant expiresAt = heldAt.plusSeconds(300);

        Reservation reservation = Reservation.createHold(user, resource, heldAt, expiresAt);

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());
        resource.hold();

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        ConfirmReservationResponse response = reservationService.confirmReservation(userId, reservation.getId());

        assertEquals(ReservationStatus.CONFIRMED, response.status());
        assertNotNull(response.confirmedAt());
        assertEquals(ResourceStatus.BOOKED, resource.getStatus());

        verify(resourceRepository).findByIdForUpdate(resourceId);
        verify(reservationRepository).findByIdForUpdate(reservation.getId());
    }

    @Test
    void confirmReservation_shouldBeIdempotent_whenAlreadyConfirmed() {
        Instant heldAt = Instant.now();
        Instant expiresAt = heldAt.plusSeconds(300);

        Reservation reservation = Reservation.createHold(user, resource, heldAt, expiresAt);

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());

        resource.hold();
        resource.book();
        reservation.confirm(heldAt.plusSeconds(10));

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        ConfirmReservationResponse response = reservationService.confirmReservation(userId, reservation.getId());

        assertEquals(ReservationStatus.CONFIRMED, response.status());
        assertEquals(heldAt.plusSeconds(10), response.confirmedAt());
        assertEquals(ResourceStatus.BOOKED, resource.getStatus());
    }

    @Test
    void confirmReservation_shouldReject_whenReservationBelongsToAnotherUser() {
        UUID anotherUserId = UUID.randomUUID();

        Instant heldAt = Instant.now();
        Reservation reservation = Reservation.createHold(user, resource, heldAt, heldAt.plusSeconds(300));

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());
        resource.hold();

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        assertThrows(
                ResourceNotFoundException.class,
                () -> reservationService.confirmReservation(anotherUserId, reservation.getId())
        );

        assertEquals(ReservationStatus.HELD, reservation.getStatus());
        assertEquals(ResourceStatus.HELD, resource.getStatus());
    }

    @Test
    void cancelReservation_shouldCancelHeldReservationAndReleaseResource() {
        Instant heldAt = Instant.now();
        Reservation reservation = Reservation.createHold(user, resource, heldAt, heldAt.plusSeconds(300));

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());
        resource.hold();

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(reservation));
        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));
        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        CancelReservationResponse response = reservationService.cancelReservation(userId, reservation.getId());

        assertEquals(ReservationStatus.CANCELLED, response.status());
        assertNotNull(response.cancelledAt());
        assertEquals(ResourceStatus.AVAILABLE, resource.getStatus());
    }

    @Test
    void cancelReservation_shouldCancelConfirmedReservationBeforeCutoff() {
        Instant heldAt = Instant.now();
        Reservation reservation = Reservation.createHold(user, resource, heldAt, heldAt.plusSeconds(300));

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());

        resource.hold();
        resource.book();
        reservation.confirm(heldAt.plusSeconds(10));

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(reservation));
        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));
        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        CancelReservationResponse response = reservationService.cancelReservation(userId, reservation.getId());

        assertEquals(ReservationStatus.CANCELLED, response.status());
        assertEquals(ResourceStatus.AVAILABLE, resource.getStatus());
    }

    @Test
    void cancelReservation_shouldRejectWhenCancellationCutoffHasPassed() {
        Instant heldAt = Instant.now();
        Reservation reservation = Reservation.createHold(user, resource, heldAt, heldAt.plusSeconds(300));

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());

        resource.hold();
        resource.book();
        reservation.confirm(heldAt.plusSeconds(10));

        // Event starts in the future, but its 30-minute cutoff has passed.
        Event eventWithPassedCutoff = Event.createDraft(
                "Test Event",
                "Test Description",
                "Pune",
                Instant.now().plusSeconds(600),
                Instant.now().plusSeconds(3600),
                30
        );
        eventWithPassedCutoff.publish();

        Resource bookedResource = Resource.create(eventWithPassedCutoff, "A-101");
        ReflectionTestUtils.setField(bookedResource, "id", resourceId);
        bookedResource.hold();
        bookedResource.book();

        Reservation bookedReservation = Reservation.createHold(user, bookedResource, heldAt, heldAt.plusSeconds(300));
        ReflectionTestUtils.setField(bookedReservation, "id", reservation.getId());
        bookedReservation.confirm(heldAt.plusSeconds(10));

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(bookedReservation));
        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(bookedResource));
        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(bookedReservation));

        assertThrows(
                BusinessException.class,
                () -> reservationService.cancelReservation(userId, reservation.getId())
        );

        assertEquals(ReservationStatus.CONFIRMED, bookedReservation.getStatus());
        assertEquals(ResourceStatus.BOOKED, bookedResource.getStatus());
    }

    @Test
    void cancelReservation_shouldRejectWhenReservationBelongsToAnotherUser() {
        Instant heldAt = Instant.now();
        Reservation reservation = Reservation.createHold(user, resource, heldAt, heldAt.plusSeconds(300));

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());
        resource.hold();

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(reservation));
        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));
        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        assertThrows(
                ResourceNotFoundException.class,
                () -> reservationService.cancelReservation(UUID.randomUUID(), reservation.getId())
        );

        assertEquals(ReservationStatus.HELD, reservation.getStatus());
        assertEquals(ResourceStatus.HELD, resource.getStatus());
    }

    @Test
    void cancelReservation_shouldBeIdempotentWhenAlreadyCancelled() {
        Instant heldAt = Instant.now();
        Reservation reservation = Reservation.createHold(user, resource, heldAt, heldAt.plusSeconds(300));

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());
        resource.hold();
        reservation.cancel(heldAt.plusSeconds(10));
        resource.release();

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(reservation));
        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));
        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        CancelReservationResponse response = reservationService.cancelReservation(userId, reservation.getId());

        assertEquals(ReservationStatus.CANCELLED, response.status());
        assertEquals(ResourceStatus.AVAILABLE, resource.getStatus());
    }


    @Test
    void expireHold_shouldExpireReservationAndReleaseResource_whenHoldHasExpired() {
        Instant heldAt = Instant.now().minusSeconds(600);
        Instant expiresAt = heldAt.plusSeconds(300);

        Reservation reservation = Reservation.createHold(
                user,
                resource,
                heldAt,
                expiresAt
        );

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());
        resource.hold();

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        boolean expired = reservationService.expireHold(reservation.getId());

        assertTrue(expired);
        assertEquals(ReservationStatus.EXPIRED, reservation.getStatus());
        assertEquals(ResourceStatus.AVAILABLE, resource.getStatus());

        InOrder inOrder = inOrder(resourceRepository, reservationRepository);
        inOrder.verify(resourceRepository).findByIdForUpdate(resourceId);
        inOrder.verify(reservationRepository).findByIdForUpdate(reservation.getId());
    }

    @Test
    void expireHold_shouldNotExpireReservation_whenHoldHasNotExpired() {
        Instant heldAt = Instant.now();
        Instant expiresAt = heldAt.plusSeconds(300);

        Reservation reservation = Reservation.createHold(user, resource, heldAt, expiresAt);

        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());
        resource.hold();

        when(reservationRepository.findById(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        when(resourceRepository.findByIdForUpdate(resourceId))
                .thenReturn(Optional.of(resource));

        when(reservationRepository.findByIdForUpdate(reservation.getId()))
                .thenReturn(Optional.of(reservation));

        boolean expired = reservationService.expireHold(reservation.getId());

        assertFalse(expired);
        assertEquals(ReservationStatus.HELD, reservation.getStatus());
        assertEquals(ResourceStatus.HELD, resource.getStatus());
    }


    private Event createDraftEvent() {
        return Event.createDraft(
                "Test Event",
                "Test Description",
                "Pune",
                Instant.parse("2027-01-01T10:00:00Z"),
                Instant.parse("2027-01-01T12:00:00Z"),
                30
        );
    }

    private Event createPublishedEvent() {
        Event publishedEvent = createDraftEvent();
        publishedEvent.publish();
        return publishedEvent;
    }

    private String hashResourceId(UUID id) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    id.toString().getBytes(StandardCharsets.UTF_8)
            );
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
