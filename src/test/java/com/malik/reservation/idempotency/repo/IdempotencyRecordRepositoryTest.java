
package com.malik.reservation.idempotency.repo;

import com.malik.reservation.idempotency.entity.IdempotencyRecord;
import com.malik.reservation.reservation.entity.Reservation;
import com.malik.reservation.reservation.entity.ReservationStatus;
import com.malik.reservation.resource.entity.Resource;
import com.malik.reservation.event.entity.Event;
import com.malik.reservation.user.entity.AppUser;
import com.malik.reservation.user.entity.UserRole;
import com.malik.reservation.reservation.repo.ReservationRepository;
import com.malik.reservation.resource.repo.ResourceRepository;
import com.malik.reservation.event.repo.EventRepository;
import com.malik.reservation.user.repo.AppUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class IdempotencyRecordRepositoryTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", POSTGRES::getJdbcUrl);
        registry.add("DB_USERNAME", POSTGRES::getUsername);
        registry.add("DB_PASSWORD", POSTGRES::getPassword);
    }

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Test
    void shouldSaveAndRetrieveIdempotencyRecord() {
        TestData data = createTestData();

        Optional<IdempotencyRecord> result =
                idempotencyRecordRepository.findByUser_IdAndOperationAndKey(data.user().getId(), "CREATE_HOLD", "test-key");

        assertThat(result).isPresent();
        assertThat(result.get().getPayloadHash()).isEqualTo("a".repeat(64));
        assertThat(result.get().getReservation().getId())
                .isEqualTo(data.reservation().getId());
    }

    @Test
    void shouldDeleteExpiredRecord() {
        TestData data = createTestData();

        int deleted = idempotencyRecordRepository.deleteExpiredRecord(
                data.user().getId(),
                "CREATE_HOLD",
                "test-key",
                Instant.now().plusSeconds(7200)
        );

        assertThat(deleted).isEqualTo(1);

        assertThat(idempotencyRecordRepository
                .findByUser_IdAndOperationAndKey(data.user().getId(), "CREATE_HOLD", "test-key"))
                .isEmpty();
    }

    @Test
    void shouldNotDeleteRecordThatHasNotExpired() {
        TestData data = createTestData();

        int deleted = idempotencyRecordRepository.deleteExpiredRecord(
                data.user().getId(),
                "CREATE_HOLD",
                "test-key",
                Instant.now()
        );

        assertThat(deleted).isZero();

        assertThat(idempotencyRecordRepository
                .findByUser_IdAndOperationAndKey(data.user().getId(), "CREATE_HOLD", "test-key"))
                .isPresent();
    }

    @Test
    void deletingIdempotencyRecordShouldNotDeleteReservation() {
        TestData data = createTestData();

        idempotencyRecordRepository.deleteExpiredRecord(
                data.user().getId(),
                "CREATE_HOLD",
                "test-key",
                Instant.now()
        );

        assertThat(reservationRepository.findById(data.reservation().getId()))
                .isPresent();
    }

    private TestData createTestData() {
        Instant now = Instant.now();

        AppUser user = appUserRepository.save(
                AppUser.create(
                        "Test User",
                        UUID.randomUUID() + "@test.com",
                        "test-password-hash",
                        UserRole.USER
                )
        );

        Event event = eventRepository.save(
                Event.createDraft(
                        "Test Event",
                        "Description",
                        "Test Location",
                        now.plusSeconds(3600),
                        now.plusSeconds(7200),
                        30
                )
        );

        event.publish();

        Resource resource = resourceRepository.save(Resource.create(event, "A-1"));

        resource.hold();

        Reservation reservation = reservationRepository.save(
                Reservation.createHold(
                        user,
                        resource,
                        now.minusSeconds(600),
                        now.minusSeconds(300)
                )
        );

        resourceRepository.save(resource);

        IdempotencyRecord record = IdempotencyRecord.create(
                user,
                "CREATE_HOLD",
                "test-key",
                "a".repeat(64),
                201,
                ReservationStatus.HELD,
                now.minusSeconds(300),
                reservation,
                now.plusSeconds(3600)
        );

        idempotencyRecordRepository.save(record);

        return new TestData(user, reservation);
    }

    private record TestData(AppUser user, Reservation reservation) {}
}
