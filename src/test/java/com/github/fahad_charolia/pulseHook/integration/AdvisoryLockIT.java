package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.common.lock.DbAdvisoryLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** Proves that two "instances" (two DB connections) cannot both run a lock-guarded job at the same time. */
class AdvisoryLockIT extends BaseIntegrationTest {

    private static final long KEY = 987_654_321L;

    @Autowired
    private DbAdvisoryLock lock;

    @Autowired
    private TransactionTemplate tx;

    @Test
    void secondConnectionCannotTakeALockHeldByAnotherTransaction_untilItEnds() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean firstGotIt = new AtomicBoolean();

        CompletableFuture<Void> first = CompletableFuture.runAsync(() -> tx.executeWithoutResult(s -> {
            firstGotIt.set(lock.tryLock(KEY));
            holding.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));

        assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(firstGotIt).isTrue();

        // another instance, while the first still holds the lock
        boolean whileHeld = Boolean.TRUE.equals(tx.execute(s -> lock.tryLock(KEY)));
        assertThat(whileHeld).isFalse();

        // a different key is independent
        boolean otherKey = Boolean.TRUE.equals(tx.execute(s -> lock.tryLock(KEY + 1)));
        assertThat(otherKey).isTrue();

        release.countDown();
        first.get(10, TimeUnit.SECONDS);

        // the lock is released automatically when the holder's transaction ends
        boolean afterRelease = Boolean.TRUE.equals(tx.execute(s -> lock.tryLock(KEY)));
        assertThat(afterRelease).isTrue();
    }
}
