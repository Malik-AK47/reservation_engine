
package com.malik.reservation.reservation.service;

import com.malik.reservation.common.exception.BusinessException;
import com.malik.reservation.event.entity.Event;
import com.malik.reservation.event.repo.EventRepository;
import com.malik.reservation.idempotency.repo.IdempotencyRecordRepository;
import com.malik.reservation.reservation.dto.HoldReservationRequest;
import com.malik.reservation.reservation.dto.HoldReservationResponse;
import com.malik.reservation.reservation.repo.ReservationRepository;
import com.malik.reservation.resource.entity.Resource;
import com.malik.reservation.resource.entity.ResourceStatus;
import com.malik.reservation.resource.repo.ResourceRepository;
import com.malik.reservation.user.entity.AppUser;
import com.malik.reservation.user.entity.UserRole;
import com.malik.reservation.user.repo.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "security.jwt.secret=reservation-engine-test-secret-key-minimum-32-bytes",
        "security.jwt.access-token-ttl=15m"
})
@Testcontainers
class ReservationConcurrencyIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", POSTGRES::getJdbcUrl);
        registry.add("DB_USERNAME", POSTGRES::getUsername);
        registry.add("DB_PASSWORD", POSTGRES::getPassword);
    }

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("""
                TRUNCATE TABLE
                    idempotency_records,
                    reservations,
                    resources,
                    events,
                    app_users
                CASCADE
                """);
    }

    @Test
    void concurrentUsers_cannotHoldSameResource() throws Exception {
        AppUser firstUser = createUser("first");
        AppUser secondUser = createUser("second");

        Resource resource = createPublishedResource();

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);

            Future<HoldReservationResponse> firstRequest = submitHold(
                    executor,
                    firstUser.getId(),
                    "concurrent-key-001",
                    resource.getId(),
                    ready,
                    start
            );

            Future<HoldReservationResponse> secondRequest = submitHold(
                    executor,
                    secondUser.getId(),
                    "concurrent-key-002",
                    resource.getId(),
                    ready,
                    start
            );

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

            // Release both worker threads at approximately the same time.
            start.countDown();

            Outcome firstOutcome = getOutcome(firstRequest);
            Outcome secondOutcome = getOutcome(secondRequest);

            int successfulRequests = countSuccessful(firstOutcome, secondOutcome);
            int businessRuleFailures = countBusinessFailures(firstOutcome, secondOutcome);

            assertThat(successfulRequests).isEqualTo(1);
            assertThat(businessRuleFailures).isEqualTo(1);

            assertThat(reservationRepository.count()).isEqualTo(1);

            Resource persistedResource = resourceRepository.findById(resource.getId())
                    .orElseThrow();

            assertThat(persistedResource.getStatus()).isEqualTo(ResourceStatus.HELD);

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentRequests_sameIdempotencyKey_shouldReplaySameReservation()
            throws Exception {

        AppUser user = createUser("same-key");
        Resource resource = createPublishedResource();

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);

            Future<HoldReservationResponse> firstRequest = submitHold(
                    executor,
                    user.getId(),
                    "same-key-concurrent",
                    resource.getId(),
                    ready,
                    start
            );

            Future<HoldReservationResponse> secondRequest = submitHold(
                    executor,
                    user.getId(),
                    "same-key-concurrent",
                    resource.getId(),
                    ready,
                    start
            );

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

            start.countDown();

            HoldReservationResponse firstResponse = firstRequest.get(20, TimeUnit.SECONDS);

            HoldReservationResponse secondResponse = secondRequest.get(20, TimeUnit.SECONDS);

            assertThat(firstResponse.reservationId())
                    .isEqualTo(secondResponse.reservationId());

            assertThat(firstResponse.resourceId())
                    .isEqualTo(secondResponse.resourceId());

            assertThat(reservationRepository.count()).isEqualTo(1);
            assertThat(idempotencyRecordRepository.count()).isEqualTo(1);

        } finally {
            executor.shutdownNow();
        }
    }


    @Test
    void concurrentRequests_sameIdempotencyKeyWithDifferentPayload_shouldRejectOneRequest() throws Exception {
        AppUser user = createUser("different-payload");

        Resource firstResource = createPublishedResource();
        Resource secondResource = createPublishedResource();

        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);

            String sameIdempotencyKey = "same-key-different-payload";

            Future<HoldReservationResponse> firstRequest = submitHold(
                    executor,
                    user.getId(),
                    sameIdempotencyKey,
                    firstResource.getId(),
                    ready,
                    start
            );

            Future<HoldReservationResponse> secondRequest = submitHold(
                    executor,
                    user.getId(),
                    sameIdempotencyKey,
                    secondResource.getId(),
                    ready,
                    start
            );

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

            start.countDown();

            Outcome firstOutcome = getOutcome(firstRequest);
            Outcome secondOutcome = getOutcome(secondRequest);

            assertThat(countSuccessful(firstOutcome, secondOutcome))
                    .isEqualTo(1);

            assertThat(countBusinessFailures(firstOutcome, secondOutcome))
                    .isEqualTo(1);

            assertThat(reservationRepository.count()).isEqualTo(1);
            assertThat(idempotencyRecordRepository.count()).isEqualTo(1);

            UUID heldResourceId = firstOutcome.response() != null ? firstResource.getId() : secondResource.getId();

            UUID rejectedResourceId = firstOutcome.response() != null ? secondResource.getId() : firstResource.getId();

            assertThat(resourceRepository.findById(heldResourceId)
                    .orElseThrow()
                    .getStatus())
                    .isEqualTo(ResourceStatus.HELD);

            assertThat(resourceRepository.findById(rejectedResourceId)
                    .orElseThrow()
                    .getStatus())
                    .isEqualTo(ResourceStatus.AVAILABLE);

        } finally {
            executor.shutdownNow();
        }
    }


    private AppUser createUser(String suffix) {
        return appUserRepository.saveAndFlush(
                AppUser.create(
                        "Test User",
                        suffix + "-" + UUID.randomUUID() + "@test.com",
                        "test-password-hash",
                        UserRole.USER
                )
        );
    }

    private Resource createPublishedResource() {
        Instant now = Instant.now();

        Event event = Event.createDraft(
                "Concurrency Test Event",
                "Integration test event",
                "Test Location",
                now.plusSeconds(3600),
                now.plusSeconds(7200),
                30
        );

        event.publish();

        Event savedEvent = eventRepository.saveAndFlush(event);

        return resourceRepository.saveAndFlush(
                Resource.create(savedEvent, "RESOURCE-" + UUID.randomUUID())
        );
    }

    private Future<HoldReservationResponse> submitHold(
            ExecutorService executor,
            UUID userId,
            String idempotencyKey,
            UUID resourceId,
            CountDownLatch ready,
            CountDownLatch start
    ) {
        return executor.submit(() -> {
            ready.countDown();

            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException(
                        "Timed out waiting for concurrent test start"
                );
            }

            return reservationService.createHold(
                    userId,
                    idempotencyKey,
                    new HoldReservationRequest(resourceId)
            );
        });
    }

    private Outcome getOutcome(Future<HoldReservationResponse> future)
            throws Exception {
        try {
            return new Outcome(future.get(20, TimeUnit.SECONDS), null);
        } catch (ExecutionException exception) {
            return new Outcome(null, exception.getCause());
        }
    }

    private int countSuccessful(Outcome first, Outcome second) {
        int count = 0;

        if (first.response() != null) {
            count++;
        }

        if (second.response() != null) {
            count++;
        }

        return count;
    }

    private int countBusinessFailures(Outcome first, Outcome second) {
        int count = 0;

        if (first.error() instanceof BusinessException) {
            count++;
        }

        if (second.error() instanceof BusinessException) {
            count++;
        }

        return count;
    }

    private record Outcome(
            HoldReservationResponse response,
            Throwable error
    ) {
    }
}
