package io.github.taiwoteni.ledgerescrow.reconciliation;

import io.github.taiwoteni.ledgerescrow.reconciliation.ReconciliationReport.Drift;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Recomputes every balance from the journal and compares it with what the system believes. Reads happen in one
 * REPEATABLE READ snapshot, so balances and entries are compared at the same instant even while writes continue.
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private static final String LEDGER_BALANCES = """
            select account_id, sum(case direction when 'CREDIT' then amount else -amount end) as ledger_balance
            from journal_entries group by account_id
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate snapshot;
    private final TransactionTemplate write;

    ReconciliationService(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setReadOnly(true);
        this.write = new TransactionTemplate(transactionManager);
    }

    @Scheduled(cron = "${ledger.reconciliation.cron}")
    void nightly() {
        run();
    }

    public ReconciliationReport run() {
        OffsetDateTime startedAt = OffsetDateTime.now();
        Snapshot found = snapshot.execute(status -> check());
        OffsetDateTime finishedAt = OffsetDateTime.now();

        ReconciliationReport report = write.execute(status -> save(startedAt, finishedAt, found));
        if (report.clean()) {
            log.info(
                    "reconciliation clean: {} accounts, {} escrows, debits = credits = {}",
                    report.accountsChecked(),
                    report.escrowsChecked(),
                    report.totalDebits());
        } else {
            log.warn(
                    "reconciliation found drift: {} drifts, debits {} vs credits {}, balance sum {}",
                    report.drifts().size(),
                    report.totalDebits(),
                    report.totalCredits(),
                    report.balanceSum());
        }
        return report;
    }

    public Optional<ReconciliationReport> latest() {
        return jdbc.sql("select id from reconciliation_runs order by finished_at desc limit 1")
                .query(UUID.class)
                .optional()
                .map(this::load);
    }

    private record Snapshot(
            int accounts, int escrows, long debits, long credits, long balanceSum, List<Drift> drifts) {}

    private Snapshot check() {
        int accounts =
                jdbc.sql("select count(*) from accounts").query(Integer.class).single();
        int escrows =
                jdbc.sql("select count(*) from escrows").query(Integer.class).single();
        long debits = jdbc.sql("select coalesce(sum(amount), 0) from journal_entries where direction = 'DEBIT'")
                .query(Long.class)
                .single();
        long credits = jdbc.sql("select coalesce(sum(amount), 0) from journal_entries where direction = 'CREDIT'")
                .query(Long.class)
                .single();
        long balanceSum = jdbc.sql("select coalesce(sum(balance), 0) from accounts")
                .query(Long.class)
                .single();

        List<Drift> drifts = new ArrayList<>();
        drifts.addAll(jdbc.sql("select a.id, coalesce(l.ledger_balance, 0) as expected, a.balance as actual "
                        + "from accounts a left join ("
                        + LEDGER_BALANCES
                        + ") l on l.account_id = a.id "
                        + "where a.balance <> coalesce(l.ledger_balance, 0) order by a.id")
                .query((rs, n) -> new Drift(
                        "ACCOUNT_BALANCE",
                        rs.getObject("id", UUID.class),
                        null,
                        rs.getLong("expected"),
                        rs.getLong("actual")))
                .list());
        drifts.addAll(
                jdbc.sql("select e.id, e.holding_account_id, e.expected, coalesce(l.ledger_balance, 0) as actual from ("
                                + "  select id, holding_account_id, case when state in "
                                + "('FUNDED', 'IN_TRANSIT', 'DELIVERED', 'DISPUTED') then amount else 0 end as expected "
                                + "  from escrows) e left join ("
                                + LEDGER_BALANCES
                                + ") l on l.account_id = e.holding_account_id "
                                + "where e.expected <> coalesce(l.ledger_balance, 0) order by e.id")
                        .query((rs, n) -> new Drift(
                                "ESCROW_HOLDING",
                                rs.getObject("holding_account_id", UUID.class),
                                rs.getObject("id", UUID.class),
                                rs.getLong("expected"),
                                rs.getLong("actual")))
                        .list());

        return new Snapshot(accounts, escrows, debits, credits, balanceSum, drifts);
    }

    private ReconciliationReport save(OffsetDateTime startedAt, OffsetDateTime finishedAt, Snapshot found) {
        UUID runId = jdbc.sql("""
                        insert into reconciliation_runs (started_at, finished_at, accounts_checked, escrows_checked,
                                                         total_debits, total_credits, balance_sum, drift_count)
                        values (:startedAt, :finishedAt, :accounts, :escrows, :debits, :credits, :balanceSum, :driftCount)
                        returning id
                        """)
                .param("startedAt", startedAt)
                .param("finishedAt", finishedAt)
                .param("accounts", found.accounts())
                .param("escrows", found.escrows())
                .param("debits", found.debits())
                .param("credits", found.credits())
                .param("balanceSum", found.balanceSum())
                .param("driftCount", found.drifts().size())
                .query(UUID.class)
                .single();
        for (Drift drift : found.drifts()) {
            jdbc.sql("""
                            insert into reconciliation_drifts (run_id, kind, account_id, escrow_id, expected, actual)
                            values (:runId, :kind, :accountId, :escrowId, :expected, :actual)
                            """)
                    .param("runId", runId)
                    .param("kind", drift.kind())
                    .param("accountId", drift.accountId())
                    .param("escrowId", drift.escrowId())
                    .param("expected", drift.expected())
                    .param("actual", drift.actual())
                    .update();
        }
        return new ReconciliationReport(
                runId,
                startedAt,
                finishedAt,
                found.accounts(),
                found.escrows(),
                found.debits(),
                found.credits(),
                found.balanceSum(),
                found.drifts());
    }

    private ReconciliationReport load(UUID runId) {
        List<Drift> drifts = jdbc.sql("select kind, account_id, escrow_id, expected, actual from reconciliation_drifts "
                        + "where run_id = :runId order by id")
                .param("runId", runId)
                .query((rs, n) -> new Drift(
                        rs.getString("kind"),
                        rs.getObject("account_id", UUID.class),
                        rs.getObject("escrow_id", UUID.class),
                        rs.getLong("expected"),
                        rs.getLong("actual")))
                .list();
        return jdbc.sql("select * from reconciliation_runs where id = :runId")
                .param("runId", runId)
                .query((rs, n) -> new ReconciliationReport(
                        rs.getObject("id", UUID.class),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("finished_at", OffsetDateTime.class),
                        rs.getInt("accounts_checked"),
                        rs.getInt("escrows_checked"),
                        rs.getLong("total_debits"),
                        rs.getLong("total_credits"),
                        rs.getLong("balance_sum"),
                        drifts))
                .single();
    }
}
