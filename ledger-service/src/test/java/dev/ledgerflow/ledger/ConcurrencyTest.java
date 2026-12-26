package dev.ledgerflow.ledger;

import dev.ledgerflow.ledger.common.LedgerException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrencyTest extends IntegrationTest {

    @Test
    void neverOverspendsWhenManyTransfersRace() throws Exception {
        String alice = newOwner();
        var source = fundedAccount(alice, 1_000);
        var destination = fundedAccount(newOwner(), 0);

        // 50 transfers of 100 race for a balance that covers exactly 10.
        List<Boolean> outcomes = race(50, i -> () -> {
            try {
                transfers.transfer(alice, newKey(), source.getId(), destination.getId(), 100, "USD", null);
                return true;
            } catch (LedgerException e) {
                assertThat(e.code()).isEqualTo("insufficient_funds");
                return false;
            }
        });

        assertThat(outcomes).filteredOn(ok -> ok).hasSize(10);
        assertThat(balance(source)).isZero();
        assertThat(balance(destination)).isEqualTo(1_000);
    }

    @Test
    void sameKeyFromManyThreadsPaysOnce() throws Exception {
        String alice = newOwner();
        var source = fundedAccount(alice, 1_000);
        var destination = fundedAccount(newOwner(), 0);
        String key = newKey();

        var results = race(20, i -> () ->
                transfers.transfer(alice, key, source.getId(), destination.getId(), 100, "USD", null));

        assertThat(results).filteredOn(r -> !r.replayed()).hasSize(1);
        assertThat(new HashSet<>(results.stream().map(r -> r.transfer().getId()).toList())).hasSize(1);
        assertThat(balance(source)).isEqualTo(900);
    }

    @Test
    void oppositeTransfersDoNotDeadlock() throws Exception {
        String alice = newOwner();
        String bob = newOwner();
        var a = fundedAccount(alice, 100_000);
        var b = fundedAccount(bob, 100_000);

        race(100, i -> () -> i % 2 == 0
                ? transfers.transfer(alice, newKey(), a.getId(), b.getId(), 7, "USD", null)
                : transfers.transfer(bob, newKey(), b.getId(), a.getId(), 7, "USD", null));

        assertThat(balance(a)).isEqualTo(100_000);
        assertThat(balance(b)).isEqualTo(100_000);
    }

    @Test
    void concurrentReversalsRefundOnce() throws Exception {
        String alice = newOwner();
        var source = fundedAccount(alice, 1_000);
        var destination = fundedAccount(newOwner(), 1_000);
        var original = transfers.transfer(alice, newKey(), source.getId(), destination.getId(), 100, "USD", null).transfer();

        List<Boolean> outcomes = race(10, i -> () -> {
            try {
                transfers.reverse("ops-1", newKey(), original.getId());
                return true;
            } catch (LedgerException e) {
                assertThat(e.code()).isEqualTo("already_reversed");
                return false;
            }
        });

        assertThat(outcomes).filteredOn(ok -> ok).hasSize(1);
        assertThat(balance(source)).isEqualTo(1_000);
    }

    interface Job<T> { Callable<T> forIndex(int i); }

    private static <T> List<T> race(int jobs, Job<T> job) throws Exception {
        try (var pool = Executors.newFixedThreadPool(16)) {
            var start = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < jobs; i++) {
                Callable<T> task = job.forIndex(i);
                futures.add(pool.submit(() -> { start.await(); return task.call(); }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (var future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        }
    }
}
