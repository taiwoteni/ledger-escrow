package io.github.taiwoteni.ledgerescrow.escrow;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** An escrow, the actions it accepts next, and its full transition history. */
public record Escrow(
        UUID id,
        UUID buyerAccountId,
        UUID sellerAccountId,
        UUID holdingAccountId,
        long amount,
        EscrowState state,
        Set<EscrowAction> allowedActions,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        List<Transition> history) {

    public Escrow {
        allowedActions = Set.copyOf(allowedActions);
        history = List.copyOf(history);
    }

    public record Transition(
            String action, EscrowState fromState, EscrowState toState, UUID journalTransactionId, OffsetDateTime at) {}
}
