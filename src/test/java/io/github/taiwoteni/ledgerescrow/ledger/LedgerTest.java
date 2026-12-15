package io.github.taiwoteni.ledgerescrow.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.taiwoteni.ledgerescrow.IntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

class LedgerTest extends IntegrationTest {

    @Autowired
    TransactionTemplate tx;

    @Autowired
    LedgerService ledger;

    @Test
    void depositAndTransferPostBalancedEntries() {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 10_000);

        MvcTestResult result = transfer(alice, bob, 2_500);

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$.kind").isEqualTo("TRANSFER");
        assertThat(balance(alice)).isEqualTo(7_500);
        assertThat(balance(bob)).isEqualTo(2_500);
        assertThat(ledgerBalance(alice)).isEqualTo(7_500);
        assertThat(ledgerBalance(bob)).isEqualTo(2_500);

        UUID transactionId = UUID.fromString(read(result, "$.transactionId"));
        long net = jdbc.sql("""
                        select sum(case direction when 'DEBIT' then amount else -amount end)
                        from journal_entries where transaction_id = :id
                        """).param("id", transactionId).query(Long.class).single();
        assertThat(net).isZero();
    }

    @Test
    void statementListsEntriesNewestFirst() {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 1_000);
        transfer(alice, bob, 300);

        MvcTestResult statement = get("/api/accounts/{id}/entries", alice);

        assertThat(statement).hasStatusOk();
        List<String> kinds = read(statement, "$[*].kind");
        List<String> directions = read(statement, "$[*].direction");
        assertThat(kinds).containsExactly("TRANSFER", "DEPOSIT");
        assertThat(directions).containsExactly("DEBIT", "CREDIT");
    }

    @Test
    void insufficientFundsIsRejectedAndNothingIsWritten() {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 100);

        MvcTestResult result = transfer(alice, bob, 101);

        assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Insufficient funds");
        assertThat(result).bodyJson().extractingPath("$.required").isEqualTo(101);
        assertThat(balance(alice)).isEqualTo(100);
        assertThat(balance(bob)).isZero();
        assertThat(entryCount(bob)).isZero();
    }

    @Test
    void transfersToSelfToUnknownOrNonUserAccountsAreRejected() {
        String alice = createAccount("Alice");
        deposit(alice, 100);

        assertThat(transfer(alice, alice, 10)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(transfer(alice, UUID.randomUUID().toString(), 10)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(transfer(alice, AccountRepository.EXTERNAL_ACCOUNT_ID.toString(), 10))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(transfer(alice, UUID.randomUUID().toString(), 0)).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(balance(alice)).isEqualTo(100);
    }

    @Test
    void theDatabaseRefusesToEditOrDeleteJournalEntries() {
        String alice = createAccount("Alice");
        deposit(alice, 500);
        UUID id = UUID.fromString(alice);

        assertThatThrownBy(() -> jdbc.sql("update journal_entries set amount = 1 where account_id = :id")
                        .param("id", id)
                        .update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("delete from journal_entries where account_id = :id")
                        .param("id", id)
                        .update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("delete from journal_transactions").update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
        assertThat(ledgerBalance(alice)).isEqualTo(500);
    }

    @Test
    void theDatabaseRejectsAnUnbalancedTransactionAtCommit() {
        String alice = createAccount("Alice");

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    UUID transactionId = jdbc.sql(
                                    "insert into journal_transactions (kind) values ('DEPOSIT') returning id")
                            .query(UUID.class)
                            .single();
                    jdbc.sql("""
                                    insert into journal_entries (transaction_id, account_id, direction, amount)
                                    values (:tx, :account, 'CREDIT', 1000)
                                    """)
                            .param("tx", transactionId)
                            .param("account", UUID.fromString(alice))
                            .update();
                }))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("unbalanced");
        assertThat(entryCount(alice)).isZero();
    }

    @Test
    void theDatabaseRejectsANegativeUserBalanceEvenIfTheAppDidNot() {
        String alice = createAccount("Alice");

        assertThatThrownBy(() -> jdbc.sql("update accounts set balance = -1 where id = :id")
                        .param("id", UUID.fromString(alice))
                        .update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("balance_not_negative");
    }

    @Test
    void unbalancedPostingsNeverReachTheDatabase() {
        UUID alice = UUID.fromString(createAccount("Alice"));
        UUID bob = UUID.fromString(createAccount("Bob"));

        assertThatThrownBy(() ->
                        ledger.post(TransactionKind.TRANSFER, null, List.of(Leg.debit(alice, 10), Leg.credit(bob, 9))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unbalanced");
    }
}
