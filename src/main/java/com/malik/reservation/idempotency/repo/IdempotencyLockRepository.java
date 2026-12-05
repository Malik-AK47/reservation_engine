
package com.malik.reservation.idempotency.repo;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class IdempotencyLockRepository {

    private final JdbcTemplate jdbcTemplate;

    public void acquire(String lockKey) {
        jdbcTemplate.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", Object.class, lockKey);
    }
}