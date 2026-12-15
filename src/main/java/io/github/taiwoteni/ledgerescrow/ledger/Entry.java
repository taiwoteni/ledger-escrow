package io.github.taiwoteni.ledgerescrow.ledger;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A journal entry as it appears on an account statement. */
public record Entry(
        long id,
        UUID transactionId,
        TransactionKind kind,
        String reference,
        Direction direction,
        long amount,
        OffsetDateTime createdAt) {}
