package io.github.taiwoteni.ledgerescrow.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.taiwoteni.ledgerescrow.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class ReconciliationTest extends IntegrationTest {

    @Autowired
    ReconciliationService reconciliation;

    @Test
    void aHealthyLedgerReconcilesClean() {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 5_000);
        transfer(alice, bob, 1_200);

        ReconciliationReport report = reconciliation.run();

        assertThat(report.drifts()).isEmpty();
        assertThat(report.totalDebits()).isEqualTo(report.totalCredits());
        assertThat(report.balanceSum()).isZero();
        assertThat(report.clean()).isTrue();
    }

    @Test
    void aTamperedBalanceIsFlaggedAndTheReportIsStored() {
        String alice = createAccount("Alice");
        deposit(alice, 1_000);
        UUID id = UUID.fromString(alice);

        // Simulate a bug or a manual edit that changes a cached balance without a journal entry.
        jdbc.sql("update accounts set balance = balance + 7 where id = :id")
                .param("id", id)
                .update();
        try {
            ReconciliationReport report = reconciliation.run();

            assertThat(report.clean()).isFalse();
            assertThat(report.drifts()).singleElement().satisfies(drift -> {
                assertThat(drift.kind()).isEqualTo("ACCOUNT_BALANCE");
                assertThat(drift.accountId()).isEqualTo(id);
                assertThat(drift.expected()).isEqualTo(1_000);
                assertThat(drift.actual()).isEqualTo(1_007);
            });

            MvcTestResult latest = get("/api/reconciliations/latest");
            assertThat(latest).hasStatusOk();
            assertThat(latest)
                    .bodyJson()
                    .extractingPath("$.drifts[0].accountId")
                    .isEqualTo(alice);
        } finally {
            jdbc.sql("update accounts set balance = balance - 7 where id = :id")
                    .param("id", id)
                    .update();
        }
        assertThat(reconciliation.run().clean()).isTrue();
    }
}
