package io.github.taiwoteni.ledgerescrow.ledger;

import io.github.taiwoteni.ledgerescrow.api.ApiException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The only code that writes to the journal or changes a balance. */
@Service
public class LedgerService {

    private final AccountRepository accounts;
    private final JdbcClient jdbc;

    LedgerService(AccountRepository accounts, JdbcClient jdbc) {
        this.accounts = accounts;
        this.jdbc = jdbc;
    }

    /**
     * Writes one balanced journal transaction and updates the cached balances, all or nothing.
     *
     * <p>Locks every account involved (in id order), checks that no account that must stay non-negative would
     * go below zero, then appends the entries. The database independently rejects an unbalanced transaction at
     * commit and any later change to the journal.
     */
    @Transactional
    public Posting post(TransactionKind kind, String reference, List<Leg> legs) {
        Map<UUID, Long> deltas = validate(legs);

        List<Account> locked = accounts.lockInIdOrder(deltas.keySet());
        if (locked.size() != deltas.size()) {
            UUID missing = deltas.keySet().stream()
                    .filter(id -> locked.stream().noneMatch(a -> a.id().equals(id)))
                    .findFirst()
                    .orElseThrow();
            throw ApiException.notFound("Account", missing);
        }
        for (Account account : locked) {
            long after = account.balance() + deltas.get(account.id());
            if (after < 0 && !account.allowNegative()) {
                throw insufficientFunds(account, -deltas.get(account.id()));
            }
        }

        UUID transactionId = jdbc.sql(
                        "insert into journal_transactions (kind, reference) values (:kind, :reference) returning id")
                .param("kind", kind.name())
                .param("reference", reference)
                .query(UUID.class)
                .single();
        for (Leg leg : legs) {
            jdbc.sql("""
                            insert into journal_entries (transaction_id, account_id, direction, amount)
                            values (:transactionId, :accountId, :direction, :amount)
                            """)
                    .param("transactionId", transactionId)
                    .param("accountId", leg.accountId())
                    .param("direction", leg.direction().name())
                    .param("amount", leg.amount())
                    .update();
        }
        deltas.forEach(accounts::applyDelta);

        return new Posting(transactionId, kind, reference, legs);
    }

    /** Money entering the system: debit the external funding source, credit the user. */
    @Transactional
    public Posting deposit(UUID accountId, long amount) {
        requireUserAccount(accountId);
        return post(
                TransactionKind.DEPOSIT,
                null,
                List.of(Leg.debit(AccountRepository.EXTERNAL_ACCOUNT_ID, amount), Leg.credit(accountId, amount)));
    }

    @Transactional
    public Posting transfer(UUID fromAccountId, UUID toAccountId, long amount) {
        if (fromAccountId.equals(toAccountId)) {
            throw ApiException.unprocessable("Invalid transfer", "An account can't transfer to itself.");
        }
        requireUserAccount(fromAccountId);
        requireUserAccount(toAccountId);
        return post(
                TransactionKind.TRANSFER,
                null,
                List.of(Leg.debit(fromAccountId, amount), Leg.credit(toAccountId, amount)));
    }

    private void requireUserAccount(UUID id) {
        Account account = accounts.find(id).orElseThrow(() -> ApiException.notFound("Account", id));
        if (account.kind() != AccountKind.USER) {
            throw ApiException.unprocessable(
                    "Invalid account", "Account " + id + " is a " + account.kind() + " account, not a USER account.");
        }
    }

    /** Rejects malformed postings and returns the net change per account, in first-seen order. */
    private static Map<UUID, Long> validate(List<Leg> legs) {
        if (legs.size() < 2) {
            throw new IllegalArgumentException("A posting needs at least two legs");
        }
        long net = 0;
        Map<UUID, Long> deltas = new LinkedHashMap<>();
        for (Leg leg : legs) {
            if (leg.amount() <= 0) {
                throw new IllegalArgumentException("Leg amounts must be positive: " + leg);
            }
            long signed = leg.direction().signed(leg.amount());
            net = Math.addExact(net, signed);
            deltas.merge(leg.accountId(), signed, Math::addExact);
        }
        if (net != 0) {
            throw new IllegalArgumentException("Posting is unbalanced by " + net);
        }
        return deltas;
    }

    private static ApiException insufficientFunds(Account account, long required) {
        return new ApiException(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Insufficient funds",
                "Account " + account.id() + " has " + account.balance() + " but needs " + required + ".",
                Map.of("accountId", account.id(), "balance", account.balance(), "required", required));
    }
}
