package com.malik.reservation.idempotency.repo;

import com.malik.reservation.idempotency.entity.IdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface IdempotencyRecordRepository
        extends JpaRepository<IdempotencyRecord, UUID> {

    Optional<IdempotencyRecord> findByUser_IdAndOperationAndKey(UUID userId, String operation, String key);

    @Modifying
    @Query("""
            DELETE FROM IdempotencyRecord i
            WHERE i.user.id = :userId
              AND i.operation = :operation
              AND i.key = :key
              AND i.expiresAt <= :now
            """)
    int deleteExpiredRecord(
            @Param("userId") UUID userId,
            @Param("operation") String operation,
            @Param("key") String key,
            @Param("now") Instant now
    );
}