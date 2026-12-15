package io.github.taiwoteni.ledgerescrow.escrow;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class EscrowRepository {

    private static final String COLUMNS =
            "id, buyer_account_id, seller_account_id, holding_account_id, amount, state, created_at, updated_at";

    private final JdbcClient jdbc;

    EscrowRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Row(
            UUID id,
            UUID buyerAccountId,
            UUID sellerAccountId,
            UUID holdingAccountId,
            long amount,
            EscrowState state,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Row insert(UUID buyer, UUID seller, UUID holding, long amount) {
        return jdbc.sql("""
                        insert into escrows (buyer_account_id, seller_account_id, holding_account_id, amount, state)
                        values (:buyer, :seller, :holding, :amount, 'CREATED')
                        returning\s""" + COLUMNS)
                .param("buyer", buyer)
                .param("seller", seller)
                .param("holding", holding)
                .param("amount", amount)
                .query(EscrowRepository::map)
                .single();
    }

    Optional<Row> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from escrows where id = :id")
                .param("id", id)
                .query(EscrowRepository::map)
                .optional();
    }

    /** Locks the escrow row so concurrent actions on one escrow run one at a time. */
    Optional<Row> lock(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from escrows where id = :id for update")
                .param("id", id)
                .query(EscrowRepository::map)
                .optional();
    }

    void updateState(UUID id, EscrowState state) {
        jdbc.sql("update escrows set state = :state, updated_at = now() where id = :id")
                .param("state", state.name())
                .param("id", id)
                .update();
    }

    void recordTransition(UUID escrowId, String action, EscrowState from, EscrowState to, UUID journalTransactionId) {
        jdbc.sql("""
                        insert into escrow_transitions (escrow_id, action, from_state, to_state, journal_transaction_id)
                        values (:escrowId, :action, :from, :to, :journalTransactionId)
                        """)
                .param("escrowId", escrowId)
                .param("action", action)
                .param("from", from == null ? null : from.name())
                .param("to", to.name())
                .param("journalTransactionId", journalTransactionId)
                .update();
    }

    List<Escrow.Transition> history(UUID escrowId) {
        return jdbc.sql("""
                        select action, from_state, to_state, journal_transaction_id, created_at
                        from escrow_transitions where escrow_id = :escrowId order by id
                        """)
                .param("escrowId", escrowId)
                .query((rs, n) -> new Escrow.Transition(
                        rs.getString("action"),
                        rs.getString("from_state") == null ? null : EscrowState.valueOf(rs.getString("from_state")),
                        EscrowState.valueOf(rs.getString("to_state")),
                        rs.getObject("journal_transaction_id", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    private static Row map(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new Row(
                rs.getObject("id", UUID.class),
                rs.getObject("buyer_account_id", UUID.class),
                rs.getObject("seller_account_id", UUID.class),
                rs.getObject("holding_account_id", UUID.class),
                rs.getLong("amount"),
                EscrowState.valueOf(rs.getString("state")),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }
}
