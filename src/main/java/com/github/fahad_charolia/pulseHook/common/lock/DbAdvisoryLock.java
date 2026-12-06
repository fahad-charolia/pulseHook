package com.github.fahad_charolia.pulseHook.common.lock;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Cluster-wide "only one instance runs this" guard backed by PostgreSQL advisory locks.
 * <p>
 * Uses pg_try_advisory_xact_lock: the lock is taken without blocking and is released automatically
 * when the surrounding transaction ends (commit, rollback or crash), so a dead instance can never
 * leave a lock behind. Call it from inside the @Transactional scheduled method that does the work.
 * <p>
 * No extra infrastructure needed — the database every instance already shares is the coordinator.
 */
@Component
@RequiredArgsConstructor
public class DbAdvisoryLock {

    private final EntityManager entityManager;

    /** @return true if this instance now holds the lock for the rest of the current transaction. */
    public boolean tryLock(long key) {
        Object result = entityManager
                .createNativeQuery("select pg_try_advisory_xact_lock(:key)")
                .setParameter("key", key)
                .getSingleResult();
        return Boolean.TRUE.equals(result);
    }
}
