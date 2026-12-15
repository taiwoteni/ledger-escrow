package io.github.taiwoteni.ledgerescrow.reconciliation;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * One reconciliation run. Clean means: every cached balance equals the sum of its entries, every escrow's
 * holding account matches its state, total debits equal total credits, and all balances sum to zero.
 */
public record ReconciliationReport(
        UUID id,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt,
        int accountsChecked,
        int escrowsChecked,
        long totalDebits,
        long totalCredits,
        long balanceSum,
        List<Drift> drifts) {

    public ReconciliationReport {
        drifts = List.copyOf(drifts);
    }

    public boolean clean() {
        return drifts.isEmpty() && totalDebits == totalCredits && balanceSum == 0;
    }

    public record Drift(String kind, UUID accountId, UUID escrowId, long expected, long actual) {}
}
