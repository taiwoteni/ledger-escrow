package io.github.taiwoteni.ledgerescrow.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.taiwoteni.ledgerescrow.IntegrationTest;
import io.github.taiwoteni.ledgerescrow.api.ApiException;
import io.github.taiwoteni.ledgerescrow.reconciliation.ReconciliationService;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Hammers a small set of accounts with random concurrent transfers, including ones that should fail for lack
 * of funds, then checks the invariants. Seeded, so a failure can be replayed exactly.
 */
class ConcurrencyInvariantTest extends IntegrationTest {

    private static final long SEED = 20261215L;
    private static final int ACCOUNTS = 10;
    private static final int THREADS = 16;
    private static final int TRANSFERS = 2_000;
    private static final long OPENING_BALANCE = 10_000;

    @Autowired
    LedgerService ledger;

    @Autowired
    ReconciliationService reconciliation;

    @Test
    void invariantsHoldUnderParallelTransfers() throws Exception {
        List<UUID> accounts = new ArrayList<>();
        for (int i = 0; i < ACCOUNTS; i++) {
            UUID id = UUID.fromString(createAccount("Invariant " + i));
            ledger.deposit(id, OPENING_BALANCE);
            accounts.add(id);
        }

        Random random = new Random(SEED);
        List<long[]> plan = new ArrayList<>();
        for (int i = 0; i < TRANSFERS; i++) {
            int from = random.nextInt(ACCOUNTS);
            int to = (from + 1 + random.nextInt(ACCOUNTS - 1)) % ACCOUNTS;
            // Amounts up to 3,000 against 10,000 balances: most succeed, a meaningful share must be refused.
            plan.add(new long[] {from, to, 1 + random.nextInt(3_000)});
        }

        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();
        List<Throwable> unexpected = java.util.Collections.synchronizedList(new ArrayList<>());
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (long[] step : plan) {
                pool.submit(() -> {
                    try {
                        start.await();
                        ledger.transfer(accounts.get((int) step[0]), accounts.get((int) step[1]), step[2]);
                        succeeded.incrementAndGet();
                    } catch (ApiException e) {
                        refused.incrementAndGet();
                    } catch (Throwable e) {
                        unexpected.add(e);
                    }
                    return null;
                });
            }
            start.countDown();
        }

        assertThat(unexpected).as("deadlocks or other unexpected errors").isEmpty();
        assertThat(succeeded.get() + refused.get()).isEqualTo(TRANSFERS);
        assertThat(succeeded.get()).isPositive();
        assertThat(refused.get()).isPositive();

        long total = 0;
        for (UUID id : accounts) {
            long cached = balance(id.toString());
            assertThat(cached).as("no account goes negative").isNotNegative();
            assertThat(cached).as("cached balance equals the journal").isEqualTo(ledgerBalance(id.toString()));
            total += cached;
        }
        assertThat(total).as("money is neither created nor destroyed").isEqualTo(ACCOUNTS * OPENING_BALANCE);

        long transferEntries =
                jdbc.sql("""
                        select count(*) from journal_entries e join journal_transactions t on t.id = e.transaction_id
                        where t.kind = 'TRANSFER' and e.account_id in (:ids)
                        """).param("ids", accounts).query(Long.class).single();
        assertThat(transferEntries).as("two entries per successful transfer").isEqualTo(2L * succeeded.get());
        assertThat(reconciliation.run().clean()).isTrue();
    }
}
