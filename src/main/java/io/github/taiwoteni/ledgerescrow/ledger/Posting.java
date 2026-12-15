package io.github.taiwoteni.ledgerescrow.ledger;

import java.util.List;
import java.util.UUID;

/** The result of a posting: the journal transaction and the entries written for it. */
public record Posting(UUID transactionId, TransactionKind kind, String reference, List<Leg> legs) {

    public Posting {
        legs = List.copyOf(legs);
    }
}
