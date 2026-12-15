package io.github.taiwoteni.ledgerescrow.ledger;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {

    public static final UUID EXTERNAL_ACCOUNT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static final String COLUMNS = "id, name, kind, balance, allow_negative, created_at";

    private final JdbcClient jdbc;

    AccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Account create(String name, AccountKind kind) {
        return jdbc.sql("insert into accounts (name, kind) values (:name, :kind) returning " + COLUMNS)
                .param("name", name)
                .param("kind", kind.name())
                .query(AccountRepository::map)
                .single();
    }

    public Optional<Account> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from accounts where id = :id")
                .param("id", id)
                .query(AccountRepository::map)
                .optional();
    }

    /**
     * Locks the given accounts for the rest of the transaction, always in id order. Every writer takes its
     * locks in the same order, so two postings over the same accounts queue instead of deadlocking.
     */
    List<Account> lockInIdOrder(Collection<UUID> ids) {
        return jdbc.sql("select " + COLUMNS + " from accounts where id in (:ids) order by id for update")
                .param("ids", ids)
                .query(AccountRepository::map)
                .list();
    }

    void applyDelta(UUID id, long delta) {
        jdbc.sql("update accounts set balance = balance + :delta where id = :id")
                .param("delta", delta)
                .param("id", id)
                .update();
    }

    List<Entry> entries(UUID accountId, int limit) {
        return jdbc.sql("""
                        select e.id, e.transaction_id, t.kind, t.reference, e.direction, e.amount, e.created_at
                        from journal_entries e
                        join journal_transactions t on t.id = e.transaction_id
                        where e.account_id = :accountId
                        order by e.id desc
                        limit :limit
                        """)
                .param("accountId", accountId)
                .param("limit", limit)
                .query((rs, n) -> new Entry(
                        rs.getLong("id"),
                        rs.getObject("transaction_id", UUID.class),
                        TransactionKind.valueOf(rs.getString("kind")),
                        rs.getString("reference"),
                        Direction.valueOf(rs.getString("direction")),
                        rs.getLong("amount"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    private static Account map(ResultSet rs, int rowNum) throws SQLException {
        return new Account(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                AccountKind.valueOf(rs.getString("kind")),
                rs.getLong("balance"),
                rs.getBoolean("allow_negative"),
                rs.getObject("created_at", OffsetDateTime.class));
    }
}
